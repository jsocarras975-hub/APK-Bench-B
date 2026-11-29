package dev.ide.core.apk

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile

/** One permission an APK asks for, with a one-line plain-English explanation of what it lets the app do. */
data class ApkPermissionInfo(
    val name: String,
    val explanation: String,
)

/** One part of an APK's size, in plain words ("App code", "Resources", …). */
data class ApkSizePart(
    val label: String,
    val bytes: Long,
)

/** What the inspector read from an APK: identity, permissions, size breakdown, and the libraries inside. */
data class ApkInfo(
    val fileName: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val permissions: List<ApkPermissionInfo>,
    val sizeParts: List<ApkSizePart>,
    val totalBytes: Long,
    /** Native libraries, as `libfoo.so (arm64-v8a)`. */
    val nativeLibraries: List<String>,
    /** Kotlin modules found in META-INF (the .kotlin_module files), without the extension. */
    val kotlinModules: List<String>,
    val dexCount: Int,
)

/**
 * Reads an APK the way the system does: the APK is a zip, and its `AndroidManifest.xml` is stored in
 * Android's binary XML (AXML) form, so it is parsed here with a small focused parser — no new library.
 *
 * The parser walks AXML chunks (string pool `0x0001`, element start `0x0102`), resolves attribute values
 * through the string pool, and reads `package` / `versionCode` / `versionName` off `<manifest>`,
 * `android:name` off each `<uses-permission>`, and the SDK levels off `<uses-sdk>`. Anything it cannot
 * read answers null rather than a guessed half-answer.
 */
object ApkInspector {

