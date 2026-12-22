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

package android.zeryth.launcher.ui.components

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.ColorDrawable
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.tencent.mmkv.MMKV
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.zeryth.launcher.R

private const val RESUME_STORE_ID = "recording_player"

/** 播放速度选项 */
private val SPEED_OPTIONS = listOf(0.5f, 1f, 1.25f, 1.5f, 2f)

private fun resumeStore(): MMKV =
    MMKV.mmkvWithID(RESUME_STORE_ID, MMKV.SINGLE_PROCESS_MODE)

/**
 * 只在确实处于视频中段时保存续播位置：
 * 开头 5 秒内或结尾 5 秒内都不值得续播。
 */
private fun writeResumePosition(mediaId: Long, positionMs: Long, durationMs: Long) {
    val store = resumeStore()
    val key = mediaId.toString()
    if (durationMs <= 0L || positionMs <= 5_000L || positionMs >= durationMs - 5_000L) {
        store.remove(key)
    } else {
        store.encode(key, positionMs)
    }
}

private fun readResumePosition(mediaId: Long): Long =
    resumeStore().decodeLong(mediaId.toString(), 0L)

private fun clearResumePosition(mediaId: Long) {
    resumeStore().remove(mediaId.toString())
}

/**
 * 录像内置播放器浮层。
 *
 * 卡片模式下播放器显示在带背景的卡片中；全屏模式下铺满整个对话框，
 * 控制栏自动隐藏并支持双击快退/快进 5 秒。
 *
 * 与旧实现相比：
 * - 申请音频焦点，耳机拔出时自动暂停；
 * - 播放出错时显示错误卡片而不是无声卡死；
 * - 进度只在播放或拖动时轮询，拖动只在松手时 seek；
 * - 记住用户播放/暂停意图，回到前台时只恢复原本正在播放的视频；
 * - 按视频记录续播位置，支持倍速与单集循环。
 */
