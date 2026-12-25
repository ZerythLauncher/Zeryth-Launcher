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

package android.zeryth.launcher.filemanager.ui.components

import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.zeryth.launcher.R
import android.zeryth.launcher.filemanager.config.FmConfig
import android.zeryth.launcher.filemanager.ui.theme.fmItemColor
import android.zeryth.launcher.filemanager.ui.theme.fmOnItemColor
import android.zeryth.launcher.filemanager.viewmodel.FileManagerUiState
import android.zeryth.launcher.filemanager.viewmodel.SortConfig
import android.zeryth.launcher.ui.components.CardTitleLayout
import android.zeryth.launcher.ui.components.IconTextButton
import android.zeryth.launcher.ui.components.SimpleTextInputField

/** 侧边栏宽度低于该阈值时，工具栏进入紧凑模式（次要操作收进更多菜单） */
private val FM_DENSE_COMPACT_WIDTH = 640.dp
/** 面板宽度达到该阈值时才显示带文字的操作按钮 */
private val FM_DENSE_LABEL_WIDTH = 800.dp
/** 多选工具栏进入紧凑模式的阈值 */
private val FM_SELECTION_COMPACT_WIDTH = 480.dp

/**
 * 文件管理器紧凑顶部工具栏（普通模式 / 多选模式）
 */
@Composable
fun FmDenseBar(
    uiState: FileManagerUiState,
    searchEnabled: Boolean,
    filterQuery: String,
    onFilterQueryChange: (String) -> Unit,
    selectionMode: Boolean,
    sidebarVisible: Boolean,
    onToggleSidebar: () -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onSortChange: (SortConfig) -> Unit,
    onToggleSelectionMode: () -> Unit,
    onCloseSelectionMode: () -> Unit,
    onPaste: () -> Unit,
    onNewFolder: () -> Unit,
    onNewFile: () -> Unit,
    onImport: () -> Unit,
    onImportDir: () -> Unit,
    onRefresh: () -> Unit,
    onToggleOrientation: () -> Unit,
    onJump: () -> Unit,
    onSearch: () -> Unit,
    onToggleHidden: () -> Unit,
    onOpenTrash: () -> Unit,
    onBrowseExternal: () -> Unit,
    onExit: () -> Unit,
    onCut: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
    onSelectAll: () -> Unit,
    onDeselect: () -> Unit,
    onCompress: () -> Unit,
    onRangeSelectHelp: () -> Unit,
    onRenameSelected: () -> Unit,
    onPropertySelected: () -> Unit,
    modifier: Modifier = Modifier
) {
    CardTitleLayout(
        modifier = modifier.fillMaxWidth(),
        influencedByBackground = false
    ) {
        if (selectionMode) {
            SelectionRow(
                uiState = uiState,
                sidebarVisible = sidebarVisible,
                onToggleSidebar = onToggleSidebar,
                onCloseSelectionMode = onCloseSelectionMode,
                onCut = onCut,
                onCopy = onCopy,
                onDelete = onDelete,
                onSelectAll = onSelectAll,
                onDeselect = onDeselect,
                onCompress = onCompress,
                onRangeSelectHelp = onRangeSelectHelp,
                onRenameSelected = onRenameSelected,
                onPropertySelected = onPropertySelected
            )
        } else {
            NormalRow(
                uiState = uiState,
                searchEnabled = searchEnabled,
                filterQuery = filterQuery,
                onFilterQueryChange = onFilterQueryChange,
                sidebarVisible = sidebarVisible,
                onToggleSidebar = onToggleSidebar,
                onBack = onBack,
                onForward = onForward,
                onSortChange = onSortChange,
                onToggleSelectionMode = onToggleSelectionMode,
                onPaste = onPaste,
                onNewFolder = onNewFolder,
                onNewFile = onNewFile,
                onImport = onImport,
                onImportDir = onImportDir,
                onRefresh = onRefresh,
                onToggleOrientation = onToggleOrientation,
                onJump = onJump,
                onSearch = onSearch,
                onToggleHidden = onToggleHidden,
                onOpenTrash = onOpenTrash,
                onBrowseExternal = onBrowseExternal,
                onExit = onExit
            )
        }
    }
}

