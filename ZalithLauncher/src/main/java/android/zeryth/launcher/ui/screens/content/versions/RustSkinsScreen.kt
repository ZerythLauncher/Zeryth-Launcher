package android.zeryth.launcher.ui.screens.content.versions

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import android.zeryth.launcher.game.account.AccountsManager
import android.zeryth.launcher.game.rustengine.RustContentStore
import android.zeryth.launcher.game.version.installed.Version
import android.zeryth.launcher.ui.base.BaseScreen
import android.zeryth.launcher.ui.androidText
import android.zeryth.launcher.ui.components.CardTitleLayout
import android.zeryth.launcher.ui.components.IconTextButton
import android.zeryth.launcher.ui.components.PullToRefreshLayout
import android.zeryth.launcher.ui.components.ScalingLabel
import android.zeryth.launcher.ui.components.animated
import android.zeryth.launcher.ui.components.rememberAnimatedContext
import android.zeryth.launcher.ui.screens.NestedNavKey
import android.zeryth.launcher.ui.screens.NormalNavKey
import android.zeryth.launcher.ui.screens.TitledNavKey
import android.zeryth.launcher.ui.screens.content.versions.layouts.RustManagerItemRow
import android.zeryth.launcher.ui.screens.content.versions.layouts.VersionChunkBackground
import android.zeryth.launcher.utils.logging.Logger
import android.zeryth.launcher.viewmodel.ErrorViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

private const val TAG = "RustSkinsManager"

/**
 * The Sunrise launcher's "Skins & Capes Studio" on the exact Java-manager
 * scaffold (see ResourcePackManageScreen): rounded container, CardTitleLayout
 * header, PullToRefresh + LazyColumn of item rows, ScalingLabel empty state.
 * Backed by the engine wardrobe (`<gameHome>/wardrobe/`); the selection is
 * staged into `sunrise-appearance.json` at launch.
 */