@OptIn(UnstableApi::class)
@Composable
fun RecordingPlayerOverlay(
    uri: Uri,
    title: String,
    mediaId: Long,
    onDismiss: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // ── ExoPlayer ─────────────────────────────────────────────────────────────
    val player = remember(uri) {
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        ExoPlayer.Builder(context)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                setMediaItem(MediaItem.fromUri(uri))
                prepare()
                // 先不自动播放：等 READY 后恢复上次位置再开始，避免从 0 秒闪播
                playWhenReady = false
            }
    }

    // ── Playback state ────────────────────────────────────────────────────────
    var isPlaying by remember { mutableStateOf(false) }
    var isEnded by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(true) }
    var hasError by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPositionMs by remember { mutableLongStateOf(0L) }
    var resumeRestored by remember { mutableStateOf(false) }

    // ── User intent / lifecycle ───────────────────────────────────────────────
    var userWantsPlay by remember { mutableStateOf(true) }
    var wasPlayingBeforeStop by remember { mutableStateOf(false) }
    var inForeground by remember { mutableStateOf(true) }

    // ── UI state ──────────────────────────────────────────────────────────────
    var controlsVisible by remember { mutableStateOf(true) }
    var isFullScreen by remember { mutableStateOf(false) }
    var playbackSpeed by remember { mutableFloatStateOf(1f) }
    var loopEnabled by remember { mutableStateOf(false) }

    // ── Seek accumulation (double tap) ───────────────────────────────────────
    var seekAccumSec by remember { mutableIntStateOf(0) }
    var seekVisible by remember { mutableStateOf(false) }
    var seekJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    fun displayPosition(): Long = if (isScrubbing) scrubPositionMs else positionMs

    fun seekBy(deltaSec: Int) {
        val safeDuration = durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
        val target = (player.currentPosition + deltaSec * 1_000L)
            .coerceIn(0L, safeDuration)
        player.seekTo(target)
        positionMs = target
        seekAccumSec += deltaSec
        seekVisible = true
        seekJob?.cancel()
        seekJob = scope.launch {
            delay(800)
            seekVisible = false
            seekAccumSec = 0
        }
    }

    fun togglePlayback() {
        when {
            hasError -> {
                hasError = false
                errorMessage = null
                isBuffering = true
                isEnded = false
                userWantsPlay = true
                player.prepare()
                player.play()
            }
            isEnded -> {
                player.seekTo(0L)
                player.play()
                isEnded = false
                userWantsPlay = true
            }
            player.playWhenReady -> {
                userWantsPlay = false
                player.pause()
            }
            else -> {
                userWantsPlay = true
                player.play()
            }
        }
    }

    // ── Player listener ───────────────────────────────────────────────────────
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (!playing) {
                    positionMs = player.currentPosition.coerceAtLeast(0L)
                    val duration = player.duration
                    if (duration > 0L) {
                        writeResumePosition(mediaId, positionMs, duration)
                    }
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                isBuffering = state == Player.STATE_BUFFERING
                when (state) {
                    Player.STATE_READY -> {
                        durationMs = player.duration.coerceAtLeast(0L)
                        if (!resumeRestored) {
                            resumeRestored = true
                            val saved = readResumePosition(mediaId)
                            if (saved > 5_000L &&
                                durationMs > 0L &&
                                saved < durationMs - 5_000L
                            ) {
                                player.seekTo(saved)
                                positionMs = saved
                            }
                        }
                        if (inForeground && userWantsPlay && !isEnded && !hasError) {
                            player.play()
                        }
                    }
                    Player.STATE_ENDED -> {
                        isEnded = true
                        isPlaying = false
                        positionMs = durationMs
                        clearResumePosition(mediaId)
                        controlsVisible = true
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                hasError = true
                errorMessage = error.message ?: error.errorCodeName
                isBuffering = false
                isPlaying = false
                controlsVisible = true
            }
        }
        player.addListener(listener)
        onDispose {
            val duration = player.duration
            if (duration > 0L) {
                writeResumePosition(mediaId, player.currentPosition, duration)
            }
            player.removeListener(listener)
            player.release()
        }
    }

    // ── Lifecycle: 保留用户的播放意图，仅恢复原本正在播放的视频 ──────────────
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, player) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    inForeground = false
                    // 记录用户意图；缓冲中 isPlaying / playWhenReady 都可能还是 false
                    wasPlayingBeforeStop = userWantsPlay && !isEnded && !hasError
                    player.pause()
                }
                Lifecycle.Event.ON_START -> {
                    inForeground = true
                    if (wasPlayingBeforeStop &&
                        userWantsPlay &&
                        !isEnded &&
                        !hasError
                    ) {
                        player.play()
                    }
                    wasPlayingBeforeStop = false
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // ── Position polling: 只在播放或拖动时运行 ───────────────────────────────
    LaunchedEffect(player, isPlaying, isScrubbing) {
        while (isPlaying || isScrubbing) {
            if (!isScrubbing) {
                positionMs = player.currentPosition.coerceAtLeast(0L)
                durationMs = player.duration.takeIf { it > 0L } ?: durationMs
            }
            delay(250)
        }
    }

    // ── 播放期间定期保存续播位置 ─────────────────────────────────────────────
    LaunchedEffect(player, isPlaying, isEnded, hasError) {
        while (isPlaying && !isEnded && !hasError) {
            delay(5_000)
            writeResumePosition(mediaId, player.currentPosition, player.duration)
        }
    }

    // ── 控制栏自动隐藏 ───────────────────────────────────────────────────────
    LaunchedEffect(controlsVisible, isPlaying, isEnded, hasError) {
        if (controlsVisible && isPlaying && !isEnded && !hasError) {
            delay(3_000)
            controlsVisible = false
        }
    }

    fun formatTime(ms: Long): String {
        val total = (ms / 1_000L).coerceAtLeast(0L)
        val h = total / 3_600
        val m = (total % 3_600) / 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    // ── Dialog ───────────────────────────────────────────────────────────────
    Dialog(
        onDismissRequest = {
            if (isFullScreen) isFullScreen = false else onDismiss()
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        val dialogView = LocalView.current
        val dialogWindow = (dialogView.parent as? DialogWindowProvider)?.window

        DisposableEffect(dialogWindow) {
            dialogWindow?.let { window ->
                window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
                window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                window.setDimAmount(0f)
                WindowCompat.setDecorFitsSystemWindows(window, false)
                window.setLayout(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    window.attributes = window.attributes.apply {
                        layoutInDisplayCutoutMode =
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
            }
            onDispose { }
        }

        // 播放时保持屏幕常亮
        DisposableEffect(dialogWindow) {
            dialogWindow?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            onDispose {
                dialogWindow?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }

        // 全屏时隐藏系统栏；退出时恢复进入前的可见状态（启动器本身是沉浸式）
        DisposableEffect(isFullScreen, dialogWindow, dialogView) {
            if (!isFullScreen || dialogWindow == null) {
                return@DisposableEffect onDispose { }
            }
            val controller = WindowCompat.getInsetsController(dialogWindow, dialogView)
            val barsWereVisible = ViewCompat.getRootWindowInsets(dialogView)
                ?.isVisible(WindowInsetsCompat.Type.systemBars())
                ?: false

            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())

            onDispose {
                runCatching {
                    if (barsWereVisible) {
                        controller.show(WindowInsetsCompat.Type.systemBars())
                    } else {
                        controller.hide(WindowInsetsCompat.Type.systemBars())
                    }
                }
            }
        }

        val safeInsets = WindowInsets.safeDrawing.asPaddingValues()

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            // 卡片模式在横屏时也要完整显示：按可用高度反推卡片最大宽度
            val cardWidth = minOf(
                maxWidth * 0.72f,
                520.dp,
                ((maxHeight * 0.92f) - 160.dp).coerceAtLeast(220.dp) * (16f / 9f)
            )
            if (isFullScreen) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                ) {
                    AndroidPlayerView(
                        player = player,
                        modifier = Modifier.fillMaxSize()
                    )

                    VideoGestureLayer(
                        onTap = { controlsVisible = !controlsVisible },
                        onDoubleTap = { offset, width ->
                            seekBy(if (offset < width / 2f) -5 else 5)
                            controlsVisible = true
                        }
                    )

                    SeekIndicator(seekVisible = seekVisible, seekAccumSec = seekAccumSec)

                    AnimatedVisibility(
                        visible = controlsVisible,
                        enter = fadeIn(tween(200)),
                        exit = fadeOut(tween(300)),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        0.00f to Color.Black.copy(alpha = 0.75f),
                                        0.22f to Color.Transparent,
                                        0.78f to Color.Transparent,
                                        1.00f to Color.Black.copy(alpha = 0.80f)
                                    )
                                )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        top = safeInsets.calculateTopPadding(),
                                        start = 4.dp,
                                        end = 4.dp
                                    )
                                    .align(Alignment.TopStart),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = onDismiss) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_close),
                                        contentDescription = stringResource(R.string.recordings_player_close),
                                        tint = Color.White
                                    )
                                }
                                Text(
                                    text = title,
                                    color = Color.White,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(horizontal = 4.dp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                IconButton(onClick = { isFullScreen = false }) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_fullscreen_exit),
                                        contentDescription = stringResource(R.string.recordings_player_exit_fullscreen),
                                        tint = Color.White
                                    )
                                }
                            }

                            CentrePlayButton(
                                isBuffering = isBuffering,
                                isEnded = isEnded,
                                isPlaying = isPlaying,
                                tint = Color.White,
                                size = 68.dp,
                                iconSize = 40.dp,
                                modifier = Modifier.align(Alignment.Center),
                                onClick = ::togglePlayback
                            )

                            if (hasError) {
                                PlayerErrorCard(
                                    message = errorMessage,
                                    onRetry = ::togglePlayback,
                                    onShare = onShare,
                                    onDelete = onDelete,
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .padding(24.dp)
                                )
                            }

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.BottomCenter)
                                    .padding(
                                        bottom = safeInsets.calculateBottomPadding() + 4.dp
                                    )
                            ) {
                                ProgressRow(
                                    positionMs = displayPosition(),
                                    durationMs = durationMs,
                                    textColor = Color.White,
                                    secondaryTextColor = Color.White.copy(alpha = 0.65f),
                                    sliderColors = SliderDefaults.colors(
                                        thumbColor = Color.White,
                                        activeTrackColor = Color.White,
                                        inactiveTrackColor = Color.White.copy(alpha = 0.35f)
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp),
                                    onScrubStart = {
                                        isScrubbing = true
                                        scrubPositionMs = positionMs
                                    },
                                    onScrub = { fraction ->
                                        isScrubbing = true
                                        scrubPositionMs = (fraction * durationMs).toLong()
                                    },
                                    onScrubFinished = {
                                        if (durationMs > 0L) {
                                            player.seekTo(scrubPositionMs)
                                            positionMs = scrubPositionMs
                                            if (isEnded && scrubPositionMs < durationMs) {
                                                isEnded = false
                                                player.pause()
                                            }
                                        }
                                        isScrubbing = false
                                    },
                                    formatTime = ::formatTime
                                )

                                PlayerControlsRow(
                                    speed = playbackSpeed,
                                    loopEnabled = loopEnabled,
                                    tint = Color.White,
                                    onSpeedSelected = {
                                        playbackSpeed = it
                                        player.setPlaybackSpeed(it)
                                    },
                                    onToggleLoop = {
                                        loopEnabled = !loopEnabled
                                        player.repeatMode = if (loopEnabled) {
                                            Player.REPEAT_MODE_ONE
                                        } else {
                                            Player.REPEAT_MODE_OFF
                                        }
                                    },
                                    onSaveFrame = {
                                        saveCurrentFrame(
                                            context = context,
                                            uri = uri,
                                            positionMs = player.currentPosition,
                                            scope = scope
                                        )
                                    },
                                    onShare = onShare,
                                    onDelete = onDelete,
                                    modifier = Modifier.padding(horizontal = 8.dp)
                                )
                            }
                        }
                    }
                }
            } else {
                // ── 卡片模式 ──────────────────────────────────────────────────
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.68f))
                        .clickable(onClick = onDismiss)
                )

                BackgroundCard(
                    shape = MaterialTheme.shapes.extraLarge,
                    modifier = Modifier
                        .width(cardWidth)
                        .align(Alignment.Center)
                        // 拦截卡片内部的空白点击，避免穿透到遮罩而关闭播放器
                        .pointerInput(Unit) { detectTapGestures(onTap = {}) }
                ) {
                    CardTitleLayout {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 4.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = onDismiss) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_close),
                                    contentDescription = stringResource(R.string.recordings_player_close)
                                )
                            }
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 6.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            IconButton(onClick = { isFullScreen = true }) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_fullscreen),
                                    contentDescription = stringResource(R.string.recordings_player_fullscreen)
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .background(Color.Black)
                    ) {
                        AndroidPlayerView(
                            player = player,
                            modifier = Modifier.fillMaxSize()
                        )

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(8f)
                                .align(Alignment.BottomCenter)
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.30f))
                                    )
                                )
                        )

                        VideoGestureLayer(
                            onTap = { controlsVisible = !controlsVisible },
                            onDoubleTap = { offset, width ->
                                seekBy(if (offset < width / 2f) -5 else 5)
                                controlsVisible = true
                            }
                        )

                        SeekIndicator(seekVisible = seekVisible, seekAccumSec = seekAccumSec)

                        CardModePlayButton(
                            visible = controlsVisible,
                            isBuffering = isBuffering,
                            isEnded = isEnded,
                            isPlaying = isPlaying,
                            onClick = {
                                togglePlayback()
                                controlsVisible = true
                            }
                        )

                        if (hasError) {
                            PlayerErrorCard(
                                message = errorMessage,
                                onRetry = ::togglePlayback,
                                onShare = onShare,
                                onDelete = onDelete,
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(16.dp)
                            )
                        }
                    }

                    HorizontalDivider(
                        modifier = Modifier.fillMaxWidth(),
                        color = LocalContentColor.current.copy(alpha = 0.08f)
                    )

                    ProgressRow(
                        positionMs = displayPosition(),
                        durationMs = durationMs,
                        textColor = LocalContentColor.current,
                        secondaryTextColor = LocalContentColor.current.copy(alpha = 0.55f),
                        sliderColors = SliderDefaults.colors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 12.dp, top = 2.dp),
                        onScrubStart = {
                            isScrubbing = true
                            scrubPositionMs = positionMs
                        },
                        onScrub = { fraction ->
                            isScrubbing = true
                            scrubPositionMs = (fraction * durationMs).toLong()
                        },
                        onScrubFinished = {
                            if (durationMs > 0L) {
                                player.seekTo(scrubPositionMs)
                                positionMs = scrubPositionMs
                                if (isEnded && scrubPositionMs < durationMs) {
                                    isEnded = false
                                    player.pause()
                                }
                            }
                            isScrubbing = false
                        },
                        formatTime = ::formatTime
                    )

                    PlayerControlsRow(
                        speed = playbackSpeed,
                        loopEnabled = loopEnabled,
                        onSpeedSelected = {
                            playbackSpeed = it
                            player.setPlaybackSpeed(it)
                        },
                        onToggleLoop = {
                            loopEnabled = !loopEnabled
                            player.repeatMode = if (loopEnabled) {
                                Player.REPEAT_MODE_ONE
                            } else {
                                Player.REPEAT_MODE_OFF
                            }
                        },
                        onSaveFrame = {
                            saveCurrentFrame(
                                context = context,
                                uri = uri,
                                positionMs = player.currentPosition,
                                scope = scope
                            )
                        },
                        onShare = onShare,
                        onDelete = onDelete,
                        modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 4.dp)
                    )
                }
            }
        }
    }
}

