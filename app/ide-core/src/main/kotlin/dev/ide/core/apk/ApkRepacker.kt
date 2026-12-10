package dev.ide.core.apk

import dev.ide.android.support.tools.Aapt2
import dev.ide.android.support.tools.Aapt2Subprocess
import dev.ide.android.support.tools.AndroidSdk
import dev.ide.android.support.tools.ApkSigner
import dev.ide.android.support.tools.ApksigSigner
import dev.ide.android.support.tools.SigningConfig
import dev.ide.core.AndroidDeviceTools
import dev.ide.core.sdk.BundledAndroidToolchain
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText

/**
 * Rebuild a decoded-APK project ([ApkDecoder]) into an installable APK, for the one-tap build chain.
 *
 * The decoded resources are re-linked with the app's own bundled aapt2 (`aapt2 compile` + `aapt2 link`,
 * the same tools the normal build uses), then the files the decoder copied verbatim — dex code, assets,
 * native libraries — are merged back in, and the result is signed with apksig in-process (no native
 * `zipalign` needed: apksig aligns uncompressed entries itself). The dex is carried through unchanged, so
 * this rebuilds a project whose resources changed, not one whose code changed — the README the decoder
 * writes says so.
 *
 * A rebuild is debug-signed by default (the same key the one-tap build uses when no keystore is assigned),
 * so it installs beside the original app only when the original was debug-signed too; an APK signed with a
 * release key keeps its original signature only if the user rebuilds with that keystore.
 */
