package com.libretv.android.ui.player

import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.libretv.android.ui.theme.LiquidButton
import com.libretv.android.ui.theme.LiquidGlassBox
import com.libretv.android.ui.theme.LocalGlassPalette
import com.libretv.android.viewmodel.ActivePlayback
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient

@OptIn(UnstableApi::class)
@Composable
fun GlassVideoPlayer(
    playback: ActivePlayback,
    okHttpClient: OkHttpClient,
    onToggleFullscreen: () -> Unit,
    onPrev: (() -> Unit)? = null,
    onNext: (() -> Unit)? = null,
    onEnded: (() -> Unit)? = null,
    onAutoFallback: (() -> Boolean)? = null,
    onSwitchRoute: (() -> Unit)? = null,
    onCloseFullscreen: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val palette = LocalGlassPalette.current

    var showControls by remember { mutableStateOf(true) }
    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var currentPos by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var speedIndex by remember { mutableIntStateOf(1) } // 1.0x
    var resizeModeIndex by remember { mutableIntStateOf(0) } // FIT

    val speeds = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
    val resizeModes = listOf(
        AspectRatioFrameLayout.RESIZE_MODE_FIT to "适应",
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM to "填充",
        AspectRatioFrameLayout.RESIZE_MODE_FILL to "拉伸",
    )

    val exoPlayer = remember(context) {
        val dataSourceFactory = OkHttpDataSource.Factory(okHttpClient)
            .setUserAgent("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0.0.0 Safari/537.36")
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build()
            .apply {
                playWhenReady = true
            }
    }

    // Load new stream whenever playableUrl changes
    LaunchedEffect(playback.playableUrl) {
        errorMessage = null
        isBuffering = true
        currentPos = 0L
        duration = 0L
        val mediaItem = MediaItem.fromUri(playback.playableUrl)
        exoPlayer.setMediaItem(mediaItem)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    // Listen to ExoPlayer events
    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                isBuffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) {
                    errorMessage = null
                    duration = exoPlayer.duration.coerceAtLeast(0L)
                } else if (state == Player.STATE_ENDED) {
                    if (playback.isLive) {
                        // 直播断流自动重连
                        exoPlayer.prepare()
                        exoPlayer.playWhenReady = true
                    } else {
                        onEnded?.invoke()
                    }
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlayerError(error: PlaybackException) {
                if (onAutoFallback?.invoke() == true) {
                    isBuffering = true
                    errorMessage = null
                    return
                }
                isBuffering = false
                errorMessage = "播放出错：${error.errorCodeName}（${error.localizedMessage ?: "流地址不可达"}）"
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    // Position ticker
    LaunchedEffect(exoPlayer, playback.playableUrl) {
        while (true) {
            currentPos = exoPlayer.currentPosition.coerceAtLeast(0L)
            duration = exoPlayer.duration.coerceAtLeast(0L)
            delay(500)
        }
    }

    // Auto-hide controls after 4 seconds while playing
    LaunchedEffect(showControls, isPlaying) {
        if (showControls && isPlaying) {
            delay(4200)
            showControls = false
        }
    }

    Box(
        modifier = modifier
            .background(Color.Black)
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (keyEvent.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                        if (!showControls) {
                            showControls = true
                        } else {
                            if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                        }
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> {
                        if (playback.isFullscreen && playback.isLive && onPrev != null) {
                            onPrev()
                            true
                        } else false
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                        if (playback.isFullscreen && playback.isLive && onNext != null) {
                            onNext()
                            true
                        } else false
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (playback.isFullscreen && !playback.isLive && !showControls) {
                            exoPlayer.seekTo((exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L))
                            showControls = true
                            true
                        } else false
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (playback.isFullscreen && !playback.isLive && !showControls) {
                            exoPlayer.seekTo(exoPlayer.currentPosition + 10_000L)
                            showControls = true
                            true
                        } else false
                    }
                    KeyEvent.KEYCODE_BACK -> {
                        if (playback.isFullscreen) {
                            (onCloseFullscreen ?: onToggleFullscreen)()
                            true
                        } else false
                    }
                    else -> false
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                showControls = !showControls
            }
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = exoPlayer
                    useController = false
                    keepScreenOn = true
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                }
            },
            update = { view ->
                view.player = exoPlayer
                view.resizeMode = resizeModes[resizeModeIndex].first
            },
        )

        // Buffering indicator
        if (isBuffering && errorMessage == null) {
            LiquidGlassBox(
                modifier = Modifier.align(Alignment.Center),
                shape = CircleShape,
                strong = true,
                contentPadding = PaddingValues(14.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    color = palette.accent,
                    strokeWidth = 3.dp,
                )
            }
        }

        // Error overlay with quick retry
        if (errorMessage != null) {
            LiquidGlassBox(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(20.dp),
                strong = true,
                contentPadding = PaddingValues(18.dp),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = errorMessage ?: "播放失败",
                        color = Color(0xFFFCA5A5),
                        fontSize = 13.sp,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiquidButton(
                            primary = true,
                            compact = true,
                            onClick = {
                                errorMessage = null
                                isBuffering = true
                                exoPlayer.prepare()
                                exoPlayer.playWhenReady = true
                            },
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text("重新连接", fontSize = 13.sp)
                        }
                        if (onSwitchRoute != null && playback.candidates.size > 1) {
                            LiquidButton(
                                compact = true,
                                onClick = {
                                    errorMessage = null
                                    isBuffering = true
                                    onSwitchRoute()
                                },
                            ) {
                                Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text("切换线路", fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }

        // Glass Overlay Controls
        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0xB3020617),
                                Color.Transparent,
                                Color.Transparent,
                                Color(0xCC020617),
                            )
                        )
                    )
            ) {
                // Top Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (playback.isFullscreen) {
                        LiquidGlassBox(
                            shape = CircleShape,
                            onClick = { (onCloseFullscreen ?: onToggleFullscreen)() },
                            contentPadding = PaddingValues(8.dp),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "退出全屏",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = playback.title,
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (playback.subtitle.isNotBlank()) {
                            Text(
                                text = playback.subtitle,
                                color = Color(0xFFCBD5E1),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    // 可点击切换线路胶囊（直连 ⇄ 回退代理 ⇄ 服务端代理）
                    val hasMultipleRoutes = playback.candidates.size > 1 && onSwitchRoute != null
                    LiquidGlassBox(
                        shape = RoundedCornerShape(999.dp),
                        selected = playback.candidateIndex > 0,
                        onClick = if (hasMultipleRoutes) onSwitchRoute else null,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (hasMultipleRoutes) {
                                Icon(Icons.Rounded.SwapHoriz, contentDescription = "切换线路", tint = Color(0xFFBAE6FD), modifier = Modifier.size(14.dp))
                            }
                            Text(
                                text = playback.routeBadge,
                                color = Color.White,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }

                    if (!playback.isLive) {
                        LiquidGlassBox(
                            shape = RoundedCornerShape(999.dp),
                            onClick = {
                                speedIndex = (speedIndex + 1) % speeds.size
                                exoPlayer.playbackParameters = PlaybackParameters(speeds[speedIndex])
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(Icons.Rounded.Speed, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                                Text("${speeds[speedIndex]}x", color = Color.White, fontSize = 12.sp)
                            }
                        }
                    }

                    LiquidGlassBox(
                        shape = RoundedCornerShape(999.dp),
                        onClick = { resizeModeIndex = (resizeModeIndex + 1) % resizeModes.size },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Rounded.AspectRatio, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                            Text(resizeModes[resizeModeIndex].second, color = Color.White, fontSize = 12.sp)
                        }
                    }
                }

                // Bottom Control Bar
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    if (!playback.isLive && duration > 0L) {
                        var sliderPos by remember(currentPos) { mutableFloatStateOf(currentPos.toFloat()) }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(formatDuration(currentPos), color = Color.White, fontSize = 11.sp)
                            Slider(
                                value = sliderPos.coerceIn(0f, duration.toFloat().coerceAtLeast(1f)),
                                onValueChange = { sliderPos = it },
                                onValueChangeFinished = { exoPlayer.seekTo(sliderPos.toLong()) },
                                valueRange = 0f..duration.toFloat().coerceAtLeast(1f),
                                modifier = Modifier.weight(1f).height(24.dp),
                                colors = SliderDefaults.colors(
                                    thumbColor = palette.accent,
                                    activeTrackColor = palette.accent,
                                    inactiveTrackColor = Color(0x55FFFFFF),
                                ),
                            )
                            Text(formatDuration(duration), color = Color(0xFFCBD5E1), fontSize = 11.sp)
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (onPrev != null) {
                                LiquidGlassBox(
                                    shape = CircleShape,
                                    onClick = onPrev,
                                    contentPadding = PaddingValues(8.dp),
                                ) {
                                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "上一个", tint = Color.White, modifier = Modifier.size(18.dp))
                                }
                            }
                            if (!playback.isLive) {
                                LiquidGlassBox(
                                    shape = CircleShape,
                                    onClick = { exoPlayer.seekTo((exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)) },
                                    contentPadding = PaddingValues(8.dp),
                                ) {
                                    Icon(Icons.Rounded.Replay10, contentDescription = "后退10秒", tint = Color.White, modifier = Modifier.size(18.dp))
                                }
                            }
                            LiquidGlassBox(
                                shape = CircleShape,
                                selected = true,
                                onClick = { if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play() },
                                contentPadding = PaddingValues(10.dp),
                            ) {
                                Icon(
                                    if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (isPlaying) "暂停" else "播放",
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            if (!playback.isLive) {
                                LiquidGlassBox(
                                    shape = CircleShape,
                                    onClick = { exoPlayer.seekTo(exoPlayer.currentPosition + 10_000L) },
                                    contentPadding = PaddingValues(8.dp),
                                ) {
                                    Icon(Icons.Rounded.Forward10, contentDescription = "快进10秒", tint = Color.White, modifier = Modifier.size(18.dp))
                                }
                            }
                            if (onNext != null) {
                                LiquidGlassBox(
                                    shape = CircleShape,
                                    onClick = onNext,
                                    contentPadding = PaddingValues(8.dp),
                                ) {
                                    Icon(Icons.Rounded.SkipNext, contentDescription = "下一个", tint = Color.White, modifier = Modifier.size(18.dp))
                                }
                            }
                            if (playback.isLive) {
                                Spacer(modifier = Modifier.width(4.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(Color(0x44EF4444))
                                        .padding(horizontal = 9.dp, vertical = 4.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xFFEF4444))
                                    )
                                    Text("LIVE", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        LiquidGlassBox(
                            shape = CircleShape,
                            onClick = onToggleFullscreen,
                            contentPadding = PaddingValues(8.dp),
                        ) {
                            Icon(
                                if (playback.isFullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                                contentDescription = "全屏切换",
                                tint = Color.White,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
}