// ── Private helpers ───────────────────────────────────────────────────────────

/** 透明手势层：单击切换控制栏，双击按左右半屏快退/快进。 */
@Composable
private fun VideoGestureLayer(
    onTap: () -> Unit,
    onDoubleTap: (offset: Float, width: Float) -> Unit
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { offset -> onDoubleTap(offset.x, size.width.toFloat()) }
                )
            }
    ) {}
}

/** 双击 seek 时显示的 ±Ns 指示器。 */
@Composable
private fun SeekIndicator(seekVisible: Boolean, seekAccumSec: Int) {
    AnimatedVisibility(
        visible = seekVisible,
        enter = fadeIn() + scaleIn(initialScale = 0.80f),
        exit = fadeOut(tween(250)),
        modifier = Modifier.fillMaxSize()
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.70f))
                    .padding(horizontal = 22.dp, vertical = 12.dp)
            ) {
                Text(
                    text = if (seekAccumSec >= 0) "+${seekAccumSec}s" else "${seekAccumSec}s",
                    style = MaterialTheme.typography.titleMedium.copy(
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                )
            }
        }
    }
}

/**
 * 卡片模式下的居中播放按钮。
 *
 * 单独提取出来，避免外层 ColumnScope 的隐式接收者让
 * [AnimatedVisibility] 解析成 ColumnScope 重载。
 */
