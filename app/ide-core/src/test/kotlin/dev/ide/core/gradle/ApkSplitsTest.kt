package dev.ide.core.gradle

import dev.ide.testkit.withTempDir
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Per-ABI splits insert the `splits { abi { … } }` block once, and never touch a project's own. */
class ApkSplitsTest {

    private val ktsBuild = """
        plugins {
            id("com.android.application")
        }
        android {
            namespace = "com.example.app"
            compileSdk = 34
        }
    """.trimIndent()

    private val groovyBuild = """
        plugins {
            id 'com.android.application'
        }
        android {
            namespace 'com.example.app'
            compileSdk 34
        }
    """.trimIndent()

    @Test
    fun insertsKotlinSplitsBlock() = withTempDir { root ->
        val file = root.resolve("build.gradle.kts")
        file.writeText(ktsBuild)
        assertEquals(ApkSplits.Result.Inserted, ApkSplits.enable(file))
        val text = file.readText()
        assertTrue(text.contains(ApkSplits.MARKER), text)
        assertTrue(text.contains("isEnable = true"), text)
        assertTrue(text.contains("include(\"arm64-v8a\", \"armeabi-v7a\", \"x86_64\", \"x86\")"), text)
        assertTrue(text.contains("isUniversalApk = false"), text)
        // A second call finds the marker and leaves the file alone.
        assertEquals(ApkSplits.Result.AlreadyPresent, ApkSplits.enable(file))
        assertEquals(text, file.readText())
    }

    @Test
    fun insertsGroovySplitsBlock() = withTempDir { root ->
        val file = root.resolve("build.gradle")
        file.writeText(groovyBuild)
        assertEquals(ApkSplits.Result.Inserted, ApkSplits.enable(file))
        val text = file.readText()
        assertTrue(text.contains("enable true"), text)
        assertTrue(text.contains("include \"arm64-v8a\", \"armeabi-v7a\", \"x86_64\", \"x86\""), text)
        assertTrue(text.contains("universalApk false"), text)
    }

    @Test
    fun refusesProjectWithItsOwnSplits() = withTempDir { root ->
        val file = root.resolve("build.gradle.kts")
        file.writeText(
            ktsBuild + "\n// splits { abi { } } is only in this comment\n",
        )
        // A splits block inside a comment does not count: the real block is still inserted.
        assertEquals(ApkSplits.Result.Inserted, ApkSplits.enable(file))

        val owned = root.resolve("owned.gradle.kts")
        owned.writeText(
            """
            android {
                splits {
                    abi { enable = true }
                }
            }
            """.trimIndent(),
        )
        val result = ApkSplits.enable(owned)
        assertTrue(result is ApkSplits.Result.Failed, result.toString())
    }

    @Test
    fun refusesBuildFileWithoutAndroidBlock() = withTempDir { root ->
        val file = root.resolve("build.gradle.kts")
        file.writeText("plugins { id(\"java\") }\n")
        val result = ApkSplits.enable(file)
        assertTrue(result is ApkSplits.Result.Failed, result.toString())
    }
}
