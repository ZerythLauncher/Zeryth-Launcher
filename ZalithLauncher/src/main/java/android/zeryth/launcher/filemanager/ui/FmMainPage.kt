/*
 * Zalith Launcher 2
 * Copyright (C) 2025-2026 MovTery <movtery228@qq.com> and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/gpl-3.0.txt>.
 */

package android.zeryth.launcher.filemanager.ui

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.zeryth.launcher.R
import android.zeryth.launcher.filemanager.config.FmConfig
import android.zeryth.launcher.filemanager.logic.editor.isKnownTextFile
import android.zeryth.launcher.filemanager.logic.entry.FmEntry
import android.zeryth.launcher.filemanager.logic.ops.ConflictResolution
import android.zeryth.launcher.filemanager.os.FmLog
import android.zeryth.launcher.filemanager.ui.components.FmIcons
import android.zeryth.launcher.filemanager.ui.components.fmSwipeTrigger
import android.zeryth.launcher.filemanager.ui.components.rememberFmSwipeTriggerState
import android.zeryth.launcher.filemanager.ui.dialogs.FmBulkActionsDialog
import android.zeryth.launcher.filemanager.ui.dialogs.FmCompressDialog
import android.zeryth.launcher.filemanager.ui.dialogs.FmCompressOutputChoiceDialog
import android.zeryth.launcher.filemanager.ui.dialogs.FmConflictDialog
import android.zeryth.launcher.filemanager.ui.dialogs.FmCreateDialog
import android.zeryth.launcher.filemanager.ui.dialogs.FmDeleteConfirmDialog
import android.zeryth.launcher.filemanager.ui.dialogs.FmExtractDialog
import android.zeryth.launcher.filemanager.ui.dialogs.FmExtractPasswordDialog
import android.zeryth.launcher.filemanager.ui.dialogs.FmJumpDialog
import android.zeryth.launcher.filemanager.ui.dialogs.FmPropertyDialog
import android.zeryth.launcher.filemanager.ui.dialogs.FmRenameDialog
import android.zeryth.launcher.filemanager.ui.dialogs.FmSearchResultDialog
import android.zeryth.launcher.filemanager.ui.dialogs.FmSearchSetupDialog
import android.zeryth.launcher.filemanager.ui.dialogs.FmSearchTaskDialog
import android.zeryth.launcher.filemanager.ui.theme.FmAnimations
import android.zeryth.launcher.filemanager.ui.theme.fmBackgroundColor
import android.zeryth.launcher.filemanager.ui.theme.fmCardColor
import android.zeryth.launcher.filemanager.ui.theme.fmOnBackgroundColor
import android.zeryth.launcher.filemanager.ui.theme.fmOnCardColor
import android.zeryth.launcher.filemanager.ui.theme.fmSecondaryTextColor
import android.zeryth.launcher.filemanager.ui.theme.fmSelectionColor
import android.zeryth.launcher.filemanager.viewmodel.DialogIntent
import android.zeryth.launcher.filemanager.viewmodel.FileManagerUiState
import android.zeryth.launcher.filemanager.viewmodel.FileManagerViewModel
import android.zeryth.launcher.filemanager.viewmodel.FmClipboard
import android.zeryth.launcher.filemanager.viewmodel.SearchUiState
import android.zeryth.launcher.filemanager.viewmodel.SortConfig
import android.zeryth.launcher.filemanager.viewmodel.entryPathKey
import android.zeryth.launcher.game.path.getGameHome
import android.zeryth.launcher.path.PathManager
import android.zeryth.launcher.ui.components.CardTitleLayout
import android.zeryth.launcher.ui.components.IconTextButton
import android.zeryth.launcher.ui.components.PullToRefreshLayout
import android.zeryth.launcher.ui.components.SimpleAlertDialog
import android.zeryth.launcher.ui.components.SimpleTextInputField
import android.zeryth.launcher.ui.screens.content.versions.layouts.VersionChunkBackground
import android.zeryth.launcher.utils.file.formatFileSize
import android.zeryth.launcher.utils.formatDate
import kotlinx.coroutines.delay
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.time.Duration.Companion.milliseconds

private sealed interface FmOperation {
    data object None : FmOperation
    data class Create(val folder: Boolean = false) : FmOperation
    data class Jump(val currentPath: String) : FmOperation
    data class Rename(val entry: FmEntry) : FmOperation
    data class Property(val entry: FmEntry) : FmOperation
    data class DeleteConfirm(val count: Int) : FmOperation
    /** 未知格式文件点击编辑时的确认 */
    data class EditConfirm(val entry: FmEntry) : FmOperation
    data object BulkActions : FmOperation
    data object RangeSelectHelp : FmOperation
}

private val SIDEBAR_WIDTH = 180.dp

private val SidebarSlideEnterSpec: FiniteAnimationSpec<IntOffset> =
    tween(320, easing = FastOutSlowInEasing)
private val SidebarSlideExitSpec: FiniteAnimationSpec<IntOffset> =
    tween(280, easing = FastOutSlowInEasing)
private val SectionExpandSpec: FiniteAnimationSpec<IntSize> =
    tween(260, easing = FastOutSlowInEasing)
private val SectionShrinkSpec: FiniteAnimationSpec<IntSize> =
    tween(220, easing = FastOutSlowInEasing)
private val SectionFadeInSpec: FiniteAnimationSpec<Float> =
    tween(200, delayMillis = 50)
private val SectionFadeOutSpec: FiniteAnimationSpec<Float> =
    tween(160)

