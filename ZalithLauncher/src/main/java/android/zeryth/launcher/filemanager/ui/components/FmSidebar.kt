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

import android.os.StatFs
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.zeryth.launcher.R
import android.zeryth.launcher.filemanager.ui.theme.fmOnItemColor
import android.zeryth.launcher.filemanager.viewmodel.FileManagerUiState
import android.zeryth.launcher.filemanager.viewmodel.FmClipboard
import android.zeryth.launcher.utils.file.formatFileSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path

private val SIDEBAR_WIDTH = 180.dp
private val SHORTCUT_NAMES = listOf("mods", "resourcepacks", "screenshots")

/**
 * 文件管理器侧边栏（仅竖屏宿主）：顶部剪贴板/当前目录卡片、分组导航与分区容量脚注。
 * 所有状态来自 [FileManagerUiState]，所有操作通过回调上抛。
 * @param uiState 文件管理器状态
 * @param onNavigate 点击根目录或快捷入口时的导航回调
 * @param onJump 无剪贴板时点击顶部卡片打开跳转对话框的回调
 * @param onPaste 有剪贴板时点击顶部卡片执行粘贴的回调
 */
@Composable
fun FmSidebar(
    uiState: FileManagerUiState,
    onNavigate: (Path) -> Unit,
    onJump: () -> Unit,
    onPaste: () -> Unit,
    modifier: Modifier = Modifier
) {
    val rootDir = uiState.rawList?.rootDir
    if (rootDir == null) {
        Spacer(modifier = modifier.width(SIDEBAR_WIDTH))
    } else {
        val currentDir = uiState.rawList?.currentDir ?: uiState.currentDir
        val rootLabel = stringResource(R.string.fm_sidebar_root_folder)

        var existingShortcuts by remember(rootDir) { mutableStateOf(emptySet<String>()) }
        LaunchedEffect(rootDir) {
            existingShortcuts = withContext(Dispatchers.IO) {
                SHORTCUT_NAMES.filter { Files.isDirectory(rootDir.resolve(it)) }.toSet()
            }
        }

        var gameSectionExpanded by rememberSaveable { mutableStateOf(true) }
        var contentSectionExpanded by rememberSaveable { mutableStateOf(false) }
        var mediaSectionExpanded by rememberSaveable { mutableStateOf(false) }

        val hasContentShortcuts = "mods" in existingShortcuts || "resourcepacks" in existingShortcuts
        val hasMediaShortcuts = "screenshots" in existingShortcuts

        Column(
            modifier = modifier
                .width(SIDEBAR_WIDTH)
                .fillMaxHeight()
        ) {
            SidebarChipCard(
                clipboard = uiState.clipboard,
                currentDirName = currentDir?.fileName?.toString() ?: rootDir.fileName?.toString(),
                rootLabel = rootLabel,
                onJump = onJump,
                onPaste = onPaste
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
                        title = stringResource(R.string.fm_sidebar_section_game),
                        expanded = gameSectionExpanded,
                        onToggle = { gameSectionExpanded = !gameSectionExpanded }
                    ) {
                        SidebarNavItem(
                            icon = R.drawable.ic_folder_outlined,
                            label = rootDir.fileName?.toString() ?: rootLabel,
                            selected = currentDir == rootDir,
                            onClick = { onNavigate(rootDir) }
                        )
                    }

                    if (hasContentShortcuts) {
                        Spacer(Modifier.height(4.dp))
                        CollapsibleSidebarSection(
                            title = stringResource(R.string.fm_sidebar_section_content),
                            expanded = contentSectionExpanded,
                            onToggle = { contentSectionExpanded = !contentSectionExpanded }
                        ) {
                            if ("mods" in existingShortcuts) {
                                ShortcutNavItem(
                                    rootDir = rootDir,
                                    currentDir = currentDir,
                                    name = "mods",
                                    icon = R.drawable.ic_extension_outlined,
                                    label = stringResource(R.string.fm_shortcut_mods),
                                    onNavigate = onNavigate
                                )
                            }
                            if ("resourcepacks" in existingShortcuts) {
                                ShortcutNavItem(
                                    rootDir = rootDir,
                                    currentDir = currentDir,
                                    name = "resourcepacks",
                                    icon = R.drawable.ic_folder_zip_outlined,
                                    label = stringResource(R.string.fm_shortcut_resourcepacks),
                                    onNavigate = onNavigate
                                )
                            }
                        }
                    }

                    if (hasMediaShortcuts) {
                        Spacer(Modifier.height(4.dp))
                        CollapsibleSidebarSection(
                            title = stringResource(R.string.fm_sidebar_section_media),
                            expanded = mediaSectionExpanded,
                            onToggle = { mediaSectionExpanded = !mediaSectionExpanded }
                        ) {
                            if ("screenshots" in existingShortcuts) {
                                ShortcutNavItem(
                                    rootDir = rootDir,
                                    currentDir = currentDir,
                                    name = "screenshots",
                                    icon = R.drawable.ic_image_outlined,
                                    label = stringResource(R.string.fm_shortcut_screenshots),
                                    onNavigate = onNavigate
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(4.dp))
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
            )

            SidebarStorageFooter(
                rootDir = rootDir,
                refreshKey = uiState.refreshing
            )

            Spacer(Modifier.height(8.dp))
        }
    }
}

/**
 * 顶部卡片：有剪贴板时展示剪贴板状态并点击粘贴，否则展示当前目录并点击跳转
 */
@Composable
private fun SidebarChipCard(
    clipboard: FmClipboard?,
    currentDirName: String?,
    rootLabel: String,
    onJump: () -> Unit,
    onPaste: () -> Unit
) {
    val hasClipboard = clipboard != null
    Card(
        modifier = Modifier.fillMaxWidth(),
        onClick = { if (hasClipboard) onPaste() else onJump() },
        shape = RoundedCornerShape(28.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Crossfade(
            targetState = hasClipboard,
            label = "sidebar_pill_crossfade"
        ) { isClipboardActive ->
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isClipboardActive) {
                    val isCut = clipboard?.isCut == true
                    Icon(
                        painter = painterResource(
                            if (isCut) R.drawable.ic_file_copy_filled
                            else R.drawable.ic_copy_all_outlined
                        ),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = stringResource(R.string.fm_sidebar_clipboard),
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = stringResource(
                                if (isCut) R.string.fm_cut else R.string.generic_copied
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
                            text = stringResource(R.string.fm_sidebar_current_folder),
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1
                        )
                        Text(
                            text = currentDirName ?: rootLabel,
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
                contentDescription = stringResource(
                    if (expanded) R.string.generic_collapse else R.string.generic_expand
                ),
                modifier = Modifier
                    .size(14.dp)
                    .graphicsLayer { rotationZ = chevronRotation },
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(
                animationSpec = tween(260, easing = FastOutSlowInEasing),
                expandFrom = Alignment.Top
            ) + fadeIn(tween(200, delayMillis = 50)),
            exit = shrinkVertically(
                animationSpec = tween(220, easing = FastOutSlowInEasing),
                shrinkTowards = Alignment.Top
            ) + fadeOut(tween(160))
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                content()
            }
        }
    }
}

@Composable
private fun SidebarNavItem(
    @DrawableRes icon: Int,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val backgroundColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)
        } else {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0f)
        },
        animationSpec = tween(220),
        label = "navBg_$label"
    )
    val accentColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.primary.copy(alpha = 0f)
        },
        animationSpec = tween(220),
        label = "navAccent_$label"
    )
    val contentColor = if (selected) MaterialTheme.colorScheme.primary else fmOnItemColor()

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
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp)
        )
    }
}

