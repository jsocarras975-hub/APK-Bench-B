package dev.ide.ui.screens

import dev.ide.ui.distinctKeys
import androidx.compose.material3.TextButton
import dev.ide.ui.itemsKeyed
import dev.ide.ui.theme.Ide
import androidx.compose.material3.MaterialTheme
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ide.ui.backend.FileActions
import dev.ide.ui.backend.IdeBackend
import dev.ide.ui.backend.UiAutoDisabledInspection
import dev.ide.ui.backend.UiAppUpdateCheck
import dev.ide.ui.backend.UiEncryptedBackupResult
import dev.ide.ui.backend.UiEncryptedRestoreResult
import dev.ide.ui.backend.UiInspection
import dev.ide.ui.backend.UiSettingControl
import dev.ide.ui.backend.UiSettingsPage
import dev.ide.ui.backend.UiSeverity
import dev.ide.ui.dialog.AlertDialog
import dev.ide.ui.components.ExpressiveScaffold
import dev.ide.ui.components.AdvancedGroup
import dev.ide.ui.components.CaSwitch
import dev.ide.ui.components.GlassMaterial
import dev.ide.ui.components.GlassSurface
import dev.ide.ui.components.IconButtonCa
import dev.ide.ui.components.SettingsActionRow
import dev.ide.ui.components.SettingsCard
import dev.ide.ui.components.SettingsCategoryItem
import dev.ide.ui.components.SettingsChoiceRow
import dev.ide.ui.components.SettingsColorRow
import dev.ide.ui.components.SettingsSliderRow
import dev.ide.ui.components.SettingsShortcutRow
import dev.ide.ui.ext.displayShortcut
import dev.ide.ui.components.SettingsTextRow
import dev.ide.ui.components.SettingsToggleRow
import dev.ide.ui.generated.resources.Res
import dev.ide.ui.generated.resources.back
import dev.ide.ui.generated.resources.build_notif_enabled
import dev.ide.ui.generated.resources.close
import dev.ide.ui.generated.resources.home_cancel
import dev.ide.ui.generated.resources.settings_all_settings
import dev.ide.ui.generated.resources.settings_backup_encrypted_title
import dev.ide.ui.generated.resources.settings_update_available
import dev.ide.ui.generated.resources.settings_update_checking
import dev.ide.ui.generated.resources.settings_update_download
import dev.ide.ui.generated.resources.settings_update_downloading
import dev.ide.ui.generated.resources.settings_update_latest
import dev.ide.ui.generated.resources.settings_update_none
import dev.ide.ui.generated.resources.settings_update_title
import dev.ide.ui.generated.resources.settings_backup_keystore_note
import dev.ide.ui.generated.resources.settings_backup_need_passphrase
import dev.ide.ui.generated.resources.settings_backup_passphrase
import dev.ide.ui.generated.resources.settings_backup_passphrase_confirm
import dev.ide.ui.generated.resources.settings_backup_passphrase_mismatch
import dev.ide.ui.generated.resources.settings_backup_ready
import dev.ide.ui.generated.resources.settings_backup_share
import dev.ide.ui.generated.resources.settings_restore_done_title
import dev.ide.ui.generated.resources.settings_restore_passphrase
import dev.ide.ui.generated.resources.settings_restore_pick_unavailable
import dev.ide.ui.generated.resources.settings_restore_title
import dev.ide.ui.generated.resources.insp_row_off_slow
import dev.ide.ui.generated.resources.insp_row_off_failing
import dev.ide.ui.generated.resources.insp_turn_back_on
import dev.ide.ui.generated.resources.settings_inspections_for_language
import dev.ide.ui.generated.resources.settings_no_settings_available
import dev.ide.ui.generated.resources.settings_title
import dev.ide.ui.generated.resources.set_sev_error
import dev.ide.ui.generated.resources.set_sev_hint
import dev.ide.ui.generated.resources.set_sev_info
import dev.ide.ui.generated.resources.set_sev_warning
import dev.ide.ui.icons.CaIcons
import dev.ide.ui.platform.PlatformBackHandler
import dev.ide.ui.platform.rememberNotificationPermissionController
import dev.ide.ui.theme.Ca
import dev.ide.ui.theme.Motion
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

