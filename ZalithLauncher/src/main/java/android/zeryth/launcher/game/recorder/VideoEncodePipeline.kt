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

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.media.MediaCodec
import android.os.Process
import android.util.Log
import android.view.Surface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private const val TAG = "VideoEncodePipeline"
private const val CAPTURE_STAMP_CAPACITY = 8

/**
 * Tracks paused wall-clock intervals on the `System.nanoTime` timeline and
 * removes them from surface timestamps.
 *
 * MediaCodec surface buffers carry `CLOCK_MONOTONIC` timestamps.  A frame that
 * was queued before a pause is unaffected; only time after each pause start is
 * subtracted.  This avoids the old "subtract the whole paused duration from
 * every frame" bug, which made already-queued pre-pause frames jump backwards
 * after a resume.
 */
internal class PauseTimeline {
    private val lock = Any()
    private val intervals = ArrayList<LongArray>()
    private var openStartUs = -1L

    fun onPause(nowUs: Long) {
        synchronized(lock) {
            if (openStartUs < 0) openStartUs = nowUs
        }
    }

    fun onResume(nowUs: Long) {
        synchronized(lock) {
            val start = openStartUs
            if (start >= 0) {
                intervals.add(longArrayOf(start, nowUs))
                openStartUs = -1L
            }
        }
    }

    fun adjust(rawUs: Long): Long {
        synchronized(lock) {
            var pausedUs = 0L
            for (interval in intervals) {
                if (rawUs <= interval[0]) break
                pausedUs += minOf(rawUs, interval[1]) - interval[0]
            }
            if (openStartUs >= 0 && rawUs > openStartUs) {
                pausedUs += rawUs - openStartUs
            }
            return rawUs - pausedUs
        }
    }
}

/**
 * One H.264 encoder instance plus its output drain thread.
 *
 * The encoder and its input surface are created on [start]'s dedicated thread
 * (never on the main thread).  The host feeds frames with [drawFrame] from the
 * capture consumer thread and requests EOS with [requestEndOfStream].
 */
