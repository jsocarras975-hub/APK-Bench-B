package dev.ide.android

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import dev.ide.core.CrashWatcher
import dev.ide.core.ProcessExit

/**
 * On-device [CrashWatcher]: the OS exit history for any package (Android 11+).
 *
 * `ActivityManager.getHistoricalProcessExitReasons` answers for any package — no permission needed for
 * the reasons themselves. The stack trace (`ApplicationExitInfo.getTraceInputStream`) is handed out only
 * when the OS allows it: for a Java crash it usually is; for other exits, or on some devices, it comes
 * back null, and the report then says the trace is unavailable instead of inventing one.
 */
class AndroidCrashWatcher(context: Context) : CrashWatcher {
    private val context = context.applicationContext

    override fun recentExits(packageName: String, maxResults: Int): List<ProcessExit> {
        if (Build.VERSION.SDK_INT < 30) return emptyList()
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return emptyList()
        return runCatching {
            am.getHistoricalProcessExitReasons(packageName, 0, maxResults).map { exit ->
                ProcessExit(
                    packageName = packageName,
                    processName = exit.processName ?: packageName,
                    timestampMs = exit.timestamp,
                    reason = exit.reason,
                    reasonText = reasonText(exit.reason),
                    description = exit.description,
                    status = exit.status,
                    trace = readTrace(exit),
                )
            }
        }.getOrDefault(emptyList())
    }

    /** The trace text for [exit], bounded so a tombstone cannot flood memory; null when the OS says no. */
    private fun readTrace(exit: ApplicationExitInfo): String? = runCatching {
        exit.traceInputStream?.use { stream ->
            val bytes = stream.readBytes().take(MAX_TRACE_BYTES).toByteArray()
            String(bytes, Charsets.UTF_8)
        }
    }.getOrNull()

    private fun reasonText(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_CRASH -> "Crashed"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "Crashed in native code"
        ApplicationExitInfo.REASON_ANR -> "Killed for not responding"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "Killed to free memory"
        ApplicationExitInfo.REASON_SIGNALED -> "Killed by a signal"
        ApplicationExitInfo.REASON_EXIT_SELF -> "The app closed itself"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "Failed to start"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "Killed when its permissions changed"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Killed for using too many resources"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "Stopped by the user"
        ApplicationExitInfo.REASON_USER_STOPPED -> "Stopped by the user"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "Stopped when a service it needed died"
        ApplicationExitInfo.REASON_OTHER -> "Stopped for another reason"
        else -> "Unknown"
    }

    private companion object {
        /** The most trace bytes read for one exit; the report keeps less than this. */
        const val MAX_TRACE_BYTES = 64 * 1024
    }
}
