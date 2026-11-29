package dev.ide.lang.kotlin.compile

import dev.ide.lang.kotlin.parse
import dev.ide.testkit.withTempDir
import dev.ide.testkit.writeSource
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Proves the build's Lombok support: feeding [KotlinJvmCompiler] the bundled Lombok compiler plugin makes
 * Kotlin code calling a Lombok-generated getter on a Java class compile. WITH the plugin, `person.getName()`
 * resolves — the plugin synthesizes the accessor Lombok would generate. WITHOUT it the SAME sources fail
 * with kotlinc's "Unresolved reference: getName", so this doubles as a negative control pinning the failure
 * to the missing plugin, not the source.
 *
 * Runs the real K2 compiler on desktop. Self-gates (assumeTrue) when the Lombok jar or the bundled plugin
 * jar isn't on the test classpath, so a stripped CI classpath skips rather than fails.
 */
class KotlinLombokBuildTest {

    // Pin the shared parser-host environment alive across this codegen run (see IncrementalKotlinCompilerTest).
    @BeforeTest
    fun pinParserHost() { parse("package warmup\nfun warmup() {}") }

    @Test
    fun lombokPluginExposesGeneratedGetterToKotlin() {
        val pluginJar = LombokCompilerPlugin.jar()
        assumeTrue(pluginJar != null, "Lombok plugin jar not bundled on the test classpath")
        val runtime = lombokRuntimeJars()
        assumeTrue(runtime.isNotEmpty(), "Lombok jar not on the test classpath")

        withTempDir("kt-lombok") { dir ->
            val src = dir.resolve("src")
            val javaSource = src.writeSource(
                "demo/Person.java",
                """
                package demo;
                import lombok.Getter;
                public class Person {
                    @Getter private final String name;
                    public Person(String name) { this.name = name; }
                }
                """,
            )
            val kotlinSource = src.writeSource(
                "demo/Greet.kt",
                """
                package demo
                fun greet(p: Person): String = p.getName()
                """,
            )
            val compiler = KotlinJvmCompiler()

            // With the plugin: the Lombok-generated getter resolves and the mixed sources compile.
            val withPlugin = dir.resolve("with")
            val r1 = compiler.compile(
                listOf(kotlinSource), listOf(javaSource), runtime, withPlugin, jvmTarget = "1.8",
                compilerPlugins = listOf(pluginJar!!),
            )
            assertTrue(r1.success, "compile with the Lombok plugin failed: ${r1.messages}")

            // Without the plugin: the SAME sources fail exactly as a user without it would see it
            // (negative control) — the generated getter does not exist to Kotlin.
            val noPlugin = dir.resolve("without")
            val r2 = compiler.compile(
                listOf(kotlinSource), listOf(javaSource), runtime, noPlugin, jvmTarget = "1.8",
            )
            assertFalse(r2.success, "compile WITHOUT the plugin unexpectedly succeeded (nothing to fix?)")
            val msg = r2.messages.joinToString("\n")
            assertTrue(
                "getName" in msg || "Unresolved reference" in msg,
                "the negative control should reproduce the unresolved-getter error; got:\n$msg",
            )
        }
    }

    /** The Lombok jar(s) on the test classpath — detected the same way the build detects a Lombok module
     *  (the `lombok.Getter` annotation present). */
    private fun lombokRuntimeJars(): List<Path> =
        System.getProperty("java.class.path").split(File.pathSeparator).map { Path.of(it) }
            .filter { Files.exists(it) }
            .filter { LombokCompilerPlugin.usesLombok(listOf(it)) }
}
