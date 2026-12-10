package dev.ide.core.apk

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * `resources.arsc` → readable values, for the APK-as-project decoder.
 *
 * The resource table maps the numeric ids an APK's binary XML uses (`0xPPTTEEEE`) to type + entry names,
 * and holds the app's own values (strings, colors, dimensions, styles, arrays, …). This parses it —
 * package headers, type/key string pools, type chunks and their entries (simple values and complex
 * "bag" entries for styles and arrays) — so the decoder can write real `res/values/*.xml` files and
 * resolve `@0x7f…` references in the decoded XML back to `@type/name`.
 *
 * It never executes anything and never throws on a malformed table: what parsed so far is what you get.
 * Config-specific variants (e.g. a translated string) keep only the first entry found — the decoded
 * project is the default configuration, and the README the decoder writes says so.
 */
class ArscDecoder(bytes: ByteArray) {

    /** One decoded value: its type and name, its text, and — for styles/arrays — its items. */
    data class ArscValue(
        val type: String,
        val name: String,
        val text: String,
        /** The parent style (`@style/…`), for styles; null otherwise. */
        val parent: String? = null,
        /** Style items (`item name` → value) or array items (empty name → value), in order. */
        val items: List<Pair<String, String>>? = null,
    )

    /** Every value the table held, grouped by type name (`string`, `color`, `style`, …). */
    val valuesByType: Map<String, List<ArscValue>>

    /** Types whose entries were seen but not decoded into values (e.g. `attr` declarations). */
    val skippedTypes: Map<String, Int>

    /** `(packageId, typeId, entryId)` → `type/name` for the app packages in this table. */
    private val names = LinkedHashMap<Triple<Int, Int, Int>, String>()

    /** `(packageId, typeId)` → type name, for resolving references. */
    private val typeNames = LinkedHashMap<Pair<Int, Int>, String>()

    init {
        val parsedValues = LinkedHashMap<String, MutableList<ArscValue>>()
        val skipped = LinkedHashMap<String, Int>()
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        runCatching { parse(buf, parsedValues, skipped) }
        valuesByType = parsedValues
        skippedTypes = skipped
    }

    /** `@type/name` for a resource id in this table, or null (framework ids, unknown ids). */
    fun resolve(id: Int): String? {
        val packageId = (id ushr 24) and 0xFF
        val typeId = (id ushr 16) and 0xFF
        val entryId = id and 0xFFFF
        val name = names[Triple(packageId, typeId, entryId)] ?: return null
        val type = typeNames[packageId to typeId] ?: return null
        return "@$type/$name"
    }

