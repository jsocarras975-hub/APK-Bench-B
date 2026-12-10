package dev.ide.core.project

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * AI Fix-it that applies the fix: the structured patch the AI is asked to include in its suggestion.
 *
 * The suggestion carries one patch block:
 * ```
 * ```fix
 * file: app/src/main/java/com/example/MainActivity.kt
 * find:
 *     val x = foo()
 * replace:
 *     val x = bar()
 * ```
 * ```
 * The `find` text must match the file exactly once — zero matches means the file already changed (or the
 * AI guessed the text), two or more means the fix is ambiguous, and both stop with a plain message
 * rather than editing the wrong place. The file path must stay inside the project. Only one patch per
 * suggestion, and only the file the AI named is touched.
 */
object FixPatch {

    /** One parsed patch: the file (relative to the project root) and the exact text to replace. */
    data class Patch(val file: String, val find: String, val replace: String)

    sealed interface ParseResult {
        data class Ok(val patch: Patch) : ParseResult
        data class Failed(val message: String) : ParseResult
    }

    sealed interface ApplyResult {
        /** The fix is in: the file it landed in and the line it starts on. */
        data class Applied(val file: String, val line: Int) : ApplyResult

        /** Nothing was changed; [message] says why, in plain words. */
        data class Failed(val message: String) : ApplyResult
    }

    /** Parse the ```fix block out of an AI suggestion, or the reason there is none to apply. */
    fun parse(suggestionText: String): ParseResult {
        val start = suggestionText.indexOf(FENCE)
        if (start < 0) return ParseResult.Failed("The suggestion had no fix to apply.")
        val afterFence = suggestionText.substring(start + FENCE.length)
        val end = afterFence.indexOf(FENCE)
        if (end < 0) return ParseResult.Failed("The fix block in the suggestion was not closed.")
        val body = afterFence.substring(0, end)
        val lines = body.lines()
        val fileLine = lines.firstOrNull { it.trim().startsWith("file:") }
            ?: return ParseResult.Failed("The fix block did not name a file.")
        val file = fileLine.trim().removePrefix("file:").trim()
        if (file.isEmpty()) return ParseResult.Failed("The fix block named an empty file.")
        val findAt = lines.indexOfFirst { it.trim() == "find:" }
        val replaceAt = lines.indexOfFirst { it.trim() == "replace:" }
        if (findAt < 0 || replaceAt < 0 || replaceAt <= findAt) {
            return ParseResult.Failed("The fix block needs a find: part and a replace: part.")
        }
        val find = lines.subList(findAt + 1, replaceAt).joinToString("\n").trimEnd('\n')
        val replace = lines.subList(replaceAt + 1, lines.size).joinToString("\n").trimEnd('\n')
        if (find.isBlank()) return ParseResult.Failed("The fix block's find: part was empty.")
        return ParseResult.Ok(Patch(file, find, replace))
    }

    /** Apply [patch] inside [projectRoot]: replace its `find` text exactly once. */
    fun apply(projectRoot: Path, patch: Patch): ApplyResult {
        if (patch.file.startsWith("/") || patch.file.contains("..")) {
            return ApplyResult.Failed("The fix named a file outside the project (${patch.file}).")
        }
        val file = projectRoot.resolve(patch.file).normalize()
        if (!file.startsWith(projectRoot.normalize())) {
            return ApplyResult.Failed("The fix named a file outside the project (${patch.file}).")
        }
        if (!file.exists() || !Files.isRegularFile(file)) {
            return ApplyResult.Failed("The file the fix named does not exist: ${patch.file}.")
        }
        val text = runCatching { file.readText() }.getOrElse {
            return ApplyResult.Failed("Could not read ${patch.file}: ${it.message}")
        }
        val first = text.indexOf(patch.find)
        if (first < 0) {
            return ApplyResult.Failed(
                "The text to replace was not found in ${patch.file} — it may already have changed.",
            )
        }
        if (text.indexOf(patch.find, first + 1) >= 0) {
            return ApplyResult.Failed(
                "The text to replace appears more than once in ${patch.file} — the fix is ambiguous, so nothing was changed.",
            )
        }
        val line = text.substring(0, first).count { it == '\n' } + 1
        val updated = text.substring(0, first) + patch.replace + text.substring(first + patch.find.length)
        runCatching { file.writeText(updated) }.onFailure {
            return ApplyResult.Failed("Could not write ${patch.file}: ${it.message}")
        }
        return ApplyResult.Applied(patch.file, line)
    }

    private const val FENCE = "```fix"
}
