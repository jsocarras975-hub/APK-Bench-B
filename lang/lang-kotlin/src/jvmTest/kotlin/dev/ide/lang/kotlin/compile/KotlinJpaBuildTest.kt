package dev.ide.lang.kotlin.compile

import dev.ide.lang.kotlin.parse
import dev.ide.testkit.withTempDir
import dev.ide.testkit.writeSource
import java.io.File
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Proves the build's JPA support: feeding [KotlinJvmCompiler] the bundled all-open + no-arg compiler plugins
 * (configured with the JPA annotations, the `kotlin-jpa` preset) makes a `@Entity` class open and gives it a
 * generated zero-argument constructor. WITH the plugins a subclass of the entity compiles, and the compiled
 * class carries a declared no-arg constructor frameworks can call by reflection. WITHOUT them the SAME source
 * fails with kotlinc's "This type is final, so it cannot be inherited", so this doubles as a negative control
 * pinning the failure to the missing plugins, not the source.
 *
 * Runs the real K2 compiler on desktop. Self-gates (assumeTrue) when the JPA runtime jar or either bundled
 * plugin jar isn't on the test classpath, so a stripped CI classpath skips rather than fails.
 *
 * Note the generated no-arg constructor is `@Deprecated(HIDDEN)` — it exists for frameworks (JPA, Spring),
 * not for Kotlin callers: calling `User()` from Kotlin is still an error, by design. The test therefore
 * proves it by reflection on the compiled class, not by calling it.
 */
class KotlinJpaBuildTest {

    // Pin the shared parser-host environment alive across this codegen run (see IncrementalKotlinCompilerTest).
    @BeforeTest
    fun pinParserHost() { parse("package warmup\nfun warmup() {}") }

    @Test
    fun jpaPluginsOpenEntityAndGenerateNoArgConstructor() {
        val allOpenJar = AllOpenCompilerPlugin.jar()
        assumeTrue(allOpenJar != null, "all-open plugin jar not bundled on the test classpath")
        val noArgJar = NoArgCompilerPlugin.jar()
        assumeTrue(noArgJar != null, "no-arg plugin jar not bundled on the test classpath")
        val runtime = jpaRuntimeJars()
        assumeTrue(runtime.isNotEmpty(), "JPA runtime jar not on the test classpath")

        val pluginOptions = AllOpenCompilerPlugin.JPA_ANNOTATIONS.map { "${AllOpenCompilerPlugin.PLUGIN_ID}:annotation=$it" } +
            AllOpenCompilerPlugin.JPA_ANNOTATIONS.map { "${NoArgCompilerPlugin.PLUGIN_ID}:annotation=$it" }

        withTempDir("kt-jpa") { dir ->
            val src = dir.resolve("src")
            val source = src.writeSource(
                "demo/User.kt",
                """
                package demo
                import jakarta.persistence.Entity
                import jakarta.persistence.Id
                @Entity class User(@Id val id: Long, val name: String)
                class AdminUser : User(1L, "root")
                fun makeAdmin(): AdminUser = AdminUser()
                """,
            )
            val compiler = KotlinJvmCompiler()

            // With the plugins: the entity is open (the subclass compiles) and gains a no-arg constructor.
            val withPlugin = dir.resolve("with")
            val r1 = compiler.compile(
                listOf(source), emptyList(), runtime, withPlugin, jvmTarget = "1.8",
                compilerPlugins = listOf(allOpenJar!!, noArgJar!!),
                pluginOptions = pluginOptions,
            )
            assertTrue(r1.success, "compile with the JPA plugins failed: ${r1.messages}")
            assertTrue(
                hasGeneratedNoArgConstructor(withPlugin, "demo.User"),
                "the no-arg plugin did not generate a zero-argument constructor into User",
            )

            // Without the plugins: the SAME source fails exactly as a user without them would see it
            // (negative control) — the entity is final, so the subclass cannot extend it.
            val noPlugin = dir.resolve("without")
            val r2 = compiler.compile(listOf(source), emptyList(), runtime, noPlugin, jvmTarget = "1.8")
            assertFalse(r2.success, "compile WITHOUT the plugins unexpectedly succeeded (nothing to fix?)")
            val msg = r2.messages.joinToString("\n")
            assertTrue(
                "final" in msg,
                "the negative control should reproduce the final-supertype error; got:\n$msg",
            )
        }
    }

    /** The JPA runtime jar(s) on the test classpath — detected the same way the build detects a JPA module
     *  (the `jakarta.persistence.Entity` annotation present). */
    private fun jpaRuntimeJars(): List<Path> =
        System.getProperty("java.class.path").split(File.pathSeparator).map { Path.of(it) }
            .filter { Files.exists(it) }
            .filter { AllOpenCompilerPlugin.usesJpa(listOf(it)) }

    /** The compiled class carries a declared zero-argument constructor (the no-arg plugin's doing). */
    private fun hasGeneratedNoArgConstructor(outDir: Path, fqn: String): Boolean {
        if (!Files.exists(outDir)) return false
        val loader = URLClassLoader(arrayOf(outDir.toUri().toURL()), javaClass.classLoader)
        return runCatching {
            Class.forName(fqn, false, loader).getDeclaredConstructor()
        }.isSuccess
    }
}