@Composable
private fun ShortcutNavItem(
    rootDir: Path,
    currentDir: Path?,
    name: String,
    @DrawableRes icon: Int,
    label: String,
    onNavigate: (Path) -> Unit
) {
    val target = remember(rootDir, name) { rootDir.resolve(name) }
    val selected = currentDir != null && currentDir
        .normalize()
        .toAbsolutePath()
        .startsWith(target.normalize().toAbsolutePath())
    SidebarNavItem(
        icon = icon,
        label = label,
        selected = selected,
        onClick = { onNavigate(target) }
    )
}

/**
 * 分区容量脚注：仅读取文件系统分区使用量与总量，不遍历目录树
 */
@Composable
private fun SidebarStorageFooter(
    rootDir: Path,
    refreshKey: Boolean
) {
    var total by remember(rootDir) { mutableLongStateOf(1L) }
    var free by remember(rootDir) { mutableLongStateOf(0L) }

    LaunchedEffect(rootDir, refreshKey) {
        if (!refreshKey) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val stat = StatFs(rootDir.toString())
                    total = stat.blockCountLong.coerceAtLeast(1L)
                    free = stat.availableBlocksLong
                }.onFailure {
                    total = 1L
                    free = 0L
                }
            }
        }
    }

    val used = (total - free).coerceAtLeast(0L)
    val progress = (used.toFloat() / total.toFloat()).coerceIn(0f, 1f)
    val pathText = remember(rootDir) {
        val p = rootDir.toString()
        if (p.length > 28) "\u2026${p.takeLast(26)}" else p
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_folder_outlined),
                contentDescription = null,
                modifier = Modifier.size(11.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            )
            Text(
                text = pathText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.fm_sidebar_storage),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            )
            Text(
                text = "${formatFileSize(used)} / ${formatFileSize(total)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            )
        }

        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(50)),
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f),
            trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
        )
    }
}
