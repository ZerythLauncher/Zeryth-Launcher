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
 * duplicate or backwards timestamps.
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
    }

    private val lock = Any()
    private val trackIndices = HashMap<Track, Int>()
    private val lastPresentationTimeUs = HashMap<Track, Long>()

    private var started = false
    private var stopped = false
    private var failed = false
    private var errorReported = false

    /** Monotonic clock (ns) taken right after [MediaMuxer.start] returned. */
    @Volatile
    var startedAtNs: Long = 0L
        private set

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
                                startedAtNs = System.nanoTime()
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
                    val last = lastPresentationTimeUs[track]
                    if (last != null && info.presentationTimeUs <= last) {
                        info.presentationTimeUs = last + 1
                    }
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
