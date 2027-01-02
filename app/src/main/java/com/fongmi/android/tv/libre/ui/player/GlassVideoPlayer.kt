package com.fongmi.android.tv.libre.ui.player

import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.SubtitlesOff
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tune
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.fongmi.android.tv.libre.data.model.EpisodeItem
import com.fongmi.android.tv.libre.data.model.LiveChannel
import com.fongmi.android.tv.libre.data.model.SearchResultItem
import com.fongmi.android.tv.libre.data.model.VodSourceSpeedOutcome
import com.fongmi.android.tv.libre.player.PlaybackEngine
import com.fongmi.android.tv.libre.ui.theme.GlassModalDialog
import com.fongmi.android.tv.libre.ui.theme.GlassPillTab
import com.fongmi.android.tv.libre.ui.theme.LiquidButton
import com.fongmi.android.tv.libre.ui.theme.LiquidGlassBox
import com.fongmi.android.tv.libre.ui.theme.LocalGlassPalette
import com.fongmi.android.tv.libre.viewmodel.ActivePlayback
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
    isInPipMode: Boolean = false,
    onEnterPip: (() -> Unit)? = null,
    inlinePreviewMode: Boolean = false,
    previewFocusRequester: FocusRequester? = null,
    osdChannels: List<LiveChannel> = emptyList(),
    osdGroups: List<String> = emptyList(),
    currentChannelUrl: String? = null,
    onSelectChannel: ((LiveChannel) -> Unit)? = null,
    onSelectChannelByNumber: ((Int) -> Unit)? = null,
    osdEpisodes: List<EpisodeItem> = emptyList(),
    osdFilmTitle: String = "",
    osdEpisodeDescending: Boolean = false,
    onToggleEpisodeDescending: (() -> Unit)? = null,
    currentEpisodeIndex: Int = -1,
    onSelectEpisode: ((Int) -> Unit)? = null,
    osdPlayRoutes: List<com.fongmi.android.tv.libre.data.model.PlayRouteGroup> = emptyList(),
    selectedPlayRouteIndex: Int = 0,
    onSelectPlayRoute: ((Int) -> Unit)? = null,
    osdVodVariants: List<SearchResultItem> = emptyList(),
    currentVodVariantKey: String? = null,
    vodSpeedOutcomes: Map<String, VodSourceSpeedOutcome> = emptyMap(),
    vodSpeedTesting: Boolean = false,
    vodSpeedProgress: String = "",
    onToggleVodSpeedProbe: (() -> Unit)? = null,
    onSelectVodVariant: ((SearchResultItem) -> Unit)? = null,
    skipIntroSec: Int = 0,
    skipOutroSec: Int = 0,
    onOpenSkipConfig: (() -> Unit)? = null,
    danmakuItems: List<com.fongmi.android.tv.libre.player.DanmakuItem> = emptyList(),
    danmakuEnabled: Boolean = true,
    danmakuLoading: Boolean = false,
    danmakuSourceLabel: String? = null,
    onToggleDanmaku: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val palette = LocalGlassPalette.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val playerState by engine.state.collectAsState()

    var showControls by remember { mutableStateOf(!playback.isFullscreen) }
    var showChannelDrawer by remember { mutableStateOf(false) }
    var showVodDrawer by remember { mutableStateOf(false) }
    var vodDrawerInitialTab by remember { mutableStateOf("episodes") }
    var showMorePanel by remember { mutableStateOf(false) }
    var hudInteractionTick by remember { mutableIntStateOf(0) }

    // TV 遥控器数字键直切直播频道（0-9 累积输入，1.1 秒后或按确认键直接切台）
    var tvChannelDigits by remember { mutableStateOf("") }
    var tvChannelDigitTick by remember { mutableIntStateOf(0) }

    // 纯图标按钮点击后的短暂状态提示（如切换倍速/画面比例时显示 1.1s）
    var quickActionHint by remember { mutableStateOf<String?>(null) }
    var quickActionHintTick by remember { mutableIntStateOf(0) }

    // TV 遥控器连续左右快进/快退专用轻量 OSD（不唤起底栏、不抢焦点、防抖一次 seek 零卡顿）
    var tvSeekPreviewMs by remember { mutableStateOf<Long?>(null) }
    var tvSeekDeltaSec by remember { mutableIntStateOf(0) }
    var tvSeekTick by remember { mutableIntStateOf(0) }
    var tvSeekPendingCommit by remember { mutableStateOf(false) }

    val stageFocusRequester = previewFocusRequester ?: remember { FocusRequester() }
    val playPauseFocusRequester = remember { FocusRequester() }
    val morePanelFocusRequester = remember { FocusRequester() }
    val stageInteractionSource = remember { MutableInteractionSource() }
    val isStageFocused by stageInteractionSource.collectIsFocusedAsState()
    val isSimpleInlinePreview = inlinePreviewMode && !playback.isFullscreen

    val latestPlayback by rememberUpdatedState(playback)
    val latestPlayerState by rememberUpdatedState(playerState)
    val latestIsInPip by rememberUpdatedState(isInPipMode)
    val latestOnPrev by rememberUpdatedState(onPrev)
    val latestOnNext by rememberUpdatedState(onNext)
    val latestOnToggleFullscreen by rememberUpdatedState(onToggleFullscreen)
    val latestOnCloseFullscreen by rememberUpdatedState(onCloseFullscreen ?: onToggleFullscreen)
    val latestOnSelectChannelByNumber by rememberUpdatedState(onSelectChannelByNumber)

    // 切入全屏时保持纯净影院态（不自动弹出底栏抢焦点，遥控器立刻就能左右连续快进/快退）
    LaunchedEffect(playback.isFullscreen) {
        showMorePanel = false
        if (playback.isFullscreen) {
            showControls = false
            showVodDrawer = false
            tvSeekPreviewMs = null
            tvSeekDeltaSec = 0
            tvSeekPendingCommit = false
        }
    }

    // TV 数字键切台防抖提交
    LaunchedEffect(tvChannelDigitTick) {
        if (tvChannelDigitTick == 0 || tvChannelDigits.isEmpty()) return@LaunchedEffect
        delay(1100)
        val num = tvChannelDigits.toIntOrNull()
        tvChannelDigits = ""
        if (num != null && num > 0) {
            latestOnSelectChannelByNumber?.invoke(num)
        }
    }

    // TV 连续左右快进/快退：停顿 240ms 后一次性提交 seekTo（避免连按 10 次触发 10 次 HLS 重缓冲），随后平滑淡出
    LaunchedEffect(tvSeekTick) {
        if (tvSeekTick == 0) return@LaunchedEffect
        delay(240)
        val target = tvSeekPreviewMs
        if (tvSeekPendingCommit && target != null) {
            tvSeekPendingCommit = false
            engine.seekTo(target)
        }
        delay(1200)
        tvSeekPreviewMs = null
        tvSeekDeltaSec = 0
    }

    LaunchedEffect(quickActionHintTick) {
        if (quickActionHintTick == 0) return@LaunchedEffect
        delay(1100)
        quickActionHint = null
    }

    // 退后台 / 锁屏 / 关闭画中画小窗时（ON_STOP）自动暂停并保存进度；
    // Android 画中画与分屏模式下 Activity 处于 PAUSED 但仍可见（不触发 ON_STOP），因此绝不能在 ON_PAUSE 暂停！
    DisposableEffect(lifecycleOwner, engine) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                engine.pauseForBackground()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 播放时自动隐藏顶/底控制栏（每次按键交互都会刷新计时，绝不在遥控器选按钮中途消失）
    LaunchedEffect(showControls, playerState.isPlaying, showChannelDrawer, showVodDrawer, showMorePanel, hudInteractionTick) {
        if (showControls && playerState.isPlaying && !showChannelDrawer && !showVodDrawer && !showMorePanel) {
            delay(4500)
            showControls = false
        }
    }

    // 进入全屏或退出抽屉/隐藏 HUD 时，将焦点稳稳交回播放器根容器以便方向键立即可用
    LaunchedEffect(playback.isFullscreen, showControls, showChannelDrawer, showVodDrawer, showMorePanel) {
        if (playback.isFullscreen && !showChannelDrawer && !showVodDrawer && !showMorePanel) {
            if (showControls) {
                runCatching { playPauseFocusRequester.requestFocus() }
            } else {
                runCatching { stageFocusRequester.requestFocus() }
            }
        }
    }

    // 全屏右侧「播放设置」抽屉打开时自动聚焦首个选项，确保 TV 遥控器立即可上下左右选择
    LaunchedEffect(playback.isFullscreen, showMorePanel) {
        if (playback.isFullscreen && showMorePanel) {
            runCatching { morePanelFocusRequester.requestFocus() }
        }
    }

    // 拦截系统返回手势（手机/平板/TV 统一分级关闭抽屉或设置面板，不直接退出全屏）
    BackHandler(enabled = showMorePanel || showChannelDrawer || showVodDrawer) {
        when {
            showMorePanel -> showMorePanel = false
            showChannelDrawer -> showChannelDrawer = false
            showVodDrawer -> showVodDrawer = false
        }
    }

    val resizeMode = PlaybackEngine.RESIZE_MODES[playerState.resizeModeIndex]
    val currentSpeed = PlaybackEngine.PLAYBACK_SPEEDS[playerState.speedIndex]
    val canOpenOsd = playback.isFullscreen && playback.isLive && osdChannels.isNotEmpty() && onSelectChannel != null
    val canOpenVodOsd = playback.isFullscreen && !playback.isLive && (osdEpisodes.isNotEmpty() || osdVodVariants.size > 1 || osdPlayRoutes.size > 1) && onSelectEpisode != null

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

                // 菜单键：全屏直播呼出选台抽屉，全屏点播呼出选集/换源抽屉，其余呼出控制栏
                if (code == KeyEvent.KEYCODE_MENU) {
                    if (canOpenOsd) {
                        showChannelDrawer = !showChannelDrawer
                    } else if (canOpenVodOsd) {
                        showVodDrawer = !showVodDrawer
                    } else {
                        showControls = !showControls
                        hudInteractionTick++
                    }
                    return@onPreviewKeyEvent true
                }

                // 返回键分级退出：先关抽屉/更多 -> 再隐藏全屏控制栏 -> 再退出全屏
                if (code == KeyEvent.KEYCODE_BACK) {
                    if (showMorePanel) {
                        showMorePanel = false
                        return@onPreviewKeyEvent true
                    }
                    if (showChannelDrawer) {
                        showChannelDrawer = false
                        return@onPreviewKeyEvent true
                    }
                    if (showVodDrawer) {
                        showVodDrawer = false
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

                // 抽屉或更多设置面板打开时全部交由其自身导航处理
                if (showChannelDrawer || showVodDrawer || showMorePanel) return@onPreviewKeyEvent false

                // TV 全屏直播数字键 0-9 直切频道
                if (latestPlayback.isFullscreen && latestPlayback.isLive && latestOnSelectChannelByNumber != null) {
                    val digit = when (code) {
                        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> code - KeyEvent.KEYCODE_0
                        in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> code - KeyEvent.KEYCODE_NUMPAD_0
                        else -> -1
                    }
                    if (digit >= 0) {
                        val nextDigits = (tvChannelDigits + digit.toString()).take(3)
                        tvChannelDigits = nextDigits
                        tvChannelDigitTick++
                        return@onPreviewKeyEvent true
                    }
                }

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
                        if (tvChannelDigits.isNotEmpty() && latestOnSelectChannelByNumber != null) {
                            val num = tvChannelDigits.toIntOrNull()
                            tvChannelDigits = ""
                            if (num != null && num > 0) latestOnSelectChannelByNumber?.invoke(num)
                        } else if (!latestPlayback.isFullscreen) {
                            // 小窗聚焦时按确认键：一键极速全屏！
                            latestOnToggleFullscreen()
                        } else if (tvSeekPendingCommit && tvSeekPreviewMs != null) {
                            // 正在快进预览时按确认键：立即执行跳转，不弹出控制栏
                            val target = tvSeekPreviewMs!!
                            tvSeekPendingCommit = false
                            engine.seekTo(target)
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
                        } else if (latestPlayback.isFullscreen && !latestPlayback.isLive && canOpenVodOsd) {
                            showVodDrawer = true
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
                            val stepSec = if (keyEvent.nativeKeyEvent.repeatCount >= 6) 15 else 10
                            val dur = latestPlayerState.durationMs
                            if (dur > 0L) {
                                val base = tvSeekPreviewMs ?: engine.currentPositionMs()
                                tvSeekPreviewMs = (base - stepSec * 1000L).coerceIn(0L, dur)
                                tvSeekPendingCommit = true
                            } else {
                                engine.seekBy(-stepSec * 1000L)
                            }
                            tvSeekDeltaSec -= stepSec
                            tvSeekTick++
                            true
                        } else false
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (latestPlayback.isFullscreen && !latestPlayback.isLive) {
                            val stepSec = if (keyEvent.nativeKeyEvent.repeatCount >= 6) 15 else 10
                            val dur = latestPlayerState.durationMs
                            if (dur > 0L) {
                                val base = tvSeekPreviewMs ?: engine.currentPositionMs()
                                tvSeekPreviewMs = (base + stepSec * 1000L).coerceIn(0L, dur)
                                tvSeekPendingCommit = true
                            } else {
                                engine.seekBy(stepSec * 1000L)
                            }
                            tvSeekDeltaSec += stepSec
                            tvSeekTick++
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
        // 共享 ExoPlayer Surface（切全屏只解绑旧视图、绑定新视图，不销毁播放器；禁用内置控件与焦点争夺）
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = engine.exoPlayer
                    useController = false
                    controllerAutoShow = false
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    artworkDisplayMode = PlayerView.ARTWORK_DISPLAY_MODE_OFF
                    keepScreenOn = true
                    isFocusable = false
                    isFocusableInTouchMode = false
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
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

        // 原生弹幕渲染层（位于视频画面上方、控制栏下方，不遮挡底部字幕与手势）
        if (!isInPipMode && !playback.isLive && danmakuEnabled && danmakuItems.isNotEmpty()) {
            DanmakuOverlay(
                items = danmakuItems,
                engine = engine,
                visible = true,
                isFullscreen = playback.isFullscreen,
                sessionKey = "${playback.title}|${playback.subtitle}",
                modifier = Modifier.fillMaxSize(),
            )
        }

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
                getCurrentPosMs = { engine.currentPositionMs() },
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

        // Buffering / Reconnect indicator (无背景底色，纯净转圈)
        if (!isInPipMode && playerState.isBuffering && playerState.errorMessage == null) {
            Row(
                modifier = Modifier.align(Alignment.Center),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    color = palette.accent,
                    trackColor = Color.Transparent,
                    strokeWidth = 2.8.dp,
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

        // Error overlay with quick retry & route switch
        if (!isInPipMode && playerState.errorMessage != null) {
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

        // Glass Overlay Controls（横屏小窗极简预览态或 PiP 画中画态不叠控制栏）
        AnimatedVisibility(
            visible = !isInPipMode && !isSimpleInlinePreview && showControls && !showChannelDrawer && !showVodDrawer && !showMorePanel,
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
                val hasMultipleRoutes = playback.candidates.size > 1 && onSwitchRoute != null

                // Top Bar：去圆框轻量化排布，小窗仅保留「返回 + 标题 + 投屏 + 更多」，全屏仅保留「返回 + 标题 + 弹幕 + 投屏 + 更多」
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(
                            horizontal = if (playback.isFullscreen) 16.dp else 10.dp,
                            vertical = if (playback.isFullscreen) 12.dp else 8.dp,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val backAction = if (playback.isFullscreen) ({ latestOnCloseFullscreen() }) else onBack
                    if (backAction != null) {
                        PlayerHudIconButton(
                            size = if (playback.isFullscreen) 36.dp else 32.dp,
                            onClick = backAction,
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = if (playback.isFullscreen) "退出全屏" else "返回",
                                tint = Color.White,
                                modifier = Modifier.size(if (playback.isFullscreen) 20.dp else 18.dp),
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = playback.title,
                            color = Color.White,
                            fontSize = if (playback.isFullscreen) 15.sp else 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val subLine = listOf(playback.subtitle, playerState.videoQualityLabel)
                            .filter { it.isNotBlank() }
                            .joinToString(" · ")
                        if (subLine.isNotBlank()) {
                            Text(
                                text = subLine,
                                color = Color(0xCCCBD5E1),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    val topBtnSize = if (playback.isFullscreen) 36.dp else 32.dp
                    val topIconSize = if (playback.isFullscreen) 19.dp else 17.dp

                    // 全屏弹幕快捷开关（小窗收进更多面板，避免顶栏拥挤）
                    if (playback.isFullscreen && !playback.isLive && onToggleDanmaku != null) {
                        val hasDanmaku = danmakuItems.isNotEmpty()
                        val dmActive = danmakuEnabled && hasDanmaku
                        PlayerHudIconButton(
                            size = topBtnSize,
                            selected = dmActive,
                            onClick = {
                                hudInteractionTick++
                                onToggleDanmaku()
                            },
                        ) {
                            Icon(
                                if (danmakuEnabled) Icons.Rounded.Subtitles else Icons.Rounded.SubtitlesOff,
                                contentDescription = if (danmakuEnabled) "关闭弹幕" else "开启弹幕",
                                tint = when {
                                    dmActive -> palette.accent
                                    danmakuEnabled -> Color.White
                                    else -> Color(0x99CBD5E1)
                                },
                                modifier = Modifier.size(topIconSize),
                            )
                        }
                    }

                    // 投屏
                    if (onCast != null && !playback.rawUrl.startsWith("file://", ignoreCase = true)) {
                        PlayerHudIconButton(
                            size = topBtnSize,
                            selected = isCasting,
                            onClick = {
                                hudInteractionTick++
                                onCast()
                            },
                        ) {
                            Icon(
                                if (isCasting) Icons.Rounded.CastConnected else Icons.Rounded.Cast,
                                contentDescription = "投屏",
                                tint = if (isCasting) palette.accent else Color.White,
                                modifier = Modifier.size(topIconSize),
                            )
                        }
                    }

                    // 更多播放设置（收口倍速、画面比例、画中画、片头尾、直连/代理切换等低频项）
                    val hasActiveMorePref = (!playback.isLive && (currentSpeed != 1.0f || skipIntroSec > 0 || skipOutroSec > 0)) ||
                        playerState.resizeModeIndex != 0 ||
                        (hasMultipleRoutes && (playback.routeBadge.contains("代理") || playback.routeBadge.contains("服务端")))
                    PlayerHudIconButton(
                        size = topBtnSize,
                        selected = hasActiveMorePref,
                        onClick = {
                            hudInteractionTick++
                            showMorePanel = true
                        },
                    ) {
                        Icon(
                            Icons.Rounded.MoreVert,
                            contentDescription = "更多设置",
                            tint = if (hasActiveMorePref) palette.accent else Color.White,
                            modifier = Modifier.size(topIconSize),
                        )
                    }
                }

                // Bottom Control Bar：小窗仅保留「播放/暂停 + 进度条 + 全屏」；全屏右侧改用清晰文字短标签
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .padding(
                            horizontal = if (playback.isFullscreen) 16.dp else 10.dp,
                            vertical = if (playback.isFullscreen) 10.dp else 6.dp,
                        ),
                ) {
                    if (!playback.isLive && playerState.durationMs > 0L) {
                        VodProgressSliderRow(
                            engine = engine,
                            durationMs = playerState.durationMs,
                            accentColor = palette.accent,
                        )
                        Spacer(modifier = Modifier.height(if (playback.isFullscreen) 4.dp else 2.dp))
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(if (playback.isFullscreen) 6.dp else 4.dp),
                        ) {
                            if (onPrev != null) {
                                PlayerHudIconButton(
                                    size = if (playback.isFullscreen) 36.dp else 32.dp,
                                    onClick = {
                                        hudInteractionTick++
                                        onPrev()
                                    },
                                ) {
                                    Icon(
                                        Icons.Rounded.SkipPrevious,
                                        contentDescription = if (playback.isLive) "上一频道" else "上一集",
                                        tint = Color.White,
                                        modifier = Modifier.size(if (playback.isFullscreen) 20.dp else 18.dp),
                                    )
                                }
                            }
                            PlayerHudIconButton(
                                size = if (playback.isFullscreen) 40.dp else 34.dp,
                                prominent = true,
                                modifier = Modifier.focusRequester(playPauseFocusRequester),
                                onClick = {
                                    hudInteractionTick++
                                    engine.togglePlayPause()
                                },
                            ) {
                                Icon(
                                    if (playerState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (playerState.isPlaying) "暂停" else "播放",
                                    tint = Color.White,
                                    modifier = Modifier.size(if (playback.isFullscreen) 24.dp else 20.dp),
                                )
                            }
                            if (onNext != null) {
                                PlayerHudIconButton(
                                    size = if (playback.isFullscreen) 36.dp else 32.dp,
                                    onClick = {
                                        hudInteractionTick++
                                        onNext()
                                    },
                                ) {
                                    Icon(
                                        Icons.Rounded.SkipNext,
                                        contentDescription = if (playback.isLive) "下一频道" else "下一集",
                                        tint = Color.White,
                                        modifier = Modifier.size(if (playback.isFullscreen) 21.dp else 18.dp),
                                    )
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
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xFFEF4444))
                                    )
                                    Text("LIVE", color = Color.White, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(if (playback.isFullscreen) 4.dp else 2.dp),
                        ) {
                            if (playback.isFullscreen) {
                                if (canOpenOsd) {
                                    PlayerHudTextButton(
                                        label = "频道",
                                        onClick = {
                                            hudInteractionTick++
                                            showChannelDrawer = true
                                        },
                                    )
                                }
                                if (!playback.isLive) {
                                    val speedLabel = if (currentSpeed == 1.0f) "倍速" else "${currentSpeed}x"
                                    PlayerHudTextButton(
                                        label = speedLabel,
                                        selected = currentSpeed != 1.0f,
                                        onClick = {
                                            hudInteractionTick++
                                            val nextSpeed = engine.cycleSpeed()
                                            quickActionHint = "${nextSpeed}x"
                                            quickActionHintTick++
                                        },
                                    )
                                }
                                if (canOpenVodOsd && osdEpisodes.isNotEmpty()) {
                                    PlayerHudTextButton(
                                        label = "选集",
                                        onClick = {
                                            hudInteractionTick++
                                            vodDrawerInitialTab = "episodes"
                                            showVodDrawer = true
                                        },
                                    )
                                }
                                if (canOpenVodOsd && (osdVodVariants.size > 1 || osdPlayRoutes.size > 1)) {
                                    val srcBtnLabel = when {
                                        osdVodVariants.size > 1 && osdPlayRoutes.size > 1 -> "源/线路"
                                        osdVodVariants.size > 1 -> "片源"
                                        else -> "线路"
                                    }
                                    PlayerHudTextButton(
                                        label = srcBtnLabel,
                                        onClick = {
                                            hudInteractionTick++
                                            vodDrawerInitialTab = "sources"
                                            showVodDrawer = true
                                        },
                                    )
                                }
                            }
                            PlayerHudIconButton(
                                size = if (playback.isFullscreen) 36.dp else 34.dp,
                                onClick = onToggleFullscreen,
                            ) {
                                Icon(
                                    if (playback.isFullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                                    contentDescription = "全屏切换",
                                    tint = Color.White,
                                    modifier = Modifier.size(if (playback.isFullscreen) 22.dp else 20.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // TV 遥控器连续左右快进/快退专属轻量悬浮进度条（不可聚焦、不弹底栏、丝滑连按快进）
        AnimatedVisibility(
            visible = playback.isFullscreen && !playback.isLive && !showControls && !showChannelDrawer && (tvSeekPreviewMs != null || tvSeekDeltaSec != 0),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 36.dp, vertical = 24.dp),
        ) {
            val dur = playerState.durationMs.coerceAtLeast(1L)
            val targetMs = (tvSeekPreviewMs ?: engine.currentPositionMs()).coerceIn(0L, dur)
            val bufferedMs = engine.bufferedPositionMs().coerceIn(0L, dur)
            val fraction = if (playerState.durationMs > 0L) (targetMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f
            val bufferedFraction = if (playerState.durationMs > 0L) (bufferedMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f
            val isForward = tvSeekDeltaSec >= 0
            val deltaLabel = if (isForward) "+${tvSeekDeltaSec}s" else "${tvSeekDeltaSec}s"

            LiquidGlassBox(
                modifier = Modifier
                    .fillMaxWidth(0.76f)
                    .focusProperties { canFocus = false },
                shape = RoundedCornerShape(18.dp),
                strong = true,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                if (isForward) Icons.Rounded.Forward10 else Icons.Rounded.Replay10,
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = if (isForward) "快进 $deltaLabel" else "后退 $deltaLabel",
                                color = Color.White,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        if (playerState.durationMs > 0L) {
                            Text(
                                text = "${formatPlayerTime(targetMs)} / ${formatPlayerTime(playerState.durationMs)}",
                                color = Color(0xFFCBD5E1),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    if (playerState.durationMs > 0L) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color(0x33FFFFFF)),
                        ) {
                            if (bufferedFraction > 0f) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(bufferedFraction)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(Color(0x78FFFFFF)),
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(fraction)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(palette.accent),
                            )
                        }
                    }
                }
            }
        }

        // 纯图标操作后的短暂中心状态胶囊（如 1.5x / 画面：填充）
        AnimatedVisibility(
            visible = !isInPipMode && quickActionHint != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center),
        ) {
            LiquidGlassBox(
                shape = RoundedCornerShape(999.dp),
                strong = true,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(
                    text = quickActionHint.orEmpty(),
                    color = Color.White,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        // TV 遥控器数字键直切台悬浮指示
        AnimatedVisibility(
            visible = !isInPipMode && playback.isFullscreen && playback.isLive && tvChannelDigits.isNotEmpty(),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 24.dp, end = 28.dp),
        ) {
            LiquidGlassBox(
                shape = RoundedCornerShape(16.dp),
                strong = true,
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("切台", color = Color(0xFF94A3B8), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(tvChannelDigits, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                }
            }
        }

        // 全屏直播悬浮选台抽屉（OSD）
        if (!isInPipMode && canOpenOsd) {
            FullscreenChannelDrawer(
                visible = showChannelDrawer,
                channels = osdChannels,
                groups = osdGroups,
                currentChannelUrl = currentChannelUrl,
                onSelectChannel = { ch -> onSelectChannel?.invoke(ch) },
                onDismiss = { showChannelDrawer = false },
            )
        }

        // 全屏点播悬浮选集 / 换源抽屉（OSD）
        if (!isInPipMode && canOpenVodOsd) {
            FullscreenVodDrawer(
                visible = showVodDrawer,
                episodes = osdEpisodes,
                currentEpisodeIndex = currentEpisodeIndex,
                onSelectEpisode = { idx -> onSelectEpisode?.invoke(idx) },
                filmTitle = osdFilmTitle.ifBlank { playback.title },
                descending = osdEpisodeDescending,
                onToggleDescending = onToggleEpisodeDescending,
                playRoutes = osdPlayRoutes,
                selectedRouteIndex = selectedPlayRouteIndex,
                onSelectRoute = onSelectPlayRoute,
                variants = osdVodVariants,
                currentVariantKey = currentVodVariantKey,
                speedOutcomes = vodSpeedOutcomes,
                isSpeedTesting = vodSpeedTesting,
                speedProgressText = vodSpeedProgress,
                onSelectVariant = onSelectVodVariant,
                onToggleSpeedProbe = onToggleVodSpeedProbe,
                onSelectFastest = onSelectFastestSource,
                initialTab = vodDrawerInitialTab,
                onDismiss = { showVodDrawer = false },
            )
        }

        // 更多播放设置（全屏走右侧玻璃抽屉，小窗走居中弹窗避免 16:9 高度受限）
        if (!isInPipMode && showMorePanel) {
            val hasMultipleRoutes = playback.candidates.size > 1 && onSwitchRoute != null
            val moreContent: @Composable () -> Unit = {
                PlayerMoreSettingsContent(
                    isLive = playback.isLive,
                    speedIndex = playerState.speedIndex,
                    resizeModeIndex = playerState.resizeModeIndex,
                    danmakuEnabled = danmakuEnabled,
                    danmakuCount = danmakuItems.size,
                    skipIntroSec = skipIntroSec,
                    skipOutroSec = skipOutroSec,
                    routeBadge = playback.routeBadge,
                    onSelectSpeed = { idx ->
                        val sp = engine.setSpeedIndex(idx)
                        quickActionHint = "${sp}x"
                        quickActionHintTick++
                    },
                    onSelectResize = { idx ->
                        val mode = engine.setResizeModeIndex(idx)
                        quickActionHint = "画面：${mode.second}"
                        quickActionHintTick++
                    },
                    onToggleDanmaku = if (!playback.isLive && onToggleDanmaku != null) ({ onToggleDanmaku() }) else null,
                    onOpenSkipConfig = if (!playback.isLive && onOpenSkipConfig != null) ({
                        showMorePanel = false
                        onOpenSkipConfig()
                    }) else null,
                    onSwitchRoute = if (hasMultipleRoutes) ({
                        onSwitchRoute?.invoke()
                        showMorePanel = false
                    }) else null,
                    onEnterPip = if (onEnterPip != null) ({
                        showMorePanel = false
                        onEnterPip()
                    }) else null,
                    darkSurface = playback.isFullscreen,
                    firstItemFocusRequester = if (playback.isFullscreen) morePanelFocusRequester else null,
                )
            }
            if (playback.isFullscreen) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0x66020617))
                        .pointerInput(Unit) { detectTapGestures { showMorePanel = false } },
                ) {
                    LiquidGlassBox(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .fillMaxHeight()
                            .width(296.dp)
                            .padding(12.dp)
                            .pointerInput(Unit) { detectTapGestures { } },
                        shape = RoundedCornerShape(22.dp),
                        strong = true,
                        contentPadding = PaddingValues(14.dp),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(Icons.Rounded.Tune, contentDescription = null, tint = palette.accent, modifier = Modifier.size(17.dp))
                                    Text("播放设置", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                }
                                PlayerHudIconButton(size = 30.dp, onClick = { showMorePanel = false }) {
                                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = Color.White, modifier = Modifier.size(16.dp))
                                }
                            }
                            moreContent()
                        }
                    }
                }
            } else {
                GlassModalDialog(
                    title = "播放设置",
                    onDismiss = { showMorePanel = false },
                ) {
                    moreContent()
                }
            }
        }
    }
}