private val WIDE_BREAKPOINT = 720.dp

/** Keys the screen handles with a UI flow rather than [IdeBackend.invokeSettingAction] (built-in Privacy). */
private const val ACTION_VIEW_LOGS = "viewLogs"

/** The AI page's "manage providers" button; the agent plugin's screen at [dev.ide.ui.backend.AgentService.SCREEN_PROVIDERS]. */
private const val ACTION_AI_PROVIDERS = "openProviders"
private const val ACTION_BACKUP = "backup"
/** "Backup & restore" page actions: one encrypted backup file, locked with a passphrase. */
private const val ACTION_BACKUP_ENCRYPTED = "backupEncrypted"
private const val ACTION_RESTORE_ENCRYPTED = "restoreEncrypted"
/** "App updates" page action: check the repo's releases for a newer APK Bench-B. */
private const val ACTION_CHECK_UPDATE = "checkUpdate"
/** Build Runtime page action: re-request the runtime notification permission (mirrors
 *  `BuiltInSettingsPages.BUILD_NOTIFICATIONS`). Needs the platform permission launcher, so it's handled here. */
private const val ACTION_BUILD_NOTIFICATIONS = "buildNotifications"
/**
 * The Settings screen. Pages come from [IdeBackend.settingsPages] — built-in categories plus any a plugin
 * contributes — and every control is rendered generically from its descriptor, so a plugin's preferences
 * appear with no change here. Wide layouts get a category sidebar + content pane; narrow (phone) layouts
 * drill in from a category list. Talks only to [IdeBackend].
 *
 * Appearance/editor changes are applied live by the host re-reading [IdeBackend.settings] on [onSettingsChanged].
 */
/** Which settings pages a [SettingsScreen] shows. The page model is scope-tagged ("app" vs "project"): with no
 *  project open the screen shows only the [Global] (app) pages; with a project open it shows [All], merging the
 *  project-scoped pages in. */
enum class SettingsView { All, Global }

