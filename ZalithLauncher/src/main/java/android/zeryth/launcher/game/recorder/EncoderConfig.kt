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

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

private const val TAG = "EncoderConfig"

/**
 * Fully resolved H.264 encoder configuration for one candidate encoder.
 */
internal data class VideoEncoderConfig(
    val codecName: String,
    val width: Int,
    val height: Int,
    val bitrate: Int,
    val frameRate: Int,
    val iFrameIntervalSeconds: Int,
    val profile: Int?,
    val level: Int?,
    val bitrateMode: Int?,
) {
    fun toMediaFormat(): MediaFormat = MediaFormat.createVideoFormat(
        MediaFormat.MIMETYPE_VIDEO_AVC, width, height
    ).apply {
        setInteger(
            MediaFormat.KEY_COLOR_FORMAT,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
        )
        setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        setInteger(MediaFormat.KEY_FRAME_RATE, frameRate)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, iFrameIntervalSeconds)
        profile?.let { setInteger(MediaFormat.KEY_PROFILE, it) }
        level?.let { setInteger(MediaFormat.KEY_LEVEL, it) }
        bitrateMode?.let { setInteger(MediaFormat.KEY_BITRATE_MODE, it) }
    }
}

/**
 * Resolves the list of usable H.264 encoders for the current device, best
 * candidate first.
 *
 * Hardware encoders are preferred (name heuristics before API 29, the platform
 * flags from API 29).  Encoders that cannot handle the requested size,
 * alignment, frame rate or bitrate are skipped.  The pipeline tries the
 * candidates in order so a codec that fails `configure()` does not kill the
 * session while another encoder could work.
 */
internal object EncoderConfigResolver {
    private val SOFTWARE_NAME_HINTS = listOf(
        "google", "android", "software", "sw.", "omx.google", "c2.android"
    )
    private val HARDWARE_NAME_HINTS = listOf(
        "qcom", "qti", "qualcomm", "mtk", "mediatek", "exynos", "hisi", "kirin",
        "intel", "nvidia", "tegra", "amd", "amlogic", "rockchip", "sprd", "unisoc"
    )

    fun resolve(
        viewWidth: Int,
        viewHeight: Int,
        settings: RecorderSettingsSnapshot,
    ): List<VideoEncoderConfig> {
        if (viewWidth <= 0 || viewHeight <= 0) return emptyList()

        val codecInfos = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        }.getOrElse {
            Log.e(TAG, "Could not enumerate codecs: ${it.message}")
            return emptyList()
        }

