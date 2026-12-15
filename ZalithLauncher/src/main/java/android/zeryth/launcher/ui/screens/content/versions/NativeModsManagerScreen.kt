package android.zeryth.launcher.ui.screens.content.versions

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.zeryth.launcher.R
import android.zeryth.launcher.coroutine.TaskSystem
import android.zeryth.launcher.game.version.installed.Version
import android.zeryth.launcher.ui.base.BaseScreen
import android.zeryth.launcher.ui.components.CardTitleLayout
import android.zeryth.launcher.ui.components.IconTextButton
import android.zeryth.launcher.ui.components.PullToRefreshLayout
import android.zeryth.launcher.ui.components.ScalingLabel
import android.zeryth.launcher.ui.components.animated
import android.zeryth.launcher.ui.components.rememberAnimatedContext
import android.zeryth.launcher.ui.screens.NestedNavKey
import android.zeryth.launcher.ui.screens.NormalNavKey
import android.zeryth.launcher.ui.screens.TitledNavKey
import android.zeryth.launcher.ui.screens.content.elements.ImportMultipleFileButton
import android.zeryth.launcher.ui.screens.content.elements.rememberMultipleUriImportTaskBuilder
import android.zeryth.launcher.ui.screens.content.versions.layouts.RustManagerItemRow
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
 * Layout follows the Java managers' scaffold (see ResourcePackManageScreen).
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

        val ctx = rememberAnimatedContext(isVisible = isVisible)

        VersionChunkBackground(
            modifier = Modifier
                .fillMaxSize()
                .padding(all = 12.dp)
                .animated(ctx),
            paddingValues = PaddingValues()
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                CardTitleLayout(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp)
                            .padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            modifier = Modifier.padding(end = 8.dp),
                            onClick = { setSelected("") }
                        ) {
                            Text(text = stringResource(R.string.native_mods_engine_default))
                        }
                        val inbox = remember { File(context.filesDir, "import-inbox").apply { mkdirs() } }
                        val taskBuilder = rememberMultipleUriImportTaskBuilder(
                            id = "RustNativeMods.Import",
                            targetDir = inbox,
                            checkExtension = listOf("smod"),
                            submitError = submitError,
                            onImported = { reloadCounter++ }
                        )
                        ImportMultipleFileButton(
                            extension = "smod",
                            progressUris = { uris ->
                                TaskSystem.submitTask(taskBuilder(uris))
                            }
                        )
                        IconButton(onClick = { reloadCounter++ }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_refresh),
                                contentDescription = stringResource(R.string.generic_refresh)
                            )
                        }
                    }
                }

                PullToRefreshLayout(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    isRefreshing = false,
                    enabled = true,
                    onRefresh = { reloadCounter++ },
                ) {
                    if (builds.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            ScalingLabel(
                                modifier = Modifier.align(Alignment.Center),
                                text = stringResource(R.string.native_mods_empty)
                            )
                        }
                    } else {
                        val scrollState = rememberLazyListState()
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            state = scrollState
                        ) {
                            items(items = builds, key = { it.key }) { build ->
                                val isSelected = selectedKey == build.key
                                RustManagerItemRow(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp),
                                    title = build.mods.joinToString(", ").ifBlank { build.key },
                                    subtitle = build.key + "\n" +
                                        stringResource(
                                            if (build.compatible) R.string.native_mods_compatible
                                            else R.string.native_mods_incompatible
                                        ) +
                                        (build.builtFor?.let { " · " + stringResource(R.string.native_mods_built_for, it) } ?: "") +
                                        if (build.key == engineCurrent) {
                                            "\n" + stringResource(R.string.native_mods_active_engine)
                                        } else {
                                            ""
                                        },
                                    selected = isSelected,
                                    trailing = {
                                        IconTextButton(
                                            onClick = { setSelected(build.key) },
                                            painter = painterResource(R.drawable.ic_check),
                                            text = stringResource(
                                                if (isSelected) R.string.native_mods_selected_for_instance
                                                else R.string.native_mods_use_for_instance
                                            ),
                                            enabled = !isSelected
                                        )
                                        IconButton(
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
                                            Icon(
                                                painter = painterResource(R.drawable.ic_refresh),
                                                contentDescription = stringResource(R.string.native_mods_reset_counter)
                                            )
                                        }
                                        IconButton(onClick = { pendingDelete = build }) {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_delete_outlined),
                                                contentDescription = stringResource(R.string.generic_delete)
                                            )
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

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
