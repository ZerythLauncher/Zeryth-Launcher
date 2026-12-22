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
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.media.projection.MediaProjection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.TextureView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private const val TAG = "GameRecorder"
private const val PRIMING_TIMEOUT_MS = 2_000L
private const val FINALISE_JOIN_TIMEOUT_MS = 2_000L
private const val TICK_INTERVAL_MS = 500L
private const val STALE_PENDING_MS = 5 * 60 * 1000L

/**
 * Gameplay recorder controller.
 *
 * Public API for the in-game UI (B1b):
 * ```
 * GameRecorder.state: StateFlow<RecordingState>
 * GameRecorder.start(context, projection)
 * GameRecorder.pause()
 * GameRecorder.resume()
 * GameRecorder.stopAndSave()
 * GameRecorder.dismissError()
 * GameRecorder.setMicEnabled(enabled)
 * GameRecorder.onTextureFrameAvailable(textureView)
 * GameRecorder.shutdownForHostDestroy()
 * ```
 *
 * Every state transition and every resource-lifetime decision runs on one
 * dedicated controller [HandlerThread].  Public methods only post events.
 * Codec, audio and capture threads never touch the state directly: they call
 * back through the controller handler.
 *
 * ## Host contract (B1b)
 * - Game-audio modes need a running [MediaProjectionForegroundService] and a
 *   [MediaProjection] token obtained **after** its `readyDeferred` completed.
 * - Service type mask: [RecorderAudioMode.GAME] -> MEDIA_PROJECTION,
 *   [RecorderAudioMode.GAME_MIC] -> MEDIA_PROJECTION|MICROPHONE,
 *   [RecorderAudioMode.MIC] -> MICROPHONE, [RecorderAudioMode.NONE] -> 0.
 * - Include MICROPHONE only when RECORD_AUDIO is granted.
 * - The recorder takes ownership of the projection: it is stopped when the
 *   session ends (and the foreground service is stopped with it).
 *
 * The output file is published (MediaStore `IS_PENDING = 0`) **only** after the
 * muxer stopped cleanly; any failure deletes the pending row/file and ends in
 * [RecordingState.Error].
 */
object GameRecorder {
    private val _state = MutableStateFlow<RecordingState>(RecordingState.Idle)
    val state: StateFlow<RecordingState> = _state.asStateFlow()

    private val controllerLock = Any()
    private var controllerThread: HandlerThread? = null
    private var controller: Handler? = null

    /** Set on the controller thread, read on the main thread. */
    @Volatile
    private var activeCapture: CaptureSource? = null

    /**
     * Host-provided capture source for the next start (the Rust window
     * capture); consumed by [handleStart].  Null keeps the default
     * [TextureCapture] fed by the registered game view.
     */
    @Volatile
    private var pendingCaptureSource: CaptureSourceSpec? = null

