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

package android.zeryth.launcher.ui.components

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.zeryth.launcher.R
import android.zeryth.launcher.game.recorder.RecorderAudioMode
import android.zeryth.launcher.game.recorder.RecorderFrameRate
import android.zeryth.launcher.game.recorder.RecorderQuality
import android.zeryth.launcher.game.recorder.RecorderResolution
import android.zeryth.launcher.ui.screens.content.elements.DisabledAlpha
import android.zeryth.launcher.ui.theme.cardColor
import android.zeryth.launcher.ui.theme.onCardColor
import android.zeryth.launcher.utils.animation.getAnimateTween

private val RecorderResolution.labelRes: Int
    get() = when (this) {
        RecorderResolution.NATIVE -> R.string.recorder_resolution_native
        RecorderResolution.P720 -> R.string.recorder_resolution_720p
        RecorderResolution.P1080 -> R.string.recorder_resolution_1080p
        RecorderResolution.P1440 -> R.string.recorder_resolution_1440p
    }

private val RecorderFrameRate.labelRes: Int
    get() = when (this) {
        RecorderFrameRate.FPS_24 -> R.string.recorder_fps_24
        RecorderFrameRate.FPS_30 -> R.string.recorder_fps_30
        RecorderFrameRate.FPS_60 -> R.string.recorder_fps_60
    }

private val RecorderQuality.labelRes: Int
    get() = when (this) {
        RecorderQuality.LOW -> R.string.recorder_quality_low
        RecorderQuality.MEDIUM -> R.string.recorder_quality_medium
        RecorderQuality.HIGH -> R.string.recorder_quality_high
        RecorderQuality.CUSTOM -> R.string.recorder_quality_custom
    }

private val RecorderAudioMode.labelRes: Int
    get() = when (this) {
        RecorderAudioMode.NONE -> R.string.recorder_audio_none
        RecorderAudioMode.GAME -> R.string.recorder_audio_game
        RecorderAudioMode.GAME_MIC -> R.string.recorder_audio_game_mic
        RecorderAudioMode.MIC -> R.string.recorder_audio_mic
    }

/**
 * Shared recorder preset card used by both the Java game menu recorder page
 * (RecorderMenu.kt) and the Rust hub recorder tab (RustHubContent.kt).
 *
 * Renders ONE card containing four compact dropdown rows in a fixed order:
 * Resolution, Frame rate, Quality, Audio. State is hoisted so both callers
 * keep writing the same [android.zeryth.launcher.game.recorder.RecorderSettings]
 * properties and can react to audio-mode changes for their dependent rows.
 */
@Composable
fun RecorderSettingsCard(
    resolution: RecorderResolution,
    frameRate: RecorderFrameRate,
    quality: RecorderQuality,
    audioMode: RecorderAudioMode,
    onResolutionChange: (RecorderResolution) -> Unit,
    onFrameRateChange: (RecorderFrameRate) -> Unit,
    onQualityChange: (RecorderQuality) -> Unit,
    onAudioModeChange: (RecorderAudioMode) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val contentColor = onCardColor()
    val sdkSupportsGameAudio = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    val dividerColor = contentColor.copy(alpha = 0.12f)

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = cardColor(false),
        contentColor = contentColor
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            RecorderDropdownRow(
                title = stringResource(R.string.recorder_settings_resolution),
                selected = resolution,
                options = RecorderResolution.entries,
                optionLabel = { stringResource(it.labelRes) },
                enabled = enabled,
                onSelect = onResolutionChange
            )
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 16.dp),
                thickness = 1.dp,
                color = dividerColor
            )
            RecorderDropdownRow(
                title = stringResource(R.string.recorder_settings_fps),
                selected = frameRate,
                options = RecorderFrameRate.entries,
                optionLabel = { stringResource(it.labelRes) },
                enabled = enabled,
                onSelect = onFrameRateChange
            )
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 16.dp),
                thickness = 1.dp,
                color = dividerColor
            )
            RecorderDropdownRow(
                title = stringResource(R.string.recorder_settings_quality),
                selected = quality,
                options = listOf(RecorderQuality.LOW, RecorderQuality.MEDIUM, RecorderQuality.HIGH),
                optionLabel = { stringResource(it.labelRes) },
                enabled = enabled,
                onSelect = onQualityChange
            )
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 16.dp),
                thickness = 1.dp,
                color = dividerColor
            )
            RecorderDropdownRow(
                title = stringResource(R.string.recorder_settings_audio),
                selected = audioMode,
                options = RecorderAudioMode.entries,
                optionLabel = { stringResource(it.labelRes) },
                isOptionEnabled = { option ->
                    sdkSupportsGameAudio ||
                        (option != RecorderAudioMode.GAME && option != RecorderAudioMode.GAME_MIC)
                },
                enabled = enabled,
                onSelect = onAudioModeChange
            )
            if (!sdkSupportsGameAudio) {
                Text(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    text = stringResource(R.string.recorder_game_audio_unsupported),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

/**
 * Compact menu-style dropdown row: setting name on the left, current value
 * plus a rotating arrow on the right, expanding inline below the row (same
 * expand/shrink animation as MenuListLayout, without a nested card surface).
 */
@Composable
private fun <T> RecorderDropdownRow(
    title: String,
    selected: T,
    options: List<T>,
    optionLabel: @Composable (T) -> String,
    enabled: Boolean,
    onSelect: (T) -> Unit,
    isOptionEnabled: (T) -> Boolean = { true },
) {
    var expanded by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(if (enabled) 1f else DisabledAlpha)
                .clickable(enabled = enabled) { expanded = !expanded }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                modifier = Modifier.weight(1f),
                text = title,
                style = MaterialTheme.typography.titleSmall
            )
            Text(
                text = optionLabel(selected),
                style = MaterialTheme.typography.bodyMedium
            )
            val rotation by animateFloatAsState(
                targetValue = if (expanded) -180f else 0f,
                animationSpec = getAnimateTween(),
                label = "recorder_dropdown_arrow"
            )
            Icon(
                modifier = Modifier
                    .size(24.dp)
                    .rotate(rotation),
                painter = painterResource(R.drawable.ic_arrow_drop_down_rounded),
                contentDescription = stringResource(
                    if (expanded) R.string.generic_collapse else R.string.generic_expand
                )
            )
        }

        AnimatedVisibility(
            visible = expanded && enabled,
            enter = expandVertically(animationSpec = getAnimateTween()),
            exit = shrinkVertically(animationSpec = getAnimateTween()) + fadeOut(),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                options.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        pair.forEach { option ->
                            val optionEnabled = enabled && isOptionEnabled(option)
                            CheckChip(
                                modifier = Modifier
                                    .weight(1f)
                                    .alpha(if (optionEnabled) 1f else DisabledAlpha),
                                selected = option == selected,
                                onClick = {
                                    expanded = false
                                    if (option != selected) onSelect(option)
                                },
                                enabled = optionEnabled,
                                label = {
                                    Text(
                                        text = optionLabel(option),
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
