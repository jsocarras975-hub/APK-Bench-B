// Copyright (C) 2026 N3xUs Konc3ptz
// SPDX-License-Identifier: GPL-3.0-or-later WITH Classpath-exception-2.0
package dev.ide.android.support.templates

import dev.ide.android.support.AndroidApiLevels
import dev.ide.android.support.AndroidFacet
import dev.ide.android.support.BuildFeatures
import dev.ide.model.BuildSystemId
import dev.ide.model.template.ProjectScaffold
import dev.ide.model.template.ProjectTemplate
import dev.ide.model.template.TemplateArgs
import dev.ide.model.template.TemplateCategory
import dev.ide.model.template.TemplateId
import dev.ide.model.template.TemplateParameter

/**
 * Juan's app templates: starters shaped like the apps he actually builds, so a new project starts
 * from a working skeleton instead of "Hello, World!".
 *
 * All three are **Kotlin-only** (his apps are Kotlin) and **dependency-free**: every feature below
 * uses only the Android framework (`javax.crypto`, the Storage Access Framework, `DocumentsContract`)
 * so a generated project builds with nothing to download. Each one is a minimal but real, working
 * feature skeleton — encrypt/decrypt a file, a local encrypted vault, a folder browser — not a stub.
 *
 * The Telegram-style client fork is deliberately NOT a template: it is far too big to scaffold and
 * licensing-sensitive. These three are the ones that fit in a starter.
 */
internal object JuanAppTemplateSupport {

    /** The one `app` module (android-app) every template below scaffolds, plus the shared files. */
    fun baseApp(
        scaffold: ProjectScaffold,
        args: TemplateArgs,
        minSdk: Int,
        targetSdk: Int,
        primaryColor: String,
        stringsXml: String,
        /** Compose (or another build feature) for the module; default is none (a View-based app). */
        buildFeatures: BuildFeatures = BuildFeatures(),
        /** The Application subclass name (without the leading dot) when the template has one. */
        applicationName: String? = null,
    ) {
        val pkg = args.packageName
        scaffold.workspace.beginModification().apply {
            addProject(args.name, BuildSystemId.NATIVE, scaffold.rootDir)
            commit()
        }
        scaffold.workspace.projects.first { it.name == args.name }.beginModification().apply {
            addModule("app", scaffold.moduleType("android-app")).apply {
                languageLevel = scaffold.languageLevel
                putFacet(
                    AndroidFacet(
                        nonTransitiveRClass = true, // AGP 8's default for new projects
                        namespace = pkg,
                        compileSdk = AndroidTemplateSupport.COMPILE_SDK,
                        minSdk = minSdk,
                        targetSdk = targetSdk,
                        buildFeatures = buildFeatures,
                    ),
                )
            }
            commit()
        }

        scaffold.writeText("app/proguard-rules.pro", AndroidTemplateSupport.PROGUARD_RULES_PRO)
        scaffold.writeText(
            "app/src/main/AndroidManifest.xml",
            """
            <?xml version="1.0" encoding="utf-8"?>
            <manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$pkg">
                <application
                    ${if (applicationName != null) "android:name=\".$applicationName\"\n" else ""}android:allowBackup="true"
                    android:icon="@mipmap/ic_launcher"
                    android:label="@string/app_name"
                    android:roundIcon="@mipmap/ic_launcher_round"
                    android:supportsRtl="true"
                    android:theme="@style/Theme.App">
                    <activity android:name=".MainActivity" android:exported="true">
                        <intent-filter>
                            <action android:name="android.intent.action.MAIN"/>
                            <category android:name="android.intent.category.LAUNCHER"/>
                        </intent-filter>
                    </activity>
                </application>
            </manifest>
            """,
        )
        scaffold.writeText("app/src/main/res/values/strings.xml", stringsXml)
        scaffold.writeText(
            "app/src/main/res/values/colors.xml",
            """
            <?xml version="1.0" encoding="utf-8"?>
            <resources>
                <color name="primary">$primaryColor</color>
                <color name="on_primary">#FFFFFFFF</color>
                ${AndroidAppAssets.ICON_BACKGROUND_COLOR_XML}
            </resources>
            """,
        )
        scaffold.writeText("app/src/main/res/values/themes.xml", AndroidAppAssets.themesXml)
        scaffold.writeText("app/src/main/res/values-night/themes.xml", AndroidAppAssets.themesNightXml)
        for ((rel, content) in AndroidAppAssets.launcherIconResFiles) {
            scaffold.writeText("app/src/main/res/$rel", content)
        }
    }

