package dev.ide.core.apk

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `resources.arsc` resolves ids to `@type/name` and rebuilds the values files. */
class ArscDecoderTest {

    private fun sampleArsc(): ByteArray = buildArsc(
        globalStrings = listOf("Hello World", "My App"),
        types = listOf(
            ArscTypeSpec(
                "string",
                listOf(
                    ArscSimpleEntry("app_name", 0x03, 1),
                    ArscSimpleEntry("hello", 0x03, 0),
                ),
            ),
            ArscTypeSpec(
                "color",
                listOf(ArscSimpleEntry("accent", 0x1c, 0xFF112233.toInt())),
            ),
            ArscTypeSpec(
                "dimen",
                listOf(ArscSimpleEntry("margin", 0x05, (16 shl 8) or 1)),
            ),
            ArscTypeSpec(
                "bool",
                listOf(ArscSimpleEntry("flag", 0x12, 1)),
            ),
            ArscTypeSpec(
                "attr",
                listOf(ArscSimpleEntry("textColor", 0x10, 0)),
            ),
            ArscTypeSpec(
                "style",
                listOf(
                    ArscComplexEntry(
                        "AppTheme",
                        parent = 0,
                        items = listOf(ArscMapItem(0x7f050000, 0x1c, 0xFF112233.toInt())),
                    ),
                ),
            ),
        ),
    )

    @Test
    fun resolvesAppIdsToTypeAndName() {
        val decoder = ArscDecoder(sampleArsc())
        assertEquals("@string/app_name", decoder.resolve(0x7f010000))
        assertEquals("@string/hello", decoder.resolve(0x7f010001))
        assertEquals("@color/accent", decoder.resolve(0x7f020000))
        assertEquals("@dimen/margin", decoder.resolve(0x7f030000))
        assertEquals("@attr/textColor", decoder.resolve(0x7f050000))
        assertEquals("@style/AppTheme", decoder.resolve(0x7f060000))
    }

    @Test
    fun frameworkIdsDoNotResolve() {
        val decoder = ArscDecoder(sampleArsc())
        assertNull(decoder.resolve(0x01010000))
        assertNull(decoder.resolve(0x7f090000))
    }

    @Test
    fun valuesXmlRebuildsStringsColorsDimensAndBools() {
        val decoder = ArscDecoder(sampleArsc())
        val files = decoder.valuesXml()
        val strings = files["strings.xml"]
        assertTrue(strings != null)
        assertTrue(strings.contains("<string name=\"app_name\">My App</string>"), strings)
        assertTrue(strings.contains("<string name=\"hello\">Hello World</string>"), strings)
        val colors = files["colors.xml"]
        assertTrue(colors != null)
        assertTrue(colors.contains("<color name=\"accent\">#ff112233</color>"), colors)
        val dimens = files["dimens.xml"]
        assertTrue(dimens != null)
        assertTrue(dimens.contains("<dimen name=\"margin\">16dp</dimen>"), dimens)
        val bools = files["bools.xml"]
        assertTrue(bools != null)
        assertTrue(bools.contains("<bool name=\"flag\">true</bool>"), bools)
    }

    @Test
    fun valuesXmlRebuildsStylesWithItems() {
        val decoder = ArscDecoder(sampleArsc())
        val styles = decoder.valuesXml()["styles.xml"]
        assertTrue(styles != null)
        assertTrue(styles.contains("<style name=\"AppTheme\">"), styles)
        assertTrue(styles.contains("<item name=\"textColor\">#ff112233</item>"), styles)
    }

    @Test
    fun garbageTableDecodesToNothing() {
        val decoder = ArscDecoder(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
        assertTrue(decoder.valuesByType.isEmpty())
        assertNull(decoder.resolve(0x7f010000))
        assertTrue(decoder.valuesXml().isEmpty())
    }

    @Test
    fun stringValuesEscapeApostrophesForAapt2() {
        val arsc = buildArsc(
            globalStrings = listOf("Bob's app"),
            types = listOf(
                ArscTypeSpec("string", listOf(ArscSimpleEntry("title", 0x03, 0))),
            ),
        )
        val strings = ArscDecoder(arsc).valuesXml()["strings.xml"]
        assertTrue(strings != null)
        assertTrue(strings.contains("<string name=\"title\">Bob\\'s app</string>"), strings)
    }
}
