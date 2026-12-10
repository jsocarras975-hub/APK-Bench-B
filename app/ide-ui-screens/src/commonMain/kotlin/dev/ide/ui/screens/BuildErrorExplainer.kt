package dev.ide.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.ide.ui.backend.BuildDiagnosticUi
import dev.ide.ui.backend.IdeBackend
import dev.ide.ui.backend.UiAgentRole
import dev.ide.ui.backend.UiSeverity
import dev.ide.ui.icons.CaIcons
import dev.ide.ui.theme.Ca
import dev.ide.ui.generated.resources.Res
import dev.ide.ui.generated.resources.fix_it_apply
import dev.ide.ui.generated.resources.fix_it_applying
import dev.ide.ui.generated.resources.fix_it_asking
import dev.ide.ui.generated.resources.fix_it_local_llm
import dev.ide.ui.generated.resources.fix_it_local_llm_hint
import dev.ide.ui.generated.resources.fix_it_local_llm_set
import dev.ide.ui.generated.resources.fix_it_suggest
import dev.ide.ui.generated.resources.fix_it_suggestion_title
import dev.ide.ui.generated.resources.fix_it_unavailable_busy
import dev.ide.ui.generated.resources.fix_it_unavailable_error
import dev.ide.ui.generated.resources.fix_it_unavailable_no_answer
import dev.ide.ui.generated.resources.fix_it_unavailable_signin
import dev.ide.ui.generated.resources.fix_it_where_else
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * Plain-language build errors, in layman's terms.
 *
 * Diagnostics already arrive structured ([BuildDiagnosticUi]: kind + message) at the UI boundary, so
 * this file is only a mapper — it never rebuilds the diagnostics pipeline and never touches the raw
 * log. A matched pattern gives a one-line headline plus one short "what to try"; anything unmatched
 * falls back to a plain generic headline and the raw log, never a guessed explanation.
 *
 * Used by [RunScreen]'s build strip and by the one-tap screen's failure view, in both cases shown
 * ABOVE the untouched diagnostics list / raw log.
 */
data class PlainBuildExplanation(
    /** One plain line: what went wrong, in layman's terms. */
    val headline: String,
    /** One short plain sentence: what to try next. */
    val tryNext: String,
)

/** The plain explanation for one structured diagnostic — a matched pattern, a kind fallback, or generic. */
fun explainBuildDiagnostic(diagnostic: BuildDiagnosticUi): PlainBuildExplanation =
    matchSpecific(diagnostic.message) ?: kindFallback(diagnostic.kind)

/**
 * The plain explanation for a failed build: the first error diagnostic first, then — when the
 * diagnostics say nothing specific (Gradle sync and download failures often never become one) — the
 * error-looking lines of the raw log, then the kind fallback, then generic. Never guesses.
 */
fun explainBuildFailure(
    diagnostics: List<BuildDiagnosticUi>,
    logMessages: List<String>,
): PlainBuildExplanation {
    val firstError = diagnostics.firstOrNull { it.severity == UiSeverity.Error }
    if (firstError != null) {
        matchSpecific(firstError.message)?.let { return it }
    }
    // No pre-filter on the log lines: the needles are error-specific phrases ("could not resolve",
    // "unresolved reference"), so a plain progress line ("Dexing…", "Building…") matches nothing.
    // A bare "Execution failed for task" summary is only a fallback: the real cause usually sits on
    // a line near it, so specific matches win over it.
    for (includeSummary in listOf(false, true)) {
        for (line in logMessages) {
            matchSpecific(line, includeSummary)?.let { return it }
        }
    }
    if (firstError != null) return kindFallback(firstError.kind)
    return GENERIC
}

private val GENERIC = PlainBuildExplanation(
    headline = "The build stopped — here's what the log says.",
    tryNext = "The raw log below has the full error. Look for the first line starting with 'error' — it usually names the file and the problem.",
)

/** One known failure shape: the phrases it shows up as, and the plain words for it. [summary] marks
 *  a line that only says a step failed, without naming the cause — it loses to specific matches. */
