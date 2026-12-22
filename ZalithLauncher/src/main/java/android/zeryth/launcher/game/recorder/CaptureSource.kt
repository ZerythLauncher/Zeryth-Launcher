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
import android.os.SystemClock
import android.util.Log
import android.view.TextureView
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

private const val TAG = "GameCapture"

/**
 * Source of video frames for the recorder.
 *
 * [sink] is invoked on the capture consumer thread; the implementation returns
 * the frame bitmap to its pool as soon as [sink] returns.  [onError] reports a
 * fatal capture failure; it may be called from any capture thread and the
 * controller is responsible for marshalling it to its own thread.
 */
internal interface CaptureSource {
    fun start(sink: (Bitmap, Long) -> Unit, onError: (String) -> Unit)

    /** Gates capture without tearing the source down (pause / resume). */
    fun setAcceptingFrames(accept: Boolean)

    fun droppedFrames(): Long

    fun stop()

    /** Join the source threads and recycle the pooled buffers. */
    fun release()
}

/**
 * Host-supplied capture source selection for the next recording start.
 *
 * The Rust engine host registers one of these before [GameRecorder.start]; the
 * recorder consumes it and builds a [CaptureSource] instead of the default
 * [TextureCapture] (which stays the behavior when no spec is registered).
 *
 * @property sourceWidth width of the content being captured; the encoder
 *   configuration (and therefore the pooled bitmap size) derives from it
 * @property sourceHeight height of the content being captured
 * @property create builds the source on the recorder controller thread with the
 *   resolved encoder size and frame rate
 */
internal class CaptureSourceSpec(
    val sourceWidth: Int,
    val sourceHeight: Int,
    val create: (targetWidth: Int, targetHeight: Int, frameRate: Int) -> CaptureSource,
)

/**
 * Small bounded pool of encoder-sized ARGB bitmaps.
 *
 * All bitmaps are allocated lazily up to [capacity].  Once [releaseAll] has
 * been called (after the encoder thread stopped) late releases are recycled
 * instead of being pooled.
 */
internal class BitmapPool(
    private val capacity: Int,
    private val width: Int,
    private val height: Int,
) {
    private val lock = Any()
    private val free = ArrayDeque<Bitmap>()
    private var allocated = 0
    private var released = false

    /**
     * Allocate the pool up-front.  Called on the controller thread when a
     * session starts so the first captured frames never allocate on the main
     * thread.
     */
    fun preallocate() {
        synchronized(lock) {
            while (allocated < capacity) {
                allocated++
                free.addLast(Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888))
            }
        }
    }

    fun acquire(): Bitmap? = synchronized(lock) {
        free.removeFirstOrNull() ?: if (allocated < capacity) {
            allocated++
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        } else {
            null
        }
    }

    fun release(bitmap: Bitmap) {
        synchronized(lock) {
            if (!bitmap.isRecycled) {
                if (released || free.size >= capacity) {
                    bitmap.recycle()
                } else {
                    free.addLast(bitmap)
                }
            }
        }
    }

    fun releaseAll() {
        val pending = synchronized(lock) {
            released = true
            val copy = free.toList()
            free.clear()
            copy
        }
        pending.forEach { if (!it.isRecycled) it.recycle() }
    }
}

/**
 * Latest-frame mailbox between the capture producer (main thread) and the
 * surface feeder (consumer thread).
 *
 * The producer **never blocks**: when the queue is full the oldest pending
 * frame is discarded (counted in [droppedFrames]) and the new frame takes its
 * place.  This replaces the old unbounded `Handler.post` queue of bitmaps.
 */
internal class LatestFrameMailbox(
    private val capacity: Int = 2,
    private val onDiscard: (Bitmap) -> Unit,
) {
    class Frame(val bitmap: Bitmap, val timestampNanos: Long)

    private val lock = Any()
    private val queue = LinkedBlockingDeque<Frame>(capacity)
    private val dropped = AtomicLong()
    private val closed = AtomicBoolean(false)

    fun offer(bitmap: Bitmap, timestampNanos: Long) {
        synchronized(lock) {
            if (closed.get()) {
                onDiscard(bitmap)
            } else {
                val frame = Frame(bitmap, timestampNanos)
                while (!queue.offerLast(frame)) {
                    val oldest = queue.pollFirst()
                    if (oldest != null) {
                        dropped.incrementAndGet()
                        onDiscard(oldest.bitmap)
                    }
                }
            }
        }
    }

    fun take(timeoutMs: Long): Frame? = queue.pollFirst(timeoutMs, TimeUnit.MILLISECONDS)

    /** Reuse the oldest pending bitmap for a new capture, counting a drop. */
    fun stealOldest(): Bitmap? = synchronized(lock) {
        queue.pollFirst()?.also { dropped.incrementAndGet() }?.bitmap
    }

    fun noteDropped() {
        dropped.incrementAndGet()
    }

    fun droppedFrames(): Long = dropped.get()

    /** Discard pending frames but keep the mailbox usable (pause). */
    fun drain() {
        synchronized(lock) {
            while (true) {
                val frame = queue.pollFirst() ?: break
                onDiscard(frame.bitmap)
            }
        }
    }

    fun close() {
        synchronized(lock) {
            if (closed.compareAndSet(false, true)) {
                while (true) {
                    val frame = queue.pollFirst() ?: break
                    onDiscard(frame.bitmap)
                }
            }
        }
    }
}

