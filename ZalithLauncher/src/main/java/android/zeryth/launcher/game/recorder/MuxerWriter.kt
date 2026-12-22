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

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import android.util.Log
import java.nio.ByteBuffer

/**
 * Single synchronized owner of the [MediaMuxer].
 *
 * Both encoder output threads register their tracks and write packets here.
 * The muxer is started exactly once, as soon as every expected track has been
 * registered.  The controller arms a two second timeout for that moment, so a
 * codec that never emits its output format becomes a visible error instead of a
 * hung session.
 *
 * Writes are refused before [start] and after [stop]; per-track presentation
 * timestamps are clamped to be strictly monotonic because MediaMuxer rejects
 * duplicate or backwards timestamps.  Overlaps are counted and logged; a
 * packet more than 40 ms behind its predecessor is dropped instead of clamped.
 */
internal class MuxerWriter(
    private val muxer: MediaMuxer,
    private val expectedTrackCount: Int,
    private val onStarted: () -> Unit,
    private val onError: (String) -> Unit,
) {
    enum class Track { VIDEO, AUDIO }

    companion object {
        private const val TAG = "MuxerWriter"
        /** Overlaps larger than this are dropped instead of clamped by +1 us. */
        private const val MAX_OVERLAP_LAG_US = 40_000L
    }

    private val lock = Any()
    private val trackIndices = HashMap<Track, Int>()
    private val lastPresentationTimeUs = HashMap<Track, Long>()

    private var started = false
    private var stopped = false
    private var failed = false
    private var errorReported = false

    // Timestamp overlap diagnostics (guarded by [lock]).
    private var overlapCount = 0L
    private var overlapDroppedCount = 0L
    private var maxOverlapLagUs = 0L
    private var overlapLogSecond = -1L
    private var overlapsThisSecond = 0
    private var overlapFirstLogged = false

    val isStarted: Boolean
        get() = synchronized(lock) { started }

    val hasFailed: Boolean
        get() = synchronized(lock) { failed }

    /**
     * Register a codec output format.  Returns the muxer track index, or -1
     * when the writer is already stopped/failed.
     */
    fun registerTrack(track: Track, format: MediaFormat): Int {
        var startedNow = false
        var result = -1
        synchronized(lock) {
            if (!stopped && !failed) {
                val existing = trackIndices[track]
                if (existing != null) {
                    result = existing
                } else {
                    val added = try {
                        muxer.addTrack(format)
                    } catch (t: Throwable) {
                        markFailedLocked("Could not add $track track: ${t.message}")
                        -1
                    }
                    if (added >= 0) {
                        trackIndices[track] = added
                        result = added
                        if (!started && trackIndices.size >= expectedTrackCount) {
                            try {
                                muxer.start()
                                started = true
                                startedNow = true
                            } catch (t: Throwable) {
                                markFailedLocked("Could not start muxer: ${t.message}")
                                result = -1
                            }
                        }
                    }
                }
            }
        }
        if (startedNow) onStarted()
        return result
    }

    /**
     * Write one encoded packet.  Returns false when the packet was discarded
     * (writer not started, stopped, failed, or the write threw).
     */
    fun write(track: Track, buffer: ByteBuffer, info: MediaCodec.BufferInfo): Boolean {
        var result = false
        synchronized(lock) {
            if (started && !stopped && !failed && info.size > 0) {
                val index = trackIndices[track]
                if (index != null) {
                    var dropOverlap = false
                    val last = lastPresentationTimeUs[track]
                    if (last != null && info.presentationTimeUs <= last) {
                        val behindUs = last - info.presentationTimeUs
                        overlapCount++
                        if (behindUs > maxOverlapLagUs) maxOverlapLagUs = behindUs
                        logOverlapLocked(track, info.presentationTimeUs, last, behindUs)
                        if (behindUs > MAX_OVERLAP_LAG_US) {
                            overlapDroppedCount++
                            dropOverlap = true
                        } else {
                            info.presentationTimeUs = last + 1
                        }
                    }
                    if (!dropOverlap) {
                        lastPresentationTimeUs[track] = info.presentationTimeUs

                        result = try {
                            muxer.writeSampleData(index, buffer, info)
                            true
                        } catch (t: Throwable) {
                            markFailedLocked("Muxer write failed for $track: ${t.message}")
                            false
                        }
                    }
                }
            }
        }
        return result
    }

    /**
     * Stop the muxer.  Returns true only when the file was finalised cleanly
     * (muxer had started, no write/format error happened, and stop succeeded).
     */
    fun stop(): Boolean {
        var result = false
        synchronized(lock) {
            stopped = true
            if (overlapCount > 0L) {
                Log.w(
                    TAG,
                    "Timestamp overlap summary: total=$overlapCount " +
                        "dropped=$overlapDroppedCount maxLagUs=$maxOverlapLagUs"
                )
            }
            if (started) {
                val ok = try {
                    muxer.stop()
                    true
                } catch (t: Throwable) {
                    reportErrorLocked("Could not finish the recording file: ${t.message}")
                    false
                }
                result = ok && !failed
            }
        }
        return result
    }

    /** Log overlaps sparsely: first occurrence, then one summary per second. */
    private fun logOverlapLocked(track: Track, ptsUs: Long, lastUs: Long, behindUs: Long) {
        if (!overlapFirstLogged) {
            overlapFirstLogged = true
            Log.w(
                TAG,
                "Non-monotonic $track PTS: ptsUs=$ptsUs lastUs=$lastUs behindUs=$behindUs " +
                    "(clamping <=$MAX_OVERLAP_LAG_US, dropping beyond)"
            )
        }
        val second = SystemClock.elapsedRealtime() / 1_000L
        if (second != overlapLogSecond) {
            if (overlapsThisSecond > 0) {
                Log.w(
                    TAG,
                    "Timestamp overlaps: $overlapsThisSecond in the last second " +
                        "(total=$overlapCount dropped=$overlapDroppedCount)"
                )
            }
            overlapsThisSecond = 0
            overlapLogSecond = second
        }
        overlapsThisSecond++
    }

    /** Release the muxer.  Must run after [stop]. */
    fun release() {
        synchronized(lock) {
            runCatching { muxer.release() }
                .onFailure { Log.w(TAG, "Muxer release failed: ${it.message}") }
        }
    }

    private fun markFailedLocked(message: String) {
        failed = true
        reportErrorLocked(message)
    }

    /**
     * Report at most one muxer error for the whole session.  [onError] must be
     * non-blocking (the controller posts it to its own thread).
     */
    private fun reportErrorLocked(message: String) {
        Log.e(TAG, message)
        if (!errorReported) {
            errorReported = true
            onError(message)
        }
    }
}
