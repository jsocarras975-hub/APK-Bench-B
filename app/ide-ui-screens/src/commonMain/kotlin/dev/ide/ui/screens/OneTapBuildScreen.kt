package dev.ide.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ide.ui.backend.FileActions
import dev.ide.ui.backend.IdeBackend
import dev.ide.ui.backend.RunStatus
import dev.ide.ui.backend.UiApkDecode
import dev.ide.ui.backend.UiCloudBuild
import dev.ide.ui.backend.UiDecodedRebuild
import dev.ide.ui.backend.UiOneTapBuild
import dev.ide.ui.backend.UiPreflightIssue
import dev.ide.ui.backend.UiSeverity
import dev.ide.ui.components.CaSwitch
import dev.ide.ui.components.CircularProgressIndicator
import dev.ide.ui.components.IconButtonCa
import dev.ide.ui.components.PrimaryActionButton
import dev.ide.ui.generated.resources.Res
import kotlinx.coroutines.delay
import dev.ide.ui.generated.resources.cancel
import dev.ide.ui.generated.resources.cloud_build_hint
import dev.ide.ui.generated.resources.cloud_build_install
import dev.ide.ui.generated.resources.cloud_build_open_run
import dev.ide.ui.generated.resources.cloud_build_recommended
import dev.ide.ui.generated.resources.cloud_build_start
import dev.ide.ui.generated.resources.cloud_build_stop
import dev.ide.ui.generated.resources.cloud_build_title
import dev.ide.ui.generated.resources.one_tap_apk_decoded_summary
import dev.ide.ui.generated.resources.one_tap_apk_decoded_title
import dev.ide.ui.generated.resources.one_tap_apk_hint
import dev.ide.ui.generated.resources.one_tap_apk_package
import dev.ide.ui.generated.resources.one_tap_apk_rebuild
import dev.ide.ui.generated.resources.one_tap_apk_rebuilt_title
import dev.ide.ui.generated.resources.one_tap_apk_working
import dev.ide.ui.generated.resources.one_tap_back
import dev.ide.ui.generated.resources.one_tap_build_failed
import dev.ide.ui.generated.resources.one_tap_build_stopped
import dev.ide.ui.generated.resources.one_tap_build_subtitle
import dev.ide.ui.generated.resources.one_tap_build_title
import dev.ide.ui.generated.resources.one_tap_bundle_hint
import dev.ide.ui.generated.resources.one_tap_bundle_note
import dev.ide.ui.generated.resources.one_tap_cloud_hint
import dev.ide.ui.generated.resources.one_tap_cloud_path
import dev.ide.ui.generated.resources.one_tap_cloud_ref
import dev.ide.ui.generated.resources.one_tap_cloud_repo
import dev.ide.ui.generated.resources.one_tap_cloud_send
import dev.ide.ui.generated.resources.one_tap_cloud_sending
import dev.ide.ui.generated.resources.one_tap_cloud_task
import dev.ide.ui.generated.resources.one_tap_cloud_title
import dev.ide.ui.generated.resources.one_tap_built_no_install
import dev.ide.ui.generated.resources.one_tap_done
import dev.ide.ui.generated.resources.one_tap_hide_log
import dev.ide.ui.generated.resources.one_tap_install_prompt
import dev.ide.ui.generated.resources.one_tap_installed
import dev.ide.ui.generated.resources.one_tap_no_picker
import dev.ide.ui.generated.resources.one_tap_notes_intro
import dev.ide.ui.generated.resources.one_tap_notes_title
import dev.ide.ui.generated.resources.one_tap_open_project
import dev.ide.ui.generated.resources.one_tap_pick_apk
import dev.ide.ui.generated.resources.one_tap_pick_bundle
import dev.ide.ui.generated.resources.one_tap_pick_debug
import dev.ide.ui.generated.resources.one_tap_pick_folder
import dev.ide.ui.generated.resources.one_tap_pick_release
import dev.ide.ui.generated.resources.one_tap_pick_zip
import dev.ide.ui.generated.resources.one_tap_qr_code
import dev.ide.ui.generated.resources.one_tap_share
import dev.ide.ui.generated.resources.one_tap_show_log
import dev.ide.ui.generated.resources.one_tap_splits
import dev.ide.ui.generated.resources.one_tap_splits_hint
import dev.ide.ui.generated.resources.one_tap_step_build
import dev.ide.ui.generated.resources.one_tap_step_import
import dev.ide.ui.generated.resources.one_tap_step_install
import dev.ide.ui.generated.resources.one_tap_step_unzip
import dev.ide.ui.generated.resources.one_tap_stop_build
import dev.ide.ui.generated.resources.one_tap_release_hint
import dev.ide.ui.generated.resources.one_tap_create_keystore
import dev.ide.ui.generated.resources.one_tap_keystore_hint
import dev.ide.ui.generated.resources.one_tap_folder_chosen
import dev.ide.ui.generated.resources.my_apks_view
import dev.ide.ui.generated.resources.one_tap_try_again
import dev.ide.ui.generated.resources.one_tap_variant_hint
import dev.ide.ui.generated.resources.one_tap_variant_title
import dev.ide.ui.generated.resources.preflight_build_anyway
import dev.ide.ui.generated.resources.preflight_cached_note
import dev.ide.ui.generated.resources.preflight_saved_library
import dev.ide.ui.generated.resources.preflight_title
import dev.ide.ui.generated.resources.qr_dialog_note
import dev.ide.ui.generated.resources.qr_dialog_title
import dev.ide.ui.icons.CaIcons
import dev.ide.ui.icons.CaSymbols
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** Where the one-tap flow stands. [Working] is the single backend call that unzips and imports; [Building]
 *  watches the engine's build state until it succeeds or fails. */