private data class ErrorPattern(
    val headline: String,
    val tryNext: String,
    val needles: List<String>,
    val summary: Boolean = false,
)

private val PATTERNS = listOf(
    // The one Juan has actually hit: a missing import line (build #4: "Unresolved reference:
    // one_tap_build_title"; the ads-strip repair: "Unresolved reference 'Context'").
    ErrorPattern(
        headline = "A name in the code can't be found — it's probably a missing import.",
        tryNext = "Open the file the error points to and check the underlined name. If it's a class from another file or library, add the import line at the top of the file — a missing import is the usual cause.",
        needles = listOf(
            "unresolved reference", "unresolved import", "cannot find symbol",
            "cannot resolve symbol", "symbol not found", "unresolved symbol",
        ),
    ),
    ErrorPattern(
        headline = "A piece of the Android toolset is missing on this phone.",
        tryNext = "Open Settings and check the SDK — the Android SDK (platform tools and the platform your project targets) needs to be installed first.",
        needles = listOf(
            "sdk location not found", "sdk not found", "android sdk is missing",
            "android sdk not found", "sdk not installed", "no android sdk", "sdk.dir",
        ),
    ),
    ErrorPattern(
        headline = "The NDK — the tool for native code — is missing.",
        tryNext = "Install the NDK from the SDK Manager, or remove the native part of the project if it doesn't need it.",
        needles = listOf("ndk not found", "ndk is missing", "no ndk", "ndk location"),
    ),
    ErrorPattern(
        headline = "The build couldn't download a library it needs.",
        tryNext = "Check the phone's internet connection, then try the build again. If it still fails, the library version the project asks for may not exist.",
        needles = listOf(
            "could not resolve", "failed to resolve", "could not download",
            "no cached version", "unable to resolve dependency", "failed to download",
            "offline mode",
        ),
    ),
    ErrorPattern(
        headline = "The build couldn't reach the internet.",
        tryNext = "Check the connection and try again — downloads of libraries and tools need it.",
        needles = listOf(
            "unknownhostexception", "connection refused", "network is unreachable",
            "sockettimeoutexception", "no internet", "failed to connect",
        ),
    ),
    ErrorPattern(
        headline = "The project setup step failed before building started.",
        tryNext = "Open the raw log and look for the first 'error' line — it usually names the setting or file that broke the setup.",
        needles = listOf("gradle sync failed", "sync failed", "could not create service"),
    ),
    ErrorPattern(
        headline = "A build plugin the project asks for isn't available here.",
        tryNext = "Check the import notes for the project — the importer lists plugins it couldn't run. The project may need a plugin this app can't run on a phone.",
        needles = listOf(
            "plugin with id", "plugin [id", "plugin was not found", "unknown plugin",
            "could not find plugin", "plugin not found",
        ),
    ),
    ErrorPattern(
        headline = "There's a mistake in the code — the compiler stopped on it.",
        tryNext = "Open the file and line the error points to and fix the underlined part, then build again.",
        needles = listOf(
            "type mismatch", "expecting a top level declaration", "expecting an element",
            "syntax error", "illegal start of expression", "';' expected",
        ),
    ),
    ErrorPattern(
        headline = "The signing key couldn't be read — the password may be wrong or the key is missing.",
        tryNext = "Check the keystore in Settings → Signing: the right key needs to be there, with the right password, and assigned to the release build.",
        needles = listOf(
            "keystore was tampered", "keystore password was incorrect", "failed to read key",
            "keystore", "signing config", "cannot sign", "signing key",
        ),
    ),
    ErrorPattern(
        headline = "The app's manifest — the file that describes the app to Android — has a problem.",
        tryNext = "Open AndroidManifest.xml and check the line the error names. A missing activity, permission or setting there stops the build.",
        needles = listOf(
            "manifest merger failed", "failed to process manifest",
            "failed processing manifest", "error in androidmanifest",
        ),
    ),
    ErrorPattern(
        headline = "Two libraries bring the same code, and they clash.",
        tryNext = "Look for two versions of the same library in the project's dependencies and remove one.",
        needles = listOf(
            "duplicate class", "multiple dex files define", "program type already present",
        ),
    ),
    ErrorPattern(
        headline = "The phone ran out of memory while building.",
        tryNext = "Close other apps and try again. For a big project, turn on low-memory mode in Settings → Build runtime first.",
        needles = listOf(
            "outofmemoryerror", "out of memory", "java heap space",
            "gc overhead limit exceeded",
        ),
    ),
    ErrorPattern(
        headline = "The project needs a different Java version than this build used.",
        tryNext = "Check what Java version the project asks for in its build files and match it in Settings → Build runtime.",
        needles = listOf(
            "unsupported class file major version", "invalid source release",
            "invalid target release", "unsupported java version", "requires java",
        ),
    ),
    ErrorPattern(
        headline = "There's a problem in one of the app's resource files — a layout, image or text file.",
        tryNext = "Open the file the error names and check the line it points to — a typo in a layout or a missing image is the usual cause.",
        needles = listOf(
            "failed linking references", "failed linking file resources",
            "resource linking failed", "aapt2", "failed to compile values",
        ),
    ),
    ErrorPattern(
        headline = "The step that packs the code into the app file failed.",
        tryNext = "This is usually a knock-on from another error — check the first error in the log. If the project is very large, it may need multidex.",
        needles = listOf("failed to dex", "dexing failed", "cannot fit requested classes"),
    ),
    ErrorPattern(
        headline = "One build step failed — the log names which one.",
        tryNext = "Look for the first error above the 'Execution failed' line in the raw log; that's the real cause.",
        needles = listOf("execution failed for task"),
        summary = true,
    ),
)

