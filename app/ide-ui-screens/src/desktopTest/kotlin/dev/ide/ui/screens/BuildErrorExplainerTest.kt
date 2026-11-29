package dev.ide.ui.screens

import dev.ide.ui.backend.BuildDiagnosticUi
import dev.ide.ui.backend.UiSeverity
import kotlin.test.Test
import kotlin.test.assertEquals

/** The plain-language build error explainer, over the texts the build actually produces. */
class BuildErrorExplainerTest {

    private fun error(message: String, kind: String = "compiler") =
        BuildDiagnosticUi(severity = UiSeverity.Error, message = message, kind = kind)

    private fun headline(message: String, kind: String = "compiler") =
        explainBuildDiagnostic(error(message, kind)).headline

    @Test
    fun missingImportIsTheRealFailureJuanHit() {
        // Build #4: a missing import in ProjectsHomeScreen.kt — "Unresolved reference:
        // one_tap_build_title"; the ads-strip repair: "Unresolved reference 'Context'".
        assertEquals(
            "A name in the code can't be found — it's probably a missing import.",
            headline("Unresolved reference: one_tap_build_title"),
        )
        assertEquals(
            "A name in the code can't be found — it's probably a missing import.",
            headline("e: file.kt: (12, 5): Unresolved reference 'Context'"),
        )
        assertEquals(
            "A name in the code can't be found — it's probably a missing import.",
            headline("MainActivity.java:32: error: cannot find symbol: variable foo"),
        )
    }

    @Test
    fun missingSdkAndNdkAreNamed() {
        assertEquals(
            "A piece of the Android toolset is missing on this phone.",
            headline("SDK location not found. Define a valid SDK location with an ANDROID_HOME environment variable or by setting the sdk.dir path in your project's local properties file."),
        )
        assertEquals(
            "The NDK — the tool for native code — is missing.",
            headline("NDK not found. Please install NDK version 26.1.10909125."),
        )
    }

    @Test
    fun downloadAndNetworkFailuresAreNamed() {
        assertEquals(
            "The build couldn't download a library it needs.",
            headline("Could not resolve all files for configuration ':app:debugRuntimeClasspath'."),
            kind = "dependency",
        )
        assertEquals(
            "The build couldn't reach the internet.",
            headline("Caused by: java.net.UnknownHostException: dl.google.com"),
        )
    }

    @Test
    fun signingDuplicateAndMemoryFailuresAreNamed() {
        assertEquals(
            "The signing key couldn't be read — the password may be wrong or the key is missing.",
            headline("Failed to read key upload from store: Keystore was tampered with, or password was incorrect"),
            kind = "packaging",
        )
        assertEquals(
            "Two libraries bring the same code, and they clash.",
            headline("Duplicate class com.example.Foo found in modules lib-a-1.0.aar and lib-b-2.0.aar"),
            kind = "dex",
        )
        assertEquals(
            "The phone ran out of memory while building.",
            headline("java.lang.OutOfMemoryError: Java heap space"),
        )
    }

    @Test
    fun manifestAndResourceFailuresAreNamed() {
        assertEquals(
            "The app's manifest — the file that describes the app to Android — has a problem.",
            headline("Manifest merger failed: Attribute application@label value=(@string/app_name) from AndroidManifest.xml"),
        )
        assertEquals(
            "There's a problem in one of the app's resource files — a layout, image or text file.",
            headline("AndroidManifest.xml: error: resource style/Theme.App not found."),
            kind = "resource",
        )
    }

    @Test
    fun unknownErrorsFallBackToGenericNeverAGuess() {
        assertEquals(
            "The build stopped — here's what the log says.",
            headline("Some tool broke in a way nobody has seen before"),
        )
        assertEquals(
            "The build stopped — here's what the log says.",
            explainBuildFailure(emptyList(), emptyList()).headline,
        )
    }

    @Test
    fun kindFallbackCoversUnmatchedMessages() {
        assertEquals(
            "The final packaging step failed — the app file couldn't be put together or signed.",
            headline("Something went wrong while packaging", kind = "packaging"),
        )
    }

    @Test
    fun logLinesExplainFailuresWithNoDiagnostic() {
        // Gradle sync / download failures often never become a diagnostic — the log carries them.
        val explanation = explainBuildFailure(
            diagnostics = emptyList(),
            logMessages = listOf(
                "Starting build…",
                "Execution failed for task ':app:checkDebugAarMetadata'.",
                "Could not resolve all files for configuration ':app:debugRuntimeClasspath'.",
            ),
        )
        assertEquals("The build couldn't download a library it needs.", explanation.headline)
    }

    @Test
    fun logProgressLinesDoNotTriggerAFalseMatch() {
        // A plain "Dexing…" progress line must not read as a dex failure.
        assertEquals(
            "The build stopped — here's what the log says.",
            explainBuildFailure(
                diagnostics = emptyList(),
                logMessages = listOf("Dexing classes…", "Building…"),
            ).headline,
        )
    }
}
