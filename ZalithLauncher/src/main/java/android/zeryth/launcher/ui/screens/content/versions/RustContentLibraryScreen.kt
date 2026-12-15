package android.zeryth.launcher.ui.screens.content.versions

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.Switch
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
import android.zeryth.launcher.game.rustengine.RustContentStore
import android.zeryth.launcher.game.version.installed.Version
import android.zeryth.launcher.ui.base.BaseScreen
import android.zeryth.launcher.ui.androidText
import android.zeryth.launcher.ui.components.CardTitleLayout
import android.zeryth.launcher.ui.components.IconTextButton
import android.zeryth.launcher.ui.components.PullToRefreshLayout
import android.zeryth.launcher.ui.components.ScalingLabel
import android.zeryth.launcher.ui.components.SimpleTextInputField
import android.zeryth.launcher.ui.components.animated
import android.zeryth.launcher.ui.components.rememberAnimatedContext
import android.zeryth.launcher.ui.screens.NestedNavKey
import android.zeryth.launcher.ui.screens.NormalNavKey
import android.zeryth.launcher.ui.screens.TitledNavKey
import android.zeryth.launcher.ui.screens.content.versions.layouts.RustManagerItemRow
import android.zeryth.launcher.ui.screens.content.versions.layouts.VersionChunkBackground
import android.zeryth.launcher.utils.logging.Logger
import android.zeryth.launcher.viewmodel.ErrorViewModel
import android.zeryth.launcher.viewmodel.EventViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "RustContentLibrary"

private enum class LibraryKind { MOD, PACK, SHADER }

private data class LibraryEntry(
    val file: File,
    val kind: LibraryKind,
    val label: String,
    val modId: String? = null,
    val modEnabled: Boolean = false,
    val iconBytes: ByteArray? = null
)

/**
 * The Sunrise launcher's "Installed" page (Content Library), built on the
 * exact same elements as the Java managers (see ResourcePackManageScreen):
 * VersionChunkBackground container, CardTitleLayout header with
 * SimpleTextInputField, PullToRefreshLayout + LazyColumn rows, ScalingLabel
 * empty state. Unified search/filter/sort over the instance's mods, packs
 * and shaders; mod toggles write `sunrise-mods.txt`; imports route by file
 * extension.
 */