        val avcEncoders = codecInfos.filter { info ->
            info.isEncoder && info.supportedTypes.any {
                it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true)
            }
        }.sortedWith(compareBy<MediaCodecInfo>({ hardwareRank(it) }, { it.name }))

        val landscape = viewWidth >= viewHeight
        val cap = settings.resolution.shortSideCap

        return avcEncoders.mapNotNull { info ->
            resolveForCodec(info, viewWidth, viewHeight, landscape, cap, settings)
        }
    }

    private fun resolveForCodec(
        info: MediaCodecInfo,
        viewWidth: Int,
        viewHeight: Int,
        landscape: Boolean,
        shortSideCap: Int,
        settings: RecorderSettingsSnapshot,
    ): VideoEncoderConfig? {
        val caps = runCatching {
            info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
        }.getOrNull() ?: return null
        val video = caps.videoCapabilities ?: return null

        // H.264 requires even dimensions even if a codec claims alignment 1.
        val alignW = video.widthAlignment.coerceAtLeast(2)
        val alignH = video.heightAlignment.coerceAtLeast(2)
        val maxW = (video.supportedWidths.upper / alignW) * alignW
        val maxH = (video.supportedHeights.upper / alignH) * alignH
        if (maxW <= 0 || maxH <= 0) return null

        val minW = alignUp(maxOf(320, video.supportedWidths.lower), alignW).coerceAtMost(maxW)
        val minH = alignUp(maxOf(180, video.supportedHeights.lower), alignH).coerceAtMost(maxH)
        if (minW > maxW || minH > maxH) return null

        // Resolution preset caps the short side (height in landscape).
        val capW = if (shortSideCap > 0 && !landscape) shortSideCap else Int.MAX_VALUE
        val capH = if (shortSideCap > 0 && landscape) shortSideCap else Int.MAX_VALUE

        val (width, height) = fitSize(
            srcWidth = viewWidth,
            srcHeight = viewHeight,
            maxWidth = min(maxW, capW),
            maxHeight = min(maxH, capH),
            widthAlignment = alignW,
            heightAlignment = alignH,
            minWidth = minW,
            minHeight = minH,
        )
        if (!video.isSizeSupported(width, height)) {
            Log.w(TAG, "${info.name}: ${width}x$height not supported")
            return null
        }

        var frameRate = settings.frameRate.fps
        runCatching { video.getSupportedFrameRatesFor(width, height) }.getOrNull()?.let { range ->
            frameRate = frameRate.toDouble().coerceIn(range.lower, range.upper).roundToInt()
        }
        if (frameRate <= 0) return null

        val bitrate = resolveBitrate(width, height, frameRate, settings, video.bitrateRange.lower, video.bitrateRange.upper)
        val profileLevel = chooseProfileLevel(caps, width, height, frameRate, bitrate)
        val bitrateMode = chooseBitrateMode(caps)

        return VideoEncoderConfig(
            codecName = info.name,
            width = width,
            height = height,
            bitrate = bitrate,
            frameRate = frameRate,
            iFrameIntervalSeconds = settings.iframeSeconds,
            profile = profileLevel?.first,
            level = profileLevel?.second,
            bitrateMode = bitrateMode,
        )
    }

    private fun resolveBitrate(
        width: Int,
        height: Int,
        frameRate: Int,
        settings: RecorderSettingsSnapshot,
        minBitrate: Int,
        maxBitrate: Int,
    ): Int {
        val bitsPerPixel = when (settings.quality) {
            RecorderQuality.LOW -> 0.07
            RecorderQuality.MEDIUM -> 0.10
            RecorderQuality.HIGH -> 0.14
            // 0 = automatic: fall back to the medium preset.
            RecorderQuality.CUSTOM -> if (settings.customBitrateKbps > 0) 0.0 else 0.10
        }
        val desired = if (settings.quality == RecorderQuality.CUSTOM && settings.customBitrateKbps > 0) {
            settings.customBitrateKbps.toLong() * 1000L
        } else {
            (width.toLong() * height.toLong() * frameRate.toLong() * bitsPerPixel).toLong()
        }
        return desired.coerceIn(minBitrate.toLong(), maxBitrate.toLong()).toInt()
    }

    private fun chooseBitrateMode(caps: MediaCodecInfo.CodecCapabilities): Int? {
        val encoder = caps.encoderCapabilities ?: return null
        return when {
            encoder.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR) ->
                MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
            encoder.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR) ->
                MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
            else -> null
        }
    }

    /**
     * Pick the highest quality profile that the encoder advertises at a level
     * that can actually hold this stream.  Returns null when nothing suitable
     * is advertised, in which case the keys are simply not set.
     */
    private fun chooseProfileLevel(
        caps: MediaCodecInfo.CodecCapabilities,
        width: Int,
        height: Int,
        frameRate: Int,
        bitrate: Int,
    ): Pair<Int, Int>? {
        val needed = neededAvcLevel(width, height, frameRate, bitrate)
        // Baseline first: it forbids B-frames, so the encoder emits packets in
        // presentation order and MediaMuxer never receives a backwards PTS.
        val profiles = intArrayOf(
            MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline,
            MediaCodecInfo.CodecProfileLevel.AVCProfileMain,
            MediaCodecInfo.CodecProfileLevel.AVCProfileHigh,
        )
        for (profile in profiles) {
            val levels = caps.profileLevels.filter { it.profile == profile }.map { it.level }
            val level = levels.filter { it >= needed }.minOrNull() ?: continue
            val probe = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_PROFILE, profile)
                setInteger(MediaFormat.KEY_LEVEL, level)
            }
            if (runCatching { caps.isFormatSupported(probe) }.getOrDefault(false)) {
                return profile to level
            }
        }
        return null
    }

    private fun hardwareRank(info: MediaCodecInfo): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            when {
                info.isHardwareAccelerated -> 0
                info.isSoftwareOnly -> 2
                else -> 1
            }
        } else {
            val name = info.name.lowercase(Locale.ROOT)
            when {
                SOFTWARE_NAME_HINTS.any { name.contains(it) } -> 2
                HARDWARE_NAME_HINTS.any { name.contains(it) } -> 0
                else -> 1
            }
        }
    }
}