@Composable
fun SettingsScreen(
    backend: IdeBackend,
    onBack: () -> Unit,
    onSettingsChanged: () -> Unit,
    onOpenLogs: () -> Unit,
    view: SettingsView = SettingsView.All,
    title: String = stringResource(Res.string.settings_title),
    codeFont: FontFamily = FontFamily.Monospace,
    fileActions: FileActions = FileActions.None,
    /** Show only this page, titled with its name: the Settings hub lists the pages itself, so a page opened
     *  from it must not repeat that list. Null shows every page with its own category navigation. */
    pageId: String? = null,
) {
    val state = rememberSettingsScreenState(backend)
    val scope = rememberCoroutineScope()
    // The app-update check result, or null when no check has run (or its dialog is closed).
    var updateCheck by remember { mutableStateOf<UiAppUpdateCheck?>(null) }
    var updateDownloading by remember { mutableStateOf(false) }
    val pages = remember(view, state.structuralRefresh) {
        backend.settings.settingsPages().filter {
            when (view) {
                SettingsView.All -> true
                SettingsView.Global -> it.scope == "app"
            }
        }
    }
    // Seed the value mirror from the descriptors on first composition (later writes are the source of truth).
    remember(state) {
        state.seed(buildMap { pages.forEach { page -> page.controls.forEach { c -> encodeValue(c)?.let { put("${page.id}.${c.key}", it) } } } })
    }
    // The build-notification permission re-request (Build Runtime page); the launcher lives in composition.
    val notifController = rememberNotificationPermissionController()
    val openPluginScreen = dev.ide.ui.LocalPluginNavigator.current

    // The encrypted backup dialogs (Backup & restore page): passphrase entry, then the result.
    var backupPassphraseDialog by remember { mutableStateOf(false) }
    var restorePassphraseDialog by remember { mutableStateOf(false) }
    var restorePath by remember { mutableStateOf<String?>(null) }
    var backupResult by remember { mutableStateOf<UiEncryptedBackupResult?>(null) }
    var restoreResult by remember { mutableStateOf<UiEncryptedRestoreResult?>(null) }
    val restorePickUnavailable = stringResource(Res.string.settings_restore_pick_unavailable)
    val updateChecking = stringResource(Res.string.settings_update_checking)

    val onSet: (String, String, String) -> Unit = { pageId, key, encoded ->
        state.set(pageId, key, encoded, onSettingsChanged)
    }
    val onAction: (String, UiSettingControl.Action) -> Unit = { pageId, action ->
        when (action.key) {
            ACTION_VIEW_LOGS -> onOpenLogs()
            ACTION_AI_PROVIDERS -> openPluginScreen(dev.ide.ui.backend.AgentService.SCREEN_PROVIDERS)
            ACTION_BACKUP -> state.backupProjects(fileActions::share)
            ACTION_BACKUP_ENCRYPTED -> backupPassphraseDialog = true
            ACTION_RESTORE_ENCRYPTED -> {
                if (!fileActions.canPickFile) {
                    state.show(SettingsToast.Message(restorePickUnavailable))
                } else {
                    fileActions.pickFile(listOf("benchb")) { picked ->
                        if (picked != null) {
                            restorePath = picked
                            restorePassphraseDialog = true
                        }
                    }
                }
            }
            ACTION_CHECK_UPDATE -> {
                // Check-only until the user taps Download & install in the result dialog: nothing is
                // downloaded by checking.
                state.show(SettingsToast.Message(updateChecking))
                scope.launch {
                    updateCheck = backend.vcs.checkAppUpdate()
                }
            }
            // Re-request the notification permission; if the OS won't re-prompt (permanently denied), route to
            // the app's notification settings so the user can still enable it. Isolated builds resume on the
            // next project open (same as toggling "Build in a separate process" — see BuildNotificationGate).
            ACTION_BUILD_NOTIFICATIONS -> notifController.request { granted ->
                if (granted) state.show(SettingsToast.NotificationsEnabled) else notifController.openSettings()
            }
            else -> state.invokeAction(pageId, action)
        }
    }

    val single = pageId?.let { id -> pages.firstOrNull { it.id == id } }
    ExpressiveScaffold(title = single?.let { localizedPageTitle(it) } ?: title, onBack = onBack) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding)) {
            if (single != null) {
                PageContent(backend, single, state.values, codeFont, onSet, onAction, state::onStructuralChange)
            } else if (pages.isEmpty() || pageId != null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(stringResource(Res.string.settings_no_settings_available), color = MaterialTheme.colorScheme.outline, style = MaterialTheme.typography.bodyLarge)
                }
            } else {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    if (maxWidth >= WIDE_BREAKPOINT) {
                        WideLayout(backend, pages, state.values, codeFont, onSet, onAction, state::onStructuralChange)
                    } else {
                        NarrowLayout(backend, pages, state.values, codeFont, onSet, onAction, state::onStructuralChange)
                    }
                }
            }
            val toastText = when (val t = state.toast) {
                null -> null
                is SettingsToast.Message -> t.text
                SettingsToast.BackupReady -> stringResource(Res.string.settings_backup_ready)
                SettingsToast.NotificationsEnabled -> stringResource(Res.string.build_notif_enabled)
            }
            ToastBar(toastText, Modifier.align(Alignment.BottomCenter))
            if (backupPassphraseDialog) {
                EncryptedBackupPassphraseDialog(
                    onDismiss = { backupPassphraseDialog = false },
                    onConfirm = { passphrase ->
                        backupPassphraseDialog = false
                        state.backupEncrypted(passphrase) { backupResult = it }
                    },
                )
            }
            val pendingRestorePath = restorePath
            if (restorePassphraseDialog && pendingRestorePath != null) {
                EncryptedRestorePassphraseDialog(
                    onDismiss = { restorePassphraseDialog = false },
                    onConfirm = { passphrase ->
                        restorePassphraseDialog = false
                        state.restoreEncrypted(pendingRestorePath, passphrase) { restoreResult = it }
                    },
                )
            }
            backupResult?.let { result ->
                EncryptedBackupResultDialog(
                    result = result,
                    onShare = { fileActions.share(result.path) },
                    onDismiss = { backupResult = null },
                )
            }
            restoreResult?.let { result ->
                EncryptedRestoreResultDialog(result = result, onDismiss = { restoreResult = null })
            }
            updateCheck?.let { check ->
                AppUpdateDialog(
                    check = check,
                    downloading = updateDownloading,
                    onDownload = {
                        val url = check.apkUrl ?: return@AppUpdateDialog
                        val name = check.apkName ?: "apk-bench-b.apk"
                        updateDownloading = true
                        scope.launch {
                            val path = backend.vcs.downloadAppUpdate(url, name)
                            updateDownloading = false
                            if (path != null) {
                                updateCheck = null
                                fileActions.installApk(path)
                            } else {
                                updateCheck = check.copy(error = "The download failed — check the connection and try again.")
                            }
                        }
                    },
                    onDismiss = { updateCheck = null },
                )
            }
        }
    }
}

