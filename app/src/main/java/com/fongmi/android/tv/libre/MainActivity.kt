package com.fongmi.android.tv.libre

import android.app.PictureInPictureParams
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.fongmi.android.tv.libre.ui.AdaptiveMetrics
import com.fongmi.android.tv.libre.ui.MainDestination
import com.fongmi.android.tv.libre.ui.components.CastDialog
import com.fongmi.android.tv.libre.ui.player.GlassVideoPlayer
import com.fongmi.android.tv.libre.ui.rememberAdaptiveMetrics
import com.fongmi.android.tv.libre.ui.screens.HomeScreen
import com.fongmi.android.tv.libre.ui.screens.IptvScreen
import com.fongmi.android.tv.libre.ui.screens.SettingsScreen
import com.fongmi.android.tv.libre.ui.screens.VodScreen
import com.fongmi.android.tv.libre.ui.screens.VodSkipIntroOutroDialog
import com.fongmi.android.tv.libre.ui.theme.CinematicGlassCanvas
import com.fongmi.android.tv.libre.ui.theme.LibreTvGlassTheme
import com.fongmi.android.tv.libre.ui.theme.LiquidGlassBox
import com.fongmi.android.tv.libre.ui.theme.LocalGlassPalette
import com.fongmi.android.tv.libre.ui.theme.glassOuterShadow
import com.fongmi.android.tv.libre.viewmodel.MainViewModel
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    private var isInPipModeState by mutableStateOf(false)
    private var activeViewModel: MainViewModel? = null
    private var allowUserFinish = false

    private fun isCalledFromSpiderDex(): Boolean {
        return Thread.currentThread().stackTrace.any { frame ->
            frame.className.startsWith("com.github.catvod.")
        }
    }

    override fun finish() {
        if (!allowUserFinish && isCalledFromSpiderDex()) {
            android.util.Log.w(
                "TVBox-Shield",
                "Blocked rogue TVBox spider finish() call:\n" +
                    Thread.currentThread().stackTrace.take(12).joinToString("\n") { "  at $it" },
            )
            return
        }
        super.finish()
    }

    override fun finishAffinity() {
        if (!allowUserFinish && isCalledFromSpiderDex()) {
            android.util.Log.w("TVBox-Shield", "Blocked rogue TVBox spider finishAffinity() call")
            return
        }
        super.finishAffinity()
    }

    override fun finishAndRemoveTask() {
        if (!allowUserFinish && isCalledFromSpiderDex()) {
            android.util.Log.w("TVBox-Shield", "Blocked rogue TVBox spider finishAndRemoveTask() call")
            return
        }
        super.finishAndRemoveTask()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        val libreApp = application as? LibreTvApp
        if (libreApp != null) {
            if (!hasFocus && libreApp.isMainWindowFocused) {
                libreApp.windowFocusLostSeq += 1L
            }
            libreApp.isMainWindowFocused = hasFocus
        }
        if (hasFocus) {
            activeViewModel?.onMainWindowFocused()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: MainViewModel = viewModel()
            activeViewModel = vm
            val navState by vm.navigationState.collectAsState()
            val metrics = rememberAdaptiveMetrics(forceTvMode = navState.forceTvMode)

            val isFullscreen = navState.playback?.isFullscreen == true
            DisposableEffect(isFullscreen, metrics.isTv, isInPipModeState) {
                runCatching {
                    val controller = WindowCompat.getInsetsController(window, window.decorView)
                    controller.systemBarsBehavior =
                        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    if (isFullscreen && !isInPipModeState) {
                        controller.hide(WindowInsetsCompat.Type.systemBars())
                        if (!metrics.isTv) {
                            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        }
                    } else {
                        controller.show(WindowInsetsCompat.Type.systemBars())
                        if (!metrics.isTv && !isInPipModeState) {
                            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                        }
                    }
                }
                onDispose {}
            }

            LibreTvGlassTheme(darkTheme = navState.darkTheme) {
                MainRootScaffold(
                    vm = vm,
                    metrics = metrics,
                    isInPipMode = isInPipModeState,
                    onEnterPip = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !metrics.isTv) {
                        { enterPipIfSupported() }
                    } else null,
                    onExitApp = {
                        allowUserFinish = true
                        finish()
                    },
                )
            }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipModeState = isInPictureInPictureMode
    }

    private fun buildPipParams(): PictureInPictureParams? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(false)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    private fun enterPipIfSupported() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        runCatching {
            buildPipParams()?.let { enterPictureInPictureMode(it) }
        }
    }
}