/**
 * One AVC level's limits (16x16 macroblock based).
 */
private data class AvcLevelLimits(
    val level: Int,
    val maxFrameSizeInMacroblocks: Int,
    val maxMacroblocksPerSecond: Int,
    val maxBitrate: Int,
)

/**
 * Lowest AVC level that can carry the stream.  Levels above 5.1 are not
 * enumerated: returning [MediaCodecInfo.CodecProfileLevel.AVCLevel51] lets any
 * higher advertised level be selected by the `>=` comparison.
 */
private val AVC_LEVELS = listOf(
    AvcLevelLimits(MediaCodecInfo.CodecProfileLevel.AVCLevel3, 1620, 40_500, 10_000_000),
    AvcLevelLimits(MediaCodecInfo.CodecProfileLevel.AVCLevel31, 3600, 108_000, 14_000_000),
    AvcLevelLimits(MediaCodecInfo.CodecProfileLevel.AVCLevel32, 5120, 216_000, 20_000_000),
    AvcLevelLimits(MediaCodecInfo.CodecProfileLevel.AVCLevel4, 8192, 245_760, 20_000_000),
    AvcLevelLimits(MediaCodecInfo.CodecProfileLevel.AVCLevel41, 8192, 245_760, 50_000_000),
    AvcLevelLimits(MediaCodecInfo.CodecProfileLevel.AVCLevel42, 8704, 522_240, 50_000_000),
    AvcLevelLimits(MediaCodecInfo.CodecProfileLevel.AVCLevel5, 22_080, 589_824, 135_000_000),
    AvcLevelLimits(MediaCodecInfo.CodecProfileLevel.AVCLevel51, 36_864, 983_040, 240_000_000),
)

private fun neededAvcLevel(width: Int, height: Int, frameRate: Int, bitrate: Int): Int {
    val macroblocks = ((width + 15) / 16) * ((height + 15) / 16)
    val macroblocksPerSecond = macroblocks * frameRate
    return AVC_LEVELS.firstOrNull {
        macroblocks <= it.maxFrameSizeInMacroblocks &&
            macroblocksPerSecond <= it.maxMacroblocksPerSecond &&
            bitrate <= it.maxBitrate
    }?.level ?: MediaCodecInfo.CodecProfileLevel.AVCLevel51
}

/**
 * Fit [srcWidth]x[srcHeight] inside [maxWidth]x[maxHeight], preserving aspect
 * ratio, aligning both dimensions down to the codec alignment and clamping to
 * at least [minWidth]x[minHeight].  Dimensions are always even for H.264.
 */
internal fun fitSize(
    srcWidth: Int,
    srcHeight: Int,
    maxWidth: Int,
    maxHeight: Int,
    widthAlignment: Int = 2,
    heightAlignment: Int = 2,
    minWidth: Int = 320,
    minHeight: Int = 180,
): Pair<Int, Int> {
    val alignW = widthAlignment.coerceAtLeast(1)
    val alignH = heightAlignment.coerceAtLeast(1)
    val maxW = (maxWidth / alignW) * alignW
    val maxH = (maxHeight / alignH) * alignH
    if (srcWidth <= 0 || srcHeight <= 0 || maxW <= 0 || maxH <= 0) {
        return alignW to alignH
    }

    val scale = min(
        1.0,
        min(maxW.toDouble() / srcWidth, maxH.toDouble() / srcHeight)
    )
    var width = ((srcWidth * scale).toInt() / alignW) * alignW
    var height = ((srcHeight * scale).toInt() / alignH) * alignH

    val minW = alignUp(minWidth, alignW).coerceAtMost(maxW)
    val minH = alignUp(minHeight, alignH).coerceAtMost(maxH)
    if (width < minW) width = minW
    if (height < minH) height = minH
    width = width.coerceIn(alignW, maxW)
    height = height.coerceIn(alignH, maxH)

    return width to height
}

private fun alignUp(value: Int, alignment: Int): Int {
    val a = alignment.coerceAtLeast(1)
    return ((value + a - 1) / a) * a
}
