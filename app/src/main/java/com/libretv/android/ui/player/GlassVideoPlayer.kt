package com.libretv.android.ui.player

import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.libretv.android.data.model.LiveChannel
import com.libretv.android.player.PlaybackEngine
import com.libretv.android.ui.theme.LiquidButton
import com.libretv.android.ui.theme.LiquidGlassBox
import com.libretv.android.ui.theme.LocalGlassPalette
import com.libretv.android.viewmodel.ActivePlayback
import kotlinx.coroutines.delay

/**
 * 液态玻璃视频播放器呈现层：
 * - 复用共享 [PlaybackEngine]，全屏/横竖屏切换零重建、零进度丢失；
 * - 自动监听 Lifecycle ON_PAUSE 退后台暂停；
 * - 组合 [PlayerGestureOverlay]（手机手势）与 [FullscreenChannelDrawer]（全屏直播选台 OSD）。
 */
@OptIn(UnstableApi::class)
@Composable
fun GlassVideoPlayer(
    playback: ActivePlayback,
    engine: PlaybackEngine,
    onToggleFullscreen: () -> Unit,
    onPrev: (() -> Unit)? = null,
    onNext: (() -> Unit)? = null,
    onSwitchRoute: (() -> Unit)? = null,
    onSwitchSource: (() -> Unit)? = null,
    onSelectFastestSource: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    onCloseFullscreen: (() -> Unit)? = null,
    onCast: (() -> Unit)? = null,
    isCasting: Boolean = false,
    inlinePreviewMode: Boolean = false,
    previewFocusRequester: FocusRequester? = null,
    osdChannels: List<LiveChannel> = emptyList(),
    osdGroups: List<String> = emptyList(),
    currentChannelUrl: String? = null,
    onSelectChannel: ((LiveChannel) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val palette = LocalGlassPalette.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val playerState by engine.state.collectAsState()

    var showControls by remember { mutableStateOf(true) }
    var showChannelDrawer by remember { mutableStateOf(false) }
    var hudInteractionTick by remember { mutableIntStateOf(0) }

    val stageFocusRequester = previewFocusRequester ?: remember { FocusRequester() }
    val playPauseFocusRequester = remember { FocusRequester() }
    val stageInteractionSource = remember { MutableInteractionSource() }
    val isStageFocused by stageInteractionSource.collectIsFocusedAsState()
    val isSimpleInlinePreview = inlinePreviewMode && !playback.isFullscreen

    val latestPlayback by rememberUpdatedState(playback)
    val latestOnPrev by rememberUpdatedState(onPrev)
    val latestOnNext by rememberUpdatedState(onNext)
    val latestOnToggleFullscreen by rememberUpdatedState(onToggleFullscreen)
    val latestOnCloseFullscreen by rememberUpdatedState(onCloseFullscreen ?: onToggleFullscreen)

    // 退后台 / 锁屏自动暂停并保存进度
    DisposableEffect(lifecycleOwner, engine) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                engine.pauseForBackground()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 播放时自动隐藏顶/底控制栏（每次按键交互都会刷新计时，绝不在遥控器选按钮中途消失）
    LaunchedEffect(showControls, playerState.isPlaying, showChannelDrawer, hudInteractionTick) {
        if (showControls && playerState.isPlaying && !showChannelDrawer) {
            delay(4500)
            showControls = false
        }
    }

    // 进入全屏或退出抽屉/隐藏 HUD 时，将焦点稳稳交回播放器根容器以便方向键立即可用
    LaunchedEffect(playback.isFullscreen, showControls, showChannelDrawer) {
        if (playback.isFullscreen && !showChannelDrawer) {
            if (showControls) {
                runCatching { playPauseFocusRequester.requestFocus() }
            } else {
                runCatching { stageFocusRequester.requestFocus() }
            }
        }
    }

    val resizeMode = PlaybackEngine.RESIZE_MODES[playerState.resizeModeIndex]
    val currentSpeed = PlaybackEngine.PLAYBACK_SPEEDS[playerState.speedIndex]
    val canOpenOsd = playback.isFullscreen && playback.isLive && osdChannels.isNotEmpty() && onSelectChannel != null

    Box(
        modifier = modifier
            .background(Color.Black)
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val code = keyEvent.nativeKeyEvent.keyCode

                // 媒体专用播放/暂停键始终生效
                if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                    engine.togglePlayPause()
                    showControls = true
                    hudInteractionTick++
                    return@onPreviewKeyEvent true
                }

                // 菜单键：全屏直播呼出/关闭选台抽屉，其余呼出控制栏
                if (code == KeyEvent.KEYCODE_MENU) {
                    if (canOpenOsd) {
                        showChannelDrawer = !showChannelDrawer
                    } else {
                        showControls = !showControls
                        hudInteractionTick++
                    }
                    return@onPreviewKeyEvent true
                }

                // 返回键分级退出：先关频道抽屉 -> 再隐藏全屏控制栏 -> 再退出全屏
                if (code == KeyEvent.KEYCODE_BACK) {
                    if (showChannelDrawer) {
                        showChannelDrawer = false
                        return@onPreviewKeyEvent true
                    }
                    if (latestPlayback.isFullscreen) {
                        if (showControls) {
                            showControls = false
                        } else {
                            latestOnCloseFullscreen()
                        }
                        return@onPreviewKeyEvent true
                    }
                    return@onPreviewKeyEvent false
                }

                // 频道抽屉打开时全部交由抽屉自身导航处理
                if (showChannelDrawer) return@onPreviewKeyEvent false

                // 横屏/TV 小窗极简预览态：不拦截任何方向键，确保视频舞台点击/确认键 100% 直达全屏
                if (isSimpleInlinePreview) return@onPreviewKeyEvent false

                // 控制栏展开时：绝不劫持确认键与方向键！让焦点所在按钮正常响应点击，仅顺延自动隐藏计时
                if (showControls) {
                    if (
                        code == KeyEvent.KEYCODE_DPAD_UP ||
                        code == KeyEvent.KEYCODE_DPAD_DOWN ||
                        code == KeyEvent.KEYCODE_DPAD_LEFT ||
                        code == KeyEvent.KEYCODE_DPAD_RIGHT ||
                        code == KeyEvent.KEYCODE_DPAD_CENTER ||
                        code == KeyEvent.KEYCODE_ENTER
                    ) {
                        hudInteractionTick++
                    }
                    return@onPreviewKeyEvent false
                }

                // 控制栏隐藏时的 TV 快捷操控：
                when (code) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        if (!latestPlayback.isFullscreen) {
                            // 小窗聚焦时按确认键：一键极速全屏！
                            latestOnToggleFullscreen()
                        } else {
                            // 全屏纯播放态按确认键：呼出控制栏（并自动聚焦播放/暂停）
                            showControls = true
                            hudInteractionTick++
                        }
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> {
                        if (latestPlayback.isFullscreen && latestPlayback.isLive && latestOnPrev != null) {
                            latestOnPrev?.invoke()
                            true
                        } else if (latestPlayback.isFullscreen) {
                            showControls = true
                            hudInteractionTick++
                            true
                        } else false
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                        if (latestPlayback.isFullscreen && latestPlayback.isLive && latestOnNext != null) {
                            latestOnNext?.invoke()
                            true
                        } else if (latestPlayback.isFullscreen) {
                            showControls = true
                            hudInteractionTick++
                            true
                        } else false
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (latestPlayback.isFullscreen && latestPlayback.isLive && canOpenOsd) {
                            showChannelDrawer = true
                            true
                        } else if (latestPlayback.isFullscreen && !latestPlayback.isLive) {
                            engine.seekBy(-10_000L)
                            showControls = true
                            hudInteractionTick++
                            true
                        } else false
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (latestPlayback.isFullscreen && !latestPlayback.isLive) {
                            engine.seekBy(10_000L)
                            showControls = true
                            hudInteractionTick++
                            true
                        } else if (latestPlayback.isFullscreen && latestPlayback.isLive) {
                            showControls = true
                            hudInteractionTick++
                            true
                        } else false
                    }
                    else -> false
                }
            },
    ) {
        // 共享 ExoPlayer Surface（切全屏只解绑旧视图、绑定新视图，不销毁播放器）
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = engine.exoPlayer
                    useController = false
                    keepScreenOn = true
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                }
            },
            update = { view ->
                if (view.player !== engine.exoPlayer) {
                    view.player = engine.exoPlayer
                }
                view.resizeMode = resizeMode.first
            },
            onRelease = { view ->
                view.player = null
            },
        )

        if (isSimpleInlinePreview) {
            // 横屏 / TV 小窗极简预览态：整个画面即一个干净的单焦点舞台，点击或按确认键 1 步秒进全屏！
            if (playerState.errorMessage == null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .focusRequester(stageFocusRequester)
                        .clickable(
                            interactionSource = stageInteractionSource,
                            indication = null,
                            onClick = { latestOnToggleFullscreen() },
                        )
                        .then(
                            if (isStageFocused) Modifier.border(BorderStroke(2.5.dp, palette.focusRing))
                            else Modifier
                        ),
                ) {
                    // 底部微渐变 + 右下角清晰常驻「全屏」提示胶囊（聚焦时高亮为「按确认键全屏」）
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(56.dp)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xAA020617)))),
                    )
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (isStageFocused) Color(0xFFF8FAFC) else Color(0xB807090F))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Fullscreen,
                            contentDescription = "全屏播放",
                            tint = if (isStageFocused) Color(0xFF07090F) else Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = if (isStageFocused) "按确认键全屏" else "点击全屏",
                            color = if (isStageFocused) Color(0xFF07090F) else Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        } else {
            // 手机竖屏小窗 & 全屏模式：完整手势层（单击、双击、横滑进度、亮度/音量）
            PlayerGestureOverlay(
                isLive = playback.isLive,
                isPlaying = playerState.isPlaying,
                currentPosMs = playerState.currentPosMs,
                durationMs = playerState.durationMs,
                onSingleTap = {
                    if (showChannelDrawer) showChannelDrawer = false
                    else {
                        showControls = !showControls
                        hudInteractionTick++
                    }
                },
                onTogglePlayPause = { engine.togglePlayPause() },
                onSeekTo = { engine.seekTo(it) },
                onSeekBy = { engine.seekBy(it) },
            )

            // 控制栏隐藏时的可聚焦舞台锚点
            if (!showControls && !showChannelDrawer) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .focusRequester(stageFocusRequester)
                        .focusable(interactionSource = stageInteractionSource)
                        .then(
                            if (!playback.isFullscreen && isStageFocused) {
                                Modifier.border(BorderStroke(2.2.dp, palette.focusRing))
                            } else Modifier
                        ),
                ) {
                    if (!playback.isFullscreen && isStageFocused) {
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 14.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color(0xCC07090F))
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Rounded.Fullscreen, contentDescription = null, tint = palette.accent, modifier = Modifier.size(16.dp))
                            Text("按确认键全屏播放", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        // Buffering / Reconnect indicator
        if (playerState.isBuffering && playerState.errorMessage == null) {
            LiquidGlassBox(
                modifier = Modifier.align(Alignment.Center),
                shape = RoundedCornerShape(999.dp),
                strong = true,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        color = palette.accent,
                        strokeWidth = 2.6.dp,
                    )
                    if (playerState.reconnectAttempt > 0) {
                        Text(
                            text = "断流重连中 (${playerState.reconnectAttempt}/3)...",
                            color = Color.White,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }

        // Error overlay with quick retry & route switch
        if (playerState.errorMessage != null) {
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
                        text = playerState.errorMessage ?: "播放失败",
                        color = Color(0xFFFCA5A5),
                        fontSize = 13.sp,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiquidButton(
                            primary = true,
                            compact = true,
                            onClick = { engine.retry() },
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text("重新连接", fontSize = 13.sp)
                        }
                        if (onSwitchRoute != null && playback.candidates.size > 1) {
                            LiquidButton(
                                compact = true,
                                onClick = { onSwitchRoute() },
                            ) {
                                Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text("切换线路", fontSize = 13.sp)
                            }
                        }
                        if (!playback.isLive && onSelectFastestSource != null) {
                            LiquidButton(
                                compact = true,
                                onClick = { onSelectFastestSource() },
                            ) {
                                Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text("选最速源", fontSize = 13.sp)
                            }
                        } else if (!playback.isLive && onSwitchSource != null) {
                            LiquidButton(
                                compact = true,
                                onClick = { onSwitchSource() },
                            ) {
                                Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text("换片源", fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }

        // Glass Overlay Controls（横屏小窗极简预览态不叠 10 个小按钮，避免抢遥控器焦点与遮挡）
        AnimatedVisibility(
            visible = !isSimpleInlinePreview && showControls && !showChannelDrawer,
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
                    val backAction = if (playback.isFullscreen) ({ latestOnCloseFullscreen() }) else onBack
                    if (backAction != null) {
                        LiquidGlassBox(
                            shape = CircleShape,
                            onClick = backAction,
                            contentPadding = PaddingValues(8.dp),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = if (playback.isFullscreen) "退出全屏" else "返回",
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

                    // 多协议投屏按钮（DLNA / AirPlay / Kodi / LibreTV / 系统投屏）
                    if (onCast != null && !playback.rawUrl.startsWith("file://", ignoreCase = true)) {
                        LiquidGlassBox(
                            modifier = Modifier.height(30.dp),
                            shape = RoundedCornerShape(999.dp),
                            selected = isCasting,
                            onClick = onCast,
                            contentPadding = PaddingValues(horizontal = 10.dp),
                        ) {
                            Row(
                                modifier = Modifier.align(Alignment.Center),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    if (isCasting) Icons.Rounded.CastConnected else Icons.Rounded.Cast,
                                    contentDescription = "投屏",
                                    tint = if (isCasting) palette.accent else Color.White,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(if (isCasting) "投屏中" else "投屏", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }

                    // 全屏直播悬浮选台抽屉按钮
                    if (canOpenOsd) {
                        LiquidGlassBox(
                            modifier = Modifier.height(30.dp),
                            shape = RoundedCornerShape(999.dp),
                            onClick = { showChannelDrawer = true },
                            contentPadding = PaddingValues(horizontal = 10.dp),
                        ) {
                            Row(
                                modifier = Modifier.align(Alignment.Center),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.List, contentDescription = "频道列表", tint = Color.White, modifier = Modifier.size(14.dp))
                                Text("频道", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }

                    // 全屏点播一键选最速片源
                    if (playback.isFullscreen && !playback.isLive && onSelectFastestSource != null) {
                        LiquidGlassBox(
                            modifier = Modifier.height(30.dp),
                            shape = RoundedCornerShape(999.dp),
                            onClick = onSelectFastestSource,
                            contentPadding = PaddingValues(horizontal = 10.dp),
                        ) {
                            Row(
                                modifier = Modifier.align(Alignment.Center),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Icon(Icons.Rounded.Bolt, contentDescription = "选最速片源", tint = Color(0xFF4ADE80), modifier = Modifier.size(14.dp))
                                Text("最速源", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    // 直连时不显示「直连」文字；仅在使用内置代理或服务端代理时展示代理标签，若存在备用代理则保留切换图标
                    val hasMultipleRoutes = playback.candidates.size > 1 && onSwitchRoute != null
                    val isUsingProxy = playback.routeBadge.contains("代理") || playback.routeBadge.contains("服务端")
                    if (isUsingProxy || hasMultipleRoutes) {
                        LiquidGlassBox(
                            modifier = if (isUsingProxy) Modifier.height(30.dp) else Modifier.size(30.dp),
                            shape = RoundedCornerShape(999.dp),
                            selected = isUsingProxy,
                            onClick = if (hasMultipleRoutes) onSwitchRoute else null,
                            contentPadding = if (isUsingProxy) PaddingValues(horizontal = 10.dp) else PaddingValues(0.dp),
                        ) {
                            Row(
                                modifier = Modifier.align(Alignment.Center),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (hasMultipleRoutes) {
                                    Icon(Icons.Rounded.SwapHoriz, contentDescription = "切换线路", tint = Color(0xFFBAE6FD), modifier = Modifier.size(14.dp))
                                }
                                if (isUsingProxy) {
                                    Text(
                                        text = playback.routeBadge,
                                        color = Color.White,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }

                    if (!playback.isLive) {
                        LiquidGlassBox(
                            modifier = Modifier.height(30.dp),
                            shape = RoundedCornerShape(999.dp),
                            onClick = { engine.cycleSpeed() },
                            contentPadding = PaddingValues(horizontal = 10.dp),
                        ) {
                            Row(
                                modifier = Modifier.align(Alignment.Center),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(Icons.Rounded.Speed, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                                Text("${currentSpeed}x", color = Color.White, fontSize = 12.sp)
                            }
                        }
                    }

                    LiquidGlassBox(
                        modifier = Modifier.height(30.dp),
                        shape = RoundedCornerShape(999.dp),
                        onClick = { engine.cycleResizeMode() },
                        contentPadding = PaddingValues(horizontal = 10.dp),
                    ) {
                        Row(
                            modifier = Modifier.align(Alignment.Center),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(Icons.Rounded.AspectRatio, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                            Text(resizeMode.second, color = Color.White, fontSize = 12.sp)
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
                    if (!playback.isLive && playerState.durationMs > 0L) {
                        var isSeeking by remember { mutableStateOf(false) }
                        var sliderPos by remember(playerState.currentPosMs) {
                            mutableFloatStateOf(playerState.currentPosMs.toFloat())
                        }
                        val displayPos = if (isSeeking) sliderPos.toLong() else playerState.currentPosMs
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(formatPlayerTime(displayPos), color = Color.White, fontSize = 11.sp)
                            Slider(
                                value = displayPos.toFloat().coerceIn(0f, playerState.durationMs.toFloat().coerceAtLeast(1f)),
                                onValueChange = {
                                    isSeeking = true
                                    sliderPos = it
                                },
                                onValueChangeFinished = {
                                    isSeeking = false
                                    engine.seekTo(sliderPos.toLong())
                                },
                                valueRange = 0f..playerState.durationMs.toFloat().coerceAtLeast(1f),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(24.dp)
                                    .focusProperties { canFocus = false },
                                colors = SliderDefaults.colors(
                                    thumbColor = palette.accent,
                                    activeTrackColor = palette.accent,
                                    inactiveTrackColor = Color(0x55FFFFFF),
                                ),
                            )
                            Text(formatPlayerTime(playerState.durationMs), color = Color(0xFFCBD5E1), fontSize = 11.sp)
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
                                    onClick = { engine.seekBy(-10_000L) },
                                    contentPadding = PaddingValues(8.dp),
                                ) {
                                    Icon(Icons.Rounded.Replay10, contentDescription = "后退10秒", tint = Color.White, modifier = Modifier.size(18.dp))
                                }
                            }
                            LiquidGlassBox(
                                modifier = Modifier.focusRequester(playPauseFocusRequester),
                                shape = CircleShape,
                                selected = true,
                                onClick = { engine.togglePlayPause() },
                                contentPadding = PaddingValues(10.dp),
                            ) {
                                Icon(
                                    if (playerState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (playerState.isPlaying) "暂停" else "播放",
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            if (!playback.isLive) {
                                LiquidGlassBox(
                                    shape = CircleShape,
                                    onClick = { engine.seekBy(10_000L) },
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
                            selected = !playback.isFullscreen,
                            onClick = onToggleFullscreen,
                            contentPadding = PaddingValues(9.dp),
                        ) {
                            Icon(
                                if (playback.isFullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                                contentDescription = "全屏切换",
                                tint = Color.White,
                                modifier = Modifier.size(21.dp),
                            )
                        }
                    }
                }
            }
        }

        // 全屏直播悬浮选台抽屉（OSD）
        if (canOpenOsd) {
            FullscreenChannelDrawer(
                visible = showChannelDrawer,
                channels = osdChannels,
                groups = osdGroups,
                currentChannelUrl = currentChannelUrl,
                onSelectChannel = { ch -> onSelectChannel?.invoke(ch) },
                onDismiss = { showChannelDrawer = false },
            )
        }
    }
}
