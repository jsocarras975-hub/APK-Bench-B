package dev.ide.core.project

import dev.ide.core.CrashReasons
import dev.ide.core.ProcessExit
import dev.ide.testkit.withTempDir
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The crash catcher parses stack traces, maps frames to project files, and remembers watched apps. */
class CrashCatcherTest {

    private val sampleTrace = """
        java.lang.NullPointerException: Attempt to invoke virtual method on a null object reference
            at com.example.app.MainActivity.onCreate(MainActivity.kt:42)
            at android.app.Activity.performCreate(Activity.java:8000)
            at android.app.ActivityThread.performLaunchActivity(ActivityThread.java:3500)
            at com.example.app.SettingsScreen.open(SettingsScreen.kt:17)
        Caused by: java.lang.IllegalStateException: bad state
            at com.example.app.SettingsScreen.open(SettingsScreen.kt:18)
    """.trimIndent()

    @Test
    fun parsesJavaStackFrames() {
        val frames = CrashCatcher.parseFrames(sampleTrace)
        assertEquals(5, frames.size)
        assertEquals("com.example.app.MainActivity", frames[0].className)
        assertEquals("onCreate", frames[0].method)
        assertEquals("MainActivity.kt", frames[0].file)
        assertEquals(42, frames[0].line)
        assertEquals("android.app.Activity", frames[1].className)
    }

    @Test
    fun mapsFramesToProjectFiles() = withTempDir { root ->
        val project = root.resolve("sample")
        project.resolve("app/src/main/java/com/example/app").createDirectories()
        project.resolve("app/src/main/java/com/example/app/MainActivity.kt").writeText("class MainActivity")
        project.resolve("app/src/main/java/com/example/app/SettingsScreen.kt").writeText("class SettingsScreen")

        val exit = ProcessExit(
            packageName = "com.example.app",
            processName = "com.example.app",
            timestampMs = 1_700_000_000_000L,
            reason = CrashReasons.CRASH,
            reasonText = "Crashed",
            description = "NullPointerException",
            status = 0,
            trace = sampleTrace,
        )
        val report = CrashCatcher.reportFor(exit, project)
        assertTrue(report.traceAvailable)
        assertEquals("Crashed", report.reasonText)
        assertEquals("app/src/main/java/com/example/app/MainActivity.kt", report.frames[0].projectPath)
        assertEquals(42, report.frames[0].line)
        // A framework frame has no project file.
        assertNull(report.frames[1].projectPath)
        assertEquals("Activity.java", report.frames[1].file)
    }

    @Test
    fun missingTraceIsReportedAsUnavailable() {
        val exit = ProcessExit(
            packageName = "com.example.app",
            processName = "com.example.app",
            timestampMs = 1_700_000_000_000L,
            reason = CrashReasons.CRASH,
            reasonText = "Crashed",
            description = null,
            status = 0,
            trace = null,
        )
        val report = CrashCatcher.reportFor(exit, null)
        assertTrue(!report.traceAvailable)
        assertNull(report.trace)
        assertTrue(report.frames.isEmpty())
    }

    @Test
    fun watchStoreRoundTrips() {
        val prefs = HashMap<String, String>()
        val store = CrashWatchStore(prefs::get, { k, v -> prefs[k] = v })
        store.watch(WatchedApp("com.example.app", "/x/app.apk", "/x", 0L))
        store.watch(WatchedApp("com.other.app", "/y/app.apk", "/y", 0L))
        assertEquals(listOf("com.example.app", "com.other.app"), store.list().map { it.packageName })
        store.markSeen("com.example.app", 123L)
        assertEquals(123L, store.list().first { it.packageName == "com.example.app" }.lastSeenMs)
        store.unwatch("com.other.app")
        assertEquals(listOf("com.example.app"), store.list().map { it.packageName })
    }

    @Test
    fun crashReasonsClassify() {
        assertTrue(CrashReasons.isCrash(CrashReasons.CRASH))
        assertTrue(CrashReasons.isCrash(CrashReasons.CRASH_NATIVE))
        assertTrue(CrashReasons.isCrash(CrashReasons.ANR))
        assertTrue(!CrashReasons.isCrash(3)) // LOW_MEMORY: the system working, not a crash
        assertTrue(!CrashReasons.isCrash(10)) // USER_REQUESTED
    }
}