@Composable
private fun CardModePlayButton(
    visible: Boolean,
    isBuffering: Boolean,
    isEnded: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(200)),
        exit = fadeOut(tween(300)),
        modifier = Modifier
            .fillMaxSize()
            .wrapContentSize(Alignment.Center)
    ) {
        CentrePlayButton(
            isBuffering = isBuffering,
            isEnded = isEnded,
            isPlaying = isPlaying,
            tint = Color.White,
            size = 60.dp,
            iconSize = 34.dp,
            onClick = onClick
        )
    }
}

/**
 * 圆形播放/暂停/重播/缓冲按钮。
 */
@Composable
private fun CentrePlayButton(
    isBuffering: Boolean,
    isEnded: Boolean,
    isPlaying: Boolean,
    tint: Color,
    size: Dp,
    iconSize: Dp,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        if (isBuffering && !isEnded) {
            Box(
                modifier = Modifier
                    .size(size)
                    .clip(CircleShape)
                    .clickable(onClick = onClick),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    color = tint,
                    modifier = Modifier.size(size * 0.72f)
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.48f))
                    .clickable(onClick = onClick),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(
                        when {
                            isEnded -> R.drawable.ic_replay
                            isPlaying -> R.drawable.ic_pause_filled
                            else -> R.drawable.ic_play_arrow_filled
                        }
                    ),
                    contentDescription = stringResource(
                        when {
                            isEnded -> R.string.recordings_player_replay
                            isPlaying -> R.string.recordings_player_pause
                            else -> R.string.recordings_player_play
                        }
                    ),
                    tint = tint,
                    modifier = Modifier.size(iconSize)
                )
            }
        }
    }
}