internal class VideoEncodePipeline(
    private val candidates: List<VideoEncoderConfig>,
    private val muxerWriter: MuxerWriter,
    private val pauseTimeline: PauseTimeline,
    private val onReady: () -> Unit,
    private val onPrimed: () -> Unit,
    private val onError: (String) -> Unit,
) {
    private val drainFinished = CountDownLatch(1)

    @Volatile
    private var codec: MediaCodec? = null

    @Volatile
    private var surface: Surface? = null

    @Volatile
    private var eosRequested = false

    @Volatile
    private var timestampAnchorUs = 0L

    @Volatile
    private var failed = false

    fun hasFailed(): Boolean = failed

    @Volatile
    var width: Int = 0
        private set

    @Volatile
    var height: Int = 0
        private set

    @Volatile
    var frameRate: Int = 0
        private set

    private var drainThread: Thread? = null
    private val drawRect = Rect()

    /**
     * Pairs a codec-surface post time with the capture time of the frame that
     * was drawn into it.  Written by the capture consumer thread, read by the
     * encoder drain thread; guarded by [captureStampLock].
     */
    private class CaptureStamp(val postUs: Long, val captureUs: Long)

    private val captureStampLock = Any()
    private val captureStamps = ArrayDeque<CaptureStamp>()
    private var mappedFrameCount = 0L

    fun start() {
        if (drainThread != null) return
        drainThread = Thread({ runEncoderThread() }, "GameRecorder-VideoEncoder").apply { start() }
    }

    /** Called by the controller as soon as [MediaMuxer.start] returned. */
    fun setTimestampAnchor(anchorUs: Long) {
        timestampAnchorUs = anchorUs
    }

    /**
     * Draw one captured frame into the codec input surface.
     *
     * @param captureUs capture-completion time of [bitmap] on the shared
     *   `System.nanoTime` timeline (microseconds).
     */
    fun drawFrame(bitmap: Bitmap, captureUs: Long) {
        val input = surface ?: return
        val canvas = try {
            lockSurface(input)
        } catch (t: Throwable) {
            Log.w(TAG, "Could not lock the encoder surface: ${t.message}")
            null
        } ?: return
        var posted = false
        try {
            drawRect.set(0, 0, canvas.width, canvas.height)
            canvas.drawBitmap(bitmap, null, drawRect, null)
        } catch (t: Throwable) {
            Log.w(TAG, "Could not draw frame: ${t.message}")
        } finally {
            runCatching { input.unlockCanvasAndPost(canvas) }.onSuccess { posted = true }
        }
        if (!posted) return
        val postUs = System.nanoTime() / 1_000L
        synchronized(captureStampLock) {
            if (captureStamps.size >= CAPTURE_STAMP_CAPACITY) captureStamps.removeFirst()
            captureStamps.addLast(CaptureStamp(postUs, captureUs))
        }
    }

    fun requestEndOfStream() {
        eosRequested = true
    }

    fun awaitDrain(timeoutMs: Long): Boolean =
        if (drainThread == null) true
        else drainFinished.await(timeoutMs, TimeUnit.MILLISECONDS)

    /**
     * Unblock and release the codec after [awaitDrain] timed out.  [MediaCodec.stop]
     * is the documented way to unblock a pending dequeue.
     */
    fun forceStop() {
        eosRequested = true
        runCatching { codec?.stop() }
        drainThread?.join(500L)
        runCatching { codec?.release() }
        codec = null
        runCatching { surface?.release() }
        surface = null
    }

    /** Release after the drain thread finished (normal path). */
    fun release() {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
        runCatching { surface?.release() }
        surface = null
    }

    private fun runEncoderThread() {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY) }
        try {
            val encoderAndSurface = createEncoder() ?: run {
                fail("No usable H.264 encoder was found for this device")
                return
            }
            val encoder = encoderAndSurface.first
            val inputSurface = encoderAndSurface.second
            codec = encoder
            surface = inputSurface
            onReady()

            drawBlackPrimer(inputSurface)

            val info = MediaCodec.BufferInfo()
            var primed = false
            var eosSignalled = false
            while (true) {
                if (eosRequested && !eosSignalled) {
                    eosSignalled = true
                    runCatching { encoder.signalEndOfInputStream() }
                        .onFailure {
                            fail("Could not finish the video stream: ${it.message}")
                        }
                }

                val index = try {
                    encoder.dequeueOutputBuffer(info, 10_000L)
                } catch (t: Throwable) {
                    fail("Video encoder failed: ${t.message ?: t.javaClass.simpleName}")
                    return
                }

                when {
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        muxerWriter.registerTrack(MuxerWriter.Track.VIDEO, encoder.outputFormat)
                        if (!primed) {
                            primed = true
                            onPrimed()
                        }
                    }
                    index >= 0 -> {
                        val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        val isEos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        if (!isConfig && info.size > 0) {
                            val adjusted = adjustPts(info.presentationTimeUs)
                            if (adjusted >= 0) {
                                info.presentationTimeUs = adjusted
                                encoder.getOutputBuffer(index)?.let { output ->
                                    muxerWriter.write(MuxerWriter.Track.VIDEO, output, info)
                                }
                            }
                        }
                        encoder.releaseOutputBuffer(index, false)
                        if (isEos) return
                    }
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Video encoder thread failed", t)
            fail("Video encoding failed: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            drainFinished.countDown()
        }
    }

    private fun fail(message: String) {
        failed = true
        onError(message)
    }

    private fun createEncoder(): Pair<MediaCodec, Surface>? {
        for (config in candidates) {
            var candidate: MediaCodec? = null
            var candidateSurface: Surface? = null
            try {
                val encoder = MediaCodec.createByCodecName(config.codecName)
                candidate = encoder
                encoder.configure(
                    config.toMediaFormat(),
                    null,
                    null,
                    MediaCodec.CONFIGURE_FLAG_ENCODE
                )
                // createInputSurface() is only valid between configure() and start().
                val inputSurface = encoder.createInputSurface()
                candidateSurface = inputSurface
                encoder.start()
                width = config.width
                height = config.height
                frameRate = config.frameRate
                Log.i(
                    TAG,
                    "Using ${config.codecName} ${config.width}x${config.height}" +
                        "@${config.frameRate} ${config.bitrate / 1000} kbps"
                )
                return encoder to inputSurface
            } catch (t: Throwable) {
                Log.w(TAG, "Encoder ${config.codecName} unusable: ${t.message}")
                runCatching { candidateSurface?.release() }
                runCatching { candidate?.release() }
            }
        }
        return null
    }

    private fun adjustPts(rawUs: Long): Long {
        val anchor = timestampAnchorUs
        if (anchor <= 0L) return -1L
        val chosen = synchronized(captureStampLock) { mapCaptureStampLocked(rawUs) }
        val mapped = chosen?.captureUs ?: rawUs
        mappedFrameCount++
        if (mappedFrameCount == 1L || mappedFrameCount % 300L == 0L) {
            if (chosen != null) {
                Log.i(
                    TAG,
                    "Mapped video frame #$mappedFrameCount: rawUs=$rawUs postUs=${chosen.postUs} " +
                        "captureUs=${chosen.captureUs} deltaRawUs=${chosen.captureUs - rawUs} " +
                        "deltaPostUs=${chosen.captureUs - chosen.postUs}"
                )
            } else {
                Log.i(
                    TAG,
                    "Mapped video frame #$mappedFrameCount: rawUs=$rawUs " +
                        "(no capture stamp; using raw timestamp)"
                )
            }
        }
        return pauseTimeline.adjust(mapped) - anchor
    }

    /**
     * Map a codec surface timestamp to the capture time of the frame that
     * produced it.  Picks the newest entry whose post time is not after
     * [rawUs] (or the oldest entry when [rawUs] predates all of them), evicts
     * entries up to the chosen one, and returns null when no stamp is pending.
     */
    private fun mapCaptureStampLocked(rawUs: Long): CaptureStamp? {
        if (captureStamps.isEmpty()) return null
        var chosenIndex = -1
        for (i in 0 until captureStamps.size) {
            if (captureStamps[i].postUs <= rawUs) {
                chosenIndex = i
            } else {
                break
            }
        }
        // rawUs is older than the first pending post: use the oldest stamp.
        if (chosenIndex < 0) chosenIndex = 0
        val chosen = captureStamps[chosenIndex]
        repeat(chosenIndex + 1) { captureStamps.removeFirst() }
        return chosen
    }

    private fun drawBlackPrimer(input: Surface) {
        val canvas = try {
            lockSurface(input)
        } catch (t: Throwable) {
            Log.w(TAG, "Black primer could not lock the surface: ${t.message}")
            return
        } ?: return
        var posted = false
        try {
            canvas.drawColor(Color.BLACK)
        } catch (t: Throwable) {
            Log.w(TAG, "Black primer failed: ${t.message}")
        } finally {
            runCatching { input.unlockCanvasAndPost(canvas) }.onSuccess { posted = true }
        }
        if (!posted) return
        // Stamp the primer with its own post time so its output packet maps to
        // itself (before the origin, hence dropped) instead of consuming the
        // first captured frame's capture stamp.
        val postUs = System.nanoTime() / 1_000L
        synchronized(captureStampLock) {
            if (captureStamps.size >= CAPTURE_STAMP_CAPACITY) captureStamps.removeFirst()
            captureStamps.addLast(CaptureStamp(postUs, postUs))
        }
    }

    private fun lockSurface(input: Surface): Canvas? = try {
        input.lockHardwareCanvas()
    } catch (_: Throwable) {
        input.lockCanvas(null)
    }
}
