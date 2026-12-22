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
import android.media.AudioTimestamp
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
private const val PRIMER_CHUNK_US = 20_000L
private const val PRIMER_MAX_MS = 1_000L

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
 * per-source gain and a soft limiter.  The AAC timestamp is derived from each
 * source's `AudioRecord.getTimestamp` content clock on the shared
 * `System.nanoTime` timeline (falling back to the start time when no hardware
 * timestamp is available), minus the shared origin and the accumulated paused
 * duration, so pauses leave no gap in the output timeline.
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

    /**
     * Shared PTS origin on the `System.nanoTime` timeline (microseconds), set
     * by the controller right after [enableCapture] returned.
     */
    @Volatile
    private var timestampAnchorUs = -1L

    /** `System.nanoTime` when [pause] ran; 0 while not paused. */
    @Volatile
    private var pausedStartNs = 0L

    /** Total paused duration in microseconds, accumulated on resume. */
    @Volatile
    private var pausedUsTotal = 0L

    private var recordsRunning = false
    private var discardOnNextStart = false
    private var resumeDiscardPending = false
    private var discardRemainingFrames = 0

    /** PTS just past the last queued PCM chunk (for the EOS marker). */
    private var lastQueuedPtsUs = 0L
    private var audioChunkIndex = 0L

    // Primer discard phase (audio thread only).
    private var primerDiscardActive = false
    private var primerDiscardDeadlineNs = 0L
    private var primerPacketsDropped = 0L

    private val gameClock = SourceClock()
    private val micClock = SourceClock()
    private val silenceClock = SourceClock()

    private enum class PrimerQueueResult { QUEUED, UNAVAILABLE, REJECTED }

    /**
     * Per-[AudioRecord] frame/time clock.
     *
     * `framesRead` counts frames read since the current recording started.
     * `AudioRecord` resets its own frame position when `startRecording()`
     * follows `stop()`, so the clock is reset on every successful start.
     * `tsFramePosition`/`tsNanoTimeNs` are the last successful
     * `AudioRecord.getTimestamp(TIMEBASE_MONOTONIC)` sample; `startUs` is the
     * wall-clock fallback anchor taken right after `startRecording()`.
     */
    private class SourceClock {
        var framesRead = 0L
        var tsFramePosition = 0L
        var tsNanoTimeNs = 0L
        var tsValid = false
        var startUs = 0L
        val timestamp = AudioTimestamp()

        fun onStarted() {
            framesRead = 0L
            tsFramePosition = 0L
            tsNanoTimeNs = 0L
            tsValid = false
            startUs = System.nanoTime() / 1_000L
        }
    }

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

    /**
     * Shared timestamp origin on the `System.nanoTime` timeline
     * (microseconds), the same origin used by the video pipeline.
     */
    fun setTimestampAnchor(anchorUs: Long) {
        timestampAnchorUs = anchorUs
    }

    fun pause() {
        if (!paused) {
            pausedStartNs = System.nanoTime()
            paused = true
        }
    }

    fun resume() {
        if (paused) {
            val start = pausedStartNs
            if (start > 0L) {
                pausedUsTotal += (System.nanoTime() - start) / 1_000L
                pausedStartNs = 0L
            }
            paused = false
        }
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
            // primer uses negative, decreasing PTS (-20 ms, -40 ms, ...) so
            // its encoded packets can be dropped by PTS (< 0) while the first
            // real packet stays on the shared content timeline; the AAC
            // encoder delay is absorbed by that pre-roll.  The controller's
            // 2 s priming timeout still guards a codec that never reports a
            // format.
            val silence = ByteArray(CHUNK_BYTES)
            val deadline = SystemClock.elapsedRealtime() + PRIMER_MAX_MS
            primerDiscardActive = true
            primerDiscardDeadlineNs = System.nanoTime() + PRIMER_MAX_MS * 1_000_000L
            var primerIndex = 1L
            var negativePrimerRejected = false
            while (!formatRegistered && !stopRequested && SystemClock.elapsedRealtime() < deadline) {
                if (negativePrimerRejected) {
                    queuePrimer(silence, CHUNK_BYTES, 0L)
                } else {
                    val ptsUs = -primerIndex * PRIMER_CHUNK_US
                    when (queuePrimer(silence, CHUNK_BYTES, ptsUs)) {
                        PrimerQueueResult.QUEUED -> primerIndex++
                        PrimerQueueResult.UNAVAILABLE -> Unit
                        PrimerQueueResult.REJECTED -> {
                            negativePrimerRejected = true
                            Log.w(
                                TAG,
                                "Negative-PTS AAC priming rejected at ptsUs=$ptsUs; " +
                                    "falling back to PTS-0 priming"
                            )
                        }
                    }
                }
                drainEncoder(endOfStream = false)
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

        // Primer packets are dropped by negative PTS in drainEncoder; this
        // also flushes any primer output still queued when capture started.
        drainEncoder(endOfStream = false)

        while (!stopRequested) {
            if (paused) {
                if (recordsRunning) {
                    stopRecords()
                    discardOnNextStart = true
                }
                // Re-anchor the synthetic silence clock on resume so the
                // paused duration subtracted from its PTS stays consistent.
                silenceClock.startUs = 0L
                silenceClock.framesRead = 0L
                // Keep the encoder output queue moving while no PCM is fed.
                drainEncoder(endOfStream = false)
                Thread.sleep(10L)
                continue
            }

            ensureSources()

            if (!recordsRunning) {
                startRecords()
                if (discardOnNextStart) {
                    resumeDiscardPending = true
                    discardOnNextStart = false
                }
            }

            applyMicState()

            // The controller publishes the origin right after enableCapture();
            // wait for it so no chunk is stamped without the shared origin.
            val anchorUs = timestampAnchorUs
            if (anchorUs <= 0L) {
                Thread.sleep(1L)
                drainEncoder(endOfStream = false)
                continue
            }

            val game = gameRecord
            val mic = micRecord
            var frames: Int
            var baseIsMic = false
            var masterClock: SourceClock = gameClock
            var chunkFirstFrame = 0L

            if (game != null) {
                chunkFirstFrame = gameClock.framesRead
                val read = readGame(gameBuf)
                frames = read / STEREO_BYTES_PER_FRAME
                if (frames <= 0) {
                    // Underrun: do not advance the clock; the hardware
                    // timestamp already reflects the real capture time when
                    // this chunk eventually arrives.
                    Thread.sleep(5L)
                    drainEncoder(endOfStream = false)
                    continue
                }
                advanceClock(game, gameClock, frames)
                System.arraycopy(gameBuf, 0, stereoBuffer, 0, frames * STEREO_BYTES_PER_FRAME)
                masterClock = gameClock
            } else if (mic != null && micRequested) {
                chunkFirstFrame = micClock.framesRead
                val read = readMic(micBuf, CHUNK_FRAMES)
                frames = read / BYTES_PER_SAMPLE
                if (frames <= 0) {
                    Thread.sleep(5L)
                    drainEncoder(endOfStream = false)
                    continue
                }
                advanceClock(mic, micClock, frames)
                expandMicToStereo(micBuf, frames, micGain())
                baseIsMic = true
                masterClock = micClock
            } else {
                // No live source: keep the AAC track alive in real time.
                Thread.sleep(20L)
                frames = CHUNK_FRAMES
                java.util.Arrays.fill(stereoBuffer, 0, frames * STEREO_BYTES_PER_FRAME, 0.toByte())
                if (silenceClock.startUs <= 0L) silenceClock.onStarted()
                chunkFirstFrame = silenceClock.framesRead
                silenceClock.framesRead += frames
                masterClock = silenceClock
            }

            if (!baseIsMic && mic != null && micRequested) {
                val micRead = readMic(micBuf, frames)
                val micFrames = micRead / BYTES_PER_SAMPLE
                if (micFrames > 0) {
                    advanceClock(mic, micClock, micFrames)
                    mixMicInto(stereoBuffer, micBuf, micFrames, micGain())
                }
            }

            // Fallback (no hardware timestamps): after a pause the hardware
            // buffers may hold stale samples, so drop ~50 ms while advancing
            // the frame index to keep the timeline aligned.  With a valid
            // AudioRecord timestamp the PTS math already places the samples at
            // their real capture time, so no fixed discard is applied.
            if (resumeDiscardPending) {
                resumeDiscardPending = false
                if (!masterClock.tsValid) {
                    discardRemainingFrames = DISCARD_ON_RESUME_FRAMES
                }
            }
            var discardSkip = 0
            if (discardRemainingFrames > 0) {
                val drop = min(discardRemainingFrames, frames)
                discardRemainingFrames -= drop
                discardSkip = drop
            }

            // Content clock for this chunk's first kept frame:
            //   tsValid:  tsNanoTime/1000 + (frameIndex - tsFramePosition) * 1e6 / 48000
            //   fallback: startUs + frameIndex * 1e6 / 48000
            val pausedSnapshotUs = pausedUsTotal
            val firstIndex = chunkFirstFrame + discardSkip
            val contentUs = contentUsFor(masterClock, firstIndex)
            var ptsUs = contentUs - anchorUs - pausedSnapshotUs
            var skipFrames = discardSkip.toLong()
            if (ptsUs < 0L) {
                // Pre-origin trim: ceil(-ptsUs * 48 / 1000) frames reach 0.
                val trimFrames = ((-ptsUs) * 48L + 999L) / 1000L
                skipFrames += trimFrames
                ptsUs = 0L
            }

            audioChunkIndex++
            logChunkIfNeeded(
                audioChunkIndex, masterClock, chunkFirstFrame, contentUs,
                ptsUs, skipFrames, frames, pausedSnapshotUs
            )

            if (skipFrames < frames) {
                val skipInt = skipFrames.toInt()
                val remaining = frames - skipInt
                queuePcm(
                    stereoBuffer,
                    remaining * STEREO_BYTES_PER_FRAME,
                    ptsUs,
                    eos = false,
                    offsetBytes = skipInt * STEREO_BYTES_PER_FRAME
                )
                val endPtsUs = ptsUs + remaining * 1_000_000L / AUDIO_SAMPLE_RATE
                if (endPtsUs > lastQueuedPtsUs) lastQueuedPtsUs = endPtsUs
            }
            drainEncoder(endOfStream = false)
        }
    }

    /**
     * Content time (microseconds on the `System.nanoTime` timeline) of the
     * frame at [firstFrameIndex] (frames read since the current recording
     * started) for [clock].
     */
    private fun contentUsFor(clock: SourceClock, firstFrameIndex: Long): Long {
        if (clock.tsValid) {
            val deltaFrames = firstFrameIndex - clock.tsFramePosition
            return clock.tsNanoTimeNs / 1_000L +
                deltaFrames * 1_000_000L / AUDIO_SAMPLE_RATE
        }
        return clock.startUs + firstFrameIndex * 1_000_000L / AUDIO_SAMPLE_RATE
    }

    /**
     * Advance [clock] by [frames] actually read and sample the hardware
     * timestamp.  On a failed poll the last valid anchor is kept: extrapolating
     * by frame index stays smooth, while a failed first poll leaves `tsValid`
     * false and uses the start-time fallback.
     */
    private fun advanceClock(record: AudioRecord, clock: SourceClock, frames: Int) {
        clock.framesRead += frames
        val ts = clock.timestamp
        val result = runCatching {
            record.getTimestamp(ts, AudioTimestamp.TIMEBASE_MONOTONIC)
        }.getOrDefault(AudioRecord.ERROR_INVALID_OPERATION)
        if (result == AudioRecord.SUCCESS) {
            clock.tsFramePosition = ts.framePosition
            clock.tsNanoTimeNs = ts.nanoTime
            clock.tsValid = true
        }
    }

    private fun logChunkIfNeeded(
        index: Long,
        clock: SourceClock,
        chunkFirstFrame: Long,
        contentUs: Long,
        ptsUs: Long,
        skipFrames: Long,
        frames: Int,
        pausedSnapshotUs: Long,
    ) {
        if (index == 1L) {
            val source = when (clock) {
                gameClock -> "game"
                micClock -> "mic"
                else -> "silence"
            }
            Log.i(
                TAG,
                "First audio chunk: mode=${settings.audioMode} source=$source " +
                    "tsValid=${clock.tsValid} tsFramePosition=${clock.tsFramePosition} " +
                    "tsNanoTime=${clock.tsNanoTimeNs} framesRead=${clock.framesRead} " +
                    "chunkFirstFrame=$chunkFirstFrame contentUs=$contentUs " +
                    "anchorUs=$timestampAnchorUs pausedUs=$pausedSnapshotUs " +
                    "ptsUs=$ptsUs skipFrames=$skipFrames frames=$frames"
            )
        } else if (index % 50L == 0L) {
            Log.i(
                TAG,
                "Audio chunk #$index: mode=${settings.audioMode} " +
                    "tsValid=${clock.tsValid} framesRead=${clock.framesRead} " +
                    "contentUs=$contentUs ptsUs=$ptsUs skipFrames=$skipFrames " +
                    "frames=$frames pausedUsTotal=$pausedSnapshotUs"
            )
        }
    }

    private fun startRecords() {
        gameRecord?.let { record ->
            runCatching {
                if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    record.startRecording()
                    gameClock.onStarted()
                }
            }.onFailure { onWarning("Game audio could not start: ${it.message}") }
        }
        if (micRequested) {
            micRecord?.let { record ->
                runCatching {
                    if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                        record.startRecording()
                        micClock.onStarted()
                    }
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
                .onSuccess { micClock.onStarted() }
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
            runCatching { created.startRecording() }
                .onSuccess { gameClock.onStarted() }
                .onFailure {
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
            micRecord?.let {
                runCatching { it.startRecording() }.onSuccess { micClock.onStarted() }
            }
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

    /**
     * Queue one silence primer buffer at [ptsUs].  Returns [PrimerQueueResult.REJECTED]
     * when `queueInputBuffer` throws (a codec rejecting negative PTS); the
     * same buffer is then retried once at PTS 0 so no input buffer is lost and
     * the caller switches to PTS-0 priming.
     */
    private fun queuePrimer(buffer: ByteArray, size: Int, ptsUs: Long): PrimerQueueResult {
        val codec = encoder ?: return PrimerQueueResult.UNAVAILABLE
        var index = runCatching { codec.dequeueInputBuffer(5_000L) }.getOrDefault(-1)
        if (index < 0) {
            drainEncoder(endOfStream = false)
            index = runCatching { codec.dequeueInputBuffer(10_000L) }.getOrDefault(-1)
        }
        if (index < 0) return PrimerQueueResult.UNAVAILABLE
        val input = codec.getInputBuffer(index) ?: return PrimerQueueResult.UNAVAILABLE
        input.clear()
        if (size > 0) input.put(buffer, 0, size)
        return try {
            codec.queueInputBuffer(index, 0, size, ptsUs, 0)
            PrimerQueueResult.QUEUED
        } catch (t: Throwable) {
            Log.w(TAG, "AAC primer queueInputBuffer failed at ptsUs=$ptsUs: ${t.message}")
            if (ptsUs < 0L) {
                runCatching { codec.queueInputBuffer(index, 0, size, 0L, 0) }
                    .onFailure { Log.w(TAG, "PTS-0 primer fallback failed: ${it.message}") }
            }
            PrimerQueueResult.REJECTED
        }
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
            // Same content timeline as the queued PCM; never negative.
            val ptsUs = lastQueuedPtsUs.coerceAtLeast(0L)
            codec.queueInputBuffer(index, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        }
    }

    private fun drainEncoder(endOfStream: Boolean) {
        val codec = encoder ?: return
        val info = MediaCodec.BufferInfo()
        while (true) {
            if (primerDiscardActive && System.nanoTime() >= primerDiscardDeadlineNs) {
                primerDiscardActive = false
                Log.i(
                    TAG,
                    "AAC primer discard ended at deadline (dropped $primerPacketsDropped packet(s))"
                )
            }
            val index = runCatching {
                codec.dequeueOutputBuffer(info, if (endOfStream) 10_000L else 0L)
            }.getOrElse {
                fail("Audio encoder failed: ${it.message ?: it.javaClass.simpleName}")
                return
            }
            when {
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!formatRegistered) {
                        val outputFormat = codec.outputFormat
                        if (outputFormat.containsKey("encoder-delay")) {
                            Log.i(
                                TAG,
                                "AAC output format encoder-delay=" +
                                    "${outputFormat.getInteger("encoder-delay")} " +
                                    "(not applied; negative priming + dropping packets <0 " +
                                    "is the compensation)"
                            )
                        }
                        muxerWriter.registerTrack(MuxerWriter.Track.AUDIO, outputFormat)
                        formatRegistered = true
                        onFormatReady()
                    }
                }
                index >= 0 -> {
                    val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    val isEos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    if (!isConfig && info.size > 0) {
                        if (info.presentationTimeUs < 0L) {
                            // Primer packet; never write a negative PTS.
                            primerPacketsDropped++
                        } else {
                            if (primerDiscardActive) {
                                primerDiscardActive = false
                                Log.i(
                                    TAG,
                                    "AAC primer discard ended at ptsUs=${info.presentationTimeUs} " +
                                        "(dropped $primerPacketsDropped packet(s))"
                                )
                            }
                            codec.getOutputBuffer(index)?.let { output ->
                                muxerWriter.write(MuxerWriter.Track.AUDIO, output, info)
                            }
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