/**
 * 文件管理器主页面（Old-Zeryth 文件管理器 UI，运行于当前逻辑层之上）
 * @param vm 文件管理器视图模型
 * @param snackHost 全局 Snackbar 宿主
 * @param contentAlpha 返回手势透明度（1 = 完全可见），仅作用于内容区
 * @param onOpenTrash 打开回收站回调
 * @param onOpenEditor 打开文本编辑器回调
 * @param onExit 退出文件管理器回调
 * @param onToggleOrientation 横竖屏切换回调
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FmMainPage(
    vm: FileManagerViewModel,
    snackHost: SnackbarHostState,
    contentAlpha: Animatable<Float, AnimationVector1D>,
    onOpenTrash: () -> Unit,
    onOpenEditor: (Path) -> Unit,
    onExit: () -> Unit,
    onToggleOrientation: () -> Unit
) {
    val uiState by vm.state.collectAsStateWithLifecycle()
    val searchUi by vm.searchUi.collectAsStateWithLifecycle()
    var operation by remember { mutableStateOf<FmOperation>(FmOperation.None) }
    val updateOperation: (FmOperation) -> Unit = { operation = it }
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    // 根目录即本次启动的可访问范围目录；默认入口传入 PathManager.DIR_FILES_EXTERNAL
    val rootDirectory: Path = remember(uiState.rawList?.rootDir) {
        uiState.rawList?.rootDir
            ?: PathManager.DIR_FILES_EXTERNAL.toPath().normalize().toAbsolutePath()
    }
    val currentDirectory: Path = uiState.currentDir ?: rootDirectory

    var sidebarVisible by rememberSaveable { mutableStateOf(true) }
    var gameSectionExpanded by rememberSaveable { mutableStateOf(true) }
    var contentSectionExpanded by rememberSaveable { mutableStateOf(false) }
    var mediaSectionExpanded by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectionMode by rememberSaveable { mutableStateOf(false) }
    var showClipboardDialog by remember { mutableStateOf(false) }

    val selectionActive = selectionMode || uiState.multiSelect

    // 目录变化时退出本地选择模式（逻辑层的多选由导航自动清空）
    LaunchedEffect(currentDirectory) {
        selectionMode = false
    }

    val gameFolder = remember { Paths.get(getGameHome()) }
    val modsFolder = remember(gameFolder) { gameFolder.resolve("mods") }
    val resourcePacksFolder = remember(gameFolder) { gameFolder.resolve("resourcepacks") }
    val screenshotsFolder = remember(gameFolder) { gameFolder.resolve("screenshots") }

    val inModsSubtree = remember(currentDirectory, modsFolder) { currentDirectory.startsWith(modsFolder) }
    val inResourcePacksSubtree = remember(currentDirectory, resourcePacksFolder) { currentDirectory.startsWith(resourcePacksFolder) }
    val inScreenshotsSubtree = remember(currentDirectory, screenshotsFolder) { currentDirectory.startsWith(screenshotsFolder) }
    val inGameRoot = remember(currentDirectory, gameFolder) {
        currentDirectory.startsWith(gameFolder)
    } && !inModsSubtree && !inResourcePacksSubtree && !inScreenshotsSubtree

    // 条目列表由逻辑层排序 / 过滤隐藏项，这里只叠加 Old UI 的即时搜索过滤
    val entries = remember(uiState.visibleEntries, searchQuery) {
        if (searchQuery.isBlank()) uiState.visibleEntries
        else uiState.visibleEntries.filter { it.name.contains(searchQuery, ignoreCase = true) }
    }

    val selectedEntries = remember(uiState.rawList?.entries, uiState.selection) {
        uiState.rawList?.entries?.filter { entryPathKey(it) in uiState.selection } ?: emptyList()
    }
    val singleSelected = selectedEntries.singleOrNull()

    val clipboard = uiState.clipboard

    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()

    val onEntryEdit: (FmEntry) -> Unit = { entry ->
        // 已知文本格式直接进入编辑器，未知格式先弹警告确认
        if (isKnownTextFile(entry.name)) {
            onOpenEditor(entry.path)
        } else {
            updateOperation(FmOperation.EditConfirm(entry))
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackHost) },
        containerColor = fmBackgroundColor(),
        contentColor = fmOnBackgroundColor()
    ) { inner ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner)
                .padding(16.dp)
        ) {
            AnimatedVisibility(
                visible = sidebarVisible,
                enter = slideInHorizontally(SidebarSlideEnterSpec) { -it } +
                    fadeIn(tween(260, delayMillis = 80)),
                exit = fadeOut(tween(160)) +
                    slideOutHorizontally(SidebarSlideExitSpec) { -it }
            ) {
                Row(modifier = Modifier.fillMaxHeight()) {
                    Column(
                        modifier = Modifier
                            .width(SIDEBAR_WIDTH)
                            .fillMaxHeight()
                    ) {
                        SidebarFolderPill(
                            clipboard = clipboard,
                            currentFolderName = currentDirectory.fileName?.toString()
                                ?: stringResource(R.string.fm_game_folder),
                            onClick = {
                                if (clipboard != null) {
                                    showClipboardDialog = true
                                } else {
                                    updateOperation(FmOperation.Jump(currentDirectory.toString()))
                                }
                            }
                        )

                        Spacer(Modifier.height(12.dp))

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                CollapsibleSidebarSection(
                                    title = stringResource(R.string.fm_sidebar_game),
                                    expanded = gameSectionExpanded,
                                    onToggle = { gameSectionExpanded = !gameSectionExpanded }
                                ) {
                                    SidebarNavItem(
                                        icon = R.drawable.ic_folder_outlined,
                                        label = stringResource(R.string.fm_game_folder),
                                        selected = inGameRoot,
                                        onClick = { vm.navigateTo(gameFolder) }
                                    )
                                }

                                Spacer(Modifier.height(4.dp))

                                CollapsibleSidebarSection(
                                    title = stringResource(R.string.fm_sidebar_content),
                                    expanded = contentSectionExpanded,
                                    onToggle = { contentSectionExpanded = !contentSectionExpanded }
                                ) {
                                    SidebarNavItem(
                                        icon = R.drawable.ic_extension_outlined,
                                        label = stringResource(R.string.fm_sidebar_mods),
                                        selected = inModsSubtree,
                                        onClick = { vm.navigateTo(modsFolder) }
                                    )
                                    SidebarNavItem(
                                        icon = R.drawable.ic_folder_zip_outlined,
                                        label = stringResource(R.string.fm_sidebar_resourcepacks),
                                        selected = inResourcePacksSubtree,
                                        onClick = { vm.navigateTo(resourcePacksFolder) }
                                    )
                                }

                                Spacer(Modifier.height(4.dp))

                                CollapsibleSidebarSection(
                                    title = stringResource(R.string.fm_sidebar_media),
                                    expanded = mediaSectionExpanded,
                                    onToggle = { mediaSectionExpanded = !mediaSectionExpanded }
                                ) {
                                    SidebarNavItem(
                                        icon = R.drawable.ic_image_outlined,
                                        label = stringResource(R.string.fm_sidebar_screenshots),
                                        selected = inScreenshotsSubtree,
                                        onClick = { vm.navigateTo(screenshotsFolder) }
                                    )
                                }

                                Spacer(Modifier.height(4.dp))
                            }
                        }

                        // 底部存储信息区块（目录标识、Game data、Storage、进度条及其分隔线）已整体移除
                        Spacer(Modifier.height(8.dp))
                    }

                    Spacer(Modifier.width(12.dp))
                }
            }

            VersionChunkBackground(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                paddingValues = PaddingValues()
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    CardTitleLayout(modifier = Modifier.fillMaxWidth()) {
                        if (selectionActive) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SidebarToggle(
                                    sidebarVisible = sidebarVisible,
                                    onToggle = { sidebarVisible = !sidebarVisible }
                                )
                                IconButton(onClick = {
                                    selectionMode = false
                                    vm.clearSelection()
                                }) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_close),
                                        contentDescription = stringResource(R.string.fm_exit_selection)
                                    )
                                }
                                Text(
                                    text = stringResource(R.string.fm_count_selected, uiState.selection.size),
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = 2.dp),
                                    maxLines = 1
                                )

                                val hasSelection = uiState.selection.isNotEmpty()
                                val singleSelection = uiState.selection.size == 1

                                IconButton(
                                    onClick = {
                                        vm.bulkCut()
                                        vm.clearSelection()
                                        selectionMode = false
                                    },
                                    enabled = hasSelection
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_file_copy_filled),
                                        contentDescription = stringResource(R.string.fm_cut)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        vm.bulkCopy()
                                        vm.clearSelection()
                                        selectionMode = false
                                    },
                                    enabled = hasSelection
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_copy_all_outlined),
                                        contentDescription = stringResource(R.string.generic_copy)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        updateOperation(FmOperation.DeleteConfirm(uiState.selection.size))
                                    },
                                    enabled = hasSelection
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_delete_outlined),
                                        contentDescription = stringResource(R.string.generic_delete)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        singleSelected?.let { updateOperation(FmOperation.Rename(it)) }
                                    },
                                    enabled = singleSelection
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_edit_outlined),
                                        contentDescription = stringResource(R.string.generic_rename)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        singleSelected?.let { updateOperation(FmOperation.Property(it)) }
                                    },
                                    enabled = singleSelection
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_info_outlined),
                                        contentDescription = stringResource(R.string.fm_property)
                                    )
                                }
                                IconButton(onClick = { vm.selectAll() }) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_select_all),
                                        contentDescription = stringResource(R.string.fm_select_all)
                                    )
                                }
                                IconButton(
                                    onClick = { vm.clearSelection() },
                                    enabled = hasSelection
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_deselect),
                                        contentDescription = stringResource(R.string.fm_clear_selection)
                                    )
                                }
                                IconButton(onClick = {
                                    updateOperation(FmOperation.RangeSelectHelp)
                                }) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_swipe),
                                        contentDescription = stringResource(R.string.fm_range_select_help)
                                    )
                                }
                                IconButton(
                                    onClick = { vm.bulkCompress() },
                                    enabled = hasSelection
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_archive_filled),
                                        contentDescription = stringResource(R.string.fm_archive)
                                    )
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp)
                                    .padding(top = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SidebarToggle(
                                    sidebarVisible = sidebarVisible,
                                    onToggle = { sidebarVisible = !sidebarVisible }
                                )

                                FmSortMenu(
                                    sortConfig = uiState.sortConfig,
                                    onSortChange = { vm.setSortConfig(it) }
                                )

                                SimpleTextInputField(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = 4.dp),
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    hint = {
                                        Text(
                                            text = stringResource(R.string.fm_search_files),
                                            style = TextStyle(
                                                color = LocalContentColor.current,
                                                fontSize = 12.sp
                                            )
                                        )
                                    },
                                    color = fmCardColor(),
                                    contentColor = fmOnCardColor(),
                                    singleLine = true
                                )

                                IconButton(
                                    onClick = { vm.showSearchDialog() },
                                    enabled = !searchUi.running
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_search),
                                        contentDescription = stringResource(R.string.generic_search)
                                    )
                                }

                                IconButton(onClick = { selectionMode = true }) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_select_all),
                                        contentDescription = stringResource(R.string.fm_selection_mode)
                                    )
                                }

                                if (clipboard != null) {
                                    TextButton(onClick = { vm.requestPaste() }) {
                                        Text(
                                            if (clipboard.isCut) stringResource(R.string.fm_move_here)
                                            else stringResource(R.string.fm_paste_here)
                                        )
                                    }
                                }

                                Spacer(Modifier.width(6.dp))

                                IconTextButton(
                                    onClick = { updateOperation(FmOperation.Create(folder = true)) },
                                    painter = painterResource(R.drawable.ic_folder_outlined),
                                    text = stringResource(R.string.fm_new_folder)
                                )
                                IconTextButton(
                                    onClick = { updateOperation(FmOperation.Create(folder = false)) },
                                    painter = painterResource(R.drawable.ic_article_outlined),
                                    text = stringResource(R.string.fm_new_file)
                                )
                                IconTextButton(
                                    onClick = { vm.showImportFilesDialog() },
                                    painter = painterResource(R.drawable.ic_upload),
                                    text = stringResource(R.string.fm_import)
                                )
                                IconButton(onClick = { vm.refresh() }) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_refresh),
                                        contentDescription = stringResource(R.string.generic_refresh)
                                    )
                                }
                                FmOverflowMenu(
                                    showHidden = uiState.showHidden,
                                    onImportDir = { vm.showImportDirDialog() },
                                    onBrowseExternal = { vm.browseInExternalManager() },
                                    onToggleHidden = { vm.toggleHidden() },
                                    onOpenTrash = onOpenTrash,
                                    onToggleOrientation = onToggleOrientation,
                                    onExit = onExit
                                )
                            }
                        }
                    }

                    FmBreadcrumb(
                        rootDirectory = rootDirectory,
                        currentDirectory = currentDirectory,
                        canNavigateBack = uiState.canNavigateBack,
                        canNavigateForward = uiState.canNavigateForward,
                        onBack = { vm.back() },
                        onForward = { vm.forward() },
                        onParent = { vm.goParent() },
                        onNavigate = { vm.navigateTo(it) }
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .graphicsLayer { alpha = contentAlpha.value }
                    ) {
                        FmContent(
                            entries = entries,
                            loading = uiState.rawList == null ||
                                (uiState.refreshing && uiState.rawList?.currentDir != uiState.currentDir),
                            refreshing = uiState.refreshing,
                            selection = uiState.selection,
                            selectionActive = selectionActive,
                            highlightPath = uiState.locateHighlightPath,
                            searchQuery = searchQuery,
                            isLandscape = isLandscape,
                            listState = listState,
                            gridState = gridState,
                            onRefresh = { vm.refresh() },
                            onConsumeHighlight = { vm.consumeLocateHighlight() },
                            onClick = { entry ->
                                if (selectionActive) {
                                    vm.toggleSelection(entry)
                                } else if (entry.isDirectory) {
                                    vm.enterDirectory(entry)
                                } else {
                                    onEntryEdit(entry)
                                }
                            },
                            onLongClick = { entry ->
                                if (uiState.multiSelect) {
                                    updateOperation(FmOperation.BulkActions)
                                } else {
                                    selectionMode = true
                                    vm.toggleSelection(entry)
                                }
                            },
                            onSwipeTrigger = { vm.swipeRangeSelect(it) },
                            onEdit = onEntryEdit,
                            onRename = { updateOperation(FmOperation.Rename(it)) },
                            onProperty = { updateOperation(FmOperation.Property(it)) },
                            onExtract = { vm.showExtract(it) },
                            onShare = { vm.showShare(it) },
                            onCompress = { vm.compressEntry(it) },
                            onCopy = { vm.copyEntry(it) },
                            onCut = { vm.cutEntry(it) },
                            onDelete = { entry ->
                                vm.stageSingleDelete(entry)
                                updateOperation(FmOperation.DeleteConfirm(1))
                            }
                        )
                    }
                }
            }
        }
    }

    // 对话框宿主：搜索、压缩、解压、导入、粘贴冲突、新建、跳转、重命名、属性、删除、批量操作、编辑器确认
    FmMainDialogs(
        vm = vm,
        uiState = uiState,
        searchUi = searchUi,
        operation = operation,
        updateOperation = updateOperation,
        onOpenEditor = onOpenEditor
    )

    if (showClipboardDialog && clipboard != null) {
        FmClipboardDialog(
            clipboard = clipboard,
            destination = currentDirectory,
            onDismiss = { showClipboardDialog = false },
            onPaste = { vm.requestPaste() }
        )
    }
}

/** 侧边栏折叠区块标题 */
@Composable
private fun CollapsibleSidebarSection(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit
) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .clickable(onClick = onToggle)
                .padding(start = 16.dp, end = 8.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall.copy(
                    letterSpacing = 1.sp,
                    fontWeight = FontWeight.Medium
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
            )

            val chevronRotation by animateFloatAsState(
                targetValue = if (expanded) -90f else 180f,
                animationSpec = tween(240, easing = FastOutSlowInEasing),
                label = "chevron_$title"
            )
            Icon(
                painter = painterResource(R.drawable.ic_arrow_back),
                contentDescription = title,
                modifier = Modifier
                    .size(14.dp)
                    .graphicsLayer { rotationZ = chevronRotation },
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
            )
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(
                animationSpec = SectionExpandSpec,
                expandFrom = Alignment.Top
            ) + fadeIn(SectionFadeInSpec),
            exit = shrinkVertically(
                animationSpec = SectionShrinkSpec,
                shrinkTowards = Alignment.Top
            ) + fadeOut(SectionFadeOutSpec)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                content()
            }
        }
    }
}

