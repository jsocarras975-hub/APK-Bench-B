package dev.ide.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ide.ui.backend.IdeBackend
import dev.ide.ui.backend.UiApkInfo
import dev.ide.ui.components.CircularProgressIndicator
import dev.ide.ui.components.IconButtonCa
import dev.ide.ui.generated.resources.Res
import dev.ide.ui.generated.resources.inspector_dex_count
import dev.ide.ui.generated.resources.inspector_kotlin_modules
import dev.ide.ui.generated.resources.inspector_libraries_title
import dev.ide.ui.generated.resources.inspector_no_libraries
import dev.ide.ui.generated.resources.inspector_no_permissions
import dev.ide.ui.generated.resources.inspector_package
import dev.ide.ui.generated.resources.inspector_permissions_title
import dev.ide.ui.generated.resources.inspector_sdk
import dev.ide.ui.generated.resources.inspector_size_title
import dev.ide.ui.generated.resources.inspector_title
import dev.ide.ui.generated.resources.inspector_unreadable
import dev.ide.ui.generated.resources.inspector_version
import dev.ide.ui.generated.resources.inspector_version_code
import dev.ide.ui.icons.CaIcons
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/**
 * The APK inspector: package, version and SDK levels, every permission the APK asks for with a
 * one-line plain-English explanation, the size broken down by part (code, resources, assets, native
 * libraries, signing), and the libraries detected inside — all read straight from the APK file, which
 * is a zip whose `AndroidManifest.xml` is parsed by the small focused parser in `:ide-core`
 * (`dev.ide.core.apk.ApkInspector`). No new library was pulled in for this.
 */
@Composable
fun ApkInspectorScreen(
    backend: IdeBackend,
    apkPath: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var info by remember(apkPath) { mutableStateOf<UiApkInfo?>(null) }
    var loading by remember(apkPath) { mutableStateOf(true) }

    LaunchedEffect(apkPath) {
        loading = true
        info = backend.projects.inspectApk(apkPath)
        loading = false
    }

    Column(
        modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButtonCa(CaIcons.arrowLeft, stringResource(Res.string.inspector_title), onBack)
            Text(
                stringResource(Res.string.inspector_title),
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
        }
        val current = info
        when {
            loading -> CircularProgressIndicator()
            current == null -> Text(
                stringResource(Res.string.inspector_unreadable),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> {
                Text(
                    current.fileName,
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    stringResource(Res.string.inspector_package, current.packageName),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(Res.string.inspector_version, current.versionName, current.versionCode),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(Res.string.inspector_sdk, current.minSdk, current.targetSdk),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(Res.string.inspector_size_title),
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                for (part in current.sizeParts) {
                    val share = if (current.totalBytes > 0) (part.bytes * 100.0 / current.totalBytes).roundToInt() else 0
                    Text(
                        "${part.label} — ${formatBytes(part.bytes)} ($share%)",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    stringResource(Res.string.inspector_dex_count, current.dexCount),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(Res.string.inspector_permissions_title),
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (current.permissions.isEmpty()) {
                    Text(
                        stringResource(Res.string.inspector_no_permissions),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                for (permission in current.permissions) {
                    Text(
                        permission.name,
                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        permission.explanation,
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    stringResource(Res.string.inspector_libraries_title),
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (current.nativeLibraries.isEmpty() && current.kotlinModules.isEmpty()) {
                    Text(
                        stringResource(Res.string.inspector_no_libraries),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                for (library in current.nativeLibraries) {
                    Text("• $library", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (current.kotlinModules.isNotEmpty()) {
                    Text(
                        stringResource(Res.string.inspector_kotlin_modules, current.kotlinModules.joinToString(", ")),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