    /** The minSdk/targetSdk pickers every one of Juan's templates offers. */
    fun parameters(): List<TemplateParameter> = listOf(
        AndroidTemplateSupport.minSdkParam,
        AndroidTemplateSupport.targetSdkParam,
    )

    fun minSdk(args: TemplateArgs): Int = args.int("minSdk", AndroidApiLevels.DEFAULT_MIN_SDK)
    fun targetSdk(args: TemplateArgs): Int = args.int("targetSdk", AndroidTemplateSupport.COMPILE_SDK)
}

/**
 * A file encrypter, in the shape of NexCrypt: pick any file, type a passphrase, and save the
 * encrypted copy (AES-256-GCM, key from PBKDF2-HMAC-SHA256); pick an encrypted file to decrypt it
 * back. The file format is salt (16 bytes) + IV (12 bytes) + ciphertext, so an encrypted file is
 * self-contained. No permissions needed: both picks go through the system file picker.
 */
object FileEncrypterAppTemplate : ProjectTemplate {
    override val id = TemplateId("android-file-encrypter")
    override val displayName = "File Encrypter"
    override val description = "Encrypt and decrypt files on the device with a passphrase (AES-256-GCM, like NexCrypt)."
    override val category = TemplateCategory.ANDROID
    override val iconId = "module.android"

    override fun parameters(): List<TemplateParameter> = JuanAppTemplateSupport.parameters()