/** 侧边栏导航项 */
@Composable
private fun SidebarNavItem(
    icon: Int,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val backgroundColor by animateColorAsState(
        targetValue = if (selected)
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)
        else Color.Transparent,
        animationSpec = tween(220),
        label = "navBg_$label"
    )
    val accentColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        animationSpec = tween(220),
        label = "navAccent_$label"
    )
    val contentColor =
        if (selected) MaterialTheme.colorScheme.primary else LocalContentColor.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(backgroundColor)
            .combinedClickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .padding(start = 4.dp)
                .width(3.dp)
                .height(20.dp)
                .clip(RoundedCornerShape(50))
                .background(accentColor)
        )
        Spacer(Modifier.width(9.dp))
        Icon(
            painter = painterResource(id = icon),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = contentColor
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
            ),
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

/** 侧边栏顶部“当前目录 / 剪贴板”胶囊 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SidebarFolderPill(
    clipboard: FmClipboard?,
    currentFolderName: String,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        elevation = CardDefaults.cardElevation(2.dp),
        onClick = onClick
    ) {
        Crossfade(
            targetState = clipboard,
            label = "sidebar_pill_crossfade"
        ) { cb ->
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (cb != null) {
                    Icon(
                        painter = painterResource(
                            if (cb.isCut) R.drawable.ic_file_copy_filled
                            else R.drawable.ic_copy_all_outlined
                        ),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = stringResource(R.string.fm_clipboard),
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = stringResource(
                                if (cb.isCut) R.string.fm_clipboard_cut
                                else R.string.fm_clipboard_copied,
                                cb.sources.size
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    Icon(
                        painter = painterResource(R.drawable.ic_folder_outlined),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = stringResource(R.string.fm_current_folder),
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1
                        )
                        Text(
                            text = currentFolderName,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/** 侧边栏显示 / 隐藏按钮 */