class ApkRepacker(
    private val aapt2: Aapt2,
    private val signer: ApkSigner,
    private val sdk: AndroidSdk,
) {

    sealed interface Outcome {
        /** The rebuilt APK, and the build transcript. */
        data class Ok(val apk: Path, val log: List<String>) : Outcome

        /** The rebuild stopped, with the reason first and the transcript behind it. */
        data class Failed(val message: String, val log: List<String>) : Outcome
    }

    /**
     * Rebuild [projectDir] (must be a decoded project — see [ApkDecoder.isDecodedProject]) into [outApk],
     * signed with [signing]. The manifest's own min/target SDK are used when it declares them.
     */
    fun rebuild(projectDir: Path, outApk: Path, signing: SigningConfig): Outcome {
        val log = ArrayList<String>()
        if (!ApkDecoder.isDecodedProject(projectDir)) {
            return Outcome.Failed("This project was not made by opening an APK, so there is nothing to rebuild.", log)
        }
        val manifest = projectDir.resolve("app/src/main/AndroidManifest.xml")
        if (!manifest.exists()) {
            return Outcome.Failed("The decoded manifest is missing (app/src/main/AndroidManifest.xml).", log)
        }
        val packageName = ApkDecoder.decodedPackageName(projectDir) ?: "com.benchb.decoded"
        val (minSdk, targetSdk) = runCatching { parseSdkVersions(manifest.readText()) }.getOrElse { DEFAULT_MIN_SDK to DEFAULT_TARGET_SDK }
        val workDir = projectDir.resolve(WORK_DIR)
        val compileDir = workDir.resolve("compiled")
        val genDir = workDir.resolve("gen")
        val linkedApk = workDir.resolve("resources.ap_")
        val unsignedApk = workDir.resolve("unsigned.apk")
        runCatching {
            workDir.createDirectories()
            compileDir.createDirectories()
            genDir.createDirectories()
            outApk.parent?.createDirectories()
        }.onFailure { return Outcome.Failed("Could not make the rebuild working directory: ${it.message}", log) }

        // 1. Compile the decoded resources, then link them against the platform into resources.ap_.
        val resDir = projectDir.resolve("app/src/main/res")
        val resDirs = if (resDir.isDirectory()) listOf(resDir) else emptyList()
        log += "aapt2 compile: ${resDirs.size} resource director${if (resDirs.size == 1) "y" else "ies"}"
        val compiled = aapt2.compile(resDirs, compileDir)
        log += compiled.result.log
        if (!compiled.result.success) {
            return Outcome.Failed("aapt2 could not compile the decoded resources.", log)
        }
        val link = aapt2.link(
            compiled = compiled.archives,
            manifest = manifest,
            androidJar = sdk.androidJar,
            customPackage = packageName,
            extraPackages = emptyList(),
            minSdk = minSdk,
            targetSdk = targetSdk,
            genJavaDir = genDir,
            outApk = linkedApk,
        )
        log += link.log
        if (!link.success) {
            return Outcome.Failed("aapt2 could not link the decoded resources.", log)
        }

        // 2. Merge the verbatim files (dex, assets, native libraries) back into the linked APK.
        val merged = runCatching { mergeIntoApk(linkedApk, projectDir.resolve("app/src/main"), unsignedApk) }
            .onFailure { return Outcome.Failed("Could not put the app's files back into the APK: ${it.message}", log) }
            .getOrThrow()
        log += merged

        // 3. Sign (apksig aligns uncompressed entries itself, so no zipalign step is needed).
        val signed = signer.sign(unsignedApk, outApk, signing)
        log += signed.log
        if (!signed.success) {
            return Outcome.Failed("Signing the rebuilt APK failed.", log)
        }
        log += "Rebuilt $packageName → ${outApk.fileName} (minSdk $minSdk, targetSdk $targetSdk)."
        return Outcome.Ok(outApk, log)
    }

    /**
     * Merge [linkedApk] (aapt2's output: manifest + resources.arsc + compiled res) with every file under
     * [srcMain] except `res/` and the manifest — those already live in the linked APK — into [outApk].
     * A file under `src/main/` lands at the same path inside the APK (`src/main/classes.dex` → `classes.dex`,
     * `src/main/lib/arm64-v8a/x.so` → `lib/arm64-v8a/x.so`). Native libraries are stored uncompressed so the
     * signer can page-align them; everything else is deflated. Returns the transcript lines.
     */
    internal fun mergeIntoApk(linkedApk: Path, srcMain: Path, outApk: Path): List<String> {
        val log = ArrayList<String>()
        val seen = HashSet<String>()
        outApk.parent?.createDirectories()
        ZipOutputStream(FileOutputStream(outApk.toFile())).use { out ->
            ZipFile(linkedApk.toFile()).use { linked ->
                val entries = linked.entries().asSequence().toList()
                for (entry in entries) {
                    if (entry.isDirectory) continue
                    seen += entry.name
                    val bytes = linked.getInputStream(entry).readAllBytes()
                    writeEntry(out, entry.name, bytes, entry.method == ZipEntry.STORED)
                }
            }
            if (srcMain.isDirectory()) {
                val extras = srcMain.listDirectoryEntries().filter { it.name != "res" && it.name != "AndroidManifest.xml" }
                for (extra in extras) {
                    Files.walk(extra).filter { Files.isRegularFile(it) }.forEach { file ->
                        val entryName = srcMain.relativize(file).toString().replace('\\', '/')
                        if (!seen.add(entryName)) {
                            log += "Skipped $entryName: already in the linked APK."
                            return@forEach
                        }
                        val bytes = Files.readAllBytes(file)
                        writeEntry(out, entryName, bytes, file.name.endsWith(".so"))
                    }
                }
            }
        }
        return log
    }

    private fun writeEntry(out: ZipOutputStream, name: String, bytes: ByteArray, stored: Boolean) {
        val entry = ZipEntry(name)
        if (stored) {
            entry.method = ZipEntry.STORED
            entry.size = bytes.size.toLong()
            entry.compressedSize = bytes.size.toLong()
            val crc = CRC32()
            crc.update(bytes)
            entry.crc = crc.value
        } else {
            entry.method = ZipEntry.DEFLATED
        }
        out.putNextEntry(entry)
        out.write(bytes)
        out.closeEntry()
    }

    /** `android:minSdkVersion` / `android:targetSdkVersion` from decoded manifest text, with defaults. */
    internal fun parseSdkVersions(manifestText: String): Pair<Int, Int> {
        // The pattern stops at the closing quote: `(\d+)` is greedy, so the quote itself is not needed.
        val min = Regex("""android:minSdkVersion="(\d+)""").find(manifestText)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: DEFAULT_MIN_SDK
        val target = Regex("""android:targetSdkVersion="(\d+)""").find(manifestText)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: DEFAULT_TARGET_SDK
        return min to target
    }

    companion object {
        /** Where the rebuild's intermediate files live inside the project (kept out of the APK). */
        const val WORK_DIR = ".benchb-repack"

        const val DEFAULT_MIN_SDK = 21
        const val DEFAULT_TARGET_SDK = 34

        /**
         * The Android SDK for a repack: the device's own toolchain first (the same one the normal build
         * uses), then an installed SDK, then the toolchain the desktop app bundles. Null when none exists —
         * the caller then reports "install an SDK" instead of crashing.
         */
        fun resolveSdk(androidTools: AndroidDeviceTools?): AndroidSdk? =
            androidTools?.let { t ->
                AndroidSdk.forDevice(t.androidJar, t.nativeLibDir).takeIf { it.hasNativeTools() }
            } ?: BundledAndroidToolchain.installed() ?: BundledAndroidToolchain.bundled()

        /** A repacker over the standard tools: the subprocess aapt2 (which also serves the in-process
         *  aapt2 a host without processes links in) and the in-process apksig signer. */
        fun create(sdk: AndroidSdk): ApkRepacker =
            ApkRepacker(Aapt2Subprocess(sdk.aapt2), ApksigSigner(), sdk)

        /**
         * The signing config for a repack: the device's debug keystore on a phone (the same key the
         * one-tap build uses when no keystore is assigned), the bundled debug keystore on a desktop, else
         * null — the caller then reports that signing is unavailable.
         */
        fun debugSigning(androidTools: AndroidDeviceTools?): SigningConfig? =
            androidTools?.let {
                SigningConfig(
                    it.debugKeystore,
                    dev.ide.android.support.tools.DebugKeystore.STORE_PASS,
                    dev.ide.android.support.tools.DebugKeystore.KEY_ALIAS,
                    dev.ide.android.support.tools.DebugKeystore.KEY_PASS,
                )
            } ?: BundledAndroidToolchain.debugKeystore()?.let {
                SigningConfig(
                    it,
                    dev.ide.android.support.tools.DebugKeystore.STORE_PASS,
                    dev.ide.android.support.tools.DebugKeystore.KEY_ALIAS,
                    dev.ide.android.support.tools.DebugKeystore.KEY_PASS,
                )
            }
    }
}