    override fun generate(scaffold: ProjectScaffold, args: TemplateArgs) {
        val pkg = args.packageName
        JuanAppTemplateSupport.baseApp(
            scaffold, args,
            JuanAppTemplateSupport.minSdk(args), JuanAppTemplateSupport.targetSdk(args),
            primaryColor = "#FF2FA84F",
            stringsXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <resources>
                <string name="app_name">${args.name}</string>
                <string name="passphrase_hint">Passphrase</string>
                <string name="encrypt_button">Encrypt a file…</string>
                <string name="decrypt_button">Decrypt a file…</string>
                <string name="status_ready">Pick a file to encrypt or decrypt.</string>
                <string name="status_need_passphrase">Type a passphrase first.</string>
                <string name="status_working">Working…</string>
                <string name="status_encrypted">Encrypted and saved.</string>
                <string name="status_decrypted">Decrypted and saved.</string>
                <string name="status_failed">Failed:</string>
            </resources>
            """,
        )
        val path = AndroidTemplateSupport.pkgPath(pkg)
        scaffold.writeText(
            "app/src/main/res/layout/activity_main.xml",
            """
            <?xml version="1.0" encoding="utf-8"?>
            <LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
                android:layout_width="match_parent"
                android:layout_height="match_parent"
                android:orientation="vertical"
                android:padding="16dp">
                <EditText
                    android:id="@+id/passphrase"
                    android:layout_width="match_parent"
                    android:layout_height="wrap_content"
                    android:hint="@string/passphrase_hint"
                    android:inputType="textPassword"/>
                <Button
                    android:id="@+id/encrypt_button"
                    android:layout_width="match_parent"
                    android:layout_height="wrap_content"
                    android:layout_marginTop="12dp"
                    android:text="@string/encrypt_button"/>
                <Button
                    android:id="@+id/decrypt_button"
                    android:layout_width="match_parent"
                    android:layout_height="wrap_content"
                    android:layout_marginTop="8dp"
                    android:text="@string/decrypt_button"/>
                <TextView
                    android:id="@+id/status"
                    android:layout_width="match_parent"
                    android:layout_height="wrap_content"
                    android:layout_marginTop="16dp"
                    android:text="@string/status_ready"/>
            </LinearLayout>
            """,
        )
        scaffold.writeText(
            "app/src/main/kotlin/$path/MainActivity.kt",
            """
            package $pkg

            import android.app.Activity
            import android.content.Intent
            import android.net.Uri
            import android.os.Bundle
            import android.widget.Button
            import android.widget.EditText
            import android.widget.TextView
            import java.io.ByteArrayOutputStream
            import java.security.SecureRandom
            import javax.crypto.Cipher
            import javax.crypto.SecretKeyFactory
            import javax.crypto.spec.GCMParameterSpec
            import javax.crypto.spec.PBEKeySpec
            import javax.crypto.spec.SecretKeySpec

            /**
             * A tiny file encrypter: pick a file, type a passphrase, save the encrypted copy — or pick an
             * encrypted file to decrypt it back. The encrypted file is self-contained: salt (16 bytes) +
             * IV (12 bytes) + AES-256-GCM ciphertext. The passphrase never leaves the device, and nothing
             * here needs a storage permission: both picks go through the system file picker.
             *
             * Extend it from here: remember the last passphrase, encrypt whole folders, or shred the
             * original file after encrypting it.
             */
            @Suppress("DEPRECATION") // startActivityForResult is the framework API that always exists.
            class MainActivity : Activity() {
                private var passphrase: String = ""
                private var pendingEncrypt: Boolean = true
                private var sourceUri: Uri? = null

                override fun onCreate(savedInstanceState: Bundle?) {
                    super.onCreate(savedInstanceState)
                    setContentView(R.layout.activity_main)
                    val phraseBox = findViewById<EditText>(R.id.passphrase)
                    val status = findViewById<TextView>(R.id.status)
                    findViewById<Button>(R.id.encrypt_button).setOnClickListener {
                        if (!checkPassphrase(phraseBox, status)) return@setOnClickListener
                        pendingEncrypt = true
                        pickFile()
                    }
                    findViewById<Button>(R.id.decrypt_button).setOnClickListener {
                        if (!checkPassphrase(phraseBox, status)) return@setOnClickListener
                        pendingEncrypt = false
                        pickFile()
                    }
                }

                private fun checkPassphrase(phraseBox: EditText, status: TextView): Boolean {
                    passphrase = phraseBox.text.toString()
                    if (passphrase.isEmpty()) {
                        status.text = getString(R.string.status_need_passphrase)
                        return false
                    }
                    return true
                }

                private fun pickFile() {
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    }
                    startActivityForResult(intent, REQUEST_PICK)
                }

                private fun pickSaveName(encrypt: Boolean) {
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "application/octet-stream"
                        putExtra(Intent.EXTRA_TITLE, if (encrypt) "encrypted.bin" else "decrypted.bin")
                    }
                    startActivityForResult(intent, REQUEST_SAVE)
                }

                override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
                    super.onActivityResult(requestCode, resultCode, data)
                    val status = findViewById<TextView>(R.id.status)
                    if (resultCode != RESULT_OK || data?.data == null) return
                    when (requestCode) {
                        REQUEST_PICK -> {
                            sourceUri = data.data
                            pickSaveName(pendingEncrypt)
                        }
                        REQUEST_SAVE -> {
                            val source = sourceUri ?: return
                            val dest = data.data ?: return
                            val encrypt = pendingEncrypt
                            status.text = getString(R.string.status_working)
                            Thread {
                                try {
                                    val input = contentResolver.openInputStream(source)?.readBytes()
                                        ?: throw IllegalStateException("Could not read the picked file.")
                                    val output = if (encrypt) encryptBytes(input, passphrase)
                                        else decryptBytes(input, passphrase)
                                    contentResolver.openOutputStream(dest)?.use { it.write(output) }
                                        ?: throw IllegalStateException("Could not write the output file.")
                                    runOnUiThread {
                                        status.text = getString(
                                            if (encrypt) R.string.status_encrypted
                                            else R.string.status_decrypted,
                                        )
                                    }
                                } catch (e: Exception) {
                                    runOnUiThread {
                                        status.text = getString(R.string.status_failed) + " " + e.message
                                    }
                                }
                            }.start()
                        }
                    }
                }

