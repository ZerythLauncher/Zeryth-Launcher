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

import android.zeryth.launcher.BuildKeys
import com.tencent.mmkv.MMKV

/**
 * Recorder settings MMKV.
 *
 * The recorder controller and the in-game settings UI live in the `:game`
 * process, but the launcher-side settings screen (B1b) may run in the main
 * process, so the store **must** be opened in multi-process mode.  This mirrors
 * the launcher-wide [android.zeryth.launcher.setting.launcherMMKV] pattern.
 */
fun recorderMMKV(): MMKV =
    MMKV.mmkvWithID("${BuildKeys.LAUNCHER_IDENTIFIER}_recorder", MMKV.MULTI_PROCESS_MODE)

/**
 * Output resolution cap.  The value is the maximum short side (height for a
 * landscape game view); [NATIVE] only caps at what the encoder supports.
 */
enum class RecorderResolution(val shortSideCap: Int) {
    NATIVE(0),
    P720(720),
    P1080(1080),
    P1440(1440),
}

/** Capture / encode frame rate. */
enum class RecorderFrameRate(val fps: Int) {
    FPS_24(24),
    FPS_30(30),
    FPS_60(60),
}

/** Bitrate preset.  [CUSTOM] reads [RecorderSettingsSnapshot.customBitrateKbps]. */
enum class RecorderQuality {
    LOW,
    MEDIUM,
    HIGH,
    CUSTOM,
}

/** Which audio sources are mixed into the recording. */
enum class RecorderAudioMode {
    /** No audio track at all. */
    NONE,

    /** Internal game audio through AudioPlaybackCapture (Android 10+). */
    GAME,

    /** Internal game audio plus microphone. */
    GAME_MIC,

    /** Microphone only. */
    MIC,
}

/**
 * Persistent recorder settings.
 *
 * Keys and defaults are the contract with the B1b settings UI.  Every value is
 * read through [recorderMMKV] so that writes from another process are visible.
 */
object RecorderSettings {
    private const val KEY_RESOLUTION = "resolution"
    private const val KEY_FPS = "fps"
    private const val KEY_QUALITY = "quality"
    private const val KEY_CUSTOM_BITRATE_KBPS = "customBitrateKbps"
    private const val KEY_AUDIO_MODE = "audioMode"
    private const val KEY_MIC_GAIN_PERCENT = "micGainPercent"
    private const val KEY_IFRAME_SECONDS = "iframeSeconds"
    private const val KEY_MAX_DURATION_MINUTES = "maxDurationMinutes"
    private const val KEY_OUTPUT_FOLDER = "outputFolder"
    private const val KEY_FILENAME_PREFIX = "filenamePrefix"
    private const val KEY_COUNTDOWN = "countdown"
    private const val KEY_MIC_DEFAULT = "micDefault"

    const val DEFAULT_OUTPUT_FOLDER = "Movies/Zeryth Recordings"
    const val DEFAULT_FILENAME_PREFIX = "ZerythRec"

    var resolution: RecorderResolution
        get() = readEnum(KEY_RESOLUTION, RecorderResolution.NATIVE)
        set(value) = writeEnum(KEY_RESOLUTION, value)

    var frameRate: RecorderFrameRate
        get() = readEnum(KEY_FPS, RecorderFrameRate.FPS_30)
        set(value) = writeEnum(KEY_FPS, value)

    var quality: RecorderQuality
        get() = readEnum(KEY_QUALITY, RecorderQuality.MEDIUM)
        set(value) = writeEnum(KEY_QUALITY, value)

    /** 0 means "automatic" (derived from the quality preset). */
    var customBitrateKbps: Int
        get() = recorderMMKV().getInt(KEY_CUSTOM_BITRATE_KBPS, 0).coerceIn(0, 200_000)
        set(value) = recorderMMKV().putInt(KEY_CUSTOM_BITRATE_KBPS, value.coerceIn(0, 200_000)).apply()

    var audioMode: RecorderAudioMode
        get() = readEnum(KEY_AUDIO_MODE, RecorderAudioMode.GAME)
        set(value) = writeEnum(KEY_AUDIO_MODE, value)

    /** Microphone gain in percent, 100 = unity. */
    var micGainPercent: Int
        get() = recorderMMKV().getInt(KEY_MIC_GAIN_PERCENT, 100).coerceIn(0, 200)
        set(value) = recorderMMKV().putInt(KEY_MIC_GAIN_PERCENT, value.coerceIn(0, 200)).apply()

    /** Key-frame interval in seconds; only 1 and 2 are supported. */
    var iframeSeconds: Int
        get() = recorderMMKV().getInt(KEY_IFRAME_SECONDS, 1).let { if (it == 2) 2 else 1 }
        set(value) = recorderMMKV().putInt(KEY_IFRAME_SECONDS, if (value == 2) 2 else 1).apply()

    /** Maximum recording length in minutes, 0 = unlimited. */
    var maxDurationMinutes: Int
        get() = recorderMMKV().getInt(KEY_MAX_DURATION_MINUTES, 30)
            .let { if (it == 0 || it == 5 || it == 10 || it == 30) it else 30 }
        set(value) = recorderMMKV().putInt(
            KEY_MAX_DURATION_MINUTES,
            if (value == 0 || value == 5 || value == 10 || value == 30) value else 30
        ).apply()