// ---- encrypted backup dialogs (Backup & restore page) ------------------------------------------

@Composable
private fun EncryptedBackupPassphraseDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var passphrase by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val needPassphrase = stringResource(Res.string.settings_backup_need_passphrase)
    val mismatch = stringResource(Res.string.settings_backup_passphrase_mismatch)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.settings_backup_encrypted_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(Res.string.settings_backup_keystore_note),
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it; error = null },
                    label = { Text(stringResource(Res.string.settings_backup_passphrase)) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = confirm,
                    onValueChange = { confirm = it; error = null },
                    label = { Text(stringResource(Res.string.settings_backup_passphrase_confirm)) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    passphrase.isBlank() -> error = needPassphrase
                    passphrase != confirm -> error = mismatch
                    else -> onConfirm(passphrase)
                }
            }) { Text(stringResource(Res.string.settings_backup_encrypted_title)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.home_cancel)) }
        },
    )
}

@Composable
private fun EncryptedRestorePassphraseDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var passphrase by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val needPassphrase = stringResource(Res.string.settings_backup_need_passphrase)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.settings_restore_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it; error = null },
                    label = { Text(stringResource(Res.string.settings_restore_passphrase)) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (passphrase.isBlank()) error = needPassphrase else onConfirm(passphrase)
            }) { Text(stringResource(Res.string.settings_restore_title)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.home_cancel)) }
        },
    )
}

/** "1 project" / "3 projects" — the result dialogs read as sentences, not tables. */
private fun counted(n: Int, one: String, many: String): String = if (n == 1) "1 $one" else "$n $many"

@Composable
private fun EncryptedBackupResultDialog(
    result: UiEncryptedBackupResult,
    onShare: () -> Unit,
    onDismiss: () -> Unit,
) {
    val error = result.error
    val body = if (error != null) {
        error
    } else {
        buildString {
            append("Backed up ")
            append(counted(result.projects, "project", "projects"))
            append(", ")
            append(counted(result.apks, "built APK", "built APKs"))
            append(", ")
            append(counted(result.keystores, "signing key", "signing keys"))
            append(" and ")
            append(counted(result.settingsKeys, "setting", "settings"))
            append(".")
            if (result.skipped.isNotEmpty()) {
                append("\n\nLeft out:\n")
                result.skipped.forEach { append("• $it\n") }
            }
            append("\nShare the file to save it somewhere safe — and don’t lose the passphrase. There is no way to open the backup without it.")
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.settings_backup_encrypted_title)) },
        text = { Text(body, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            if (result.error == null && result.path.isNotEmpty()) {
                TextButton(onClick = onShare) { Text(stringResource(Res.string.settings_backup_share)) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.close)) }
        },
    )
}

