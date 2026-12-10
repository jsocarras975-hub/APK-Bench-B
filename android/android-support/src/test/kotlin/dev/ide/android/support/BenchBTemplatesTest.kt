package dev.ide.android.support

import dev.ide.android.support.templates.ComposeHiltRoomAppTemplate
import dev.ide.android.support.templates.N3xUsStarterAppTemplate
import dev.ide.android.support.templates.SimpleGameAppTemplate
import dev.ide.model.FacetCodecRegistry
import dev.ide.model.LanguageLevel
import dev.ide.model.ModuleType
import dev.ide.model.ModuleTypeRegistry
import dev.ide.model.ProjectTemplateRegistry
import dev.ide.model.Workspace
import dev.ide.model.impl.ProjectModel
import dev.ide.model.impl.ProjectModelStore
import dev.ide.model.impl.open
import dev.ide.model.impl.rootPath
import dev.ide.model.template.ProjectScaffold
import dev.ide.model.template.TemplateArgs
import dev.ide.model.template.TemplateId
import dev.ide.testkit.testEnv
import dev.ide.vfs.VirtualFile
import java.nio.file.Files
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Bench-B starters (Phase 7): each one generates a real, minimal, buildable starter — manifest,
 * strings, and a MainActivity with a working feature skeleton — following the Phase 3 harness shape.
 */
class BenchBTemplatesTest {

    @Test
    fun theThreeTemplatesAreRegisteredWithDistinctIds() {
        testEnv("benchb-templates") { env ->
            val registry = ProjectTemplateRegistry(env.platform.extensions)
            AndroidSupport.registerTemplates(registry)
            val ids = listOf("android-compose-hilt-room", "android-simple-game", "android-n3xus-starter")
            ids.forEach { id ->
                assertNotNull(registry.byId(TemplateId(id)), "$id is registered")
            }
            assertEquals(ids.size, ids.distinct().size, "ids are distinct")
        }
    }

    @Test
    fun composeHiltRoomGeneratesNotesAppWithDiAndDatabase() {
        withScaffold(ComposeHiltRoomAppTemplate) { _, root ->
            val main = Files.readString(root.resolve("app/src/main/kotlin/com/example/app/MainActivity.kt"))
            assertTrue("@AndroidEntryPoint" in main, "Hilt entry point on the activity")
            assertTrue("NotesViewModel" in main, "the activity uses the ViewModel")
            assertTrue("TODO" !in main, "no placeholder code")
            val app = Files.readString(root.resolve("app/src/main/kotlin/com/example/app/App.kt"))
            assertTrue("@HiltAndroidApp" in app, "Hilt application class")
            val dao = Files.readString(root.resolve("app/src/main/kotlin/com/example/app/data/NoteDao.kt"))
            assertTrue("@Dao" in dao, "Room DAO")
            assertTrue("Flow<List<Note>>" in dao, "the list is a Flow the UI collects")
            val module = Files.readString(root.resolve("app/src/main/kotlin/com/example/app/di/AppModule.kt"))
            assertTrue("Room.databaseBuilder" in module, "Hilt provides the Room database")
            val manifest = Files.readString(root.resolve("app/src/main/AndroidManifest.xml"))
            assertTrue("android:name=\".App\"" in manifest, "the manifest names the Hilt application")
            val deps = ComposeHiltRoomAppTemplate.dependencies(args())
            assertTrue("androidx.room:room-runtime:2.8.4" in deps.map { it.coordinate }, "Room runtime declared")
            assertTrue("com.google.dagger:hilt-android:2.60.1" in deps.map { it.coordinate }, "Hilt runtime declared")
            assertTrue(deps.any { it.coordinate.startsWith("androidx.compose.ui:ui:") }, "Compose runtime declared")
        }
    }

    @Test
    fun simpleGameGeneratesATimedTapGame() {
        withScaffold(SimpleGameAppTemplate) { _, root ->
            val main = Files.readString(root.resolve("app/src/main/kotlin/com/example/app/MainActivity.kt"))
            assertTrue("ROUND_SECONDS" in main, "a round length")
            assertTrue("Random.nextFloat()" in main, "the target jumps to a random spot")
            assertTrue("Play again" in main, "a fresh round after time runs out")
            assertTrue("TODO" !in main, "no placeholder code")
            assertTrue(Files.isRegularFile(root.resolve("app/src/main/AndroidManifest.xml")), "manifest")
        }
    }

    @Test
    fun n3xusStarterGeneratesStudioHomeScreen() {
        withScaffold(N3xUsStarterAppTemplate) { _, root ->
            val main = Files.readString(root.resolve("app/src/main/kotlin/com/example/app/MainActivity.kt"))
            assertTrue("N3xUs Konc3pt'z" in main, "the studio name on screen")
            assertTrue("N3xUsKonc3ptz.com" in main, "the site link")
            assertTrue("j.socarras@n3xuskonc3ptz.com" in main, "the studio email")
            assertTrue("Web Design" in main && "\$375" in main, "a service with its catalog price")
            assertTrue("0xFF0A1931" in main, "navy")
            assertTrue("0xFF00E5FF" in main, "cyan")
            assertTrue("TODO" !in main, "no placeholder code")
        }
    }

    @Test
    fun allThreeAreKotlinOnlyWithTheSameSdkPickers() {
        for (template in listOf(ComposeHiltRoomAppTemplate, SimpleGameAppTemplate, N3xUsStarterAppTemplate)) {
            val keys = template.parameters().map { it.key }
            assertEquals(listOf("minSdk", "targetSdk"), keys, "${template.id.value} offers only the SDK pickers")
            withScaffold(template) { _, root ->
                assertTrue(
                    Files.isRegularFile(root.resolve("app/src/main/kotlin/com/example/app/MainActivity.kt")),
                    "${template.id.value} generates a Kotlin MainActivity",
                )
            }
        }
    }

    // --- support (same harness shape as JuanAppTemplatesTest) ---

    private fun args(extra: Map<String, String> = emptyMap()) = TemplateArgs(
        mapOf(TemplateArgs.NAME to "TestApp", TemplateArgs.PACKAGE to "com.example.app") + extra,
    )

    private fun withScaffold(
        template: dev.ide.model.template.ProjectTemplate,
        body: (ProjectScaffold, root: java.nio.file.Path) -> Unit,
    ) = testEnv("benchb-template") { env ->
        val dir = env.dir
        val platform = env.platform
        val store: ProjectModelStore = ProjectModel.open(dir, platform, FacetCodecRegistry().register(AndroidFacetCodec))
        ModuleTypeRegistry(platform.extensions).register(AndroidAppModuleType, AndroidSupport.PLUGIN)
        val scaffold = object : ProjectScaffold {
            override val workspace: Workspace get() = store.workspace
            override val rootDir: VirtualFile get() = store.vfs.root()
            override val languageLevel: LanguageLevel = LanguageLevel.JAVA_17
            override fun moduleType(id: String): ModuleType = ModuleTypeRegistry(platform.extensions).resolve(id)
            override fun writeText(relPath: String, content: String) {
                val file = store.rootPath.resolve(relPath)
                Files.createDirectories(file.parent)
                file.writeText(content.trimIndent() + "\n")
            }
            override fun writeBytes(relPath: String, bytes: ByteArray) {
                val file = store.rootPath.resolve(relPath)
                Files.createDirectories(file.parent)
                Files.write(file, bytes)
            }
        }
        template.generate(scaffold, args())
        body(scaffold, store.rootPath)
    }
}
