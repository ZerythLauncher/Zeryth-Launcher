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

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import android.zeryth.launcher.R
import android.zeryth.launcher.filemanager.ui.theme.fmSecondaryTextColor
import android.zeryth.launcher.filemanager.viewmodel.RawList
import java.nio.file.Path

/**
 * 面包屑路径轨迹：祖先目录后接当前目录。
 * 根目录时返回仅含根目录的单元素列表。
 */
internal fun fmBreadcrumbTrail(
    rootDir: Path,
    ancestors: List<Path>,
    currentDir: Path
): List<Path> {
    val trail = ancestors.toMutableList()
    if (currentDir != rootDir && trail.firstOrNull() != rootDir) {
        trail.add(0, rootDir)
    }
    trail.add(currentDir)
    return trail
}

/**
 * 路径面包屑：根标签 + 可点击的祖先目录 + 当前目录粗体段，附带返回上级按钮。
 * 仅依赖 [RawList] 数据，不进行任何文件系统或 IO 操作。
 * @param rawList 原始浏览结果，空时安全返回空占位
 * @param canBack 是否显示返回上级按钮（当前目录不是根目录时为 true）
 * @param onNavigate 点击根标签或祖先段时的导航回调
 * @param onGoParent 点击返回上级按钮时的回调
 */
@Composable
fun FmBreadcrumb(
    rawList: RawList?,
    canBack: Boolean,
    onNavigate: (Path) -> Unit,
    onGoParent: () -> Unit,
    modifier: Modifier = Modifier,
    trailingCounts: String? = null
) {
    if (rawList == null) {
        Spacer(modifier = modifier.height(0.dp))
    } else {
        val scrollState = rememberScrollState()
        LaunchedEffect(rawList.currentDir) {
            scrollState.animateScrollTo(Int.MAX_VALUE)
        }
        Row(
            modifier = modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AnimatedVisibility(
                visible = canBack,
                enter = fadeIn(tween(180)) +
                    expandHorizontally(
                        animationSpec = tween(200, easing = FastOutSlowInEasing),
                        expandFrom = Alignment.Start
                    ),
                exit = fadeOut(tween(140)) +
                    shrinkHorizontally(
                        animationSpec = tween(180, easing = FastOutSlowInEasing),
                        shrinkTowards = Alignment.Start
                    )
            ) {
                IconButton(
                    onClick = onGoParent,
                    modifier = Modifier
                        .padding(start = 4.dp)
                        .size(36.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_arrow_back),
                        contentDescription = stringResource(R.string.fm_nav_parent),
                        modifier = Modifier
                            .size(18.dp)
                            .graphicsLayer { rotationZ = 90f }
                    )
                }
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(scrollState)
                    .padding(start = 4.dp, end = 12.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val trail = fmBreadcrumbTrail(
                    rootDir = rawList.rootDir,
                    ancestors = rawList.ancestors,
                    currentDir = rawList.currentDir
                )
                val rootLabel = rawList.rootDir.fileName?.toString()
                    ?: stringResource(R.string.fm_sidebar_root_folder)
                trail.forEachIndexed { index, path ->
                    if (index > 0) {
                        Text(
                            text = " \u203A ",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    val label = if (index == 0) {
                        rootLabel
                    } else {
                        path.fileName?.toString() ?: path.toString()
                    }
                    if (index == trail.lastIndex) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.SemiBold
                            ),
                            modifier = Modifier.padding(horizontal = 4.dp),
                            maxLines = 1,
                            softWrap = false
                        )
                    } else {
                        TextButton(
                            onClick = { onNavigate(path) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            if (trailingCounts != null) {
                Text(
                    text = trailingCounts,
                    style = MaterialTheme.typography.labelSmall,
                    color = fmSecondaryTextColor(),
                    maxLines = 1,
                    modifier = Modifier.padding(end = 12.dp)
                )
            }
        }
    }
}
