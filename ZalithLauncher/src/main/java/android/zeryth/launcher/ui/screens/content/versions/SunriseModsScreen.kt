package android.zeryth.launcher.ui.screens.content.versions

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import android.zeryth.launcher.game.rustengine.RustContentStore
import android.zeryth.launcher.game.version.installed.Version
import android.zeryth.launcher.ui.base.BaseScreen
import android.zeryth.launcher.ui.androidText
import android.zeryth.launcher.ui.components.AnimatedColumn
import android.zeryth.launcher.ui.components.animated
import android.zeryth.launcher.ui.screens.NestedNavKey
import android.zeryth.launcher.ui.screens.NormalNavKey
import android.zeryth.launcher.ui.screens.TitledNavKey
import android.zeryth.launcher.ui.screens.content.versions.layouts.VersionChunkBackground
import android.zeryth.launcher.utils.logging.Logger
import android.zeryth.launcher.viewmodel.ErrorViewModel
import android.zeryth.launcher.viewmodel.EventViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "SunriseModsManager"

/**
 * Sunrise/Starling launcher "Mods" page inside Zeryth's version manager:
 * installed `.smod`/`.hmod` packages in `sunrise-mods/` (+ native sources in
 * `sunrise-native-mods/`) with `sunrise-mods.txt` toggles, import by file or
 * HTTPS link, and the Sunrise registry browser (v2 index; installs verified
 * by size/SHA-256 and refused when revoked).
 */
