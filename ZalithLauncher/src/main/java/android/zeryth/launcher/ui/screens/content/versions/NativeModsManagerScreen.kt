package android.zeryth.launcher.ui.screens.content.versions

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.zeryth.launcher.R
import android.zeryth.launcher.game.version.installed.Version
import android.zeryth.launcher.ui.base.BaseScreen
import android.zeryth.launcher.ui.androidText
import android.zeryth.launcher.ui.components.AnimatedColumn
import android.zeryth.launcher.ui.components.animated
import android.zeryth.launcher.ui.components.rememberAnimatedContext
import android.zeryth.launcher.ui.screens.NestedNavKey
import android.zeryth.launcher.ui.screens.NormalNavKey
import android.zeryth.launcher.ui.screens.TitledNavKey
import android.zeryth.launcher.ui.screens.content.versions.layouts.RustEmptyPill
import android.zeryth.launcher.ui.screens.content.versions.layouts.VersionChunkBackground
import android.zeryth.launcher.utils.logging.Logger
import android.zeryth.launcher.viewmodel.ErrorViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

private const val TAG = "NativeModsManager"

private data class NativeBuild(
    val key: String,
    val mods: List<String>,
    val permissions: List<String>,
    val builtFor: String?,
    val compatible: Boolean
)

/**
 * Rust-engine native mod builds (files/native/<key>/): compiled `.smod` libraries the
 * engine downloads or imports. Builds are app-global in the engine; the per-instance
 * choice is staged at launch by RustEngineLauncher (version.config `nativeModBuild`).
 * The shell's NativeMods.chosen remains the loading authority (install stamp, app
 * version, crash counter), so selection here never forces an incompatible build.
 */
