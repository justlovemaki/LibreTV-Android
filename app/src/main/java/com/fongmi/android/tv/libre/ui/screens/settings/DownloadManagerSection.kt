package com.fongmi.android.tv.libre.ui.screens.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.fongmi.android.tv.libre.data.model.DownloadStatus
import com.fongmi.android.tv.libre.data.model.DownloadTask
import com.fongmi.android.tv.libre.data.model.EpisodeItem
import com.fongmi.android.tv.libre.domain.EpisodeLabelFormatter
import com.fongmi.android.tv.libre.ui.theme.GlassIconButton
import com.fongmi.android.tv.libre.ui.theme.GlassModalDialog
import com.fongmi.android.tv.libre.ui.theme.GlassSegmentedControl
import com.fongmi.android.tv.libre.ui.theme.LiquidButton
import com.fongmi.android.tv.libre.ui.theme.LiquidGlassBox
import com.fongmi.android.tv.libre.ui.theme.LocalGlassPalette
import com.fongmi.android.tv.libre.viewmodel.MainViewModel

/** 虚拟化下载管理列表项：直接接入外层 LazyColumn 按需回收，数十上百个离线任务同样丝滑滚动 */
internal fun LazyListScope.downloadManagerItems(
    vm: MainViewModel,
    tasks: List<DownloadTask>,
    shown: List<DownloadTask>,
    filter: String,
    onFilterChange: (String) -> Unit,
) {
    item(key = "dl_header") {
        val p = LocalGlassPalette.current
        val activeCount = remember(tasks) {
            tasks.count { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED }
        }
        val doneCount = remember(tasks) {
            tasks.count { it.status == DownloadStatus.COMPLETED }
        }
        val totalBytes = remember(tasks) {
            tasks.sumOf { it.downloadedBytes }
        }
        val filterOptions = remember(tasks.size, doneCount) {
            listOf(
                "all" to "全部 (${tasks.size})",
                "active" to "进行中 (${tasks.size - doneCount})",
                "done" to "已完成 ($doneCount)",
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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

            GlassSegmentedControl(
                options = filterOptions,
                selectedKey = filter,
                onSelect = onFilterChange,
                modifier = Modifier.fillMaxWidth(),
                fillWidth = true,
            )

            HorizontalDivider(thickness = 0.5.dp, color = p.hairline)
        }
    }

    if (shown.isEmpty()) {
        item(key = "dl_empty") {
            val p = LocalGlassPalette.current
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
        }
    } else {
        items(shown, key = { "dl_${it.id}" }, contentType = { "download_task_card" }) { task ->
            val coverUrl = remember(task.cover) { vm.resolveImageUrl(task.cover) }
            DownloadTaskCard(
                task = task,
                coverUrl = coverUrl,
                onPlay = { vm.playDownloadedTask(task) },
                onPause = { vm.pauseDownload(task.id) },
                onResume = { vm.resumeDownload(task.id) },
                onDelete = { vm.deleteDownload(task.id) },
            )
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
    val context = LocalContext.current
    val coverRequest = remember(context, coverUrl) {
        if (coverUrl.isBlank()) null
        else ImageRequest.Builder(context)
            .data(coverUrl)
            .size(132, 168)
            .precision(Precision.INEXACT)
            .crossfade(false)
            .build()
    }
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
                    if (coverRequest != null) {
                        AsyncImage(
                            model = coverRequest,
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
                    val displayEp = remember(task.episodeName, task.title) {
                        if (task.episodeName.isBlank()) ""
                        else EpisodeLabelFormatter.formatSingle(task.episodeName, 0, task.title)
                    }
                    Text(
                        text = listOf(
                            displayEp,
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
                            RowIconAction(size = 34.dp, selected = true, onClick = onPlay) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = "离线播放", tint = p.accent, modifier = Modifier.size(18.dp))
                            }
                        }
                        DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> {
                            RowIconAction(size = 34.dp, onClick = onPause) {
                                Icon(Icons.Rounded.Pause, contentDescription = "暂停", tint = p.textPrimary, modifier = Modifier.size(16.dp))
                            }
                        }
                        DownloadStatus.PAUSED -> {
                            RowIconAction(size = 34.dp, selected = true, onClick = onResume) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = "继续", tint = p.accent, modifier = Modifier.size(17.dp))
                            }
                        }
                        DownloadStatus.FAILED -> {
                            RowIconAction(size = 34.dp, selected = true, onClick = onResume) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "重试", tint = p.warning, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                    RowIconAction(size = 34.dp, onClick = onDelete) {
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

/** 离线缓存选择弹窗：严格同步详情页正序/倒序与当前播放集、等宽 4 列网格、固定顶/底操作栏永不遮挡 */
@Composable
fun BatchDownloadDialog(
    filmTitle: String,
    episodes: List<EpisodeItem>,
    currentEpisodeIndex: Int = -1,
    descending: Boolean = false,
    existingUrls: Set<String>,
    onOpenDownloads: () -> Unit,
    onConfirm: (List<Int>) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalGlassPalette.current
    val cfg = LocalConfiguration.current
    val isLandscape = cfg.screenWidthDp > cfg.screenHeightDp
    val orderedEpisodes = remember(episodes, descending) {
        val indexed = episodes.mapIndexed { idx, ep -> idx to ep }
        if (descending) indexed.reversed() else indexed
    }
    val shortLabels = remember(episodes, filmTitle) {
        EpisodeLabelFormatter.formatLabels(episodes, filmTitle)
    }
    var selectedIndices by remember(episodes, currentEpisodeIndex) {
        val init = if (currentEpisodeIndex in episodes.indices && !existingUrls.contains(episodes[currentEpisodeIndex].url)) {
            setOf(currentEpisodeIndex)
        } else emptySet()
        mutableStateOf(init)
    }
    val gridState = rememberLazyGridState()
    LaunchedEffect(orderedEpisodes, currentEpisodeIndex) {
        val pos = orderedEpisodes.indexOfFirst { it.first == currentEpisodeIndex }
        if (pos > 0) {
            runCatching { gridState.scrollToItem((pos - 4).coerceAtLeast(0)) }
        }
    }

    GlassModalDialog(
        title = "离线缓存 · $filmTitle",
        onDismiss = onDismiss,
        scrollable = false,
    ) {
        // 顶部固定统计与批量选择栏
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "已选 ${selectedIndices.size} / ${episodes.size} 集 · ${if (descending) "倒序" else "正序"}",
                color = p.textSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            LiquidButton(
                compact = true,
                height = 32.dp,
                horizontalPadding = 10.dp,
                onClick = {
                    selectedIndices = episodes.indices.filterNot { existingUrls.contains(episodes[it].url) }.toSet()
                },
            ) {
                Text("全选未缓存", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
            }
            LiquidButton(
                compact = true,
                height = 32.dp,
                horizontalPadding = 10.dp,
                onClick = { selectedIndices = emptySet() },
            ) {
                Text("清空", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
            }
        }

        // 中部限高独立滚动等宽网格：与详情页 4 列整齐卡片视觉一致，右缘绝不留空
        LazyVerticalGrid(
            state = gridState,
            columns = if (isLandscape) GridCells.Adaptive(minSize = 80.dp) else GridCells.Fixed(4),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 96.dp, max = if (isLandscape) 190.dp else 330.dp),
            contentPadding = PaddingValues(vertical = 4.dp, horizontal = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(orderedEpisodes, key = { (origIdx, _) -> "dl_ep_$origIdx" }) { (origIdx, ep) ->
                val alreadyIn = existingUrls.contains(ep.url)
                val checked = selectedIndices.contains(origIdx)
                val isPlayingEp = origIdx == currentEpisodeIndex
                val shortName = shortLabels.getOrElse(origIdx) { ep.name?.takeIf { it.isNotBlank() } ?: "第${origIdx + 1}集" }
                val label = if (alreadyIn) "$shortName ✓" else shortName

                if (alreadyIn) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(38.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(p.success.copy(alpha = 0.16f))
                            .padding(horizontal = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = p.success,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    val interaction = remember { MutableInteractionSource() }
                    val isFocused by interaction.collectIsFocusedAsState()
                    val checkedAndFocused = checked && isFocused
                    val tileShape = RoundedCornerShape(11.dp)
                    val tileBg = when {
                        checkedAndFocused -> p.selectedFocusSurface
                        checked -> p.accent
                        else -> p.glassSurface
                    }
                    val tileFg = when {
                        checkedAndFocused -> p.selectedFocusOnSurface
                        checked -> p.onAccent
                        isPlayingEp -> p.accent
                        else -> p.textPrimary
                    }
                    val tileBorder = if (checkedAndFocused) p.selectedFocusRing else p.focusRing
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(38.dp)
                            .clip(tileShape)
                            .background(tileBg)
                            .then(
                                if (isFocused) Modifier.border(BorderStroke(if (checkedAndFocused) 2.dp else 1.8.dp, tileBorder), tileShape)
                                else Modifier
                            )
                            .clickable(interactionSource = interaction, indication = null) {
                                selectedIndices = if (checked) selectedIndices - origIdx else selectedIndices + origIdx
                            }
                            .padding(horizontal = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = tileFg,
                            fontSize = 12.sp,
                            fontWeight = if (checked || isPlayingEp) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = if (checked) TextOverflow.Clip else TextOverflow.Ellipsis,
                            modifier = if (checked) {
                                Modifier.basicMarquee(
                                    iterations = Int.MAX_VALUE,
                                    initialDelayMillis = 600,
                                    repeatDelayMillis = 1200,
                                    velocity = 36.dp,
                                )
                            } else {
                                Modifier
                            },
                        )
                    }
                }
            }
        }

        HorizontalDivider(thickness = 0.5.dp, color = p.hairline)

        // 底部常驻操作栏：无论 60 集还是 200 集，「开始缓存」始终一步直达
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LiquidButton(
                compact = true,
                height = 40.dp,
                horizontalPadding = 12.dp,
                onClick = {
                    onDismiss()
                    onOpenDownloads()
                },
            ) {
                Text("下载管理", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
            }
            LiquidButton(
                primary = true,
                compact = true,
                height = 40.dp,
                horizontalPadding = 12.dp,
                enabled = selectedIndices.isNotEmpty(),
                onClick = {
                    // 按当前弹窗展示顺序顺次入队下载
                    val orderedSelected = orderedEpisodes
                        .map { it.first }
                        .filter { selectedIndices.contains(it) }
                    onConfirm(orderedSelected)
                    onDismiss()
                },
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                Text("开始缓存 (${selectedIndices.size}集)", fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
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
