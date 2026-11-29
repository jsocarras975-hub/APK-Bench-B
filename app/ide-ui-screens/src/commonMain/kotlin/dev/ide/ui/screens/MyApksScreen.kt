package dev.ide.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ide.ui.backend.FileActions
import dev.ide.ui.backend.IdeBackend
import dev.ide.ui.backend.UiBuiltApk
import dev.ide.ui.components.IconButtonCa
import dev.ide.ui.dialog.AlertDialog
import dev.ide.ui.generated.resources.Res
import dev.ide.ui.generated.resources.home_cancel
import dev.ide.ui.generated.resources.my_apks_delete
import dev.ide.ui.generated.resources.my_apks_delete_action
import dev.ide.ui.generated.resources.my_apks_delete_body
import dev.ide.ui.generated.resources.my_apks_delete_title
import dev.ide.ui.generated.resources.my_apks_empty
import dev.ide.ui.generated.resources.my_apks_inspect
import dev.ide.ui.generated.resources.my_apks_inspect_file
import dev.ide.ui.generated.resources.my_apks_reinstall
import dev.ide.ui.generated.resources.my_apks_share
import dev.ide.ui.generated.resources.my_apks_subtitle
import dev.ide.ui.generated.resources.my_apks_title
import dev.ide.ui.icons.CaIcons
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/**
 * "My APKs": the APKs one-tap builds have produced, recorded when a build succeeded (project name,
 * version from the APK itself, build date, file path). Each entry can be reinstalled through the app's
 * existing installer, shared through its existing share flow, inspected, or deleted — deleting removes
 * the built file too, and asks first, because a built APK is a build output that can be rebuilt.
 *
 * The list lives in the app's existing preferences (one key, one line per entry); entries whose file is
 * gone are dropped when read, so the list never points at a file that no longer exists.
 */
@Composable
fun MyApksScreen(
    backend: IdeBackend,
    fileActions: FileActions,
    onBack: () -> Unit,
    onInspect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var apks by remember { mutableStateOf<List<UiBuiltApk>>(emptyList()) }
    var confirmDelete by remember { mutableStateOf<UiBuiltApk?>(null) }

    fun refresh() {
        scope.launch { apks = backend.projects.builtApks() }
    }
    LaunchedEffect(Unit) { refresh() }

    Column(
        modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButtonCa(CaIcons.arrowLeft, stringResource(Res.string.my_apks_title), onBack)
            Text(
                stringResource(Res.string.my_apks_title),
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
        }
        Text(
            stringResource(Res.string.my_apks_subtitle),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(
            onClick = {
                fileActions.pickFile(listOf("apk")) { path ->
                    if (!path.isNullOrBlank()) onInspect(path)
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(Res.string.my_apks_inspect_file))
        }
        if (apks.isEmpty()) {
            Text(
                stringResource(Res.string.my_apks_empty),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        for (apk in apks) {
            Text(
                apk.projectName + (apk.versionName.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                apk.dateText + " · " + formatBytes(apk.sizeBytes),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { fileActions.installApk(apk.path) }) {
                    Text(stringResource(Res.string.my_apks_reinstall))
                }
                OutlinedButton(onClick = { onInspect(apk.path) }) {
                    Text(stringResource(Res.string.my_apks_inspect))
                }
                OutlinedButton(onClick = { fileActions.share(apk.path) }) {
                    Text(stringResource(Res.string.my_apks_share))
                }
                TextButton(onClick = { confirmDelete = apk }) {
                    Text(stringResource(Res.string.my_apks_delete), color = MaterialTheme.colorScheme.error)
                }
            }
            Spacer(Modifier.size(4.dp))
        }
    }

    // Deleting removes the built file from disk, so it asks. The project's name is in the question
    // rather than a generic "this APK", because the wrong one is the mistake worth preventing.
    confirmDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(stringResource(Res.string.my_apks_delete_title, target.projectName)) },
            text = { Text(stringResource(Res.string.my_apks_delete_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = null
                        scope.launch {
                            backend.projects.removeBuiltApk(target.path)
                            refresh()
                        }
                    },
                ) {
                    Text(stringResource(Res.string.my_apks_delete_action), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) {
                    Text(stringResource(Res.string.home_cancel))
                }
            },
        )
    }
}

/** A byte count in the size a person reads ("12.3 MB", "840 KB"). */
fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${(bytes / 1024.0 * 10).roundToInt() / 10.0} KB"
    else -> "${(bytes / (1024.0 * 1024.0) * 10).roundToInt() / 10.0} MB"
}
