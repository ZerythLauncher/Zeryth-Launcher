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

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandIn
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.zeryth.launcher.R
import android.zeryth.launcher.game.recorder.RecordingState
import android.zeryth.launcher.setting.enums.FpsDisplayMode
import android.zeryth.launcher.ui.components.FloatingBall
import android.zeryth.launcher.ui.screens.content.elements.MemoryPreview

@Composable
fun DraggableGameBall(
    position: Offset,
    onPositionChanged: (Offset) -> Unit,
    onSavePos: () -> Unit,
    gameFps: () -> Int?,
    fpsDisplayMode: FpsDisplayMode,
    fpsHistory: () -> List<Int>,
    fpsMax: () -> Int,
    fpsMin: () -> Int,
    showMemory: Boolean,
    opened: Boolean,
    alpha: Float = 1f,
    consumeBehind: Boolean = false,
    onClick: () -> Unit = {},
    recordingState: RecordingState = RecordingState.Idle,
    micAvailable: Boolean = false,
    onPauseRecording: () -> Unit = {},
    onResumeRecording: () -> Unit = {},
    onStopRecording: () -> Unit = {},
    onToggleMic: () -> Unit = {},
) {
    FloatingBall(
        modifier = Modifier.focusProperties {
            canFocus = false
        },
        consumeBehind = consumeBehind,
        position = position,
        onPositionChanged = onPositionChanged,
        onSavePos = onSavePos,
        onClick = onClick,
        alpha = alpha
    ) {
        GameBallContent(
            gameFps = gameFps,
            fpsDisplayMode = fpsDisplayMode,
            fpsHistory = fpsHistory,
            fpsMax = fpsMax,
            fpsMin = fpsMin,
            showMemory = showMemory,
            opened = opened,
            recordingState = recordingState,
            micAvailable = micAvailable,
            onPauseRecording = onPauseRecording,
            onResumeRecording = onResumeRecording,
            onStopRecording = onStopRecording,
            onToggleMic = onToggleMic,
        )
    }
}

