package dev.ide.core

/**
 * The platform port that reads other apps' exit history, for the crash catcher.
 *
 * Android 11+ records why every process died (`ActivityManager.getHistoricalProcessExitReasons`) and
 * keeps the crash stack trace with it (`ApplicationExitInfo.getTraceInputStream`). Any app may read the
 * exit *reasons* for any package; the *trace* itself is handed out only when the OS allows it — on some
 * devices it comes back null, and the catcher says so plainly instead of inventing one.
 *
 * Null on hosts without the port (the desktop): the catcher then reports that watching is unavailable.
 */
interface CrashWatcher {

    /** The newest exit records for [packageName], newest first, up to [maxResults]. Empty when the OS has none. */
    fun recentExits(packageName: String, maxResults: Int = 5): List<ProcessExit>
}

/** One process exit the OS recorded for a package — the raw material of a crash report. */
data class ProcessExit(
    val packageName: String,
    val processName: String,
    val timestampMs: Long,
    /** The OS exit reason (see [CrashReasons]); the watcher fills [reasonText] from it. */
    val reason: Int,
    /** The reason in plain words ("Crashed", "Killed for not responding", …). */
    val reasonText: String,
    /** The OS description of the exit, when it gave one. */
    val description: String?,
    /** The process exit status, when the OS reported one. */
    val status: Int,
    /** The crash stack trace, when the OS let this app read it; null when it did not. */
    val trace: String?,
)

/** The exit reasons that count as a crash for the catcher, mirroring `ApplicationExitInfo`. */
object CrashReasons {
    /** The app threw an uncaught exception (a Java/Kotlin crash). */
    const val CRASH = 4

    /** The app died in native code (a segfault, an abort). */
    const val CRASH_NATIVE = 5

    /** The system killed the app for not responding. */
    const val ANR = 6

    /** True when [reason] is a crash the catcher reports (a Java crash, a native crash, an ANR). */
    fun isCrash(reason: Int): Boolean = reason == CRASH || reason == CRASH_NATIVE || reason == ANR
}