/** The app-update check result: what the newest release is, and Download & install when it is newer. */
@Composable
private fun AppUpdateDialog(
    check: UiAppUpdateCheck,
    downloading: Boolean,
    onDownload: () -> Unit,
    onDismiss: () -> Unit,
) {
    // Capture the cross-module nullable fields into locals: smart casts on public API properties
    // from another module do not hold, so reading them twice would not compile.
    val error = check.error
    val tag = check.latestTag
    val apkUrl = check.apkUrl
    val body = when {
        error != null -> error
        tag == null -> stringResource(Res.string.settings_update_none)
        !check.isNewer -> stringResource(Res.string.settings_update_latest, tag)
        else -> stringResource(Res.string.settings_update_available, tag)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.settings_update_title)) },
        text = { Text(body, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            if (check.isNewer && apkUrl != null) {
                TextButton(onClick = onDownload, enabled = !downloading) {
                    Text(stringResource(if (downloading) Res.string.settings_update_downloading else Res.string.settings_update_download))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.close)) }
        },
    )
}

@Composable
private fun EncryptedRestoreResultDialog(result: UiEncryptedRestoreResult, onDismiss: () -> Unit) {
    val error = result.error
    val body = if (error != null) {
        error
    } else {
        buildString {
            if (result.projects.isNotEmpty()) {
                append("Restored ${counted(result.projects.size, "project", "projects")}: ${result.projects.joinToString(", ")}.\n")
            } else {
                append("No projects needed restoring.\n")
            }
            if (result.skippedProjects.isNotEmpty()) {
                append("Already here, left untouched: ${result.skippedProjects.joinToString(", ")}.\n")
            }
            append("Built APKs restored: ${result.apks}.\n")
            append("Signing keys restored: ${result.keystores}.\n")
            if (result.skippedKeystores.isNotEmpty()) {
                append("Signing keys already here, left untouched: ${result.skippedKeystores.joinToString(", ")}.\n")
            }
            append("Settings restored: ${result.settingsKeys} keys.")
            if (result.skipped.isNotEmpty()) {
                append("\n\nAlso skipped:\n")
                result.skipped.forEach { append("• $it\n") }
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.settings_restore_done_title)) },
        text = { Text(body, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.close)) }
        },
    )
}

// ---- layouts -------------------------------------------------------------------------------------

