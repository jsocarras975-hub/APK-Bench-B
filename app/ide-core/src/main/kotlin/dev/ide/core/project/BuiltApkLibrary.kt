package dev.ide.core.project

import java.net.URLDecoder
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** One APK — or app bundle (`.aab`) — a one-tap build produced, as the "My APKs" list shows it. */
data class BuiltApkEntry(
    /** Absolute path of the built APK (or bundle) file. */
    val path: String,
    val projectName: String,
    val versionName: String,
    val dateEpochMs: Long,
    /** The date as the user reads it ("29 Nov 2026"), fixed when the entry was recorded. */
    val dateText: String,
    val sizeBytes: Long,
    /** True when the file is an app bundle (`.aab`) rather than an APK. */
    val isBundle: Boolean = false,
)

/**
 * The "My APKs" list: every APK a one-tap build produced, newest first.
 *
 * Stored in the app's existing preferences (one key, one line per entry) — not a new database. A record
 * is only a pointer to a file the build already wrote under the project's `build/outputs/apk/`; deleting
 * an entry removes the file too, and an entry whose file is gone is dropped the next time the list is
 * read, so the list never shows an APK that no longer exists.
 */
class BuiltApkLibrary(
    private val readPref: (String) -> String?,
    private val writePref: (String, String) -> Unit,
) {
    /** The recorded APKs, newest first; entries whose file is gone are dropped and the store rewritten. */
    fun list(): List<BuiltApkEntry> {
        val all = readAll()
        val entries = all.filter { java.nio.file.Files.isRegularFile(java.nio.file.Paths.get(it.path)) }
        if (entries.size != all.size) writeAll(entries)
        return entries.sortedByDescending { it.dateEpochMs }
    }

    /** Record [entry] (newest first, one entry per path), keeping at most [MAX_ENTRIES]. */
    fun record(entry: BuiltApkEntry): List<BuiltApkEntry> {
        val entries = (listOf(entry) + readAll().filter { it.path != entry.path })
            .sortedByDescending { it.dateEpochMs }.take(MAX_ENTRIES)
        writeAll(entries)
        return entries
    }

    /** Forget the entry for [path] (and delete its file when [deleteFile] runs it); returns the new list. */
    fun remove(path: String, deleteFile: (String) -> Unit = {}): List<BuiltApkEntry> {
        val entries = readAll().filter { it.path != path }
        writeAll(entries)
        runCatching { deleteFile(path) }
        return entries.sortedByDescending { it.dateEpochMs }
    }

    private fun readAll(): List<BuiltApkEntry> =
        readPref(KEY)?.lines()?.mapNotNull { decode(it) } ?: emptyList()

    private fun writeAll(entries: List<BuiltApkEntry>) {
        writePref(KEY, entries.joinToString("\n") { encode(it) })
    }

    private fun encode(e: BuiltApkEntry): String = listOf(
        enc(e.path), enc(e.projectName), enc(e.versionName),
        e.dateEpochMs.toString(), enc(e.dateText), e.sizeBytes.toString(),
        if (e.isBundle) "1" else "0",
    ).joinToString("|")

    private fun decode(line: String): BuiltApkEntry? {
        val parts = line.split("|")
        // Six fields is the Phase 4 format (APKs only); a seventh carries the bundle flag.
        if (parts.size != 6 && parts.size != 7) return null
        return BuiltApkEntry(
            path = dec(parts[0]),
            projectName = dec(parts[1]),
            versionName = dec(parts[2]),
            dateEpochMs = parts[3].toLongOrNull() ?: return null,
            dateText = dec(parts[4]),
            sizeBytes = parts[5].toLongOrNull() ?: return null,
            isBundle = parts.getOrNull(6) == "1",
        )
    }

    private fun enc(s: String): String = URLEncoder.encode(s, Charsets.UTF_8)
    private fun dec(s: String): String = URLDecoder.decode(s, Charsets.UTF_8)

    companion object {
        const val KEY = "builtApks.v1"
        const val MAX_ENTRIES = 50

        /** The date text for [epochMs], as the user reads it. */
        fun dateText(epochMs: Long): String =
            DateTimeFormatter.ofPattern("d MMM yyyy").format(
                Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()),
            )
    }
}