@Composable
fun NativeModsManagerScreen(
    mainScreenKey: TitledNavKey?,
    versionsScreenKey: TitledNavKey?,
    backToMainScreen: () -> Unit,
    version: Version,
    submitError: (ErrorViewModel.ThrowableMessage) -> Unit
) {
    if (!version.isValid()) {
        backToMainScreen()
        return
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val nativeDir = remember { File(context.filesDir, "native") }
    var reloadCounter by remember { mutableIntStateOf(0) }
    var selectedKey by remember(version) {
        mutableStateOf(version.getVersionConfig().nativeModBuild)
    }
    var pendingDelete by remember { mutableStateOf<NativeBuild?>(null) }

    fun setSelected(key: String) {
        selectedKey = key
        val config = version.getVersionConfig()
        config.nativeModBuild = key
        config.save()
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val imported = withContext(Dispatchers.IO) {
                runCatching {
                    val inbox = File(context.filesDir, "import-inbox").apply { mkdirs() }
                    val name = context.contentResolver.query(uri, null, null, null, null)
                        ?.use { cursor ->
                            val col = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (cursor.moveToFirst() && col >= 0) cursor.getString(col) else null
                        }?.let { File(it).name } ?: "imported.smod"
                    val part = File(inbox, "$name.part")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        part.outputStream().use { output -> input.copyTo(output) }
                    } ?: return@runCatching false
                    part.renameTo(File(inbox, name))
                }.getOrDefault(false)
            }
            if (imported) {
                reloadCounter++
            } else {
                submitError(
                    ErrorViewModel.ThrowableMessage(
                        title = androidText(R.string.native_mods_import_failed),
                        message = androidText(R.string.native_mods_import_failed)
                    )
                )
            }
        }
    }

    BaseScreen(
        levels1 = listOf(
            Pair(NestedNavKey.VersionSettings::class.java, mainScreenKey)
        ),
        Triple(NormalNavKey.Versions.NativeModsManager, versionsScreenKey, false)
    ) { isVisible ->
        val builds = remember(reloadCounter) {
            if (nativeDir.isDirectory) {
                nativeDir.listFiles { f -> f.isDirectory && f.name.startsWith("compiled-") }
                    ?.sortedByDescending { it.lastModified() }
                    ?.map { dir -> dir.toNativeBuild(context) }
                    ?: emptyList()
            } else {
                emptyList()
            }
        }
        val engineCurrent = remember(reloadCounter) {
            runCatching { File(nativeDir, "current").readText().trim() }.getOrDefault("")
        }

        val containerCtx = rememberAnimatedContext(isVisible = isVisible)
        VersionChunkBackground(
            modifier = Modifier
                .fillMaxSize()
                .padding(all = 12.dp)
                .animated(containerCtx),
            paddingValues = PaddingValues(4.dp)
        ) {
        AnimatedColumn(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(all = 4.dp),
            isVisible = isVisible
        ) {
            AnimatedItem { ctx ->
                VersionChunkBackground(
                    modifier = Modifier.animated(ctx),
                    paddingValues = PaddingValues(all = 8.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp)
                    ) {
                        Text(
                            modifier = Modifier
                                .padding(horizontal = 8.dp)
                                .padding(top = 4.dp, bottom = 8.dp),
                            text = stringResource(R.string.versions_settings_native_mods),
                            style = MaterialTheme.typography.labelLarge
                        )
                        FlowRow(modifier = Modifier.padding(horizontal = 8.dp)) {
                            OutlinedButton(
                                modifier = Modifier.padding(end = 12.dp),
                                onClick = { setSelected("") }
                            ) {
                                Text(text = stringResource(R.string.native_mods_engine_default))
                            }
                            OutlinedButton(
                                onClick = { importLauncher.launch(arrayOf("*/*")) }
                            ) {
                                Text(text = stringResource(R.string.native_mods_import))
                            }
                        }
                        if (builds.isEmpty()) {
                            RustEmptyPill(text = stringResource(R.string.native_mods_empty))
                        }
                    }
                }
            }

            builds.forEach { build ->
                AnimatedItem { ctx ->
                    VersionChunkBackground(
                        modifier = Modifier.animated(ctx),
                        paddingValues = PaddingValues(all = 8.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp)
                        ) {
                            Text(
                                modifier = Modifier.padding(horizontal = 8.dp),
                                text = build.mods.joinToString(", ").ifBlank { build.key },
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                modifier = Modifier.padding(horizontal = 8.dp),
                                text = build.key,
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                modifier = Modifier.padding(horizontal = 8.dp),
                                text = stringResource(
                                    if (build.compatible) R.string.native_mods_compatible
                                    else R.string.native_mods_incompatible
                                ),
                                style = MaterialTheme.typography.bodySmall
                            )
                            if (!build.builtFor.isNullOrBlank()) {
                                Text(
                                    modifier = Modifier.padding(horizontal = 8.dp),
                                    text = stringResource(R.string.native_mods_built_for, build.builtFor),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            Text(
                                modifier = Modifier.padding(horizontal = 8.dp),
                                text = stringResource(R.string.native_mods_permissions) +
                                    ": " + (build.permissions.joinToString(", ")
                                    .ifBlank { context.getString(R.string.native_mods_none_permission) }),
                                style = MaterialTheme.typography.bodySmall
                            )
                            if (build.key == engineCurrent) {
                                Text(
                                    modifier = Modifier.padding(horizontal = 8.dp),
                                    text = stringResource(R.string.native_mods_active_engine),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            FlowRow(
                                modifier = Modifier.padding(
                                    start = 8.dp, top = 8.dp, end = 8.dp, bottom = 4.dp
                                )
                            ) {
                                val isSelected = selectedKey == build.key
                                OutlinedButton(
                                    modifier = Modifier.padding(end = 12.dp),
                                    enabled = !isSelected,
                                    onClick = { setSelected(build.key) }
                                ) {
                                    Text(
                                        text = stringResource(
                                            if (isSelected) R.string.native_mods_selected_for_instance
                                            else R.string.native_mods_use_for_instance
                                        )
                                    )
                                }
                                OutlinedButton(
                                    modifier = Modifier.padding(end = 12.dp),
                                    onClick = {
                                        scope.launch {
                                            withContext(Dispatchers.IO) {
                                                runCatching {
                                                    File(nativeDir, "starts").delete()
                                                    File(nativeDir, "notice").delete()
                                                }.onFailure { e ->
                                                    Logger.warning(TAG, "Reset crash counter failed", e)
                                                }
                                            }
                                            reloadCounter++
                                        }
                                    }
                                ) {
                                    Text(text = stringResource(R.string.native_mods_reset_counter))
                                }
                                OutlinedButton(
                                    onClick = { pendingDelete = build }
                                ) {
                                    Text(text = stringResource(R.string.native_mods_delete))
                                }
                            }
                        }
                    }
                }
            }
        }

        } // VersionChunkBackground container

        pendingDelete?.let { build ->
            AlertDialog(
                onDismissRequest = { pendingDelete = null },
                text = { Text(text = stringResource(R.string.native_mods_delete_confirm)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pendingDelete = null
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    runCatching {
                                        File(nativeDir, build.key).deleteRecursively()
                                        if (selectedKey == build.key) setSelected("")
                                        if (engineCurrent == build.key) {
                                            File(nativeDir, "current").delete()
                                        }
                                    }.onFailure { e ->
                                        Logger.warning(TAG, "Delete native build failed", e)
                                    }
                                }
                                reloadCounter++
                            }
                        }
                    ) {
                        Text(text = stringResource(R.string.native_mods_delete))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingDelete = null }) {
                        Text(text = stringResource(R.string.generic_cancel))
                    }
                }
            )
        }
    }
}

private fun File.toNativeBuild(context: android.content.Context): NativeBuild {
    val about = runCatching {
        JSONObject(File(this, "build.json").readText())
    }.getOrNull()
    val mods = mutableListOf<String>()
    val permissions = mutableListOf<String>()
    about?.optJSONArray("mods")?.let { arr ->
        for (i in 0 until arr.length()) {
            val mod = arr.optJSONObject(i) ?: continue
            mod.optString("id").takeIf { it.isNotBlank() }?.let { mods += it }
            mod.optJSONArray("permissions")?.let { perms ->
                for (j in 0 until perms.length()) {
                    perms.optString(j).takeIf { it.isNotBlank() }?.let { permissions += it }
                }
            }
        }
    }
    val builtFor = runCatching { File(this, "for").readText().trim() }.getOrNull()
    val stamp = runCatching { File(this, "apk").readText().trim() }.getOrNull()
    val (versionName, lastUpdate) = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        info.versionName to info.lastUpdateTime.toString()
    }.getOrElse { null to null }
    val compatible = File(this, "libsunrise_android.so").isFile &&
        builtFor != null && builtFor == versionName &&
        stamp != null && stamp == lastUpdate
    return NativeBuild(
        key = name,
        mods = mods,
        permissions = permissions.distinct(),
        builtFor = builtFor,
        compatible = compatible
    )
}
