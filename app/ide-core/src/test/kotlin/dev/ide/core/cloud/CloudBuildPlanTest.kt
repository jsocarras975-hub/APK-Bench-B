package dev.ide.core.cloud

import dev.ide.testkit.withTempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CloudBuildPlanTest {

    private fun write(dir: Path, rel: String, text: String) {
        val f = dir.resolve(rel)
        Files.createDirectories(f.parent)
        f.writeText(text.trimIndent())
    }

    @Test
    fun javaFollowsGradleAndTheScripts() {
        assertEquals(17, CloudBuildPlan.javaFor("8.11.1", emptyList()))
        assertEquals(21, CloudBuildPlan.javaFor("8.11.1", listOf("kotlin { jvmToolchain(21) }")))
        assertEquals(11, CloudBuildPlan.javaFor("7.2", listOf("sourceCompatibility = JavaVersion.VERSION_1_8")))
        assertEquals(11, CloudBuildPlan.javaFor("7.6", emptyList()))
        // Gradle 8.4 can't run on 21, so the toolchain request is capped.
        assertEquals(17, CloudBuildPlan.javaFor("8.4", listOf("jvmToolchain(21)")))
    }

    @Test
    fun wrapperProjectRunsItsOwnGradle() {
        withTempDir("cloud-plan") { dir ->
            write(dir, "settings.gradle", "include ':app'")
            write(dir, "gradlew", "#!/bin/sh")
            write(dir, "gradle/wrapper/gradle-wrapper.jar", "jar")
            write(dir, "gradle/wrapper/gradle-wrapper.properties", "distributionUrl=https\\://services.gradle.org/distributions/gradle-8.9-bin.zip")
            val plan = CloudBuildPlan.plan(dir, CloudBuildKind.RELEASE_BUNDLE)
            assertTrue(plan.hasWrapper)
            assertEquals("bundleRelease", plan.gradleTask)
            val yml = CloudWorkflow.render(plan)
            assertTrue("./gradlew bundleRelease" in yml)
            assertFalse("gradle-version:" in yml)
            assertTrue("branches: [${CloudWorkflow.BRANCH}]" in yml)
        }
    }

    @Test
    fun noWrapperGetsStockGradle() {
        withTempDir("cloud-nowrapper") { dir ->
            write(dir, "settings.gradle", "include ':app'")
            val plan = CloudBuildPlan.plan(dir, CloudBuildKind.DEBUG_APK)
            assertFalse(plan.hasWrapper)
            val yml = CloudWorkflow.render(plan)
            assertTrue("gradle-version: '${CloudBuildPlan.DEFAULT_GRADLE}'" in yml)
            assertTrue("gradle assembleDebug" in yml)
        }
    }

    @Test
    fun flutterAndReactNative() {
        withTempDir("cloud-flutter") { dir ->
            write(dir, "pubspec.yaml", "name: demo")
            write(dir, "android/settings.gradle", "include ':app'")
            val yml = CloudWorkflow.render(CloudBuildPlan.plan(dir, CloudBuildKind.DEBUG_APK))
            assertTrue("subosito/flutter-action" in yml && "flutter build apk --debug" in yml)
        }
        withTempDir("cloud-rn") { dir ->
            write(dir, "package.json", """{ "dependencies": { "react-native": "0.76.0" } }""")
            write(dir, "yarn.lock", "")
            write(dir, "android/settings.gradle", "include ':app'")
            val plan = CloudBuildPlan.plan(dir, CloudBuildKind.DEBUG_APK)
            assertEquals("android", plan.gradleDir)
            val yml = CloudWorkflow.render(plan)
            assertTrue("setup-node" in yml && "yarn install" in yml && "working-directory: android" in yml)
        }
    }

    @Test
    fun repoNamesAreSafe() {
        assertEquals("apk-bench-cloud-my-cool-app", CloudBuildRunner.repoName("My Cool App!"))
        assertEquals("apk-bench-cloud-project", CloudBuildRunner.repoName("???"))
    }

    @Test
    fun copyLeavesSecretsAndOutputBehind() {
        withTempDir("cloud-copy") { dir ->
            val src = dir.resolve("src")
            write(src, "app/src/main/A.kt", "class A")
            write(src, "app/build/outputs/apk/x.apk", "x")
            write(src, "local.properties", "sdk.dir=/x")
            write(src, "release.jks", "secret")
            write(src, "gradlew", "#!/bin/sh")
            val dst = dir.resolve("dst")
            CloudBuildRunner.copyProject(src, dst)
            assertTrue(Files.exists(dst.resolve("app/src/main/A.kt")))
            assertFalse(Files.exists(dst.resolve("app/build")))
            assertFalse(Files.exists(dst.resolve("local.properties")))
            assertFalse(Files.exists(dst.resolve("release.jks")))
            assertTrue(Files.isExecutable(dst.resolve("gradlew")))
        }
    }

    @Test
    fun artifactUnpackKeepsOnlyOutputsAndIsSlipSafe() {
        withTempDir("cloud-unzip") { dir ->
            val zip = dir.resolve("a.zip")
            ZipOutputStream(Files.newOutputStream(zip)).use { z ->
                for (name in listOf("app/build/outputs/apk/debug/app-debug.apk", "../../evil.apk", "notes.txt", "x/app-debug.apk")) {
                    z.putNextEntry(ZipEntry(name)); z.write(name.toByteArray()); z.closeEntry()
                }
            }
            val out = dir.resolve("out").also { Files.createDirectories(it) }
            val files = CloudBuildRunner.unpackOutputs(zip, out)
            assertEquals(3, files.size)
            assertTrue(files.all { it.parent == out })
            assertFalse(Files.exists(dir.resolve("evil.apk")))
        }
    }
}