@Composable
private fun GameBallContent(
    gameFps: () -> Int?,
    fpsDisplayMode: FpsDisplayMode,
    fpsHistory: () -> List<Int>,
    fpsMax: () -> Int,
    fpsMin: () -> Int,
    showMemory: Boolean,
    opened: Boolean,
    recordingState: RecordingState,
    micAvailable: Boolean,
    onPauseRecording: () -> Unit,
    onResumeRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onToggleMic: () -> Unit,
) {
    val fps = gameFps()
    val history = fpsHistory()
    val fpsMaxValue = fpsMax()
    val fpsMinValue = fpsMin()

    val showFps = remember(fps) {
        fps != null
    }

    Row(
        modifier = Modifier.padding(all = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val showIcon = !(showMemory || (showFps && fpsDisplayMode == FpsDisplayMode.CHART))

        AnimatedVisibility(
            visible = showIcon
        ) {
            Box(
                modifier = Modifier.size(28.dp),
                contentAlignment = Alignment.Center
            ) {
                Crossfade(opened) { state ->
                    Icon(
                        modifier = Modifier.size(24.dp),
                        painter = painterResource(
                            if (state) {
                                R.drawable.ic_menu_open
                            } else {
                                R.drawable.ic_menu
                            }
                        ),
                        contentDescription = null
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = showFps || showMemory
        ) {
            Spacer(Modifier.width(4.dp))
        }

        //实际内容
        Column(
            modifier = Modifier
                .wrapContentSize()
                .animateContentSize()
                .width(IntrinsicSize.Max)
        ) {
            CustomAnimatedVisibility(
                visible = showFps || showMemory
            ) {
                Spacer(Modifier.height(4.dp))
            }
            //帧率显示
            CustomAnimatedVisibility(
                visible = showFps
            ) {
                if (fpsDisplayMode == FpsDisplayMode.CHART) {
                    //帧率图表
                    FpsChart(
                        modifier = Modifier.padding(end = 4.dp),
                        history = history,
                        fpsMax = fpsMaxValue,
                        fpsMin = fpsMinValue
                    )
                } else {
                    Text(
                        modifier = Modifier.padding(end = 4.dp),
                        text = "FPS: ${fps ?: 0}",
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
            CustomAnimatedVisibility(
                visible = showFps && showMemory
            ) {
                Spacer(Modifier.height(4.dp))
            }
            //内存显示
            CustomAnimatedVisibility(
                visible = showMemory
            ) {
                MemoryPreview(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 168.dp)
                        .fillMaxWidth()
                        .padding(end = 4.dp),
                    mainColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                    backgroundColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    textStyle = MaterialTheme.typography.labelSmall,
                    usedText = { usedMemory, totalMemory ->
                        "${usedMemory.toInt()}MB/${totalMemory.toInt()}MB"
                    }
                )
            }
            CustomAnimatedVisibility(
                visible = showFps || showMemory
            ) {
                Spacer(Modifier.height(4.dp))
            }
        }

        //录制控制条：录制/暂停时在悬浮球右侧展开，与帧率/内存显示一致
        val isRecordingActive = recordingState is RecordingState.Recording ||
                recordingState is RecordingState.Paused
        AnimatedVisibility(
            visible = isRecordingActive,
            enter = expandIn(expandFrom = Alignment.CenterStart) + fadeIn(),
            exit = shrinkOut(shrinkTowards = Alignment.CenterStart) + fadeOut(),
        ) {
            RecordingControlContent(
                recordingState = recordingState,
                micAvailable = micAvailable,
                onPauseRecording = onPauseRecording,
                onResumeRecording = onResumeRecording,
                onStopRecording = onStopRecording,
                onToggleMic = onToggleMic,
            )
        }
    }
}

/**
 * 录制控制条：已用时间、麦克风、暂停/继续、停止。
 * 按钮自身的点击手势会消费触摸事件，不会触发悬浮球的拖动与点击。
 */
@Composable
private fun RecordingControlContent(
    recordingState: RecordingState,
    micAvailable: Boolean,
    onPauseRecording: () -> Unit,
    onResumeRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onToggleMic: () -> Unit,
) {
    val isPaused = recordingState is RecordingState.Paused
    val elapsedMs = when (recordingState) {
        is RecordingState.Recording -> recordingState.elapsedMs
        is RecordingState.Paused -> recordingState.elapsedMs
        else -> 0L
    }
    val micEnabled = when (recordingState) {
        is RecordingState.Recording -> recordingState.micEnabled
        is RecordingState.Paused -> recordingState.micEnabled
        else -> false
    }

    Row(
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            modifier = Modifier.size(12.dp),
            painter = painterResource(R.drawable.ic_fiber_manual_record),
            contentDescription = null,
            tint = if (isPaused) {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
            } else {
                Color.Red
            }
        )
        Spacer(Modifier.width(3.dp))
        Text(
            text = formatRecorderElapsed(elapsedMs),
            style = MaterialTheme.typography.labelSmall,
        )
        if (micAvailable) {
            IconButton(
                modifier = Modifier.size(28.dp),
                onClick = onToggleMic
            ) {
                Icon(
                    modifier = Modifier.size(18.dp),
                    painter = painterResource(
                        if (micEnabled) R.drawable.ic_mic else R.drawable.ic_mic_off
                    ),
                    contentDescription = stringResource(
                        if (micEnabled) R.string.recorder_mic_on else R.string.recorder_mic_off
                    ),
                    tint = if (micEnabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                    }
                )
            }
        }
        IconButton(
            modifier = Modifier.size(28.dp),
            onClick = if (isPaused) onResumeRecording else onPauseRecording
        ) {
            Icon(
                modifier = Modifier.size(18.dp),
                painter = painterResource(
                    if (isPaused) R.drawable.ic_play_arrow_filled else R.drawable.ic_pause_filled
                ),
                contentDescription = stringResource(
                    if (isPaused) R.string.recorder_resume else R.string.recorder_pause
                )
            )
        }
        IconButton(
            modifier = Modifier.size(28.dp),
            onClick = onStopRecording
        ) {
            Icon(
                modifier = Modifier.size(18.dp),
                painter = painterResource(R.drawable.ic_stop_filled),
                contentDescription = stringResource(R.string.recorder_stop_and_save),
                tint = MaterialTheme.colorScheme.error
            )
        }
    }
}

@Composable
private fun ColumnScope.CustomAnimatedVisibility(
    visible: Boolean,
    content: @Composable (AnimatedVisibilityScope.() -> Unit)
) {
    AnimatedVisibility(
        visible = visible,
        enter = expandIn(expandFrom = Alignment.CenterStart) + fadeIn(),
        exit = shrinkOut(shrinkTowards = Alignment.CenterStart) + fadeOut(),
        content = content
    )
}