package dev.ide.core.project

import dev.ide.testkit.withTempDir
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The AI fix patch parses from a suggestion and lands exactly once — or not at all. */
class FixPatchTest {

    private val suggestion = """
        Change the timeout to 30 seconds.
        ```fix
        file: app/src/main/java/com/example/MainActivity.kt
        find:
            val timeout = 10
        replace:
            val timeout = 30
        ```
        Rebuild and try again.
    """.trimIndent()

    @Test
    fun parsesPatchBlock() {
        val parsed = FixPatch.parse(suggestion)
        assertTrue(parsed is FixPatch.ParseResult.Ok, parsed.toString())
        val patch = (parsed as FixPatch.ParseResult.Ok).patch
        assertEquals("app/src/main/java/com/example/MainActivity.kt", patch.file)
        assertEquals("    val timeout = 10", patch.find)
        assertEquals("    val timeout = 30", patch.replace)
    }

    @Test
    fun appliesPatchExactlyOnce() = withTempDir { root ->
        val project = root.resolve("sample")
        val file = project.resolve("app/src/main/java/com/example/MainActivity.kt")
        file.parent.createDirectories()
        file.writeText("class MainActivity {\n    val timeout = 10\n}\n")

        val parsed = FixPatch.parse(suggestion) as FixPatch.ParseResult.Ok
        val result = FixPatch.apply(project, parsed.patch)
        assertTrue(result is FixPatch.ApplyResult.Applied, result.toString())
        val applied = result as FixPatch.ApplyResult.Applied
        assertEquals("app/src/main/java/com/example/MainActivity.kt", applied.file)
        assertEquals(2, applied.line)
        assertEquals("class MainActivity {\n    val timeout = 30\n}\n", file.readText())
    }

    @Test
    fun refusesMissingText() = withTempDir { root ->
        val project = root.resolve("sample")
        val file = project.resolve("Main.kt")
        file.parent.createDirectories()
        file.writeText("val timeout = 99\n")

        val parsed = FixPatch.parse(suggestion.replace("MainActivity.kt", "Main.kt")) as FixPatch.ParseResult.Ok
        val result = FixPatch.apply(project, parsed.patch)
        assertTrue(result is FixPatch.ApplyResult.Failed, result.toString())
        assertTrue((result as FixPatch.ApplyResult.Failed).message.contains("not found"), result.message)
        assertEquals("val timeout = 99\n", file.readText())
    }

    @Test
    fun refusesAmbiguousText() = withTempDir { root ->
        val project = root.resolve("sample")
        val file = project.resolve("Main.kt")
        file.parent.createDirectories()
        file.writeText("val timeout = 10\nval timeout = 10\n")

        val patch = FixPatch.Patch("Main.kt", "val timeout = 10", "val timeout = 30")
        val result = FixPatch.apply(project, patch)
        assertTrue(result is FixPatch.ApplyResult.Failed, result.toString())
        assertTrue((result as FixPatch.ApplyResult.Failed).message.contains("more than once"), result.message)
        assertEquals("val timeout = 10\nval timeout = 10\n", file.readText())
    }

    @Test
    fun refusesPathsOutsideTheProject() = withTempDir { root ->
        val project = root.resolve("sample")
        project.createDirectories()
        val escaping = FixPatch.Patch("../outside.txt", "x", "y")
        assertTrue(FixPatch.apply(project, escaping) is FixPatch.ApplyResult.Failed)
        val absolute = FixPatch.Patch("/etc/passwd", "x", "y")
        assertTrue(FixPatch.apply(project, absolute) is FixPatch.ApplyResult.Failed)
    }

    @Test
    fun parseFailsWithoutAFixBlock() {
        val parsed = FixPatch.parse("Just change the timeout to 30 seconds.")
        assertTrue(parsed is FixPatch.ParseResult.Failed, parsed.toString())
    }
}