@Composable
private fun SidebarToggleButton(
    sidebarVisible: Boolean,
    onToggleSidebar: () -> Unit
) {
    IconButton(onClick = onToggleSidebar) {
        Icon(
            painter = painterResource(
                if (sidebarVisible) R.drawable.ic_menu_open else R.drawable.ic_menu
            ),
            contentDescription = stringResource(
                if (sidebarVisible) R.string.fm_sidebar_hide else R.string.fm_sidebar_show
            )
        )
    }
}

/** 紧凑的纯图标按钮，用于本应用新增的工具按钮 */
@Composable
private fun CompactIconButton(
    @DrawableRes icon: Int,
    contentDescription: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    tint: Color = LocalContentColor.current
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(40.dp)
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = contentDescription,
            tint = tint
        )
    }
}

@Composable
private fun NormalRow(
    uiState: FileManagerUiState,
    searchEnabled: Boolean,
    filterQuery: String,
    onFilterQueryChange: (String) -> Unit,
    sidebarVisible: Boolean,
    onToggleSidebar: () -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onSortChange: (SortConfig) -> Unit,
    onToggleSelectionMode: () -> Unit,
    onPaste: () -> Unit,
    onNewFolder: () -> Unit,
    onNewFile: () -> Unit,
    onImport: () -> Unit,
    onImportDir: () -> Unit,
    onRefresh: () -> Unit,
    onToggleOrientation: () -> Unit,
    onJump: () -> Unit,
    onSearch: () -> Unit,
    onToggleHidden: () -> Unit,
    onOpenTrash: () -> Unit,
    onBrowseExternal: () -> Unit,
    onExit: () -> Unit
) {
    var sortExpanded by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val compactRow = maxWidth < FM_DENSE_COMPACT_WIDTH
        val showLabels = maxWidth >= FM_DENSE_LABEL_WIDTH

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp)
                .padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SidebarToggleButton(sidebarVisible = sidebarVisible, onToggleSidebar = onToggleSidebar)

            CompactIconButton(
                icon = R.drawable.ic_keyboard_arrow_left,
                contentDescription = stringResource(R.string.fm_nav_back),
                onClick = onBack,
                enabled = uiState.canNavigateBack
            )
            CompactIconButton(
                icon = R.drawable.ic_keyboard_arrow_right,
                contentDescription = stringResource(R.string.fm_nav_forward),
                onClick = onForward,
                enabled = uiState.canNavigateForward
            )

            Box {
                IconButton(onClick = { sortExpanded = true }) {
                    Icon(
                        painter = painterResource(R.drawable.ic_sort),
                        contentDescription = stringResource(R.string.fm_sort)
                    )
                }
                DropdownMenu(
                    expanded = sortExpanded,
                    onDismissRequest = { sortExpanded = false },
                    shape = MaterialTheme.shapes.large,
                    shadowElevation = 3.dp
                ) {
                    SortMenuItem(
                        labelRes = R.string.fm_sort_name,
                        candidate = uiState.sortConfig.copy(field = FmConfig.SortField.NAME),
                        current = uiState.sortConfig,
                        onSortChange = onSortChange
                    )
                    SortMenuItem(
                        labelRes = R.string.fm_sort_size,
                        candidate = uiState.sortConfig.copy(field = FmConfig.SortField.SIZE),
                        current = uiState.sortConfig,
                        onSortChange = onSortChange
                    )
                    SortMenuItem(
                        labelRes = R.string.fm_sort_modified,
                        candidate = uiState.sortConfig.copy(field = FmConfig.SortField.MODIFIED),
                        current = uiState.sortConfig,
                        onSortChange = onSortChange
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.fm_sort_ascending)) },
                        trailingIcon = {
                            Row {
                                Spacer(Modifier.width(12.dp))
                                Checkbox(
                                    checked = uiState.sortConfig.ascending,
                                    onCheckedChange = { onSortChange(uiState.sortConfig.copy(ascending = it)) }
                                )
                            }
                        },
                        onClick = { onSortChange(uiState.sortConfig.copy(ascending = !uiState.sortConfig.ascending)) }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.fm_sort_folder_first)) },
                        trailingIcon = {
                            Row {
                                Spacer(Modifier.width(12.dp))
                                Checkbox(
                                    checked = uiState.sortConfig.folderFirst,
                                    onCheckedChange = { onSortChange(uiState.sortConfig.copy(folderFirst = it)) }
                                )
                            }
                        },
                        onClick = { onSortChange(uiState.sortConfig.copy(folderFirst = !uiState.sortConfig.folderFirst)) }
                    )
                }
            }

            SimpleTextInputField(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 4.dp),
                value = filterQuery,
                onValueChange = onFilterQueryChange,
                hint = {
                    Text(
                        text = stringResource(R.string.fm_filter_hint),
                        style = TextStyle(fontSize = 12.sp)
                    )
                },
                color = fmItemColor(),
                contentColor = fmOnItemColor(),
                influencedByBackground = false,
                singleLine = true
            )

            Spacer(Modifier.width(4.dp))

            IconButton(onClick = onToggleSelectionMode) {
                Icon(
                    painter = painterResource(R.drawable.ic_select_all),
                    contentDescription = stringResource(R.string.fm_selection_mode)
                )
            }

            if (!compactRow) {
                if (uiState.clipboard != null) {
                    CompactIconButton(
                        icon = R.drawable.ic_assignment_filled,
                        contentDescription = stringResource(R.string.generic_paste),
                        onClick = onPaste
                    )
                }

                if (showLabels) {
                    IconTextButton(
                        onClick = onNewFolder,
                        painter = painterResource(R.drawable.ic_folder_outlined),
                        text = stringResource(R.string.fm_new_folder)
                    )
                    IconTextButton(
                        onClick = onNewFile,
                        painter = painterResource(R.drawable.ic_article_outlined),
                        text = stringResource(R.string.fm_new_file_action)
                    )
                    IconTextButton(
                        onClick = onImport,
                        painter = painterResource(R.drawable.ic_upload),
                        text = stringResource(R.string.fm_import)
                    )
                } else {
                    CompactIconButton(
                        icon = R.drawable.ic_folder_outlined,
                        contentDescription = stringResource(R.string.fm_new_folder),
                        onClick = onNewFolder
                    )
                    CompactIconButton(
                        icon = R.drawable.ic_article_outlined,
                        contentDescription = stringResource(R.string.fm_new_file_action),
                        onClick = onNewFile
                    )
                    CompactIconButton(
                        icon = R.drawable.ic_upload,
                        contentDescription = stringResource(R.string.fm_import),
                        onClick = onImport
                    )
                }

                CompactIconButton(
                    icon = R.drawable.ic_refresh,
                    contentDescription = stringResource(R.string.generic_refresh),
                    onClick = onRefresh
                )
                CompactIconButton(
                    icon = if (isLandscape) R.drawable.ic_fullscreen_exit else R.drawable.ic_mobile_rotate_filled,
                    contentDescription = stringResource(R.string.fm_toggle_orientation),
                    onClick = onToggleOrientation
                )
            }

            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(
                        painter = painterResource(R.drawable.ic_more_vert),
                        contentDescription = stringResource(R.string.generic_more)
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    shape = MaterialTheme.shapes.large,
                    shadowElevation = 3.dp
                ) {
                    if (compactRow) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.fm_new_folder)) },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_folder_outlined),
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onNewFolder()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.fm_new_file_action)) },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_article_outlined),
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onNewFile()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.fm_import)) },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_upload),
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onImport()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.generic_refresh)) },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_refresh),
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onRefresh()
                            }
                        )
                        if (uiState.clipboard != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.generic_paste)) },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_assignment_filled),
                                        contentDescription = null
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onPaste()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.fm_toggle_orientation)) },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(
                                        if (isLandscape) R.drawable.ic_fullscreen_exit
                                        else R.drawable.ic_mobile_rotate_filled
                                    ),
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onToggleOrientation()
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.fm_jump_to)) },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_folder_outlined),
                                contentDescription = null
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onJump()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.fm_import_dir)) },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_create_new_folder_filled),
                                contentDescription = null
                            )
                        },
                        onClick = {
                            menuExpanded = false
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
                            menuExpanded = false
                            onBrowseExternal()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.generic_search)) },
                        enabled = searchEnabled,
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_search),
                                contentDescription = null
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onSearch()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.fm_show_hidden)) },
                        trailingIcon = {
                            Row {
                                Spacer(Modifier.width(12.dp))
                                Checkbox(
                                    checked = uiState.showHidden,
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
                            menuExpanded = false
                            onOpenTrash()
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
                            menuExpanded = false
                            onExit()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectionRow(
    uiState: FileManagerUiState,
    sidebarVisible: Boolean,
    onToggleSidebar: () -> Unit,
    onCloseSelectionMode: () -> Unit,
    onCut: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
    onSelectAll: () -> Unit,
    onDeselect: () -> Unit,
    onCompress: () -> Unit,
    onRangeSelectHelp: () -> Unit,
    onRenameSelected: () -> Unit,
    onPropertySelected: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val hasSelection = uiState.selection.isNotEmpty()
    val singleSelection = uiState.selection.size == 1
    val disabledTint = LocalContentColor.current.copy(alpha = 0.38f)

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val compactRow = maxWidth < FM_SELECTION_COMPACT_WIDTH

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp)
                .padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SidebarToggleButton(sidebarVisible = sidebarVisible, onToggleSidebar = onToggleSidebar)

            CompactIconButton(
                icon = R.drawable.ic_close,
                contentDescription = stringResource(R.string.fm_close_selection),
                onClick = onCloseSelectionMode
            )

            Text(
                text = stringResource(R.string.fm_count_selected, uiState.selection.size),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 2.dp),
                maxLines = 1
            )

            CompactIconButton(
                icon = R.drawable.ic_file_copy_filled,
                contentDescription = stringResource(R.string.fm_cut),
                onClick = onCut,
                enabled = hasSelection,
                tint = if (hasSelection) LocalContentColor.current else disabledTint
            )
            CompactIconButton(
                icon = R.drawable.ic_copy_all_outlined,
                contentDescription = stringResource(R.string.generic_copy),
                onClick = onCopy,
                enabled = hasSelection,
                tint = if (hasSelection) LocalContentColor.current else disabledTint
            )
            CompactIconButton(
                icon = R.drawable.ic_delete_outlined,
                contentDescription = stringResource(R.string.generic_delete),
                onClick = onDelete,
                enabled = hasSelection,
                tint = if (hasSelection) MaterialTheme.colorScheme.error else disabledTint
            )

            if (!compactRow) {
                IconButton(onClick = onSelectAll) {
                    Icon(
                        painter = painterResource(R.drawable.ic_select_all),
                        contentDescription = stringResource(R.string.fm_select_all)
                    )
                }
                CompactIconButton(
                    icon = R.drawable.ic_deselect,
                    contentDescription = stringResource(R.string.fm_clear_selection),
                    onClick = onDeselect,
                    enabled = hasSelection,
                    tint = if (hasSelection) LocalContentColor.current else disabledTint
                )
            }

            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(
                        painter = painterResource(R.drawable.ic_more_vert),
                        contentDescription = stringResource(R.string.generic_more)
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    shape = MaterialTheme.shapes.large,
                    shadowElevation = 3.dp
                ) {
                    if (compactRow) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.fm_select_all)) },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_select_all),
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onSelectAll()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.fm_clear_selection)) },
                            enabled = hasSelection,
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_deselect),
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onDeselect()
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.generic_rename)) },
                        enabled = singleSelection,
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_edit_outlined),
                                contentDescription = null
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onRenameSelected()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.fm_property)) },
                        enabled = singleSelection,
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_info_outlined),
                                contentDescription = null
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onPropertySelected()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.fm_archive)) },
                        enabled = hasSelection,
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_archive_filled),
                                contentDescription = null
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onCompress()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.fm_range_select_help)) },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_swipe),
                                contentDescription = null
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onRangeSelectHelp()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun SortMenuItem(
    labelRes: Int,
    candidate: SortConfig,
    current: SortConfig,
    onSortChange: (SortConfig) -> Unit
) {
    DropdownMenuItem(
        text = {
            Text(stringResource(labelRes))
        },
        trailingIcon = {
            if (candidate.field == current.field) {
                Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = null
                )
            }
        },
        onClick = {
            onSortChange(candidate)
        }
    )
}
