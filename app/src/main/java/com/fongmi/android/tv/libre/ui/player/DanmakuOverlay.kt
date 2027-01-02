package com.fongmi.android.tv.libre.ui.player

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fongmi.android.tv.libre.player.DanmakuItem
import com.fongmi.android.tv.libre.player.PlaybackEngine

private class ActiveDanmaku(
    val item: DanmakuItem,
    val lane: Int,
    val startPosMs: Long,
    val durationMs: Long,
    val textWidth: Float,
)

/**
 * 轻量级 60fps 原生 Canvas 弹幕渲染层：
 * - 仅占画面上半区域（45% 高度，绝不遮挡底部字幕），支持滚动与顶部固定两种弹幕；
 * - 仅在播放中且开启弹幕时驱动帧动画，暂停/关闭零 CPU 占用；
 * - 跟随播放进度、拖拽 Seek 与倍速平滑同步。
 */
@Composable
fun DanmakuOverlay(
    items: List<DanmakuItem>,
    engine: PlaybackEngine,
    visible: Boolean,
    isFullscreen: Boolean,
    sessionKey: String = "",
    modifier: Modifier = Modifier,
) {
    if (!visible || items.isEmpty()) return

    val playerState by engine.state.collectAsState()
    val progress by engine.progress.collectAsState()
    val density = LocalDensity.current

    val fontSizePx = with(density) { (if (isFullscreen) 17.sp else 12.5.sp).toPx() }
    val lineHeightPx = with(density) { (if (isFullscreen) 24.dp else 18.dp).toPx() }
    val topMarginPx = with(density) { (if (isFullscreen) 14.dp else 8.dp).toPx() }
    val maxLanes = if (isFullscreen) 8 else 5

    val fillPaint = remember(fontSizePx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = fontSizePx
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            style = Paint.Style.FILL
            alpha = 225
        }
    }
    val strokePaint = remember(fontSizePx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = fontSizePx
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            style = Paint.Style.STROKE
            strokeWidth = (fontSizePx * 0.14f).coerceIn(2f, 4.5f)
            color = android.graphics.Color.argb(190, 0, 0, 0)
        }
    }

    val activeScroll = remember(sessionKey) { ArrayList<ActiveDanmaku>(64) }
    val activeTop = remember(sessionKey) { ArrayList<ActiveDanmaku>(16) }
    var nextIndex by remember(sessionKey) { mutableLongStateOf(0L) }
    var lastSyncPosMs by remember(sessionKey) { mutableLongStateOf(-1L) }
    var currentPlayMs by remember(sessionKey) { mutableLongStateOf(progress.currentPosMs) }
    var frameTick by remember { mutableLongStateOf(0L) }

    val speed = PlaybackEngine.PLAYBACK_SPEEDS.getOrElse(playerState.speedIndex) { 1f }

    // 同一集后台渐进补全更多弹幕时，仅重算二分指针，绝不清空屏幕上正在飞行的弹幕（零闪烁、不重复发射）
    LaunchedEffect(items, sessionKey) {
        val targetMs = if (lastSyncPosMs < 0L) {
            (progress.currentPosMs - 300L).coerceAtLeast(0L)
        } else {
            currentPlayMs + 1L
        }
        nextIndex = findFirstIndexAtOrAfter(items, targetMs).toLong()
        frameTick = System.nanoTime()
    }

    // 响应进度跳变（Seek / 换集）：重新二分定位弹幕指针并清空旧屏幕残影
    LaunchedEffect(progress.currentPosMs, sessionKey) {
        val reported = progress.currentPosMs
        if (lastSyncPosMs < 0L || kotlin.math.abs(reported - currentPlayMs) > 1_800L) {
            activeScroll.clear()
            activeTop.clear()
            currentPlayMs = reported
            nextIndex = findFirstIndexAtOrAfter(items, (reported - 300L).coerceAtLeast(0L)).toLong()
        } else {
            // 微小偏差平滑对齐
            currentPlayMs = reported
        }
        lastSyncPosMs = reported
    }

    // 仅在播放中驱动帧循环，暂停时自动挂起零耗电
    LaunchedEffect(visible, playerState.isPlaying, speed, sessionKey) {
        if (!visible || !playerState.isPlaying) return@LaunchedEffect
        var lastFrameNs = 0L
        while (true) {
            withFrameNanos { nowNs ->
                if (lastFrameNs != 0L) {
                    val dtMs = ((nowNs - lastFrameNs) / 1_000_000L).coerceIn(0L, 100L)
                    currentPlayMs += (dtMs * speed).toLong()
                    frameTick = nowNs
                }
                lastFrameNs = nowNs
            }
        }
    }

    Canvas(modifier = modifier) {
        // 读取 frameTick 确保每帧重绘
        @Suppress("UNUSED_VARIABLE")
        val tick = frameTick
        val width = size.width
        val height = size.height
        if (width <= 0f || height <= 0f) return@Canvas

        val allowedLanes = ((height * 0.48f - topMarginPx) / lineHeightPx).toInt().coerceIn(2, maxLanes)
        val scrollDurationMs = if (isFullscreen) 7_800L else 6_200L
        val topDurationMs = 4_000L
        val nowMs = currentPlayMs

        // 1. 清理已播完弹幕
        val scrollIt = activeScroll.iterator()
        while (scrollIt.hasNext()) {
            val d = scrollIt.next()
            if (nowMs < d.startPosMs - 500L || nowMs > d.startPosMs + d.durationMs) {
                scrollIt.remove()
            }
        }
        val topIt = activeTop.iterator()
        while (topIt.hasNext()) {
            val d = topIt.next()
            if (nowMs < d.startPosMs - 500L || nowMs > d.startPosMs + d.durationMs) {
                topIt.remove()
            }
        }

        // 2. 发射到达当前时间点的新弹幕
        var idx = nextIndex.toInt()
        var spawnedThisFrame = 0
        while (idx < items.size && items[idx].timeMs <= nowMs && spawnedThisFrame < 8) {
            val item = items[idx]
            idx++
            // 超过 1.2s 的过期弹幕直接跳过，避免 Seek 后一瞬间堆满屏幕
            if (nowMs - item.timeMs > 1_200L) continue
            val tw = fillPaint.measureText(item.text)
            if (item.mode == 5) {
                val used = activeTop.map { it.lane }.toSet()
                val freeLane = (0 until minOf(allowedLanes, 4)).firstOrNull { it !in used }
                if (freeLane != null) {
                    activeTop.add(ActiveDanmaku(item, freeLane, item.timeMs, topDurationMs, tw))
                    spawnedThisFrame++
                }
            } else {
                val freeLane = findFreeScrollLane(activeScroll, allowedLanes, width, nowMs, tw, scrollDurationMs)
                if (freeLane >= 0) {
                    activeScroll.add(ActiveDanmaku(item, freeLane, item.timeMs, scrollDurationMs, tw))
                    spawnedThisFrame++
                }
            }
        }
        nextIndex = idx.toLong()

        // 3. 绘制到原生 Canvas
        drawIntoCanvas { canvas ->
            val nc = canvas.nativeCanvas
            for (d in activeScroll) {
                val frac = ((nowMs - d.startPosMs).toFloat() / d.durationMs.toFloat()).coerceIn(0f, 1f)
                val x = width - (width + d.textWidth) * frac
                val y = topMarginPx + (d.lane + 1) * lineHeightPx
                fillPaint.color = (0xE0 shl 24) or (d.item.color and 0xFFFFFF)
                nc.drawText(d.item.text, x, y, strokePaint)
                nc.drawText(d.item.text, x, y, fillPaint)
            }
            for (d in activeTop) {
                val x = ((width - d.textWidth) * 0.5f).coerceAtLeast(8f)
                val y = topMarginPx + (d.lane + 1) * lineHeightPx
                fillPaint.color = (0xE8 shl 24) or (d.item.color and 0xFFFFFF)
                nc.drawText(d.item.text, x, y, strokePaint)
                nc.drawText(d.item.text, x, y, fillPaint)
            }
        }
    }
}