@Composable
private fun MainRootScaffold(
    vm: MainViewModel,
    metrics: AdaptiveMetrics,
    isInPipMode: Boolean,
    onEnterPip: (() -> Unit)?,
    onExitApp: () -> Unit,
) {
    val navState by vm.navigationState.collectAsState()
    var lastExitBackMs by remember { mutableLongStateOf(0L) }

    // PiP 画中画态：只渲染纯净视频画面，隐藏全部 UI
    val activePlayback = navState.playback
    if (isInPipMode && activePlayback != null) {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            GlassVideoPlayer(
                playback = activePlayback.copy(isFullscreen = true),
                engine = vm.playbackEngine,
                isInPipMode = true,
                onToggleFullscreen = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
        return
    }

    val fullscreenPlayback = navState.playback?.takeIf { it.isFullscreen }
    if (fullscreenPlayback != null) {
        val state by vm.uiState.collectAsState()
        val castState by vm.castState.collectAsState()
        val danmakuItems by vm.danmakuItems.collectAsState()
        val filteredChannels by vm.filteredChannels.collectAsState()
        val vodSkipIntros by vm.vodSkipIntros.collectAsState()
        val vodSkipOutros by vm.vodSkipOutros.collectAsState()
        var showFullscreenSkipDialog by remember { mutableStateOf(false) }
        val vodEpisodes = state.currentVodDetail?.normalizedEpisodes().orEmpty()
        val curVarKey = state.selectedVodItem?.let { "${it.sourceKey}_${it.vodId}" }
        val curFilmTitle = state.currentVodDetail?.videoInfo?.title?.takeIf { it.isNotBlank() }
            ?: state.selectedVodItem?.name.orEmpty()
        val curSkipIntroSec = remember(vodSkipIntros, state.selectedVodItem, state.vodSourceVariants, curFilmTitle) {
            vm.skipIntroSecForCurrentVod(curFilmTitle)
        }
        val curSkipOutroSec = remember(vodSkipOutros, state.selectedVodItem, state.vodSourceVariants, curFilmTitle) {
            vm.skipOutroSecForCurrentVod(curFilmTitle)
        }
        BackHandler {
            if (showFullscreenSkipDialog) showFullscreenSkipDialog = false
            else vm.setPlayerFullscreen(false)
        }
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            GlassVideoPlayer(
                playback = fullscreenPlayback,
                engine = vm.playbackEngine,
                onToggleFullscreen = { vm.setPlayerFullscreen(false) },
                onCloseFullscreen = { vm.setPlayerFullscreen(false) },
                onPrev = when {
                    fullscreenPlayback.isLive -> ({ vm.switchChannelRelative(-1) })
                    vm.hasAdjacentEpisode(forward = false) -> ({ vm.playAdjacentEpisode(forward = false, fullscreen = true) })
                    else -> null
                },
                onNext = when {
                    fullscreenPlayback.isLive -> ({ vm.switchChannelRelative(1) })
                    vm.hasAdjacentEpisode(forward = true) -> ({ vm.playAdjacentEpisode(forward = true, fullscreen = true) })
                    else -> null
                },
                onSwitchRoute = { vm.cyclePlaybackRoute() },
                onSwitchSource = if (!fullscreenPlayback.isLive && state.vodSourceVariants.size > 1) ({ vm.cycleNextVodSource() }) else null,
                onSelectFastestSource = if (!fullscreenPlayback.isLive && state.vodSourceVariants.size > 1) ({ vm.selectFastestVodSource() }) else null,
                onCast = { vm.openCastDialog() },
                isCasting = castState.connectedDevice != null,
                isInPipMode = false,
                onEnterPip = onEnterPip,
                osdChannels = if (fullscreenPlayback.isLive) filteredChannels else emptyList(),
                osdGroups = if (fullscreenPlayback.isLive) state.channelGroups else emptyList(),
                currentChannelUrl = state.currentChannel?.url,
                onSelectChannel = if (fullscreenPlayback.isLive) ({ ch -> vm.playLiveChannel(ch, fullscreen = true) }) else null,
                onSelectChannelByNumber = if (fullscreenPlayback.isLive) ({ num -> vm.playLiveChannelByNumber(num) }) else null,
                osdEpisodes = if (!fullscreenPlayback.isLive) vodEpisodes else emptyList(),
                osdFilmTitle = if (!fullscreenPlayback.isLive) curFilmTitle else "",
                osdEpisodeDescending = state.episodeDescending,
                onToggleEpisodeDescending = if (!fullscreenPlayback.isLive) vm::toggleEpisodeDescending else null,
                currentEpisodeIndex = state.currentEpisodeIndex,
                onSelectEpisode = if (!fullscreenPlayback.isLive) ({ idx -> vm.playVodEpisode(idx, fullscreen = true) }) else null,
                osdPlayRoutes = if (!fullscreenPlayback.isLive) state.currentVodDetail?.routes.orEmpty() else emptyList(),
                selectedPlayRouteIndex = state.currentVodDetail?.selectedRouteIndex ?: 0,
                onSelectPlayRoute = if (!fullscreenPlayback.isLive) ({ idx -> vm.switchVodPlayRoute(idx) }) else null,
                osdVodVariants = if (!fullscreenPlayback.isLive) state.vodSourceVariants else emptyList(),
                currentVodVariantKey = curVarKey,
                vodSpeedOutcomes = state.vodSpeedOutcomes,
                vodSpeedTesting = state.vodSpeedTesting,
                vodSpeedProgress = state.vodSpeedProgress,
                onToggleVodSpeedProbe = if (!fullscreenPlayback.isLive && state.vodSourceVariants.size > 1) ({ vm.probeVodSources() }) else null,
                onSelectVodVariant = if (!fullscreenPlayback.isLive) ({ variant -> vm.switchVodSource(variant) }) else null,
                skipIntroSec = curSkipIntroSec,
                skipOutroSec = curSkipOutroSec,
                onOpenSkipConfig = if (!fullscreenPlayback.isLive) ({ showFullscreenSkipDialog = true }) else null,
                danmakuItems = if (!fullscreenPlayback.isLive) danmakuItems else emptyList(),
                danmakuEnabled = state.danmakuEnabled,
                danmakuLoading = if (!fullscreenPlayback.isLive) state.danmakuLoading else false,
                danmakuSourceLabel = if (!fullscreenPlayback.isLive) state.danmakuSourceLabel else null,
                onToggleDanmaku = if (!fullscreenPlayback.isLive) ({ vm.toggleDanmaku() }) else null,
                modifier = Modifier.fillMaxSize(),
            )
            GlassFloatingToastHost(
                vm = vm,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 18.dp, start = 20.dp, end = 20.dp),
            )
            if (showFullscreenSkipDialog && !fullscreenPlayback.isLive) {
                VodSkipIntroOutroDialog(
                    filmTitle = curFilmTitle,
                    currentIntroSec = curSkipIntroSec,
                    currentOutroSec = curSkipOutroSec,
                    currentPlaybackSec = (vm.playbackEngine.currentPositionMs() / 1000L).toInt(),
                    durationSec = (vm.playbackEngine.state.value.durationMs / 1000L).toInt(),
                    onSelectIntroSec = { vm.setCurrentVodSkipIntroSec(it) },
                    onSelectOutroSec = { vm.setCurrentVodSkipOutroSec(it) },
                    onDismiss = { showFullscreenSkipDialog = false },
                )
            }
            if (navState.showCastDialog) {
                CastDialog(vm = vm, onDismiss = { vm.closeCastDialog() })
            }
        }
        return
    }

    // 统一系统返回手势/返回键导航：严格遵循「从哪来回哪去」，首页防误触双击退出
    BackHandler(enabled = navState.currentTab == MainDestination.VOD && navState.hasSelectedVodItem) {
        vm.closeVodDetail()
    }
    BackHandler(
        enabled = (navState.hasTabBackStack || navState.currentTab != MainDestination.HOME) &&
            !(navState.currentTab == MainDestination.VOD && navState.hasSelectedVodItem),
    ) {
        vm.navigateBackTab()
    }
    BackHandler(
        enabled = navState.currentTab == MainDestination.HOME && !navState.hasTabBackStack,
    ) {
        val now = System.currentTimeMillis()
        if (now - lastExitBackMs <= 2_000L) {
            onExitApp()
        } else {
            lastExitBackMs = now
            vm.showToast("再按一次返回退出 LibreTV")
        }
    }

    val ambientPoster = navState.ambientCoverRaw?.let { vm.resolveImageUrl(it) }

    CinematicGlassCanvas(ambientImageUrl = ambientPoster) {
        if (metrics.isLandscapeOrWide) {
            val hidePhoneLandscapeDetailRail =
                metrics.isCompactHeight && !metrics.isTv && navState.currentTab == MainDestination.VOD && navState.hasSelectedVodItem
            val tvOverscanMod = if (metrics.isTv) Modifier.padding(horizontal = 14.dp, vertical = 8.dp) else Modifier
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .then(tvOverscanMod),
            ) {
                if (!hidePhoneLandscapeDetailRail) {
                    SlimGlassRail(
                        current = navState.currentTab,
                        onSelect = vm::selectTab,
                        isTv = metrics.isTv,
                        isCompactHeight = metrics.isCompactHeight,
                    )
                }
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    DestinationContent(
                        vm = vm,
                        tab = navState.currentTab,
                        metrics = metrics,
                        bottomPadding = PaddingValues(0.dp),
                        onEnterPip = onEnterPip,
                    )
                }
            }
        } else {
            val showPortraitDock = !(navState.currentTab == MainDestination.VOD && navState.hasSelectedVodItem)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                DestinationContent(
                    vm = vm,
                    tab = navState.currentTab,
                    metrics = metrics,
                    bottomPadding = PaddingValues(bottom = if (showPortraitDock) 82.dp else 0.dp),
                    onEnterPip = onEnterPip,
                )
                if (showPortraitDock) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        awaitPointerEvent(PointerEventPass.Final)
                                    }
                                }
                            }
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                    ) {
                        FloatingLiquidDock(
                            current = navState.currentTab,
                            onSelect = vm::selectTab,
                        )
                    }
                }
            }
        }

        GlassFloatingToastHost(
            vm = vm,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 12.dp, start = 20.dp, end = 20.dp),
        )

        if (navState.showCastDialog) {
            CastDialog(vm = vm, onDismiss = { vm.closeCastDialog() })
        }
    }
}