@Composable
private fun WideLayout(
    backend: IdeBackend,
    pages: List<UiSettingsPage>,
    values: MutableMap<String, String>,
    codeFont: FontFamily,
    onSet: (String, String, String) -> Unit,
    onAction: (String, UiSettingControl.Action) -> Unit,
    onStructuralChange: () -> Unit,
) {
    var selectedId by remember { mutableStateOf(pages.first().id) }
    val selected = pages.firstOrNull { it.id == selectedId } ?: pages.first()
    Row(Modifier.fillMaxSize()) {
        // Sidebar
        Column(
            Modifier.width(248.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surface.copy(alpha = 0.4f))
                .verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            pages.forEach { page ->
                SettingsCategoryItem(localizedPageTitle(page), settingsPageIcon(page.iconId), page.id == selectedId, showChevron = false) { selectedId = page.id }
            }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
        // Content
        Crossfade(targetState = selected.id, animationSpec = tween(Motion.FAST), label = "settingsPane", modifier = Modifier.weight(1f).fillMaxHeight()) { id ->
            val page = pages.firstOrNull { it.id == id } ?: return@Crossfade
            PageContent(backend, page, values, codeFont, onSet, onAction, onStructuralChange)
        }
    }
}

@Composable
private fun NarrowLayout(
    backend: IdeBackend,
    pages: List<UiSettingsPage>,
    values: MutableMap<String, String>,
    codeFont: FontFamily,
    onSet: (String, String, String) -> Unit,
    onAction: (String, UiSettingControl.Action) -> Unit,
    onStructuralChange: () -> Unit,
) {
    var openId by remember { mutableStateOf<String?>(null) }
    val open = openId?.let { id -> pages.firstOrNull { it.id == id } }
    // System back leaves an open page for the category list before it closes Settings.
    PlatformBackHandler(enabled = open != null) { openId = null }
    if (open == null) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsKeyed(pages, key = { it.id }) { page ->
                SettingsCategoryItem(localizedPageTitle(page), settingsPageIcon(page.iconId), selected = false, showChevron = true) { openId = page.id }
            }
        }
    } else {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButtonCa(CaIcons.arrowLeft, stringResource(Res.string.settings_all_settings), { openId = null })
                Text(localizedPageTitle(open), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            PageContent(backend, open, values, codeFont, onSet, onAction, onStructuralChange, Modifier.weight(1f))
        }
    }
}

// ---- one page ------------------------------------------------------------------------------------

@Composable
private fun PageContent(
    backend: IdeBackend,
    page: UiSettingsPage,
    values: MutableMap<String, String>,
    codeFont: FontFamily,
    onSet: (String, String, String) -> Unit,
    onAction: (String, UiSettingControl.Action) -> Unit,
    onStructuralChange: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // A page of shortcuts is a keymap: a searchable list of commands, not a form. It may carry switches too
    // (double-Shift search), which the keymap draws above the list; any other control makes it a form.
    if (page.controls.any { it is UiSettingControl.Shortcut } &&
        page.controls.all { it is UiSettingControl.Shortcut || it is UiSettingControl.Toggle }
    ) {
        KeymapPageContent(page, values, onSet, onStructuralChange, modifier)
        return
    }
    val regular = page.controls.filter { !it.advanced }
    val advanced = page.controls.filter { it.advanced }
    // Regular controls grouped by their optional sub-heading (null group first, in declaration order).
    val groups = regular.groupBy { it.group }.toList()

    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { distinctKeys {
        groups.forEach { (groupTitle, controls) ->
            item(groupTitle ?: "_") {
                SettingsCard(localizedGroup(groupTitle)) {
                    controls.forEach { c -> ControlRow(page.id, c, values, codeFont, onSet, onAction, onStructuralChange) }
                    if (advanced.isNotEmpty() && groupTitle == groups.first().first) {
                        AdvancedGroup { advanced.forEach { c -> ControlRow(page.id, c, values, codeFont, onSet, onAction, onStructuralChange) } }
                    }
                }
            }
        }
        // A page with ONLY advanced controls still surfaces them.
        if (regular.isEmpty() && advanced.isNotEmpty()) {
            item("advancedOnly") { SettingsCard(null) { AdvancedGroup { advanced.forEach { c -> ControlRow(page.id, c, values, codeFont, onSet, onAction, onStructuralChange) } } } }
        }
        if (page.inspectionsSection) {
            item("inspections") { InspectionsCard(backend) }
        }
    } }
}