                companion object {
                    private const val REQUEST_PICK = 1
                    private const val REQUEST_SAVE = 2

                    private fun deriveKey(passphrase: String, salt: ByteArray): SecretKeySpec {
                        val spec = PBEKeySpec(passphrase.toCharArray(), salt, 65000, 256)
                        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
                    }

                    /** Salt (16 bytes) + IV (12 bytes) + AES-256-GCM ciphertext. */
                    fun encryptBytes(plain: ByteArray, passphrase: String): ByteArray {
                        val random = SecureRandom()
                        val salt = ByteArray(16).also { random.nextBytes(it) }
                        val iv = ByteArray(12).also { random.nextBytes(it) }
                        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(passphrase, salt), GCMParameterSpec(128, iv))
                        val out = ByteArrayOutputStream()
                        out.write(salt)
                        out.write(iv)
                        out.write(cipher.doFinal(plain))
                        return out.toByteArray()
                    }

                    fun decryptBytes(data: ByteArray, passphrase: String): ByteArray {
                        if (data.size < 28) throw IllegalArgumentException("Not an encrypted file from this app.")
                        val salt = data.copyOfRange(0, 16)
                        val iv = data.copyOfRange(16, 28)
                        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                        cipher.init(Cipher.DECRYPT_MODE, deriveKey(passphrase, salt), GCMParameterSpec(128, iv))
                        return cipher.doFinal(data, 28, data.size - 28)
                    }
                }
            }
            """,
        )
    }
}

/**
 * A password manager, in the shape of AegisVault/NexVault: a local-only vault. Entries (site,
 * username, password) live in one file in the app's private storage, encrypted with the master
 * passphrase (AES-256-GCM, key from PBKDF2-HMAC-SHA256) — nothing is ever sent anywhere, and there
 * is no account. Tap an entry to copy its password. Unlock with the master passphrase; the first
 * unlock creates the vault.
 */
object PasswordManagerAppTemplate : ProjectTemplate {
    override val id = TemplateId("android-password-manager")
    override val displayName = "Password Manager"
    override val description = "A local-only password vault: entries encrypted on the device with a master passphrase, nothing leaves the phone."
    override val category = TemplateCategory.ANDROID
    override val iconId = "module.android"

    override fun parameters(): List<TemplateParameter> = JuanAppTemplateSupport.parameters()

    override fun generate(scaffold: ProjectScaffold, args: TemplateArgs) {
        val pkg = args.packageName
        JuanAppTemplateSupport.baseApp(
            scaffold, args,
            JuanAppTemplateSupport.minSdk(args), JuanAppTemplateSupport.targetSdk(args),
            primaryColor = "#FF00897B",
            stringsXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <resources>
                <string name="app_name">${args.name}</string>
                <string name="master_hint">Master passphrase</string>
                <string name="unlock_button">Unlock vault</string>
                <string name="site_hint">Site or app</string>
                <string name="username_hint">Username</string>
                <string name="password_hint">Password</string>
                <string name="add_button">Add entry</string>
                <string name="status_locked">Unlock the vault to see your entries.</string>
                <string name="status_need_passphrase">Type a master passphrase first.</string>
                <string name="status_wrong_passphrase">Wrong passphrase — the vault could not be opened.</string>
                <string name="status_unlocked">Vault unlocked.</string>
                <string name="status_added">Entry saved.</string>
                <string name="status_copied">Password copied.</string>
                <string name="status_need_fields">Fill in the site, username and password.</string>
                <string name="status_failed">Failed:</string>
            </resources>
            """,
        )
        val path = AndroidTemplateSupport.pkgPath(pkg)
        scaffold.writeText(
            "app/src/main/res/layout/activity_main.xml",
            """
            <?xml version="1.0" encoding="utf-8"?>
            <LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
                android:layout_width="match_parent"
                android:layout_height="match_parent"
                android:orientation="vertical"
                android:padding="16dp">
                <EditText
                    android:id="@+id/master_passphrase"
                    android:layout_width="match_parent"
                    android:layout_height="wrap_content"
                    android:hint="@string/master_hint"
                    android:inputType="textPassword"/>
                <Button
                    android:id="@+id/unlock_button"
                    android:layout_width="match_parent"
                    android:layout_height="wrap_content"
                    android:layout_marginTop="8dp"
                    android:text="@string/unlock_button"/>
                <EditText
                    android:id="@+id/site"
                    android:layout_width="match_parent"
                    android:layout_height="wrap_content"
                    android:layout_marginTop="16dp"
                    android:hint="@string/site_hint"/>
                <EditText
                    android:id="@+id/username"
                    android:layout_width="match_parent"
                    android:layout_height="wrap_content"
                    android:hint="@string/username_hint"/>
                <EditText
                    android:id="@+id/password"
                    android:layout_width="match_parent"
                    android:layout_height="wrap_content"
                    android:hint="@string/password_hint"
                    android:inputType="textPassword"/>
                <Button
                    android:id="@+id/add_button"
                    android:layout_width="match_parent"
                    android:layout_height="wrap_content"
                    android:layout_marginTop="8dp"
                    android:text="@string/add_button"/>
                <ListView
                    android:id="@+id/entries_list"
                    android:layout_width="match_parent"
                    android:layout_height="0dp"
                    android:layout_weight="1"
                    android:layout_marginTop="12dp"/>
                <TextView
                    android:id="@+id/status"
                    android:layout_width="match_parent"
                    android:layout_height="wrap_content"
                    android:layout_marginTop="8dp"
                    android:text="@string/status_locked"/>
            </LinearLayout>
            """,
        )
        scaffold.writeText(
            "app/src/main/kotlin/$path/MainActivity.kt",
            """
            package $pkg

            import android.app.Activity
            import android.content.ClipData
            import android.content.ClipboardManager
            import android.content.Context
            import android.os.Bundle
            import android.widget.ArrayAdapter
            import android.widget.Button
            import android.widget.EditText
            import android.widget.ListView
            import android.widget.TextView
            import android.widget.Toast
            import java.io.ByteArrayOutputStream
            import java.security.SecureRandom
            import javax.crypto.AEADBadTagException
            import javax.crypto.Cipher
            import javax.crypto.SecretKeyFactory
            import javax.crypto.spec.GCMParameterSpec
            import javax.crypto.spec.PBEKeySpec
            import javax.crypto.spec.SecretKeySpec

            /**
             * A local-only password vault. Entries live in one file in the app's private storage
             * (`vault.enc`), encrypted with the master passphrase (AES-256-GCM, key from
             * PBKDF2-HMAC-SHA256) — nothing is ever sent anywhere and there is no account. Tap an entry
             * to copy its password. The first unlock creates the vault with that passphrase.
             *
             * Extend it from here: a password generator, editing and deleting entries, a lock timeout,
             * or a fingerprint prompt before unlocking.
             */
            class MainActivity : Activity() {
                private data class Entry(val site: String, val username: String, val password: String)

                private var secretKey: SecretKeySpec? = null
                private var salt: ByteArray? = null
                private val entries = ArrayList<Entry>()
                private lateinit var adapter: ArrayAdapter<String>

                override fun onCreate(savedInstanceState: Bundle?) {
                    super.onCreate(savedInstanceState)
                    setContentView(R.layout.activity_main)
                    val status = findViewById<TextView>(R.id.status)
                    adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, ArrayList<String>())
                    val list = findViewById<ListView>(R.id.entries_list)
                    list.adapter = adapter
                    list.setOnItemClickListener { _, _, position, _ ->
                        val entry = entries[position]
                        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("password", entry.password))
                        Toast.makeText(this, R.string.status_copied, Toast.LENGTH_SHORT).show()
                    }
                    findViewById<Button>(R.id.unlock_button).setOnClickListener {
                        val phrase = findViewById<EditText>(R.id.master_passphrase).text.toString()
                        if (phrase.isEmpty()) {
                            status.text = getString(R.string.status_need_passphrase)
                            return@setOnClickListener
                        }
                        try {
                            unlock(phrase)
                            status.text = getString(R.string.status_unlocked)
                        } catch (e: AEADBadTagException) {
                            // Wrong passphrase: GCM authentication fails, and nothing decrypts.
                            status.text = getString(R.string.status_wrong_passphrase)
                        } catch (e: Exception) {
                            status.text = getString(R.string.status_failed) + " " + e.message
                        }
                    }
                    findViewById<Button>(R.id.add_button).setOnClickListener {
                        val key = secretKey
                        if (key == null) {
                            status.text = getString(R.string.status_locked)
                            return@setOnClickListener
                        }
                        val site = findViewById<EditText>(R.id.site).text.toString()
                        val username = findViewById<EditText>(R.id.username).text.toString()
                        val password = findViewById<EditText>(R.id.password).text.toString()
                        if (site.isEmpty() || username.isEmpty() || password.isEmpty()) {
                            status.text = getString(R.string.status_need_fields)
                            return@setOnClickListener
                        }
                        entries.add(Entry(site, username, password))
                        findViewById<EditText>(R.id.password).text.clear()
                        saveVault()
                        refreshList()
                        status.text = getString(R.string.status_added)
                    }
                }

                /** Open the vault, or create it (empty) when this is the first unlock. */
                private fun unlock(passphrase: String) {
                    val file = getFileStreamPath(VAULT_FILE)
                    if (!file.exists()) {
                        salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
                        secretKey = deriveKey(passphrase, salt!!)
                        saveVault()
                        refreshList()
                        return
                    }
                    val data = openFileInput(VAULT_FILE).use { it.readBytes() }
                    if (data.size < 28) throw IllegalStateException("The vault file is damaged.")
                    salt = data.copyOfRange(0, 16)
                    secretKey = deriveKey(passphrase, salt!!)
                    val plain = decrypt(data)
                    entries.clear()
                    entries.addAll(parseEntries(plain))
                    refreshList()
                }

                private fun saveVault() {
                    val key = secretKey ?: return
                    val text = entries.joinToString("\n") { escape(it.site) + "\t" + escape(it.username) + "\t" + escape(it.password) }
                    val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
                    val out = ByteArrayOutputStream()
                    out.write(salt)
                    out.write(iv)
                    out.write(cipher.doFinal(text.toByteArray(Charsets.UTF_8)))
                    openFileOutput(VAULT_FILE, Context.MODE_PRIVATE).use { it.write(out.toByteArray()) }
                }

                private fun decrypt(data: ByteArray): String {
                    val key = secretKey ?: throw IllegalStateException("Vault is locked.")
                    val iv = data.copyOfRange(16, 28)
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                    return String(cipher.doFinal(data, 28, data.size - 28), Charsets.UTF_8)
                }

                private fun refreshList() {
                    adapter.clear()
                    adapter.addAll(entries.map { it.site + " — " + it.username })
                    adapter.notifyDataSetChanged()
                }

                companion object {
                    private const val VAULT_FILE = "vault.enc"

                    private fun deriveKey(passphrase: String, salt: ByteArray): SecretKeySpec {
                        val spec = PBEKeySpec(passphrase.toCharArray(), salt, 65000, 256)
                        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
                    }

                    /** One entry per line, fields tab-separated; backslash, tab and newline are escaped. */
                    private fun escape(value: String): String = value
                        .replace("\\", "\\\\")
                        .replace("\t", "\\t")
                        .replace("\n", "\\n")

                    private fun unescape(value: String): String {
                        val out = StringBuilder()
                        var i = 0
                        while (i < value.length) {
                            val c = value[i]
                            if (c == '\\' && i + 1 < value.length) {
                                when (value[i + 1]) {
                                    '\\' -> out.append('\\')
                                    't' -> out.append('\t')
                                    'n' -> out.append('\n')
                                    else -> out.append(value[i + 1])
                                }
                                i += 2
                            } else {
                                out.append(c)
                                i += 1
                            }
                        }
                        return out.toString()
                    }

                    private fun parseEntries(plain: String): List<Entry> {
                        if (plain.isEmpty()) return emptyList()
                        return plain.split("\n").mapNotNull { line ->
                            val parts = splitEscaped(line)
                            if (parts.size == 3) Entry(unescape(parts[0]), unescape(parts[1]), unescape(parts[2])) else null
                        }
                    }

                    /** Split on tabs that are not escaped (a backslash before the tab keeps it in the field). */
                    private fun splitEscaped(line: String): List<String> {
                        val parts = ArrayList<String>()
                        val current = StringBuilder()
                        var i = 0
                        while (i < line.length) {
                            val c = line[i]
                            if (c == '\\' && i + 1 < line.length) {
                                current.append(c).append(line[i + 1])
                                i += 2
                            } else if (c == '\t') {
                                parts.add(current.toString())
                                current.clear()
                                i += 1
                            } else {
                                current.append(c)
                                i += 1
                            }
                        }
                        parts.add(current.toString())
                        return parts
                    }
                }
            }
            """,
        )
    }
}