@Composable
fun RustContentLibraryScreen(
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
    var filter by remember { mutableStateOf<LibraryKind?>(null) }
    var sortBySize by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<LibraryEntry?>(null) }

    fun submitFailure(e: Throwable) {
        Logger.warning(TAG, "Content library operation failed", e)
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
                        }?.let { File(it).name } ?: "imported.zip"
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

    BaseScreen(
        levels1 = listOf(
            Pair(NestedNavKey.VersionSettings::class.java, mainScreenKey)
        ),
        Triple(NormalNavKey.Versions.ContentLibrary, versionsScreenKey, false)
    ) { isVisible ->
        val entries = remember(reloadCounter) {
            val list = mutableListOf<LibraryEntry>()
            RustContentStore.listInstalledMods(gameHome).forEach { mod ->
                list += LibraryEntry(mod.file, LibraryKind.MOD, mod.name, mod.id, mod.enabled, mod.iconBytes)
            }
            File(gameHome, "resourcepacks").listFiles()
                ?.filter { it.isFile && it.extension.equals("zip", true) }
                ?.forEach { list += LibraryEntry(it, LibraryKind.PACK, it.nameWithoutExtension) }
            File(gameHome, "shaderpacks").listFiles()
                ?.filter { it.isFile && RustContentStore.isShaderFileName(it.name) }
                ?.forEach { list += LibraryEntry(it, LibraryKind.SHADER, it.nameWithoutExtension) }
            list
        }
        val filtered = remember(entries, searchQuery, filter, sortBySize) {
            val q = searchQuery.trim().lowercase()
            val base = entries.filter { e ->
                (filter == null || e.kind == filter) &&
                    (q.isEmpty() || e.label.lowercase().contains(q) || e.file.name.lowercase().contains(q))
            }
            if (sortBySize) base.sortedByDescending { it.file.length() }
            else base.sortedBy { it.label.lowercase() }
        }
        val modCount = entries.count { it.kind == LibraryKind.MOD }
        val packCount = entries.count { it.kind == LibraryKind.PACK }
        val shaderCount = entries.count { it.kind == LibraryKind.SHADER }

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
                        IconButton(onClick = { sortBySize = !sortBySize }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_sort),
                                contentDescription = stringResource(
                                    if (sortBySize) R.string.rust_library_sort_size
                                    else R.string.rust_library_sort_name
                                )
                            )
                        }
                        SimpleTextInputField(
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 4.dp),
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            hint = {
                                Text(
                                    text = stringResource(R.string.rust_library_search_hint),
                                    style = MaterialTheme.typography.labelMedium
                                )
                            },
                            singleLine = true
                        )
                        IconTextButton(
                            onClick = { importLauncher.launch(arrayOf("*/*")) },
                            painter = painterResource(R.drawable.ic_add),
                            text = stringResource(R.string.rust_library_import_mod)
                        )
                        IconButton(
                            onClick = {
                                eventViewModel.sendEvent(
                                    EventViewModel.Event.OpenFileManager(
                                        rootPath = gameHome.absolutePath,
                                        currentPath = gameHome.absolutePath
                                    )
                                )
                            }
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_folder_outlined),
                                contentDescription = stringResource(R.string.rust_library_file_manager)
                            )
                        }
                        IconButton(onClick = { reloadCounter++ }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_refresh),
                                contentDescription = stringResource(R.string.generic_refresh)
                            )
                        }
                    }
                    FlowRow(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        OutlinedButton(
                            modifier = Modifier.padding(end = 8.dp),
                            enabled = filter != null,
                            onClick = { filter = null }
                        ) {
                            Text(text = stringResource(R.string.rust_library_all, entries.size))
                        }
                        OutlinedButton(
                            modifier = Modifier.padding(end = 8.dp),
                            enabled = filter != LibraryKind.MOD,
                            onClick = { filter = LibraryKind.MOD }
                        ) {
                            Text(text = stringResource(R.string.rust_library_mods, modCount))
                        }
                        OutlinedButton(
                            modifier = Modifier.padding(end = 8.dp),
                            enabled = filter != LibraryKind.PACK,
                            onClick = { filter = LibraryKind.PACK }
                        ) {
                            Text(text = stringResource(R.string.rust_library_packs, packCount))
                        }
                        OutlinedButton(
                            modifier = Modifier.padding(end = 8.dp),
                            enabled = filter != LibraryKind.SHADER,
                            onClick = { filter = LibraryKind.SHADER }
                        ) {
                            Text(text = stringResource(R.string.rust_library_shaders, shaderCount))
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
                    if (filtered.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            ScalingLabel(
                                modifier = Modifier.align(Alignment.Center),
                                text = stringResource(
                                    if (entries.isEmpty()) R.string.rust_library_empty_title
                                    else R.string.generic_no_matching_items
                                )
                            )
                        }
                    } else {
                        val scrollState = rememberLazyListState()
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            state = scrollState
                        ) {
                            items(items = filtered, key = { it.file.absolutePath }) { entry ->
                                RustManagerItemRow(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp),
                                    title = entry.label,
                                    subtitle = entry.file.name,
                                    iconBytes = entry.iconBytes,
                                    trailing = {
                                        if (entry.kind == LibraryKind.MOD && entry.modId != null) {
                                            Switch(
                                                checked = entry.modEnabled,
                                                onCheckedChange = { checked ->
                                                    scope.launch {
                                                        withContext(Dispatchers.IO) {
                                                            runCatching {
                                                                RustContentStore.writeModEnabled(
                                                                    gameHome, entry.modId, checked
                                                                )
                                                            }.onFailure { submitFailure(it) }
                                                        }
                                                        reloadCounter++
                                                    }
                                                }
                                            )
                                        }
                                        IconButton(onClick = { pendingDelete = entry }) {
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

        pendingDelete?.let { entry ->
            AlertDialog(
                onDismissRequest = { pendingDelete = null },
                text = {
                    Text(
                        text = stringResource(R.string.rust_mods_delete_confirm, entry.file.name)
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pendingDelete = null
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    runCatching { entry.file.delete() }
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
