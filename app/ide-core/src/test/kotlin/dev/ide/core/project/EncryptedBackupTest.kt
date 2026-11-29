package dev.ide.core.project

import dev.ide.android.support.tools.KeystoreRegistry
import dev.ide.model.impl.format.Json
import dev.ide.testkit.withTempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import kotlin.io.path.readText
import kotlin.io.path.toFile
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The encrypted backup round-trips: projects, settings, keystores and built APKs come back, a wrong
 *  passphrase opens nothing, and a project that already exists is left untouched. */
class EncryptedBackupTest {

    private class Fixture(root: Path) {
        val home: Path = root.resolve("home").also { Files.createDirectories(it) }
        val projectsRoot: Path = root.resolve("projects").also { Files.createDirectories(it) }
        val keystoreDir: Path = home.resolve("keystores").also { Files.createDirectories(it) }
        val prefsFile: Path = home.resolve("prefs.properties")
        val prefs = HashMap<String, String>()
        val library = BuiltApkLibrary(prefs::get, { k, v -> prefs[k] = v })
        val registry = KeystoreRegistry(keystoreDir)

        /** The plain backup's skip rule, simplified for the test: build outputs never travel. */
        val isExcluded: (Path, Path) -> Boolean = { _, file ->
            file.toString().replace('\\', '/').contains("/build/")
        }

        fun seedProject(name: String, vararg files: Pair<String, String>) {
            val dir = projectsRoot.resolve(name)
            for ((rel, text) in files) {
                val f = dir.resolve(rel)
                Files.createDirectories(f.parent)
                f.writeText(text)
            }
        }

        fun seedPrefs(vararg pairs: Pair<String, String>) {
            val props = Properties().apply { pairs.forEach { (k, v) -> setProperty(k, v) } }
            props.store(Files.newOutputStream(prefsFile), null)
            prefs.putAll(pairs.toMap())
        }

        fun seedKeystore(id: String, name: String) {
            val file = keystoreDir.resolve("$id.jks")
            file.writeText("fake-keystore-bytes-$id")
            keystoreDir.resolve("registry.json").writeText(
                Json.write(
                    listOf(
                        linkedMapOf<String, Any?>(
                            "id" to id, "name" to name, "file" to file.toString(),
                            "storePass" to "store-$id", "keyAlias" to "key", "keyPass" to "key-$id",
                        ),
                    ),
                ),
            )
        }

        fun seedApk(project: String, version: String, bytes: ByteArray = "fake-apk".toByteArray()): Path {
            val apk = projectsRoot.resolve(project).resolve("build/outputs/apk/debug/app-debug.apk")
            Files.createDirectories(apk.parent)
            Files.write(apk, bytes)
            library.record(
                BuiltApkEntry(
                    path = apk.toString(), projectName = project, versionName = version,
                    dateEpochMs = 1_700_000_000_000, dateText = "14 Nov 2026",
                    sizeBytes = bytes.size.toLong(),
                ),
            )
            return apk
        }

        fun create(passphrase: String = "correct horse") = EncryptedBackup.create(
            passphrase = passphrase,
            roots = listOf(projectsRoot),
            homeDir = home,
            prefsFile = prefsFile,
            keystoreRegistry = registry,
            builtApkLibrary = library,
            isExcluded = isExcluded,
        )

        fun restore(archive: String, passphrase: String = "correct horse") = EncryptedBackup.restore(
            archivePath = archive,
            passphrase = passphrase,
            projectsRoot = projectsRoot,
            homeDir = home,
            keystoreRegistry = registry,
            keystoreDir = keystoreDir,
            builtApkLibrary = library,
            setPreferences = { values -> prefs.putAll(values) },
        )
    }