    /** The `res/values/*.xml` files for the decoded values: file name → XML text. */
    fun valuesXml(): Map<String, String> {
        val bodies = LinkedHashMap<String, MutableList<String>>()
        fun emit(file: String, type: String, render: (ArscValue) -> String?) {
            val list = valuesByType[type] ?: return
            val body = list.mapNotNull(render)
            if (body.isNotEmpty()) bodies.getOrPut(file) { ArrayList() } += body
        }
        emit("strings.xml", "string") { v -> "    <string name=\"${v.name}\">${escapeStringValue(v.text)}</string>" }
        emit("colors.xml", "color") { v -> "    <color name=\"${v.name}\">${escape(v.text)}</color>" }
        emit("dimens.xml", "dimen") { v -> "    <dimen name=\"${v.name}\">${escape(v.text)}</dimen>" }
        emit("bools.xml", "bool") { v -> "    <bool name=\"${v.name}\">${escape(v.text)}</bool>" }
        emit("integers.xml", "integer") { v -> "    <integer name=\"${v.name}\">${escape(v.text)}</integer>" }
        emit("ids.xml", "id") { v -> "    <item type=\"id\" name=\"${v.name}\" />" }
        emit("styles.xml", "style") { v ->
            val parent = v.parent?.let { " parent=\"$it\"" } ?: ""
            val items = v.items.orEmpty().joinToString("\n") { (itemName, itemValue) ->
                "        <item name=\"$itemName\">${escape(itemValue)}</item>"
            }
            if (v.items.isNullOrEmpty()) "    <style name=\"${v.name}\"$parent />"
            else "    <style name=\"${v.name}\"$parent>\n$items\n    </style>"
        }
        emit("arrays.xml", "array") { v -> arrayXml(v, "array") }
        emit("arrays.xml", "string-array") { v -> arrayXml(v, "string-array") }
        emit("arrays.xml", "integer-array") { v -> arrayXml(v, "integer-array") }
        // Anything else with a value (a drawable, layout or anim reference, …) keeps its id mapping so the
        // decoded XML still links: `<item type="drawable" name="x">@drawable/y</item>`.
        val known = setOf(
            "string", "color", "dimen", "bool", "integer", "id", "style",
            "array", "string-array", "integer-array",
        )
        val rest = valuesByType.filterKeys { it !in known }
        if (rest.isNotEmpty()) {
            val body = rest.entries.flatMap { (type, list) ->
                list.map { v -> "    <item type=\"$type\" name=\"${v.name}\">${escape(v.text)}</item>" }
            }
            if (body.isNotEmpty()) bodies.getOrPut("values.xml") { ArrayList() } += body
        }
        return bodies.mapValues { (_, body) ->
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n${body.joinToString("\n")}\n</resources>\n"
        }
    }

    private fun arrayXml(v: ArscValue, tag: String): String? {
        val items = v.items.orEmpty().joinToString("\n") { (_, itemValue) ->
            "        <item>${escape(itemValue)}</item>"
        }
        return if (v.items.isNullOrEmpty()) null
        else "    <$tag name=\"${v.name}\">\n$items\n    </$tag>"
    }

    private fun escape(text: String): String = text
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    /** Escape a `<string>` value the way aapt2 wants it: apostrophes and quotes are escaped. */
    private fun escapeStringValue(text: String): String = escape(text)
        .replace("'", "\\'").replace("\"", "\\\"")

    private fun parse(
        buf: ByteBuffer,
        out: MutableMap<String, MutableList<ArscValue>>,
        skipped: MutableMap<String, Int>,
    ) {
        if (buf.capacity() < 12) return
        if (buf.u16(0) != RES_TABLE_TYPE) return
        val packageCount = buf.u32(8).toInt()
        var globalStrings = emptyList<String>()
        var offset = 12
        var packagesSeen = 0
        while (offset + 8 <= buf.capacity() && packagesSeen < packageCount) {
            val chunkType = buf.u16(offset)
            val chunkSize = buf.u32(offset + 4).toInt()
            if (chunkSize < 8 || offset + chunkSize > buf.capacity()) break
            when (chunkType) {
                CHUNK_STRING_POOL -> globalStrings = readStringPool(buf, offset, chunkSize)
                CHUNK_PACKAGE -> {
                    parsePackage(buf, offset, chunkSize, globalStrings, out, skipped)
                    packagesSeen++
                }
            }
            offset += chunkSize
        }
    }

    private fun parsePackage(
        buf: ByteBuffer,
        start: Int,
        size: Int,
        globalStrings: List<String>,
        out: MutableMap<String, MutableList<ArscValue>>,
        skipped: MutableMap<String, Int>,
    ) {
        val packageId = buf.u32(start + 8).toInt()
        val headerSize = buf.u16(start + 2).toInt()
        // ResTable_package: id (4) at +8, name (128 UTF-16 chars = 256 bytes) at +12, so the type-string
        // pool offset sits at +268 and the key-string pool offset at +276.
        val typeStringsOff = buf.u32(start + 268).toInt()
        val keyStringsOff = buf.u32(start + 276).toInt()
        var typeStrings = emptyList<String>()
        var keyStrings = emptyList<String>()
        var offset = start + headerSize
        val end = start + size
        while (offset + 8 <= end) {
            val chunkType = buf.u16(offset)
            val chunkSize = buf.u32(offset + 4).toInt()
            if (chunkSize < 8 || offset + chunkSize > end) break
            when (chunkType) {
                CHUNK_STRING_POOL -> {
                    // The first pool after the header is the type names, the second the key names.
                    val pool = readStringPool(buf, offset, chunkSize)
                    if (offset == start + typeStringsOff) typeStrings = pool
                    else if (offset == start + keyStringsOff) keyStrings = pool
                }
                CHUNK_TYPE -> parseTypeChunk(
                    buf, offset, packageId, typeStrings, keyStrings, globalStrings, out, skipped,
                )
                // Type specs (0x0202) carry only entry flags: nothing to decode.
                else -> Unit
            }
            offset += chunkSize
        }
    }