@Composable
private fun SidebarToggle(
    sidebarVisible: Boolean,
    onToggle: () -> Unit
) {
    IconButton(onClick = onToggle) {
        Icon(
            painter = painterResource(
                if (sidebarVisible) R.drawable.ic_menu_open else R.drawable.ic_menu
            ),
            contentDescription = if (sidebarVisible)
                stringResource(R.string.fm_sidebar_hide)
            else stringResource(R.string.fm_sidebar_show)
        )
    }
}

/** 排序下拉菜单 */
@Composable
private fun FmSortMenu(
    sortConfig: SortConfig,
    onSortChange: (SortConfig) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                painter = painterResource(R.drawable.ic_sort),
                contentDescription = stringResource(R.string.sort_by)
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = MaterialTheme.shapes.large,
            shadowElevation = 3.dp
        ) {
            SortFieldItem(
                labelRes = R.string.fm_sort_name,
                selected = sortConfig.field == FmConfig.SortField.NAME,
                onClick = { onSortChange(sortConfig.copy(field = FmConfig.SortField.NAME)) }
            )
            SortFieldItem(
                labelRes = R.string.fm_sort_size,
                selected = sortConfig.field == FmConfig.SortField.SIZE,
                onClick = { onSortChange(sortConfig.copy(field = FmConfig.SortField.SIZE)) }
            )
            SortFieldItem(
                labelRes = R.string.fm_sort_modified,
                selected = sortConfig.field == FmConfig.SortField.MODIFIED,
                onClick = { onSortChange(sortConfig.copy(field = FmConfig.SortField.MODIFIED)) }
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.fm_sort_ascending)) },
                trailingIcon = {
                    Row {
                        Spacer(Modifier.width(12.dp))
                        Checkbox(
                            checked = sortConfig.ascending,
                            onCheckedChange = { onSortChange(sortConfig.copy(ascending = it)) }
                        )
                    }
                },
                onClick = { onSortChange(sortConfig.copy(ascending = !sortConfig.ascending)) }
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.fm_sort_folder_first)) },
                trailingIcon = {
                    Row {
                        Spacer(Modifier.width(12.dp))
                        Checkbox(
                            checked = sortConfig.folderFirst,
                            onCheckedChange = { onSortChange(sortConfig.copy(folderFirst = it)) }
                        )
                    }
                },
                onClick = { onSortChange(sortConfig.copy(folderFirst = !sortConfig.folderFirst)) }
            )
        }
    }
}

@Composable
private fun SortFieldItem(
    labelRes: Int,
    selected: Boolean,
    onClick: () -> Unit
) {
    DropdownMenuItem(
        text = { Text(stringResource(labelRes)) },
        trailingIcon = {
            if (selected) {
                Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = null
                )
            }
        },
        onClick = onClick
    )
}