/**
 * 进度条：拖动时只更新本地位置，松手后才 seek。
 */
@Composable
private fun ProgressRow(
    positionMs: Long,
    durationMs: Long,
    textColor: Color,
    secondaryTextColor: Color,
    sliderColors: SliderColors,
    modifier: Modifier = Modifier,
    onScrubStart: () -> Unit,
    onScrub: (Float) -> Unit,
    onScrubFinished: () -> Unit,
    formatTime: (Long) -> String
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = formatTime(positionMs),
            color = textColor,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.widthIn(min = 40.dp)
        )
        Slider(
            value = if (durationMs > 0L) {
                (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            },
            onValueChange = { fraction ->
                onScrubStart()
                onScrub(fraction)
            },
            onValueChangeFinished = onScrubFinished,
            modifier = Modifier.weight(1f),
            colors = sliderColors,
            enabled = durationMs > 0L
        )
        Text(
            text = formatTime(durationMs),
            color = secondaryTextColor,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.widthIn(min = 40.dp)
        )
    }
}

/** 倍速、循环、截帧与更多操作的通用控制行。 */
@Composable
private fun PlayerControlsRow(
    speed: Float,
    loopEnabled: Boolean,
    onSpeedSelected: (Float) -> Unit,
    onToggleLoop: () -> Unit,
    onSaveFrame: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current
) {
    var speedMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box {
            TextButton(onClick = { speedMenu = true }) {
                Text(
                    text = stringResource(
                        R.string.recordings_player_speed_format,
                        formatSpeed(speed)
                    ),
                    color = tint
                )
            }
            DropdownMenu(
                expanded = speedMenu,
                onDismissRequest = { speedMenu = false }
            ) {
                SPEED_OPTIONS.forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                stringResource(
                                    R.string.recordings_player_speed_format,
                                    formatSpeed(option)
                                )
                            )
                        },
                        onClick = {
                            speedMenu = false
                            onSpeedSelected(option)
                        },
                        trailingIcon = if (option == speed) {
                            {
                                Icon(
                                    painter = painterResource(R.drawable.ic_check),
                                    contentDescription = null
                                )
                            }
                        } else null
                    )
                }
            }
        }

        IconButton(onClick = onToggleLoop) {
            Icon(
                painter = painterResource(
                    if (loopEnabled) R.drawable.ic_repeat_one else R.drawable.ic_repeat
                ),
                contentDescription = stringResource(R.string.recordings_player_loop),
                tint = tint.copy(alpha = if (loopEnabled) 1f else 0.55f)
            )
        }

        IconButton(onClick = onSaveFrame) {
            Icon(
                painter = painterResource(R.drawable.ic_image_filled),
                contentDescription = stringResource(R.string.recordings_player_frame),
                tint = tint
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        Box {
            IconButton(onClick = { moreMenu = true }) {
                Icon(
                    painter = painterResource(R.drawable.ic_more_vert),
                    contentDescription = null,
                    tint = tint
                )
            }
            DropdownMenu(
                expanded = moreMenu,
                onDismissRequest = { moreMenu = false }
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.recordings_player_share)) },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_share_filled),
                            contentDescription = null
                        )
                    },
                    onClick = {
                        moreMenu = false
                        onShare()
                    }
                )
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(R.string.recordings_player_delete),
                            color = MaterialTheme.colorScheme.error
                        )
                    },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_delete_outlined),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error
                        )
                    },
                    onClick = {
                        moreMenu = false
                        onDelete()
                    }
                )
            }
        }
    }
}

