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

package android.zeryth.launcher.ui.screens.game.elements

import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.zeryth.launcher.R
import android.zeryth.launcher.game.recorder.RecorderAudioMode
import android.zeryth.launcher.game.recorder.RecorderFrameRate
import android.zeryth.launcher.game.recorder.RecorderQuality
import android.zeryth.launcher.game.recorder.RecorderResolution
import android.zeryth.launcher.game.recorder.RecorderSettings
import android.zeryth.launcher.game.recorder.RecordingState
import android.zeryth.launcher.ui.AndroidStringText
import android.zeryth.launcher.ui.androidText
import android.zeryth.launcher.ui.components.CheckChip
import android.zeryth.launcher.ui.components.MenuListLayout
import android.zeryth.launcher.ui.components.MenuSliderLayout
import android.zeryth.launcher.ui.components.MenuSwitchButton
import android.zeryth.launcher.ui.components.MenuTextButton
import android.zeryth.launcher.ui.components.OwnOutlinedTextField
import android.zeryth.launcher.ui.components.SimpleTextInputField
import android.zeryth.launcher.ui.components.lazyScrollWithBar
import android.zeryth.launcher.ui.screens.content.elements.DisabledAlpha
import android.zeryth.launcher.ui.theme.cardColor
import android.zeryth.launcher.ui.theme.onCardColor

/** Formats elapsed milliseconds as MM:SS, or HH:MM:SS past an hour. */
fun formatRecorderElapsed(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%02d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}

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

/** True while a session is being prepared or is running. */
private fun RecordingState.isRecorderBusy(): Boolean = when (this) {
    RecordingState.Idle, is RecordingState.Error -> false
    else -> true
}

private fun RecordingState.isRecorderActive(): Boolean =
    this is RecordingState.Preparing ||
        this is RecordingState.Recording ||
        this is RecordingState.Paused

private fun RecordingState.recorderMicEnabled(): Boolean = when (this) {
    is RecordingState.Recording -> micEnabled
    is RecordingState.Paused -> micEnabled
    else -> false
}

