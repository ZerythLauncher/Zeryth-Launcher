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

package android.zeryth.launcher.filemanager.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.zeryth.launcher.R
import android.zeryth.launcher.filemanager.ui.components.FmDialogSurface
import android.zeryth.launcher.filemanager.ui.theme.fmSecondaryTextColor
import android.zeryth.launcher.ui.components.ButtonPosition
import android.zeryth.launcher.ui.components.PositionButton
import android.zeryth.launcher.ui.components.PositionFilledTonalButton

/**
 * 冲突处理对话框，提供跳过、覆盖、保留两者三种处理方式
 * @param conflictName 冲突条目名称
 * @param totalConflicts 冲突总数
 * @param onSkip 跳过该冲突项
 * @param onOverwrite 覆盖目标
 * @param onKeepBoth 同时保留两者
 */
@Composable
fun FmConflictDialog(
    conflictName: String,
    totalConflicts: Int,
    onSkip: () -> Unit,
    onOverwrite: () -> Unit,
    onKeepBoth: () -> Unit
) {
    FmDialogSurface(onDismissRequest = onSkip) {
        Text(
            text = stringResource(R.string.fm_conflict_title),
            style = MaterialTheme.typography.titleMedium
        )

        Column(
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.fm_conflict_text, conflictName))

            if (totalConflicts > 1) {
                Text(
                    text = stringResource(R.string.fm_conflict_count, totalConflicts),
                    style = MaterialTheme.typography.bodySmall,
                    color = fmSecondaryTextColor(),
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            PositionButton(
                modifier = Modifier.fillMaxWidth(),
                position = ButtonPosition.Top,
                onClick = onOverwrite
            ) {
                Text(stringResource(R.string.fm_conflict_overwrite))
            }

            PositionButton(
                modifier = Modifier.fillMaxWidth(),
                position = ButtonPosition.Middle,
                onClick = onKeepBoth
            ) {
                Text(stringResource(R.string.fm_conflict_keep_both))
            }

            PositionFilledTonalButton(
                modifier = Modifier.fillMaxWidth(),
                position = ButtonPosition.Bottom,
                onClick = onSkip
            ) {
                Text(stringResource(R.string.settings_gamepad_remapping_skip))
            }
        }
    }
}
