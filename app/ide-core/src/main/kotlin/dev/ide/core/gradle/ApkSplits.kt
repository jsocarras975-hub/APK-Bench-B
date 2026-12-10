package dev.ide.core.gradle

import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * Per-ABI split APKs: one small APK per phone type instead of one fat universal APK.
 *
 * Turns the splits on by inserting a `splits { abi { … } }` block into the `android {}` block of the
 * app module's build file (Kotlin or Groovy, by extension), with a marker comment so a second call
 * finds it and leaves it alone. The block lists the four ABIs with arm64-v8a first and turns the
 * universal APK off — the build then writes one APK per ABI under
 * `build/outputs/apk/<variant>/`, which [dev.ide.core.project.ProjectManager.findBuiltApks] already
 * walks, so every split lands in My APKs like a normal build.
 *
 * A project that already has its own `splits` block is never touched: the result says so, and the
 * build goes ahead with the project's own splits.
 */
object ApkSplits {

    /** The ABIs a per-ABI build produces, in order (the device's own first). */
    val SPLIT_ABIS = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")

    sealed interface Result {
        /** The splits block was inserted. */
        data object Inserted : Result

        /** The marker comment is already there: Bench-B turned splits on before. */
        data object AlreadyPresent : Result

        /** Nothing was changed; [message] says why, in plain words. */
        data class Failed(val message: String) : Result
    }

    /** The marker comment the inserted block carries, so a second call recognises it. */
    const val MARKER = "Added by APK Bench-B: one small APK per phone type (per-ABI splits)."

    /**
     * Turn per-ABI splits on in [buildFile] (the app module's `build.gradle` or `build.gradle.kts`).
     */
    fun enable(buildFile: Path): Result {
        val text = runCatching { buildFile.readText() }.getOrElse {
            return Result.Failed("Could not read ${buildFile.fileName}.")
        }
        if (MARKER in text) return Result.AlreadyPresent
        if (Regex("""\bsplits\s*\{""").containsMatchIn(GradleScript.maskComments(text))) {
            return Result.Failed("This project already has a splits block — edit it by hand if the ABIs need changing.")
        }
        val androidRange = GradleScript.blockBodyRange(text, "android")
            ?: return Result.Failed("No android { } block found in ${buildFile.fileName}.")
        val isKts = buildFile.fileName.toString().endsWith(".kts")
        val block = if (isKts) ktsBlock() else groovyBlock()
        val insertAt = androidRange.last + 1
        val updated = text.substring(0, insertAt) + "\n    // $MARKER\n$block\n" + text.substring(insertAt)
        runCatching { buildFile.writeText(updated) }.onFailure {
            return Result.Failed("Could not write ${buildFile.fileName}: ${it.message}")
        }
        return Result.Inserted
    }

    private fun ktsBlock(): String {
        val abis = SPLIT_ABIS.joinToString(", ") { "\"$it\"" }
        return """
            |    splits {
            |        abi {
            |            isEnable = true
            |            reset()
            |            include($abis)
            |            isUniversalApk = false
            |        }
            |    }
        """.trimMargin()
    }

    private fun groovyBlock(): String {
        val abis = SPLIT_ABIS.joinToString(", ") { "\"$it\"" }
        return """
            |    splits {
            |        abi {
            |            enable true
            |            reset()
            |            include $abis
            |            universalApk false
            |        }
            |    }
        """.trimMargin()
    }
}