@Composable
fun RecorderMenuContent(
    state: RecordingState,
    micAvailable: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onToggleMic: () -> Unit,
    onOpenRecordings: () -> Unit,
    onDismissError: () -> Unit,
    onShowToast: (AndroidStringText, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val color = cardColor(false)
    val contentColor = onCardColor()
    val listState = rememberLazyListState()

    // Settings are persisted immediately; these locals only drive the controls
    // while the sheet is composed (the store is re-read on re-entry).
    var resolution by remember { mutableStateOf(RecorderSettings.resolution) }
    var frameRate by remember { mutableStateOf(RecorderSettings.frameRate) }
    var quality by remember { mutableStateOf(RecorderSettings.quality) }
    var audioMode by remember { mutableStateOf(RecorderSettings.audioMode) }
    var micGain by remember { mutableIntStateOf(RecorderSettings.micGainPercent) }
    var micDefault by remember { mutableStateOf(RecorderSettings.micDefault) }
    var maxDuration by remember { mutableIntStateOf(RecorderSettings.maxDurationMinutes) }
    var countdown by remember { mutableStateOf(RecorderSettings.countdown) }
    var prefix by remember { mutableStateOf(RecorderSettings.filenamePrefix) }

    val sdkSupportsGameAudio = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    val settingsEnabled = !state.isRecorderBusy()
    val active = state.isRecorderActive()
    val micEnabled = state.recorderMicEnabled()

    LazyColumn(
        modifier = modifier.lazyScrollWithBar(listState),
        state = listState,
        contentPadding = PaddingValues(all = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // ── session control ────────────────────────────────────────────────
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (active) {
                        Icon(
                            modifier = Modifier.size(12.dp),
                            painter = painterResource(R.drawable.ic_fiber_manual_record),
                            contentDescription = null,
                            tint = if (state is RecordingState.Paused) {
                                contentColor.copy(alpha = 0.4f)
                            } else {
                                Color.Red
                            }
                        )
                    }
                    Text(
                        modifier = Modifier.weight(1f),
                        text = when (state) {
                            RecordingState.Idle -> stringResource(R.string.recorder_state_idle)
                            RecordingState.Preparing -> stringResource(R.string.recorder_state_preparing)
                            is RecordingState.Recording -> formatRecorderElapsed(state.elapsedMs)
                            is RecordingState.Paused -> formatRecorderElapsed(state.elapsedMs)
                            RecordingState.Finalising -> stringResource(R.string.recorder_state_finalising)
                            is RecordingState.Error -> stringResource(R.string.recorder_state_error)
                        },
                        style = MaterialTheme.typography.titleSmall
                    )
                }

                when (state) {
                    RecordingState.Idle, is RecordingState.Error -> MenuTextButton(
                        modifier = Modifier.fillMaxWidth(),
                        text = stringResource(R.string.recorder_start),
                        onClick = onStart,
                        color = color,
                        contentColor = contentColor,
                    )
                    RecordingState.Preparing, RecordingState.Finalising -> MenuTextButton(
                        modifier = Modifier.fillMaxWidth(),
                        text = stringResource(
                            if (state == RecordingState.Preparing) R.string.recorder_state_preparing
                            else R.string.recorder_state_finalising
                        ),
                        onClick = {},
                        enabled = false,
                        color = color,
                        contentColor = contentColor,
                    )
                    is RecordingState.Recording -> MenuTextButton(
                        modifier = Modifier.fillMaxWidth(),
                        text = stringResource(R.string.recorder_pause),
                        onClick = onPause,
                        color = color,
                        contentColor = contentColor,
                    )
                    is RecordingState.Paused -> MenuTextButton(
                        modifier = Modifier.fillMaxWidth(),
                        text = stringResource(R.string.recorder_resume),
                        onClick = onResume,
                        color = color,
                        contentColor = contentColor,
                    )
                }

                if (active) {
                    MenuTextButton(
                        modifier = Modifier.fillMaxWidth(),
                        text = stringResource(R.string.recorder_stop_and_save),
                        onClick = onStop,
                        color = color,
                        contentColor = contentColor,
                    )
                }

                if (micAvailable && active) {
                    MenuSwitchButton(
                        modifier = Modifier.fillMaxWidth(),
                        text = stringResource(R.string.recorder_mic_toggle),
                        switch = micEnabled,
                        onSwitch = { onToggleMic() },
                        color = color,
                        contentColor = contentColor,
                    )
                }

                val recording = state as? RecordingState.Recording
                if (recording != null && recording.droppedFrames > 0) {
                    Text(
                        text = stringResource(
                            R.string.recorder_dropped_frames,
                            recording.droppedFrames
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                val warning = when (state) {
                    is RecordingState.Recording -> state.warning
                    is RecordingState.Paused -> null
                    else -> null
                }
                if (warning != null) {
                    Text(
                        text = warning,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                val error = state as? RecordingState.Error
                if (error != null) {
                    Text(
                        text = error.message,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    MenuTextButton(
                        modifier = Modifier.fillMaxWidth(),
                        text = stringResource(R.string.recorder_dismiss_error),
                        onClick = onDismissError,
                        color = color,
                        contentColor = contentColor,
                    )
                }
            }
        }

        // ── open recordings ───────────────────────────────────────────────
        item {
            MenuTextButton(
                modifier = Modifier.fillMaxWidth(),
                text = stringResource(R.string.recorder_open_recordings),
                onClick = onOpenRecordings,
                color = color,
                contentColor = contentColor,
            )
        }

        // ── video settings ────────────────────────────────────────────────
        item {
            RecorderChoiceGroup(
                title = stringResource(R.string.recorder_settings_resolution),
                options = RecorderResolution.entries,
                selected = resolution,
                enabled = settingsEnabled,
                label = { stringResource(it.labelRes) },
                onSelect = {
                    resolution = it
                    RecorderSettings.resolution = it
                }
            )
        }
        item {
            RecorderChoiceGroup(
                title = stringResource(R.string.recorder_settings_fps),
                options = RecorderFrameRate.entries,
                selected = frameRate,
                enabled = settingsEnabled,
                label = { stringResource(it.labelRes) },
                onSelect = {
                    frameRate = it
                    RecorderSettings.frameRate = it
                }
            )
        }
        item {
            RecorderChoiceGroup(
                title = stringResource(R.string.recorder_settings_quality),
                options = listOf(RecorderQuality.LOW, RecorderQuality.MEDIUM, RecorderQuality.HIGH),
                selected = quality,
                enabled = settingsEnabled,
                label = { stringResource(it.labelRes) },
                onSelect = {
                    quality = it
                    RecorderSettings.quality = it
                }
            )
        }

        // ── audio settings ───────────────────────────────────────────────
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                RecorderChoiceGroup(
                    title = stringResource(R.string.recorder_settings_audio),
                    options = RecorderAudioMode.entries,
                    selected = audioMode,
                    enabled = settingsEnabled,
                    isOptionEnabled = { option ->
                        sdkSupportsGameAudio ||
                            (option != RecorderAudioMode.GAME && option != RecorderAudioMode.GAME_MIC)
                    },
                    label = { stringResource(it.labelRes) },
                    onSelect = {
                        audioMode = it
                        RecorderSettings.audioMode = it
                    }
                )
                if (!sdkSupportsGameAudio) {
                    Text(
                        modifier = Modifier.padding(horizontal = 8.dp),
                        text = stringResource(R.string.recorder_game_audio_unsupported),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
        if (audioMode != RecorderAudioMode.NONE) {
            item {
                MenuSliderLayout(
                    modifier = Modifier.fillMaxWidth(),
                    title = stringResource(R.string.recorder_settings_mic_gain),
                    value = micGain,
                    valueRange = 0f..200f,
                    enabled = settingsEnabled,
                    onValueChange = { value ->
                        micGain = value
                    },
                    onValueChangeFinished = { value ->
                        RecorderSettings.micGainPercent = value
                    },
                    suffix = "%",
                    color = color,
                    contentColor = contentColor,
                )
            }
        }
        if (audioMode == RecorderAudioMode.GAME) {
            item {
                MenuSwitchButton(
                    modifier = Modifier.fillMaxWidth(),
                    text = stringResource(R.string.recorder_settings_mic_default),
                    switch = micDefault,
                    onSwitch = {
                        micDefault = it
                        RecorderSettings.micDefault = it
                    },
                    enabled = settingsEnabled,
                    color = color,
                    contentColor = contentColor,
                )
            }
        }

        // ── output settings ──────────────────────────────────────────────
        item {
            MenuListLayout(
                modifier = Modifier.fillMaxWidth(),
                title = stringResource(R.string.recorder_settings_max_duration),
                items = listOf(0, 5, 10, 30),
                currentItem = maxDuration,
                enabled = settingsEnabled,
                getItemText = {
                    if (it == 0) stringResource(R.string.recorder_max_duration_off)
                    else stringResource(R.string.recorder_max_duration_minutes, it)
                },
                onItemChange = {
                    maxDuration = it
                    RecorderSettings.maxDurationMinutes = it
                },
                color = color,
                contentColor = contentColor,
            )
        }
        item {
            MenuSwitchButton(
                modifier = Modifier.fillMaxWidth(),
                text = stringResource(R.string.recorder_settings_countdown),
                switch = countdown,
                onSwitch = {
                    countdown = it
                    RecorderSettings.countdown = it
                },
                enabled = settingsEnabled,
                color = color,
                contentColor = contentColor,
            )
        }
        item {
            RecorderTextSetting(
                title = stringResource(R.string.recorder_settings_filename_prefix),
                value = prefix,
                enabled = settingsEnabled,
                onValueChange = {
                    prefix = it
                    RecorderSettings.filenamePrefix = it
                }
            )
        }
        item {
            RecorderFolderSetting(
                enabled = settingsEnabled,
                onShowToast = onShowToast
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> RecorderChoiceGroup(
    title: String,
    options: List<T>,
    selected: T,
    enabled: Boolean,
    onSelect: (T) -> Unit,
    label: @Composable (T) -> String,
    isOptionEnabled: (T) -> Boolean = { true },
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            modifier = Modifier
                .padding(horizontal = 8.dp)
                .alpha(if (enabled) 1f else DisabledAlpha),
            text = title,
            style = MaterialTheme.typography.titleSmall
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            options.forEach { option ->
                CheckChip(
                    selected = option == selected,
                    onClick = { onSelect(option) },
                    enabled = enabled && isOptionEnabled(option),
                    label = {
                        Text(
                            text = label(option),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun RecorderTextSetting(
    title: String,
    value: String,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            modifier = Modifier
                .padding(horizontal = 8.dp)
                .alpha(if (enabled) 1f else DisabledAlpha),
            text = title,
            style = MaterialTheme.typography.titleSmall
        )
        SimpleTextInputField(
            modifier = Modifier.fillMaxWidth(),
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            enabled = enabled,
            influencedByBackground = false,
        )
    }
}

@Composable
private fun RecorderFolderSetting(
    enabled: Boolean,
    onShowToast: (AndroidStringText, Int) -> Unit,
) {
    var folder by remember { mutableStateOf(RecorderSettings.outputFolder) }
    var wasFocused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()

    fun commit() {
        val errorRes = validateRecorderFolder(folder)
        if (errorRes != null) {
            folder = RecorderSettings.outputFolder
            onShowToast(androidText(errorRes), Toast.LENGTH_SHORT)
        } else {
            RecorderSettings.outputFolder = folder
            folder = RecorderSettings.outputFolder
        }
    }

    LaunchedEffect(focused) {
        if (focused) {
            wasFocused = true
        } else if (wasFocused) {
            commit()
        }
    }

    OwnOutlinedTextField(
        modifier = Modifier.fillMaxWidth(),
        value = folder,
        onValueChange = { folder = it },
        enabled = enabled,
        singleLine = true,
        interactionSource = interactionSource,
        label = {
            Text(text = stringResource(R.string.recorder_settings_output_folder))
        },
        supportingText = {
            Text(
                text = stringResource(R.string.recorder_settings_output_folder_hint),
                style = MaterialTheme.typography.labelSmall
            )
        },
    )
}

/** @return a string resource describing the problem, or null when valid. */
private fun validateRecorderFolder(raw: String): Int? {
    val text = raw.trim()
    if (text.isEmpty()) return R.string.recorder_folder_invalid_empty
    if (text.startsWith("/") || text.startsWith("\\")) {
        return R.string.recorder_folder_invalid_absolute
    }
    if (text.replace('\\', '/').split('/').any { it.trim() == ".." }) {
        return R.string.recorder_folder_invalid_traversal
    }
    return null
}
