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

import android.app.Activity
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.PixelCopy
import java.lang.ref.WeakReference

private const val TAG = "WindowCapture"

/** Consecutive failed copies after which the source gives up and reports an error. */
private const val MAX_CONSECUTIVE_FAILURES = 30

/**
 * Window capture for the Rust engine.
 *
 * The Rust engine draws straight into the NativeActivity window (it has no
 * child surface or texture view), so frames are copied from the window with
 * [PixelCopy].  The destination is a pooled bitmap already at encoder size:
 * PixelCopy scales the source into the bitmap, so no full-resolution
 * intermediate bitmap and Canvas scale are needed (the spike showed that the
 * extra copy caused pacing slips).
 *
 * One copy is in flight at a time.  A successful copy is offered to the
 * [LatestFrameMailbox] (which drops the oldest pending frame when the encoder
 * falls behind) and a failed copy returns its buffer to the pool and counts a
 * dropped frame.  [MAX_CONSECUTIVE_FAILURES] failures in a row are fatal and
 * go to the controller through the error callback.
 */
internal class WindowCaptureSource(
    private val activityRef: WeakReference<Activity>,
    private val targetWidth: Int,
    private val targetHeight: Int,
    fps: Int,
) : CaptureSource {
    private val pool = BitmapPool(3, targetWidth, targetHeight)
    private val mailbox = LatestFrameMailbox(2) { pool.release(it) }
    private val frameRate = fps.coerceAtLeast(1)
    private val frameIntervalNanos = 1_000_000_000L / this.frameRate
    private val captureRunnable = Runnable { captureNext() }

    @Volatile
    private var running = false

    @Volatile
    private var accepting = false

    @Volatile
    private var failed = false

    /** Written by the controller thread on pause/resume, read by the capture thread. */
    @Volatile
    private var lastRequestNanos = 0L

    @Volatile
    private var handlerThread: HandlerThread? = null

    @Volatile
    private var handler: Handler? = null

    @Volatile
    private var consumer: Thread? = null

    @Volatile
    private var onError: ((String) -> Unit)? = null

    // ── capture thread only ────────────────────────────────────────────────
    private var inFlight = false
    private var consecutiveFailures = 0
    private var failuresThisSecond = 0
    private var logSecond = -1L
    private var lastFailureCode = PixelCopy.SUCCESS

    @Volatile
    private var initialWindowWidth = 0

    @Volatile
    private var initialWindowHeight = 0

    @Volatile
    private var sizeChangeLogged = false

    init {
        // Runs on the controller thread (never the main thread).
        pool.preallocate()
    }

    override fun start(sink: (Bitmap, Long) -> Unit, onError: (String) -> Unit) {
        if (running) return
        if (Build.VERSION.SDK_INT < 34) {
            // The host already gates on Android 14+ (see RustRecorderHost);
            // this keeps a direct call from touching PixelCopy below it.
            onError("Window capture requires Android 14+")
            return
        }
        this.onError = onError
        val decor = activityRef.get()?.window?.decorView
        initialWindowWidth = decor?.width ?: 0
        initialWindowHeight = decor?.height ?: 0
        if (initialWindowWidth <= 0 || initialWindowHeight <= 0) {
            onError("The game window is not ready for capture")
            return
        }
        Log.i(
            TAG,
            "Starting window capture: source=${initialWindowWidth}x$initialWindowHeight " +
                "target=${targetWidth}x$targetHeight @${frameRate}fps"
        )
        running = true
        val thread = HandlerThread("GameRecorderWindowCapture", Process.THREAD_PRIORITY_DISPLAY)
        thread.start()
        handlerThread = thread
        handler = Handler(thread.looper)
        consumer = Thread({ consume(sink) }, "GameRecorder-WindowFeeder").apply { start() }
    }

    override fun setAcceptingFrames(accept: Boolean) {
        accepting = accept
        if (!accept) {
            lastRequestNanos = 0L
            mailbox.drain()
            handler?.removeCallbacks(captureRunnable)
        } else if (running) {
            handler?.post(captureRunnable)
        }
    }

    override fun droppedFrames(): Long = mailbox.droppedFrames()

    override fun stop() {
        accepting = false
        running = false
        handler?.removeCallbacks(captureRunnable)
        mailbox.close()
        logWindowSizeIfChanged()
    }

    override fun release() {
        stop()
        // Drop anything still queued (including a not-yet-run PixelCopy
        // callback).  Its bitmap then never returns to the pool, so it is left
        // to the GC instead of being recycled while the copy could still write.
        handler?.removeCallbacksAndMessages(null)
        val thread = handlerThread
        thread?.quitSafely()
        thread?.join(1500L)
        val feeder = consumer
        feeder?.join(1500L)
        val captureAlive = thread?.isAlive == true
        val feederAlive = feeder?.isAlive == true
        if (captureAlive || feederAlive) {
            Log.w(TAG, "Capture threads still alive; bitmap pool left to GC")
        } else {
            pool.releaseAll()
            handlerThread = null
            handler = null
            consumer = null
        }
    }

    // ── capture loop (window capture thread) ───────────────────────────────

    private fun captureNext() {
        if (!running || !accepting || failed || inFlight) return
        val captureHandler = handler ?: return

        val now = SystemClock.elapsedRealtimeNanos()
        val waitNanos = lastRequestNanos + frameIntervalNanos - now
        if (waitNanos > 0L) {
            captureHandler.postDelayed(captureRunnable, waitNanos / 1_000_000L)
            return
        }

        val activity = activityRef.get()
        val window = activity?.window
        val decor = window?.decorView
        if (window == null || decor == null || decor.width <= 0 || decor.height <= 0) {
            mailbox.noteDropped()
            recordFailure(PixelCopy.ERROR_SOURCE_INVALID, "window unavailable")
            scheduleNext(0L)
            return
        }

        val bitmap = pool.acquire() ?: mailbox.stealOldest() ?: run {
            mailbox.noteDropped()
            scheduleNext(0L)
            return
        }

        inFlight = true
        lastRequestNanos = now
        val requestedAtNanos = now
        val listener = PixelCopy.OnPixelCopyFinishedListener { result ->
            // Completion time of the copy, in the shared System.nanoTime
            // domain.  requestedAtNanos is only used for pacing below.
            val completedAtNs = System.nanoTime()
            inFlight = false
            if (!running) {
                pool.release(bitmap)
            } else {
                if (result == PixelCopy.SUCCESS) {
                    if (consecutiveFailures > 0) {
                        Log.i(TAG, "Window capture recovered after $consecutiveFailures failure(s)")
                        consecutiveFailures = 0
                    }
                    if (accepting) {
                        mailbox.offer(bitmap, completedAtNs)
                    } else {
                        pool.release(bitmap)
                    }
                } else {
                    pool.release(bitmap)
                    mailbox.noteDropped()
                    recordFailure(result, null)
                }
                scheduleNext(SystemClock.elapsedRealtimeNanos() - requestedAtNanos)
            }
        }

        try {
            if (Build.VERSION.SDK_INT >= 34) {
                // srcRect null copies the whole window surface; the destination
                // bitmap is encoder-sized, so PixelCopy scales it for us.
                PixelCopy.request(window, null, bitmap, listener, captureHandler)
            } else {
                inFlight = false
                pool.release(bitmap)
                fail("Window capture requires Android 14+")
            }
        } catch (t: Throwable) {
            inFlight = false
            pool.release(bitmap)
            mailbox.noteDropped()
            recordFailure(PixelCopy.ERROR_UNKNOWN, t.message)
            scheduleNext(0L)
        }
    }

    private fun scheduleNext(spentNanos: Long) {
        if (!running || !accepting || failed) return
        val delayMs = ((frameIntervalNanos - spentNanos).coerceAtLeast(0L)) / 1_000_000L
        handler?.postDelayed(captureRunnable, delayMs)
    }

    private fun recordFailure(code: Int, note: String?) {
        if (!running) return
        consecutiveFailures++
        val name = resultName(code)
        if (consecutiveFailures == 1) {
            Log.w(TAG, "PixelCopy failed: $name${note?.let { " ($it)" } ?: ""}")
        }
        val second = SystemClock.elapsedRealtime() / 1000L
        if (second != logSecond) {
            if (failuresThisSecond > 0) {
                Log.w(
                    TAG,
                    "PixelCopy failures: $failuresThisSecond in the last second " +
                        "(last=${resultName(lastFailureCode)})"
                )
            }
            failuresThisSecond = 0
            logSecond = second
        }
        failuresThisSecond++
        lastFailureCode = code
        if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES && !failed) {
            fail("Window capture failed $consecutiveFailures times in a row ($name)")
        }
    }

    private fun fail(message: String) {
        if (failed) return
        failed = true
        Log.e(TAG, message)
        onError?.invoke(message)
    }

    private fun logWindowSizeIfChanged() {
        if (sizeChangeLogged || initialWindowWidth <= 0) return
        sizeChangeLogged = true
        val decor = activityRef.get()?.window?.decorView ?: return
        if (decor.width != initialWindowWidth || decor.height != initialWindowHeight) {
            Log.i(
                TAG,
                "Window size changed during capture: " +
                    "${initialWindowWidth}x$initialWindowHeight -> ${decor.width}x${decor.height}"
            )
        }
    }

    // ── feeder (encoder consumer thread) ───────────────────────────────────

    private fun consume(sink: (Bitmap, Long) -> Unit) {
        while (running) {
            val frame = mailbox.take(50L) ?: continue
            try {
                sink(frame.bitmap, frame.timestampNanos)
            } catch (t: Throwable) {
                Log.w(TAG, "Frame sink failed: ${t.message}")
            } finally {
                pool.release(frame.bitmap)
            }
        }
    }

    private fun resultName(code: Int): String = when (code) {
        PixelCopy.SUCCESS -> "SUCCESS"
        PixelCopy.ERROR_UNKNOWN -> "ERROR_UNKNOWN"
        PixelCopy.ERROR_TIMEOUT -> "ERROR_TIMEOUT"
        PixelCopy.ERROR_SOURCE_INVALID -> "ERROR_SOURCE_INVALID"
        PixelCopy.ERROR_SOURCE_NO_DATA -> "ERROR_SOURCE_NO_DATA"
        PixelCopy.ERROR_DESTINATION_INVALID -> "ERROR_DESTINATION_INVALID"
        else -> "ERROR_$code"
    }
}
