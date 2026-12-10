package dev.ide.core.apk

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Binary Android XML (AXML) → readable text, for the APK-as-project decoder.
 *
 * An APK stores its manifest and every XML file under `res/` in Android's binary XML form: a string pool plus
 * start/end-element chunks. This walks those chunks (string pool `0x0001`, namespaces `0x0100`/`0x0101`,
 * elements `0x0102`/`0x0103`, text `0x0104`) into a small tree and renders it, so a decoded project has a
 * manifest and layouts a person can actually read and edit. It never executes anything and answers null
 * on bytes that are not binary XML, rather than a guessed half-answer.
 *
 * Resource ids (`0xPPTTEEEE`) render as `@type/name` when [resolveRef] knows them (the decoded
 * `resources.arsc` supplies that), else as `@0x…` hex — still valid for aapt2 to link, just less readable.
 * Android framework ids (`0x01…`) are never in the app's own table, so they stay hex.
 *
 * The typed-value formatting ([formatTypedValue]) is shared with [ArscDecoder], which decodes the same
 * value kinds out of `resources.arsc`.
 */
object BinaryXmlDecoder {

    /** Decode binary XML [bytes] to text, or null when they are not binary XML. */
    fun decode(bytes: ByteArray, resolveRef: (Int) -> String? = { null }): String? {
        if (bytes.size < 8) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (buf.u16() != RES_XML_TYPE) return null
        var strings = emptyList<String>()
        val prefixes = LinkedHashMap<String, String>()
        var root: Node? = null
        val stack = ArrayList<Node>()
        var offset = 8
        while (offset + 8 <= bytes.size) {
            val chunkType = buf.u16(offset)
            val chunkSize = buf.u32(offset + 4).toInt()
            if (chunkSize < 8 || offset + chunkSize > bytes.size) break
            when (chunkType) {
                CHUNK_STRING_POOL -> strings = readStringPool(buf, offset, chunkSize)
                CHUNK_START_NAMESPACE -> {
                    val prefix = strings.getOrNull(buf.u32(offset + 16).toInt()) ?: ""
                    val uri = strings.getOrNull(buf.u32(offset + 20).toInt()) ?: ""
                    if (prefix.isNotEmpty() && uri.isNotEmpty()) prefixes[uri] = prefix
                }
                CHUNK_START_ELEMENT -> {
                    val nsIdx = buf.u32(offset + 16).toInt()
                    val nameIdx = buf.u32(offset + 20).toInt()
                    val element = strings.getOrNull(nameIdx) ?: return null
                    val node = Node(qualify(strings.getOrNull(nsIdx), element, prefixes))
                    val attributeStart = buf.u16(offset + 24).toInt()
                    val attributeCount = buf.u16(offset + 28).toInt()
                    var at = offset + attributeStart
                    repeat(attributeCount) {
                        if (at + 20 > offset + chunkSize) return@repeat
                        val attrNs = buf.u32(at).toInt()
                        val attrNameIdx = buf.u32(at + 4).toInt()
                        val rawValue = buf.u32(at + 8)
                        val dataType = buf.get(at + 15).toInt() and 0xFF
                        val data = buf.u32(at + 16)
                        val attrName = strings.getOrNull(attrNameIdx) ?: return@repeat
                        val attrQualified = qualify(
                            if (attrNs == -1) null else strings.getOrNull(attrNs),
                            attrName, prefixes,
                        )
                        node.attrs += attrQualified to
                            formatTypedValue(dataType, data, rawValue, strings, resolveRef)
                        at += 20
                    }
                    if (stack.isEmpty()) {
                        if (root != null) return null
                        root = node
                    } else {
                        stack.last().children += node
                    }
                    stack += node
                }
                CHUNK_END_ELEMENT -> {
                    if (stack.isEmpty()) return null
                    stack.removeAt(stack.lastIndex)
                }
                CHUNK_CDATA -> {
                    val dataType = buf.get(offset + 19).toInt() and 0xFF
                    val data = buf.u32(offset + 20)
                    if (dataType == TYPE_STRING) {
                        val text = strings.getOrNull(data.toInt()) ?: ""
                        if (text.isNotBlank() && stack.isNotEmpty()) stack.last().children += text
                    }
                }
                // Resource map (0x0180) and anything else: nothing to render, skip the chunk.
                else -> Unit
            }
            offset += chunkSize
        }
        if (stack.isNotEmpty()) return null
        val rootNode = root ?: return null
        val out = StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        render(rootNode, 0, out)
        return out.toString()
    }

    /** One parsed element: its qualified name, attributes in order, and child elements / text. */
    private class Node(val name: String) {
        val attrs = ArrayList<Pair<String, String>>()
        val children = ArrayList<Any>()
    }

    private fun render(node: Node, depth: Int, out: StringBuilder) {
        val indent = "    ".repeat(depth)
        out.append(indent).append('<').append(node.name)
        for ((name, value) in node.attrs) {
            out.append(' ').append(name).append("=\"").append(escape(value)).append('"')
        }
        if (node.children.isEmpty()) {
            out.append(" />\n")
            return
        }
        if (node.children.all { it is String }) {
            out.append('>')
            for (child in node.children) out.append(escape(child as String))
            out.append("</").append(node.name).append(">\n")
            return
        }
        out.append(">\n")
        for (child in node.children) {
            if (child is Node) render(child, depth + 1, out)
            else out.append(indent).append("    ").append(escape(child as String)).append('\n')
        }
        out.append(indent).append("</").append(node.name).append(">\n")
    }

