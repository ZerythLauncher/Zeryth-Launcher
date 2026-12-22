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

package android.zeryth.launcher.game.recorder

/**
 * Why a recording was paused.
 *
 * Only [USER] and [HOST_BACKGROUND] pauses are resumable.  A revoked
 * MediaProjection token cannot be resumed: it is turned into a stop request
 * (the partial file is still finalised and saved when possible).
 */
enum class RecordingPauseReason {
    /** The player pressed Pause. */
    USER,

    /** The hosting activity went to the background (B1b decides when to send this). */
    HOST_BACKGROUND,
}

/**
 * Observable state of the recorder.
 *
 * Emitted from the recorder controller thread only, exposed to hosts as a
 * [kotlinx.coroutines.flow.StateFlow] through [GameRecorder.state].
 */
sealed interface RecordingState {
    /** No session is active. */
    data object Idle : RecordingState

    /** A session is being set up: output entry, encoders, priming. */
    data object Preparing : RecordingState

    /**
     * Capture is running.
     *
     * @param elapsedMs     active recording time (pauses excluded)
     * @param micEnabled    whether microphone mixing is currently on
     * @param droppedFrames frames discarded because the encoder could not keep up
     * @param warning       last non-fatal problem (audio source lost, mic unavailable, ...)
     */
    data class Recording(
        val elapsedMs: Long = 0L,
        val micEnabled: Boolean = false,
        val droppedFrames: Long = 0L,
        val warning: String? = null,
    ) : RecordingState

    /**
     * Capture is suspended, encoders keep draining.
     *
     * @param reason   why the pause happened
     * @param elapsedMs active recording time at the moment of the pause
     * @param micEnabled whether microphone mixing was on before the pause
     */
    data class Paused(
        val reason: RecordingPauseReason,
        val elapsedMs: Long = 0L,
        val micEnabled: Boolean = false,
    ) : RecordingState

    /** Recording stopped, the MP4 is being finished and published. */
    data object Finalising : RecordingState

    /**
     * Terminal failure.  Any pending output has already been deleted when this
     * state is emitted.  A new [GameRecorder.start] is allowed from here.
     */
    data class Error(val message: String) : RecordingState
}