/**
 * TextureView capture.
 *
 * The host forwards every rendered frame through [onFrameAvailable] (called on
 * the main thread from `VMActivity.onSurfaceTextureUpdated`).  Frames are
 * throttled to the configured frame rate, copied into a pooled bitmap that is
 * already at encoder size and pushed into [LatestFrameMailbox].
 *
 * `TextureView.getBitmap(Bitmap)` supports a bitmap whose size differs from the
 * view: the AOSP documentation states "The content of the surface texture will
 * be scaled to fit exactly inside the specified bitmap."  The current main
 * VMActivity magnifier uses the same reuse-into-bitmap API, so capturing into
 * an encoder-sized bitmap is safe on API 26+.
 */
internal class TextureCapture(
    width: Int,
    height: Int,
    frameRate: Int,
) : CaptureSource {
    private val pool = BitmapPool(3, width, height)
    private val mailbox = LatestFrameMailbox(2) { pool.release(it) }
    private val frameIntervalNanos = 1_000_000_000L / frameRate.coerceAtLeast(1)

    init {
        // Runs on the controller thread (never the main thread).
        pool.preallocate()
    }

    @Volatile
    private var accepting = false

    @Volatile
    private var running = false

    private var consumer: Thread? = null

    @Volatile
    private var lastCaptureNanos = 0L

    /** Main-thread only: counts frames offered to the mailbox for diagnostics. */
    private var offeredFrames = 0L

    /** Serialises in-flight capture with the final bitmap-pool release. */
    private val captureLock = Any()

    override fun start(sink: (Bitmap, Long) -> Unit, onError: (String) -> Unit) {
        if (running) return
        running = true
        consumer = Thread({ consume(sink) }, "GameRecorder-Feeder").apply { start() }
    }

    /** Gates capture without tearing the consumer down (pause / resume). */
    override fun setAcceptingFrames(accept: Boolean) {
        accepting = accept
        if (!accept) {
            lastCaptureNanos = 0L
            mailbox.drain()
        }
    }

    /**
     * Called on the main thread by the host.  Must stay cheap: no allocation
     * beyond the bounded pool and no blocking.
     */
    fun onFrameAvailable(tv: TextureView) {
        if (!accepting) return
        if (!tv.isAvailable || tv.width <= 0 || tv.height <= 0) return

        // Pacing uses the elapsed-realtime clock; only the offered frame
        // timestamp must be in the shared System.nanoTime domain.
        val now = SystemClock.elapsedRealtimeNanos()
        if (now - lastCaptureNanos < frameIntervalNanos) return
        lastCaptureNanos = now

        synchronized(captureLock) {
            // Re-check: release() may have set accepting=false and be waiting
            // for this lock to recycle the pool.
            if (!accepting) return
            val bitmap = pool.acquire() ?: mailbox.stealOldest() ?: run {
                mailbox.noteDropped()
                return
            }
            val captured = runCatching { tv.getBitmap(bitmap) }.getOrNull()
            if (captured == null) {
                pool.release(bitmap)
                return
            }
            // Completion time of the copy is the best estimate of when this
            // content was captured (getBitmap blocks until the frame is read).
            val completedAtNs = System.nanoTime()
            mailbox.offer(bitmap, completedAtNs)
            offeredFrames++
            if (offeredFrames == 1L || offeredFrames % 60L == 0L) {
                val surfaceTsNs = runCatching { tv.surfaceTexture?.timestamp }
                    .getOrNull() ?: -1L
                Log.i(
                    TAG,
                    "Texture frame #$offeredFrames: captureCompletionNs=$completedAtNs " +
                        "surfaceTimestampNs=$surfaceTsNs " +
                        "diffUs=${if (surfaceTsNs > 0L) (completedAtNs - surfaceTsNs) / 1_000L else -1L}"
                )
            }
        }
    }

    override fun droppedFrames(): Long = mailbox.droppedFrames()

    override fun stop() {
        accepting = false
        running = false
        mailbox.close()
    }

    /**
     * Join the feeder and recycle the pool.  Called by the controller once the
     * video encoder thread has stopped (never while it may still draw).
     */
    override fun release() {
        stop()
        val thread = consumer
        thread?.join(1500L)
        // Keep the reference when the join timed out so a later release()
        // can join again before the pool is recycled.
        if (thread == null || !thread.isAlive) consumer = null
        synchronized(captureLock) {
            if (thread?.isAlive == true) {
                Log.w(TAG, "Feeder thread still alive; bitmap pool left to GC")
            } else {
                pool.releaseAll()
            }
        }
    }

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
}