    /** `prefix:name` for a name in a namespace, or the bare name. The Android namespace reads as `android`. */
    private fun qualify(ns: String?, name: String, prefixes: Map<String, String>): String {
        if (ns.isNullOrEmpty()) return name
        val prefix = prefixes[ns] ?: if (ns == ANDROID_NS) "android" else null
        return if (prefix.isNullOrEmpty()) name else "$prefix:$name"
    }

    private fun escape(text: String): String = text
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** One typed value as aapt2-style text: `@type/name`, `?attr/name`, `16dp`, `#AARRGGBB`, `true`, `42`. */
    internal fun formatTypedValue(
        dataType: Int,
        data: UInt,
        rawValue: UInt,
        strings: List<String>,
        resolveRef: (Int) -> String?,
    ): String {
        if (dataType == TYPE_STRING) return strings.getOrNull(data.toInt()) ?: ""
        // A literal the compiler kept (e.g. `true`, `@string/foo`): prefer it over re-deriving the value.
        if (rawValue != 0xFFFFFFFFu) return strings.getOrNull(rawValue.toInt()) ?: ""
        return when (dataType) {
            TYPE_REFERENCE -> resolveRef(data.toInt()) ?: "@0x%08x".format(data.toInt())
            TYPE_ATTRIBUTE -> {
                val resolved = resolveRef(data.toInt())?.removePrefix("@")
                if (resolved != null) "?$resolved" else "?0x%08x".format(data.toInt())
            }
            TYPE_FLOAT -> formatFloat(Float.fromBits(data.toInt()))
            TYPE_DIMENSION -> formatComplex(data.toInt(), DIMENSION_UNITS)
            TYPE_FRACTION -> formatComplex(data.toInt(), FRACTION_UNITS)
            TYPE_INT_DEC -> data.toInt().toString()
            TYPE_INT_HEX -> "0x%08x".format(data.toInt())
            TYPE_INT_BOOLEAN -> (data != 0u).toString()
            TYPE_COLOR_ARGB8 -> "#%08x".format(data.toInt())
            TYPE_COLOR_RGB8 -> "#%06x".format(data.toInt() and 0xFFFFFF)
            TYPE_COLOR_ARGB4 -> {
                val v = data.toInt()
                "#%02x%02x%02x%02x".format(
                    ((v shr 12) and 0xF) * 0x11, ((v shr 8) and 0xF) * 0x11,
                    ((v shr 4) and 0xF) * 0x11, (v and 0xF) * 0x11,
                )
            }
            TYPE_COLOR_RGB4 -> {
                val v = data.toInt()
                "#ff%02x%02x%02x".format(((v shr 8) and 0xF) * 0x11, ((v shr 4) and 0xF) * 0x11, (v and 0xF) * 0x11)
            }
            else -> "0x%08x".format(data.toInt())
        }
    }

    private fun formatFloat(value: Float): String {
        if (value == value.toInt().toFloat()) return value.toInt().toString()
        return value.toString()
    }

    /** An Android complex value (dimension / fraction): mantissa × radix multiplier + unit. */
    private fun formatComplex(data: Int, units: Array<String>): String {
        val mantissa = data shr 8
        val radix = (data shr 4) and 0x3
        val unit = units.getOrNull(data and 0xF) ?: ""
        val value = mantissa * RADIX_MULTS[radix]
        return formatFloat(value) + unit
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

    private fun ByteBuffer.u16(): Int = (getShort().toInt() and 0xFFFF)
    private fun ByteBuffer.u16(at: Int): Int = (getShort(at).toInt() and 0xFFFF)
    private fun ByteBuffer.u32(at: Int): UInt = getInt(at).toUInt()

    private const val RES_XML_TYPE = 0x0003
    private const val CHUNK_STRING_POOL = 0x0001
    private const val CHUNK_START_NAMESPACE = 0x0100
    private const val CHUNK_END_NAMESPACE = 0x0101
    private const val CHUNK_START_ELEMENT = 0x0102
    private const val CHUNK_END_ELEMENT = 0x0103
    private const val CHUNK_CDATA = 0x0104
    private const val UTF8_FLAG = 0x100u
    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    private const val TYPE_REFERENCE = 0x01
    private const val TYPE_ATTRIBUTE = 0x02
    private const val TYPE_STRING = 0x03
    private const val TYPE_FLOAT = 0x04
    private const val TYPE_DIMENSION = 0x05
    private const val TYPE_FRACTION = 0x06
    private const val TYPE_INT_DEC = 0x10
    private const val TYPE_INT_HEX = 0x11
    private const val TYPE_INT_BOOLEAN = 0x12
    private const val TYPE_COLOR_ARGB8 = 0x1c
    private const val TYPE_COLOR_RGB8 = 0x1d
    private const val TYPE_COLOR_ARGB4 = 0x1e
    private const val TYPE_COLOR_RGB4 = 0x1f

    /** Radix multipliers for Android complex values (dimension / fraction). */
    private val RADIX_MULTS = floatArrayOf(1.0f, 1.0f / 128, 1.0f / 32768, 1.0f / 8388608)
    private val DIMENSION_UNITS = arrayOf("px", "dp", "sp", "pt", "in", "mm")
    private val FRACTION_UNITS = arrayOf("%", "%p")
}