/** The first pattern whose phrases appear in [text], or null when nothing matches. Order matters: the
 *  specific shapes above are checked before the broad kind fallbacks in [kindFallback]. With
 *  [includeSummary] false, the "a step failed" summary pattern is skipped. */
private fun matchSpecific(text: String, includeSummary: Boolean = true): PlainBuildExplanation? {
    val lower = text.lowercase()
    for (pattern in PATTERNS) {
        if (pattern.summary && !includeSummary) continue
        if (pattern.needles.any { it in lower }) {
            return PlainBuildExplanation(pattern.headline, pattern.tryNext)
        }
    }
    return null
}

/** What a diagnostic kind means on its own, when its message matches no known pattern. */
private fun kindFallback(kind: String): PlainBuildExplanation = when (kind.lowercase()) {
    "compiler" -> PlainBuildExplanation(
        headline = "There's a mistake in the code — the compiler stopped on it.",
        tryNext = "Open the file and line the error points to and fix the underlined part, then build again.",
    )
    "resource" -> PlainBuildExplanation(
        headline = "There's a problem in one of the app's resource files — a layout, image or text file.",
        tryNext = "Open the file the error names and check the line it points to — a typo in a layout or a missing image is the usual cause.",
    )
    "dex" -> PlainBuildExplanation(
        headline = "The step that packs the code into the app file failed.",
        tryNext = "This is usually a knock-on from another error — check the first error in the log. If the project is very large, it may need multidex.",
    )
    "dependency" -> PlainBuildExplanation(
        headline = "The build couldn't download a library it needs.",
        tryNext = "Check the phone's internet connection, then try the build again. If it still fails, the library version the project asks for may not exist.",
    )
    "packaging" -> PlainBuildExplanation(
        headline = "The final packaging step failed — the app file couldn't be put together or signed.",
        tryNext = "Check the log for the signing or packaging error. If it's signing, check the keystore in Settings → Signing.",
    )
    "lint" -> PlainBuildExplanation(
        headline = "A code check built into the build found a problem.",
        tryNext = "Open the file the error points to — the check names the problem there.",
    )
    else -> GENERIC
}

/** The plain-language card: headline + what to try, shown above the raw diagnostics / log. */
@Composable
fun PlainErrorCard(
    explanation: PlainBuildExplanation,
    modifier: Modifier = Modifier,
    fixIt: @Composable (() -> Unit)? = null,
) {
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
            fixIt?.invoke()
        }
    }
}