private fun findFirstIndexAtOrAfter(items: List<DanmakuItem>, targetMs: Long): Int {
    var lo = 0
    var hi = items.size
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (items[mid].timeMs < targetMs) lo = mid + 1 else hi = mid
    }
    return lo
}

private fun findFreeScrollLane(
    active: List<ActiveDanmaku>,
    laneCount: Int,
    canvasWidth: Float,
    nowMs: Long,
    newWidth: Float,
    newDurationMs: Long,
): Int {
    val gapPx = 28f
    for (lane in 0 until laneCount) {
        var blocked = false
        for (d in active) {
            if (d.lane != lane) continue
            val elapsed = (nowMs - d.startPosMs).coerceAtLeast(0L)
            val frac = elapsed.toFloat() / d.durationMs.toFloat()
            val tailX = canvasWidth - (canvasWidth + d.textWidth) * frac + d.textWidth
            if (tailX + gapPx > canvasWidth) {
                blocked = true
                break
            }
            // 防止新弹幕速度更快在途中追尾
            val remainMs = (d.durationMs - elapsed).coerceAtLeast(1L)
            val newTravel = (canvasWidth + newWidth) * (remainMs.toFloat() / newDurationMs.toFloat())
            if (canvasWidth - newTravel < gapPx) {
                blocked = true
                break
            }
        }
        if (!blocked) return lane
    }
    return -1
}