/** 工具栏溢出菜单：保留当前逻辑层中 Old UI 没有入口的操作 */
@Composable
private fun FmOverflowMenu(
    showHidden: Boolean,
    onImportDir: () -> Unit,
    onBrowseExternal: () -> Unit,
    onToggleHidden: () -> Unit,
    onOpenTrash: () -> Unit,
    onToggleOrientation: () -> Unit,
    onExit: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                painter = painterResource(R.drawable.ic_more_vert),
                contentDescription = stringResource(R.string.generic_more)
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = MaterialTheme.shapes.large,
            shadowElevation = 3.dp
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.fm_import_dir)) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_create_new_folder_filled),
                        contentDescription = null
                    )
                },
                onClick = {
                    expanded = false
                    onImportDir()
                }
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.fm_browse_external)) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_document_search_filled),
                        contentDescription = null
                    )
                },
                onClick = {
                    expanded = false
                    onBrowseExternal()
                }
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.fm_show_hidden)) },
                trailingIcon = {
                    Row {
                        Spacer(Modifier.width(12.dp))
                        Checkbox(
                            checked = showHidden,
                            onCheckedChange = { onToggleHidden() }
                        )
                    }
                },
                onClick = onToggleHidden
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.fm_trash)) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_delete_filled),
                        contentDescription = null
                    )
                },
                onClick = {
                    expanded = false
                    onOpenTrash()
                }
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.fm_toggle_orientation)) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_mobile_rotate_filled),
                        contentDescription = null
                    )
                },
                onClick = {
                    expanded = false
                    onToggleOrientation()
                }
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.fm_exit)) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_exit_to_app),
                        contentDescription = null
                    )
                },
                onClick = {
                    expanded = false
                    onExit()
                }
            )
        }
    }
}

/** 路径面包屑：后退 / 前进 / 上一级 / 分段跳转 */
@Composable
private fun FmBreadcrumb(
    rootDirectory: Path,
    currentDirectory: Path,
    canNavigateBack: Boolean,
    canNavigateForward: Boolean,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onParent: () -> Unit,
    onNavigate: (Path) -> Unit
) {
    val breadcrumbSegments = remember(currentDirectory, rootDirectory) {
        runCatching { rootDirectory.relativize(currentDirectory).map { it.toString() } }
            .getOrDefault(emptyList<String>())
    }
    val atRoot = remember(currentDirectory, rootDirectory) {
        currentDirectory == rootDirectory
    }
    val breadcrumbScrollState = rememberScrollState()
    LaunchedEffect(currentDirectory) {
        breadcrumbScrollState.animateScrollTo(Int.MAX_VALUE)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onBack,
            enabled = canNavigateBack,
            modifier = Modifier.size(36.dp)
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_keyboard_arrow_left),
                contentDescription = stringResource(R.string.fm_nav_back),
                modifier = Modifier.size(18.dp)
            )
        }
        IconButton(
            onClick = onForward,
            enabled = canNavigateForward,
            modifier = Modifier.size(36.dp)
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_keyboard_arrow_right),
                contentDescription = stringResource(R.string.fm_nav_forward),
                modifier = Modifier.size(18.dp)
            )
        }

        AnimatedVisibility(
            visible = !atRoot,
            enter = fadeIn(tween(180)) + expandHorizontally(
                animationSpec = tween(200, easing = FastOutSlowInEasing),
                expandFrom = Alignment.Start
            ),
            exit = fadeOut(tween(140)) + shrinkHorizontally(
                animationSpec = tween(180, easing = FastOutSlowInEasing),
                shrinkTowards = Alignment.Start
            )
        ) {
            IconButton(
                onClick = onParent,
                modifier = Modifier
                    .padding(start = 4.dp)
                    .size(36.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_back),
                    contentDescription = stringResource(R.string.fm_up_one_folder),
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer { rotationZ = 90f }
                )
            }
        }

        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(breadcrumbScrollState)
                .padding(start = 4.dp, end = 12.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = { onNavigate(rootDirectory) },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(
                    text = rootDirectory.fileName?.toString() ?: rootDirectory.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    softWrap = false
                )
            }
            breadcrumbSegments.forEachIndexed { index, segment ->
                val isLast = index == breadcrumbSegments.lastIndex
                Text(
                    text = " \u203A ",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    maxLines = 1,
                    softWrap = false
                )
                if (!isLast) {
                    val target = breadcrumbSegments.take(index + 1)
                        .fold(rootDirectory) { acc, name -> acc.resolve(name) }
                    TextButton(
                        onClick = { onNavigate(target) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = segment,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                } else {
                    Text(
                        text = segment,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.SemiBold
                        ),
                        modifier = Modifier.padding(horizontal = 4.dp),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

/** 文件列表内容区：加载中 / 空目录 / 列表（横屏为网格） */
@Composable
private fun FmContent(
    entries: List<FmEntry>,
    loading: Boolean,
    refreshing: Boolean,
    selection: Set<String>,
    selectionActive: Boolean,
    highlightPath: Path?,
    searchQuery: String,
    isLandscape: Boolean,
    listState: LazyListState,
    gridState: LazyGridState,
    onRefresh: () -> Unit,
    onConsumeHighlight: () -> Unit,
    onClick: (FmEntry) -> Unit,
    onLongClick: (FmEntry) -> Unit,
    onSwipeTrigger: (FmEntry) -> Unit,
    onEdit: (FmEntry) -> Unit,
    onRename: (FmEntry) -> Unit,
    onProperty: (FmEntry) -> Unit,
    onExtract: (FmEntry) -> Unit,
    onShare: (FmEntry) -> Unit,
    onCompress: (FmEntry) -> Unit,
    onCopy: (FmEntry) -> Unit,
    onCut: (FmEntry) -> Unit,
    onDelete: (FmEntry) -> Unit
) {
    // 定位高亮：自动滚动到目标项，短暂停留后清除
    val highlightKey = highlightPath?.normalize()?.toAbsolutePath()?.toString()
    val highlightIndex = highlightKey?.let { key -> entries.indexOfFirst { entryPathKey(it) == key } }
    LaunchedEffect(highlightKey, highlightIndex) {
        if (highlightIndex != null && highlightIndex >= 0) {
            if (isLandscape) {
                gridState.scrollToItem(highlightIndex)
            } else {
                listState.animateScrollToItem(highlightIndex)
            }
            delay(FmAnimations.LOCATE_HIGHLIGHT_MS.milliseconds)
            onConsumeHighlight()
        }
    }

    PullToRefreshLayout(
        modifier = Modifier.fillMaxSize(),
        isRefreshing = false,
        enabled = !refreshing,
        onRefresh = onRefresh
    ) {
        when {
            loading -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(36.dp))
                }
            }

            entries.isEmpty() -> {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_folder_outlined),
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = LocalContentColor.current.copy(alpha = 0.35f)
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (searchQuery.isBlank()) stringResource(R.string.fm_no_files)
                        else stringResource(R.string.fm_no_matching_files),
                        style = MaterialTheme.typography.titleSmall
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (searchQuery.isBlank())
                            stringResource(R.string.fm_import_files_hint)
                        else stringResource(R.string.fm_try_different_search),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    )
                }
            }

            isLandscape -> {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Adaptive(minSize = 280.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(all = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(entries, key = { _, entry -> entry.path.toString() }) { _, entry ->
                        FmEntryRow(
                            entry = entry,
                            selectionActive = selectionActive,
                            isSelected = entryPathKey(entry) in selection,
                            highlighted = highlightKey == entryPathKey(entry),
                            onClick = { onClick(entry) },
                            onLongClick = { onLongClick(entry) },
                            onSwipeTrigger = { onSwipeTrigger(entry) },
                            onEdit = { onEdit(entry) },
                            onRename = { onRename(entry) },
                            onProperty = { onProperty(entry) },
                            onExtract = { onExtract(entry) },
                            onShare = { onShare(entry) },
                            onCompress = { onCompress(entry) },
                            onCopy = { onCopy(entry) },
                            onCut = { onCut(entry) },
                            onDelete = { onDelete(entry) }
                        )
                    }
                }
            }

            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(entries, key = { entry -> entry.path.toString() }) { entry ->
                        FmEntryRow(
                            entry = entry,
                            selectionActive = selectionActive,
                            isSelected = entryPathKey(entry) in selection,
                            highlighted = highlightKey == entryPathKey(entry),
                            onClick = { onClick(entry) },
                            onLongClick = { onLongClick(entry) },
                            onSwipeTrigger = { onSwipeTrigger(entry) },
                            onEdit = { onEdit(entry) },
                            onRename = { onRename(entry) },
                            onProperty = { onProperty(entry) },
                            onExtract = { onExtract(entry) },
                            onShare = { onShare(entry) },
                            onCompress = { onCompress(entry) },
                            onCopy = { onCopy(entry) },
                            onCut = { onCut(entry) },
                            onDelete = { onDelete(entry) }
                        )
                    }
                }
            }
        }

        // 刷新进行中，全屏透明输入拦截层
        if (refreshing) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent().changes.forEach { it.consume() }
                            }
                        }
                    }
            )
        }
    }
}

