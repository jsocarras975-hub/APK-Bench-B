package dev.ide.core.project

import dev.ide.android.support.tools.KeystoreEntry
import dev.ide.android.support.tools.KeystoreRegistry
import dev.ide.model.impl.format.Json
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * What one encrypted backup holds, as the result reports it.
 *
 * [path] is the `.benchb` file the backup wrote under `<home>/exports`. [skipped] names, in plain
 * words, anything that could not be included (an unreadable file, a missing keystore or APK) — the rest
 * of the backup still went in. [error] is set instead of a path when the backup could not be made at all.
 */
data class EncryptedBackupResult(
    val path: String = "",
    val projects: Int = 0,
    val apks: Int = 0,
    val keystores: Int = 0,
    val settingsKeys: Int = 0,
    val skipped: List<String> = emptyList(),
    val error: String? = null,
)

/** What restoring an encrypted backup did, in plain words. [error] is set when the backup could not be
 *  opened at all (a wrong passphrase, or a file that is not a backup from this app) — nothing was
 *  restored then. [skipped] holds per-file problems found while restoring; a project or keystore that
 *  already exists is listed under [skippedProjects]/[skippedKeystores] instead, and is left untouched. */
data class EncryptedRestoreResult(
    val projects: List<String> = emptyList(),
    val skippedProjects: List<String> = emptyList(),
    val apks: Int = 0,
    val keystores: Int = 0,
    val skippedKeystores: List<String> = emptyList(),
    val settingsKeys: Int = 0,
    val skipped: List<String> = emptyList(),
    val error: String? = null,
)

/**
 * One encrypted backup file: everything needed to move to a new phone — or to come back after a
 * reinstall — in a single file locked with a passphrase Juan types.
 *
 * The file holds a zip, encrypted whole:
 * - `projects/<root>/<path>` — every project tree, walked the same way as the plain backup
 *   ([ProjectManager.exportBackup]: build outputs, caches and prior exports skipped), one root per
 *   tree (the live projects root first, then any legacy data dir still on disk).
 * - `benchb/keystores/registry.json` + `benchb/keystores/files/<file>` — the signing-keystore registry
 *   and the keystore files themselves, so restored projects keep the signing keys their release builds
 *   point at. The UI says this plainly: anyone with the file and the passphrase can sign apps as Juan.
 * - `benchb/library.json` + `benchb/apks/<n>` — the My APKs entries and the APK/`.aab` files themselves
 *   (build outputs are skipped from the project trees, so the built files travel separately).
 * - `benchb/settings.properties` — the app preferences, restored key for key.
 * - `manifest.json` — format version, when the backup was made, and which roots the trees came from.
 *
 * The crypto is the File Encrypter template's, unchanged (see `JuanAppTemplates.kt`): PBKDF2-HMAC-SHA256,
 * 65,000 iterations, a 256-bit key, AES-256-GCM, and the file laid out salt (16 bytes) + IV (12 bytes) +
 * ciphertext. The passphrase is never stored — only the salt and IV travel with the file. A wrong
 * passphrase fails the GCM check on decrypt, which is reported as a wrong passphrase rather than a
 * corrupt file.
 *
 * Nothing here touches the network. The backup file is written under `<home>/exports` and handed to the
 * system's share sheet / Save As flow by the caller.
 */
object EncryptedBackup {

    const val EXTENSION = "benchb"
    const val FORMAT_VERSION = 1

    /** PBKDF2 iterations — the template's number, kept so the two stay the same shape. */
    private const val PBKDF2_ITERATIONS = 65_000
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12

