package dev.ide.core.apk

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.zip.ZipFile
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.name
import kotlin.io.path.writeText

/**
 * An APK → an editable Bench-B project, for "Open an APK as a project".
 *
 * Pure Kotlin, no apktool and no new dependency: the APK is a zip, its manifest and the XML files under
 * `res/` are binary XML ([BinaryXmlDecoder]), its values live in `resources.arsc` ([ArscDecoder]), and
 * everything else the app needs at runtime — assets, native libraries, dex files — is copied verbatim. The result is a
 * Bench-B project you can browse and edit, and rebuild with [ApkRepacker] through the one-tap chain.
 *
 * Honest limits (also written into the project's README, so nobody discovers them by surprise):
 * - The dex files are carried through unchanged: there is no smali editing in v1. Edit the resources and
 *   the manifest, then rebuild; the code stays exactly as it was.
 * - Config-specific values (a translated string, a night-mode color) keep only the first entry found.
 * - The decoded layout is Bench-B's own format, not apktool's: aapt2 re-links it from the decoded text.
 */
object ApkDecoder {

    /** What one decode produced, for the UI and for [ApkRepacker]. */
    data class DecodedApk(
        /** The project directory the APK was decoded into. */
        val projectDir: Path,
        /** The package name read from the decoded manifest, or null when it could not be read. */
        val packageName: String?,
        /** Decoded XML files written (manifest + layouts + …), by relative path. */
        val decodedXml: List<String>,
        /** Values files written from `resources.arsc`, by relative path. */
        val valuesFiles: List<String>,
        /** Entries copied verbatim (assets, native libraries, dex), by zip entry name. */
        val copied: List<String>,
        /** Entries skipped (signatures, Kotlin metadata), by zip entry name. */
        val skipped: List<String>,
        /** Plain-language notes about anything that was dropped or approximated. */
        val notes: List<String>,
    )

    /** The marker file written into every decoded project; [ApkRepacker] and the UI look for it. */
    const val MARKER_FILE = ".benchb-decoded"

    /** The manifest entry name inside every APK. */
    const val MANIFEST_ENTRY = "AndroidManifest.xml"

    /** True when [projectDir] is a decoded-APK project (has the marker). */
    fun isDecodedProject(projectDir: Path): Boolean = projectDir.resolve(MARKER_FILE).exists()