/** 单条目行：Old 布局 + 当前逻辑层的全部条目操作 */
@Composable
private fun FmEntryRow(
    entry: FmEntry,
    selectionActive: Boolean,
    isSelected: Boolean,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onSwipeTrigger: () -> Unit,
    onEdit: () -> Unit,
    onRename: () -> Unit,
    onProperty: () -> Unit,
    onExtract: () -> Unit,
    onShare: () -> Unit,
    onCompress: () -> Unit,
    onCopy: () -> Unit,
    onCut: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val swipeState = rememberFmSwipeTriggerState()
    val scale = remember { Animatable(0.95f) }
    LaunchedEffect(Unit) {
        scale.animateTo(targetValue = 1f, animationSpec = tween(220))
    }
    val contentAlpha by animateFloatAsState(if (isSelected) 0.85f else 1f)
    val backgroundColor by animateColorAsState(
        targetValue = if (isSelected || highlighted) fmSelectionColor() else Color.Transparent,
        animationSpec = tween(220),
        label = "entryBg"
    )

    Surface(
        modifier = modifier
            .zIndex(if (swipeState.isDragging) 1f else 0f)
            .fillMaxWidth()
            .graphicsLayer(scaleX = scale.value, scaleY = scale.value)
            .fmSwipeTrigger(
                state = swipeState,
                triggerable = true,
                onTriggered = onSwipeTrigger
            ),
        shape = MaterialTheme.shapes.large,
        color = fmCardColor(),
        contentColor = fmOnCardColor()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(backgroundColor)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AnimatedVisibility(
                visible = selectionActive,
                enter = fadeIn(tween(180)) + expandHorizontally(tween(220)),
                exit = fadeOut(tween(140)) + shrinkHorizontally(tween(180))
            ) {
                Checkbox(
                    checked = isSelected,
                    onCheckedChange = { onClick() },
                    modifier = Modifier.padding(end = 4.dp)
                )
            }

            Box(modifier = Modifier.alpha(contentAlpha)) {
                FmIcons.IconFor(
                    name = entry.name,
                    isDirectory = entry.isDirectory
                )
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (entry.isDirectory) stringResource(R.string.fm_folder)
                    else formatFileSize(entry.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = fmSecondaryTextColor()
                )
            }

            AnimatedVisibility(
                visible = !selectionActive,
                enter = fadeIn(tween(180)),
                exit = fadeOut(tween(140))
            ) {
                Row {
                    IconButton(onClick = onProperty) {
                        Icon(
                            painter = painterResource(R.drawable.ic_info_outlined),
                            contentDescription = stringResource(R.string.fm_property)
                        )
                    }
                    Box {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_more_vert),
                                contentDescription = stringResource(R.string.fm_more_options)
                            )
                        }
                        FmEntryMenu(
                            expanded = menuExpanded,
                            onDismiss = { menuExpanded = false },
                            entry = entry,
                            onEdit = onEdit,
                            onRename = onRename,
                            onProperty = onProperty,
                            onExtract = onExtract,
                            onShare = onShare,
                            onCompress = onCompress,
                            onCopy = onCopy,
                            onCut = onCut,
                            onDelete = onDelete
                        )
                    }
                }
            }
        }
    }
}

