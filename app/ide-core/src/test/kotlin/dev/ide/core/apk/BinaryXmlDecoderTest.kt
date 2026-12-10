package dev.ide.core.apk

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Binary XML decodes back to the readable text aapt2 can re-link. */
class BinaryXmlDecoderTest {

    @Test
    fun decodesManifestWithPackageAndVersionCode() {
        val bytes = buildAxml(
            AxmlNode(
                "manifest",
                attrs = listOf(
                    AxmlAttr("package", stringValue = "com.example.app"),
                    AxmlAttr("versionCode", ns = TEST_ANDROID_NS, dataType = 0x10, intData = 42),
                    AxmlAttr("versionName", ns = TEST_ANDROID_NS, stringValue = "1.0"),
                ),
                children = listOf(
                    AxmlNode(
                        "application",
                        attrs = listOf(AxmlAttr("label", ns = TEST_ANDROID_NS, stringValue = "My App")),
                        children = listOf(
                            AxmlNode(
                                "activity",
                                attrs = listOf(AxmlAttr("name", ns = TEST_ANDROID_NS, stringValue = ".MainActivity")),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val text = BinaryXmlDecoder.decode(bytes)
        assertTrue(text != null, "expected decoded text, got null")
        assertTrue(text.contains("<manifest package=\"com.example.app\" android:versionCode=\"42\" android:versionName=\"1.0\">"), text)
        assertTrue(text.contains("<application android:label=\"My App\">"), text)
        assertTrue(text.contains("<activity android:name=\".MainActivity\" />"), text)
        assertTrue(text.contains("</manifest>"), text)
        assertTrue(text.startsWith("<?xml version=\"1.0\" encoding=\"utf-8\"?>"), text)
    }

    @Test
    fun decodesTextNodesInline() {
        val bytes = buildAxml(
            AxmlNode(
                "resources",
                children = listOf(
                    AxmlNode(
                        "string",
                        attrs = listOf(AxmlAttr("name", stringValue = "hello")),
                        text = "Hello World",
                    ),
                ),
            ),
        )
        val text = BinaryXmlDecoder.decode(bytes)
        assertTrue(text != null)
        assertTrue(text.contains("<string name=\"hello\">Hello World</string>"), text)
    }

    @Test
    fun formatsTypedValues() {
        val bytes = buildAxml(
            AxmlNode(
                "view",
                attrs = listOf(
                    AxmlAttr("width", ns = TEST_ANDROID_NS, dataType = 0x05, intData = (16 shl 8) or 1), // 16dp
                    AxmlAttr("ratio", ns = TEST_ANDROID_NS, dataType = 0x05, intData = (192 shl 8) or (1 shl 4) or 1), // 1.5dp
                    AxmlAttr("tint", ns = TEST_ANDROID_NS, dataType = 0x1c, intData = 0xFF112233.toInt()), // #ff112233
                    AxmlAttr("enabled", ns = TEST_ANDROID_NS, dataType = 0x12, intData = 1), // true
                    AxmlAttr("weight", ns = TEST_ANDROID_NS, dataType = 0x04, intData = java.lang.Float.floatToIntBits(2.5f)),
                    AxmlAttr("flags", ns = TEST_ANDROID_NS, dataType = 0x11, intData = 255), // 0x000000ff
                    AxmlAttr("label", ns = TEST_ANDROID_NS, dataType = 0x01, intData = 0x7f010000), // @string/app_name
                    AxmlAttr("style", ns = TEST_ANDROID_NS, dataType = 0x02, intData = 0x7f040000), // ?attr/textColor
                ),
            ),
        )
        val text = BinaryXmlDecoder.decode(bytes) { id ->
            when (id) {
                0x7f010000 -> "@string/app_name"
                0x7f040000 -> "@attr/textColor"
                else -> null
            }
        }
        assertTrue(text != null)
        assertTrue(text.contains("android:width=\"16dp\""), text)
        assertTrue(text.contains("android:ratio=\"1.5dp\""), text)
        assertTrue(text.contains("android:tint=\"#ff112233\""), text)
        assertTrue(text.contains("android:enabled=\"true\""), text)
        assertTrue(text.contains("android:weight=\"2.5\""), text)
        assertTrue(text.contains("android:flags=\"0x000000ff\""), text)
        assertTrue(text.contains("android:label=\"@string/app_name\""), text)
        assertTrue(text.contains("android:style=\"?attr/textColor\""), text)
    }

    @Test
    fun unknownReferencesStayHex() {
        val bytes = buildAxml(
            AxmlNode(
                "view",
                attrs = listOf(AxmlAttr("label", ns = TEST_ANDROID_NS, dataType = 0x01, intData = 0x7f010000)),
            ),
        )
        val text = BinaryXmlDecoder.decode(bytes)
        assertTrue(text != null)
        assertTrue(text.contains("android:label=\"@0x7f010000\""), text)
    }

    @Test
    fun returnsNullForGarbage() {
        assertNull(BinaryXmlDecoder.decode(byteArrayOf(1, 2, 3)))
        assertNull(BinaryXmlDecoder.decode("not xml at all".toByteArray(Charsets.UTF_8)))
        assertNull(BinaryXmlDecoder.decode(byteArrayOf()))
    }

    @Test
    fun formatTypedValueHandlesColorsAndFractions() {
        // Exercised directly: the same formatter the arsc decoder shares.
        assertEquals(
            "#ff112233",
            BinaryXmlDecoder.formatTypedValue(0x1c, 0xFF112233u, 0xFFFFFFFFu, emptyList()) { null },
        )
        assertEquals(
            "50%",
            BinaryXmlDecoder.formatTypedValue(0x06, ((50 shl 8) or 0).toUInt(), 0xFFFFFFFFu, emptyList()) { null },
        )
    }
}
