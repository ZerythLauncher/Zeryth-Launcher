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

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.tanh

internal const val AUDIO_SAMPLE_RATE = 48_000
private const val AUDIO_CHANNEL_COUNT = 2
private const val BYTES_PER_SAMPLE = 2
private const val STEREO_BYTES_PER_FRAME = AUDIO_CHANNEL_COUNT * BYTES_PER_SAMPLE
private const val CHUNK_FRAMES = 960                       // 20 ms at 48 kHz
private const val CHUNK_BYTES = CHUNK_FRAMES * STEREO_BYTES_PER_FRAME
private const val MIC_CHUNK_BYTES = CHUNK_FRAMES * BYTES_PER_SAMPLE
private const val DISCARD_ON_RESUME_FRAMES = AUDIO_SAMPLE_RATE / 20   // ~50 ms
private const val AAC_BITRATE = 128_000
private const val LIMITER_THRESHOLD = 0.8f
private const val TAG = "AudioCaptureEngine"

/**
 * Owns the audio capture thread, the [AudioRecord] sources and the AAC
 * encoder.
 *
 * The thread runs with `URGENT_AUDIO` priority and is the only thread that
 * touches records or the audio codec.  Encoded packets are handed to
 * [MuxerWriter]; everything the UI needs goes through callbacks that the
 * controller posts onto its own thread.
 *
 * Game audio (Android 10+) is captured through AudioPlaybackCapture; the
 * microphone uses VOICE_COMMUNICATION.  Both are mixed in 16-bit stereo with
 * per-source gain and a soft limiter, and the AAC timestamp is derived from the
 * running sample clock so pauses leave no gap in the output timeline.
 */