/** 条目溢出菜单：覆盖当前逻辑层全部条目操作 */
@Composable
private fun FmEntryMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    entry: FmEntry,
    onEdit: () -> Unit,
    onRename: () -> Unit,
    onProperty: () -> Unit,
    onExtract: () -> Unit,
    onShare: () -> Unit,
    onCompress: () -> Unit,
    onCopy: () -> Unit,
    onCut: () -> Unit,
    onDelete: () -> Unit
) {
    @Composable
    fun MenuItem(
        labelRes: Int,
        iconRes: Int,
        action: () -> Unit,
        modifier: Modifier = Modifier
    ) {
        DropdownMenuItem(
            modifier = modifier,
            text = { Text(stringResource(labelRes)) },
            leadingIcon = {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null
                )
            },
            onClick = {
                onDismiss()
                action()
            }
        )
    }

    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.large,
        shadowElevation = 3.dp
    ) {
        if (entry.archiveType == null) {
            if (entry.isFile) {
                MenuItem(R.string.generic_edit, R.drawable.ic_edit_outlined, onEdit, Modifier.fillMaxWidth())
            }
            Row(Modifier.fillMaxWidth()) {
                MenuItem(R.string.generic_rename, R.drawable.ic_edit_filled, onRename, Modifier.weight(1f))
                MenuItem(R.string.fm_archive, R.drawable.ic_archive_filled, onCompress, Modifier.weight(1f))
            }
        } else {
            MenuItem(R.string.generic_rename, R.drawable.ic_edit_filled, onRename, Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth()) {
                MenuItem(R.string.fm_archive, R.drawable.ic_archive_filled, onCompress, Modifier.weight(1f))
                MenuItem(R.string.fm_extract, R.drawable.ic_unarchive_filled, onExtract, Modifier.weight(1f))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            MenuItem(R.string.generic_copy, R.drawable.ic_content_copy_filled, onCopy, Modifier.weight(1f))
            MenuItem(R.string.fm_cut, R.drawable.ic_drive_file_move_filled, onCut, Modifier.weight(1f))
        }
        if (entry.isFile) {
            MenuItem(R.string.generic_delete, R.drawable.ic_delete_filled, onDelete, Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth()) {
                MenuItem(R.string.fm_property, R.drawable.ic_info_filled, onProperty, Modifier.weight(1f))
                MenuItem(R.string.generic_share, R.drawable.ic_share_filled, onShare, Modifier.weight(1f))
            }
        } else {
            Row(Modifier.fillMaxWidth()) {
                MenuItem(R.string.generic_delete, R.drawable.ic_delete_filled, onDelete, Modifier.weight(1f))
                MenuItem(R.string.generic_share, R.drawable.ic_share_filled, onShare, Modifier.weight(1f))
            }
            MenuItem(R.string.fm_property, R.drawable.ic_info_filled, onProperty, Modifier.fillMaxWidth())
        }
    }
}

/** 剪贴板对话框：Old 布局，粘贴动作交给当前逻辑层（含冲突处理） */
@Composable
private fun FmClipboardDialog(
    clipboard: FmClipboard,
    destination: Path,
    onDismiss: () -> Unit,
    onPaste: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                painter = painterResource(
                    if (clipboard.isCut) R.drawable.ic_file_copy_filled
                    else R.drawable.ic_copy_all_outlined
                ),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                if (clipboard.isCut) stringResource(R.string.fm_clipboard_cut_title)
                else stringResource(R.string.fm_clipboard_copy_title)
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(
                        if (clipboard.isCut) R.string.fm_clipboard_cut
                        else R.string.fm_clipboard_copied,
                        clipboard.sources.size
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                clipboard.sources.take(5).forEach { path ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_description_outlined),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = LocalContentColor.current.copy(alpha = 0.7f)
                        )
                        Text(
                            text = path.fileName?.toString() ?: path.toString(),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                if (clipboard.sources.size > 5) {
                    Text(
                        text = stringResource(R.string.fm_and_more, clipboard.sources.size - 5),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(
                        R.string.fm_clipboard_destination,
                        destination.fileName?.toString() ?: destination.toString()
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onPaste()
                onDismiss()
            }) {
                Text(
                    if (clipboard.isCut) stringResource(R.string.fm_move_here)
                    else stringResource(R.string.fm_paste_here)
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.generic_cancel))
            }
        }
    )
}

/**
 * 对话框宿主：承接当前逻辑层的全部对话框意图与页面级确认框。
 * 该函数沿用当前逻辑层的既有实现，保证功能无缺失。
 */
