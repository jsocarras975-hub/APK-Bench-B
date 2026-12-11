package dev.ide.core.cloud

import dev.ide.core.cloud.CloudBuildAdvisor.Framework
import java.nio.file.Files
import java.nio.file.Path

/** What kind of output a cloud build makes. */
enum class CloudBuildKind { DEBUG_APK, RELEASE_APK, RELEASE_BUNDLE }

/**
 * Everything the cloud workflow needs to know about a project, read from its files ([plan]): its framework,
 * where Gradle runs, which JDK and Gradle it wants, and the Gradle task for the requested [kind].
 */
data class CloudBuildPlan(
    val framework: Framework,
    /** Where Gradle runs, relative to the repository root (`""` or `"android"`). */
    val gradleDir: String,
    val hasWrapper: Boolean,
    /** The Gradle version for a project without a wrapper (a wrapper picks its own). */
    val gradleVersion: String,
    val javaVersion: Int,
    val kind: CloudBuildKind,
    val gradleTask: String,
    val nodePackageManager: String? = null,
) {
    companion object {
        /** What a project with no wrapper gets: a Gradle every AGP 8.x line supports. */
        const val DEFAULT_GRADLE = "8.11.1"

        fun plan(root: Path, kind: CloudBuildKind): CloudBuildPlan {
            val framework = CloudBuildAdvisor.framework(root)
            val gradleRoot = CloudBuildAdvisor.gradleRoot(root)
            val gradleDir = root.relativize(gradleRoot).toString().replace('\\', '/')
            val wrapperProps = CloudBuildAdvisor.readText(gradleRoot.resolve("gradle/wrapper/gradle-wrapper.properties"))
            val hasWrapper = Files.isRegularFile(gradleRoot.resolve("gradlew")) && wrapperProps != null &&
                Files.isRegularFile(gradleRoot.resolve("gradle/wrapper/gradle-wrapper.jar"))
            val wrapperGradle = wrapperProps?.let { GRADLE_VERSION.find(it)?.groupValues?.get(1) }
            val scripts = CloudBuildAdvisor.buildScripts(gradleRoot).mapNotNull { CloudBuildAdvisor.readText(it) } +
                listOfNotNull(CloudBuildAdvisor.readText(gradleRoot.resolve("gradle/libs.versions.toml")))
            val task = when (kind) {
                CloudBuildKind.DEBUG_APK -> "assembleDebug"
                CloudBuildKind.RELEASE_APK -> "assembleRelease"
                CloudBuildKind.RELEASE_BUNDLE -> "bundleRelease"
            }
            val npm = if (framework != Framework.REACT_NATIVE) null else when {
                Files.isRegularFile(root.resolve("yarn.lock")) -> "yarn"
                Files.isRegularFile(root.resolve("pnpm-lock.yaml")) -> "pnpm"
                else -> "npm"
            }
            return CloudBuildPlan(
                framework = framework,
                gradleDir = gradleDir,
                hasWrapper = hasWrapper,
                gradleVersion = wrapperGradle ?: DEFAULT_GRADLE,
                javaVersion = javaFor(wrapperGradle, scripts),
                kind = kind,
                gradleTask = task,
                nodePackageManager = npm,
            )
        }

        /**
         * The JDK to run Gradle on: what the scripts ask for (a toolchain, `jvmTarget`, `JavaVersion.VERSION_x`),
         * never below what the Gradle version needs, and never above what that Gradle can run on.
         */
        internal fun javaFor(gradleVersion: String?, scripts: List<String>): Int {
            val (major, minor) = gradleVersion?.split('.')?.let { (it.getOrNull(0)?.toIntOrNull() ?: 8) to (it.getOrNull(1)?.toIntOrNull() ?: 0) }
                ?: (8 to 11)
            val maxForGradle = when {
                major < 5 -> 8
                major < 7 -> 11
                major == 7 && minor < 3 -> 11
                major == 7 -> 17
                major == 8 && minor < 5 -> 17
                major == 8 && minor < 8 -> 21
                major == 8 && minor < 10 -> 22
                major == 8 && minor < 14 -> 23
                else -> 24
            }
            // AGP 8 needs Java 17 to run; AGP 7 needs 11. Gradle 8 implies the former in practice.
            val minForBuild = when {
                major >= 8 -> 17
                major == 7 -> 11
                else -> 8
            }
            val asked = scripts.flatMap { text ->
                JAVA_ASK.findAll(text).mapNotNull { m -> m.groupValues.drop(1).firstOrNull { it.isNotEmpty() } }
            }.mapNotNull { it.removePrefix("1_").removePrefix("1.").substringBefore('_').toIntOrNull() }
            val wanted = (asked.maxOrNull() ?: minForBuild).coerceAtLeast(minForBuild)
            // Only the LTS releases are worth installing; round up to the next one the Gradle can run.
            val lts = listOf(8, 11, 17, 21).firstOrNull { it >= wanted } ?: 21
            return lts.coerceAtMost(maxForGradle.coerceAtLeast(minForBuild)).coerceAtLeast(minForBuild)
        }

        private val GRADLE_VERSION = Regex("""gradle-(\d+\.\d+(?:\.\d+)?)-""")
        private val JAVA_ASK = Regex(
            """JavaLanguageVersion\.of\((\d+)\)|jvmToolchain\((\d+)\)|JavaVersion\.VERSION_(\d+(?:_\d+)?)|JvmTarget\.JVM_(\d+(?:_\d+)?)""",
        )
    }
}
