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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp)
            .padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SidebarToggleButton(sidebarVisible = sidebarVisible, onToggleSidebar = onToggleSidebar)

        IconButton(onClick = onBack, enabled = uiState.canNavigateBack) {
            Icon(
                painter = painterResource(R.drawable.ic_keyboard_arrow_left),
                contentDescription = stringResource(R.string.fm_nav_back)
            )
        }

        IconButton(onClick = onForward, enabled = uiState.canNavigateForward) {
            Icon(
                painter = painterResource(R.drawable.ic_keyboard_arrow_right),
                contentDescription = stringResource(R.string.fm_nav_forward)
            )
        }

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
                .width(160.dp)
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

        if (uiState.clipboard != null) {
            IconButton(onClick = onPaste) {
                Icon(
                    painter = painterResource(R.drawable.ic_assignment_filled),
                    contentDescription = stringResource(R.string.generic_paste)
                )
            }
        }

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

        IconButton(onClick = onRefresh) {
            Icon(
                painter = painterResource(R.drawable.ic_refresh),
                contentDescription = stringResource(R.string.generic_refresh)
            )
        }

        IconButton(onClick = onToggleOrientation) {
            Icon(
                painter = painterResource(
                    if (isLandscape) R.drawable.ic_fullscreen_exit
                    else R.drawable.ic_mobile_rotate_filled
                ),
                contentDescription = stringResource(R.string.fm_toggle_orientation)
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

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SidebarToggleButton(sidebarVisible = sidebarVisible, onToggleSidebar = onToggleSidebar)

        IconButton(onClick = onCloseSelectionMode) {
            Icon(
                painter = painterResource(R.drawable.ic_close),
                contentDescription = stringResource(R.string.fm_close_selection)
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

        IconButton(onClick = onCut, enabled = hasSelection) {
            Icon(
                painter = painterResource(R.drawable.ic_file_copy_filled),
                contentDescription = stringResource(R.string.fm_cut),
                tint = if (hasSelection) LocalContentColor.current else disabledTint
            )
        }
        IconButton(onClick = onCopy, enabled = hasSelection) {
            Icon(
                painter = painterResource(R.drawable.ic_copy_all_outlined),
                contentDescription = stringResource(R.string.generic_copy),
                tint = if (hasSelection) LocalContentColor.current else disabledTint
            )
        }
        IconButton(onClick = onDelete, enabled = hasSelection) {
            Icon(
                painter = painterResource(R.drawable.ic_delete_outlined),
                contentDescription = stringResource(R.string.generic_delete),
                tint = if (hasSelection) MaterialTheme.colorScheme.error else disabledTint
            )
        }
        IconButton(onClick = onSelectAll) {
            Icon(
                painter = painterResource(R.drawable.ic_select_all),
                contentDescription = stringResource(R.string.fm_select_all)
            )
        }
        IconButton(onClick = onDeselect, enabled = hasSelection) {
            Icon(
                painter = painterResource(R.drawable.ic_deselect),
                contentDescription = stringResource(R.string.fm_clear_selection),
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
