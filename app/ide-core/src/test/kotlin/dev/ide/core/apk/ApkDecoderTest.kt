package dev.ide.core.apk

import dev.ide.testkit.withTempDir
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** An APK decodes into a readable, editable project. */
class ApkDecoderTest {

    private fun sampleApk(dir: Path): Path {
        val apk = dir.resolve("sample.apk")
        ZipOutputStream(FileOutputStream(apk.toFile())).use { zip ->
            fun entry(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            entry(
                "AndroidManifest.xml",
                buildAxml(
                    AxmlNode(
                        "manifest",
                        attrs = listOf(
                            AxmlAttr("package", stringValue = "com.example.app"),
                            AxmlAttr("versionCode", ns = TEST_ANDROID_NS, dataType = 0x10, intData = 3),
                        ),
                        children = listOf(
                            AxmlNode(
                                "application",
                                attrs = listOf(AxmlAttr("label", ns = TEST_ANDROID_NS, stringValue = "Sample")),
                            ),
                        ),
                    ),
                ),
            )
            entry(
                "resources.arsc",
                buildArsc(
                    globalStrings = listOf("Sample"),
                    types = listOf(
                        ArscTypeSpec("string", listOf(ArscSimpleEntry("app_name", 0x03, 0))),
                    ),
                ),
            )
            entry(
                "res/layout/activity_main.xml",
                buildAxml(
                    AxmlNode(
                        "LinearLayout",
                        attrs = listOf(
                            AxmlAttr("orientation", ns = TEST_ANDROID_NS, stringValue = "vertical"),
                        ),
                        children = listOf(
                            AxmlNode(
                                "TextView",
                                attrs = listOf(
                                    AxmlAttr("text", ns = TEST_ANDROID_NS, dataType = 0x01, intData = 0x7f010000),
                                ),
                            ),
                        ),
                    ),
                ),
            )
            entry("res/drawable/ic_launcher.png", byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47))
            entry("assets/data.txt", "hello".toByteArray(Charsets.UTF_8))
            entry("lib/arm64-v8a/libnative.so", byteArrayOf(0x7F, 0x45, 0x4C, 0x46))
            entry("classes.dex", "dex\n035".toByteArray(Charsets.UTF_8))
            entry("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\n".toByteArray(Charsets.UTF_8))
        }
        return apk
    }

    @Test
    fun decodesApkIntoReadableProject() = withTempDir { root ->
        val apk = sampleApk(root)
        val target = root.resolve("decoded")
        val result = ApkDecoder.decode(apk, target)

        assertEquals("com.example.app", result.packageName)
        assertTrue(result.decodedXml.contains("app/src/main/AndroidManifest.xml"), result.decodedXml.toString())
        assertTrue(result.decodedXml.contains("app/src/main/res/layout/activity_main.xml"), result.decodedXml.toString())
        assertTrue(result.valuesFiles.contains("app/src/main/res/values/strings.xml"), result.valuesFiles.toString())
        assertTrue(result.copied.contains("classes.dex"), result.copied.toString())
        assertTrue(result.copied.contains("assets/data.txt"), result.copied.toString())
        assertTrue(result.copied.contains("lib/arm64-v8a/libnative.so"), result.copied.toString())
        assertTrue(result.skipped.any { it.startsWith("META-INF/") }, result.skipped.toString())

        val manifest = target.resolve("app/src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("<manifest package=\"com.example.app\""), manifest)
        val layout = target.resolve("app/src/main/res/layout/activity_main.xml").readText()
        assertTrue(layout.contains("<LinearLayout android:orientation=\"vertical\">"), layout)
        assertTrue(layout.contains("android:text=\"@string/app_name\""), layout)
        val strings = target.resolve("app/src/main/res/values/strings.xml").readText()
        assertTrue(strings.contains("<string name=\"app_name\">Sample</string>"), strings)
        assertTrue(target.resolve("app/src/main/res/drawable/ic_launcher.png").exists())
        assertTrue(target.resolve("app/src/main/classes.dex").exists())
        assertTrue(target.resolve(ApkDecoder.MARKER_FILE).exists())
        assertTrue(ApkDecoder.isDecodedProject(target))
        assertEquals("com.example.app", ApkDecoder.decodedPackageName(target))

        val readme = target.resolve("README.md").readText()
        assertTrue(readme.contains("no smali editing"), readme)
        assertTrue(target.resolve("settings.gradle.kts").exists())
        assertTrue(target.resolve("app/build.gradle.kts").exists())
    }

    @Test
    fun refusesApkWithoutManifest() = withTempDir { root ->
        val apk = root.resolve("empty.apk")
        ZipOutputStream(FileOutputStream(apk.toFile())).use { zip ->
            zip.putNextEntry(ZipEntry("classes.dex"))
            zip.write(byteArrayOf(1, 2, 3))
            zip.closeEntry()
        }
        assertFailsWith<IllegalArgumentException> {
            ApkDecoder.decode(apk, root.resolve("decoded"))
        }
    }

    @Test
    fun nonDecodedDirectoryIsNotDecoded() = withTempDir { root ->
        Files.createDirectories(root.resolve("plain"))
        assertFalse(ApkDecoder.isDecodedProject(root.resolve("plain")))
        assertEquals(null, ApkDecoder.decodedPackageName(root.resolve("plain")))
    }
}