    /** Controller thread only. */
    private var session: Session? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            controller?.post { handleProjectionRevoked() }
        }
    }

    // ─────────────────────────────────────────────────────────── public API ──

    /**
     * Start a recording.
     *
     * @param context    any context; the application context is used
     * @param projection MediaProjection token for game-audio modes, null for
     *                   microphone-only / no-audio recording
     */
    fun start(context: Context, projection: MediaProjection?) {
        post { handleStart(context.applicationContext, projection) }
    }

    /**
     * Use a host-provided capture source for the next start instead of the
     * TextureView one.  The Rust engine host registers a window capture here;
     * the registration is one-shot and consumed by that start.  Passing null
     * restores the default.
     */
    internal fun setCaptureSource(spec: CaptureSourceSpec?) {
        pendingCaptureSource = spec
    }

    fun pause() {
        post { handlePause(RecordingPauseReason.USER) }
    }

    fun resume() {
        post { handleResume() }
    }

    fun stopAndSave() {
        post { handleStop(StopReason.USER) }
    }

    /**
     * Clear a terminal [RecordingState.Error] back to [RecordingState.Idle].
     *
     * The error state is intentionally sticky (nothing else would ever clear
     * it, since the failed session already released all its resources); the
     * in-game sheet exposes an explicit dismiss action for it.  Ignored in
     * every other state.
     */
    fun dismissError() {
        post {
            if (_state.value is RecordingState.Error) {
                setState(RecordingState.Idle)
            }
        }
    }

    fun setMicEnabled(enabled: Boolean) {
        post { handleSetMicEnabled(enabled) }
    }

    /**
     * Forwarded by the host from `TextureView.SurfaceTextureListener` /
     * `onSurfaceTextureUpdated`.  Safe to call from the main thread at any
     * time; frames are ignored unless a session is actively capturing.
     */
    fun onTextureFrameAvailable(tv: TextureView) {
        (activeCapture as? TextureCapture)?.onFrameAvailable(tv)
    }

    /**
     * Host activity is being destroyed.  Finalisation continues on its own
     * thread; the caller must not block on it.
     */
    fun shutdownForHostDestroy() {
        post { handleStop(StopReason.HOST_DESTROY) }
    }

    // ────────────────────────────────────────────────────────── controller ──

    private fun post(block: () -> Unit) {
        controller().post { block() }
    }

    private fun controller(): Handler {
        synchronized(controllerLock) {
            controller?.let { return it }
            val thread = HandlerThread("GameRecorder-Control").also { it.start() }
            controllerThread = thread
            return Handler(thread.looper).also { controller = it }
        }
    }

    private fun setState(value: RecordingState) {
        _state.value = value
    }

    // ──────────────────────────────────────────────────────────── starting ──

    private fun handleStart(context: Context, projection: MediaProjection?) {
        val handler = controller ?: return
        // One-shot host registration: never let a stale spec leak into a later
        // (Java) recording start.
        val captureSpec = pendingCaptureSource
        pendingCaptureSource = null
        when (_state.value) {
            RecordingState.Idle, is RecordingState.Error -> Unit
            else -> {
                Log.w(TAG, "Ignoring start in state ${_state.value}")
                return
            }
        }

        val view = GameSurfaceRegistry.getView()
        val sourceWidth: Int
        val sourceHeight: Int
        if (captureSpec == null) {
            if (view == null) {
                rejectStart(context, projection, "The game surface is not registered yet")
                return
            }
            if (view !is TextureView) {
                rejectStart(context, projection, "Recording requires a TextureView game surface")
                return
            }
            if (view.width <= 0 || view.height <= 0) {
                rejectStart(context, projection, "The game surface has no size")
                return
            }
            sourceWidth = view.width
            sourceHeight = view.height
        } else {
            // Window capture copies the activity window: no TextureView exists
            // in the Rust engine, so only the host-provided size is required.
            if (captureSpec.sourceWidth <= 0 || captureSpec.sourceHeight <= 0) {
                rejectStart(context, projection, "The capture window has no size")
                return
            }
            sourceWidth = captureSpec.sourceWidth
            sourceHeight = captureSpec.sourceHeight
        }

        val settings = RecorderSettings.snapshot()
        val hasRecordAudio = ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        settings.audioModeError(Build.VERSION.SDK_INT, projection != null, hasRecordAudio)?.let {
            rejectStart(context, projection, it)
            return
        }

        val newSession = Session(context, settings, projection, captureSpec)
        newSession.micEnabled = when (settings.audioMode) {
            RecorderAudioMode.NONE -> false
            // Validation already required RECORD_AUDIO for these two modes.
            RecorderAudioMode.MIC, RecorderAudioMode.GAME_MIC -> true
            RecorderAudioMode.GAME -> settings.micDefault && hasRecordAudio
        }
        if (settings.audioMode == RecorderAudioMode.GAME &&
            settings.micDefault && !hasRecordAudio
        ) {
            newSession.warning = "Microphone permission is missing; mic starts off"
        }
        session = newSession
        activeCapture = null
        setState(RecordingState.Preparing)
        val sourceKind = if (captureSpec != null) "window" else "view"
        Log.i(
            TAG,
            "Starting session ${newSession.sessionId}: mode=${settings.audioMode} " +
                "source=${sourceWidth}x${sourceHeight} ($sourceKind)"
        )

        projection?.let {
            try {
                it.registerCallback(projectionCallback, handler)
                newSession.projectionCallbackRegistered = true
            } catch (t: Throwable) {
                Log.w(TAG, "Could not register projection callback: ${t.message}")
            }
        }

        try {
            SessionMarker.sweep(context)

            val output = createPendingOutput(context, settings)
            newSession.output = output
            // Marker first, muxer second: a crash between the two leaves a
            // sweepable trace instead of an orphaned pending row.
            SessionMarker.write(newSession.sessionId, output)

            val muxer = MediaMuxer(
                output.pfd.fileDescriptor,
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            )
            val expectedTracks =
                if (settings.audioMode == RecorderAudioMode.NONE) 1 else 2
            val writer = MuxerWriter(
                muxer = muxer,
                expectedTrackCount = expectedTracks,
                onStarted = { handler.post { handleMuxerStarted() } },
                onError = { message -> handler.post { handleRuntimeError(message) } },
            )
            newSession.muxerWriter = writer

            val candidates = EncoderConfigResolver.resolve(sourceWidth, sourceHeight, settings)
            if (candidates.isEmpty()) {
                failSession("No H.264 encoder supports ${sourceWidth}x${sourceHeight}")
                return
            }

            newSession.video = VideoEncodePipeline(
                candidates = candidates,
                muxerWriter = writer,
                pauseTimeline = newSession.pauseTimeline,
                onReady = {},
                onPrimed = { handler.post { handleVideoPrimed() } },
                onError = { message -> handler.post { handleRuntimeError(message) } },
            )

            if (settings.audioMode != RecorderAudioMode.NONE) {
                newSession.audio = AudioCaptureEngine(
                    context = context,
                    settings = settings,
                    projection = projection,
                    muxerWriter = writer,
                    onFormatReady = { handler.post { handleAudioPrimed() } },
                    onWarning = { message -> handler.post { handleWarning(message) } },
                    onError = { message -> handler.post { handleRuntimeError(message) } },
                ).also { it.setMicEnabled(newSession.micEnabled) }
            }

            newSession.video?.start()
            newSession.audio?.start()

            val primingTimeout = Runnable { handlePrimingTimeout(newSession) }
            newSession.primingTimeout = primingTimeout
            handler.postDelayed(primingTimeout, PRIMING_TIMEOUT_MS)
        } catch (t: Throwable) {
            Log.e(TAG, "Could not start recording", t)
            failSession("Could not start recording: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    /** Validation failure before any output/session resource exists. */
    private fun failStart(message: String) {
        Log.e(TAG, message)
        setState(RecordingState.Error(message))
    }

    /**
     * Reject a start request: the caller already handed us the projection, so
     * do not leak it (and its foreground service) just because validation failed.
     */
    private fun rejectStart(context: Context, projection: MediaProjection?, message: String) {
        failStart(message)
        runCatching { projection?.stop() }
        runCatching { MediaProjectionForegroundService.stop(context) }
    }

    /** Failure inside a live session: tear down and end in Error. */
    private fun failSession(message: String) {
        val current = session
        if (current == null) {
            failStart(message)
            return
        }
        if (current.finalising) return
        current.errorMessage = message
        handleStop(StopReason.RUNTIME_ERROR)
    }

    private fun handleVideoPrimed() {
        session?.videoPrimed = true
    }

    private fun handleAudioPrimed() {
        session?.audioPrimed = true
    }

    private fun handlePrimingTimeout(target: Session) {
        if (session !== target || target.finalising) return
        // The muxer may have started just before this message ran; the
        // handleMuxerStarted callback is then already queued.
        if (target.muxerStarted || target.muxerWriter?.isStarted == true) return
        Log.e(
            TAG,
            "Encoder priming timed out (video=${target.videoPrimed}, audio=${target.audioPrimed})"
        )
        target.errorMessage = "Timed out while preparing the recorder"
        handleStop(StopReason.RUNTIME_ERROR)
    }

    // ──────────────────────────────────────────────────────────── recording ──

    private fun handleMuxerStarted() {
        val current = session ?: return
        if (current.finalising || _state.value !is RecordingState.Preparing) return

        current.muxerStarted = true
        val video = current.video ?: run {
            failSession("Recorder pipeline is missing")
            return
        }
        current.primingTimeout?.let { controller?.removeCallbacks(it) }

        // Capture starts only now that the muxer is open.
        val capture = try {
            current.captureSpec?.create(
                video.width,
                video.height,
                video.frameRate.coerceAtLeast(1)
            ) ?: TextureCapture(video.width, video.height, video.frameRate.coerceAtLeast(1))
        } catch (t: Throwable) {
            failSession("Not enough memory for the capture buffers")
            return
        }
        current.captureStarted = true
        current.capture = capture
        activeCapture = capture
        // Single timestamp origin for both streams (System.nanoTime, i.e.
        // CLOCK_MONOTONIC, the same domain as AudioTimestamp TIMEBASE_MONOTONIC
        // and MediaCodec surface timestamps).  Audio capture is enabled first so
        // the records start early; audio captured before the origin is trimmed
        // by the PTS math instead of being dropped by wall-clock ordering.
        current.audio?.enableCapture()
        val originUs = System.nanoTime() / 1_000L
        video.setTimestampAnchor(originUs)
        current.audio?.setTimestampAnchor(originUs)

        capture.start(
            sink = { bitmap, tsNs -> video.drawFrame(bitmap, tsNs / 1_000L) },
            onError = { message -> controller?.post { handleRuntimeError(message) } },
        )
        capture.setAcceptingFrames(true)

        current.accumulatedMs = 0L
        current.resumeAtMs = SystemClock.elapsedRealtime()
        setState(
            RecordingState.Recording(
                elapsedMs = 0L,
                micEnabled = current.micEnabled,
                droppedFrames = 0L,
                warning = current.warning,
            )
        )
        scheduleTick(current)
        Log.i(TAG, "Recording started (${video.width}x${video.height}) originUs=$originUs")
    }

    private fun handlePause(reason: RecordingPauseReason) {
        val current = session ?: return
        if (current.finalising) return
        val state = _state.value
        if (state !is RecordingState.Recording) return

        val now = SystemClock.elapsedRealtime()
        current.accumulatedMs += (now - current.resumeAtMs).coerceAtLeast(0L)
        current.capture?.setAcceptingFrames(false)
        current.audio?.pause()
        current.pauseTimeline.onPause(System.nanoTime() / 1_000L)
        setState(
            RecordingState.Paused(
                reason = reason,
                elapsedMs = current.accumulatedMs,
                micEnabled = current.micEnabled,
            )
        )
    }

    private fun handleResume() {
        val current = session ?: return
        if (current.finalising) return
        if (_state.value !is RecordingState.Paused) return

        current.pauseTimeline.onResume(System.nanoTime() / 1_000L)
        current.audio?.resume()
        current.capture?.setAcceptingFrames(true)
        current.resumeAtMs = SystemClock.elapsedRealtime()
        setState(
            RecordingState.Recording(
                elapsedMs = current.accumulatedMs,
                micEnabled = current.micEnabled,
                droppedFrames = current.capture?.droppedFrames() ?: 0L,
                warning = current.warning,
            )
        )
    }

    private fun handleSetMicEnabled(enabled: Boolean) {
        val current = session ?: return
        if (current.finalising) return
        if (current.settings.audioMode == RecorderAudioMode.NONE) return
        if (enabled && ContextCompat.checkSelfPermission(
                current.context, Manifest.permission.RECORD_AUDIO
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            handleWarning("Microphone permission is missing; mic stays off")
            return
        }

        current.micEnabled = enabled
        current.audio?.setMicEnabled(enabled)
        when (val state = _state.value) {
            is RecordingState.Recording -> _state.value = state.copy(micEnabled = enabled)
            is RecordingState.Paused -> _state.value = state.copy(micEnabled = enabled)
            else -> Unit
        }
    }

    private fun handleWarning(message: String) {
        val current = session ?: return
        Log.w(TAG, message)
        current.warning = message
        val state = _state.value
        if (state is RecordingState.Recording) {
            _state.value = state.copy(warning = message)
        }
    }

    private fun handleRuntimeError(message: String) {
        val current = session ?: return
        if (current.finalising) return
        Log.e(TAG, message)
        current.errorMessage = message
        handleStop(StopReason.RUNTIME_ERROR)
    }

    private fun handleProjectionRevoked() {
        val current = session ?: return
        if (current.finalising) return
        Log.w(TAG, "MediaProjection was revoked")
        current.warning = "Screen capture permission was revoked"
        handleStop(StopReason.PROJECTION_REVOKED)
    }

    // ──────────────────────────────────────────────────────────────── ticker ──

    private fun scheduleTick(target: Session) {
        val runnable = Runnable { handleTick(target) }
        target.tick = runnable
        controller?.postDelayed(runnable, TICK_INTERVAL_MS)
    }

    private fun handleTick(target: Session) {
        if (session !== target || target.finalising) return
        val state = _state.value
        val now = SystemClock.elapsedRealtime()
        val elapsedMs = when (state) {
            is RecordingState.Recording ->
                target.accumulatedMs + (now - target.resumeAtMs).coerceAtLeast(0L)
            is RecordingState.Paused -> target.accumulatedMs
            else -> return
        }

        when (state) {
            is RecordingState.Recording -> _state.value = state.copy(
                elapsedMs = elapsedMs,
                micEnabled = target.micEnabled,
                droppedFrames = target.capture?.droppedFrames() ?: 0L,
                warning = target.warning,
            )
            is RecordingState.Paused -> _state.value = state.copy(
                elapsedMs = elapsedMs,
                micEnabled = target.micEnabled,
            )
            else -> Unit
        }

        val maxDurationMs = target.settings.maxDurationMinutes * 60_000L
        if (maxDurationMs > 0 && elapsedMs >= maxDurationMs && !target.maxDurationReached) {
            target.maxDurationReached = true
            handleStop(StopReason.MAX_DURATION)
            return
        }

        scheduleTick(target)
    }

    // ────────────────────────────────────────────────────────────── stopping ──

    private fun handleStop(reason: StopReason) {
        val current = session ?: return
        if (current.finalising) return
        if (_state.value is RecordingState.Idle) return

        current.finalising = true
        current.stopReason = reason
        current.primingTimeout?.let { controller?.removeCallbacks(it); current.primingTimeout = null }
        current.tick?.let { controller?.removeCallbacks(it); current.tick = null }

        activeCapture?.setAcceptingFrames(false)
        setState(RecordingState.Finalising)

        current.capture?.stop()
        current.audio?.requestStop()
        // Video EOS is requested by the finalise thread after the capture
        // consumer stopped, so no input buffer can be queued after EOS.

        Thread({ finaliseSession(current) }, "GameRecorder-Finalise").start()
    }

    /**
     * Runs off the controller thread.  EOS was already requested; wait for the
     * codec threads (bounded), then close the muxer and decide whether the file
     * may be published.
     */
    private fun finaliseSession(current: Session) {
        var finalState: RecordingState = RecordingState.Error("The recording could not be saved")
        try {
            // Join the capture consumer first: after this no frame can be drawn
            // into the encoder surface, so signalling EOS is race-free.
            current.capture?.release()
            current.video?.requestEndOfStream()

            val videoJoined = current.video?.awaitDrain(FINALISE_JOIN_TIMEOUT_MS) ?: true
            val audioJoined = current.audio?.awaitFinished(FINALISE_JOIN_TIMEOUT_MS) ?: true

            if (!videoJoined) {
                Log.w(TAG, "Video encoder did not stop in time, forcing")
                current.video?.forceStop()
            }
            if (!audioJoined) {
                Log.w(TAG, "Audio encoder did not stop in time, forcing")
                current.audio?.forceStop()
            }

            val writer = current.muxerWriter
            val hadMuxerStarted = current.muxerStarted || writer?.isStarted == true
            val muxerStopped = writer?.stop() ?: false
            val writerFailed = writer?.hasFailed == true

            current.video?.release()
            current.audio?.forceStop()
            // Second pass: recycle the bitmap pool now that the encoder stopped.
            current.capture?.release()

            writer?.release()
            current.output?.close()

            val pipelineFailed =
                current.video?.hasFailed() == true || current.audio?.hasFailed() == true
            val fullSuccess = current.captureStarted && videoJoined && audioJoined &&
                muxerStopped && !writerFailed && !pipelineFailed &&
                current.stopReason != StopReason.RUNTIME_ERROR

            val output = current.output
            if (fullSuccess) {
                // Clear first: a crash between publish and clear must never
                // leave a marker that a later sweep could delete a valid file by.
                SessionMarker.clear()
                val published = if (output == null) {
                    false
                } else {
                    runCatching { publishOutput(current.context, output) }.isSuccess
                }
                if (published) {
                    finalState = RecordingState.Idle
                    Log.i(TAG, "Recording saved: ${output?.uri ?: output?.file}")
                } else {
                    deleteOutput(current.context, output)
                    finalState = RecordingState.Error("The recording could not be published")
                }
            } else {
                deleteOutput(current.context, output)
                SessionMarker.clear()
                val cancelledBeforeCapture = !current.captureStarted &&
                    (current.stopReason == StopReason.USER ||
                        current.stopReason == StopReason.HOST_DESTROY)
                val error = current.errorMessage
                finalState = when {
                    error != null -> RecordingState.Error(error)
                    (hadMuxerStarted || current.captureStarted) && !cancelledBeforeCapture ->
                        RecordingState.Error("The recording could not be saved")
                    else -> RecordingState.Idle
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Finalise failed", t)
            // Best-effort cleanup: the normal path may have been interrupted
            // half way.  All release methods are idempotent.
            runCatching { current.video?.release() }
            runCatching { current.audio?.forceStop() }
            runCatching { current.capture?.release() }
            runCatching { current.muxerWriter?.release() }
            runCatching { current.output?.close() }
            deleteOutput(current.context, current.output)
            SessionMarker.clear()
            finalState = RecordingState.Error(
                "The recording could not be saved: ${t.message ?: t.javaClass.simpleName}"
            )
        } finally {
            cleanupProjection(current)
            controller?.post {
                if (session === current) {
                    session = null
                    activeCapture = null
                    setState(finalState)
                }
            }
        }
    }

    private fun cleanupProjection(current: Session) {
        current.projection?.let { projection ->
            if (current.projectionCallbackRegistered) {
                runCatching { projection.unregisterCallback(projectionCallback) }
            }
            runCatching { projection.stop() }
        }
        current.projection = null
        runCatching { MediaProjectionForegroundService.stop(current.context) }
    }

    // ────────────────────────────────────────────────────────── output entry ──

    private fun createPendingOutput(
        context: Context,
        settings: RecorderSettingsSnapshot,
    ): PendingOutput {
        val displayName = buildDisplayName(settings)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, settings.outputFolder.trim('/'))
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val collection =
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = context.contentResolver.insert(collection, values)
                ?: throw IOException("Could not create a MediaStore entry")
            val pfd = context.contentResolver.openFileDescriptor(uri, "rw")
                ?: throw IOException("Could not open the MediaStore entry")
            return PendingOutput(uri = uri, file = null, pfd = pfd)
        }

        if (ContextCompat.checkSelfPermission(
                context, Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            throw SecurityException(
                "Storage permission is required to save recordings on this Android version"
            )
        }
        @Suppress("DEPRECATION")
        val root = Environment.getExternalStorageDirectory()
        val folder = File(root, settings.outputFolder.trim('/'))
        folder.mkdirs()
        var file = File(folder, displayName)
        var suffix = 1
        while (file.exists()) {
            file = File(folder, displayName.removeSuffix(".mp4") + "_$suffix.mp4")
            suffix++
        }
        val pfd = ParcelFileDescriptor.open(
            file,
            ParcelFileDescriptor.MODE_READ_WRITE or
                ParcelFileDescriptor.MODE_CREATE or
                ParcelFileDescriptor.MODE_TRUNCATE
        )
        return PendingOutput(uri = null, file = file, pfd = pfd)
    }

    private fun buildDisplayName(settings: RecorderSettingsSnapshot): String {
        val prefix = settings.filenamePrefix
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .take(48)
            .ifBlank { RecorderSettings.DEFAULT_FILENAME_PREFIX }
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return "${prefix}_$timestamp.mp4"
    }

    private fun publishOutput(context: Context, output: PendingOutput) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val uri = output.uri ?: throw IOException("Pending MediaStore entry is missing")
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.IS_PENDING, 0)
            }
            val rows = context.contentResolver.update(uri, values, null, null)
            if (rows <= 0) throw IOException("MediaStore refused to publish the recording")
        } else {
            val file = output.file ?: throw IOException("Pending recording file is missing")
            MediaScannerConnection.scanFile(
                context, arrayOf(file.absolutePath), arrayOf("video/mp4"), null
            )
        }
    }

    private fun deleteOutput(context: Context, output: PendingOutput?) {
        if (output == null) return
        runCatching { output.pfd.close() }
        val uri = output.uri
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri != null) {
            runCatching { context.contentResolver.delete(uri, null, null) }
                .onFailure { Log.w(TAG, "Could not delete pending recording: ${it.message}") }
        } else {
            runCatching { output.file?.delete() }
        }
    }

    // ─────────────────────────────────────────────────────── internal types ──

    private enum class StopReason {
        USER,
        PROJECTION_REVOKED,
        RUNTIME_ERROR,
        HOST_DESTROY,
        MAX_DURATION,
    }

    private class PendingOutput(
        val uri: Uri?,
        val file: File?,
        val pfd: ParcelFileDescriptor,
    ) {
        fun close() {
            runCatching { pfd.close() }
        }
    }

    private class Session(
        val context: Context,
        val settings: RecorderSettingsSnapshot,
        var projection: MediaProjection?,
        val captureSpec: CaptureSourceSpec?,
    ) {
        val sessionId: String = UUID.randomUUID().toString()
        val pauseTimeline = PauseTimeline()

        var output: PendingOutput? = null
        var muxerWriter: MuxerWriter? = null
        var video: VideoEncodePipeline? = null
        var audio: AudioCaptureEngine? = null
        var capture: CaptureSource? = null

        var projectionCallbackRegistered = false
        var finalising = false
        var captureStarted = false
        var muxerStarted = false
        var errorMessage: String? = null
        var warning: String? = null
        var stopReason: StopReason? = null

        var micEnabled = false
        var accumulatedMs = 0L
        var resumeAtMs = 0L

        var videoPrimed = false
        var audioPrimed = false
        var maxDurationReached = false
        var primingTimeout: Runnable? = null
        var tick: Runnable? = null
    }

    // ─────────────────────────────────────────────────────── session marker ──

    /**
     * Crash-safe trace of the pending output, stored in the multi-process
     * recorder MMKV.  Written before the muxer is opened, cleared after the
     * file was published or deleted.
     */
    private object SessionMarker {
        private const val KEY_SESSION_ID = "session.id"
        private const val KEY_URI = "session.uri"
        private const val KEY_PATH = "session.path"
        private const val KEY_STARTED_AT = "session.startedAt"

        fun write(sessionId: String, output: PendingOutput) {
            val mmkv = recorderMMKV()
            // Never leave a stale URI/path from a previous session behind.
            mmkv.removeValueForKey(KEY_URI)
            mmkv.removeValueForKey(KEY_PATH)
            mmkv.putString(KEY_SESSION_ID, sessionId)
            output.uri?.let { mmkv.putString(KEY_URI, it.toString()) }
            output.file?.let { mmkv.putString(KEY_PATH, it.absolutePath) }
            mmkv.putLong(KEY_STARTED_AT, System.currentTimeMillis())
            mmkv.apply()
        }

        fun clear() {
            val mmkv = recorderMMKV()
            mmkv.removeValueForKey(KEY_SESSION_ID)
            mmkv.removeValueForKey(KEY_URI)
            mmkv.removeValueForKey(KEY_PATH)
            mmkv.removeValueForKey(KEY_STARTED_AT)
            mmkv.apply()
        }

        /**
         * Delete leftovers from a crashed session: the marker's output plus
         * this app's own pending MediaStore rows older than five minutes.
         */
        fun sweep(context: Context) {
            val mmkv = recorderMMKV()
            val startedAt = mmkv.getLong(KEY_STARTED_AT, 0L)
            if (startedAt > 0L && System.currentTimeMillis() - startedAt > STALE_PENDING_MS) {
                val uri = mmkv.getString(KEY_URI, "")?.takeIf { it.isNotEmpty() }
                val path = mmkv.getString(KEY_PATH, "")?.takeIf { it.isNotEmpty() }
                if (uri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val parsed = Uri.parse(uri)
                    // Only remove rows that are still pending: a published
                    // recording must survive a stale marker.
                    val stillPending = runCatching {
                        context.contentResolver.query(
                            parsed, arrayOf(MediaStore.Video.Media.IS_PENDING), null, null, null
                        )?.use { cursor -> cursor.moveToFirst() && cursor.getInt(0) == 1 } ?: false
                    }.getOrDefault(false)
                    if (stillPending) {
                        runCatching { context.contentResolver.delete(parsed, null, null) }
                    }
                }
                path?.let { runCatching { File(it).delete() } }
                clear()
            }

            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return

            val collection =
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val cutoffSeconds = (System.currentTimeMillis() - STALE_PENDING_MS) / 1000L
            val selection = "${MediaStore.Video.Media.IS_PENDING} = 1 AND " +
                "${MediaStore.Video.Media.DATE_ADDED} < ? AND " +
                "${MediaStore.MediaColumns.OWNER_PACKAGE_NAME} = ?"
            val selectionArgs = arrayOf(cutoffSeconds.toString(), context.packageName)
            var deleted = 0
            runCatching {
                context.contentResolver.query(
                    collection,
                    arrayOf(MediaStore.Video.Media._ID),
                    selection,
                    selectionArgs,
                    null
                )?.use { cursor ->
                    val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                    while (cursor.moveToNext()) {
                        val itemUri =
                            ContentUris.withAppendedId(collection, cursor.getLong(idColumn))
                        if (context.contentResolver.delete(itemUri, null, null) > 0) {
                            deleted++
                        }
                    }
                }
            }.onFailure {
                Log.w(TAG, "Stale pending sweep failed: ${it.message}")
            }
            if (deleted > 0) Log.i(TAG, "Deleted $deleted stale pending recording(s)")
        }
    }
}