    /**
     * Inspect the APK at [apk]; null when it is not an APK or its manifest cannot be read.
     * [manifestEntry] is where the manifest lives inside the zip: `AndroidManifest.xml` for an APK,
     * `base/manifest/AndroidManifest.xml` for an app bundle (`.aab`).
     */
    fun inspect(apk: Path, manifestEntry: String = "AndroidManifest.xml"): ApkInfo? = runCatching {
        val totalBytes = Files.size(apk)
        ZipFile(apk.toFile()).use { zip ->
            val manifestBytes = zip.getInputStream(zip.getEntry(manifestEntry) ?: return null)
                .readAllBytes()
            val manifest = parseManifest(manifestBytes) ?: return null

            val parts = LinkedHashMap<String, Long>()
            val nativeLibraries = ArrayList<String>()
            val kotlinModules = ArrayList<String>()
            var dexCount = 0
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val size = entry.size.coerceAtLeast(0L)
                val name = entry.name
                when {
                    name.startsWith("classes") && name.endsWith(".dex") -> {
                        parts.merge("App code", size, Long::plus)
                        dexCount++
                    }
                    name == "resources.arsc" || name.startsWith("res/") -> parts.merge("Resources", size, Long::plus)
                    name.startsWith("assets/") -> parts.merge("Assets", size, Long::plus)
                    name.startsWith("lib/") && name.endsWith(".so") -> {
                        parts.merge("Native libraries", size, Long::plus)
                        val segments = name.split('/')
                        if (segments.size >= 3) nativeLibraries += "${segments.last()} (${segments[1]})"
                    }
                    name.startsWith("META-INF/") -> {
                        parts.merge("Signing & metadata", size, Long::plus)
                        if (name.endsWith(".kotlin_module")) {
                            kotlinModules += name.substringAfterLast('/').removeSuffix(".kotlin_module")
                        }
                    }
                    else -> parts.merge("Other", size, Long::plus)
                }
            }
            val order = listOf("App code", "Resources", "Assets", "Native libraries", "Signing & metadata", "Other")
            ApkInfo(
                fileName = apk.fileName?.toString() ?: apk.toString(),
                packageName = manifest.packageName,
                versionName = manifest.versionName,
                versionCode = manifest.versionCode,
                minSdk = manifest.minSdk,
                targetSdk = manifest.targetSdk,
                permissions = manifest.permissions.map { ApkPermissionInfo(it, explainPermission(it)) },
                sizeParts = order.mapNotNull { label -> parts[label]?.let { ApkSizePart(label, it) } },
                totalBytes = totalBytes,
                nativeLibraries = nativeLibraries.distinct().sorted(),
                kotlinModules = kotlinModules.distinct().sorted(),
                dexCount = dexCount,
            )
        }
    }.getOrNull()

    private data class Manifest(
        val packageName: String,
        val versionName: String,
        val versionCode: Long,
        val minSdk: Int,
        val targetSdk: Int,
        val permissions: List<String>,
    )

    private fun parseManifest(bytes: ByteArray): Manifest? {
        if (bytes.size < 8) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (buf.u16() != RES_XML_TYPE) return null
        buf.u16() // headerSize
        buf.u32() // size
        var strings = emptyList<String>()
        var packageName = ""
        var versionName = ""
        var versionCode = 0L
        var minSdk = 0
        var targetSdk = 0
        val permissions = ArrayList<String>()
        var offset = 8
        while (offset + 8 <= bytes.size) {
            val chunkType = buf.u16(offset)
            val chunkSize = buf.u32(offset + 4).toInt()
            if (chunkSize < 8 || offset + chunkSize > bytes.size) break
            when (chunkType) {
                CHUNK_STRING_POOL -> strings = readStringPool(buf, offset, chunkSize)
                CHUNK_START_ELEMENT -> {
                    // Start-element layout: chunk header (8) + lineNumber (4) + comment (4) + ns (4) +
                    // name (4) — the element name index sits at +20.
                    val nameIdx = buf.u32(offset + 20).toInt()
                    val element = strings.getOrNull(nameIdx) ?: ""
                    val attrs = readAttributes(buf, offset, strings)
                    when (element) {
                        "manifest" -> {
                            packageName = attrs["package"] ?: ""
                            versionCode = attrs["versionCode"]?.toLongOrNull() ?: 0L
                            versionName = attrs["versionName"] ?: ""
                        }
                        "uses-permission", "uses-permission-sdk-23", "uses-permission-sdk-m" ->
                            attrs["name"]?.let { permissions += it }
                        "uses-sdk" -> {
                            minSdk = attrs["minSdkVersion"]?.toIntOrNull() ?: 0
                            targetSdk = attrs["targetSdkVersion"]?.toIntOrNull() ?: 0
                        }
                    }
                }
            }
            offset += chunkSize
        }
        if (packageName.isEmpty()) return null
        return Manifest(packageName, versionName, versionCode, minSdk, targetSdk, permissions.distinct())
    }

    /** Attribute name → value for one start-element chunk, resolving strings through the pool. */
    private fun readAttributes(buf: ByteBuffer, chunkStart: Int, strings: List<String>): Map<String, String> {
        // After the name (+20): attributeStart (+24), attributeSize (+26), attributeCount (+28).
        val attributeStart = buf.u16(chunkStart + 24).toInt()
        val attributeCount = buf.u16(chunkStart + 28).toInt()
        val out = LinkedHashMap<String, String>()
        var at = chunkStart + attributeStart
        repeat(attributeCount) {
            if (at + 20 > buf.capacity()) return out
            val nameIdx = buf.u32(at + 4).toInt()
            val rawValue = buf.u32(at + 8)
            val dataType = buf.get(at + 15).toInt() and 0xFF
            val data = buf.u32(at + 16)
            val name = strings.getOrNull(nameIdx) ?: return@repeat
            val value = when {
                dataType == TYPE_STRING -> strings.getOrNull(data.toInt()) ?: ""
                rawValue != 0xFFFFFFFFu -> strings.getOrNull(rawValue.toInt()) ?: ""
                dataType == TYPE_INT_DEC || dataType == TYPE_INT_HEX -> data.toString()
                dataType == TYPE_INT_BOOLEAN -> (data != 0u).toString()
                else -> ""
            }
            out[name] = value
            at += 20
        }
        return out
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
            // UTF-8: [charLen][byteLen][bytes][0] — either length may be two bytes when its high bit is set.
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

    /** One UTF-8 length field: (value, bytes consumed). */
    private fun readUtf8Length(buf: ByteBuffer, at: Int): Pair<Int, Int> {
        val first = buf.get(at).toInt() and 0xFF
        return if (first and 0x80 == 0) first to 1
        else (((first and 0x7F) shl 8) or (buf.get(at + 1).toInt() and 0xFF)) to 2
    }

    private fun ByteBuffer.u16(): Int = (getShort().toInt() and 0xFFFF)
    private fun ByteBuffer.u16(at: Int): Int = (getShort(at).toInt() and 0xFFFF)
    private fun ByteBuffer.u32(): UInt = int.toUInt()
    private fun ByteBuffer.u32(at: Int): UInt = getInt(at).toUInt()

    private const val RES_XML_TYPE = 0x0003
    private const val CHUNK_STRING_POOL = 0x0001
    private const val CHUNK_START_ELEMENT = 0x0102
    private const val UTF8_FLAG = 0x100u
    private const val TYPE_STRING = 0x03
    private const val TYPE_INT_DEC = 0x10
    private const val TYPE_INT_HEX = 0x11
    private const val TYPE_INT_BOOLEAN = 0x12

    /** Plain-English one-liners for the permissions apps ask for most often. */
    fun explainPermission(name: String): String = PERMISSION_EXPLANATIONS[name]
        ?: "This app asks for this permission — check what it does before installing."

    private val PERMISSION_EXPLANATIONS = mapOf(
        "android.permission.INTERNET" to "Use the internet.",
        "android.permission.ACCESS_NETWORK_STATE" to "See whether the phone is online.",
        "android.permission.ACCESS_WIFI_STATE" to "See Wi-Fi details.",
        "android.permission.CHANGE_WIFI_STATE" to "Turn Wi-Fi on or off.",
        "android.permission.BLUETOOTH" to "Connect to Bluetooth devices.",
        "android.permission.BLUETOOTH_ADMIN" to "Change Bluetooth settings.",
        "android.permission.BLUETOOTH_CONNECT" to "Connect to paired Bluetooth devices.",
        "android.permission.BLUETOOTH_SCAN" to "Scan for nearby Bluetooth devices.",
        "android.permission.ACCESS_FINE_LOCATION" to "See your exact location (GPS).",
        "android.permission.ACCESS_COARSE_LOCATION" to "See your approximate location.",
        "android.permission.ACCESS_BACKGROUND_LOCATION" to "See your location even when the app is closed.",
        "android.permission.CAMERA" to "Use the camera to take photos or video.",
        "android.permission.RECORD_AUDIO" to "Record sound with the microphone.",
        "android.permission.READ_EXTERNAL_STORAGE" to "Read files on shared storage.",
        "android.permission.WRITE_EXTERNAL_STORAGE" to "Write files to shared storage.",
        "android.permission.READ_MEDIA_IMAGES" to "Read photos on this phone.",
        "android.permission.READ_MEDIA_VIDEO" to "Read videos on this phone.",
        "android.permission.READ_MEDIA_AUDIO" to "Read music and audio files on this phone.",
        "android.permission.POST_NOTIFICATIONS" to "Show you notifications.",
        "android.permission.VIBRATE" to "Make the phone vibrate.",
        "android.permission.WAKE_LOCK" to "Keep the phone awake while it works.",
        "android.permission.FOREGROUND_SERVICE" to "Keep running in the background.",
        "android.permission.RECEIVE_BOOT_COMPLETED" to "Start itself when the phone turns on.",
        "android.permission.SEND_SMS" to "Send text messages.",
        "android.permission.READ_SMS" to "Read your text messages.",
        "android.permission.READ_CONTACTS" to "Read your contacts.",
        "android.permission.WRITE_CONTACTS" to "Change your contacts.",
        "android.permission.CALL_PHONE" to "Make phone calls.",
        "android.permission.READ_CALL_LOG" to "Read your call history.",
        "android.permission.READ_PHONE_STATE" to "See the phone's state and number.",
        "android.permission.USE_BIOMETRIC" to "Unlock with your fingerprint or face.",
        "android.permission.NFC" to "Use NFC (tap-to-pay / tap-to-pair).",
        "android.permission.REQUEST_INSTALL_PACKAGES" to "Install other apps.",
        "android.permission.SYSTEM_ALERT_WINDOW" to "Draw over other apps.",
        "android.permission.MODIFY_AUDIO_SETTINGS" to "Change audio settings.",
        "android.permission.ACCESS_MEDIA_LOCATION" to "See where your photos were taken.",
        "android.permission.BODY_SENSORS" to "Read body sensors (heart rate, steps).",
        "android.permission.ACTIVITY_RECOGNITION" to "See what you're doing (walking, driving).",
    )
}
