package dev.ide.core.project

import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.name

/**
 * The crash catcher: "Watch this app" for an APK in My APKs, then the crash log when it dies.
 *
 * The OS keeps why every process died (Android 11+); the catcher reads that history for a watched
 * package, takes the newest crash, and points at the exact project file and line when the stack trace
 * names one. Everything here is platform-neutral — the OS reading itself is the [dev.ide.core.CrashWatcher]
 * port, and the trace may be unavailable on a device, which the report says plainly rather than faking.
 *
 * A crash is only ever *shown*: the catcher never restarts the app, never uploads anything, and never
 * touches the watched app's data.
 */
object CrashCatcher {

    /** The newest crash found for a watched package, with its frames mapped to project files. */
    data class CrashReport(
        val packageName: String,
        val processName: String,
        val timestampMs: Long,
        val reasonText: String,
        val description: String?,
        /** False when the OS would not hand over the trace: the report then has no frames, and says so. */
        val traceAvailable: Boolean,
        /** The trace text, truncated to [MAX_TRACE_CHARS]; null when unavailable. */
        val trace: String?,
        /** The trace's frames, newest first, with project files filled in where they were found. */
        val frames: List<MappedFrame>,
    )

    /** One stack-trace frame, with the project file it points at when one was found. */
    data class MappedFrame(
        val className: String,
        val method: String,
        val file: String,
        val line: Int,
        /** The file's path relative to the project root, or null when it is not in this project. */
        val projectPath: String?,
    )

    /** What a crash check found: a report, or the plain-language reason there is none to show. */
    data class CrashCheck(
        val report: CrashReport? = null,
        val unavailable: String? = null,
    )

    /** The most trace text a report keeps; a full tombstone can be far longer than anyone reads. */
    const val MAX_TRACE_CHARS = 8_000

    /** The most frames a report maps; the top of the stack is where the crash happened. */
    const val MAX_FRAMES = 12

    /** Build the report for [exit] — the newest crash the watcher found — mapping frames into [projectRoot]. */
    fun reportFor(
        exit: dev.ide.core.ProcessExit,
        projectRoot: Path?,
    ): CrashReport {
        val trace = exit.trace?.take(MAX_TRACE_CHARS)
        val frames = if (trace == null) emptyList()
        else parseFrames(trace).take(MAX_FRAMES).map { it.mapTo(projectRoot) }
        return CrashReport(
            packageName = exit.packageName,
            processName = exit.processName,
            timestampMs = exit.timestampMs,
            reasonText = exit.reasonText,
            description = exit.description,
            traceAvailable = trace != null,
            trace = trace,
            frames = frames,
        )
    }

    /** One `at com.example.Foo.bar(Foo.java:123)` line, before it is mapped to a project file. */
    data class StackFrame(val className: String, val method: String, val file: String, val line: Int) {
        /** Find [file] under [projectRoot]'s sources, preferring the path the package implies. */
        fun mapTo(projectRoot: Path?): MappedFrame {
            val found = projectRoot?.let { findSourceFile(it, className, file) }
            return MappedFrame(className, method, file, line, found)
        }
    }

    private val FRAME_REGEX =
        Regex("""^\s*at\s+([\w.$]+)\.(\w+)\(([^:()]+)(?::(\d+))?\)""")

    /** The stack frames in [trace], in order (the crashing call first). */
    fun parseFrames(trace: String): List<StackFrame> =
        trace.lines().mapNotNull { line ->
            val match = FRAME_REGEX.find(line) ?: return@mapNotNull null
            val file = match.groupValues[3]
            if (file == "Native Method" || file == "Unknown Source") return@mapNotNull null
            StackFrame(
                className = match.groupValues[1],
                method = match.groupValues[2],
                file = file,
                line = match.groupValues[4].toIntOrNull() ?: -1,
            )
        }

    /**
     * Find [fileName] (`Foo.java`, `Foo.kt`) under [projectRoot]'s sources. The package path is preferred
     * (`com/example/Foo.java` over any other `Foo.java`), then any file of that name under a `src` tree.
     */
    fun findSourceFile(projectRoot: Path, className: String, fileName: String): String? {
        if (!Files.isDirectory(projectRoot)) return null
        val packagePath = className.substringBeforeLast('.', "").replace('.', '/')
        val matches = ArrayList<Path>()
        runCatching {
            Files.walk(projectRoot).use { stream ->
                stream.filter { Files.isRegularFile(it) && it.name == fileName }.forEach { matches.add(it) }
            }
        }
        if (matches.isEmpty()) return null
        val preferred = matches.firstOrNull { match ->
            packagePath.isNotEmpty() && match.toString().replace('\\', '/').contains("/$packagePath/")
        }
        val chosen = preferred ?: matches.firstOrNull { "/src/" in it.toString().replace('\\', '/') } ?: matches.first()
        return projectRoot.relativize(chosen).toString().replace('\\', '/')
    }
}

/** One watched app: its package, the APK it was watched from, and the project its crashes map into. */
data class WatchedApp(
    val packageName: String,
    val apkPath: String,
    val projectRootPath: String,
    /** When the last crash for this app was seen (0 = none yet). */
    val lastSeenMs: Long = 0L,
)

/**
 * The watched-apps list, in the app's existing preferences (one key, one line per app) — the same store
 * shape as [BuiltApkLibrary]. A watch is only a pointer: the package, the APK it came from, and the
 * project root its stack traces map into.
 */
class CrashWatchStore(
    private val readPref: (String) -> String?,
    private val writePref: (String, String) -> Unit,
) {
    fun list(): List<WatchedApp> = readAll()

    fun watch(app: WatchedApp): List<WatchedApp> {
        val apps = (listOf(app) + readAll().filter { it.packageName != app.packageName })
            .sortedBy { it.packageName }
        writeAll(apps)
        return apps
    }

    fun unwatch(packageName: String): List<WatchedApp> {
        val apps = readAll().filter { it.packageName != packageName }
        writeAll(apps)
        return apps
    }

    fun markSeen(packageName: String, timestampMs: Long): List<WatchedApp> {
        val apps = readAll().map { if (it.packageName == packageName) it.copy(lastSeenMs = timestampMs) else it }
        writeAll(apps)
        return apps
    }

    private fun readAll(): List<WatchedApp> =
        readPref(KEY)?.lines()?.mapNotNull { decode(it) } ?: emptyList()

    private fun writeAll(apps: List<WatchedApp>) {
        writePref(KEY, apps.joinToString("\n") { encode(it) })
    }

    private fun encode(app: WatchedApp): String = listOf(
        enc(app.packageName), enc(app.apkPath), enc(app.projectRootPath), app.lastSeenMs.toString(),
    ).joinToString("|")

    private fun decode(line: String): WatchedApp? {
        val parts = line.split("|")
        if (parts.size != 4) return null
        return WatchedApp(
            packageName = dec(parts[0]),
            apkPath = dec(parts[1]),
            projectRootPath = dec(parts[2]),
            lastSeenMs = parts[3].toLongOrNull() ?: return null,
        )
    }

    private fun enc(s: String): String = URLEncoder.encode(s, Charsets.UTF_8)
    private fun dec(s: String): String = URLDecoder.decode(s, Charsets.UTF_8)

    companion object {
        const val KEY = "crashWatch.v1"
    }
}
