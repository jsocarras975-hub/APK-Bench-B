package dev.ide.lang.kotlin.compile

import dev.ide.build.KotlinCompilerPlugin
import dev.ide.model.Module
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.util.zip.ZipFile

/**
 * Supplies the Lombok kotlinc compiler plugin (`lombok-compiler-plugin-for-ide`, the unshaded build matching
 * :kotlin-compiler-deps) and decides when a module needs it.
 *
 * Lombok generates Java members (`getName()`, setters, builders, …) at Java-compile time, so Kotlin code
 * calling them on a Java class only resolves when the compiler knows about Lombok: without the plugin a
 * `person.getName()` call on a `@Getter` Java class fails with an unresolved reference, in the build and in
 * the editor's model of it. The plugin teaches K2 those generated members. It has no options (zero-config),
 * so [options] stays empty.
 *
 * Bundled like [ComposeCompilerPlugin]: the jar is a lang-kotlin classpath resource
 * (`/kotlin-lombok-compiler-plugin.jar`, copied in by the build at the `kotlinForIde` version) extracted to
 * a real file on demand — kotlinc needs a jar on disk to read the plugin's `META-INF/services` descriptor.
 * On ART the plugin's `LombokComponentRegistrar` must additionally be *dexed into the app* (`:ide-android`
 * adds it as an `implementation` dep), because kotlinc resolves the registrar through parent delegation to
 * the app classloader — a jar's `.class` bytes can't be defined at runtime there. This is what keeps Lombok
 * off the runtime `DexClassLoader` (`ArtKotlinPluginLoader`) path.
 */
object LombokCompilerPlugin : KotlinCompilerPlugin {
    /** The plugin's kotlinc CLI id (the prefix of every `-P plugin:<id>:<k>=<v>` option; unused — no options). */
    const val PLUGIN_ID: String = "org.jetbrains.kotlin.lombok"

    override val pluginId: String get() = PLUGIN_ID
    override val displayName: String get() = "Lombok"
    override val description: String get() = "Makes Kotlin see Lombok-generated Java getters, setters and builders."

    /** Applies when [classpath] carries Lombok (i.e. `lombok.Getter`), so the module's Kotlin should be
     *  compiled with the Lombok plugin. */
    override fun appliesTo(module: Module, classpath: List<Path>): Boolean = usesLombok(classpath)

    /** The bundled plugin jar, or empty when it is not on the classpath (a stripped-down test setup). */
    override fun classpath(module: Module): List<Path> = listOfNotNull(jar())

    /** The Lombok `@Getter` annotation class; its presence on the classpath means "apply the plugin". Ships
     *  in `org.projectlombok:lombok`, the same jar every Lombok annotation comes from. */
    private const val LOMBOK_GETTER_CLASS_ENTRY = "lombok/Getter.class"

    private const val RESOURCE = "/kotlin-lombok-compiler-plugin.jar"
    private const val FILE_NAME = "kotlin-lombok-compiler-plugin.jar"

    @Volatile private var cachedPath: Path? = null

    /** True when the plugin jar is bundled on the classpath (false only in a stripped-down test classpath). */
    fun isBundled(): Boolean = LombokCompilerPlugin::class.java.getResource(RESOURCE) != null

    /** Extract the bundled jar into [dir], reusing an already-extracted copy. Null when the resource is absent. */
    fun extractTo(dir: Path): Path? = runCatching {
        val target = dir.resolve(FILE_NAME)
        if (Files.isRegularFile(target) && Files.size(target) > 0L) return target
        val stream = LombokCompilerPlugin::class.java.getResourceAsStream(RESOURCE) ?: return null
        Files.createDirectories(dir)
        val tmp = Files.createTempFile(dir, "lombok-plugin", ".tmp")
        stream.use { Files.copy(it, tmp, StandardCopyOption.REPLACE_EXISTING) }
        runCatching { Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE) }
            .getOrElse { Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING) }
        target
    }.getOrNull()

    /** The bundled jar extracted to a process-wide temp cache (the in-process consumer's fallback). */
    fun jar(): Path? {
        cachedPath?.let { if (Files.isRegularFile(it)) return it }
        val dir = Paths.get(System.getProperty("java.io.tmpdir"), "codeassist", "lombok-plugin")
        return extractTo(dir)?.also { cachedPath = it }
    }

    /**
     * True when [classpath] carries Lombok (i.e. `lombok.Getter`), so the module's Kotlin should be compiled
     * with the Lombok plugin. Scans jar entries (and class dirs) cheaply; stops at the first hit.
     */
    fun usesLombok(classpath: List<Path>): Boolean = classpath.any { entry ->
        when {
            !Files.exists(entry) -> false
            Files.isDirectory(entry) -> Files.exists(entry.resolve(LOMBOK_GETTER_CLASS_ENTRY))
            entry.toString().endsWith(".jar") -> runCatching {
                ZipFile(entry.toFile()).use { it.getEntry(LOMBOK_GETTER_CLASS_ENTRY) != null }
            }.getOrDefault(false)
            else -> false
        }
    }
}
