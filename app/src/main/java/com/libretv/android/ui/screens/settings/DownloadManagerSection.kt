package com.libretv.android.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.libretv.android.data.model.DownloadStatus
import com.libretv.android.data.model.DownloadTask
import com.libretv.android.data.model.EpisodeItem
import com.libretv.android.ui.theme.GlassIconButton
import com.libretv.android.ui.theme.GlassModalDialog
import com.libretv.android.ui.theme.GlassPillTab
import com.libretv.android.ui.theme.GlassSegmentedControl
import com.libretv.android.ui.theme.LiquidButton
import com.libretv.android.ui.theme.LiquidGlassBox
import com.libretv.android.ui.theme.LocalGlassPalette
import com.libretv.android.viewmodel.MainViewModel

@Composable
internal fun DownloadManagerSection(vm: MainViewModel) {
    val tasks by vm.downloadTasks.collectAsState()
    val p = LocalGlassPalette.current
    var filter by remember { mutableStateOf("all") } // "all" | "active" | "done"

    val activeCount = tasks.count { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED }
    val doneCount = tasks.count { it.status == DownloadStatus.COMPLETED }
    val totalBytes = tasks.sumOf { it.downloadedBytes }

    val shown = remember(tasks, filter) {
        when (filter) {
            "active" -> tasks.filter { it.status != DownloadStatus.COMPLETED }
            "done" -> tasks.filter { it.status == DownloadStatus.COMPLETED }
            else -> tasks
        }
    }

    val filterOptions = remember(tasks.size, doneCount) {
        listOf(
            "all" to "全部 (${tasks.size})",
            "active" to "进行中 (${tasks.size - doneCount})",
            "done" to "已完成 ($doneCount)",
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 第一行：左标题与容量统计，右紧凑图标操作（永不折行挤压）
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("下载管理", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = "已缓存 ${formatBytes(totalBytes)} · $doneCount 完成 · $activeCount 进行中",
                    color = p.textMuted,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (activeCount > 0) {
                GlassIconButton(size = 36.dp, subtle = true, onClick = { vm.pauseAllDownloads() }) {
                    Icon(Icons.Rounded.Pause, contentDescription = "全部暂停", tint = p.textPrimary, modifier = Modifier.size(17.dp))
                }
            }
            if (doneCount > 0) {
                GlassIconButton(size = 36.dp, subtle = true, onClick = { vm.clearCompletedDownloads() }) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = "清空已完成", tint = p.danger, modifier = Modifier.size(17.dp))
                }
            }
        }

        // 第二行：全宽三等分玻璃分段器（对称整齐，任意屏宽下文案完整清晰）
        GlassSegmentedControl(
            options = filterOptions,
            selectedKey = filter,
            onSelect = { filter = it },
            modifier = Modifier.fillMaxWidth(),
            fillWidth = true,
        )

        HorizontalDivider(thickness = 0.5.dp, color = p.hairline)

        if (shown.isEmpty()) {
            LiquidGlassBox(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                subtle = true,
                contentPadding = PaddingValues(18.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Rounded.DownloadDone, contentDescription = null, tint = p.textMuted, modifier = Modifier.size(30.dp))
                    Text("暂无离线缓存任务", color = p.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "在点播详情页点击「缓存」或「批量缓存」，支持 HLS (.m3u8) 与 MP4 离线下载并在断网时本地流畅播放。",
                        color = p.textMuted,
                        fontSize = 11.5.sp,
                    )
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                shown.forEach { task ->
                    DownloadTaskCard(
                        task = task,
                        coverUrl = vm.resolveImageUrl(task.cover),
                        onPlay = { vm.playDownloadedTask(task) },
                        onPause = { vm.pauseDownload(task.id) },
                        onResume = { vm.resumeDownload(task.id) },
                        onDelete = { vm.deleteDownload(task.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadTaskCard(
    task: DownloadTask,
    coverUrl: String,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onDelete: () -> Unit,
) {
    val p = LocalGlassPalette.current
    val leftStatusText = when (task.status) {
        DownloadStatus.QUEUED -> "等待队列中..."
        DownloadStatus.DOWNLOADING -> buildString {
            val pct = (task.progress * 100).toInt().coerceIn(0, 100)
            append("下载中 $pct%")
            if (task.isHls && task.totalSegments > 0) {
                append(" · ${task.completedSegments}/${task.totalSegments}片")
            }
            if (task.downloadedBytes > 0L) {
                append(" · ${formatBytes(task.downloadedBytes)}")
            }
        }
        DownloadStatus.PAUSED -> "已暂停 ${(task.progress * 100).toInt()}% · ${formatBytes(task.downloadedBytes)}"
        DownloadStatus.COMPLETED -> "已离线缓存"
        DownloadStatus.FAILED -> "失败：${task.errorMessage ?: "网络中断"}"
    }
    val rightMetricText = when (task.status) {
        DownloadStatus.DOWNLOADING -> if (task.speedBytesPerSec > 0L) "${formatBytes(task.speedBytesPerSec)}/s" else "连接中..."
        DownloadStatus.COMPLETED -> formatBytes(task.downloadedBytes)
        else -> ""
    }
    val statusColor = when (task.status) {
        DownloadStatus.COMPLETED -> p.success
        DownloadStatus.FAILED -> p.danger
        DownloadStatus.DOWNLOADING -> p.accent
        else -> p.textMuted
    }

    LiquidGlassBox(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        subtle = true,
        contentPadding = PaddingValues(11.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 44.dp, height = 56.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0x18FFFFFF)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (coverUrl.isNotBlank()) {
                        AsyncImage(
                            model = coverUrl,
                            contentDescription = task.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(width = 44.dp, height = 56.dp),
                        )
                    } else {
                        Icon(Icons.Rounded.Movie, contentDescription = null, tint = p.textMuted, modifier = Modifier.size(20.dp))
                    }
                }

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = task.title,
                        color = p.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = listOf(
                            task.episodeName,
                            task.sourceName.takeIf { it.isNotBlank() },
                            if (task.isHls) "HLS" else null,
                        ).filterNotNull().joinToString(" · "),
                        color = p.textSecondary,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // 平级独立圆形图标按钮（统一 34dp 对齐，给左侧片名留足空间）
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    when (task.status) {
                        DownloadStatus.COMPLETED -> {
                            GlassIconButton(size = 34.dp, selected = true, onClick = onPlay) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = "离线播放", tint = p.accent, modifier = Modifier.size(18.dp))
                            }
                        }
                        DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> {
                            GlassIconButton(size = 34.dp, subtle = true, onClick = onPause) {
                                Icon(Icons.Rounded.Pause, contentDescription = "暂停", tint = p.textPrimary, modifier = Modifier.size(16.dp))
                            }
                        }
                        DownloadStatus.PAUSED -> {
                            GlassIconButton(size = 34.dp, selected = true, onClick = onResume) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = "继续", tint = p.accent, modifier = Modifier.size(17.dp))
                            }
                        }
                        DownloadStatus.FAILED -> {
                            GlassIconButton(size = 34.dp, selected = true, onClick = onResume) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "重试", tint = p.warning, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                    GlassIconButton(size = 34.dp, subtle = true, onClick = onDelete) {
                        Icon(Icons.Rounded.Delete, contentDescription = "删除", tint = p.danger, modifier = Modifier.size(16.dp))
                    }
                }
            }

            // 独立整宽进度条 + 状态/速度底栏：彻底告别窄屏速度被裁切！
            if (task.status != DownloadStatus.COMPLETED) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0x22FFFFFF)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(task.progress.coerceIn(0.02f, 1f))
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (task.status == DownloadStatus.FAILED) p.danger else p.accent),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = leftStatusText,
                    color = statusColor,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
                if (rightMetricText.isNotEmpty()) {
                    Text(
                        text = rightMetricText,
                        color = if (task.status == DownloadStatus.DOWNLOADING) p.accent else p.success,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

/** 离线缓存选择弹窗（支持默认选中当前集、多集批量缓存与一键跳转下载管理） */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BatchDownloadDialog(
    filmTitle: String,
    episodes: List<EpisodeItem>,
    currentEpisodeIndex: Int = -1,
    existingUrls: Set<String>,
    onOpenDownloads: () -> Unit,
    onConfirm: (List<Int>) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalGlassPalette.current
    var selectedIndices by remember(episodes, currentEpisodeIndex) {
        val init = if (currentEpisodeIndex in episodes.indices && !existingUrls.contains(episodes[currentEpisodeIndex].url)) {
            setOf(currentEpisodeIndex)
        } else emptySet()
        mutableStateOf(init)
    }

    GlassModalDialog(
        title = "离线缓存 · $filmTitle",
        onDismiss = onDismiss,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "已选 ${selectedIndices.size} / ${episodes.size} 集",
                color = p.textSecondary,
                fontSize = 12.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LiquidButton(compact = true, onClick = {
                    selectedIndices = episodes.indices.filterNot { existingUrls.contains(episodes[it].url) }.toSet()
                }) {
                    Text("全选未缓存", fontSize = 11.5.sp, maxLines = 1, softWrap = false)
                }
                LiquidButton(compact = true, onClick = { selectedIndices = emptySet() }) {
                    Text("清空", fontSize = 11.5.sp, maxLines = 1, softWrap = false)
                }
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            episodes.forEachIndexed { idx, ep ->
                val alreadyIn = existingUrls.contains(ep.url)
                val checked = selectedIndices.contains(idx)
                val label = (ep.name ?: "第${idx + 1}集") + if (alreadyIn) " ✓" else ""
                GlassPillTab(
                    label = label,
                    selected = checked || alreadyIn,
                    onClick = {
                        if (!alreadyIn) {
                            selectedIndices = if (checked) selectedIndices - idx else selectedIndices + idx
                        }
                    },
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LiquidButton(
                compact = true,
                height = 38.dp,
                horizontalPadding = 12.dp,
                onClick = {
                    onDismiss()
                    onOpenDownloads()
                },
            ) {
                Text("下载管理", fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
            }
            LiquidButton(
                primary = true,
                compact = true,
                height = 38.dp,
                horizontalPadding = 12.dp,
                enabled = selectedIndices.isNotEmpty(),
                onClick = {
                    onConfirm(selectedIndices.sorted())
                    onDismiss()
                },
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                Text("开始缓存 (${selectedIndices.size}集)", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    val b = bytes.coerceAtLeast(0L)
    return when {
        b >= 1024L * 1024L * 1024L -> String.format("%.2f GB", b / (1024.0 * 1024.0 * 1024.0))
        b >= 1024L * 1024L -> String.format("%.1f MB", b / (1024.0 * 1024.0))
        b >= 1024L -> String.format("%.0f KB", b / 1024.0)
        else -> "$b B"
    }
}