@Composable
private fun ControlRow(
    pageId: String,
    c: UiSettingControl,
    values: MutableMap<String, String>,
    codeFont: FontFamily,
    onSet: (String, String, String) -> Unit,
    onAction: (String, UiSettingControl.Action) -> Unit,
    onStructuralChange: () -> Unit,
) {
    val stored = values["$pageId.${c.key}"]
    // Localize the built-in labels/descriptions (override where a resource exists; backend string otherwise).
    val title = localizedControlTitle(pageId, c)
    val description = localizedControlDescription(pageId, c)
    when (c) {
        // Toggle/Choice can change which controls a page shows (e.g. R8 mode hides the heap slider), so they
        // also trigger a page re-fetch; Slider/Text don't (avoids a re-fetch on every slider step).
        is UiSettingControl.Toggle -> SettingsToggleRow(title, description, stored?.toBooleanStrictOrNull() ?: c.value) {
            onSet(pageId, c.key, it.toString()); onStructuralChange()
        }
        // A drag only moves the mirror; the value is saved (and the app re-reads its settings) once, on release.
        is UiSettingControl.Slider -> SettingsSliderRow(
            title, description, stored?.toIntOrNull() ?: c.value, c.min, c.max, c.step, localizedUnit(c.unit),
            onChangeFinished = { values["$pageId.${c.key}"]?.let { onSet(pageId, c.key, it) } },
        ) {
            values["$pageId.${c.key}"] = it.toString()
        }
        is UiSettingControl.Choice -> SettingsChoiceRow(title, description, stored ?: c.value, c.options.map { it.value to localizedOptionLabel(pageId, c.key, it) }) {
            onSet(pageId, c.key, it); onStructuralChange()
        }
        is UiSettingControl.Text -> SettingsTextRow(title, description, stored ?: c.value, c.placeholder, codeFont) {
            onSet(pageId, c.key, it)
        }
        is UiSettingControl.Action -> SettingsActionRow(title, description, localizedActionButton(pageId, c), c.destructive) { onAction(pageId, c) }
        is UiSettingControl.Color -> SettingsColorRow(title, description, stored?.toLongOrNull() ?: c.value) {
            onSet(pageId, c.key, it.toString()); onStructuralChange()
        }
        is UiSettingControl.Shortcut -> {
            // A STORED blank is a shortcut the user cleared, so `stored` is used as-is rather than falling
            // back to the value when it is empty; the value already carries the default for an unset key.
            val current = stored ?: c.value
            SettingsShortcutRow(
                title = title,
                description = description,
                display = if (current.isEmpty()) "" else displayShortcut(current),
                isDefault = current == c.defaultValue,
                onRecord = { spec -> onSet(pageId, c.key, spec); onStructuralChange() },
                onReset = { onSet(pageId, c.key, c.defaultValue); onStructuralChange() },
            )
        }
    }
}

// ---- inspections list ----------------------------------------------------------------------------

@Composable
private fun InspectionsCard(backend: IdeBackend) {
    var inspections by remember { mutableStateOf(backend.settings.inspections()) }
    val autoOff by backend.settings.autoDisabledInspections.collectAsState()
    if (inspections.isEmpty()) return
    val byLang = inspections.groupBy { it.language }.toList().sortedBy { it.first }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        byLang.forEach { (lang, list) ->
            SettingsCard(stringResource(Res.string.settings_inspections_for_language, lang)) {
                list.forEach { insp ->
                    InspectionRow(
                        insp,
                        autoOff = autoOff.firstOrNull { it.id == insp.id },
                        onTurnBackOn = { backend.settings.reenableInspection(insp.id) },
                    ) { enabled, severity ->
                        backend.settings.setInspection(insp.id, enabled, severity)
                        inspections = backend.settings.inspections()
                    }
                }
            }
        }
    }
}