    private fun parseTypeChunk(
        buf: ByteBuffer,
        start: Int,
        packageId: Int,
        typeStrings: List<String>,
        keyStrings: List<String>,
        globalStrings: List<String>,
        out: MutableMap<String, MutableList<ArscValue>>,
        skipped: MutableMap<String, Int>,
    ) {
        val typeId = buf.get(start + 8).toInt() and 0xFF
        val entryCount = buf.u16(start + 10).toInt()
        val entriesStart = buf.u32(start + 12).toInt()
        val headerSize = buf.u16(start + 2).toInt()
        val typeName = typeStrings.getOrNull(typeId - 1) ?: return
        typeNames[packageId to typeId] = typeName
        val offsetsAt = start + headerSize
        for (i in 0 until entryCount) {
            val entryOffset = buf.u32(offsetsAt + i * 4).toInt()
            if (entryOffset == -1) continue
            val at = start + entriesStart + entryOffset
            if (at + 8 > buf.capacity()) continue
            val keyIndex = buf.u32(at + 4).toInt()
            val entryName = keyStrings.getOrNull(keyIndex) ?: continue
            names[Triple(packageId, typeId, i)] = entryName
            val flags = buf.u16(at + 2).toInt()
            val value = decodeEntry(
                buf, at, flags, typeName, entryName, globalStrings,
            ) ?: continue
            when (value) {
                is DecodedValue.Skip -> skipped.merge(typeName, 1, Int::plus)
                is DecodedValue.Value -> {
                    // First configuration wins: a translated string in another locale must not
                    // overwrite the default one.
                    val list = out.getOrPut(typeName) { ArrayList() }
                    if (list.none { it.name == entryName }) list += value.value
                }
            }
        }
    }

    private sealed interface DecodedValue {
        data class Value(val value: ArscValue) : DecodedValue
        data object Skip : DecodedValue
    }