// ---------------------------------------------------------------------------
// AI Fix-it (Phase 5; applies the fix since Phase 7)
// ---------------------------------------------------------------------------

/**
 * The local LLM on this phone: llama-server in Termux speaks the OpenAI chat API on 127.0.0.1:8080.
 * The gateway takes the base URL (the client appends `/chat/completions`); the model name is what the
 * server reports, with "local" as the fallback when it does not answer a model list.
 */
private const val LOCAL_LLM_BASE_URL = "http://127.0.0.1:8080/v1"
private const val LOCAL_LLM_MODEL = "local"

/**
 * "Suggest a fix" on a plain-error card. It asks the app's existing AI
 * (Free AI or the user's own configured provider, through [IdeBackend.agent])
 * for a fix for this one build error and shows the suggestion in plain words
 * under the card. When the project is known ([projectRootPath]), the suggestion may carry a patch
 * block, and "Apply this fix" edits exactly the file and lines it names — once, and only on tap.
 * It never starts a new AI session, so the open chat is untouched;
 * the reply also lands in the AI chat.
 */
sealed interface AiFixItState {
    data object Idle : AiFixItState
    data object Checking : AiFixItState
    /** The AI path can't be used — [message] says why, in plain words. */
    data class Unavailable(val message: String) : AiFixItState
    data object Asking : AiFixItState
    data class Suggestion(val text: String) : AiFixItState
}

