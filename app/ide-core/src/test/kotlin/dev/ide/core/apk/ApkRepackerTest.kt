package dev.ide.core.apk

import dev.ide.android.support.tools.Aapt2
import dev.ide.android.support.tools.Aapt2CompileResult
import dev.ide.android.support.tools.AndroidSdk
import dev.ide.android.support.tools.ApkSigner
import dev.ide.android.support.tools.ToolResult
import dev.ide.testkit.withTempDir
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The repackager merges a linked APK with the verbatim files and reads the manifest's SDK levels. */
class ApkRepackerTest {

    private fun fakeRepacker(): ApkRepacker {
        val aapt2 = object : Aapt2 {
            override fun compile(resDirs: List<Path>, outDir: Path, crunch: Boolean): Aapt2CompileResult =
                Aapt2CompileResult(emptyList(), ToolResult.fail("no aapt2 in this test"))

            override fun link(
                compiled: List<Path>,
                manifest: Path,
                androidJar: Path,
                customPackage: String,
                extraPackages: List<String>,
                minSdk: Int,
                targetSdk: Int,
                genJavaDir: Path,
                outApk: Path,
                versionCode: Int?,
                versionName: String?,
                nonFinalIds: Boolean,
                proguardRules: Path?,
                protoFormat: Boolean,
                overlays: List<Path>,
                rTxt: Path?,
                includes: List<Path>,
                packageId: Int?,
                stableIds: Path?,
                emitIds: Path?,
            ): ToolResult = ToolResult.fail("no aapt2 in this test")
        }
        val signer = ApkSigner { _, _, _ -> ToolResult.ok() }
        val sdk = AndroidSdk(
            androidJar = Path.of("android.jar"),
            buildToolsDir = Path.of("build-tools"),
        )
        return ApkRepacker(aapt2, signer, sdk)
    }

    private fun zipWithEntries(path: Path, entries: Map<String, ByteArray>) {
        ZipOutputStream(FileOutputStream(path.toFile())).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }

    @Test
    fun mergeKeepsLinkedResourcesAndAddsVerbatimFiles() = withTempDir { root ->
        val linked = root.resolve("resources.ap_")
        zipWithEntries(
            linked,
            mapOf(
                "AndroidManifest.xml" to byteArrayOf(1, 2, 3),
                "resources.arsc" to byteArrayOf(4, 5, 6),
                "res/layout/main.xml" to byteArrayOf(7, 8, 9),
            ),
        )
        val srcMain = root.resolve("app/src/main")
        srcMain.resolve("assets").createDirectories()
        srcMain.resolve("assets/a.txt").writeText("hello")
        srcMain.resolve("lib/arm64-v8a").createDirectories()
        Files.write(srcMain.resolve("lib/arm64-v8a/libx.so"), byteArrayOf(0x7F, 0x45, 0x4C, 0x46))
        Files.write(srcMain.resolve("classes.dex"), "dex".toByteArray(Charsets.UTF_8))
        srcMain.resolve("res").createDirectories()
        Files.write(srcMain.resolve("res/should-not-merge.xml"), "<x/>".toByteArray(Charsets.UTF_8))

        val out = root.resolve("merged.apk")
        val log = fakeRepacker().mergeIntoApk(linked, srcMain, out)

        ZipFile(out.toFile()).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toSet()
            assertTrue("AndroidManifest.xml" in names, names.toString())
            assertTrue("resources.arsc" in names, names.toString())
            assertTrue("res/layout/main.xml" in names, names.toString())
            assertTrue("classes.dex" in names, names.toString())
            assertTrue("assets/a.txt" in names, names.toString())
            assertTrue("lib/arm64-v8a/libx.so" in names, names.toString())
            assertTrue("res/should-not-merge.xml" !in names, names.toString())
            val so = zip.getEntry("lib/arm64-v8a/libx.so")
            assertEquals(ZipEntry.STORED, so.method, "native libraries stay uncompressed for alignment")
        }
        assertTrue(log.isEmpty(), log.toString())
    }

    @Test
    fun parseSdkVersionsReadsManifest() {
        val repacker = fakeRepacker()
        assertEquals(
            24 to 35,
            repacker.parseSdkVersions(
                "<manifest><uses-sdk android:minSdkVersion=\"24\" android:targetSdkVersion=\"35\" /></manifest>",
            ),
        )
        assertEquals(21 to 34, repacker.parseSdkVersions("<manifest></manifest>"))
    }

    @Test
    fun rebuildRefusesNonDecodedProjects() = withTempDir { root ->
        val plain = root.resolve("plain")
        plain.createDirectories()
        val outcome = fakeRepacker().rebuild(plain, root.resolve("out.apk"), debugSigningForTest())
        assertTrue(outcome is ApkRepacker.Outcome.Failed, outcome.toString())
        assertTrue((outcome as ApkRepacker.Outcome.Failed).message.contains("not made by opening an APK"), outcome.message)
    }

    private fun debugSigningForTest() = dev.ide.android.support.tools.SigningConfig(
        Path.of("debug.keystore"),
        dev.ide.android.support.tools.DebugKeystore.STORE_PASS,
        dev.ide.android.support.tools.DebugKeystore.KEY_ALIAS,
        dev.ide.android.support.tools.DebugKeystore.KEY_PASS,
    )
}