    /** The package name recorded in the marker, or null when this is not a decoded project. */
    fun decodedPackageName(projectDir: Path): String? {
        val marker = projectDir.resolve(MARKER_FILE)
        if (!marker.exists()) return null
        return runCatching {
            marker.toFile().readLines().firstOrNull { it.startsWith("package=") }?.removePrefix("package=")
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /**
     * Decode [apk] into [targetDir] (created when missing; must be empty or absent) and return the report.
     * Throws [IllegalArgumentException] when the file is not an APK, [java.io.IOException] on read/write
     * failures.
     */
    fun decode(apk: Path, targetDir: Path): DecodedApk {
        require(apk.toFile().isFile) { "Not a file: ${apk.name}" }
        ZipFile(apk.toFile()).use { zip ->
            val manifestEntry = zip.getEntry(MANIFEST_ENTRY)
                ?: throw IllegalArgumentException("Not an APK: no AndroidManifest.xml inside.")
            targetDir.createDirectories()
            val decodedXml = ArrayList<String>()
            val copied = ArrayList<String>()
            val skipped = ArrayList<String>()
            val notes = ArrayList<String>()

            // resources.arsc first: its ids resolve `@0x…` references in every decoded XML file.
            val arscBytes = zip.getEntry("resources.arsc")?.let { zip.getInputStream(it).readAllBytes() }
            val arsc = arscBytes?.let { ArscDecoder(it) }
            val resolveRef: (Int) -> String? = { id -> arsc?.resolve(id) }
            if (arsc == null) {
                notes += "No resources.arsc found: resource ids in the decoded XML stay as @0x… hex."
            }

            // Manifest: decoded first, because the package name goes into the marker and the README.
            val manifestBytes = zip.getInputStream(manifestEntry).readAllBytes()
            val manifestText = BinaryXmlDecoder.decode(manifestBytes, resolveRef)
                ?: throw IllegalArgumentException("The manifest inside this APK is not readable binary XML.")
            val appDir = targetDir.resolve("app")
            val manifestPath = appDir.resolve("src/main/AndroidManifest.xml")
            manifestPath.parent.createDirectories()
            manifestPath.writeText(manifestText)
            decodedXml += "app/src/main/AndroidManifest.xml"
            val packageName = Regex("""package="([^"]+)""").find(manifestText)?.groupValues?.getOrNull(1)

            // Values from resources.arsc.
            val valuesFiles = ArrayList<String>()
            arsc?.valuesXml()?.forEach { (file, text) ->
                val valuesPath = appDir.resolve("src/main/res/values/$file")
                valuesPath.parent.createDirectories()
                valuesPath.writeText(text)
                valuesFiles += "app/src/main/res/values/$file"
            }
            if (arsc != null && arsc.skippedTypes.isNotEmpty()) {
                val summary = arsc.skippedTypes.entries.joinToString(", ") { (type, count) -> "$count $type" }
                notes += "Some resource entries have no text form and were not decoded ($summary)."
            }

            // Everything else in the zip.
            val entries = zip.entries().asSequence().toList()
            for (entry in entries) {
                if (entry.isDirectory) continue
                val name = entry.name
                when {
                    name == MANIFEST_ENTRY || name == "resources.arsc" -> Unit // handled above
                    name.startsWith("META-INF/") -> skipped += name
                    name.startsWith("kotlin/") -> skipped += name
                    name.startsWith("res/values/") && name.endsWith(".xml") -> {
                        // The compiled values live in resources.arsc; the generated files above replace them.
                        skipped += name
                    }
                    name.startsWith("res/") && name.endsWith(".xml") -> {
                        val bytes = zip.getInputStream(entry).readAllBytes()
                        val text = BinaryXmlDecoder.decode(bytes, resolveRef)
                        val out = appDir.resolve("src/main/$name")
                        if (text != null) {
                            out.parent.createDirectories()
                            out.writeText(text)
                            decodedXml += "app/src/main/$name"
                        } else {
                            // A compiled binary that is not XML after all (e.g. a .9.png misnamed):
                            // keep the bytes rather than dropping the file.
                            copyEntry(zip, entry, out)
                            copied += name
                            notes += "$name was not readable XML, so it was copied as-is."
                        }
                    }
                    name.startsWith("res/") || name.startsWith("assets/") ||
                        name.startsWith("lib/") || name.endsWith(".dex") -> {
                        copyEntry(zip, entry, appDir.resolve("src/main/$name"))
                        copied += name
                    }
                    else -> skipped += name
                }
            }

            writeMarker(targetDir, packageName, apk.name)
            writeReadme(targetDir, packageName, decodedXml.size, valuesFiles.size, copied.size, notes)
            writeScaffold(targetDir, packageName)
            return DecodedApk(
                projectDir = targetDir,
                packageName = packageName,
                decodedXml = decodedXml,
                valuesFiles = valuesFiles,
                copied = copied,
                skipped = skipped,
                notes = notes,
            )
        }
    }

    private fun copyEntry(zip: ZipFile, entry: java.util.zip.ZipEntry, out: Path) {
        out.parent.createDirectories()
        zip.getInputStream(entry).use { input ->
            Files.copy(input, out, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun writeMarker(targetDir: Path, packageName: String?, sourceApk: String) {
        val lines = buildList {
            add("format=1")
            add("package=${packageName ?: ""}")
            add("sourceApk=$sourceApk")
            add("decodedAt=${System.currentTimeMillis()}")
        }
        targetDir.resolve(MARKER_FILE).writeText(lines.joinToString("\n") + "\n")
    }

    private fun writeReadme(
        targetDir: Path,
        packageName: String?,
        xmlCount: Int,
        valuesCount: Int,
        copiedCount: Int,
        notes: List<String>,
    ) {
        val text = buildString {
            appendLine("# Decoded APK project")
            appendLine()
            appendLine("This project was made by opening an APK in Bench-B. The manifest and $xmlCount XML files")
            appendLine("were decoded into readable text, $valuesCount values files were rebuilt from resources.arsc,")
            appendLine("and $copiedCount files (assets, native libraries, dex code) were copied as-is.")
            if (packageName != null) appendLine("Package: $packageName")
            appendLine()
            appendLine("## What you can do")
            appendLine()
            appendLine("- Edit the manifest, layouts and values, then rebuild with the one-tap build chain.")
            appendLine("- The rebuild re-links the decoded resources and re-signs the APK.")
            appendLine()
            appendLine("## What you cannot do (yet)")
            appendLine()
            appendLine("- The app's code (dex files) is carried through unchanged: there is no smali editing in")
            appendLine("  this version, so code changes are not possible from this project.")
            appendLine("- Config-specific values (a translated string, a night-mode color) keep only the")
            appendLine("  first entry found — the project is the default configuration.")
            appendLine("- This layout is Bench-B's own decoded format, not apktool's.")
            if (notes.isNotEmpty()) {
                appendLine()
                appendLine("## Notes")
                appendLine()
                notes.forEach { appendLine("- $it") }
            }
        }
        targetDir.resolve("README.md").writeText(text)
    }

    private fun writeScaffold(targetDir: Path, packageName: String?) {
        // A minimal Gradle scaffold so the project opens like any other Bench-B project. It deliberately
        // has no android plugin: a normal Gradle build would have nothing to compile, so the preflight
        // check blocks it and the UI routes decoded projects to the repackager instead.
        val projectName = (packageName?.substringAfterLast('.') ?: "decoded-apk")
            .filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifEmpty { "decoded-apk" }
        targetDir.resolve("settings.gradle.kts").writeText(
            """
            pluginManagement {
                repositories {
                    google()
                    mavenCentral()
                    gradlePluginPortal()
                }
            }
            dependencyResolutionManagement {
                repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
                repositories {
                    google()
                    mavenCentral()
                }
            }
            rootProject.name = "$projectName"
            include(":app")
            """.trimIndent() + "\n",
        )
        targetDir.resolve("app/build.gradle.kts").writeText(
            """
            // Decoded APK project — see README.md.
            // This build file intentionally has no android plugin: the project is rebuilt by the
            // Bench-B repackager (aapt2 link + re-sign), not by a Gradle build.
            """.trimIndent() + "\n",
        )
        // Keep the module visible in the tree even when the APK had no resources at all.
        targetDir.resolve("app/src/main").createDirectories()
    }
}
