package dev.ide.core.apk

import dev.ide.testkit.withTempDir
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Builds a minimal APK by hand — a binary AndroidManifest.xml (AXML) plus a few entries — so the
 * inspector is tested against real AXML bytes, not a fixture checked into the tree.
 */
class ApkInspectorTest {

    @Test
    fun readsPackageVersionPermissionsAndSdk() {
        withTempDir("apk-inspector") { dir ->
            val apk = dir.resolve("test.apk")
            ZipOutputStream(Files.newOutputStream(apk)).use { zip ->
                zip.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zip.write(minimalManifest())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("classes.dex"))
                zip.write(ByteArray(100) { 7 })
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("res/layout/main.xml"))
                zip.write(ByteArray(50) { 3 })
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("assets/data.txt"))
                zip.write(ByteArray(10) { 1 })
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("lib/arm64-v8a/libfoo.so"))
                zip.write(ByteArray(20) { 2 })
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("META-INF/app.kotlin_module"))
                zip.write(ByteArray(5))
                zip.closeEntry()
            }
            val info = ApkInspector.inspect(apk)
            assertNotNull(info)
            assertEquals("com.example.test", info.packageName)
            assertEquals("1.0", info.versionName)
            assertEquals(42L, info.versionCode)
            assertEquals(24, info.minSdk)
            assertEquals(34, info.targetSdk)
            assertEquals(1, info.permissions.size)
            assertEquals("android.permission.INTERNET", info.permissions[0].name)
            assertTrue(info.permissions[0].explanation.contains("internet", ignoreCase = true))
            assertEquals(1, info.dexCount)
            assertEquals(listOf("libfoo.so (arm64-v8a)"), info.nativeLibraries)
            assertEquals(listOf("app"), info.kotlinModules)
            val labels = info.sizeParts.map { it.label }
            assertTrue("App code" in labels)
            assertTrue("Resources" in labels)
            assertTrue("Assets" in labels)
            assertTrue("Native libraries" in labels)
            assertTrue(info.totalBytes > 0)
        }
    }

    @Test
    fun zipWithoutManifestIsNull() {
        withTempDir("apk-inspector-no-manifest") { dir ->
            val apk = dir.resolve("empty.apk")
            ZipOutputStream(Files.newOutputStream(apk)).use { zip ->
                zip.putNextEntry(ZipEntry("classes.dex"))
                zip.write(ByteArray(10))
                zip.closeEntry()
            }
            assertNull(ApkInspector.inspect(apk))
        }
    }

    @Test
    fun unknownPermissionGetsTheFallbackLine() {
        assertTrue(
            ApkInspector.explainPermission("com.example.CUSTOM").contains("check what it does")
        )
    }

    // ---- minimal AXML builder -------------------------------------------------------------

    private fun minimalManifest(): ByteArray {
        val strings = listOf(
            "manifest", "package", "com.example.test", "versionCode", "versionName", "1.0",
            "uses-permission", "name", "android.permission.INTERNET",
            "uses-sdk", "minSdkVersion", "targetSdkVersion",
        )
        val pool = stringPool(strings)
        val manifestEl = startElement(0, strings, listOf(
            Attr(1, AttrValue.Str(2)), Attr(3, AttrValue.Int(42)), Attr(4, AttrValue.Str(5)),
        ))
        val permissionEl = startElement(6, strings, listOf(Attr(7, AttrValue.Str(8))))
        val sdkEl = startElement(9, strings, listOf(Attr(10, AttrValue.Int(24)), Attr(11, AttrValue.Int(34))))
        val body = pool + manifestEl + permissionEl + sdkEl
        val total = 8 + body.size
        val out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        out.putShort(0x0003)
        out.putShort(8)
        out.putInt(total)
        out.put(body)
        return out.array()
    }

    private sealed interface AttrValue {
        data class Str(val index: Int) : AttrValue
        data class Int(val value: Int) : AttrValue
    }

    private data class Attr(val nameIndex: Int, val value: AttrValue)

    private fun stringPool(strings: List<String>): ByteArray {
        val data = ByteArrayOutputStream()
        val offsets = ArrayList<Int>()
        for (s in strings) {
            offsets += data.size()
            val bytes = s.toByteArray(Charsets.UTF_8)
            data.write(bytes.size)
            data.write(bytes.size)
            data.write(bytes)
            data.write(0)
        }
        val stringsStart = 28 + 4 * strings.size
        val total = stringsStart + data.size()
        val out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        out.putShort(0x0001)
        out.putShort(28)
        out.putInt(total)
        out.putInt(strings.size)
        out.putInt(0) // styleCount
        out.putInt(0x100) // UTF-8 flag
        out.putInt(stringsStart)
        out.putInt(0) // stylesStart
        offsets.forEach { out.putInt(it) }
        out.put(data.toByteArray())
        return out.array()
    }

    private fun startElement(nameIndex: Int, strings: List<String>, attrs: List<Attr>): ByteArray {
        val total = 36 + 20 * attrs.size
        val out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        out.putShort(0x0102)
        out.putShort(16)
        out.putInt(total)
        out.putInt(1) // lineNumber
        out.putInt(-1) // comment
        out.putInt(-1) // ns
        out.putInt(nameIndex)
        out.putShort(36) // attributeStart
        out.putShort(20) // attributeSize
        out.putShort(attrs.size)
        out.putShort(0) // idIndex
        out.putShort(0) // classIndex
        out.putShort(0) // styleIndex
        for (attr in attrs) {
            out.putInt(-1) // ns
            out.putInt(attr.nameIndex)
            out.putInt(-1) // rawValue
            out.putShort(8) // typed value size
            out.put(0) // zero
            when (val v = attr.value) {
                is AttrValue.Str -> {
                    out.put(0x03) // TYPE_STRING
                    out.putInt(v.index)
                }
                is AttrValue.Int -> {
                    out.put(0x10) // TYPE_INT_DEC
                    out.putInt(v.value)
                }
            }
        }
        return out.array()
    }
}