@Composable
fun SunriseModsScreen(
    mainScreenKey: TitledNavKey?,
    versionsScreenKey: TitledNavKey?,
    backToMainScreen: () -> Unit,
    version: Version,
    eventViewModel: EventViewModel,
    submitError: (ErrorViewModel.ThrowableMessage) -> Unit
) {
    if (!version.isValid()) {
        backToMainScreen()
        return
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val gameHome = remember(version) { version.getGameDir() }
    var reloadCounter by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    var page by remember { mutableIntStateOf(0) }
    var registry by remember { mutableStateOf<RustContentStore.RegistryIndex?>(null) }
    var registryError by remember { mutableStateOf<String?>(null) }
    var installingId by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<RustContentStore.InstalledRustMod?>(null) }

    fun submitFailure(e: Throwable) {
        Logger.warning(TAG, "Mod operation failed", e)
        submitError(
            ErrorViewModel.ThrowableMessage(
                title = androidText(R.string.rust_mods_install_failed),
                message = androidText(e.message ?: "")
            )
        )
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val name = context.contentResolver.query(uri, null, null, null, null)
                        ?.use { cursor ->
                            val col = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (cursor.moveToFirst() && col >= 0) cursor.getString(col) else null
                        }?.let { File(it).name } ?: "imported.smod"
                    val dest = RustContentStore.destForName(gameHome, name)
                    dest.parentFile?.mkdirs()
                    val part = File(dest.parentFile, "$name.part")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        part.outputStream().use { output -> input.copyTo(output) }
                    } ?: error("Could not read the selected file")
                    if (!part.renameTo(dest)) {
                        part.copyTo(dest, overwrite = true)
                        part.delete()
                    }
                    dest
                }
            }
            result.onSuccess { reloadCounter++ }.onFailure { submitFailure(it) }
        }
    }

    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val cacheDir = File(context.filesDir, "mod-browser").apply { mkdirs() }
                val cache = File(cacheDir, "sunrise-index.json")
                val bytes = runCatching {
                    RustContentStore.fetchBytes(RustContentStore.REGISTRY_INDEX_URL)
                        .also { cache.writeBytes(it) }
                }.getOrElse { e ->
                    if (cache.isFile) cache.readBytes() else throw e
                }
                RustContentStore.parseRegistryIndex(bytes)
            }
        }
        loaded.onSuccess { registry = it }
            .onFailure { registryError = it.message }
    }

    fun installFromLink(url: String) {
        val name = url.substringBefore('?').substringAfterLast('/').ifBlank { "linked.smod" }
        if (installingId != null) return
        installingId = "link"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val dest = RustContentStore.destForName(gameHome, name)
                    RustContentStore.downloadVerified(url, 0L, "", dest)
                    dest
                }
            }
            installingId = null
            result.onSuccess { reloadCounter++ }.onFailure { submitFailure(it) }
        }
    }

    fun installProject(project: RustContentStore.RegistryProject) {
        val file = project.latest ?: return
        if (installingId != null) return
        installingId = project.id
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val idx = registry ?: error("Registry not loaded")
                    if (RustContentStore.isRevoked(idx, project)) {
                        error("This version was taken down by the registry")
                    }
                    val fileName = file.url.substringAfterLast('/')
                    val dest = RustContentStore.destForKind(gameHome, project.kind, fileName)
                    RustContentStore.downloadVerified(file.url, file.size, file.sha256, dest)
                    dest
                }
            }
            installingId = null
            result.onSuccess { reloadCounter++ }.onFailure { submitFailure(it) }
        }
    }

    BaseScreen(
        levels1 = listOf(
            Pair(NestedNavKey.VersionSettings::class.java, mainScreenKey)
        ),
        Triple(NormalNavKey.Versions.ModsManager, versionsScreenKey, false)
    ) { isVisible ->
        val installed = remember(reloadCounter) {
            RustContentStore.listInstalledMods(gameHome)
        }
        val filteredProjects = remember(registry, searchQuery) {
            val all = registry?.projects ?: emptyList()
            val q = searchQuery.trim().lowercase()
            val modsOnly = all.filter { it.kind == "mod" || it.kind == "native-mod" }
            if (q.isEmpty()) modsOnly else modsOnly.filter {
                it.name.lowercase().contains(q) || it.id.lowercase().contains(q) ||
                    it.summary.lowercase().contains(q)
            }
        }
        val pageSize = 20
        val pageCount = maxOf(1, (filteredProjects.size + pageSize - 1) / pageSize)
        if (page >= pageCount) page = pageCount - 1
        val pageProjects = filteredProjects.drop(page * pageSize).take(pageSize)
        val queryIsLink = searchQuery.trim().startsWith("https://")

        AnimatedColumn(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(all = 12.dp),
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
                            text = stringResource(R.string.rust_mods_title),
                            style = MaterialTheme.typography.labelLarge
                        )
                        FlowRow(modifier = Modifier.padding(horizontal = 8.dp)) {
                            OutlinedTextField(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(end = 12.dp, bottom = 8.dp),
                                value = searchQuery,
                                onValueChange = {
                                    searchQuery = it
                                    page = 0
                                },
                                placeholder = {
                                    Text(text = stringResource(R.string.rust_mods_search_hint))
                                },
                                singleLine = true
                            )
                        }
                        FlowRow(modifier = Modifier.padding(horizontal = 8.dp)) {
                            if (queryIsLink) {
                                OutlinedButton(
                                    modifier = Modifier.padding(end = 12.dp),
                                    enabled = installingId == null,
                                    onClick = { installFromLink(searchQuery.trim()) }
                                ) {
                                    Text(text = stringResource(R.string.rust_mods_install_from_link))
                                }
                            }
                            OutlinedButton(
                                modifier = Modifier.padding(end = 12.dp),
                                onClick = {
                                    eventViewModel.sendEvent(
                                        EventViewModel.Event.OpenFileManager(
                                            rootPath = gameHome.absolutePath,
                                            currentPath = File(gameHome, RustContentStore.MODS_DIR).absolutePath
                                        )
                                    )
                                }
                            ) {
                                Text(text = stringResource(R.string.rust_mods_open_folder))
                            }
                            OutlinedButton(
                                onClick = { importLauncher.launch(arrayOf("*/*")) }
                            ) {
                                Text(text = stringResource(R.string.rust_mods_import))
                            }
                        }
                        registry?.let { idx ->
                            Text(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                text = stringResource(
                                    R.string.rust_mods_available,
                                    idx.projects.count { it.kind == "mod" || it.kind == "native-mod" }
                                ),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (installingId != null) {
                            Text(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                text = stringResource(R.string.rust_mods_downloading),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }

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
                            text = stringResource(R.string.rust_mods_installed),
                            style = MaterialTheme.typography.labelLarge
                        )
                        if (installed.isEmpty()) {
                            Text(
                                modifier = Modifier.padding(all = 8.dp),
                                text = stringResource(R.string.rust_mods_empty),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }

            installed.forEach { mod ->
                AnimatedItem { ctx ->
                    VersionChunkBackground(
                        modifier = Modifier.animated(ctx),
                        paddingValues = PaddingValues(all = 8.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
                        ) {
                            Text(
                                modifier = Modifier.padding(horizontal = 8.dp),
                                text = mod.name,
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                modifier = Modifier.padding(horizontal = 8.dp),
                                text = mod.file.name +
                                    if (mod.version.isNotBlank()) " · v" + mod.version else "",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                modifier = Modifier.padding(horizontal = 8.dp),
                                text = stringResource(
                                    if (mod.nativeSource) R.string.rust_mods_native_source
                                    else R.string.rust_mods_content
                                ),
                                style = MaterialTheme.typography.bodySmall
                            )
                            FlowRow(
                                modifier = Modifier.padding(
                                    start = 8.dp, top = 8.dp, end = 8.dp, bottom = 4.dp
                                )
                            ) {
                                Switch(
                                    checked = mod.enabled,
                                    onCheckedChange = { checked ->
                                        scope.launch {
                                            withContext(Dispatchers.IO) {
                                                runCatching {
                                                    RustContentStore.writeModEnabled(gameHome, mod.id, checked)
                                                }.onFailure { submitFailure(it) }
                                            }
                                            reloadCounter++
                                        }
                                    }
                                )
                                OutlinedButton(
                                    modifier = Modifier.padding(start = 12.dp),
                                    onClick = { pendingDelete = mod }
                                ) {
                                    Text(text = stringResource(R.string.generic_delete))
                                }
                            }
                        }
                    }
                }
            }

            if (registryError != null) {
                AnimatedItem { ctx ->
                    VersionChunkBackground(
                        modifier = Modifier.animated(ctx),
                        paddingValues = PaddingValues(all = 8.dp)
                    ) {
                        Text(
                            modifier = Modifier.padding(all = 8.dp),
                            text = registryError ?: "",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            if (pageProjects.isNotEmpty()) {
                AnimatedItem { ctx ->
                    VersionChunkBackground(
                        modifier = Modifier.animated(ctx),
                        paddingValues = PaddingValues(all = 8.dp)
                    ) {
                        Text(
                            modifier = Modifier
                                .padding(horizontal = 8.dp)
                                .padding(top = 4.dp, bottom = 8.dp),
                            text = stringResource(R.string.rust_mods_browse),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }

            pageProjects.forEach { project ->
                val fileName = project.latest?.url?.substringAfterLast('/') ?: ""
                val dest = remember(project.id, reloadCounter) {
                    RustContentStore.destForKind(gameHome, project.kind, fileName)
                }
                val isInstalled = dest.isFile
                AnimatedItem { ctx ->
                    VersionChunkBackground(
                        modifier = Modifier.animated(ctx),
                        paddingValues = PaddingValues(all = 8.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
                        ) {
                            Text(
                                modifier = Modifier.padding(horizontal = 8.dp),
                                text = project.name,
                                style = MaterialTheme.typography.titleSmall
                            )
                            if (project.summary.isNotBlank()) {
                                Text(
                                    modifier = Modifier.padding(horizontal = 8.dp),
                                    text = project.summary,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            Text(
                                modifier = Modifier.padding(horizontal = 8.dp),
                                text = project.id +
                                    if (project.kind == "native-mod") " · " +
                                        stringResource(R.string.rust_mods_native_source) else "",
                                style = MaterialTheme.typography.bodySmall
                            )
                            FlowRow(
                                modifier = Modifier.padding(
                                    start = 8.dp, top = 8.dp, end = 8.dp, bottom = 4.dp
                                )
                            ) {
                                OutlinedButton(
                                    enabled = !isInstalled && installingId != project.id,
                                    onClick = { installProject(project) }
                                ) {
                                    Text(
                                        text = stringResource(
                                            if (isInstalled) R.string.rust_mods_installed_mark
                                            else R.string.generic_download
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (filteredProjects.isNotEmpty()) {
                AnimatedItem { ctx ->
                    VersionChunkBackground(
                        modifier = Modifier.animated(ctx),
                        paddingValues = PaddingValues(all = 8.dp)
                    ) {
                        FlowRow(modifier = Modifier.padding(horizontal = 8.dp)) {
                            OutlinedButton(
                                modifier = Modifier.padding(end = 12.dp),
                                enabled = page > 0,
                                onClick = { page-- }
                            ) {
                                Text(text = stringResource(R.string.generic_previous_page))
                            }
                            OutlinedButton(
                                enabled = page < pageCount - 1,
                                onClick = { page++ }
                            ) {
                                Text(text = stringResource(R.string.generic_next_page))
                            }
                        }
                    }
                }
            }
        }

        pendingDelete?.let { mod ->
            AlertDialog(
                onDismissRequest = { pendingDelete = null },
                text = {
                    Text(
                        text = stringResource(R.string.rust_mods_delete_confirm, mod.file.name)
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pendingDelete = null
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    runCatching { mod.file.delete() }
                                        .onFailure { submitFailure(it) }
                                }
                                reloadCounter++
                            }
                        }
                    ) {
                        Text(text = stringResource(R.string.generic_delete))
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
