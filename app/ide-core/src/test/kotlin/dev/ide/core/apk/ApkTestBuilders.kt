package dev.ide.core.apk

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Test-only builders for binary Android XML and `resources.arsc`, so the decoder tests can hand-build
 * real binary inputs without an APK on disk. Not shipped in the app.
 *
 * The layouts mirror what aapt2 writes: UTF-8 string pools, start/end element chunks with 20-byte
 * attributes, package chunks with 284-byte headers, type chunks with a 64-byte config.
 */

const val TEST_ANDROID_NS = "http://schemas.android.com/apk/res/android"

data class AxmlAttr(
    val name: String,
    val ns: String? = null,
    val dataType: Int = 0x03,
    /** The integer value for non-string types (dimension / color / boolean / int). */
    val intData: Int = 0,
    /** The string value for `TYPE_STRING` attributes. */
    val stringValue: String? = null,
)

data class AxmlNode(
    val name: String,
    val ns: String? = null,
    val attrs: List<AxmlAttr> = emptyList(),
    val text: String? = null,
    val children: List<AxmlNode> = emptyList(),
)

/** Build one binary-XML document for [root] (manifest, layout, …). */
fun buildAxml(root: AxmlNode): ByteArray {
    val strings = ArrayList<String>()
    fun intern(s: String): Int {
        val existing = strings.indexOf(s)
        if (existing >= 0) return existing
        strings += s
        return strings.lastIndex
    }
    fun collect(node: AxmlNode) {
        intern(node.name)
        node.ns?.let { intern(it) }
        node.attrs.forEach { attr ->
            intern(attr.name)
            attr.ns?.let { intern(it) }
            attr.stringValue?.let { intern(it) }
        }
        node.text?.let { intern(it) }
        node.children.forEach(::collect)
    }
    collect(root)
    intern("android")
    val chunks = ArrayList<ByteArray>()
    chunks += stringPoolChunk(strings)
    val namespaces = strings.filter { it.startsWith("http://") }.distinct()
    for (uri in namespaces) {
        chunks += chunk(0x0100, 24) { buf ->
            buf.putInt(intern(if (uri == TEST_ANDROID_NS) "android" else "ns"))
            buf.putInt(intern(uri))
        }
    }
    fun emit(node: AxmlNode) {
        val startSize = 36 + 20 * node.attrs.size
        chunks += chunk(0x0102, startSize) { buf ->
            buf.putInt(node.ns?.let { intern(it) } ?: -1)
            buf.putInt(intern(node.name))
            buf.putShort(36)
            buf.putShort(20)
            buf.putShort(node.attrs.size.toShort())
            buf.putShort(0)
            buf.putShort(0)
            buf.putShort(0)
            for (attr in node.attrs) {
                buf.putInt(attr.ns?.let { intern(it) } ?: -1)
                buf.putInt(intern(attr.name))
                buf.putInt(-1) // rawValue: none
                buf.putShort(8)
                buf.put(0)
                buf.put(attr.dataType.toByte())
                buf.putInt(attr.stringValue?.let { intern(it) } ?: attr.intData)
            }
        }
        node.text?.let { text ->
            chunks += chunk(0x0104, 24) { buf ->
                buf.putShort(8)
                buf.put(0)
                buf.put(0x03)
                buf.putInt(intern(text))
            }
        }
        node.children.forEach(::emit)
        chunks += chunk(0x0103, 24) { buf ->
            buf.putInt(node.ns?.let { intern(it) } ?: -1)
            buf.putInt(intern(node.name))
        }
    }
    emit(root)
    val total = 8 + chunks.sumOf { it.size }
    val out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
    out.putShort(0x0003)
    out.putShort(8)
    out.putInt(total)
    chunks.forEach { out.put(it) }
    return out.array()
}

/** One chunk: type + headerSize 16 + size, then [lineNumber]/[comment], then [body]. */
private fun chunk(type: Int, size: Int, body: (ByteBuffer) -> Unit): ByteArray {
    val buf = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
    buf.putShort(type.toShort())
    buf.putShort(16)
    buf.putInt(size)
    buf.putInt(0) // lineNumber
    buf.putInt(-1) // comment
    body(buf)
    return buf.array()
}

/** A UTF-8 string-pool chunk for [strings]. */
fun stringPoolChunk(strings: List<String>): ByteArray {
    val encoded = strings.map { it.toByteArray(Charsets.UTF_8) }
    val dataStart = 28 + 4 * strings.size
    val dataSize = encoded.sumOf { it.size + 3 } // charLen + byteLen + bytes + NUL
    val buf = ByteBuffer.allocate(dataStart + dataSize).order(ByteOrder.LITTLE_ENDIAN)
    buf.putShort(0x0001)
    buf.putShort(28)
    buf.putInt(dataStart + dataSize)
    buf.putInt(strings.size)
    buf.putInt(0) // styleCount
    buf.putInt(0x100) // UTF-8
    buf.putInt(dataStart)
    buf.putInt(0) // stylesStart
    var offset = 0
    encoded.forEach { bytes ->
        buf.putInt(offset)
        offset += bytes.size + 3
    }
    encoded.forEach { bytes ->
        buf.put(bytes.size.toByte())
        buf.put(bytes.size.toByte())
        buf.put(bytes)
        buf.put(0)
    }
    return buf.array()
}