/** 独立收集 toastMessage 的轻量宿主：Toast 弹出/消失零触发外层页面重组 */
@Composable
private fun GlassFloatingToastHost(
    vm: MainViewModel,
    modifier: Modifier = Modifier,
) {
    val toastMsg by vm.toastMessage.collectAsState()
    var visibleToast by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(toastMsg) {
        if (!toastMsg.isNullOrBlank()) {
            visibleToast = toastMsg
            delay(2_400)
            visibleToast = null
            vm.clearToast()
        }
    }
    GlassFloatingToast(message = visibleToast, modifier = modifier)
}

/** 轻量悬浮深色磨砂胶囊 Toast（自适应文字宽度，绝不铺满全宽、不刺眼） */
@Composable
private fun GlassFloatingToast(
    message: String?,
    modifier: Modifier = Modifier,
) {
    val p = LocalGlassPalette.current
    val shape = RoundedCornerShape(999.dp)
    val bg = if (p.isDark) Color(0xE80F172A) else Color(0xF01E293B)

    AnimatedVisibility(
        visible = !message.isNullOrBlank(),
        enter = fadeIn() + slideInVertically(initialOffsetY = { -it / 2 }),
        exit = fadeOut() + slideOutVertically(targetOffsetY = { -it / 2 }),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 320.dp)
                .glassOuterShadow(shape = shape, blurRadius = 14.dp, offsetY = 4.dp, color = Color(0x88000000))
                .clip(shape)
                .background(bg)
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(p.accent),
            )
            Text(
                text = message.orEmpty(),
                color = Color(0xFFF8FAFC),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DestinationContent(
    vm: MainViewModel,
    tab: MainDestination,
    metrics: AdaptiveMetrics,
    bottomPadding: PaddingValues,
    onEnterPip: (() -> Unit)? = null,
) {
    when (tab) {
        MainDestination.HOME -> HomeScreen(vm = vm, metrics = metrics, bottomPadding = bottomPadding)
        MainDestination.IPTV -> IptvScreen(vm = vm, metrics = metrics, bottomPadding = bottomPadding, onEnterPip = onEnterPip)
        MainDestination.VOD -> VodScreen(vm = vm, metrics = metrics, bottomPadding = bottomPadding, onEnterPip = onEnterPip)
        MainDestination.SETTINGS -> SettingsScreen(vm = vm, metrics = metrics, bottomPadding = bottomPadding)
    }
}

private fun MainDestination.icon(): ImageVector = when (this) {
    MainDestination.HOME -> Icons.Rounded.AutoAwesome
    MainDestination.IPTV -> Icons.Rounded.LiveTv
    MainDestination.VOD -> Icons.Rounded.Movie
    MainDestination.SETTINGS -> Icons.Rounded.Settings
}

/** 横屏/平板/TV 极简悬浮玻璃侧栏（手机横屏仅 60dp 宽，不浪费宝贵横向空间） */
@Composable
private fun SlimGlassRail(
    current: MainDestination,
    onSelect: (MainDestination) -> Unit,
    isTv: Boolean,
    isCompactHeight: Boolean,
) {
    val p = LocalGlassPalette.current
    val railWidth = when {
        isTv -> 88.dp
        isCompactHeight -> 58.dp
        else -> 68.dp
    }

    LiquidGlassBox(
        modifier = Modifier
            .fillMaxHeight()
            .padding(start = 10.dp, top = 10.dp, bottom = 10.dp)
            .width(railWidth),
        shape = RoundedCornerShape(24.dp),
        strong = true,
        contentPadding = PaddingValues(vertical = if (isCompactHeight) 10.dp else 16.dp, horizontal = 6.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (isCompactHeight) 6.dp else 12.dp, Alignment.CenterVertically),
        ) {
            MainDestination.entries.forEach { dest ->
                val selected = dest == current
                val interactionSource = remember { MutableInteractionSource() }
                val isFocused by interactionSource.collectIsFocusedAsState()
                val selectedAndFocused = selected && isFocused
                val bg by animateColorAsState(
                    targetValue = when {
                        selectedAndFocused -> p.selectedFocusSurface
                        selected -> if (p.isDark) Color(0xFFF8FAFC) else p.accent
                        isFocused -> p.glassSurface
                        else -> Color.Transparent
                    },
                    label = "railItemBg",
                )
                val fg by animateColorAsState(
                    targetValue = when {
                        selectedAndFocused -> p.selectedFocusOnSurface
                        selected -> if (p.isDark) Color(0xFF07090F) else Color.White
                        else -> p.textSecondary
                    },
                    label = "railItemFg",
                )

                val itemShape = RoundedCornerShape(16.dp)
                val borderCol = if (selectedAndFocused) p.selectedFocusRing else p.focusRing
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(itemShape)
                        .background(bg)
                        .then(
                            if (isFocused) Modifier.border(BorderStroke(if (selectedAndFocused) 2.dp else 1.8.dp, borderCol), itemShape)
                            else Modifier
                        )
                        .clickable(interactionSource = interactionSource, indication = null) { onSelect(dest) }
                        .padding(vertical = if (isCompactHeight) 8.dp else 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(
                        dest.icon(),
                        contentDescription = dest.label,
                        tint = fg,
                        modifier = Modifier.size(if (isTv) 23.dp else 20.dp),
                    )
                    if (!isCompactHeight) {
                        Text(
                            text = dest.label,
                            color = fg,
                            fontSize = if (isTv) 12.sp else 10.5.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

/** 手机竖屏悬浮液态玻璃胶囊 Dock（iOS 26 / VisionOS 风格） */
@Composable
private fun FloatingLiquidDock(
    current: MainDestination,
    onSelect: (MainDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalGlassPalette.current
    val shape = RoundedCornerShape(999.dp)
    LiquidGlassBox(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        strong = true,
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MainDestination.entries.forEach { dest ->
                val selected = dest == current
                val bg by animateColorAsState(
                    targetValue = if (selected) (if (p.isDark) Color(0xFFF8FAFC) else p.accent) else Color.Transparent,
                    label = "dockBg",
                )
                val fg by animateColorAsState(
                    targetValue = if (selected) (if (p.isDark) Color(0xFF07090F) else Color.White) else p.textSecondary,
                    label = "dockFg",
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .background(bg)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onSelect(dest) }
                        .padding(horizontal = 6.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        dest.icon(),
                        contentDescription = dest.label,
                        tint = fg,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = dest.label,
                        color = fg,
                        fontSize = 11.5.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
