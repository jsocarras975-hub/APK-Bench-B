package dev.ide.android.support

import dev.ide.android.support.templates.FileEncrypterAppTemplate
import dev.ide.android.support.templates.FileToolsAppTemplate
import dev.ide.android.support.templates.PasswordManagerAppTemplate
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
 * Juan's app templates: each one generates a real, minimal, buildable starter — manifest, layout,
 * and a MainActivity with a working feature skeleton — with no dependencies to download.
 */
class JuanAppTemplatesTest {

    @Test
    fun theThreeTemplatesAreRegisteredWithDistinctIds() {
        testEnv("juan-templates") { env ->
            val registry = ProjectTemplateRegistry(env.platform.extensions)
            AndroidSupport.registerTemplates(registry)
            val ids = listOf("android-file-encrypter", "android-password-manager", "android-file-tools")
            ids.forEach { id ->
                assertNotNull(registry.byId(TemplateId(id)), "$id is registered")
            }
            assertEquals(ids.size, ids.distinct().size, "ids are distinct")
        }
    }

    @Test
    fun encrypterGeneratesAWorkingAesSkeleton() {
        withScaffold(FileEncrypterAppTemplate) { _, root ->
            val main = Files.readString(root.resolve("app/src/main/kotlin/com/example/app/MainActivity.kt"))
            assertTrue("AES/GCM/NoPadding" in main, "AES-GCM cipher")
            assertTrue("PBKDF2WithHmacSHA256" in main, "passphrase key derivation")
            assertTrue("ACTION_OPEN_DOCUMENT" in main, "system file picker, no storage permission")
            assertTrue("ACTION_CREATE_DOCUMENT" in main, "save picker for the output file")
            assertTrue("TODO" !in main, "no placeholder code")
            assertTrue(Files.isRegularFile(root.resolve("app/src/main/AndroidManifest.xml")), "manifest")
            assertTrue(Files.isRegularFile(root.resolve("app/src/main/res/layout/activity_main.xml")), "layout")
            assertTrue(Files.isRegularFile(root.resolve("app/proguard-rules.pro")), "proguard rules")
        }
    }

    @Test
    fun passwordManagerGeneratesAnEncryptedLocalVault() {
        withScaffold(PasswordManagerAppTemplate) { _, root ->
            val main = Files.readString(root.resolve("app/src/main/kotlin/com/example/app/MainActivity.kt"))
            assertTrue("vault.enc" in main, "one private vault file")
            assertTrue("ClipboardManager" in main, "tap an entry to copy its password")
            assertTrue("AEADBadTagException" in main, "a wrong passphrase is told apart from a crash")
            assertTrue("http" !in main.lowercase() && "URL(" !in main, "nothing leaves the phone")
            assertTrue(Files.isRegularFile(root.resolve("app/src/main/res/layout/activity_main.xml")), "layout")
        }
    }

    @Test
    fun fileToolsGeneratesAFolderBrowser() {
        withScaffold(FileToolsAppTemplate) { _, root ->
            val main = Files.readString(root.resolve("app/src/main/kotlin/com/example/app/MainActivity.kt"))
            assertTrue("ACTION_OPEN_DOCUMENT_TREE" in main, "system folder picker, no storage permission")
            assertTrue("DocumentsContract" in main, "lists the folder through DocumentsContract")
            assertTrue("deleteDocument" in main, "long-press deletes")
            assertTrue("TODO" !in main, "no placeholder code")
            assertTrue(Files.isRegularFile(root.resolve("app/src/main/res/layout/activity_main.xml")), "layout")
        }
    }

    @Test
    fun allThreeAreKotlinOnlyWithTheSameSdkPickers() {
        for (template in listOf(FileEncrypterAppTemplate, PasswordManagerAppTemplate, FileToolsAppTemplate)) {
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

    // --- support (same harness shape as ComposeTemplateTest) ---

    private fun args(extra: Map<String, String> = emptyMap()) = TemplateArgs(
        mapOf(TemplateArgs.NAME to "TestApp", TemplateArgs.PACKAGE to "com.example.app") + extra,
    )

    private fun withScaffold(
        template: dev.ide.model.template.ProjectTemplate,
        body: (ProjectScaffold, root: java.nio.file.Path) -> Unit,
    ) = testEnv("juan-template") { env ->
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