    /** Salt (16 bytes) + IV (12 bytes) + AES-256-GCM ciphertext — the template's file format. */
    fun encryptBytes(plain: ByteArray, passphrase: String): ByteArray {
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(passphrase, salt), GCMParameterSpec(128, iv))
        return ByteArrayOutputStream().also { out ->
            out.write(salt)
            out.write(iv)
            out.write(cipher.doFinal(plain))
        }.toByteArray()
    }

    /** The reverse of [encryptBytes]. A wrong passphrase fails the GCM check and throws. */
    fun decryptBytes(data: ByteArray, passphrase: String): ByteArray {
        if (data.size < SALT_BYTES + IV_BYTES) throw IllegalArgumentException("Not an encrypted backup from this app.")
        val salt = data.copyOfRange(0, SALT_BYTES)
        val iv = data.copyOfRange(SALT_BYTES, SALT_BYTES + IV_BYTES)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(passphrase, salt), GCMParameterSpec(128, iv))
        return cipher.doFinal(data, SALT_BYTES + IV_BYTES, data.size - SALT_BYTES - IV_BYTES)
    }

    private fun deriveKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, PBKDF2_ITERATIONS, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }

    /**
     * Write the encrypted backup. [roots] are the trees to sweep, in order, the first being the live
     * projects root; [isExcluded] is the plain backup's own skip rule, passed in so the two never drift
     * apart. [prefsFile] is read verbatim for the settings. A failure to write anything at all comes
     * back as [EncryptedBackupResult.error] rather than throwing.
     */
    fun create(
        passphrase: String,
        roots: List<Path>,
        homeDir: Path,
        prefsFile: Path,
        keystoreRegistry: KeystoreRegistry,
        builtApkLibrary: BuiltApkLibrary,
        isExcluded: (root: Path, file: Path) -> Boolean,
    ): EncryptedBackupResult {
        if (passphrase.isBlank()) return EncryptedBackupResult(error = "Type a passphrase first.")
        val skipped = ArrayList<String>()
        val projectNames = LinkedHashSet<String>()
        var keystoreCount = 0
        var apkCount = 0
        var settingsKeys = 0
        return try {
            val exportsDir = homeDir.resolve("exports").also { Files.createDirectories(it) }
            val plain = ByteArrayOutputStream()
            ZipOutputStream(plain).use { zip ->
                roots.forEachIndexed { index, root ->
                    val rootName = root.fileName?.toString() ?: "backup"
                    try {
                        if (Files.exists(root)) {
                            Files.walk(root).use { stream ->
                                stream.filter { Files.isRegularFile(it) && !isExcluded(root, it) }.forEach { file ->
                                    val rel = root.relativize(file).toString().replace(java.io.File.separatorChar, '/')
                                    if (index == 0) projectNames += rel.substringBefore('/')
                                    try {
                                        zip.putNextEntry(ZipEntry("projects/$rootName/$rel"))
                                        Files.copy(file, zip)
                                        zip.closeEntry()
                                    } catch (_: Exception) {
                                        skipped += "Couldn't read ${file.fileName} — left out of the backup."
                                    }
                                }
                            }
                        }
                    } catch (_: Exception) {
                        skipped += "Couldn't read the $rootName folder — left out of the backup."
                    }
                }
                // Keystores: the registry rows plus the keystore files themselves.
                val registryRows = ArrayList<LinkedHashMap<String, Any?>>()
                for (entry in keystoreRegistry.all()) {
                    val source = java.nio.file.Paths.get(entry.file)
                    val bytes = try {
                        Files.readAllBytes(source)
                    } catch (_: Exception) {
                        skipped += "Keystore “${entry.name}”: its file is gone — left out of the backup."
                        continue
                    }
                    try {
                        zip.putNextEntry(ZipEntry("benchb/keystores/files/${source.fileName}"))
                        zip.write(bytes)
                        zip.closeEntry()
                    } catch (_: Exception) {
                        skipped += "Keystore “${entry.name}”: couldn't be read — left out of the backup."
                        continue
                    }
                    keystoreCount++
                    registryRows += linkedMapOf<String, Any?>(
                        "id" to entry.id, "name" to entry.name, "file" to entry.file,
                        "storePass" to entry.storePass, "keyAlias" to entry.keyAlias, "keyPass" to entry.keyPass,
                    )
                }
                zip.putNextEntry(ZipEntry("benchb/keystores/registry.json"))
                zip.write(Json.write(registryRows).toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                // My APKs: the entries plus the built files themselves.
                val libraryRows = ArrayList<LinkedHashMap<String, Any?>>()
                for ((i, entry) in builtApkLibrary.list().withIndex()) {
                    val bytes = try {
                        Files.readAllBytes(java.nio.file.Paths.get(entry.path))
                    } catch (_: Exception) {
                        skipped += "Built APK for ${entry.projectName}: its file is gone — left out of the backup."
                        continue
                    }
                    try {
                        zip.putNextEntry(ZipEntry("benchb/apks/$i"))
                        zip.write(bytes)
                        zip.closeEntry()
                    } catch (_: Exception) {
                        skipped += "Built APK for ${entry.projectName}: couldn't be read — left out of the backup."
                        continue
                    }
                    apkCount++
                    libraryRows += linkedMapOf<String, Any?>(
                        "path" to entry.path, "projectName" to entry.projectName,
                        "versionName" to entry.versionName, "dateEpochMs" to entry.dateEpochMs,
                        "dateText" to entry.dateText, "sizeBytes" to entry.sizeBytes,
                        "isBundle" to entry.isBundle, "index" to i,
                    )
                }
                zip.putNextEntry(ZipEntry("benchb/library.json"))
                zip.write(Json.write(libraryRows).toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                // Settings: the preferences file verbatim.
                val settingsBytes = runCatching { Files.readAllBytes(prefsFile) }.getOrNull()
                if (settingsBytes != null) {
                    settingsKeys = Properties().also { it.load(settingsBytes.inputStream()) }.size
                    zip.putNextEntry(ZipEntry("benchb/settings.properties"))
                    zip.write(settingsBytes)
                    zip.closeEntry()
                }
                zip.putNextEntry(ZipEntry("manifest.json"))
                val manifest = linkedMapOf<String, Any?>(
                    "version" to FORMAT_VERSION,
                    "created" to System.currentTimeMillis(),
                    "roots" to roots.mapIndexed { index, root ->
                        linkedMapOf<String, Any?>(
                            "name" to (root.fileName?.toString() ?: "backup"),
                            "path" to root.toAbsolutePath().toString(),
                            "projectsRoot" to (index == 0),
                        )
                    },
                    "projects" to projectNames.size,
                    "keystores" to keystoreCount,
                    "apks" to apkCount,
                    "settingsKeys" to settingsKeys,
                )
                zip.write(Json.write(manifest).toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            val dest = exportsDir.resolve("apkbenchb-backup-${System.currentTimeMillis()}.$EXTENSION")
            Files.write(dest, encryptBytes(plain.toByteArray(), passphrase))
            EncryptedBackupResult(
                path = dest.toString(),
                projects = projectNames.size,
                apks = apkCount,
                keystores = keystoreCount,
                settingsKeys = settingsKeys,
                skipped = skipped,
            )
        } catch (e: Exception) {
            EncryptedBackupResult(error = "Couldn't make the backup: ${e.message}")
        }
    }

    /**
     * Restore an encrypted backup. [projectsRoot] is where projects land; [setPreferences] writes the
     * restored settings keys (the backup's values win). A project whose name already exists is skipped
     * and listed, never overwritten; the same goes for a keystore id already registered. Built APKs land
     * back under their project when that project was restored, or under `<home>/exports/restored-apks`
     * when it was not, and the My APKs list is rewritten to the new paths.
     */
    fun restore(
        archivePath: String,
        passphrase: String,
        projectsRoot: Path,
        homeDir: Path,
        keystoreRegistry: KeystoreRegistry,
        keystoreDir: Path,
        builtApkLibrary: BuiltApkLibrary,
        setPreferences: (Map<String, String>) -> Unit,
    ): EncryptedRestoreResult {
        if (passphrase.isBlank()) return EncryptedRestoreResult(error = "Type a passphrase first.")
        val archive = java.nio.file.Paths.get(archivePath)
        val bytes = runCatching { Files.readAllBytes(archive) }.getOrNull()
            ?: return EncryptedRestoreResult(error = "Couldn't read that backup file.")
        val plain = try {
            decryptBytes(bytes, passphrase)
        } catch (_: IllegalArgumentException) {
            return EncryptedRestoreResult(error = "This doesn't look like an encrypted backup from this app.")
        } catch (_: Exception) {
            // AES-GCM authentication fails here on a wrong passphrase.
            return EncryptedRestoreResult(error = "That passphrase didn't open this backup. Check the passphrase and try again.")
        }
        val temp = runCatching { Files.createTempDirectory("benchb-restore") }.getOrNull()
            ?: return EncryptedRestoreResult(error = "Couldn't make room to unpack the backup.")
        try {
            ZipInputStream(plain.inputStream()).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    // A backup is only ever written by this app, but a zip entry could still name a
                    // path outside the unpack dir — refuse those rather than writing outside it.
                    val target = temp.resolve(entry.name).normalize()
                    if (!target.startsWith(temp)) {
                        return EncryptedRestoreResult(error = "This backup has an unsafe file path in it — nothing was restored.")
                    }
                    if (!entry.isDirectory) {
                        Files.createDirectories(target.parent)
                        Files.copy(zip, target, StandardCopyOption.REPLACE_EXISTING)
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
            val manifestFile = temp.resolve("manifest.json")
            if (!Files.isRegularFile(manifestFile)) {
                return EncryptedRestoreResult(error = "This backup is missing its manifest — it may be from an older version.")
            }
            val manifest = (Json.parse(manifestFile.readText()) as? Map<*, *>)
                ?: return EncryptedRestoreResult(error = "This backup is missing its manifest — it may be from an older version.")
            if ((manifest["version"] as? Number)?.toInt() != FORMAT_VERSION) {
                return EncryptedRestoreResult(error = "This backup is from a newer version of the app — update the app and try again.")
            }
            val skipped = ArrayList<String>()
            // Settings first: the library entries restored below overwrite the library key again.
            var settingsKeys = 0
            val settingsFile = temp.resolve("benchb/settings.properties")
            if (Files.isRegularFile(settingsFile)) {
                val props = Properties().also { Files.newInputStream(settingsFile).use(it::load) }
                val map = props.stringPropertyNames().associateWith { props.getProperty(it) }
                try {
                    setPreferences(map)
                    settingsKeys = map.size
                } catch (_: Exception) {
                    skipped += "Settings couldn't be restored — kept the current ones."
                }
            }
            // Projects, per root recorded in the manifest.
            val restoredProjects = ArrayList<String>()
            val skippedProjects = ArrayList<String>()
            @Suppress("UNCHECKED_CAST")
            val roots = (manifest["roots"] as? List<*>)?.mapNotNull { it as? Map<*, *> } ?: emptyList()
            for (root in roots) {
                val name = root["name"] as? String ?: continue
                val isProjectsRoot = root["projectsRoot"] as? Boolean ?: false
                val backupRoot = temp.resolve("projects/$name")
                if (!Files.isDirectory(backupRoot)) continue
                if (isProjectsRoot) {
                    Files.newDirectoryStream(backupRoot).use { stream ->
                        for (projectDir in stream) {
                            if (!Files.isDirectory(projectDir)) continue
                            val projectName = projectDir.fileName.toString()
                            val target = projectsRoot.resolve(projectName)
                            if (Files.exists(target)) {
                                skippedProjects += projectName
                                continue
                            }
                            try {
                                copyTree(projectDir, target)
                                restoredProjects += projectName
                            } catch (e: Exception) {
                                skipped += "Project $projectName: couldn't be restored — ${e.message}"
                            }
                        }
                    }
                } else {
                    // A legacy data dir: back to its original location, keeping any file already there.
                    val original = (root["path"] as? String)?.let(java.nio.file.Paths::get) ?: continue
                    var kept = 0
                    Files.walk(backupRoot).use { stream ->
                        stream.filter { Files.isRegularFile(it) }.forEach { file ->
                            val rel = backupRoot.relativize(file)
                            val target = original.resolve(rel)
                            if (Files.exists(target)) {
                                kept++
                                return@forEach
                            }
                            try {
                                Files.createDirectories(target.parent)
                                Files.copy(file, target)
                            } catch (e: Exception) {
                                skipped += "Couldn't restore $rel — ${e.message}"
                            }
                        }
                    }
                    if (kept > 0) skipped += "$kept file(s) under $name already existed — kept the existing copies."
                }
            }
            // Keystores: merge into the registry, keeping any id already registered.
            var keystoreCount = 0
            val skippedKeystores = ArrayList<String>()
            val registryFile = temp.resolve("benchb/keystores/registry.json")
            if (Files.isRegularFile(registryFile)) {
                val existing = keystoreRegistry.all().associateBy { it.id }
                val rows = (Json.parse(registryFile.readText()) as? List<*>)?.mapNotNull { it as? Map<*, *> } ?: emptyList()
                val merged = ArrayList(existing.values)
                for (row in rows) {
                    val id = row["id"] as? String ?: continue
                    val name = row["name"] as? String ?: id
                    if (id in existing) {
                        skippedKeystores += name
                        continue
                    }
                    val fileName = (row["file"] as? String)?.substringAfterLast('/') ?: "$id.jks"
                    val source = temp.resolve("benchb/keystores/files/$fileName")
                    if (!Files.isRegularFile(source)) {
                        skippedKeystores += "$name (its file is missing from the backup)"
                        continue
                    }
                    val target = keystoreDir.resolve(fileName)
                    try {
                        Files.createDirectories(keystoreDir)
                        Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING)
                    } catch (_: Exception) {
                        skippedKeystores += "$name (its file couldn't be copied)"
                        continue
                    }
                    merged += KeystoreEntry(
                        id = id, name = name, file = target.toAbsolutePath().toString(),
                        storePass = row["storePass"] as? String ?: "",
                        keyAlias = row["keyAlias"] as? String ?: "",
                        keyPass = row["keyPass"] as? String ?: "",
                    )
                    keystoreCount++
                }
                // Written the same way KeystoreRegistry saves it (temp file + rename), since the registry
                // has no bulk-import call: same rows, same JSON shape, same file.
                if (keystoreCount > 0) {
                    val list = merged.map {
                        linkedMapOf<String, Any?>(
                            "id" to it.id, "name" to it.name, "file" to it.file,
                            "storePass" to it.storePass, "keyAlias" to it.keyAlias, "keyPass" to it.keyPass,
                        )
                    }
                    val registryJson = keystoreDir.resolve("registry.json")
                    val tmp = registryJson.resolveSibling("registry.json.tmp")
                    tmp.writeText(Json.write(list))
                    try {
                        Files.move(tmp, registryJson, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    } catch (_: Exception) {
                        Files.move(tmp, registryJson, StandardCopyOption.REPLACE_EXISTING)
                    }
                }
            }
            // My APKs: the files back under their project (or under exports), the list rewritten.
            var apkCount = 0
            val libraryFile = temp.resolve("benchb/library.json")
            if (Files.isRegularFile(libraryFile)) {
                val rows = (Json.parse(libraryFile.readText()) as? List<*>)?.mapNotNull { it as? Map<*, *> } ?: emptyList()
                val backupProjectsRoot = roots.firstOrNull { it["projectsRoot"] == true }?.get("path") as? String
                val restoredDir = homeDir.resolve("exports/restored-apks").also { Files.createDirectories(it) }
                for (row in rows) {
                    val index = (row["index"] as? Number)?.toInt() ?: continue
                    val source = temp.resolve("benchb/apks/$index")
                    if (!Files.isRegularFile(source)) {
                        skipped += "Built APK for ${row["projectName"]}: its file is missing from the backup."
                        continue
                    }
                    val originalPath = row["path"] as? String ?: continue
                    val fileName = originalPath.substringAfterLast('/')
                    val target = if (backupProjectsRoot != null && originalPath.startsWith(backupProjectsRoot)) {
                        projectsRoot.resolve(originalPath.removePrefix(backupProjectsRoot).trimStart('/'))
                    } else {
                        restoredDir.resolve(fileName)
                    }
                    val finalTarget = dedup(target)
                    try {
                        Files.createDirectories(finalTarget.parent)
                        Files.copy(source, finalTarget)
                    } catch (e: Exception) {
                        skipped += "Built APK for ${row["projectName"]}: couldn't be restored — ${e.message}"
                        continue
                    }
                    builtApkLibrary.record(
                        BuiltApkEntry(
                            path = finalTarget.toString(),
                            projectName = row["projectName"] as? String ?: fileName,
                            versionName = row["versionName"] as? String ?: "",
                            dateEpochMs = (row["dateEpochMs"] as? Number)?.toLong() ?: System.currentTimeMillis(),
                            dateText = row["dateText"] as? String ?: "",
                            sizeBytes = (row["sizeBytes"] as? Number)?.toLong() ?: Files.size(finalTarget),
                            isBundle = row["isBundle"] as? Boolean ?: false,
                        ),
                    )
                    apkCount++
                }
            }
            return EncryptedRestoreResult(
                projects = restoredProjects,
                skippedProjects = skippedProjects,
                apks = apkCount,
                keystores = keystoreCount,
                skippedKeystores = skippedKeystores,
                settingsKeys = settingsKeys,
                skipped = skipped,
            )
        } catch (e: Exception) {
            return EncryptedRestoreResult(error = "Couldn't unpack the backup: ${e.message}")
        } finally {
            runCatching {
                Files.walk(temp).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }

    /** Copy a whole directory tree, creating directories as needed. */
    private fun copyTree(source: Path, target: Path) {
        Files.walk(source).use { stream ->
            stream.forEach { file ->
                val rel = source.relativize(file)
                val dest = target.resolve(rel)
                if (Files.isDirectory(file)) Files.createDirectories(dest)
                else {
                    Files.createDirectories(dest.parent)
                    Files.copy(file, dest)
                }
            }
        }
    }

    /** A non-clobbering sibling for [target] (`app.apk`, `app-2.apk`, …). */
    private fun dedup(target: Path): Path {
        if (!Files.exists(target)) return target
        val name = target.fileName.toString()
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "")
        var n = 2
        while (true) {
            val candidate = target.resolveSibling(if (ext.isEmpty()) "$base-$n" else "$base-$n.$ext")
            if (!Files.exists(candidate)) return candidate
            n++
        }
    }
}