/** 播放失败时覆盖在视频上的错误卡片。 */
@Composable
private fun PlayerErrorCard(
    message: String?,
    onRetry: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(MaterialTheme.shapes.large)
            .background(Color.Black.copy(alpha = 0.80f))
            .padding(16.dp)
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = stringResource(R.string.recordings_player_error_title),
                color = Color.White,
                style = MaterialTheme.typography.titleSmall
            )
            if (!message.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = message,
                    color = Color.White.copy(alpha = 0.7f),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onRetry) {
                    Text(stringResource(R.string.recordings_player_retry), color = Color.White)
                }
                TextButton(onClick = onShare) {
                    Text(stringResource(R.string.recordings_player_share), color = Color.White)
                }
                TextButton(onClick = onDelete) {
                    Text(
                        text = stringResource(R.string.recordings_player_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

private fun formatSpeed(speed: Float): String =
    speed.toString().removeSuffix(".0")

/**
 * 在当前位置截取一帧并保存到系统图库。
 *
 * 使用 MediaMetadataRetriever 而不是截取 PlayerView 表面：
 * SurfaceView 的内容无法可靠地用 View.draw() 复制，而 Retriever 对所有视频源都有效。
 */
private fun saveCurrentFrame(
    context: Context,
    uri: Uri,
    positionMs: Long,
    scope: kotlinx.coroutines.CoroutineScope
) {
    scope.launch {
        val saved = withContext(Dispatchers.IO) {
            runCatching { extractAndSaveFrame(context, uri, positionMs) }
                .getOrDefault(false)
        }
        Toast.makeText(
            context,
            if (saved) R.string.recordings_player_frame_saved
            else R.string.recordings_player_frame_failed,
            Toast.LENGTH_SHORT
        ).show()
    }
}

private fun extractAndSaveFrame(
    context: Context,
    uri: Uri,
    positionMs: Long
): Boolean {
    val retriever = MediaMetadataRetriever()
    val bitmap = try {
        retriever.setDataSource(context, uri)
        val timeUs = positionMs.coerceAtLeast(0L) * 1_000L
        val scaled = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            retriever.getScaledFrameAtTime(
                timeUs,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                1280,
                720
            )
        } else {
            null
        }
        scaled ?: retriever.getFrameAtTime(
            timeUs,
            MediaMetadataRetriever.OPTION_CLOSEST_SYNC
        )
    } finally {
        runCatching { retriever.release() }
    } ?: return false

    try {
        val fileName = "recording_frame_${System.currentTimeMillis()}.jpg"
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveFrameToMediaStore(context, bitmap, fileName)
        } else {
            saveFrameToLegacyStorage(context, bitmap, fileName)
        }
    } finally {
        bitmap.recycle()
    }
}

@RequiresApi(Build.VERSION_CODES.Q)
private fun saveFrameToMediaStore(
    context: Context,
    bitmap: Bitmap,
    fileName: String
): Boolean {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(
            MediaStore.Images.Media.RELATIVE_PATH,
            Environment.DIRECTORY_PICTURES + "/Zeryth Recordings/"
        )
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }

    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        ?: return false

    try {
        resolver.openOutputStream(uri)?.use { out ->
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)) {
                throw IllegalStateException("Failed to compress frame")
            }
        } ?: throw IllegalStateException("Failed to open output stream")

        val publish = ContentValues().apply {
            put(MediaStore.Images.Media.IS_PENDING, 0)
        }
        resolver.update(uri, publish, null, null)
        return true
    } catch (e: Exception) {
        resolver.delete(uri, null, null)
        return false
    }
}

@Suppress("DEPRECATION")
private fun saveFrameToLegacyStorage(
    context: Context,
    bitmap: Bitmap,
    fileName: String
): Boolean {
    val dir = java.io.File(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
        "Zeryth Recordings"
    )
    if (!dir.exists() && !dir.mkdirs()) return false

    val file = java.io.File(dir, fileName)
    val written = runCatching {
        file.outputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
    }.getOrDefault(false)

    if (written) {
        MediaScannerConnection.scanFile(
            context,
            arrayOf(file.absolutePath),
            arrayOf("image/jpeg"),
            null
        )
    }
    return written
}

/** ExoPlayer [PlayerView] 的 Compose 包装。 */
@OptIn(UnstableApi::class)
@Composable
private fun AndroidPlayerView(
    player: ExoPlayer,
    modifier: Modifier = Modifier
) {
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                this.player = player
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
        },
        update = { view -> view.player = player },
        onRelease = { view -> view.player = null },
        modifier = modifier
    )
}
