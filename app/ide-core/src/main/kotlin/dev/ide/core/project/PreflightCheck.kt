package dev.ide.core.project

import dev.ide.core.cloud.CloudBuildAdvisor
import java.nio.file.Files
import java.nio.file.Path

/**
 * One finding from the pre-flight check of an extracted project, run before a one-tap build starts.
 *
 * A [blocking] finding stops the build (the one-tap screen shows the list and offers "Build anyway");
 * anything else is a warning or a note and the build goes ahead. [suggestsCloudBuild] marks a finding the
 * cloud build ([dev.ide.core.cloud.CloudBuildRunner]) would solve — the screen then offers it. The check only
 * READS files — it never executes a build script — so a project it cannot read is reported, never a reason
 * to fail the import.
 */
data class PreflightIssue(
    val blocking: Boolean,
    val message: String,
    val suggestsCloudBuild: Boolean = false,
)

/**
 * A fast, read-only scan of the project at [root] (an extracted zip, before import), in plain words.
 *
 * Blocking problems are the ones that make a build impossible: no Gradle settings and no build file at
 * the top (so this is not a Gradle project at all), or no module that applies the Android application
 * plugin (so nothing here builds into an APK). Everything else is a warning or a note: a missing
 * `gradlew` only means the build uses the app's own Gradle (this IDE reads build scripts, it does not
 * run them), and a missing `local.properties` only means the app's own Android SDK is used instead.
 */
object PreflightCheck {

    fun preflightProject(root: Path): List<PreflightIssue> {
        val issues = ArrayList<PreflightIssue>()
        val settings = findSettingsFile(root)
        val rootBuild = findBuildFile(root)
        if (settings == null && rootBuild == null) {
            issues += PreflightIssue(
                blocking = true,
                "No settings file and no build file at the top of the project — this doesn't look like a Gradle project.",
            )
            return issues
        }

        val needs = runCatching { CloudBuildAdvisor.scan(root) }.getOrDefault(emptyList())
        val framework = CloudBuildAdvisor.framework(root)
        if (framework != CloudBuildAdvisor.Framework.GRADLE) {
            // Flutter / React Native: the phone engine can't build these at all; the cloud build can.
            needs.forEach { issues += PreflightIssue(blocking = false, it.message, suggestsCloudBuild = true) }
            return issues
        }

        if (settings == null) {
            issues += PreflightIssue(
                blocking = false,
                "No settings file — the project will be read as a single-module project.",
            )
        }

        // The modules settings.gradle declares, and whether each one is actually in the zip.
        val modules = settings?.let { readText(it) }?.let { parseIncludes(it) } ?: emptyList()
        for (module in modules) {
            val dir = root.resolve(module.removePrefix(":").replace(":", "/"))
            if (!Files.isDirectory(dir)) {
                issues += PreflightIssue(
                    blocking = false,
                    "settings lists :$module but that folder is missing from the zip.",
                )
            }
        }

        // The app module: any included module (or the root itself) whose build file applies the Android
        // application plugin.
        val candidates = (modules.map { root.resolve(it.removePrefix(":").replace(":", "/")) } + root)
            .distinct()
        val appModules = candidates.filter { dir ->
            Files.isDirectory(dir) && findBuildFile(dir)?.let { readText(it) }
                ?.contains("com.android.application") == true
        }
        if (appModules.isEmpty()) {
            issues += PreflightIssue(
                blocking = true,
                "No app module found — nothing here builds into an APK.",
            )
        } else {
            for (appModule in appModules) {
                val manifest = appModule.resolve("src/main/AndroidManifest.xml")
                if (!Files.isRegularFile(manifest)) {
                    issues += PreflightIssue(
                        blocking = false,
                        "No AndroidManifest.xml in the app module yet — the build may fail while packaging the app.",
                    )
                }
            }
        }

        // The Gradle wrapper: missing only means the app's own Gradle is used; its version is a note.
        val wrapperProps = root.resolve("gradle/wrapper/gradle-wrapper.properties")
        if (!Files.isRegularFile(root.resolve("gradlew")) && !Files.isRegularFile(root.resolve("gradlew.bat"))) {
            issues += PreflightIssue(
                blocking = false,
                "No Gradle wrapper (gradlew) in the project — the build uses the app's own Gradle instead.",
            )
        }
        val wrapperText = readText(wrapperProps)
        val gradleVersion = wrapperText?.let { GRADLE_VERSION.find(it)?.groupValues?.getOrNull(1) }
        if (gradleVersion != null) {
            issues += PreflightIssue(blocking = false, "This project asks for Gradle $gradleVersion.")
        } else if (wrapperText == null) {
            issues += PreflightIssue(
                blocking = false,
                "Couldn't tell which Gradle version this project uses (no wrapper settings found).",
            )
        }

        // The Java version the build files ask for, as a note — never a block, since this check cannot
        // know which Java the build will run with on this phone.
        val javaVersions = candidates.mapNotNull { dir -> findBuildFile(dir) }
            .mapNotNull { readText(it) }
            .flatMap { text ->
                JAVA_VERSION.findAll(text).map { m ->
                    // sourceCompatibility, jvmTarget and languageVersion each fill a different group.
                    (1..3).firstNotNullOfOrNull { m.groupValues.getOrNull(it)?.ifEmpty { null } }.orEmpty()
                }.filter { it.isNotEmpty() }
            }
            .distinct()
        if (javaVersions.isNotEmpty()) {
            issues += PreflightIssue(
                blocking = false,
                "This project asks for Java ${javaVersions.joinToString(", ")}.",
            )
        }

        // What only real Gradle can do: say so, and point at the cloud build.
        for (need in needs) issues += PreflightIssue(blocking = false, need.message, suggestsCloudBuild = true)

        if (!Files.isRegularFile(root.resolve("local.properties"))) {
            issues += PreflightIssue(
                blocking = false,
                "No local.properties — the app uses its own Android SDK.",
            )
        }
        return issues
    }

    private fun findSettingsFile(root: Path): Path? =
        listOf("settings.gradle.kts", "settings.gradle").map { root.resolve(it) }
            .firstOrNull { Files.isRegularFile(it) }

    private fun findBuildFile(dir: Path): Path? =
        listOf("build.gradle.kts", "build.gradle").map { dir.resolve(it) }
            .firstOrNull { Files.isRegularFile(it) }

    private fun readText(path: Path): String? =
        runCatching { Files.readString(path) }.getOrNull()

    /** `include(":app", ":lib")` and `include ':app'` — the module names, without the leading colon. */
    private fun parseIncludes(settingsText: String): List<String> =
        INCLUDE.findAll(settingsText).map { it.groupValues[1].removePrefix(":") }.distinct().toList()

    private val INCLUDE = Regex("""include\s*\(?\s*["']([^"']+)["']""")
    private val GRADLE_VERSION = Regex("""gradle-(\d+\.\d+(?:\.\d+)?)-""")
    private val JAVA_VERSION = Regex(
        """(?:sourceCompatibility|targetCompatibility)\s*=\s*JavaVersion\.VERSION_(\d+)|jvmTarget\s*=\s*["'](\d+)["']|languageVersion\.set\(JavaLanguageVersion\.of\((\d+)\)\)"""
    )
}