@Composable
private fun FmMainDialogs(
    vm: FileManagerViewModel,
    uiState: FileManagerUiState,
    searchUi: SearchUiState,
    operation: FmOperation,
    updateOperation: (FmOperation) -> Unit,
    onOpenEditor: (Path) -> Unit
) {
    val intent = uiState.dialogIntent

    fun grantReadPermissions(uris: List<Uri>) {
        val resolver = vm.appContext().contentResolver
        for (uri in uris) {
            runCatching {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }

    // 处理 SAF 选择导入完整目录
    val safDirLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = result.data?.data
        if (uri != null) {
            runCatching {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                vm.appContext().contentResolver.takePersistableUriPermission(uri, flags)
            }.onFailure {
                FmLog.warn("FmMainDialogs", "takePersistableUriPermission failed for $uri", it)
            }
            when (intent) {
                DialogIntent.CompressOutputPick -> vm.onCompressOutputPicked(uri)
                DialogIntent.ExtractOutputPick -> vm.onExtractOutputPicked(uri)
                DialogIntent.ImportDir -> vm.onImportDir(uri)
                else -> Unit
            }
        } else {
            when (intent) {
                DialogIntent.CompressOutputPick -> vm.onCompressOutputPickedCancelled()
                DialogIntent.ExtractOutputPick -> vm.onExtractOutputPickedCancelled()
                DialogIntent.ImportDir -> vm.onImportCancelled()
                else -> Unit
            }
        }
    }

    // 处理 SAF 导入文件
    val safFilesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (data != null) {
            val uris = ArrayList<Uri>()
            val clipData = data.clipData
            if (clipData != null) {
                for (i in 0 until clipData.itemCount) {
                    clipData.getItemAt(i)?.uri?.let { uris.add(it) }
                }
            } else {
                data.data?.let { uris.add(it) }
            }
            grantReadPermissions(uris)
            vm.onImportFiles(uris)
        } else {
            vm.onImportCancelled()
        }
    }
    LaunchedEffect(intent) {
        when (intent) {
            DialogIntent.CompressOutputPick,
            DialogIntent.ExtractOutputPick,
            DialogIntent.ImportDir -> {
                val pickIntent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                    addFlags(
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                    )
                }
                safDirLauncher.launch(pickIntent)
            }
            DialogIntent.ImportFiles -> {
                val pickIntent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                safFilesLauncher.launch(pickIntent)
            }
            else -> Unit
        }
    }

    when (intent) {
        is DialogIntent.Search -> FmSearchSetupDialog(
            initialKeyword = searchUi.lastKeyword,
            onDismiss = { vm.dismissDialog() },
            onSearch = { keyword, caseSensitive -> vm.submitSearch(keyword, caseSensitive) }
        )

        is DialogIntent.SearchTask -> FmSearchTaskDialog(
            searchUi = searchUi,
            onCancel = { vm.cancelCurrentTask() }
        )

        is DialogIntent.SearchResult -> FmSearchResultDialog(
            searchUi = searchUi,
            onDismiss = { vm.dismissDialog() },
            onClear = { vm.clearSearch() },
            onResumeSearch = { vm.backToSearchSetup() },
            onSelect = { hit -> vm.navigateToSearchHit(hit) }
        )

        is DialogIntent.CompressSetup -> FmCompressDialog(
            defaultName = intent.defaultName,
            onDismiss = { vm.dismissDialog() },
            onConfirm = { name, options -> vm.onCompressSetupConfirmed(name, intent.sources, options) }
        )

        DialogIntent.CompressOutputChoice -> FmCompressOutputChoiceDialog(
            onDismiss = { vm.dismissDialog() },
            onCurrentDir = { vm.onCompressOutputChoiceCurrent() },
            onSaf = { vm.onCompressOutputChoiceSaf() }
        )

        DialogIntent.CompressOutputPick -> {
            // SAF 选择器已由 LaunchedEffect 启动
        }

        is DialogIntent.CompressConflict -> FmConflictDialog(
            conflictName = intent.fileName,
            totalConflicts = 1,
            onSkip = { vm.resolveCompressConflict(ConflictResolution.SKIP) },
            onOverwrite = { vm.resolveCompressConflict(ConflictResolution.OVERWRITE) },
            onKeepBoth = { vm.resolveCompressConflict(ConflictResolution.KEEP_BOTH) }
        )

        is DialogIntent.ExtractSetup -> FmExtractDialog(
            archiveName = intent.archiveName,
            onDismiss = { vm.dismissDialog() },
            onConfirm = { independent -> vm.onExtractSetupConfirmed(independent) }
        )

        is DialogIntent.ExtractPassword -> FmExtractPasswordDialog(
            errorText = intent.errorText,
            onDismiss = { vm.dismissDialog() },
            onConfirm = { password -> vm.onExtractPasswordConfirmed(password) }
        )

        DialogIntent.ExtractOutputChoice -> FmCompressOutputChoiceDialog(
            onDismiss = { vm.dismissDialog() },
            onCurrentDir = { vm.onExtractOutputChoiceCurrent() },
            onSaf = { vm.onExtractOutputChoiceSaf() }
        )

        DialogIntent.ExtractOutputPick -> {
            // SAF 选择器已由 LaunchedEffect 启动
        }

        is DialogIntent.ExtractConflict -> FmConflictDialog(
            conflictName = intent.name,
            totalConflicts = 1,
            onSkip = { vm.resolveExtractConflict(ConflictResolution.SKIP) },
            onOverwrite = { vm.resolveExtractConflict(ConflictResolution.OVERWRITE) },
            onKeepBoth = { vm.resolveExtractConflict(ConflictResolution.KEEP_BOTH) }
        )

        DialogIntent.ImportFiles -> {
            // SAF 选择器已由 LaunchedEffect 启动
        }
        DialogIntent.ImportDir -> {
            // SAF 选择器已由 LaunchedEffect 启动
        }

        is DialogIntent.PasteConflict -> {
            val req = intent.request
            val idx = intent.currentIndex
            val conflict = req.conflicts.getOrNull(idx)
            if (conflict == null) {
                vm.dismissDialog()
            } else {
                FmConflictDialog(
                    conflictName = conflict.source.fileName?.toString() ?: "",
                    totalConflicts = req.conflicts.count { it != null },
                    onSkip = { vm.resolvePasteConflict(ConflictResolution.SKIP) },
                    onOverwrite = { vm.resolvePasteConflict(ConflictResolution.OVERWRITE) },
                    onKeepBoth = { vm.resolvePasteConflict(ConflictResolution.KEEP_BOTH) }
                )
            }
        }

        is DialogIntent.TrashRestoreConflict -> {
            // 由回收站页分派
        }

        else -> {}
    }

    when (operation) {
        FmOperation.None -> Unit

        is FmOperation.Create -> FmCreateDialog(
            initialFolder = operation.folder,
            onDismiss = { updateOperation(FmOperation.None) },
            onConfirmFile = { name ->
                vm.submitCreate(name, isFolder = false) { success ->
                    if (success) updateOperation(FmOperation.None)
                }
            },
            onConfirmFolder = { name ->
                vm.submitCreate(name, isFolder = true) { success ->
                    if (success) updateOperation(FmOperation.None)
                }
            }
        )

        is FmOperation.Jump -> FmJumpDialog(
            currentPath = operation.currentPath,
            onDismiss = { updateOperation(FmOperation.None) },
            onConfirm = { target ->
                updateOperation(FmOperation.None)
                vm.submitJump(target)
            }
        )

        is FmOperation.Rename -> FmRenameDialog(
            entry = operation.entry,
            initialName = operation.entry.name,
            isFile = operation.entry.isDirectory.not(),
            onDismiss = { updateOperation(FmOperation.None) },
            onConfirm = { newName ->
                vm.submitRename(operation.entry, newName) {
                    updateOperation(FmOperation.None)
                }
            },
            validate = { _, candidate -> vm.validateRename(operation.entry, candidate) }
        )

        is FmOperation.Property -> {
            val entry = operation.entry
            if (entry.isDirectory) {
                // 启动异步扫描，对话框关闭时停止
                LaunchedEffect(entry.path) {
                    vm.startDirectoryScan(entry.path)
                }
            }
            DisposableEffect(entry.path) {
                onDispose { vm.stopDirectoryScan() }
            }
            val dirScan by vm.dirScan.collectAsStateWithLifecycle()
            FmPropertyDialog(
                name = entry.name,
                path = entry.path.toString(),
                isDirectory = entry.isDirectory,
                sizeText = formatFileSize(entry.size),
                modifiedText = formatDate(entry.modifiedMs),
                dirScan = if (entry.isDirectory) dirScan else null,
                onDismiss = { updateOperation(FmOperation.None) }
            )
        }

        is FmOperation.DeleteConfirm -> FmDeleteConfirmDialog(
            count = operation.count,
            onDismiss = {
                vm.cancelStagedDelete()
                updateOperation(FmOperation.None)
            },
            onConfirm = { toTrash ->
                vm.deleteSelected(toTrash)
                updateOperation(FmOperation.None)
            }
        )

        FmOperation.BulkActions -> FmBulkActionsDialog(
            selectedCount = uiState.selection.size,
            onDismiss = { updateOperation(FmOperation.None) },
            onCopy = {
                vm.bulkCopy()
                updateOperation(FmOperation.None)
            },
            onCut = {
                vm.bulkCut()
                updateOperation(FmOperation.None)
            },
            onDelete = {
                // 批量对话框先关闭，再弹删除确认
                updateOperation(FmOperation.DeleteConfirm(uiState.selection.size))
            },
            onCompress = {
                vm.bulkCompress()
                updateOperation(FmOperation.None)
            }
        )

        FmOperation.RangeSelectHelp -> SimpleAlertDialog(
            title = stringResource(R.string.fm_range_select_help),
            text = stringResource(R.string.fm_range_select_help_text),
            onDismiss = { updateOperation(FmOperation.None) }
        )

        is FmOperation.EditConfirm -> SimpleAlertDialog(
            title = stringResource(R.string.fm_edit_unknown_title),
            text = stringResource(R.string.fm_edit_unknown_message),
            onConfirm = {
                updateOperation(FmOperation.None)
                onOpenEditor(operation.entry.path)
            },
            onDismiss = { updateOperation(FmOperation.None) }
        )
    }
}