@Composable
private fun InspectionRow(
    insp: UiInspection,
    /** Set when CodeAssist switched this (installed plugin's) inspection off for the session. Its switch still
     *  reads on, since the user never turned it off, so the row says why it is not running. */
    autoOff: UiAutoDisabledInspection?,
    onTurnBackOn: () -> Unit,
    onChange: (Boolean, UiSeverity) -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(insp.displayName, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(insp.tier, color = MaterialTheme.colorScheme.outline, style = MaterialTheme.typography.labelSmall)
            }
            CaSwitch(insp.enabled) { onChange(it, insp.severity) }
        }
        if (autoOff != null && insp.enabled) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (autoOff.slow) stringResource(Res.string.insp_row_off_slow, autoOff.tookMs, autoOff.budgetMs)
                    else stringResource(Res.string.insp_row_off_failing),
                    color = Ide.colors.warning,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onTurnBackOn) { Text(stringResource(Res.string.insp_turn_back_on)) }
            }
        }
        if (insp.enabled) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                UiSeverity.entries.forEach { sev ->
                    SeverityChip(sev, sev == insp.severity) { onChange(true, sev) }
                }
            }
        }
    }
}

@Composable
private fun SeverityChip(severity: UiSeverity, selected: Boolean, onClick: () -> Unit) {
    val color = when (severity) {
        UiSeverity.Error -> MaterialTheme.colorScheme.error
        UiSeverity.Warning -> Ide.colors.warning
        UiSeverity.Info -> Ide.colors.info
        UiSeverity.Hint -> MaterialTheme.colorScheme.outline
    }
    val label = when (severity) {
        UiSeverity.Error -> stringResource(Res.string.set_sev_error)
        UiSeverity.Warning -> stringResource(Res.string.set_sev_warning)
        UiSeverity.Info -> stringResource(Res.string.set_sev_info)
        UiSeverity.Hint -> stringResource(Res.string.set_sev_hint)
    }
    Box(
        Modifier.background(if (selected) color.copy(alpha = 0.20f) else MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(Ca.radius.pill))
            .clickable(remember { MutableInteractionSource() }, null, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp),
    ) {
        Text(label, color = if (selected) color else MaterialTheme.colorScheme.outline, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium)
    }
}

// ---- chrome --------------------------------------------------------------------------------------

@Composable
private fun SettingsHeader(onBack: () -> Unit, title: String) {
    GlassSurface(Modifier.fillMaxWidth(), GlassMaterial.Regular) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButtonCa(CaIcons.arrowLeft, stringResource(Res.string.back), onBack)
            Icon(CaIcons.gear, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Text(title, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun ToastBar(toast: String?, modifier: Modifier) {
    if (toast == null) return
    Box(modifier.fillMaxWidth().padding(bottom = 28.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier.background(Ide.colors.glassThick, RoundedCornerShape(Ca.radius.pill))
                .padding(horizontal = 16.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(CaIcons.check, null, Modifier.size(16.dp), tint = Ide.colors.run)
            Text(toast, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        }
    }
}

// ---- helpers -------------------------------------------------------------------------------------

/** The encoded current value of a control for the local mirror (null for value-less actions). */
private fun encodeValue(c: UiSettingControl): String? = when (c) {
    is UiSettingControl.Toggle -> c.value.toString()
    is UiSettingControl.Slider -> c.value.toString()
    is UiSettingControl.Choice -> c.value
    is UiSettingControl.Text -> c.value
    is UiSettingControl.Action -> null
    is UiSettingControl.Color -> c.value.toString()
    is UiSettingControl.Shortcut -> c.value
}

/** Map a page's icon id (resolved generically, so plugin icons work too) to a glyph; gear is the fallback. */
internal fun settingsPageIcon(iconId: String): ImageVector = when (iconId) {
    "moon" -> CaIcons.moon
    "keyboard" -> CaIcons.command
    "git" -> CaIcons.gitBranch
    "eye" -> CaIcons.eye
    "code" -> CaIcons.code
    "sparkle" -> CaIcons.sparkle
    "lightbulb" -> CaIcons.lightbulb
    "hammer" -> CaIcons.hammer
    "info" -> CaIcons.info
    "pkg" -> CaIcons.pkg
    "layers" -> CaIcons.layers
    "braces" -> CaIcons.braces
    "terminal" -> CaIcons.terminal
    "image" -> CaIcons.image
    "box" -> CaIcons.box
    else -> CaIcons.gear
}