@Composable
fun AiFixItSection(
    backend: IdeBackend,
    explanation: PlainBuildExplanation,
    rawError: String,
    /** The project the fix applies to, when it is known (the one-tap screen); null shows suggestions only. */
    projectRootPath: String? = null,
    modifier: Modifier = Modifier,
) {
    var state by remember { mutableStateOf<AiFixItState>(AiFixItState.Idle) }
    var askedAfter by remember { mutableStateOf<Int?>(null) }
    /** The outcome of the last "Apply this fix" tap, when one happened. */
    var applyMessage by remember { mutableStateOf<String?>(null) }
    /** True while an apply is running. */
    var applying by remember { mutableStateOf(false) }
    /** True once the local-LLM preset was set this session (the Idle view then says so). */
    var localLlmSet by remember { mutableStateOf(false) }
    val chatState by backend.agent.chatState.collectAsState()
    val scope = rememberCoroutineScope()
    // Read the plain-words strings here, in composition: stringResource can't
    // be called from LaunchedEffect or a coroutine.
    val unavailableError = stringResource(Res.string.fix_it_unavailable_error)
    val unavailableNoAnswer = stringResource(Res.string.fix_it_unavailable_no_answer)
    val unavailableSignin = stringResource(Res.string.fix_it_unavailable_signin)
    val unavailableBusy = stringResource(Res.string.fix_it_unavailable_busy)

    // Watch for the reply to the question this section asked: the first
    // assistant message that appears after the question was sent.
    LaunchedEffect(chatState, askedAfter) {
        val after = askedAfter ?: return@LaunchedEffect
        val reply = chatState.messages.drop(after)
            .firstOrNull { it.role == UiAgentRole.ASSISTANT } ?: return@LaunchedEffect
        if (reply.streaming) return@LaunchedEffect
        askedAfter = null
        state = when {
            reply.isError -> AiFixItState.Unavailable(unavailableError)
            reply.text.isBlank() -> AiFixItState.Unavailable(unavailableNoAnswer)
            else -> AiFixItState.Suggestion(reply.text)
        }
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (val current = state) {
            AiFixItState.Idle, AiFixItState.Checking -> {
                if (localLlmSet) {
                    Text(
                        stringResource(Res.string.fix_it_local_llm_set),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(
                    onClick = {
                        if (current != AiFixItState.Idle) return@TextButton
                        scope.launch {
                            state = AiFixItState.Checking
                            val freeAi = backend.agent.freeAi.value
                            val configured = runCatching { backend.agent.config().configured }
                                .getOrDefault(false)
                            if (!configured && !(freeAi.signedIn && freeAi.enabled)) {
                                state = AiFixItState.Unavailable(
                                    unavailableSignin,
                                )
                                return@launch
                            }
                            if (backend.agent.chatState.value.busy) {
                                state = AiFixItState.Unavailable(
                                    unavailableBusy,
                                )
                                return@launch
                            }
                            val prompt = buildString {
                                append("You are helping a beginner fix a failed Android app build ")
                                append("in APK Bench-B. The build failed with this explanation: \"")
                                append(explanation.headline)
                                append(" — ")
                                append(explanation.tryNext)
                                append("\". The raw error is: \"")
                                append(rawError.take(2000))
                                append("\". Suggest ONE concrete fix in plain words, step by step. ")
                                append("Do NOT change any files. Do NOT use any tools. Do NOT ask ")
                                append("me to run anything. Just explain what to change and where. ")
                                append("Keep it short.")
                                if (projectRootPath != null) {
                                    append(" If you know the exact fix, also include it as a patch block at the end of your answer, exactly like this: ```fix\nfile: <path relative to the project, e.g. app/src/main/java/com/example/MainActivity.kt>\nfind:\n<the exact lines to replace, copied from the file>\nreplace:\n<the new lines>\n``` The find: lines must match the file exactly, or the fix cannot be applied.")
                                }
                            }
                            val before = backend.agent.chatState.value.messages.size
                            backend.agent.send(prompt)
                            askedAfter = before
                            state = AiFixItState.Asking
                            // Watchdog: if no reply arrives, say so instead of
                            // leaving "Asking…" on screen forever.
                            delay(60_000)
                            if (state == AiFixItState.Asking) {
                                askedAfter = null
                                state = AiFixItState.Unavailable(
                                    unavailableNoAnswer,
                                )
                            }
                        }
                    },
                    enabled = current == AiFixItState.Idle,
                ) {
                    Text(stringResource(Res.string.fix_it_suggest))
                }
            }
            AiFixItState.Asking -> {
                Text(
                    stringResource(Res.string.fix_it_asking),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            is AiFixItState.Unavailable -> {
                Text(
                    current.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // No AI is configured at all: offer the local LLM on this phone instead — llama-server
                // in Termux, no key and no internet, so code never leaves the phone.
                if (current.message == unavailableSignin) {
                    Text(
                        stringResource(Res.string.fix_it_local_llm_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = {
                            scope.launch {
                                backend.agent.setGateway(LOCAL_LLM_BASE_URL, LOCAL_LLM_MODEL, "")
                                backend.agent.selectProvider("gateway")
                                // Prefer the model the server actually serves, when it answers.
                                val models = runCatching { backend.agent.fetchGatewayModels() }.getOrNull()
                                models?.firstOrNull()?.let { backend.agent.setModel(it.id) }
                                localLlmSet = true
                                state = AiFixItState.Idle
                            }
                        },
                    ) {
                        Text(stringResource(Res.string.fix_it_local_llm))
                    }
                }
            }
            is AiFixItState.Suggestion -> {
                Text(
                    stringResource(Res.string.fix_it_suggestion_title),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    current.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(Res.string.fix_it_where_else),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // One tap applies the patch block the suggestion carries — only when the project is
                // known and the reply actually has one. The engine replaces the named text exactly
                // once, and says plainly when it cannot.
                if (projectRootPath != null && current.text.contains("```fix")) {
                    if (applying) {
                        Text(
                            stringResource(Res.string.fix_it_applying),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        TextButton(
                            onClick = {
                                scope.launch {
                                    applying = true
                                    applyMessage = null
                                    val result = backend.projects.applyFixPatch(projectRootPath, current.text)
                                    applyMessage = result.message
                                    applying = false
                                }
                            },
                        ) {
                            Text(stringResource(Res.string.fix_it_apply))
                        }
                    }
                }
                applyMessage?.let { message ->
                    Text(
                        message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