    /** Folder path relative to the external storage root. */
    var outputFolder: String
        get() = sanitizeFolder(
            recorderMMKV().getString(KEY_OUTPUT_FOLDER, DEFAULT_OUTPUT_FOLDER)
                ?: DEFAULT_OUTPUT_FOLDER
        )
        set(value) = recorderMMKV().putString(KEY_OUTPUT_FOLDER, sanitizeFolder(value)).apply()

    var filenamePrefix: String
        get() = recorderMMKV().getString(KEY_FILENAME_PREFIX, DEFAULT_FILENAME_PREFIX)
            ?.takeIf { it.isNotBlank() } ?: DEFAULT_FILENAME_PREFIX
        set(value) = recorderMMKV().putString(
            KEY_FILENAME_PREFIX,
            value.takeIf { it.isNotBlank() } ?: DEFAULT_FILENAME_PREFIX
        ).apply()

    /** Consumed by the B1b countdown UI; the core only stores it. */
    var countdown: Boolean
        get() = recorderMMKV().getBoolean(KEY_COUNTDOWN, true)
        set(value) = recorderMMKV().putBoolean(KEY_COUNTDOWN, value).apply()

    /** Initial microphone toggle value for a new session. */
    var micDefault: Boolean
        get() = recorderMMKV().getBoolean(KEY_MIC_DEFAULT, false)
        set(value) = recorderMMKV().putBoolean(KEY_MIC_DEFAULT, value).apply()

    /**
     * Read every setting once.  A session keeps this immutable snapshot, so
     * changing settings while recording cannot affect the running session.
     */
    fun snapshot(): RecorderSettingsSnapshot = RecorderSettingsSnapshot(
        resolution = resolution,
        frameRate = frameRate,
        quality = quality,
        customBitrateKbps = customBitrateKbps,
        audioMode = audioMode,
        micGainPercent = micGainPercent,
        iframeSeconds = iframeSeconds,
        maxDurationMinutes = maxDurationMinutes,
        outputFolder = outputFolder,
        filenamePrefix = filenamePrefix,
        countdown = countdown,
        micDefault = micDefault,
    )

    /** Keep the folder relative, separator-normalised and free of traversal. */
    private fun sanitizeFolder(raw: String): String =
        raw.replace('\\', '/')
            .split('/')
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "." && it != ".." }
            .joinToString("/")
            .ifEmpty { DEFAULT_OUTPUT_FOLDER }

    private inline fun <reified E : Enum<E>> readEnum(key: String, default: E): E {
        val raw = recorderMMKV().getString(key, default.name) ?: return default
        return enumValues<E>().firstOrNull { it.name == raw } ?: default
    }

    private fun writeEnum(key: String, value: Enum<*>) {
        recorderMMKV().putString(key, value.name).apply()
    }
}

/**
 * Immutable settings snapshot for one recording session.
 */
data class RecorderSettingsSnapshot(
    val resolution: RecorderResolution = RecorderResolution.NATIVE,
    val frameRate: RecorderFrameRate = RecorderFrameRate.FPS_30,
    val quality: RecorderQuality = RecorderQuality.MEDIUM,
    val customBitrateKbps: Int = 0,
    val audioMode: RecorderAudioMode = RecorderAudioMode.GAME,
    val micGainPercent: Int = 100,
    val iframeSeconds: Int = 1,
    val maxDurationMinutes: Int = 30,
    val outputFolder: String = RecorderSettings.DEFAULT_OUTPUT_FOLDER,
    val filenamePrefix: String = RecorderSettings.DEFAULT_FILENAME_PREFIX,
    val countdown: Boolean = true,
    val micDefault: Boolean = false,
) {
    /**
     * Validate the requested audio mode against the device and the session
     * prerequisites.
     *
     * Game-audio modes are **never** silently downgraded to microphone-only
     * capture: when internal audio is impossible the caller gets an error
     * message and must show it (the session does not start).
     *
     * @param sdkInt            current API level
     * @param hasProjection     a MediaProjection token was supplied
     * @param hasRecordAudio    RECORD_AUDIO is granted
     * @return null when the mode is usable, otherwise a user-visible message
     */
    fun audioModeError(
        sdkInt: Int,
        hasProjection: Boolean,
        hasRecordAudio: Boolean,
    ): String? {
        val needsProjection = audioMode == RecorderAudioMode.GAME || audioMode == RecorderAudioMode.GAME_MIC
        val needsMic = audioMode == RecorderAudioMode.MIC || audioMode == RecorderAudioMode.GAME_MIC
        if (needsProjection && sdkInt < 29) {
            return "Game audio capture requires Android 10 (API 29) or newer. Choose microphone audio or no audio."
        }
        if (needsProjection && !hasProjection) {
            return "Screen capture permission is required to record game audio."
        }
        if (needsMic && !hasRecordAudio) {
            return "Microphone permission is required to record microphone audio."
        }
        return null
    }

    /**
     * The audio mode that will actually be used, or null when
     * [audioModeError] rejects the requested mode.
     */
    fun effectiveAudioMode(
        sdkInt: Int,
        hasProjection: Boolean,
        hasRecordAudio: Boolean,
    ): RecorderAudioMode? =
        if (audioModeError(sdkInt, hasProjection, hasRecordAudio) == null) audioMode else null
}
