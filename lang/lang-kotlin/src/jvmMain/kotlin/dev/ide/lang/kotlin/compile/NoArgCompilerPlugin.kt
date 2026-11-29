package dev.ide.lang.kotlin.compile

import dev.ide.build.KotlinCompilerPlugin
import dev.ide.model.Module
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.util.zip.ZipFile

/**
 * Supplies the no-arg kotlinc compiler plugin (`noarg-compiler-plugin-for-ide`, the unshaded build matching
 * :kotlin-compiler-deps) and decides when a module needs it.
 *
 * Frameworks that instantiate classes by reflection (JPA, Spring, …) need a zero-argument constructor, which
 * a Kotlin class with a parameterized primary constructor does not have — so the no-arg plugin generates
 * one for classes carrying a configured annotation. This build configures it with the JPA annotations only
 * (the `kotlin-jpa` preset's no-arg half, the same list [AllOpenCompilerPlugin.JPA_ANNOTATIONS] configures
 * all-open with): a `@Entity`/`@Embeddable`/`@MappedSuperclass` class gains a generated no-arg constructor.
 * The generated constructor is `@Deprecated(HIDDEN)`, so it is for frameworks (via reflection), not for
 * Kotlin callers — calling `User()` from Kotlin is still an error, by design.
 *
 * Bundled like [ComposeCompilerPlugin]: the jar is a lang-kotlin classpath resource
 * (`/kotlin-noarg-compiler-plugin.jar`, copied in by the build at the `kotlinForIde` version) extracted to
 * a real file on demand — kotlinc needs a jar on disk to read the plugin's `META-INF/services` descriptor.
 * On ART the plugin's `NoArgComponentRegistrar` must additionally be *dexed into the app* (`:ide-android`
 * adds it as an `implementation` dep), because kotlinc resolves the registrar through parent delegation to
 * the app classloader — a jar's `.class` bytes can't be defined at runtime there. This is what keeps no-arg
 * off the runtime `DexClassLoader` (`ArtKotlinPluginLoader`) path.
 */
object NoArgCompilerPlugin : KotlinCompilerPlugin {
    /** The plugin's kotlinc CLI id (the prefix of every `-P plugin:<id>:<k>=<v>` option). */
    const val PLUGIN_ID: String = "org.jetbrains.kotlin.noarg"

    override val pluginId: String get() = PLUGIN_ID
    override val displayName: String get() = "No-Arg (JPA)"
    override val description: String get() = "Generates zero-argument constructors for @Entity/@Embeddable/@MappedSuperclass classes (no-arg, JPA preset)."

    /** Applies when [classpath] carries JPA (i.e. `jakarta.persistence.Entity` or its `javax` spelling), so
     *  the module's Kotlin should be compiled with the no-arg plugin. */
    override fun appliesTo(module: Module, classpath: List<Path>): Boolean =
        AllOpenCompilerPlugin.usesJpa(classpath)

    /** The bundled plugin jar, or empty when it is not on the classpath (a stripped-down test setup). */
    override fun classpath(module: Module): List<Path> = listOfNotNull(jar())

    /** One `-P` option per configured annotation, already in `<pluginId>:<key>=<value>` form. The annotation
     *  list is the JPA preset shared with all-open. */
    override fun options(module: Module): List<String> =
        AllOpenCompilerPlugin.JPA_ANNOTATIONS.map { "$PLUGIN_ID:annotation=$it" }

    private const val RESOURCE = "/kotlin-noarg-compiler-plugin.jar"
    private const val FILE_NAME = "kotlin-noarg-compiler-plugin.jar"

    @Volatile private var cachedPath: Path? = null

    /** True when the plugin jar is bundled on the classpath (false only in a stripped-down test classpath). */
    fun isBundled(): Boolean = NoArgCompilerPlugin::class.java.getResource(RESOURCE) != null

    /** Extract the bundled jar into [dir], reusing an already-extracted copy. Null when the resource is absent. */
    fun extractTo(dir: Path): Path? = runCatching {
        val target = dir.resolve(FILE_NAME)
        if (Files.isRegularFile(target) && Files.size(target) > 0L) return target
        val stream = NoArgCompilerPlugin::class.java.getResourceAsStream(RESOURCE) ?: return null
        Files.createDirectories(dir)
        val tmp = Files.createTempFile(dir, "noarg-plugin", ".tmp")
        stream.use { Files.copy(it, tmp, StandardCopyOption.REPLACE_EXISTING) }
        runCatching { Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE) }
            .getOrElse { Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING) }
        target
    }.getOrNull()

    /** The bundled jar extracted to a process-wide temp cache (the in-process consumer's fallback). */
    fun jar(): Path? {
        cachedPath?.let { if (Files.isRegularFile(it)) return it }
        val dir = Paths.get(System.getProperty("java.io.tmpdir"), "codeassist", "noarg-plugin")
        return extractTo(dir)?.also { cachedPath = it }
    }
}
