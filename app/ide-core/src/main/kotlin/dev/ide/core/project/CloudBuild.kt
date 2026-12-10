package dev.ide.core.project

import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipInputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.name

/**
 * The cloud-build fallback: when an on-device build cannot run, Bench-B dispatches the
 * `cloud-build.yml` workflow in its own repository (which builds the project from its GitHub
 * repository and uploads the APK as an artifact), then downloads that artifact back into "My APKs".
 *
 * The workflow lives in this repository, so the dispatch always targets it; the project repository is
 * only an input to the workflow. The build runs in GitHub's cloud, not on the phone, so a project that
 * needs a desktop-only toolchain builds there.
 *
 * Honest limits, also stated in the UI:
 * - The project repository must be public: the workflow checks it out with this repository's own token,
 *   which cannot see another private repository. A private project needs the same workflow file in its
 *   own repository instead.
 * - The APK comes back unsigned by the project's own key: the cloud build signs it with a debug key,
 *   exactly like a local debug build.
 */
object CloudBuild {

    /** The repository the cloud-build workflow lives in — this app's own repository. */
    const val WORKFLOW_OWNER: String = "jsocarras975-hub"

    /** The repository the cloud-build workflow lives in — this app's own repository. */
    const val WORKFLOW_REPO: String = "APK-Bench-B"

    /** The workflow file, in `.github/workflows/`. */
    const val WORKFLOW_FILE: String = "cloud-build.yml"

    /** The branch the workflow itself is dispatched from. */
    const val WORKFLOW_REF: String = "main"

    /** The artifact the workflow uploads, and the one the app downloads. */
    const val ARTIFACT_NAME: String = "cloud-build-apk"

    /** The Gradle task a cloud build runs when the user did not name one. */
    const val DEFAULT_TASK: String = ":app:assembleDebug"

    /** The newest run of the workflow that started at or after [dispatchedAtMs], or null when none has. */
    fun runForDispatch(runs: List<dev.ide.vcs.ForgeWorkflowRun>, dispatchedAtMs: Long): dev.ide.vcs.ForgeWorkflowRun? =
        runs.filter { it.id != 0L && it.createdMs >= dispatchedAtMs - 5_000L }.maxByOrNull { it.createdMs }

    /** `owner` and `name` from a repository slug (`owner/name`), or null when it is not one. */
    fun parseRepo(repo: String): Pair<String, String>? {
        val parts = repo.trim().removePrefix("https://github.com/").removeSuffix(".git").split('/')
            .filter { it.isNotBlank() }
        if (parts.size != 2) return null
        return parts[0] to parts[1]
    }

    /**
     * The APKs inside an artifact zip ([zipBytes]), written under [targetDir] (flat, by file name), and
     * returned as the paths written. Non-APK entries are ignored; an entry that would escape the target
     * directory is skipped. The zip is read from memory: artifacts are a few tens of megabytes at most.
     */
    fun extractApks(zipBytes: ByteArray, targetDir: Path): List<Path> {
        targetDir.createDirectories()
        val written = mutableListOf<Path>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val name = entry.name.substringAfterLast('/').substringAfterLast('\\')
                if (!entry.isDirectory && name.endsWith(".apk", ignoreCase = true)) {
                    val out = targetDir.resolve(name).normalize()
                    if (out.startsWith(targetDir.normalize())) {
                        Files.copy(zip, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                        written.add(out)
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return written
    }

    /** Where a cloud-built APK lands inside a project, so `findBuiltApks` picks it up into "My APKs". */
    fun cloudOutputDir(projectRoot: Path): Path =
        projectRoot.resolve("build").resolve("outputs").resolve("apk").resolve("cloud")
}
