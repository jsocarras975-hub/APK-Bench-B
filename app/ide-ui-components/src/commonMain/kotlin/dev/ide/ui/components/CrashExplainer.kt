package dev.ide.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.ide.ui.backend.AppLogLineUi
import dev.ide.ui.backend.UiLogLevel
import dev.ide.ui.icons.CaIcons
import dev.ide.ui.theme.Ca

/**
 * Plain-language crash explanations for the Logcat tab, in layman's terms.
 *
 * A crash arrives from a running debug app as ONE forwarded record: `FATAL EXCEPTION` plus its
 * stack trace in the message (tag `AndroidRuntime`). This file is only a mapper over that text —
 * the same shape as the build-error explainer ([PlainBuildExplanation] in `:ide-ui-screens`) — so
 * the Logcat tab can say *why* the app crashed at the top, above the untouched log lines.
 * Anything unmatched falls back to a plain generic headline and the raw trace, never a guessed cause.
 */
data class PlainCrashExplanation(
    /** One plain line: what went wrong, in layman's terms. */
    val headline: String,
    /** One short plain sentence: what to try next. */
    val tryNext: String,
    /** The exception class the trace names (e.g. `NullPointerException`), or "Crash". */
    val exception: String,
)

/** True when this Logcat record is a crash: a `FATAL EXCEPTION` trace, or an error record that carries a stack trace. */
fun isCrashRecord(line: AppLogLineUi): Boolean {
    if (line.message.contains("FATAL EXCEPTION", ignoreCase = true)) return true
    return line.level == UiLogLevel.Error && line.message.contains("\n\tat ")
}

/**
 * The plain explanation for the newest crash in the buffer, or null when no record is a crash.
 * The buffer is oldest-first, so the newest crash is the last match.
 */
fun explainCrash(lines: List<AppLogLineUi>): PlainCrashExplanation? {
    val crash = lines.lastOrNull { isCrashRecord(it) } ?: return null
    return explainCrashMessage(crash.message)
}

/** The plain explanation for one crash record's message. */
fun explainCrashMessage(message: String): PlainCrashExplanation {
    val exception = exceptionName(message)
    val matched = matchCrash(message) ?: CRASH_GENERIC
    return matched.copy(exception = exception)
}

private val CRASH_GENERIC = PlainCrashExplanation(
    headline = "Your app crashed — the log below shows why.",
    tryNext = "The crash trace below names the exception and the line in your code it came from. Start with the first line that mentions your app's package.",
    exception = "Crash",
)

/** One known crash shape: the phrases it shows up as, and the plain words for it. */
private data class CrashPattern(
    val headline: String,
    val tryNext: String,
    val needles: List<String>,
)

