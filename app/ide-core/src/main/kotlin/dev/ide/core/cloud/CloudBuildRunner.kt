package dev.ide.core.cloud

import dev.ide.core.gradle.GradleImport
import dev.ide.vcs.VcsAccount
import dev.ide.vcs.VcsAuthor
import dev.ide.vcs.VcsCredentials
import dev.ide.vcs.impl.FileAccountStore
import dev.ide.vcs.impl.GitProvider
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.zip.ZipInputStream
import kotlin.io.path.name

/**
 * Cloud build: the project's own Gradle, run by GitHub Actions on the signed-in user's own GitHub account, for
 * what the phone can't build (native code, Flutter, React Native, Gradle plugins, custom tasks).
 *
 * 1. Copy the project to a staging folder, leaving out build output, local settings and signing secrets.
 * 2. Add the [CloudWorkflow] and push it, force, to the [CloudWorkflow.BRANCH] branch of a private repository
 *    `apk-bench-cloud-<project>` on the user's account (created on first use). The user's own checkout and its
 *    Git history are never touched.
 * 3. Follow the run GitHub starts for that push, then download the APK/AAB it uploads into the project's
 *    `build/outputs/cloud/` folder — where "My APKs" and the installer find it.
 *
 * Everything is blocking; call it off the main thread. [progress] hears each step in plain words;
 * [cancelled] is polled while waiting, so leaving the screen can stop the wait (the run itself keeps going on
 * GitHub and its APK can be fetched later by building again — an unchanged push re-runs it).
 */
