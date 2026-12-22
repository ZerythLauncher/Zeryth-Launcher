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

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Build
import androidx.annotation.RequiresApi

/**
 * API 29+ internal-audio capture.
 *
 * This lives in its own file on purpose: [AudioPlaybackCaptureConfiguration]
 * only exists on Android 10+, and isolating it behind a `@RequiresApi(Q)`
 * function keeps the API 26-28 class loader away from it.  The caller must
 * check `Build.VERSION.SDK_INT >= Q` before invoking this.
 *
 * Matching USAGE_GAME / USAGE_MEDIA / USAGE_UNKNOWN catches Minecraft's
 * OpenAL output regardless of the usage attribute the engine assigns.
 */
@RequiresApi(Build.VERSION_CODES.Q)
internal fun createPlaybackCaptureRecord(
    projection: MediaProjection,
    sampleRate: Int,
    channelMask: Int,
    bufferSizeBytes: Int,
): AudioRecord {
    val playbackConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
        .addMatchingUsage(AudioAttributes.USAGE_GAME)
        .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
        .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
        .build()

    return AudioRecord.Builder()
        .setAudioPlaybackCaptureConfig(playbackConfig)
        .setAudioFormat(
            AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate)
                .setChannelMask(channelMask)
                .build()
        )
        .setBufferSizeInBytes(bufferSizeBytes)
        .build()
}