data class ArscSimpleEntry(val name: String, val dataType: Int, val data: Int)
data class ArscMapItem(val nameRef: Int, val dataType: Int, val data: Int)
data class ArscComplexEntry(val name: String, val parent: Int = 0, val items: List<ArscMapItem> = emptyList())
data class ArscTypeSpec(val typeName: String, val entries: List<Any>)

/**
 * Build a minimal `resources.arsc`: one package ([packageId]), the [globalStrings] pool for string
 * values, and one type chunk per [ArscTypeSpec] (type ids assigned in order, starting at 1).
 */
fun buildArsc(globalStrings: List<String>, types: List<ArscTypeSpec>, packageId: Int = 0x7f): ByteArray {
    val typeNames = types.map { it.typeName }
    val keyNames = types.flatMap { spec -> spec.entries.map { entryName(it) } }.distinct()
    val typePool = stringPoolChunk(typeNames)
    val keyPool = stringPoolChunk(keyNames)
    val typeChunks = types.mapIndexed { index, spec -> typeChunk(index + 1, spec, keyNames) }
    val packageSize = 284 + typePool.size + keyPool.size + typeChunks.sumOf { it.size }
    val packageBuf = ByteBuffer.allocate(packageSize).order(ByteOrder.LITTLE_ENDIAN)
    packageBuf.putShort(0x0200)
    packageBuf.putShort(284)
    packageBuf.putInt(packageSize)
    packageBuf.putInt(packageId)
    val nameChars = "test".toCharArray()
    repeat(128) { i -> packageBuf.putShort(if (i < nameChars.size) nameChars[i].code.toShort() else 0) }
    packageBuf.putInt(284) // typeStrings offset (relative to the package chunk)
    packageBuf.putInt(0) // lastPublicType
    packageBuf.putInt(284 + typePool.size) // keyStrings offset
    packageBuf.putInt(0) // lastPublicKey
    packageBuf.put(typePool)
    packageBuf.put(keyPool)
    typeChunks.forEach { packageBuf.put(it) }
    val globalPool = stringPoolChunk(globalStrings)
    val total = 12 + globalPool.size + packageSize
    val out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
    out.putShort(0x0002)
    out.putShort(12)
    out.putInt(total)
    out.putInt(1) // packageCount
    out.put(globalPool)
    out.put(packageBuf.array())
    return out.array()
}

private fun entryName(entry: Any): String = when (entry) {
    is ArscSimpleEntry -> entry.name
    is ArscComplexEntry -> entry.name
    else -> error("Unknown arsc entry: $entry")
}

private fun typeChunk(typeId: Int, spec: ArscTypeSpec, keyNames: List<String>): ByteArray {
    val entryBytes = spec.entries.map { entry ->
        when (entry) {
            is ArscSimpleEntry -> {
                val buf = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                buf.putShort(8) // entry size
                buf.putShort(0) // flags: simple
                buf.putInt(keyNames.indexOf(entry.name))
                buf.putShort(8) // value size
                buf.put(0)
                buf.put(entry.dataType.toByte())
                buf.putInt(entry.data)
                buf.array()
            }
            is ArscComplexEntry -> {
                val buf = ByteBuffer.allocate(16 + 12 * entry.items.size).order(ByteOrder.LITTLE_ENDIAN)
                buf.putShort((16 + 12 * entry.items.size).toShort())
                buf.putShort(1) // flags: complex
                buf.putInt(keyNames.indexOf(entry.name))
                buf.putInt(entry.parent)
                buf.putInt(entry.items.size)
                for (item in entry.items) {
                    buf.putInt(item.nameRef)
                    buf.putShort(8)
                    buf.put(0)
                    buf.put(item.dataType.toByte())
                    buf.putInt(item.data)
                }
                buf.array()
            }
            else -> error("Unknown arsc entry: $entry")
        }
    }
    val headerSize = 80 // 16 + 64-byte config
    val entriesStart = headerSize
    val size = headerSize + 4 * entryBytes.size + entryBytes.sumOf { it.size }
    val buf = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
    buf.putShort(0x0201)
    buf.putShort(headerSize.toShort())
    buf.putInt(size)
    buf.put(typeId.toByte())
    buf.put(0) // flags
    buf.putShort(entryBytes.size.toShort())
    buf.putInt(entriesStart)
    repeat(64) { buf.put(0) } // config (all default)
    var offset = 0
    entryBytes.forEach { bytes ->
        buf.putInt(offset)
        offset += bytes.size
    }
    entryBytes.forEach { buf.put(it) }
    return buf.array()
}