@Composable
fun RustSkinsScreen(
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
    val gameHome = remember(version) { version.getGameDir() }
    val currentAccount by AccountsManager.currentAccountFlow.collectAsStateWithLifecycle()
    var reloadCounter by remember { mutableIntStateOf(0) }
    var showCapes by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<RustContentStore.WardrobeEntry?>(null) }

    val wardrobeKey = remember(currentAccount?.username) {
        RustContentStore.resolveWardrobeKey(
            context.filesDir,
            currentAccount?.username ?: "Steve"
        )
    }

    fun submitFailure(e: Throwable) {
        Logger.warning(TAG, "Wardrobe operation failed", e)
        submitError(
            ErrorViewModel.ThrowableMessage(
                title = androidText(R.string.rust_skins_import_failed),
                message = androidText(e.message ?: "")
            )
        )
    }

    fun saveSelection(mutator: RustContentStore.WardrobeSelection.() -> Unit) {
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    val sel = RustContentStore.loadWardrobeSelection(gameHome, wardrobeKey)
                    sel.mutator()
                    RustContentStore.saveWardrobeSelection(gameHome, wardrobeKey, sel)
                }.onFailure { submitFailure(it) }
            }
            reloadCounter++
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val kind = if (showCapes) "cape" else "skin"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("Could not read the selected file")
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    val valid = if (kind == "cape") {
                        bounds.outWidth == 64 && bounds.outHeight == 32
                    } else {
                        bounds.outWidth == 64 && (bounds.outHeight == 64 || bounds.outHeight == 32)
                    }
                    if (!valid) error("Wrong image size: ${bounds.outWidth}×${bounds.outHeight}")
                    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        ?: error("Not a readable image")
                    val png = ByteArrayOutputStream().also { out ->
                        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                    }.toByteArray()
                    val id = MessageDigest.getInstance("SHA-256").digest(png)
                        .joinToString("") { "%02x".format(it) }
                    val root = RustContentStore.wardrobeRoot(gameHome)
                    val images = File(root, "images").apply { mkdirs() }
                    File(images, "$id.png").writeBytes(png)
                    RustContentStore.saveWardrobeEntry(
                        gameHome,
                        RustContentStore.WardrobeEntry(id, "Skin ${id.take(8)}", kind)
                    )
                    val sel = RustContentStore.loadWardrobeSelection(gameHome, wardrobeKey)
                    if (kind == "skin") sel.skin = id else sel.cape = id
                    RustContentStore.saveWardrobeSelection(gameHome, wardrobeKey, sel)
                    id
                }
            }
            result.onSuccess { reloadCounter++ }.onFailure { submitFailure(it) }
        }
    }

    BaseScreen(
        levels1 = listOf(
            Pair(NestedNavKey.VersionSettings::class.java, mainScreenKey)
        ),
        Triple(NormalNavKey.Versions.RustSkins, versionsScreenKey, false)
    ) { isVisible ->
        val (entries, _) = remember(reloadCounter) {
            RustContentStore.loadWardrobeEntries(gameHome)
        }
        val selection = remember(reloadCounter, wardrobeKey) {
            RustContentStore.loadWardrobeSelection(gameHome, wardrobeKey)
        }
        val skins = entries.filter { it.kind == "skin" }
        val capes = entries.filter { it.kind == "cape" }
        val shown = if (showCapes) capes else skins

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
                            enabled = showCapes,
                            onClick = { showCapes = false }
                        ) {
                            Text(text = stringResource(R.string.rust_skins_skins, skins.size))
                        }
                        OutlinedButton(
                            enabled = !showCapes,
                            onClick = { showCapes = true }
                        ) {
                            Text(text = stringResource(R.string.rust_skins_capes, capes.size))
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        IconTextButton(
                            onClick = { importLauncher.launch(arrayOf("image/*")) },
                            painter = painterResource(R.drawable.ic_add),
                            text = stringResource(
                                if (showCapes) R.string.rust_skins_import_cape
                                else R.string.rust_skins_import_skin
                            )
                        )
                        IconButton(onClick = { reloadCounter++ }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_refresh),
                                contentDescription = stringResource(R.string.generic_refresh)
                            )
                        }
                    }
                    Text(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        text = stringResource(
                            R.string.rust_skins_cloud_profile,
                            currentAccount?.username ?: "Steve"
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                PullToRefreshLayout(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    isRefreshing = false,
                    enabled = true,
                    onRefresh = { reloadCounter++ },
                ) {
                    if (shown.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            ScalingLabel(
                                modifier = Modifier.align(Alignment.Center),
                                text = stringResource(
                                    if (showCapes) R.string.rust_skins_empty_cape
                                    else R.string.rust_skins_empty_skin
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
                            item(key = "appearance_controls") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    FlowRow(
                                        modifier = Modifier.padding(vertical = 4.dp)
                                    ) {
                                        Text(
                                            modifier = Modifier.padding(end = 12.dp),
                                            text = stringResource(R.string.rust_skins_arm_model) + ":",
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                        OutlinedButton(
                                            modifier = Modifier.padding(end = 12.dp),
                                            enabled = selection.slim,
                                            onClick = { saveSelection { slim = false } }
                                        ) {
                                            Text(text = stringResource(R.string.rust_skins_classic))
                                        }
                                        OutlinedButton(
                                            enabled = !selection.slim,
                                            onClick = { saveSelection { slim = true } }
                                        ) {
                                            Text(text = stringResource(R.string.rust_skins_slim))
                                        }
                                    }
                                    FlowRow(
                                        modifier = Modifier.padding(vertical = 4.dp)
                                    ) {
                                        Text(
                                            modifier = Modifier.padding(end = 12.dp),
                                            text = stringResource(R.string.rust_skins_hide_cape),
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                        Switch(
                                            checked = selection.hideCape,
                                            onCheckedChange = { checked ->
                                                saveSelection { hideCape = checked }
                                            }
                                        )
                                        OutlinedButton(
                                            modifier = Modifier.padding(start = 12.dp),
                                            onClick = {
                                                saveSelection {
                                                    skin = null
                                                    cape = null
                                                }
                                            }
                                        ) {
                                            Text(text = stringResource(R.string.rust_skins_use_cloud))
                                        }
                                    }
                                }
                            }
                            items(items = shown, key = { it.id + it.kind }) { entry ->
                                val isSelected = if (showCapes) {
                                    selection.cape == entry.id
                                } else {
                                    selection.skin == entry.id
                                }
                                val iconBytes = remember(entry.id, reloadCounter) {
                                    runCatching {
                                        File(
                                            RustContentStore.wardrobeRoot(gameHome),
                                            "images/${entry.id}.png"
                                        ).readBytes()
                                    }.getOrNull()
                                }
                                RustManagerItemRow(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp),
                                    title = entry.title,
                                    subtitle = if (isSelected) {
                                        stringResource(R.string.rust_skins_selected)
                                    } else {
                                        entry.kind
                                    },
                                    iconBytes = iconBytes,
                                    selected = isSelected,
                                    trailing = {
                                        IconTextButton(
                                            onClick = {
                                                saveSelection {
                                                    if (showCapes) cape = entry.id else skin = entry.id
                                                }
                                            },
                                            painter = painterResource(R.drawable.ic_check),
                                            text = stringResource(R.string.rust_skins_select),
                                            enabled = !isSelected
                                        )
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
                        text = stringResource(
                            R.string.rust_skins_delete_confirm,
                            if (showCapes) "cape" else "skin"
                        )
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pendingDelete = null
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    runCatching {
                                        RustContentStore.removeWardrobeEntry(gameHome, entry)
                                    }.onFailure { submitFailure(it) }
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