internal class AudioCaptureEngine(
    private val context: Context,
    private val settings: RecorderSettingsSnapshot,
    private val projection: MediaProjection?,
    private val muxerWriter: MuxerWriter,
    private val onFormatReady: () -> Unit,
    private val onWarning: (String) -> Unit,
    private val onError: (String) -> Unit,
) {
    private val finished = CountDownLatch(1)

    @Volatile
    private var stopRequested = false

    @Volatile
    private var paused = false

    @Volatile
    private var captureEnabled = false

    @Volatile
    private var micRequested: Boolean =
        settings.audioMode == RecorderAudioMode.MIC || settings.audioMode == RecorderAudioMode.GAME_MIC

    @Volatile
    private var thread: Thread? = null

    @Volatile
    private var encoder: MediaCodec? = null

    @Volatile
    private var gameRecord: AudioRecord? = null

    @Volatile
    private var micRecord: AudioRecord? = null

    @Volatile
    private var failed = false

    private var formatRegistered = false

    fun hasFailed(): Boolean = failed

    private var gameReadErrors = 0
    private var micReadErrors = 0

    private var recordsRunning = false
    private var discardOnNextStart = false
    private var discardRemainingFrames = 0
    private var sampleClockFrames = 0L

    private var micWarnedUnavailable = false
    private var lastMicRequested = false
    private var micCreateAttempted = false
    private var gameSourceAttempted = false
    private var audioDropWarned = false

    private val stereoBuffer = ByteArray(CHUNK_BYTES)

    fun start() {
        if (thread != null) return
        thread = Thread({ runLoop() }, "GameRecorder-Audio").apply { start() }
    }

    /** Capture may begin now (muxer started). */
    fun enableCapture() {
        captureEnabled = true
    }

    fun pause() {
        paused = true
    }

    fun resume() {
        paused = false
    }

    fun setMicEnabled(enabled: Boolean) {
        micRequested = enabled
    }

    fun requestStop() {
        stopRequested = true
    }

    fun awaitFinished(timeoutMs: Long): Boolean =
        if (thread == null) true
        else finished.await(timeoutMs, TimeUnit.MILLISECONDS)

    /**
     * Emergency teardown when the audio thread did not finish in time.
     * Releasing the codec here unblocks a stuck `dequeueOutputBuffer`.
     */
    fun forceStop() {
        stopRequested = true
        detachEncoder()?.let { codec ->
            runCatching { codec.stop() }
            runCatching { codec.release() }
        }
        thread?.join(500L)
        detachGameRecord()?.let { record ->
            runCatching { record.stop() }
            runCatching { record.release() }
        }
        detachMicRecord()?.let { record ->
            runCatching { record.stop() }
            runCatching { record.release() }
        }
    }

    // ────────────────────────────────────────────────────────────── thread ──

    private fun runLoop() {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
        try {
            if (!setupEncoder()) return
            while (!captureEnabled && !stopRequested) {
                Thread.sleep(10L)
            }
            if (!stopRequested) captureLoop()
        } catch (t: Throwable) {
            Log.e(TAG, "Audio thread failed", t)
            fail("Audio capture failed: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            runCatching { stopRecords() }
            runCatching { signalEncoderEos() }
            drainEncoder(endOfStream = true)
            detachGameRecord()?.let { record ->
                runCatching { record.stop() }
                runCatching { record.release() }
            }
            detachMicRecord()?.let { record ->
                runCatching { record.stop() }
                runCatching { record.release() }
            }
            detachEncoder()?.let { codec ->
                runCatching { codec.stop() }
                runCatching { codec.release() }
            }
            finished.countDown()
        }
    }

    // ──────────────────────────────────────────────────────── encoder setup ──

    private fun setupEncoder(): Boolean {
        val format = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_AAC,
            AUDIO_SAMPLE_RATE,
            AUDIO_CHANNEL_COUNT
        ).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, AAC_BITRATE)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK_BYTES)
        }

        return try {
            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            encoder = codec

            // Feed silence until the encoder emits its output format.  The
            // encoded primer is discarded; the controller's 2 s priming
            // timeout still guards a codec that never reports a format.
            val silence = ByteArray(CHUNK_BYTES)
            val deadline = SystemClock.elapsedRealtime() + 1_000L
            while (!formatRegistered && !stopRequested && SystemClock.elapsedRealtime() < deadline) {
                queuePcm(silence, CHUNK_BYTES, 0L, eos = false)
                drainEncoder(endOfStream = false, discard = true)
                if (!formatRegistered) Thread.sleep(10L)
            }
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Audio encoder setup failed", t)
            fail("Could not start the audio encoder: ${t.message ?: t.javaClass.simpleName}")
            false
        }
    }

    private fun fail(message: String) {
        failed = true
        onError(message)
    }

    @Suppress("MissingPermission")
    private fun createGameRecord(): AudioRecord? {
        val mediaProjection = projection ?: return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        if (!hasRecordAudioPermission()) return null
        val record = createPlaybackCaptureRecord(
            projection = mediaProjection,
            sampleRate = AUDIO_SAMPLE_RATE,
            channelMask = AudioFormat.CHANNEL_IN_STEREO,
            bufferSizeBytes = gameHardwareBufferSize()
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return null
        }
        return record
    }

    @Suppress("MissingPermission")
    private fun createMicRecord(): AudioRecord? {
        if (!hasRecordAudioPermission()) return null
        val record = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(AUDIO_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build()
            )
            .setBufferSizeInBytes(micHardwareBufferSize())
            .build()
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return null
        }
        return record
    }

    private fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun gameHardwareBufferSize(): Int = maxOf(
        AudioRecord.getMinBufferSize(
            AUDIO_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        ) * 4,
        32_768
    )

    private fun micHardwareBufferSize(): Int = maxOf(
        AudioRecord.getMinBufferSize(
            AUDIO_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ) * 2,
        16_384
    )

    // ───────────────────────────────────────────────────────── main loop ────

    private fun captureLoop() {
        val gameBuf = ByteArray(CHUNK_BYTES)
        val micBuf = ByteArray(MIC_CHUNK_BYTES)

        // Drop primer packets that were still queued when capture started.
        drainEncoder(endOfStream = false, discard = true)

        while (!stopRequested) {
            if (paused) {
                if (recordsRunning) {
                    stopRecords()
                    discardOnNextStart = true
                }
                // Keep the encoder output queue moving while no PCM is fed.
                drainEncoder(endOfStream = false)
                Thread.sleep(10L)
                continue
            }

            ensureSources()

            if (!recordsRunning) {
                startRecords()
                if (discardOnNextStart) {
                    discardRemainingFrames = DISCARD_ON_RESUME_FRAMES
                    discardOnNextStart = false
                }
            }

            applyMicState()

            var frames: Int
            var baseIsMic = false
            if (gameRecord != null) {
                val read = readGame(gameBuf)
                frames = read / STEREO_BYTES_PER_FRAME
                if (frames <= 0) {
                    Thread.sleep(5L)
                    drainEncoder(endOfStream = false)
                    continue
                }
                System.arraycopy(gameBuf, 0, stereoBuffer, 0, frames * STEREO_BYTES_PER_FRAME)
            } else if (micRecord != null && micRequested) {
                val read = readMic(micBuf, CHUNK_FRAMES)
                frames = read / BYTES_PER_SAMPLE
                if (frames <= 0) {
                    Thread.sleep(5L)
                    drainEncoder(endOfStream = false)
                    continue
                }
                expandMicToStereo(micBuf, frames, micGain())
                baseIsMic = true
            } else {
                // No live source: keep the AAC track alive in real time.
                Thread.sleep(20L)
                frames = CHUNK_FRAMES
                java.util.Arrays.fill(stereoBuffer, 0, frames * STEREO_BYTES_PER_FRAME, 0.toByte())
            }

            if (!baseIsMic && micRecord != null && micRequested) {
                val micRead = readMic(micBuf, frames)
                if (micRead > 0) {
                    mixMicInto(stereoBuffer, micBuf, micRead / BYTES_PER_SAMPLE, micGain())
                }
            }

            // After a pause the hardware buffers contain stale samples.  Drop
            // ~50 ms while still advancing the sample clock so the post-resume
            // audio timeline lines up with the video timeline (which removes
            // the paused wall time from its timestamps).
            var startFrame = 0
            if (discardRemainingFrames > 0) {
                val drop = min(discardRemainingFrames, frames)
                sampleClockFrames += drop
                discardRemainingFrames -= drop
                startFrame = drop
            }

            val remaining = frames - startFrame
            if (remaining > 0) {
                val ptsUs = sampleClockFrames * 1_000_000L / AUDIO_SAMPLE_RATE
                queuePcm(
                    stereoBuffer,
                    remaining * STEREO_BYTES_PER_FRAME,
                    ptsUs,
                    eos = false,
                    offsetBytes = startFrame * STEREO_BYTES_PER_FRAME
                )
                sampleClockFrames += remaining
            }
            drainEncoder(endOfStream = false)
        }
    }

    private fun startRecords() {
        gameRecord?.let { record ->
            runCatching {
                if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) record.startRecording()
            }.onFailure { onWarning("Game audio could not start: ${it.message}") }
        }
        if (micRequested) {
            micRecord?.let { record ->
                runCatching {
                    if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) record.startRecording()
                }.onFailure { onWarning("Microphone could not start: ${it.message}") }
            }
        }
        recordsRunning = true
    }

    private fun stopRecords() {
        runCatching { gameRecord?.stop() }
        runCatching { micRecord?.stop() }
        recordsRunning = false
    }

    /** Create the game-audio source once; mic creation is handled by [applyMicState]. */
    private fun ensureSources() {
        val wantsGame =
            settings.audioMode == RecorderAudioMode.GAME || settings.audioMode == RecorderAudioMode.GAME_MIC
        if (wantsGame && gameRecord == null && !gameSourceAttempted) {
            gameSourceAttempted = true
            gameRecord = runCatching { createGameRecord() }.getOrNull()
            if (gameRecord == null) {
                onWarning("Game audio capture is unavailable; recording continues without it")
            }
        }
    }

    private fun applyMicState() {
        if (micRequested != lastMicRequested) {
            lastMicRequested = micRequested
            micWarnedUnavailable = false
            micCreateAttempted = false
        }
        if (micRequested && micRecord == null && !micCreateAttempted) {
            micCreateAttempted = true
            if (hasRecordAudioPermission()) {
                micRecord = runCatching { createMicRecord() }.getOrNull()
            }
            if (micRecord == null && !micWarnedUnavailable) {
                micWarnedUnavailable = true
                onWarning(
                    if (hasRecordAudioPermission()) "Microphone is unavailable; recording continues without it"
                    else "Microphone permission is missing; recording continues without it"
                )
            }
        }
        val record = micRecord ?: return
        if (micRequested && recordsRunning &&
            record.recordingState != AudioRecord.RECORDSTATE_RECORDING
        ) {
            runCatching { record.startRecording() }
                .onFailure { onWarning("Microphone could not start: ${it.message}") }
        } else if (!micRequested && record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
            runCatching { record.stop() }
        }
    }

    // ──────────────────────────────────────────────────────────── sources ───

    /**
     * Non-blocking read: returns whatever is available (0 when the hardware
     * has nothing yet), so stopping never waits on a blocking AudioRecord.read.
     */
    private fun readGame(buffer: ByteArray): Int {
        val record = gameRecord ?: return 0
        var total = 0
        while (total < buffer.size && !stopRequested && !paused) {
            val read = runCatching {
                record.read(buffer, total, buffer.size - total, AudioRecord.READ_NON_BLOCKING)
            }.getOrDefault(-1)
            if (read > 0) {
                total += read
            } else {
                if (read < 0) handleGameReadError()
                break
            }
        }
        if (total > 0) gameReadErrors = 0
        return total
    }

    private fun handleGameReadError() {
        if (gameReadErrors == 0) {
            gameReadErrors++
            onWarning("Game audio read error; restarting capture")
            restartGameRecord()
        } else {
            gameReadErrors = 0
            detachGameRecord()?.let { stale ->
                runCatching { stale.stop() }
                runCatching { stale.release() }
            }
            onWarning("Game audio disabled after repeated read errors")
        }
    }

    private fun restartGameRecord() {
        detachGameRecord()?.let { stale ->
            runCatching { stale.stop() }
            runCatching { stale.release() }
        }
        val created = runCatching { createGameRecord() }.getOrNull()
        gameRecord = created
        if (created != null) {
            runCatching { created.startRecording() }.onFailure {
                gameRecord = null
                runCatching { created.release() }
                onWarning("Game audio could not restart")
            }
        } else {
            onWarning("Game audio source unavailable")
        }
    }

    private fun readMic(buffer: ByteArray, maxFrames: Int): Int {
        val record = micRecord ?: return 0
        val maxBytes = min(buffer.size, maxFrames * BYTES_PER_SAMPLE)
        if (maxBytes <= 0) return 0
        val read = runCatching {
            record.read(buffer, 0, maxBytes, AudioRecord.READ_NON_BLOCKING)
        }.getOrDefault(-1)
        if (read >= 0) {
            if (read > 0) micReadErrors = 0
            // 0 is normal for a non-blocking read: no samples available yet.
            return read
        }
        if (micReadErrors == 0) {
            micReadErrors++
            onWarning("Microphone read error; restarting capture")
            detachMicRecord()?.let { stale ->
                runCatching { stale.stop() }
                runCatching { stale.release() }
            }
            micRecord = runCatching { createMicRecord() }.getOrNull()
            micRecord?.let { runCatching { it.startRecording() } }
        } else {
            micReadErrors = 0
            detachMicRecord()?.let { stale ->
                runCatching { stale.stop() }
                runCatching { stale.release() }
            }
            onWarning("Microphone disabled after repeated read errors")
        }
        return 0
    }

    // ────────────────────────────────────────────────────────────── mixing ──

    private fun micGain(): Float = (settings.micGainPercent.coerceIn(0, 200)) / 100f

    private fun expandMicToStereo(mic: ByteArray, frames: Int, gain: Float) {
        for (i in 0 until frames) {
            val sample = (readShort(mic, i * 2) * gain).roundToInt()
            val limited = softLimit(sample)
            writeShort(stereoBuffer, i * STEREO_BYTES_PER_FRAME, limited)
            writeShort(stereoBuffer, i * STEREO_BYTES_PER_FRAME + 2, limited)
        }
    }

    private fun mixMicInto(stereo: ByteArray, mic: ByteArray, frames: Int, gain: Float) {
        for (i in 0 until frames) {
            val offset = i * STEREO_BYTES_PER_FRAME
            val left = readShort(stereo, offset)
            val right = readShort(stereo, offset + 2)
            val micSample = (readShort(mic, i * 2) * gain).roundToInt()
            writeShort(stereo, offset, softLimit(left + micSample))
            writeShort(stereo, offset + 2, softLimit(right + micSample))
        }
    }

    /**
     * Soft limiter: transparent below [LIMITER_THRESHOLD], then a tanh curve
     * that asymptotically approaches full scale.  No hard clipping.
     */
    private fun softLimit(sample: Int): Int {
        val x = sample / 32768.0
        val magnitude = abs(x)
        val threshold = LIMITER_THRESHOLD.toDouble()
        val limited = if (magnitude <= threshold) {
            magnitude
        } else {
            threshold + (1.0 - threshold) *
                tanh((magnitude - threshold) / (1.0 - threshold))
        }
        val signed = limited * sign(x)
        return (signed * 32767.0).roundToInt().coerceIn(-32768, 32767)
    }

    private fun readShort(buffer: ByteArray, offset: Int): Int {
        if (offset + 1 >= buffer.size) return 0
        return ((buffer[offset].toInt() and 0xFF) or
            ((buffer[offset + 1].toInt() and 0xFF) shl 8)).toShort().toInt()
    }

    private fun writeShort(buffer: ByteArray, offset: Int, value: Int) {
        if (offset + 1 >= buffer.size) return
        buffer[offset] = (value and 0xFF).toByte()
        buffer[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    // ───────────────────────────────────────────────────────────── encoder ──

    private fun queuePcm(
        buffer: ByteArray,
        size: Int,
        ptsUs: Long,
        eos: Boolean,
        offsetBytes: Int = 0,
    ) {
        val codec = encoder ?: return
        var index = runCatching { codec.dequeueInputBuffer(5_000L) }.getOrDefault(-1)
        if (index < 0) {
            drainEncoder(endOfStream = false)
            index = runCatching { codec.dequeueInputBuffer(10_000L) }.getOrDefault(-1)
        }
        if (index < 0) {
            Log.w(TAG, "Audio encoder input unavailable, dropping $size bytes")
            if (!audioDropWarned) {
                audioDropWarned = true
                onWarning("Audio encoder is falling behind; some audio was dropped")
            }
            return
        }
        val input = codec.getInputBuffer(index)
        if (input == null) {
            codec.queueInputBuffer(index, 0, 0, ptsUs, if (eos) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
            return
        }
        input.clear()
        if (size > 0) input.put(buffer, offsetBytes, size)
        codec.queueInputBuffer(
            index,
            0,
            size,
            ptsUs,
            if (eos) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0
        )
    }

    /** Queue the AAC end-of-stream marker (best effort). */
    private fun signalEncoderEos() {
        val codec = encoder ?: return
        var index = runCatching { codec.dequeueInputBuffer(10_000L) }.getOrDefault(-1)
        if (index < 0) {
            drainEncoder(endOfStream = false)
            index = runCatching { codec.dequeueInputBuffer(10_000L) }.getOrDefault(-1)
        }
        if (index >= 0) {
            val ptsUs = sampleClockFrames * 1_000_000L / AUDIO_SAMPLE_RATE
            codec.queueInputBuffer(index, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        }
    }

    private fun drainEncoder(endOfStream: Boolean, discard: Boolean = false) {
        val codec = encoder ?: return
        val info = MediaCodec.BufferInfo()
        while (true) {
            val index = runCatching {
                codec.dequeueOutputBuffer(info, if (endOfStream) 10_000L else 0L)
            }.getOrElse {
                fail("Audio encoder failed: ${it.message ?: it.javaClass.simpleName}")
                return
            }
            when {
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!formatRegistered) {
                        muxerWriter.registerTrack(MuxerWriter.Track.AUDIO, codec.outputFormat)
                        formatRegistered = true
                        onFormatReady()
                    }
                }
                index >= 0 -> {
                    val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    val isEos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    if (!isConfig && info.size > 0 && !discard) {
                        codec.getOutputBuffer(index)?.let { output ->
                            muxerWriter.write(MuxerWriter.Track.AUDIO, output, info)
                        }
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (isEos) return
                }
                index == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> Unit
                else -> return
            }
        }
    }

    // ──────────────────────────────────────────────────────────── releases ──

    private fun detachEncoder(): MediaCodec? = synchronized(this) {
        encoder.also { encoder = null }
    }

    private fun detachGameRecord(): AudioRecord? = synchronized(this) {
        gameRecord.also { gameRecord = null }
    }

    private fun detachMicRecord(): AudioRecord? = synchronized(this) {
        micRecord.also { micRecord = null }
    }
}