    private fun decodeEntry(
        buf: ByteBuffer,
        at: Int,
        flags: Int,
        typeName: String,
        entryName: String,
        globalStrings: List<String>,
    ): DecodedValue? {
        if (flags and FLAG_COMPLEX != 0) {
            // Bag entry (style / array): parent ref + count × (name ref + value).
            if (at + 16 > buf.capacity()) return null
            val parent = buf.u32(at + 8).toInt()
            val count = buf.u32(at + 12).toInt()
            if (count < 0 || count > 512) return null
            val items = ArrayList<Pair<String, String>>()
            var p = at + 16
            repeat(count) {
                if (p + 12 > buf.capacity()) return@repeat
                val nameRef = buf.u32(p).toInt()
                val dataType = buf.get(p + 7).toInt() and 0xFF
                val data = buf.u32(p + 8)
                val itemName = resolve(nameRef)?.removePrefix("@") ?: ""
                val itemValue = BinaryXmlDecoder.formatTypedValue(
                    dataType, data, 0xFFFFFFFFu, globalStrings, ::resolve,
                )
                items += itemName to itemValue
                p += 12
            }
            return when (typeName) {
                "style" -> {
                    val parentText = if (parent == 0) null else resolve(parent)
                    val styledItems = items.map { (name, value) ->
                        // Style items name the attribute without its `@attr/` prefix; an Android
                        // framework attribute keeps its `android:` prefix.
                        val short = when {
                            name.startsWith("android:attr/") -> "android:" + name.removePrefix("android:attr/")
                            name.startsWith("attr/") -> name.removePrefix("attr/")
                            else -> name
                        }
                        short to value
                    }
                    DecodedValue.Value(ArscValue(typeName, entryName, "", parentText, styledItems))
                }
                "array", "string-array", "integer-array" -> {
                    // The chunk's declared type names the array kind; its items are the values.
                    val kind = when (typeName) {
                        "string-array" -> "string-array"
                        "integer-array" -> "integer-array"
                        else -> "array"
                    }
                    DecodedValue.Value(ArscValue(kind, entryName, "", null, items))
                }
                else -> DecodedValue.Skip
            }
        }
        if (at + 16 > buf.capacity()) return null
        val dataType = buf.get(at + 11).toInt() and 0xFF
        val data = buf.u32(at + 12)
        if (typeName == "attr") return DecodedValue.Skip
        // Values are stored raw; valuesXml() does the XML escaping exactly once.
        val text = BinaryXmlDecoder.formatTypedValue(dataType, data, 0xFFFFFFFFu, globalStrings, ::resolve)
        return DecodedValue.Value(ArscValue(typeName, entryName, text))
    }

    private fun readStringPool(buf: ByteBuffer, chunkStart: Int, chunkSize: Int): List<String> {
        val stringCount = buf.u32(chunkStart + 8).toInt()
        val flags = buf.u32(chunkStart + 16)
        val stringsStart = buf.u32(chunkStart + 20).toInt()
        val utf8 = flags and UTF8_FLAG != 0u
        val offsetsAt = chunkStart + 28
        val dataAt = chunkStart + stringsStart
        return (0 until stringCount).map { i ->
            val stringOffset = buf.u32(offsetsAt + i * 4).toInt()
            readString(buf, dataAt + stringOffset, utf8)
        }
    }

    private fun readString(buf: ByteBuffer, at: Int, utf8: Boolean): String {
        if (at < 0 || at >= buf.capacity()) return ""
        return if (utf8) {
            var p = at
            p += readUtf8Length(buf, p).second
            val byteLen = readUtf8Length(buf, p).also { p += it.second }
            val len = byteLen.first.coerceIn(0, buf.capacity() - p)
            val bytes = ByteArray(len)
            for (i in bytes.indices) bytes[i] = buf.get(p + i)
            String(bytes, Charsets.UTF_8)
        } else {
            var p = at
            var len = buf.u16(p).toInt().also { p += 2 }
            if (len and 0x8000 != 0) len = (buf.u16(p).toInt() and 0x7FFF).also { p += 2 }
            val chars = CharArray(len.coerceIn(0, (buf.capacity() - p) / 2)) { buf.u16(p + it * 2).toInt().toChar() }
            String(chars)
        }
    }

    private fun readUtf8Length(buf: ByteBuffer, at: Int): Pair<Int, Int> {
        val first = buf.get(at).toInt() and 0xFF
        return if (first and 0x80 == 0) first to 1
        else (((first and 0x7F) shl 8) or (buf.get(at + 1).toInt() and 0xFF)) to 2
    }

    private fun ByteBuffer.u16(at: Int): Int = (getShort(at).toInt() and 0xFFFF)
    private fun ByteBuffer.u32(at: Int): UInt = getInt(at).toUInt()

    private companion object {
        const val RES_TABLE_TYPE = 0x0002
        const val CHUNK_STRING_POOL = 0x0001
        const val CHUNK_PACKAGE = 0x0200
        const val CHUNK_TYPE = 0x0201
        const val UTF8_FLAG = 0x100u
        const val FLAG_COMPLEX = 0x0001
    }
}
