package dev.ide.core

import dev.ide.core.project.PreflightCheck
import dev.ide.testkit.withTempDir
import java.nio.file.Files
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PreflightCheckTest {

    private fun write(dir: java.nio.file.Path, rel: String, text: String) {
        val f = dir.resolve(rel)
        Files.createDirectories(f.parent)
        f.writeText(text.trimIndent())
    }

    @Test
    fun emptyFolderIsBlocking() {
        withTempDir("preflight-empty") { dir ->
            val issues = PreflightCheck.preflightProject(dir)
            assertTrue(issues.any { it.blocking })
            assertTrue(issues.any { it.message.contains("doesn't look like a Gradle project") })
        }
    }

    @Test
    fun settingsWithoutAppModuleIsBlocking() {
        withTempDir("preflight-no-app") { dir ->
            write(dir, "settings.gradle", "include ':lib'")
            write(dir, "lib/build.gradle", "apply plugin: 'com.android.library'")
            val issues = PreflightCheck.preflightProject(dir)
            assertTrue(issues.any { it.blocking && it.message.contains("No app module") })
        }
    }

    @Test
    fun healthyProjectHasNoBlockingIssue() {
        withTempDir("preflight-healthy") { dir ->
            write(dir, "settings.gradle", "include ':app'")
            write(dir, "build.gradle", "// top-level")
            write(dir, "gradlew", "#!/bin/sh")
            write(dir, "gradle/wrapper/gradle-wrapper.properties", "distributionUrl=https\\://services.gradle.org/distributions/gradle-8.11-bin.zip")
            write(dir, "local.properties", "sdk.dir=/opt/android-sdk")
            write(dir, "app/build.gradle", "apply plugin: 'com.android.application'\nandroid { compileSdk 34 }")
            write(dir, "app/src/main/AndroidManifest.xml", "<manifest package=\"com.example.app\" />")
            val issues = PreflightCheck.preflightProject(dir)
            assertFalse(issues.any { it.blocking })
            assertTrue(issues.any { it.message.contains("Gradle 8.11") })
        }
    }

    @Test
    fun missingModuleAndMissingManifestAreWarnings() {
        withTempDir("preflight-warnings") { dir ->
            write(dir, "settings.gradle", "include ':app'\ninclude ':missing'")
            write(dir, "app/build.gradle", "apply plugin: 'com.android.application'")
            val issues = PreflightCheck.preflightProject(dir)
            assertFalse(issues.any { it.blocking })
            assertTrue(issues.any { it.message.contains("missing") })
            assertTrue(issues.any { it.message.contains("AndroidManifest") })
            // And the missing wrapper + missing local.properties are notes, not blocks.
            assertEquals(issues.size, issues.filter { !it.blocking }.size)
        }
    }
}
