package com.fongmi.android.tv.libre.ui.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fongmi.android.tv.libre.ui.theme.LiquidGlassBox
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class DragMode { NONE, SEEK, BRIGHTNESS, VOLUME }

private data class GestureHudFeedback(
    val icon: ImageVector,
    val label: String,
    val nonce: Long = System.nanoTime(),
)

/**
 * 手机/平板手势交互与中央玻璃 HUD 反馈层（高内聚独立组件）：
 * - 单击：显隐控制条
 * - 双击：中间暂停/播放，点播模式下左侧后退 10s / 右侧快进 10s
 * - 水平拖动（点播）：拖动预览进度并松手精确跳转
 * - 左侧竖直拖动：调节窗口屏幕亮度
 * - 右侧竖直拖动：调节系统媒体音量
 */
@Composable
fun PlayerGestureOverlay(
    isLive: Boolean,
    isPlaying: Boolean,
    getCurrentPosMs: () -> Long,
    durationMs: Long,
    onSingleTap: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    val latestIsLive by rememberUpdatedState(isLive)
    val latestIsPlaying by rememberUpdatedState(isPlaying)
    val latestGetPos by rememberUpdatedState(getCurrentPosMs)
    val latestDur by rememberUpdatedState(durationMs)
    val latestSingleTap by rememberUpdatedState(onSingleTap)
    val latestTogglePlay by rememberUpdatedState(onTogglePlayPause)
    val latestSeekTo by rememberUpdatedState(onSeekTo)
    val latestSeekBy by rememberUpdatedState(onSeekBy)

    var hud by remember { mutableStateOf<GestureHudFeedback?>(null) }
    var isDragging by remember { mutableStateOf(false) }

    // 非拖动状态的短暂提示（如双击快进）自动消失
    LaunchedEffect(hud?.nonce, isDragging) {
        if (hud != null && !isDragging) {
            delay(900)
            hud = null
        }
    }

    var dragMode by remember { mutableStateOf(DragMode.NONE) }
    var startBrightness by remember { mutableFloatStateOf(0.5f) }
    var startVolume by remember { mutableFloatStateOf(0.5f) }
    var startSeekPos by remember { mutableLongStateOf(0L) }
    var previewSeekPos by remember { mutableLongStateOf(0L) }
    var accumDx by remember { mutableFloatStateOf(0f) }
    var accumDy by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { latestSingleTap() },
                    onDoubleTap = { offset ->
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        val ratio = offset.x / width
                        if (!latestIsLive && ratio < 0.30f) {
                            latestSeekBy(-10_000L)
                            hud = GestureHudFeedback(Icons.Rounded.FastRewind, "后退 10 秒")
                        } else if (!latestIsLive && ratio > 0.70f) {
                            latestSeekBy(10_000L)
                            hud = GestureHudFeedback(Icons.Rounded.FastForward, "快进 10 秒")
                        } else {
                            latestTogglePlay()
                            hud = GestureHudFeedback(
                                icon = if (latestIsPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                label = if (latestIsPlaying) "已暂停" else "继续播放",
                            )
                        }
                    },
                )
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { startOffset ->
                        isDragging = true
                        dragMode = DragMode.NONE
                        accumDx = 0f
                        accumDy = 0f
                        val curPos = latestGetPos()
                        startSeekPos = curPos
                        previewSeekPos = curPos

                        val curBright = activity?.window?.attributes?.screenBrightness ?: -1f
                        startBrightness = if (curBright in 0f..1f) curBright else 0.5f

                        val maxVol = (audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15).coerceAtLeast(1)
                        val curVol = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: (maxVol / 2)
                        startVolume = curVol.toFloat() / maxVol.toFloat()
                    },
                    onDrag = { change, dragAmount ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        accumDx += dragAmount.x
                        accumDy += dragAmount.y

                        if (dragMode == DragMode.NONE) {
                            if (abs(accumDx) > 18f || abs(accumDy) > 18f) {
                                dragMode = if (abs(accumDx) > abs(accumDy)) {
                                    if (!latestIsLive && latestDur > 0L) DragMode.SEEK else DragMode.NONE
                                } else {
                                    if (change.position.x < w * 0.5f) DragMode.BRIGHTNESS else DragMode.VOLUME
                                }
                            }
                        }

                        when (dragMode) {
                            DragMode.SEEK -> {
                                // 横滑全宽对应 ±90 秒，体验细腻不飘
                                val deltaMs = ((accumDx / w) * 90_000f).toLong()
                                previewSeekPos = (startSeekPos + deltaMs).coerceIn(0L, latestDur.coerceAtLeast(1L))
                                val sign = if (deltaMs >= 0) "+" else "-"
                                val absSec = abs(deltaMs) / 1000L
                                hud = GestureHudFeedback(
                                    icon = if (deltaMs >= 0) Icons.Rounded.FastForward else Icons.Rounded.FastRewind,
                                    label = "${formatPlayerTime(previewSeekPos)} (${sign}${absSec}s)",
                                )
                            }
                            DragMode.BRIGHTNESS -> {
                                val next = (startBrightness - accumDy / (h * 0.75f)).coerceIn(0.03f, 1.0f)
                                activity?.window?.let { win ->
                                    val lp = win.attributes
                                    lp.screenBrightness = next
                                    win.attributes = lp
                                }
                                hud = GestureHudFeedback(
                                    icon = Icons.Rounded.Brightness6,
                                    label = "亮度 ${(next * 100).roundToInt()}%",
                                )
                            }
                            DragMode.VOLUME -> {
                                val next = (startVolume - accumDy / (h * 0.75f)).coerceIn(0f, 1f)
                                audioManager?.let { am ->
                                    val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                    val targetVol = (next * maxVol).roundToInt().coerceIn(0, maxVol)
                                    am.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                                }
                                hud = GestureHudFeedback(
                                    icon = Icons.AutoMirrored.Rounded.VolumeUp,
                                    label = "音量 ${(next * 100).roundToInt()}%",
                                )
                            }
                            DragMode.NONE -> Unit
                        }
                    },
                    onDragEnd = {
                        if (dragMode == DragMode.SEEK) {
                            latestSeekTo(previewSeekPos)
                        }
                        dragMode = DragMode.NONE
                        isDragging = false
                    },
                    onDragCancel = {
                        dragMode = DragMode.NONE
                        isDragging = false
                    },
                )
            },
    ) {
        AnimatedVisibility(
            visible = hud != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center),
        ) {
            hud?.let { item ->
                LiquidGlassBox(
                    shape = RoundedCornerShape(16.dp),
                    strong = true,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(item.icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                        Text(item.label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

internal fun formatPlayerTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
