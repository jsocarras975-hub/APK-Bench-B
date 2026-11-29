package dev.ide.ui.components

import dev.ide.ui.backend.AppLogLineUi
import dev.ide.ui.backend.UiLogLevel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the Logcat tab's crash card says, from the forwarded crash record. */
class CrashExplainerTest {

    private fun crashLine(message: String) =
        AppLogLineUi(message, UiLogLevel.Error, tag = "AndroidRuntime", pid = 7, tid = 7)

    @Test
    fun aFatalExceptionRecordIsACrash() {
        assertTrue(isCrashRecord(crashLine("FATAL EXCEPTION: main\njava.lang.NullPointerException")))
        assertTrue(isCrashRecord(crashLine("FATAL EXCEPTION: main\nProcess: com.example.app, PID: 7")))
    }

    @Test
    fun anErrorWithAStackTraceIsACrashButAPlainErrorLineIsNot() {
        assertTrue(isCrashRecord(crashLine("java.lang.IllegalStateException\n\tat com.example.A.b(A.kt:7)")))
        assertFalse(isCrashRecord(AppLogLineUi("slow frame", UiLogLevel.Warn, tag = "Choreographer")))
        assertFalse(isCrashRecord(AppLogLineUi("something failed", UiLogLevel.Error, tag = "MainActivity")))
    }

    @Test
    fun noCrashInTheBufferMeansNoCard() {
        assertNull(explainCrash(listOf(AppLogLineUi("started", UiLogLevel.Info, tag = "MainActivity"))))
        assertNull(explainCrash(emptyList()))
    }

    @Test
    fun theNewestCrashWins() {
        val lines = listOf(
            crashLine("FATAL EXCEPTION: main\njava.lang.NullPointerException"),
            crashLine("FATAL EXCEPTION: main\njava.lang.IllegalStateException: oops"),
        )
        assertEquals("IllegalStateException", explainCrash(lines)?.exception)
    }

    @Test
    fun aNullPointerCrashIsExplainedInPlainWords() {
        val explanation = explainCrashMessage(
            "FATAL EXCEPTION: main\n" +
                "java.lang.NullPointerException: Attempt to invoke virtual method on a null object reference\n" +
                "\tat com.example.app.MainActivity.onCreate(MainActivity.kt:42)",
        )
        assertEquals("NullPointerException", explanation.exception)
        assertTrue("wasn't there" in explanation.headline, explanation.headline)
        assertTrue("null" in explanation.tryNext, explanation.tryNext)
    }

    @Test
    fun aMissingPermissionCrashNamesThePermission() {
        val explanation = explainCrashMessage(
            "FATAL EXCEPTION: main\njava.lang.SecurityException: Permission denied: missing CAMERA",
        )
        assertEquals("SecurityException", explanation.exception)
        assertTrue("permission" in explanation.headline, explanation.headline)
    }

    @Test
    fun anUnknownCrashFallsBackToGeneric() {
        // No Exception/Error class in the trace: the card still explains, with a plain "Crash" label.
        val explanation = explainCrashMessage("FATAL EXCEPTION: main\ncom.example.SomeWeirdThing: boom")
        assertEquals("Crash", explanation.exception)
        assertTrue("crashed" in explanation.headline, explanation.headline)
    }

    @Test
    fun aTraceWithNoExceptionClassFallsBackToCrash() {
        val explanation = explainCrashMessage("FATAL EXCEPTION: main\nProcess: com.example.app, PID: 7")
        assertEquals("Crash", explanation.exception)
    }
}
