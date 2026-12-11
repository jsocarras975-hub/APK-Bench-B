package dev.ide.core

import dev.ide.core.gradle.GradleImport
import dev.ide.testkit.withTempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A Now-in-Android-shaped build: convention plugins written as `Plugin<Project>` classes, ids from the catalog. */
class ImperativeConventionImportTest {

    private fun write(dir: Path, rel: String, text: String) {
        val f = dir.resolve(rel)
        Files.createDirectories(f.parent)
        f.writeText(text.trimIndent())
    }

    private fun nowInAndroidLike(dir: Path) {
        write(dir, "settings.gradle.kts", """
            pluginManagement { includeBuild("build-logic") }
            include(":app")
            include(":core:data")
        """)
        write(dir, "gradle/libs.versions.toml", """
            [libraries]
            androidx-core-ktx = { group = "androidx.core", name = "core-ktx", version = "1.13.1" }
            hilt-android = { group = "com.google.dagger", name = "hilt-android", version = "2.52" }
            [plugins]
            android-application = { id = "com.android.application", version = "8.7.0" }
            android-library = { id = "com.android.library", version = "8.7.0" }
            kotlin-android = { id = "org.jetbrains.kotlin.android", version = "2.0.21" }
            demo-android-application = { id = "demo.android.application", version = "unspecified" }
            demo-android-library = { id = "demo.android.library", version = "unspecified" }
        """)
        write(dir, "build-logic/convention/build.gradle.kts", """
            plugins { `kotlin-dsl` }
            gradlePlugin {
                plugins {
                    register("androidApplication") {
                        id = libs.plugins.demo.android.application.get().pluginId
                        implementationClass = "AndroidApplicationConventionPlugin"
                    }
                    register("androidLibrary") {
                        id = "demo.android.library"
                        implementationClass = "AndroidLibraryConventionPlugin"
                    }
                }
            }
        """)
        write(dir, "build-logic/convention/src/main/kotlin/AndroidApplicationConventionPlugin.kt", """
            class AndroidApplicationConventionPlugin : Plugin<Project> {
                override fun apply(target: Project) {
                    with(target) {
                        apply(plugin = "com.android.application")
                        apply(plugin = "org.jetbrains.kotlin.android")
                        extensions.configure<ApplicationExtension> {
                            configureKotlinAndroid(this)
                            defaultConfig.targetSdk = 35
                        }
                        dependencies {
                            "implementation"(libs.findLibrary("androidx.core.ktx").get())
                            add("implementation", libs.findLibrary("hilt-android").get())
                        }
                    }
                }
            }
        """)
        write(dir, "build-logic/convention/src/main/kotlin/AndroidLibraryConventionPlugin.kt", """
            class AndroidLibraryConventionPlugin : Plugin<Project> {
                override fun apply(target: Project) {
                    with(target) {
                        with(pluginManager) { apply("com.android.library") }
                        extensions.configure<LibraryExtension> { configureKotlinAndroid(this) }
                    }
                }
            }
        """)
        write(dir, "build-logic/convention/src/main/kotlin/KotlinAndroid.kt", """
            internal fun Project.configureKotlinAndroid(ext: CommonExtension<*, *, *, *, *, *>) {
                ext.apply {
                    compileSdk = 35
                    defaultConfig { minSdk = 24 }
                }
            }
        """)
        write(dir, "app/build.gradle.kts", """
            plugins { alias(libs.plugins.demo.android.application) }
            android { namespace = "com.demo.app" }
        """)
        write(dir, "core/data/build.gradle.kts", """
            plugins { alias(libs.plugins.demo.android.library) }
            android { namespace = "com.demo.data" }
        """)
    }

    @Test
    fun classConventionPluginsImportLikeScripts() {
        withTempDir("nia-like") { dir ->
            nowInAndroidLike(dir)
            val spec = assertNotNull(GradleImport.parse(dir))
            val app = spec.modules.first { it.name == "app" }
            assertEquals(GradleImport.Kind.ANDROID_APP, app.kind)
            assertEquals(35, app.compileSdk)
            assertEquals(24, app.minSdk)
            assertEquals(35, app.targetSdk)
            assertTrue(app.isKotlin)
            assertTrue(app.mavenDeps.any { it.coordinate.startsWith("androidx.core:core-ktx") }, app.mavenDeps.toString())
            assertTrue(app.mavenDeps.any { it.coordinate.startsWith("com.google.dagger:hilt-android") }, app.mavenDeps.toString())
            val data = spec.modules.first { it.name == "data" }
            assertEquals(GradleImport.Kind.ANDROID_LIB, data.kind)
            assertEquals(35, data.compileSdk)
            assertTrue(spec.report.notes.any { it.contains("written as Kotlin classes") }, spec.report.notes.toString())
            // Neither convention is reported as a skipped plugin any more.
            assertTrue(spec.report.notes.none { it.contains("skips plugin `demo.") }, spec.report.notes.toString())
        }
    }

    @Test
    fun colonlessIncludeIsAModule() {
        withTempDir("colonless") { dir ->
            write(dir, "settings.gradle", "include 'app'\nincludeBuild 'tools'")
            write(dir, "app/build.gradle", "apply plugin: 'com.android.application'")
            val spec = assertNotNull(GradleImport.parse(dir))
            assertEquals(listOf("app"), spec.modules.map { it.name })
        }
    }
}