    @Test
    fun roundTripRestoresEverything() {
        withTempDir("benchb-roundtrip") { root ->
            val f = Fixture(root)
            f.seedProject("MyApp", "Main.kt" to "fun main() {}", "build.gradle" to "plugins {}")
            // A build output must NOT travel inside the project tree — the APK travels separately.
            f.seedProject("MyApp", "build/outputs/apk/debug/app-debug.apk" to "stale-apk")
            f.seedPrefs("settings.appearance.accent" to "bench-b", "lastOpened" to "MyApp")
            f.seedKeystore("my-key", "My Release Key")
            val apk = f.seedApk("MyApp", "1.0")

            val made = f.create()
            assertNull(made.error, made.error)
            assertEquals(1, made.projects)
            assertEquals(1, made.apks)
            assertEquals(1, made.keystores)
            assertEquals(2, made.settingsKeys)
            assertTrue(made.skipped.isEmpty(), made.skipped.toString())
            assertTrue(made.path.endsWith(".benchb"))
            // The backup file itself is encrypted: no project source readable in it.
            assertTrue(!Files.readAllBytes(Path.of(made.path)).decodeToString().contains("fun main()"))

            // Wipe everything, as a fresh install would.
            f.projectsRoot.toFile().deleteRecursively()
            Files.createDirectories(f.projectsRoot)
            f.prefs.clear()
            Files.deleteIfExists(f.prefsFile)
            f.keystoreDir.toFile().deleteRecursively()
            Files.createDirectories(f.keystoreDir)

            val restored = f.restore(made.path)
            assertNull(restored.error, restored.error)
            assertEquals(listOf("MyApp"), restored.projects)
            assertTrue(restored.skippedProjects.isEmpty())
            assertEquals(1, restored.apks)
            assertEquals(1, restored.keystores)
            assertEquals(2, restored.settingsKeys)
            assertEquals("fun main() {}", f.projectsRoot.resolve("MyApp/Main.kt").readText())
            assertEquals("bench-b", f.prefs["settings.appearance.accent"])
            val entry = f.registry.all().singleOrNull()
            assertNotNull(entry)
            assertEquals("my-key", entry.id)
            assertEquals("store-my-key", entry.storePass)
            assertTrue(Files.isRegularFile(Path.of(entry.file)))
            val libEntry = f.library.list().singleOrNull()
            assertNotNull(libEntry)
            assertEquals("MyApp", libEntry.projectName)
            assertEquals("1.0", libEntry.versionName)
            // The APK is back under its restored project, and it is the library's file, not the stale one.
            assertTrue(libEntry.path.startsWith(f.projectsRoot.resolve("MyApp").toString()))
            assertEquals("fake-apk", Files.readAllBytes(Path.of(libEntry.path)).decodeToString())
            assertTrue(apk.toString() == libEntry.path, "restored to its original path")
        }
    }

    @Test
    fun wrongPassphraseOpensNothing() {
        withTempDir("benchb-wrong-pass") { root ->
            val f = Fixture(root)
            f.seedProject("MyApp", "Main.kt" to "fun main() {}")
            val made = f.create()
            assertNull(made.error)

            f.projectsRoot.toFile().deleteRecursively()
            Files.createDirectories(f.projectsRoot)
            val restored = f.restore(made.path, passphrase = "not the passphrase")
            assertNotNull(restored.error)
            assertTrue(restored.error!!.contains("passphrase", ignoreCase = true), restored.error)
            assertTrue(restored.projects.isEmpty())
            assertTrue(!Files.exists(f.projectsRoot.resolve("MyApp/Main.kt")))
        }
    }

    @Test
    fun existingProjectIsSkippedNotOverwritten() {
        withTempDir("benchb-skip") { root ->
            val f = Fixture(root)
            f.seedProject("MyApp", "Main.kt" to "fun main() {}")
            val made = f.create()
            assertNull(made.error)

            // The project already exists on this phone, with different contents.
            f.seedProject("MyApp", "Main.kt" to "keep me")
            val restored = f.restore(made.path)
            assertNull(restored.error, restored.error)
            assertEquals(listOf("MyApp"), restored.skippedProjects)
            assertTrue(restored.projects.isEmpty())
            assertEquals("keep me", f.projectsRoot.resolve("MyApp/Main.kt").readText())
        }
    }

    @Test
    fun missingKeystoreFileIsSkippedNotFatal() {
        withTempDir("benchb-missing-key") { root ->
            val f = Fixture(root)
            f.seedProject("MyApp", "Main.kt" to "fun main() {}")
            f.seedKeystore("my-key", "My Release Key")
            Files.delete(f.keystoreDir.resolve("my-key.jks"))
            val made = f.create()
            assertNull(made.error, made.error)
            assertEquals(0, made.keystores)
            assertTrue(made.skipped.any { it.contains("My Release Key") }, made.skipped.toString())
        }
    }

    @Test
    fun encryptDecryptRoundTripAndTamperFails() {
        val plain = "projects and keys".toByteArray()
        val encrypted = EncryptedBackup.encryptBytes(plain, "correct horse")
        assertEquals("projects and keys", EncryptedBackup.decryptBytes(encrypted, "correct horse").decodeToString())
        // Same shape as the template's files: salt (16) + IV (12) + ciphertext.
        assertTrue(encrypted.size == plain.size + 28 + 16, "GCM tag adds 16 bytes")
        val tampered = encrypted.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        var failed = false
        try {
            EncryptedBackup.decryptBytes(tampered, "correct horse")
        } catch (_: Exception) {
            failed = true
        }
        assertTrue(failed, "tampering with the ciphertext must fail the GCM check")
        var wrongPass = false
        try {
            EncryptedBackup.decryptBytes(encrypted, "wrong")
        } catch (_: Exception) {
            wrongPass = true
        }
        assertTrue(wrongPass, "a wrong passphrase must fail the GCM check")
    }
}
