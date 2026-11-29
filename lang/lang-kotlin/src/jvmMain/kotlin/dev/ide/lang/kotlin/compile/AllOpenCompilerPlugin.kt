package dev.ide.lang.kotlin.compile

import dev.ide.build.KotlinCompilerPlugin
import dev.ide.model.Module
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.util.zip.ZipFile

/**
 * Supplies the all-open kotlinc compiler plugin (`allopen-compiler-plugin-for-ide`, the unshaded build
 * matching :kotlin-compiler-deps) and decides when a module needs it.
 *
 * Kotlin classes are final by default, which frameworks that subclass at runtime (JPA, Spring, …) cannot
 * use — so the all-open plugin makes classes carrying a configured annotation (and their members) `open`.
 * This build configures it with the JPA annotations only (the `kotlin-jpa` preset's all-open half): a
 * `@Entity`/`@Embeddable`/`@MappedSuperclass` class is opened, nothing else is. Without it a JPA entity
 * cannot be subclassed or proxied, and the editor flags every such subclass "This type is final".
 *
 * Bundled like [ComposeCompilerPlugin]: the jar is a lang-kotlin classpath resource
 * (`/kotlin-allopen-compiler-plugin.jar`, copied in by the build at the `kotlinForIde` version) extracted
 * to a real file on demand — kotlinc needs a jar on disk to read the plugin's `META-INF/services`
 * descriptor. On ART the plugin's `AllOpenComponentRegistrar` must additionally be *dexed into the app*
 * (`:ide-android` adds it as an `implementation` dep), because kotlinc resolves the registrar through
 * parent delegation to the app classloader — a jar's `.class` bytes can't be defined at runtime there.
 * This is what keeps all-open off the runtime `DexClassLoader` (`ArtKotlinPluginLoader`) path.
 */
object AllOpenCompilerPlugin : KotlinCompilerPlugin {
    /** The plugin's kotlinc CLI id (the prefix of every `-P plugin:<id>:<k>=<v>` option). */
    const val PLUGIN_ID: String = "org.jetbrains.kotlin.allopen"

    override val pluginId: String get() = PLUGIN_ID
    override val displayName: String get() = "All-Open (JPA)"
    override val description: String get() = "Makes @Entity/@Embeddable/@MappedSuperclass classes open (all-open, JPA preset)."

    /** The JPA annotations the plugin is configured with (the `kotlin-jpa` preset): a class carrying one is
     *  made `open` by all-open and given a generated zero-argument constructor by no-arg. Both the
     *  `jakarta.persistence` (JPA 3.x) and legacy `javax.persistence` (JPA 2.x) spellings. Shared with
     *  [NoArgCompilerPlugin], which configures the same annotations. */
    val JPA_ANNOTATIONS: List<String> = listOf(
        "jakarta.persistence.Entity",
        "jakarta.persistence.Embeddable",
        "jakarta.persistence.MappedSuperclass",
        "javax.persistence.Entity",
        "javax.persistence.Embeddable",
        "javax.persistence.MappedSuperclass",
    )

    /** Applies when [classpath] carries JPA (i.e. `jakarta.persistence.Entity` or its `javax` spelling), so
     *  the module's Kotlin should be compiled with the all-open plugin. */
    override fun appliesTo(module: Module, classpath: List<Path>): Boolean = usesJpa(classpath)

    /** The bundled plugin jar, or empty when it is not on the classpath (a stripped-down test setup). */
    override fun classpath(module: Module): List<Path> = listOfNotNull(jar())

    /** One `-P` option per configured annotation, already in `<pluginId>:<key>=<value>` form. */
    override fun options(module: Module): List<String> =
        JPA_ANNOTATIONS.map { "$PLUGIN_ID:annotation=$it" }

    /** The JPA `@Entity` annotation class; its presence on the classpath means "apply the plugin". Ships in
     *  `jakarta.persistence-api` (or the legacy `javax.persistence` jar). */
    private const val JPA_ENTITY_JAKARTA = "jakarta/persistence/Entity.class"
    private const val JPA_ENTITY_JAVAX = "javax/persistence/Entity.class"

    private const val RESOURCE = "/kotlin-allopen-compiler-plugin.jar"
    private const val FILE_NAME = "kotlin-allopen-compiler-plugin.jar"

    @Volatile private var cachedPath: Path? = null

    /** True when the plugin jar is bundled on the classpath (false only in a stripped-down test classpath). */
    fun isBundled(): Boolean = AllOpenCompilerPlugin::class.java.getResource(RESOURCE) != null

    /** Extract the bundled jar into [dir], reusing an already-extracted copy. Null when the resource is absent. */
    fun extractTo(dir: Path): Path? = runCatching {
        val target = dir.resolve(FILE_NAME)
        if (Files.isRegularFile(target) && Files.size(target) > 0L) return target
        val stream = AllOpenCompilerPlugin::class.java.getResourceAsStream(RESOURCE) ?: return null
        Files.createDirectories(dir)
        val tmp = Files.createTempFile(dir, "allopen-plugin", ".tmp")
        stream.use { Files.copy(it, tmp, StandardCopyOption.REPLACE_EXISTING) }
        runCatching { Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE) }
            .getOrElse { Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING) }
        target
    }.getOrNull()

    /** The bundled jar extracted to a process-wide temp cache (the in-process consumer's fallback). */
    fun jar(): Path? {
        cachedPath?.let { if (Files.isRegularFile(it)) return it }
        val dir = Paths.get(System.getProperty("java.io.tmpdir"), "codeassist", "allopen-plugin")
        return extractTo(dir)?.also { cachedPath = it }
    }

    /**
     * True when [classpath] carries JPA (i.e. `jakarta.persistence.Entity` or `javax.persistence.Entity`), so
     * the module's Kotlin should be compiled with the all-open plugin. Scans jar entries (and class dirs)
     * cheaply; stops at the first hit.
     */
    fun usesJpa(classpath: List<Path>): Boolean = classpath.any { entry ->
        when {
            !Files.exists(entry) -> false
            Files.isDirectory(entry) -> Files.exists(entry.resolve(JPA_ENTITY_JAKARTA)) ||
                Files.exists(entry.resolve(JPA_ENTITY_JAVAX))
            entry.toString().endsWith(".jar") -> runCatching {
                ZipFile(entry.toFile()).use {
                    it.getEntry(JPA_ENTITY_JAKARTA) != null || it.getEntry(JPA_ENTITY_JAVAX) != null
                }
            }.getOrDefault(false)
            else -> false
        }
    }
}