class CloudBuildRunner(
    private val vcsConfigDir: Path,
    private val stagingRoot: Path,
    private val api: GitHubActionsApi = GitHubActionsApi(),
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    private val pollMs: Long = 10_000,
    private val timeoutMs: Long = 95 * 60_000L,
) {

    data class Result(
        val ok: Boolean,
        val message: String,
        val outputs: List<Path> = emptyList(),
        val runUrl: String? = null,
        val logTail: List<String> = emptyList(),
    )

    fun run(
        projectRoot: Path,
        kind: CloudBuildKind,
        progress: (String) -> Unit = {},
        cancelled: () -> Boolean = { false },
    ): Result {
        val store = FileAccountStore(vcsConfigDir)
        val account = store.activeAccount()?.takeIf { it.forgeId == VcsAccount.FORGE_GITHUB && it.host.endsWith("github.com") }
            ?: return Result(false, "Sign in to GitHub first (Settings → Version control). The cloud build runs on your own GitHub account.")
        val token = store.token(account.id)
            ?: return Result(false, "The GitHub sign-in has no saved token. Sign in to GitHub again.")

        val framework = CloudBuildAdvisor.framework(projectRoot)
        if (!GradleImport.isGradleProject(CloudBuildAdvisor.gradleRoot(projectRoot))) {
            return Result(false, "A cloud build needs Gradle build files. Export this project as a Gradle project first, then build that.")
        }
        val plan = CloudBuildPlan.plan(projectRoot, kind)
        Files.createDirectories(stagingRoot)
        progress("Preparing a ${framework.name.lowercase().replace('_', ' ')} build on JDK ${plan.javaVersion} (${plan.gradleTask}).")

        return try {
            val owner = runCatching { api.login(token) }.getOrElse { account.login }
            val repo = repoName(projectRoot.name)
            if (!api.repositoryExists(token, owner, repo)) {
                progress("Creating the private repository $owner/$repo for cloud builds…")
                api.createPrivateRepository(token, repo, "APK Bench-B cloud builds of ${projectRoot.name}")
            }
            progress("Copying the project…")
            val staging = stagingRoot.resolve(repo)
            deleteTree(staging)
            copyProject(projectRoot, staging)
            Files.createDirectories(staging.resolve(CloudWorkflow.PATH).parent)
            Files.writeString(staging.resolve(CloudWorkflow.PATH), CloudWorkflow.render(plan))

            progress("Uploading to GitHub…")
            val sha = GitProvider(vcsConfigDir).init(staging, CloudWorkflow.BRANCH).use { git ->
                git.stage(listOf("."))
                val commit = git.commit(
                    "Cloud build of ${projectRoot.name} (${plan.gradleTask})",
                    VcsAuthor(account.name.ifBlank { owner }, account.email.ifBlank { "$owner@users.noreply.github.com" }),
                )
                git.addRemote("origin", "https://github.com/$owner/$repo.git")
                val pushed = git.push("origin", CloudWorkflow.BRANCH, force = true, setUpstream = false, auth = VcsCredentials.Token(token))
                if (!pushed.ok) {
                    return Result(false, "GitHub refused the upload: ${pushed.message.ifBlank { pushed.updates.joinToString() }}. If it mentions workflows, sign in to GitHub again so the app gets the 'workflow' permission.")
                }
                commit.id
            }

            progress("Waiting for GitHub to start the build…")
            val started = System.currentTimeMillis()
            var found: GitHubActionsApi.Run? = null
            while (found == null) {
                if (cancelled()) return Result(false, "Stopped waiting. The build keeps running on GitHub.")
                if (System.currentTimeMillis() - started > 3 * 60_000) {
                    return Result(false, "GitHub didn't start the build. Check that Actions are enabled for $owner/$repo.")
                }
                sleep(pollMs / 2)
                found = api.runFor(token, owner, repo, CloudWorkflow.BRANCH, sha)
            }
            var run: GitHubActionsApi.Run = found ?: return Result(false, "GitHub didn't start the build.")
            var lastStep = ""
            while (run.status != "completed") {
                if (cancelled()) return Result(false, "Stopped waiting. The build keeps running on GitHub.", runUrl = run.htmlUrl)
                if (System.currentTimeMillis() - started > timeoutMs) {
                    return Result(false, "The cloud build is taking too long; check it on GitHub.", runUrl = run.htmlUrl)
                }
                sleep(pollMs)
                run = api.run(token, owner, repo, run.id)
                val step = runCatching { api.jobs(token, owner, repo, run.id) }.getOrDefault(emptyList())
                    .flatMap { it.steps }.lastOrNull { it.status == "in_progress" }?.name
                    ?: if (run.status == "queued") "Queued — waiting for a GitHub machine" else null
                if (step != null && step != lastStep) {
                    lastStep = step
                    progress("Cloud build: $step")
                }
            }

            if (run.conclusion != "success") {
                val tail = failureLog(token, owner, repo, run.id)
                return Result(false, "The cloud build failed (${run.conclusion ?: "unknown"}). The end of its log is below.", runUrl = run.htmlUrl, logTail = tail)
            }

            progress("Downloading the build…")
            val artifact = api.artifacts(token, owner, repo, run.id).firstOrNull { it.name == CloudWorkflow.ARTIFACT && !it.expired }
                ?: return Result(false, "The build finished but uploaded no APK.", runUrl = run.htmlUrl)
            val outDir = projectRoot.resolve("build/outputs/cloud/${run.id}")
            Files.createDirectories(outDir)
            val zip = Files.createTempFile(stagingRoot, "artifact", ".zip")
            try {
                api.downloadArtifact(token, owner, repo, artifact.id, zip)
                val outputs = unpackOutputs(zip, outDir)
                if (outputs.isEmpty()) Result(false, "The downloaded build held no APK or app bundle.", runUrl = run.htmlUrl)
                else Result(true, "Built in the cloud: ${outputs.joinToString { it.name }}", outputs, run.htmlUrl)
            } finally {
                Files.deleteIfExists(zip)
            }
        } catch (e: Exception) {
            Result(false, e.message ?: "The cloud build stopped: ${e.javaClass.simpleName}")
        } finally {
            runCatching { deleteTree(stagingRoot.resolve(repoName(projectRoot.name))) }
        }
    }

    /** The last lines of the failed job's log, with GitHub's timestamps cut off, most telling lines kept. */
    private fun failureLog(token: String, owner: String, repo: String, runId: Long): List<String> = runCatching {
        val job = api.jobs(token, owner, repo, runId).firstOrNull { it.conclusion == "failure" } ?: return emptyList()
        api.jobLog(token, owner, repo, job.id).lineSequence()
            .map { it.replace(TIMESTAMP, "") }
            .filter { it.isNotBlank() && !it.startsWith("##[group]") && !it.startsWith("##[endgroup]") }
            .toList().takeLast(LOG_TAIL)
    }.getOrDefault(emptyList())

    companion object {
        private const val LOG_TAIL = 120
        private val TIMESTAMP = Regex("""^\d{4}-\d{2}-\d{2}T[\d:.]+Z\s?""")

        /** Folders and files never uploaded: build output, caches, local machine settings, signing secrets. */
        private val SKIP_DIRS = CloudBuildAdvisor.SKIP_DIRS + setOf(".cxx", ".externalNativeBuild", ".kotlin")
        private val SKIP_FILES = setOf("local.properties", "keystore.properties", "key.properties", ".DS_Store")
        private val SKIP_SUFFIXES = listOf(".jks", ".keystore", ".p12", ".pfx")

        /** `apk-bench-cloud-<project>`, in the characters a repository name allows. */
        internal fun repoName(project: String): String =
            "apk-bench-cloud-" + project.lowercase().replace(Regex("[^a-z0-9._-]+"), "-").trim('-', '.').ifEmpty { "project" }.take(60)

        internal fun copyProject(from: Path, to: Path) {
            Files.createDirectories(to)
            Files.walkFileTree(from, object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (dir != from && (dir.name in SKIP_DIRS)) return FileVisitResult.SKIP_SUBTREE
                    Files.createDirectories(to.resolve(from.relativize(dir).toString()))
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    val n = file.name
                    if (n in SKIP_FILES || SKIP_SUFFIXES.any { n.endsWith(it, ignoreCase = true) }) return FileVisitResult.CONTINUE
                    if (!attrs.isRegularFile) return FileVisitResult.CONTINUE
                    val target = to.resolve(from.relativize(file).toString())
                    Files.copy(file, target, StandardCopyOption.REPLACE_EXISTING)
                    if (n == "gradlew") target.toFile().setExecutable(true)
                    return FileVisitResult.CONTINUE
                }
            })
        }

        /** The APKs and bundles in a downloaded artifact zip, written flat into [outDir]. Zip-slip safe. */
        internal fun unpackOutputs(zip: Path, outDir: Path): List<Path> {
            val out = ArrayList<Path>()
            ZipInputStream(Files.newInputStream(zip)).use { input ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    val leaf = entry.name.substringAfterLast('/')
                    if (entry.isDirectory || leaf.isEmpty() || leaf.startsWith(".")) continue
                    if (!(leaf.endsWith(".apk") || leaf.endsWith(".aab") || leaf == "mapping.txt")) continue
                    var target = outDir.resolve(leaf)
                    var n = 1
                    while (Files.exists(target)) target = outDir.resolve(leaf.substringBeforeLast('.') + "-${n++}." + leaf.substringAfterLast('.'))
                    Files.copy(input, target)
                    if (!leaf.endsWith(".txt")) out.add(target)
                }
            }
            return out
        }

        internal fun deleteTree(dir: Path) {
            if (!Files.exists(dir)) return
            Files.walk(dir).use { s -> s.sorted(Comparator.reverseOrder()).forEach { runCatching { Files.delete(it) } } }
        }
    }
}
