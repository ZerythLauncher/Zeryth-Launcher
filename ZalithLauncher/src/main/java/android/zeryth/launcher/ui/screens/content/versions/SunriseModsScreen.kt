package android.zeryth.launcher.ui.screens.content.versions

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.asImageBitmap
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
import android.zeryth.launcher.ui.components.rememberAnimatedContext
import android.zeryth.launcher.ui.screens.NestedNavKey
import android.zeryth.launcher.ui.screens.NormalNavKey
import android.zeryth.launcher.ui.screens.TitledNavKey
import android.zeryth.launcher.ui.screens.content.versions.layouts.RustEmptyPill
import android.zeryth.launcher.ui.screens.content.versions.layouts.RustWarningBanner
import android.zeryth.launcher.ui.screens.content.versions.layouts.VersionChunkBackground
import android.zeryth.launcher.utils.logging.Logger
import android.zeryth.launcher.viewmodel.ErrorViewModel
import android.zeryth.launcher.viewmodel.EventViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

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
    var kindFilter by remember { mutableStateOf("mods") }
    var detailProject by remember { mutableStateOf<RustContentStore.RegistryProject?>(null) }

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

    fun installProject(
        project: RustContentStore.RegistryProject,
        fileOverride: RustContentStore.RegistryFile? = null
    ) {
        val file = fileOverride ?: project.latest ?: return
        if (installingId != null) return
        installingId = project.id + "@" + file.version
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val idx = registry ?: error("Registry not loaded")
                    if (RustContentStore.isRevoked(idx, file)) {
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
        val filteredProjects = remember(registry, searchQuery, kindFilter) {
            val all = registry?.projects ?: emptyList()
            val q = searchQuery.trim().lowercase()
            val byKind = all.filter { p ->
                when (kindFilter) {
                    "packs" -> p.kind == "resourcepack"
                    "shaders" -> p.kind == "shader" || p.kind == "shaderpack"
                    "all" -> p.kind in setOf("mod", "native-mod", "resourcepack", "shader", "shaderpack")
                    else -> p.kind == "mod" || p.kind == "native-mod"
                }
            }
            if (q.isEmpty()) byKind else byKind.filter {
                it.name.lowercase().contains(q) || it.id.lowercase().contains(q) ||
                    it.summary.lowercase().contains(q)
            }
        }
        val pageSize = 20
        val pageCount = maxOf(1, (filteredProjects.size + pageSize - 1) / pageSize)
        if (page >= pageCount) page = pageCount - 1
        val pageProjects = filteredProjects.drop(page * pageSize).take(pageSize)
        val queryIsLink = searchQuery.trim().startsWith("https://")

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
                        FlowRow(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                            listOf(
                                "mods" to R.string.rust_store_filter_mods,
                                "packs" to R.string.rust_store_filter_packs,
                                "shaders" to R.string.rust_store_filter_shaders,
                                "all" to R.string.rust_store_filter_all
                            ).forEach { (value, labelRes) ->
                                OutlinedButton(
                                    modifier = Modifier.padding(end = 8.dp),
                                    enabled = kindFilter != value,
                                    onClick = {
                                        kindFilter = value
                                        page = 0
                                    }
                                ) {
                                    Text(text = stringResource(labelRes))
                                }
                            }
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
                                    filteredProjects.size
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
                            RustEmptyPill(text = stringResource(R.string.rust_mods_empty))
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
                    RustWarningBanner(
                        modifier = Modifier.animated(ctx),
                        text = registryError ?: ""
                    )
                }
            }

            if (registry != null && pageProjects.isEmpty()) {
                AnimatedItem { ctx ->
                    VersionChunkBackground(
                        modifier = Modifier.animated(ctx),
                        paddingValues = PaddingValues(all = 8.dp)
                    ) {
                        RustEmptyPill(text = stringResource(R.string.rust_mods_no_results))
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
                val dest = RustContentStore.destForKind(gameHome, project.kind, fileName)
                val isInstalled = dest.isFile
                val installedVersion = installed.firstOrNull { it.id == project.id }?.version
                val updateAvailable = isInstalled && !installedVersion.isNullOrBlank() &&
                    project.latest != null && installedVersion != project.latest.version
                AnimatedItem { ctx ->
                    VersionChunkBackground(
                        modifier = Modifier.animated(ctx),
                        paddingValues = PaddingValues(all = 8.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
                        ) {
                            project.icon?.let { iconUrl ->
                                RegistryImage(
                                    url = iconUrl,
                                    modifier = Modifier
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                        .size(56.dp)
                                )
                            }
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
                                    modifier = Modifier.padding(end = 12.dp),
                                    enabled = (!isInstalled || updateAvailable) &&
                                        installingId != project.id + "@" + (project.latest?.version ?: ""),
                                    onClick = { installProject(project) }
                                ) {
                                    Text(
                                        text = stringResource(
                                            when {
                                                updateAvailable -> R.string.rust_mods_update
                                                isInstalled -> R.string.rust_mods_installed_mark
                                                else -> R.string.generic_download
                                            }
                                        )
                                    )
                                }
                                OutlinedButton(onClick = { detailProject = project }) {
                                    Text(text = stringResource(R.string.rust_mods_details))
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

        } // VersionChunkBackground container

        detailProject?.let { project ->
            AlertDialog(
                onDismissRequest = { detailProject = null },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                    ) {
                        project.icon?.let { iconUrl ->
                            RegistryImage(
                                url = iconUrl,
                                modifier = Modifier.size(72.dp)
                            )
                        }
                        Text(
                            text = project.name,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = project.id + " · " + project.kind +
                                (project.latest?.let { " · v" + it.version } ?: ""),
                            style = MaterialTheme.typography.bodySmall
                        )
                        val body = project.description.ifBlank { project.summary }
                        if (body.isNotBlank()) {
                            Text(
                                modifier = Modifier.padding(top = 8.dp),
                                text = body,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        if (project.authors.isNotEmpty()) {
                            Text(
                                modifier = Modifier.padding(top = 8.dp),
                                text = stringResource(R.string.rust_mods_authors) + ": " +
                                    project.authors.joinToString(", "),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (project.license.isNotBlank()) {
                            Text(
                                text = stringResource(R.string.rust_mods_license) + ": " + project.license,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (project.source.isNotBlank()) {
                            TextButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(project.source))
                                        )
                                    }
                                }
                            ) {
                                Text(text = stringResource(R.string.rust_mods_source))
                            }
                        }
                        if (project.screenshots.isNotEmpty()) {
                            Text(
                                modifier = Modifier.padding(top = 8.dp),
                                text = stringResource(R.string.rust_mods_screenshots),
                                style = MaterialTheme.typography.titleSmall
                            )
                            FlowRow(modifier = Modifier.padding(top = 4.dp)) {
                                project.screenshots.take(6).forEach { shot ->
                                    RegistryImage(
                                        url = shot,
                                        modifier = Modifier
                                            .padding(end = 8.dp, bottom = 8.dp)
                                            .size(120.dp)
                                            .clickable {
                                                runCatching {
                                                    context.startActivity(
                                                        Intent(Intent.ACTION_VIEW, Uri.parse(shot))
                                                    )
                                                }
                                            }
                                    )
                                }
                            }
                        }
                        Text(
                            modifier = Modifier.padding(top = 8.dp),
                            text = stringResource(R.string.rust_mods_versions),
                            style = MaterialTheme.typography.titleSmall
                        )
                        project.versions.forEach { file ->
                            val revoked = registry?.let { RustContentStore.isRevoked(it, file) } ?: false
                            val dest = RustContentStore.destForKind(
                                gameHome, project.kind, file.url.substringAfterLast('/')
                            )
                            val versionInstalled = dest.isFile
                            FlowRow(
                                modifier = Modifier.padding(vertical = 4.dp)
                            ) {
                                Text(
                                    modifier = Modifier.padding(end = 12.dp),
                                    text = "v" + file.version + " · " + formatBytes(file.size) +
                                        if (revoked) " · " + stringResource(R.string.rust_mods_revoked) else "",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                OutlinedButton(
                                    enabled = !revoked && installingId != project.id + "@" + file.version,
                                    onClick = { installProject(project, file) }
                                ) {
                                    Text(
                                        text = stringResource(
                                            if (versionInstalled) R.string.rust_mods_installed_mark
                                            else R.string.generic_download
                                        )
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { detailProject = null }) {
                        Text(text = stringResource(R.string.generic_close))
                    }
                }
            )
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

/** Registry icon/screenshot, disk-cached under `mod-browser/icons/` (best-effort). */
@Composable
private fun RegistryImage(url: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var bitmap by remember(url) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(url) {
        bitmap = withContext(Dispatchers.IO) {
            runCatching {
                val dir = File(context.filesDir, "mod-browser/icons").apply { mkdirs() }
                val key = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
                    .joinToString("") { "%02x".format(it) }
                val cache = File(dir, "$key.img")
                val bytes = if (cache.isFile) cache.readBytes() else {
                    RustContentStore.fetchBytes(url, 4L * 1024 * 1024).also { cache.writeBytes(it) }
                }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= 256 && bounds.outHeight / (sample * 2) >= 256) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            }.getOrNull()
        }
    }
    bitmap?.let { bmp ->
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = null,
            modifier = modifier
        )
    }
}

private fun formatBytes(size: Long): String = when {
    size < 1024 -> "$size B"
    size < 1024 * 1024 -> "%.1f KB".format(size / 1024.0)
    size < 1024 * 1024 * 1024 -> "%.1f MB".format(size / (1024.0 * 1024.0))
    else -> "%.2f GB".format(size / (1024.0 * 1024.0 * 1024.0))
}