private val CRASH_PATTERNS = listOf(
    CrashPattern(
        headline = "Your app crashed because it used something that wasn't there.",
        tryNext = "Look for the line in your code the trace points to — something there is empty (null) when the app expected a real value. Check it exists before using it.",
        needles = listOf("nullpointerexception", "null pointer"),
    ),
    CrashPattern(
        headline = "Your app crashed trying to treat one kind of thing as another.",
        tryNext = "The trace names the two kinds involved. Find where the app converts between them and check the value really is the kind it expects.",
        needles = listOf("classcastexception"),
    ),
    CrashPattern(
        headline = "Your app tried to open a screen or app that isn't there.",
        tryNext = "Check the screen or link the app tried to open — its name may be misspelled, or the other app may not be installed.",
        needles = listOf("activitynotfoundexception"),
    ),
    CrashPattern(
        headline = "Your app crashed because it tried something it doesn't have permission for.",
        tryNext = "Check the permission the trace names — the app needs to ask for it (and the user needs to allow it) before doing that.",
        needles = listOf("securityexception"),
    ),
    CrashPattern(
        headline = "Your app ran out of memory and crashed.",
        tryNext = "The app is holding too much at once — big images or long lists are the usual cause. Free memory by loading less at a time.",
        needles = listOf("outofmemoryerror"),
    ),
    CrashPattern(
        headline = "Your app crashed because a piece of code it needs is missing from the build.",
        tryNext = "Check the class the trace names — its library may be missing from the project's dependencies, or the build may have left it out.",
        needles = listOf("classnotfoundexception", "noclassdeffounderror"),
    ),
    CrashPattern(
        headline = "Your app crashed looking for a layout, image or text it can't find.",
        tryNext = "Check the resource the trace names — its file may be missing, misspelled, or in the wrong folder.",
        needles = listOf("resources\$notfoundexception", "notfoundexception"),
    ),
    CrashPattern(
        headline = "Your app crashed because it did network work on the screen thread.",
        tryNext = "Move the download or network call off the main thread — into a background thread or coroutine — and update the screen when it finishes.",
        needles = listOf("networkonmainthreadexception"),
    ),
    CrashPattern(
        headline = "Your app crashed because something happened at the wrong time.",
        tryNext = "The trace names the line — usually a screen or piece of UI used before it was ready, or after it was already closed.",
        needles = listOf("illegalstateexception"),
    ),
    CrashPattern(
        headline = "Your app crashed showing a popup after its screen was already gone.",
        tryNext = "Only show dialogs and popups while the screen is still open — check the screen is alive first, or dismiss the popup when the screen closes.",
        needles = listOf("badtokenexception"),
    ),
    CrashPattern(
        headline = "Your app crashed reaching past the end of a list.",
        tryNext = "The trace names the line — check the list really has that many items before reading that position.",
        needles = listOf("indexoutofboundsexception", "arrayindexoutofboundsexception", "stringindexoutofboundsexception"),
    ),
    CrashPattern(
        headline = "Your app crashed using a value before it was set.",
        tryNext = "The trace names the value — it is marked to be set later, but the app used it before that happened. Set it first, or give it a starting value.",
        needles = listOf("uninitializedpropertyaccessexception", "lateinit property"),
    ),
    CrashPattern(
        headline = "Your app crashed because a number wasn't in the shape it expected.",
        tryNext = "Check the text the app tried to turn into a number — it may be empty, or contain letters or a decimal point.",
        needles = listOf("numberformatexception"),
    ),
    CrashPattern(
        headline = "Your app crashed dividing by zero.",
        tryNext = "Check the divisor on the line the trace names — make sure it can never be zero there.",
        needles = listOf("arithmeticexception"),
    ),
    CrashPattern(
        headline = "Your app was given a value it can't use.",
        tryNext = "The trace names the line — check what was passed in there against what the code expects.",
        needles = listOf("illegalargumentexception"),
    ),
)

/** The first pattern whose phrases appear in [message], or null when nothing matches. */
private fun matchCrash(message: String): PlainCrashExplanation? {
    val lower = message.lowercase()
    for (pattern in CRASH_PATTERNS) {
        if (pattern.needles.any { it in lower }) {
            return PlainCrashExplanation(pattern.headline, pattern.tryNext, exception = "Crash")
        }
    }
    return null
}

/**
 * The exception class the trace names: the first `SomethingException` / `SomethingError` token,
 * shortened to its simple name (e.g. `java.lang.NullPointerException` → `NullPointerException`).
 * Falls back to "Crash" when the trace names none.
 */
private fun exceptionName(message: String): String {
    val match = Regex("""[A-Za-z_][A-Za-z0-9_$.]*(Exception|Error)""").find(message) ?: return "Crash"
    return match.value.substringAfterLast('.').substringAfterLast('$')
}

/** The plain-language crash card: exception, headline + what to try, shown above the raw log lines. */
@Composable
fun CrashSummaryCard(explanation: PlainCrashExplanation, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(Ca.radius.md))
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            CaIcons.info, null,
            Modifier.size(18.dp).padding(top = 2.dp),
            tint = MaterialTheme.colorScheme.error,
        )
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                explanation.exception,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.error,
            )
            Text(
                explanation.headline,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                explanation.tryNext,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
