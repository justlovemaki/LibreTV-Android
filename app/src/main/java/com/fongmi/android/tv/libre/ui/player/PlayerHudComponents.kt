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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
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


/** 播放器 HUD 轻量图标按钮：默认无厚重圆框，聚焦或主按钮时才浮现柔光底色 */
@Composable
internal fun PlayerHudIconButton(
    size: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    prominent: Boolean = false,
    content: @Composable () -> Unit,
) {
    val palette = LocalGlassPalette.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val bg = when {
        focused -> palette.accent.copy(alpha = 0.32f)
        prominent -> Color(0x42FFFFFF)
        selected -> palette.accent.copy(alpha = 0.20f)
        else -> Color.Transparent
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(bg)
            .then(if (focused) Modifier.border(BorderStroke(1.6.dp, palette.focusRing), CircleShape) else Modifier)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/** 播放器全屏底栏极简文字操作项（如「倍速 / 选集 / 片源 / 频道」），去外框降噪且支持 TV 焦点 */
@Composable
internal fun PlayerHudTextButton(
    label: String,
    onClick: () -> Unit,
    selected: Boolean = false,
) {
    val palette = LocalGlassPalette.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = Modifier
            .height(32.dp)
            .clip(shape)
            .background(
                when {
                    focused -> palette.accent.copy(alpha = 0.32f)
                    selected -> palette.accent.copy(alpha = 0.20f)
                    else -> Color.Transparent
                }
            )
            .then(if (focused) Modifier.border(BorderStroke(1.5.dp, palette.focusRing), shape) else Modifier)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) palette.accent else Color.White,
            fontSize = 13.sp,
            fontWeight = if (selected || focused) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** 收口后的播放设置面板（倍速、画面比例、弹幕、片头尾、直连/代理、画中画） */
@Composable
internal fun PlayerMoreSettingsContent(
    isLive: Boolean,
    speedIndex: Int,
    resizeModeIndex: Int,
    danmakuEnabled: Boolean,
    danmakuCount: Int,
    skipIntroSec: Int,
    skipOutroSec: Int,
    routeBadge: String,
    onSelectSpeed: (Int) -> Unit,
    onSelectResize: (Int) -> Unit,
    onToggleDanmaku: (() -> Unit)?,
    onOpenSkipConfig: (() -> Unit)?,
    onSwitchRoute: (() -> Unit)?,
    onEnterPip: (() -> Unit)?,
    darkSurface: Boolean,
    firstItemFocusRequester: FocusRequester? = null,
) {
    val palette = LocalGlassPalette.current
    val titleColor = if (darkSurface) Color.White else palette.textPrimary
    val mutedColor = if (darkSurface) Color(0xFF94A3B8) else palette.textMuted

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!isLive) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("播放倍速", color = mutedColor, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PlaybackEngine.PLAYBACK_SPEEDS.forEachIndexed { idx, sp ->
                        val label = if (sp == 1.0f) "1x" else "${sp}x"
                        val isSel = idx == speedIndex
                        LiquidGlassBox(
                            modifier = Modifier
                                .weight(1f)
                                .height(32.dp)
                                .then(if (isSel && firstItemFocusRequester != null) Modifier.focusRequester(firstItemFocusRequester) else Modifier),
                            shape = RoundedCornerShape(10.dp),
                            selected = isSel,
                            subtle = !isSel,
                            onClick = { onSelectSpeed(idx) },
                            contentPadding = PaddingValues(0.dp),
                        ) {
                            Text(
                                text = label,
                                color = if (isSel) palette.accent else titleColor,
                                fontSize = 12.sp,
                                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("画面比例", color = mutedColor, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PlaybackEngine.RESIZE_MODES.forEachIndexed { idx, (_, label) ->
                    val isSel = idx == resizeModeIndex
                    LiquidGlassBox(
                        modifier = Modifier
                            .weight(1f)
                            .height(32.dp)
                            .then(if (isLive && isSel && firstItemFocusRequester != null) Modifier.focusRequester(firstItemFocusRequester) else Modifier),
                        shape = RoundedCornerShape(10.dp),
                        selected = isSel,
                        subtle = !isSel,
                        onClick = { onSelectResize(idx) },
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Text(
                            text = label,
                            color = if (isSel) palette.accent else titleColor,
                            fontSize = 12.sp,
                            fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }
                }
            }
        }

        val hasExtraActions = onToggleDanmaku != null || onOpenSkipConfig != null || onSwitchRoute != null || onEnterPip != null
        if (hasExtraActions) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("更多功能", color = mutedColor, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                if (onToggleDanmaku != null) {
                    val status = when {
                        !danmakuEnabled -> "已关闭"
                        danmakuCount > 0 -> "已开启 ($danmakuCount 条)"
                        else -> "已开启"
                    }
                    PlayerMoreActionRow(
                        icon = {
                            Icon(
                                if (danmakuEnabled) Icons.Rounded.Subtitles else Icons.Rounded.SubtitlesOff,
                                contentDescription = null,
                                tint = if (danmakuEnabled) palette.accent else mutedColor,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        title = "弹幕显示",
                        trailing = status,
                        active = danmakuEnabled,
                        titleColor = titleColor,
                        mutedColor = mutedColor,
                        onClick = onToggleDanmaku,
                    )
                }
                if (onOpenSkipConfig != null) {
                    val skipText = when {
                        skipIntroSec > 0 && skipOutroSec > 0 -> "头${skipIntroSec}s · 尾${skipOutroSec}s"
                        skipIntroSec > 0 -> "跳过片头 ${skipIntroSec}s"
                        skipOutroSec > 0 -> "跳过片尾 剩${skipOutroSec}s"
                        else -> "未开启"
                    }
                    PlayerMoreActionRow(
                        icon = {
                            Icon(
                                Icons.Rounded.FastForward,
                                contentDescription = null,
                                tint = if (skipIntroSec > 0 || skipOutroSec > 0) palette.accent else mutedColor,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        title = "跳过片头 / 片尾",
                        trailing = skipText,
                        active = skipIntroSec > 0 || skipOutroSec > 0,
                        titleColor = titleColor,
                        mutedColor = mutedColor,
                        onClick = onOpenSkipConfig,
                    )
                }
                if (onSwitchRoute != null) {
                    val isProxy = routeBadge.contains("代理") || routeBadge.contains("服务端")
                    PlayerMoreActionRow(
                        icon = {
                            Icon(
                                Icons.Rounded.SwapHoriz,
                                contentDescription = null,
                                tint = if (isProxy) palette.accent else mutedColor,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        title = "播放连接方式",
                        trailing = routeBadge.ifBlank { "切换" },
                        active = isProxy,
                        titleColor = titleColor,
                        mutedColor = mutedColor,
                        onClick = onSwitchRoute,
                    )
                }
                if (onEnterPip != null) {
                    PlayerMoreActionRow(
                        icon = {
                            Icon(
                                Icons.Rounded.PictureInPictureAlt,
                                contentDescription = null,
                                tint = mutedColor,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        title = "画中画小窗",
                        trailing = "开启",
                        active = false,
                        titleColor = titleColor,
                        mutedColor = mutedColor,
                        onClick = onEnterPip,
                    )
                }
            }
        }
    }
}

@Composable
internal fun PlayerMoreActionRow(
    icon: @Composable () -> Unit,
    title: String,
    trailing: String,
    active: Boolean,
    titleColor: Color,
    mutedColor: Color,
    onClick: () -> Unit,
) {
    val palette = LocalGlassPalette.current
    LiquidGlassBox(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(11.dp),
        selected = active,
        subtle = !active,
        onClick = onClick,
        focusScale = 1.01f,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                icon()
                Text(title, color = titleColor, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
            }
            Text(
                text = trailing,
                color = if (active) palette.accent else mutedColor,
                fontSize = 11.5.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/**
 * 独立叶子进度条组件（单画布同坐标系绘制：底轨 + 浅白缓冲进度 + 主色已播进度 + 精准圆点）：
 * - 彻底摒弃 Material3 Slider 与自绘轨道双层叠加带来的左右 inset 偏移，确保进度圆点与已播/缓冲条像素级对齐；
 * - 播放时缓冲条严格 >= 进度点，绝不会出现缓冲条落在进度点之前的视觉错位；
 * - 拖拽时独立锁定预览位置，不被 1Hz 播放心跳打断跳回。
 */
@Composable
internal fun VodProgressSliderRow(
    engine: PlaybackEngine,
    durationMs: Long,
    accentColor: Color,
) {
    val progress by engine.progress.collectAsState()
    val effectiveDur = (progress.durationMs.takeIf { it > 0L } ?: durationMs).coerceAtLeast(1L)
    val latestDur by rememberUpdatedState(effectiveDur)
    var isSeeking by remember { mutableStateOf(false) }
    var seekingPosMs by remember { mutableLongStateOf(0L) }
    var trackWidthPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val thumbEdgeInsetPx = with(density) { 8.dp.toPx() }

    val displayPos = (if (isSeeking) seekingPosMs else progress.currentPosMs).coerceIn(0L, effectiveDur)
    val playedFraction = (displayPos.toFloat() / effectiveDur.toFloat()).coerceIn(0f, 1f)
    val bufferedMs = if (isSeeking) {
        progress.bufferedPosMs.coerceIn(0L, effectiveDur)
    } else {
        progress.bufferedPosMs.coerceIn(displayPos, effectiveDur)
    }
    val bufferedFraction = (bufferedMs.toFloat() / effectiveDur.toFloat()).coerceIn(
        if (isSeeking) 0f else playedFraction,
        1f,
    )
    val bufferedAheadSec = ((bufferedMs - displayPos) / 1000L).coerceAtLeast(0L)

    fun xToPositionMs(x: Float): Long {
        val w = trackWidthPx.toFloat()
        val usable = (w - thumbEdgeInsetPx * 2f).coerceAtLeast(1f)
        val frac = ((x - thumbEdgeInsetPx) / usable).coerceIn(0f, 1f)
        return (frac * latestDur.toFloat()).toLong().coerceIn(0L, latestDur)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(formatPlayerTime(displayPos), color = Color.White, fontSize = 11.sp)
        Canvas(
            modifier = Modifier
                .weight(1f)
                .height(28.dp)
                .focusProperties { canFocus = false }
                .onSizeChanged { trackWidthPx = it.width }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val target = xToPositionMs(offset.x)
                        isSeeking = false
                        seekingPosMs = target
                        engine.seekTo(target)
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            isSeeking = true
                            seekingPosMs = xToPositionMs(offset.x)
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            seekingPosMs = xToPositionMs(change.position.x)
                        },
                        onDragEnd = {
                            val target = seekingPosMs.coerceIn(0L, latestDur)
                            isSeeking = false
                            engine.seekTo(target)
                        },
                        onDragCancel = {
                            isSeeking = false
                        },
                    )
                },
        ) {
            val inset = thumbEdgeInsetPx.coerceAtMost(size.width * 0.25f)
            val xStart = inset
            val xEnd = (size.width - inset).coerceAtLeast(xStart + 1f)
            val trackW = xEnd - xStart
            val cy = size.height * 0.5f
            val strokePx = 4.dp.toPx()

            val playedX = xStart + trackW * playedFraction
            val bufferedX = xStart + trackW * bufferedFraction

            // 1. 未加载底轨
            drawLine(
                color = Color(0x33FFFFFF),
                start = Offset(xStart, cy),
                end = Offset(xEnd, cy),
                strokeWidth = strokePx,
                cap = StrokeCap.Round,
            )
            // 2. 已缓冲进度条（与主进度点完全同坐标系，正常播放时 bufferedX 严格 >= playedX）
            if (bufferedX > xStart) {
                drawLine(
                    color = Color(0x8AFFFFFF),
                    start = Offset(xStart, cy),
                    end = Offset(bufferedX, cy),
                    strokeWidth = strokePx,
                    cap = StrokeCap.Round,
                )
            }
            // 3. 已播放进度条
            if (playedX > xStart) {
                drawLine(
                    color = accentColor,
                    start = Offset(xStart, cy),
                    end = Offset(playedX, cy),
                    strokeWidth = strokePx,
                    cap = StrokeCap.Round,
                )
            }
            // 4. 精准进度圆点（圆心严格落在 playedX，拖拽时轻微放大并带柔光环）
            val thumbCenter = Offset(playedX, cy)
            val thumbRadius = if (isSeeking) 7.5.dp.toPx() else 5.5.dp.toPx()
            if (isSeeking) {
                drawCircle(
                    color = accentColor.copy(alpha = 0.28f),
                    radius = thumbRadius + 4.dp.toPx(),
                    center = thumbCenter,
                )
            }
            drawCircle(
                color = accentColor,
                radius = thumbRadius,
                center = thumbCenter,
            )
            drawCircle(
                color = Color(0xE6FFFFFF),
                radius = thumbRadius,
                center = thumbCenter,
                style = Stroke(width = 1.4.dp.toPx()),
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (bufferedAheadSec >= 2L) {
                Text(
                    text = "+${bufferedAheadSec}s",
                    color = Color(0xCC93C5FD),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Text(formatPlayerTime(effectiveDur), color = Color(0xFFCBD5E1), fontSize = 11.sp)
        }
    }
}