private enum class OneTapPhase { Idle, Working, Building, Done, Failed }

/**
 * One tap, zip → APK: pick a project `.zip`, watch it unzip, import and build, and install the app — without
 * opening the editor. The chain itself lives in `:ide-core` (`ProjectManager.buildZipToApk`, reached here
 * through `IdeBackend.projects`); this screen only drives it and shows what it reports.
 *
 * A zip holding several projects asks which one (the picker's own chooser dialog); a Gradle project's import
 * notes — skipped plugins, build-script parts that were read rather than run — are shown in plain words
 * under the progress, never as a dead end. On failure the raw log stays one tap away (the plain-language
 * explainer is a separate, later piece of work).
 *
 * Leaving this screen never stops a build in progress: it keeps running, and returning here shows its state.
 */
@Composable
fun OneTapBuildScreen(
    backend: IdeBackend,
    fileActions: FileActions,
    onBack: () -> Unit,
    onOpenProject: () -> Unit,
    /** A release build stopped for want of a signing key: send Juan to make his first one. */
    onCreateKeystore: () -> Unit,
    /** Open the "My APKs" list (where a finished build's APK is recorded). */
    onOpenMyApks: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val build by backend.build.buildState.collectAsState()
    var phase by remember { mutableStateOf(OneTapPhase.Idle) }
    var pickedPath by remember { mutableStateOf<String?>(null) }
    /** Whether the run in progress (or the last one) is a signed release build rather than a debug run. */
    var releaseBuild by remember { mutableStateOf(false) }
    /** Whether the run in progress (or the last one) builds an app bundle (`.aab`) instead of an APK. */
    var bundleBuild by remember { mutableStateOf(false) }
    /** Whether the run in progress (or the last one) builds one small APK per phone type instead of one fat APK. */
    var splitsBuild by remember { mutableStateOf(false) }
    /** Whether the run in progress (or the last one) started from a folder rather than a zip. */
    var folderBuild by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<UiOneTapBuild?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var noPicker by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    /** What the pre-flight check found for the picked project (blocking problems, warnings, notes). */
    var preflightIssues by remember { mutableStateOf<List<UiPreflightIssue>>(emptyList()) }
    /** True when the pre-flight check stopped this build — the screen offers "Build anyway". */
    var preflightBlocked by remember { mutableStateOf(false) }
    /** The project path inside the zip the multi-project chooser picked (null = the zip held one). */
    var pickedRelativePath by remember { mutableStateOf<String?>(null) }
    /** True once this build's APKs have been recorded in "My APKs". */
    var savedToLibrary by remember { mutableStateOf(false) }
    /** The task id whose APKs were already recorded, so a re-render never records twice. */
    var recordedTask by remember { mutableStateOf("") }
    /** The built APK (or bundle) file of the finished build, for Share / QR code. */
    var builtApkPath by remember { mutableStateOf<String?>(null) }
    /** The local link the QR dialog shows, or null when it is closed. */
    var qrText by remember { mutableStateOf<String?>(null) }
    /** A project folder picked to build (null = none picked yet). */
    var pickedFolderPath by remember { mutableStateOf<String?>(null) }
    /** The decode result of an APK opened as a project (null = this run was not a decode). */
    var decodeResult by remember { mutableStateOf<UiApkDecode?>(null) }
    /** The rebuild result of a decoded-APK project (null = this run was not a rebuild). */
    var rebuildResult by remember { mutableStateOf<UiDecodedRebuild?>(null) }
    /** True while a decode or a decoded rebuild is running (the step rows do not apply to them). */
    var apkWorking by remember { mutableStateOf(false) }
    /** The GitHub repository to build in the cloud, as owner/name (prefilled from the project's remote). */
    var cloudRepo by remember { mutableStateOf("") }
    /** Branch, Gradle task, and project folder inside the repo for the cloud build. */
    var cloudRef by remember { mutableStateOf("main") }
    var cloudTask by remember { mutableStateOf(":app:assembleDebug") }
    var cloudPath by remember { mutableStateOf("") }
    /** The cloud-build run being watched, or null when none is in flight. */
    var cloudRunId by remember { mutableStateOf<Long?>(null) }
    /** The project the finished cloud APK lands in (captured when the build is sent). */
    var cloudProjectRoot by remember { mutableStateOf("") }
    var cloudProjectName by remember { mutableStateOf("") }
    var cloudSending by remember { mutableStateOf(false) }
    var cloudPolling by remember { mutableStateOf(false) }
    var cloudStatus by remember { mutableStateOf("") }
    var cloudError by remember { mutableStateOf<String?>(null) }
    var cloudApks by remember { mutableStateOf<List<String>>(emptyList()) }
    /** True once the cloud repository has been prefilled from the project's remote. */
    var cloudPrefilled by remember { mutableStateOf(false) }

    // The build runs asynchronously once started; its end arrives here through the build state.
    LaunchedEffect(build.status, phase) {
        if (phase == OneTapPhase.Building) {
            when (build.status) {
                RunStatus.Succeeded -> {
                    phase = OneTapPhase.Done
                    // Record the APKs this build wrote, once per build — a later re-render must not
                    // re-record them. The version comes from the APK itself.
                    val taskId = result?.taskId.orEmpty()
                    val rootPath = result?.projectRootPath.orEmpty()
                    if (taskId.isNotEmpty() && recordedTask != taskId && rootPath.isNotEmpty()) {
                        recordedTask = taskId
                        scope.launch {
                            val recorded = backend.projects.recordBuiltApks(
                                rootPath, result?.projectName ?: "",
                            )
                            savedToLibrary = recorded.isNotEmpty()
                            // Newest first: the first entry is this build's output.
                            builtApkPath = recorded.firstOrNull()?.path
                        }
                    }
                }
                RunStatus.Failed -> phase = OneTapPhase.Failed
                else -> {}
            }
        }
    }
    // The installer reports into the build log, so an install that already landed reads as landed.
    val installed = build.log.any { it.message.startsWith("Installed ") }
    val started = result?.taskId?.isNotEmpty() == true

    // Prefill the cloud-build repository from the project's GitHub remote, once.
    LaunchedEffect(Unit) {
        if (cloudPrefilled) return@LaunchedEffect
        cloudPrefilled = true
        val remote = runCatching {
            backend.vcs.remotes().firstOrNull { it.url.contains("github.com", ignoreCase = true) }?.url
        }.getOrNull()
        val slug = remote?.let { parseGitHubSlug(it) }
        if (slug != null && cloudRepo.isBlank()) cloudRepo = slug
    }

    // While a cloud build runs, ask GitHub how it is doing every 20 seconds; when it finishes,
    // download the APK into the project (or say plainly that it failed).
    LaunchedEffect(cloudRunId, cloudPolling) {
        val runId = cloudRunId
        if (runId == null || !cloudPolling) return@LaunchedEffect
        while (true) {
            delay(20_000)
            val run = runCatching { backend.vcs.cloudBuildRuns().firstOrNull { it.id == runId } }.getOrNull()
                ?: continue
            cloudStatus = when {
                run.finished && run.succeeded -> "Cloud build finished — downloading the APK…"
                run.finished -> "Cloud build ${run.conclusion ?: "failed"}."
                else -> "Cloud build ${run.status}…"
            }
            if (!run.finished) continue
            cloudPolling = false
            if (run.succeeded) {
                val download = backend.vcs.downloadCloudBuildApks(runId, cloudProjectRoot, cloudProjectName)
                if (download.error != null) {
                    cloudError = download.error
                } else {
                    cloudApks = download.apkPaths
                    builtApkPath = download.apkPaths.firstOrNull()
                    savedToLibrary = download.apkPaths.isNotEmpty()
                    cloudStatus = "Cloud build finished — the APK is in My APKs."
                    phase = OneTapPhase.Done
                }
            } else {
                cloudError = "The cloud build ${run.conclusion ?: "did not finish"}. Open the run on GitHub to see why."
            }
            break
        }
    }

    fun startBuild(
        archivePath: String,
        chosenRelativePath: String? = null,
        release: Boolean = false,
        bundle: Boolean = false,
        skipPreflight: Boolean = false,
        variant: String? = null,
    ) {
        pickedPath = archivePath
        releaseBuild = release
        bundleBuild = bundle
        folderBuild = false
        errorText = null
        noPicker = false
        preflightIssues = emptyList()
        preflightBlocked = false
        savedToLibrary = false
        builtApkPath = null
        qrText = null
        pickedRelativePath = chosenRelativePath
        phase = OneTapPhase.Working
        scope.launch {
            val r = backend.projects.buildZipToApk(
                archivePath = archivePath,
                chosenRelativePath = chosenRelativePath,
                release = release,
                bundle = bundle,
                skipPreflight = skipPreflight,
                variant = variant,
                splits = splitsBuild,
            )
            result = r
            preflightIssues = r.preflight
            when {
                r.choices.isNotEmpty() -> phase = OneTapPhase.Idle
                r.variants.isNotEmpty() -> phase = OneTapPhase.Idle
                r.error != null -> {
                    errorText = r.error
                    // The pre-flight check stopped this build before anything was imported: stay on the
                    // failure screen, but offer "Build anyway" — a warning alone never stops a build.
                    preflightBlocked = r.preflight.any { it.blocking }
                    phase = OneTapPhase.Failed
                }
                r.taskId.isEmpty() -> {
                    errorText = "The build did not start."
                    phase = OneTapPhase.Failed
                }
                else -> phase = OneTapPhase.Building
            }
        }
    }

    /** Build a project folder (picked on the device, or written by a Git clone) — same chain, no unzip. */
    fun startFolderBuild(
        folderPath: String,
        release: Boolean = false,
        bundle: Boolean = false,
        skipPreflight: Boolean = false,
        variant: String? = null,
    ) {
        pickedPath = folderPath
        releaseBuild = release
        bundleBuild = bundle
        folderBuild = true
        errorText = null
        noPicker = false
        preflightIssues = emptyList()
        preflightBlocked = false
        savedToLibrary = false
        builtApkPath = null
        qrText = null
        pickedFolderPath = null
        phase = OneTapPhase.Working
        scope.launch {
            val r = backend.projects.buildProjectFolderToApk(
                folderPath = folderPath,
                release = release,
                bundle = bundle,
                skipPreflight = skipPreflight,
                variant = variant,
                splits = splitsBuild,
            )
            result = r
            preflightIssues = r.preflight
            when {
                r.variants.isNotEmpty() -> phase = OneTapPhase.Idle
                r.error != null -> {
                    errorText = r.error
                    preflightBlocked = r.preflight.any { it.blocking }
                    phase = OneTapPhase.Failed
                }
                r.taskId.isEmpty() -> {
                    errorText = "The build did not start."
                    phase = OneTapPhase.Failed
                }
                else -> phase = OneTapPhase.Building
            }
        }
    }

    /** Send the project to GitHub Actions to build in the cloud, and watch the run for its APK. */
    fun sendCloudBuild() {
        val root = result?.projectRootPath?.takeIf { it.isNotBlank() } ?: return
        if (cloudRepo.isBlank()) {
            cloudError = "Type the repository first, as owner/name."
            return
        }
        cloudError = null
        cloudApks = emptyList()
        cloudStatus = "Sending the build to the cloud…"
        cloudSending = true
        cloudProjectRoot = root
        cloudProjectName = result?.projectName ?: ""
        scope.launch {
            try {
                val runId = backend.vcs.dispatchCloudBuild(cloudRepo, cloudRef, cloudTask, cloudPath)
                cloudSending = false
                if (runId == null) {
                    cloudError = "GitHub hasn't shown the run yet — try again in a moment."
                    return@launch
                }
                cloudRunId = runId
                cloudPolling = true
                cloudStatus = "Cloud build queued…"
            } catch (e: Exception) {
                cloudSending = false
                cloudError = e.message ?: "The cloud build could not be sent."
            }
        }
    }

    fun pickZip(release: Boolean = false, bundle: Boolean = false) {
        if (!fileActions.canPickFile) {
            noPicker = true
            phase = OneTapPhase.Failed
            return
        }
        fileActions.pickFile(listOf("zip")) { path ->
            if (path.isNullOrBlank()) return@pickFile
            startBuild(path, release = release, bundle = bundle)
        }
    }

    /** Pick a project folder on the device, then offer the debug / release / bundle choice for it. */
    fun pickFolder() {
        if (!fileActions.canPickDirectory) {
            noPicker = true
            phase = OneTapPhase.Failed
            return
        }
        fileActions.pickDirectory { path ->
            if (path.isNullOrBlank()) return@pickDirectory
            pickedFolderPath = path
        }
    }

    fun startDecode(apkPath: String) {
        pickedPath = apkPath
        errorText = null
        noPicker = false
        decodeResult = null
        rebuildResult = null
        savedToLibrary = false
        builtApkPath = null
        qrText = null
        apkWorking = true
        phase = OneTapPhase.Working
        scope.launch {
            val r = backend.projects.decodeApkToProject(apkPath)
            decodeResult = r
            apkWorking = false
            when {
                r.error != null -> {
                    errorText = r.error
                    phase = OneTapPhase.Failed
                }
                else -> phase = OneTapPhase.Done
            }
        }
    }

    /** Open an APK as a project: decode it into an editable project and open it. */
    fun pickApk() {
        if (!fileActions.canPickFile) {
            noPicker = true
            phase = OneTapPhase.Failed
            return
        }
        fileActions.pickFile(listOf("apk")) { path ->
            if (path.isNullOrBlank()) return@pickFile
            startDecode(path)
        }
    }

    /** Rebuild a decoded-APK project (the one this screen just decoded) into an installable APK. */
    fun startDecodedRebuild(rootPath: String) {
        errorText = null
        rebuildResult = null
        builtApkPath = null
        qrText = null
        apkWorking = true
        phase = OneTapPhase.Working
        scope.launch {
            val r = backend.projects.rebuildDecodedApk(rootPath)
            rebuildResult = r
            apkWorking = false
            when {
                r.error != null -> {
                    errorText = r.error
                    phase = OneTapPhase.Failed
                }
                else -> {
                    builtApkPath = r.apkPath
                    savedToLibrary = true
                    phase = OneTapPhase.Done
                }
            }
        }
    }

    /** Show the QR code for the built file: the local link only works on this phone. */
    fun showQrFor(path: String) {
        val shareUri = fileActions.shareUri ?: return
        shareUri(path) { uri -> qrText = uri }
    }

    fun reset() {
        phase = OneTapPhase.Idle
        pickedPath = null
        releaseBuild = false
        bundleBuild = false
        folderBuild = false
        result = null
        decodeResult = null
        rebuildResult = null
        apkWorking = false
        errorText = null
        noPicker = false
        showLog = false
        preflightIssues = emptyList()
        preflightBlocked = false
        pickedRelativePath = null
        savedToLibrary = false
        recordedTask = ""
        builtApkPath = null
        qrText = null
        pickedFolderPath = null
        cloudRunId = null
        cloudProjectRoot = ""
        cloudProjectName = ""
        cloudSending = false
        cloudPolling = false
        cloudStatus = ""
        cloudError = null
        cloudApks = emptyList()
    }

    Column(
        modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButtonCa(CaIcons.arrowLeft, stringResource(Res.string.one_tap_back), onBack)
            Text(
                stringResource(Res.string.one_tap_build_title),
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
        }
        Text(
            stringResource(Res.string.one_tap_build_subtitle),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (phase == OneTapPhase.Idle && result?.choices.isNullOrEmpty() && result?.variants.isNullOrEmpty()) {
            Spacer(Modifier.size(8.dp))
            PrimaryActionButton(
                label = stringResource(Res.string.one_tap_pick_zip),
                glyph = CaSymbols.playArrow,
                onClick = { pickZip(false) },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(onClick = { pickZip(true) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.one_tap_pick_release))
            }
            Text(
                stringResource(Res.string.one_tap_release_hint),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline,
            )
            OutlinedButton(onClick = { pickZip(bundle = true) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.one_tap_pick_bundle))
            }
            Text(
                stringResource(Res.string.one_tap_bundle_hint),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline,
            )
            // One small APK per phone type instead of one big APK that works everywhere.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(Res.string.one_tap_splits),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                CaSwitch(splitsBuild) { splitsBuild = it }
            }
            Text(
                stringResource(Res.string.one_tap_splits_hint),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline,
            )
            OutlinedButton(onClick = { pickFolder() }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.one_tap_pick_folder))
            }
            OutlinedButton(onClick = { pickApk() }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.one_tap_pick_apk))
            }
            Text(
                stringResource(Res.string.one_tap_apk_hint),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline,
            )
            // A folder was picked: offer the same three builds for it (debug, release, bundle).
            pickedFolderPath?.let { folder ->
                Text(
                    stringResource(Res.string.one_tap_folder_chosen, folder.substringAfterLast('/')),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline,
                )
                Button(onClick = { startFolderBuild(folder) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(Res.string.one_tap_pick_debug))
                }
                OutlinedButton(onClick = { startFolderBuild(folder, release = true) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(Res.string.one_tap_pick_release))
                }
                OutlinedButton(onClick = { startFolderBuild(folder, bundle = true) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(Res.string.one_tap_pick_bundle))
                }
            }
            pickedPath?.let {
                Text(
                    it.substringAfterLast('/'),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline,
                )
            }
        }

        // The unzip/import/build/install steps belong to the zip and folder chains; a decode or a decoded
        // rebuild has its own working state below instead.
        if ((phase == OneTapPhase.Working || phase == OneTapPhase.Building || phase == OneTapPhase.Done || (phase == OneTapPhase.Failed && started)) && !apkWorking && decodeResult == null && rebuildResult == null) {
            val buildDone = phase == OneTapPhase.Done || (phase == OneTapPhase.Failed && started)
            StepRow(
                label = stringResource(Res.string.one_tap_step_unzip),
                done = phase == OneTapPhase.Building || buildDone,
                active = phase == OneTapPhase.Working,
            )
            StepRow(
                label = stringResource(Res.string.one_tap_step_import),
                done = phase == OneTapPhase.Building || buildDone,
                active = false,
            )
            StepRow(
                label = stringResource(Res.string.one_tap_step_build) +
                    (result?.taskLabel?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                done = buildDone,
                active = phase == OneTapPhase.Building,
            )
            StepRow(
                label = stringResource(Res.string.one_tap_step_install),
                done = installed,
                active = phase == OneTapPhase.Done && (result?.installsApp == true) && !installed,
            )
            if (phase == OneTapPhase.Working || phase == OneTapPhase.Building) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp))
                    Text(
                        build.log.lastOrNull()?.message ?: "",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                }
            }
            if (phase == OneTapPhase.Building) {
                OutlinedButton(onClick = { backend.build.stopBuild() }) {
                    Text(stringResource(Res.string.one_tap_stop_build))
                }
            }
        }

        // A decode or a decoded rebuild in progress: one spinner and one line, no zip-chain steps.
        if (phase == OneTapPhase.Working && apkWorking) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(20.dp))
                Text(
                    stringResource(Res.string.one_tap_apk_working),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
            }
        }

        // Import notes, in plain words: what the importer could not fully read. Shown whenever the import
        // produced any, whatever the build did afterwards.
        val notes = result?.notes.orEmpty()
        if (notes.isNotEmpty()) {
            Text(
                stringResource(Res.string.one_tap_notes_title),
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                stringResource(Res.string.one_tap_notes_intro),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            for (note in notes) {
                Text("• $note", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // Pre-flight checklist: what the static scan of the extracted project found, in plain words.
        // Blocking problems stopped the build (the screen offers "Build anyway"); warnings and notes
        // ride along whatever the build did afterwards.
        if (preflightIssues.isNotEmpty()) {
            PreflightChecklist(preflightIssues)
        }

        // Cloud build: the project's own Gradle on the user's GitHub Actions, for what the phone can't build.
        // Offered once a project is known — up front when the check found something only Gradle can do,
        // and after any failure or block.
        val cloudRoot = result?.projectRootPath.orEmpty()
        val cloudRecommended = preflightIssues.any { it.suggestsCloudBuild }
        if (cloudRoot.isNotBlank() && (cloudRecommended || phase == OneTapPhase.Failed || phase == OneTapPhase.Done)) {
            CloudBuildSection(backend, fileActions, cloudRoot, releaseBuild, bundleBuild, cloudRecommended)
        }

        if (phase == OneTapPhase.Done) {
            val r = result
            val decoded = decodeResult
            if (decoded != null) {
                // An APK just opened as a project: what the decode produced, and the rebuild for it.
                Text(
                    stringResource(Res.string.one_tap_apk_decoded_title),
                    style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    stringResource(
                        Res.string.one_tap_apk_decoded_summary,
                        decoded.decodedXml.size, decoded.valuesFiles.size, decoded.copied.size,
                    ),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                decoded.packageName?.let { pkg ->
                    Text(
                        stringResource(Res.string.one_tap_apk_package, pkg),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                for (note in decoded.notes) {
                    Text("• $note", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val rebuilt = rebuildResult
                if (rebuilt == null) {
                    Button(onClick = { startDecodedRebuild(decoded.projectRootPath) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(Res.string.one_tap_apk_rebuild))
                    }
                } else {
                    Text(
                        stringResource(Res.string.one_tap_apk_rebuilt_title),
                        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    for (line in rebuilt.log) {
                        Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else {
                Text(
                    when {
                        r?.isBundle == true -> stringResource(Res.string.one_tap_bundle_note)
                        installed -> stringResource(Res.string.one_tap_installed)
                        r?.installsApp == true -> stringResource(Res.string.one_tap_install_prompt)
                        else -> stringResource(Res.string.one_tap_built_no_install)
                    },
                    style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                // The build's libraries are now cached, so a rebuild of the same project usually works
                // offline — but a library that isn't cached yet still needs internet; the note says so.
                Text(
                    stringResource(Res.string.preflight_cached_note),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (savedToLibrary) {
                Text(
                    stringResource(Res.string.preflight_saved_library),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onOpenProject) { Text(stringResource(Res.string.one_tap_open_project)) }
                if (savedToLibrary) {
                    OutlinedButton(onClick = onOpenMyApks) { Text(stringResource(Res.string.my_apks_view)) }
                }
                OutlinedButton(onClick = onBack) { Text(stringResource(Res.string.one_tap_done)) }
            }
            // Share the built file, or show its QR code — both stay on this device, nothing is uploaded.
            builtApkPath?.let { path ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { fileActions.share(path) }) {
                        Text(stringResource(Res.string.one_tap_share))
                    }
                    if (fileActions.shareUri != null) {
                        OutlinedButton(onClick = { showQrFor(path) }) {
                            Text(stringResource(Res.string.one_tap_qr_code))
                        }
                    }
                }
            }
            qrText?.let { text ->
                QrCodeDialog(
                    title = stringResource(Res.string.qr_dialog_title),
                    qrText = text,
                    note = stringResource(Res.string.qr_dialog_note),
                    onDismiss = { qrText = null },
                )
            }
        }

        if (phase == OneTapPhase.Failed) {
            val headline = when {
                noPicker -> stringResource(Res.string.one_tap_no_picker)
                build.stopped -> stringResource(Res.string.one_tap_build_stopped)
                else -> stringResource(Res.string.one_tap_build_failed)
            }
            Text(
                headline,
                style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.error,
            )
            // Plain-language headline for a build that actually started, above the raw diagnostics/log.
            // A failure before the build starts (bad zip, no project) already says so plainly in errorText.
            if (started) {
                val explanation = explainBuildFailure(build.diagnostics, build.log.map { it.message })
                val rawError = build.diagnostics.firstOrNull { it.severity == UiSeverity.Error }?.message
                    ?: build.log.firstOrNull { it.message.contains("error", ignoreCase = true) }?.message
                    ?: ""
                PlainErrorCard(explanation) {
                    AiFixItSection(backend, explanation, rawError, projectRootPath = result?.projectRootPath)
                }
            }
            errorText?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val errors = build.diagnostics.filter { it.severity == UiSeverity.Error }.take(3)
            for (d in errors) {
                Text(
                    d.message + (d.file?.let { " — $it" + (if (d.line > 0) ":${d.line}" else "") } ?: ""),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (build.log.isNotEmpty()) {
                TextButton(onClick = { showLog = !showLog }) {
                    Text(stringResource(if (showLog) Res.string.one_tap_hide_log else Res.string.one_tap_show_log))
                }
                if (showLog) {
                    SelectionContainer {
                        Column(Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                            for (line in build.log.takeLast(120)) {
                                Text(
                                    line.message,
                                    style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = ::reset) { Text(stringResource(Res.string.one_tap_try_again)) }
                if (preflightBlocked) {
                    // The pre-flight check stopped the build: try it anyway, without the check.
                    Button(onClick = {
                        pickedPath?.let {
                            if (folderBuild) startFolderBuild(it, releaseBuild, bundleBuild, skipPreflight = true)
                            else startBuild(it, pickedRelativePath, releaseBuild, bundleBuild, skipPreflight = true)
                        }
                    }) { Text(stringResource(Res.string.preflight_build_anyway)) }
                }
                if (result?.needsKeystore == true) {
                    Button(onClick = onCreateKeystore) { Text(stringResource(Res.string.one_tap_create_keystore)) }
                }
                if (!result?.projectRootPath.isNullOrBlank()) {
                    Button(onClick = onOpenProject) { Text(stringResource(Res.string.one_tap_open_project)) }
                }
            }
            if (result?.needsKeystore == true) {
                Text(
                    stringResource(Res.string.one_tap_keystore_hint),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // The build could not run on this phone: send it to GitHub Actions instead, and bring the
            // finished APK back into My APKs. The project is already imported, so the APK has a home.
            if (!result?.projectRootPath.isNullOrBlank()) {
                Text(
                    stringResource(Res.string.one_tap_cloud_title),
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    stringResource(Res.string.one_tap_cloud_hint),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline,
                )
                OutlinedTextField(
                    value = cloudRepo,
                    onValueChange = { cloudRepo = it },
                    label = { Text(stringResource(Res.string.one_tap_cloud_repo)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = cloudRef,
                    onValueChange = { cloudRef = it },
                    label = { Text(stringResource(Res.string.one_tap_cloud_ref)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = cloudTask,
                    onValueChange = { cloudTask = it },
                    label = { Text(stringResource(Res.string.one_tap_cloud_task)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = cloudPath,
                    onValueChange = { cloudPath = it },
                    label = { Text(stringResource(Res.string.one_tap_cloud_path)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = ::sendCloudBuild,
                    enabled = !cloudSending && !cloudPolling,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(if (cloudSending) Res.string.one_tap_cloud_sending else Res.string.one_tap_cloud_send))
                }
                if (cloudStatus.isNotBlank()) {
                    Text(
                        cloudStatus,
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                cloudError?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
                for (apk in cloudApks) {
                    Text(
                        "• ${apk.substringAfterLast('/')}",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    // The project offers several build variants: ask which one, then run the chain again with it.
    val variants = result?.variants.orEmpty()
    if (phase == OneTapPhase.Idle && variants.isNotEmpty()) {
        Text(
            stringResource(Res.string.one_tap_variant_title),
            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            stringResource(Res.string.one_tap_variant_hint),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline,
        )
        for (variant in variants) {
            Button(onClick = {
                val path = pickedPath ?: return@Button
                if (folderBuild) startFolderBuild(path, releaseBuild, bundleBuild, variant = variant.id)
                else startBuild(path, pickedRelativePath, releaseBuild, bundleBuild, variant = variant.id)
            }, modifier = Modifier.fillMaxWidth()) {
                Text(variant.label)
            }
        }
        OutlinedButton(onClick = { result = null }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(Res.string.cancel))
        }
    }

    // A zip holding several projects: ask which one, then run the chain again with that choice.
    val choices = result?.choices.orEmpty()
    ArchiveProjectDialog(
        projects = choices.ifEmpty { null },
        onPick = { chosen ->
            val archive = pickedPath ?: return@ArchiveProjectDialog
            result = null
            startBuild(archive, chosen.relativePath, releaseBuild, bundleBuild)
        },
        onDismiss = {
            result = null
            scope.launch { backend.projects.discardProjectArchive() }
        },
    )
}

@Composable
private fun CloudBuildSection(
    backend: IdeBackend,
    fileActions: FileActions,
    projectRootPath: String,
    release: Boolean,
    bundle: Boolean,
    recommended: Boolean,
) {
    val scope = rememberCoroutineScope()
    val progress by backend.projects.cloudBuildProgress.collectAsState()
    var outcome by remember(projectRootPath) { mutableStateOf<UiCloudBuild?>(null) }
    var showCloudLog by remember(projectRootPath) { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(Res.string.cloud_build_title),
            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            stringResource(if (recommended) Res.string.cloud_build_recommended else Res.string.cloud_build_hint),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (progress.running) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(20.dp))
                Text(progress.step, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            }
            OutlinedButton(onClick = { scope.launch { backend.projects.cancelCloudBuild() } }) {
                Text(stringResource(Res.string.cloud_build_stop))
            }
        } else {
            Button(onClick = {
                outcome = null
                scope.launch { outcome = backend.projects.cloudBuild(projectRootPath, release, bundle) }
            }) { Text(stringResource(Res.string.cloud_build_start)) }
        }
        outcome?.let { o ->
            Text(
                o.message,
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                color = if (o.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
            for (path in o.outputs) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        path.substringAfterLast('/'), Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (fileActions.canInstallApk && path.endsWith(".apk", ignoreCase = true)) {
                        TextButton(onClick = { fileActions.installApk(path) }) { Text(stringResource(Res.string.cloud_build_install)) }
                    }
                    TextButton(onClick = { fileActions.share(path) }) { Text(stringResource(Res.string.one_tap_share)) }
                }
            }
            if (o.runUrl.isNotBlank()) {
                TextButton(onClick = {
                    if (fileActions.canOpenUrl) fileActions.openUrl(o.runUrl) else runCatching { uriHandler.openUri(o.runUrl) }
                }) {
                    Text(stringResource(Res.string.cloud_build_open_run))
                }
            }
            if (o.logTail.isNotEmpty()) {
                TextButton(onClick = { showCloudLog = !showCloudLog }) {
                    Text(stringResource(if (showCloudLog) Res.string.one_tap_hide_log else Res.string.one_tap_show_log))
                }
                if (showCloudLog) {
                    SelectionContainer {
                        Column(Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                            for (line in o.logTail) {
                                Text(
                                    line, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The pre-flight checklist: blocking problems in red, warnings and notes as plain bullets. */
@Composable
private fun PreflightChecklist(issues: List<UiPreflightIssue>) {
    Text(
        stringResource(Res.string.preflight_title),
        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
    )
    for (issue in issues) {
        Text(
            (if (issue.blocking) "✕ " else "• ") + issue.message,
            style = MaterialTheme.typography.bodyMedium,
            color = if (issue.blocking) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun StepRow(label: String, done: Boolean, active: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            when {
                done -> "✓"
                active -> "…"
                else -> "•"
            },
            style = MaterialTheme.typography.bodyLarge,
            color = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            color = if (done || active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
        )
    }
}

/** `owner/name` from a GitHub remote URL, in either form Git accepts, or null. */
private fun parseGitHubSlug(url: String): String? {
    val trimmed = url.trim().removeSuffix("/").removeSuffix(".git")
    val tail = when {
        "://" in trimmed -> trimmed.substringAfter("://").substringAfter('/')
        ':' in trimmed -> trimmed.substringAfter(':')
        else -> return null
    }
    val parts = tail.split('/').filter { it.isNotBlank() }
    if (parts.size < 2) return null
    return "${parts[parts.size - 2]}/${parts[parts.size - 1]}"
}