/**
 * File tools, in the shape of SuperFiles: pick a folder with the system picker and browse it —
 * list every file with its size, tap one to open it, long-press one to delete it. No storage
 * permission is needed: the folder comes from the Storage Access Framework, and the app keeps
 * access to it with a persistable URI permission.
 */
object FileToolsAppTemplate : ProjectTemplate {
    override val id = TemplateId("android-file-tools")
    override val displayName = "File Tools"
    override val description = "Browse a folder's files with sizes: tap to open, long-press to delete (like SuperFiles)."
    override val category = TemplateCategory.ANDROID
    override val iconId = "module.android"

    override fun parameters(): List<TemplateParameter> = JuanAppTemplateSupport.parameters()

    override fun generate(scaffold: ProjectScaffold, args: TemplateArgs) {
        val pkg = args.packageName
        JuanAppTemplateSupport.baseApp(
            scaffold, args,
            JuanAppTemplateSupport.minSdk(args), JuanAppTemplateSupport.targetSdk(args),
            primaryColor = "#FFFF8F00",
            stringsXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <resources>
                <string name="app_name">${args.name}</string>
                <string name="choose_folder_button">Choose a folder…</string>
                <string name="status_no_folder">Choose a folder to browse its files.</string>
                <string name="status_empty">This folder is empty.</string>
                <string name="status_deleted">Deleted.</string>
                <string name="status_cannot_open">Could not open this file.</string>
                <string name="status_failed">Failed:</string>
            </resources>
            """,
        )
        val path = AndroidTemplateSupport.pkgPath(pkg)
        scaffold.writeText(
            "app/src/main/res/layout/activity_main.xml",
            """
            <?xml version="1.0" encoding="utf-8"?>
            <LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
                android:layout_width="match_parent"
                android:layout_height="match_parent"
                android:orientation="vertical"
                android:padding="16dp">
                <Button
                    android:id="@+id/choose_folder"
                    android:layout_width="match_parent"
                    android:layout_height="wrap_content"
                    android:text="@string/choose_folder_button"/>
                <ListView
                    android:id="@+id/files_list"
                    android:layout_width="match_parent"
                    android:layout_height="0dp"
                    android:layout_weight="1"
                    android:layout_marginTop="12dp"/>
                <TextView
                    android:id="@+id/status"
                    android:layout_width="match_parent"
                    android:layout_height="wrap_content"
                    android:layout_marginTop="8dp"
                    android:text="@string/status_no_folder"/>
            </LinearLayout>
            """,
        )
        scaffold.writeText(
            "app/src/main/kotlin/$path/MainActivity.kt",
            """
            package $pkg

            import android.app.Activity
            import android.content.Intent
            import android.database.Cursor
            import android.net.Uri
            import android.os.Bundle
            import android.provider.DocumentsContract
            import android.widget.ArrayAdapter
            import android.widget.Button
            import android.widget.ListView
            import android.widget.TextView
            import android.widget.Toast

            /**
             * File tools: pick a folder with the system picker and browse it. Every file shows with its
             * size; tap one to open it in whatever app handles it, long-press one to delete it. No
             * storage permission is needed — the folder comes from the Storage Access Framework, and the
             * app keeps access to it with a persistable URI permission.
             *
             * Extend it from here: sort by name or size, search, folders first, or thumbnails.
             */
            @Suppress("DEPRECATION") // startActivityForResult is the framework API that always exists.
            class MainActivity : Activity() {
                private data class DocumentEntry(
                    val name: String,
                    val uri: Uri,
                    val size: Long,
                    val mime: String,
                )

                private var treeUri: Uri? = null
                private val shown = ArrayList<DocumentEntry>()
                private lateinit var adapter: ArrayAdapter<String>

                override fun onCreate(savedInstanceState: Bundle?) {
                    super.onCreate(savedInstanceState)
                    setContentView(R.layout.activity_main)
                    val status = findViewById<TextView>(R.id.status)
                    adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, ArrayList<String>())
                    val list = findViewById<ListView>(R.id.files_list)
                    list.adapter = adapter
                    list.setOnItemClickListener { _, _, position, _ ->
                        val entry = shown[position]
                        val intent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(entry.uri, entry.mime)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        try {
                            startActivity(intent)
                        } catch (e: Exception) {
                            Toast.makeText(this, R.string.status_cannot_open, Toast.LENGTH_SHORT).show()
                        }
                    }
                    list.setOnItemLongClickListener { _, _, position, _ ->
                        val entry = shown[position]
                        try {
                            if (DocumentsContract.deleteDocument(contentResolver, entry.uri)) {
                                refreshList()
                                status.text = getString(R.string.status_deleted)
                            }
                        } catch (e: Exception) {
                            status.text = getString(R.string.status_failed) + " " + e.message
                        }
                        true
                    }
                    findViewById<Button>(R.id.choose_folder).setOnClickListener {
                        startActivityForResult(
                            Intent(Intent.ACTION_OPEN_DOCUMENT_TREE),
                            REQUEST_FOLDER,
                        )
                    }
                }

                override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
                    super.onActivityResult(requestCode, resultCode, data)
                    if (requestCode != REQUEST_FOLDER || resultCode != RESULT_OK || data?.data == null) return
                    val uri = data.data!!
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                    treeUri = uri
                    refreshList()
                }

                /** List the picked folder's children, newest first by name, through DocumentsContract. */
                private fun refreshList() {
                    val tree = treeUri ?: return
                    val status = findViewById<TextView>(R.id.status)
                    val children = DocumentsContract.buildChildDocumentsUriUsingTree(
                        tree,
                        DocumentsContract.getTreeDocumentId(tree),
                    )
                    val columns = arrayOf(
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_SIZE,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    )
                    shown.clear()
                    var cursor: Cursor? = null
                    try {
                        cursor = contentResolver.query(children, columns, null, null, null)
                        while (cursor?.moveToNext() == true) {
                            val name = cursor.getString(0) ?: continue
                            val size = if (cursor.isNull(1)) 0L else cursor.getLong(1)
                            val mime = cursor.getString(2) ?: "application/octet-stream"
                            val id = cursor.getString(3) ?: continue
                            shown.add(
                                DocumentEntry(
                                    name,
                                    DocumentsContract.buildDocumentUriUsingTree(tree, id),
                                    size,
                                    mime,
                                ),
                            )
                        }
                    } finally {
                        cursor?.close()
                    }
                    shown.sortBy { it.name.lowercase() }
                    adapter.clear()
                    adapter.addAll(shown.map { it.name + " — " + formatSize(it.size) })
                    adapter.notifyDataSetChanged()
                    status.text = if (shown.isEmpty()) getString(R.string.status_empty)
                        else shown.size.toString() + " files"
                }

                companion object {
                    private const val REQUEST_FOLDER = 1

                    private fun formatSize(bytes: Long): String = when {
                        bytes < 1024 -> bytes.toString() + " B"
                        bytes < 1024 * 1024 -> String.format("%.1f KB", bytes / 1024.0)
                        bytes < 1024 * 1024 * 1024 -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
                        else -> String.format("%.1f GB", bytes / (1024.0 * 1024.0 * 1024.0))
                    }
                }
            }
            """,
        )
    }
}
