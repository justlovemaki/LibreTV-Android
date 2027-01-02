package com.fongmi.android.tv.libre.ui.screens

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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fongmi.android.tv.libre.data.model.DownloadStatus
import com.fongmi.android.tv.libre.data.model.PlayRouteGroup
import com.fongmi.android.tv.libre.data.model.SearchResultItem
import com.fongmi.android.tv.libre.data.model.SourceConfig
import com.fongmi.android.tv.libre.data.model.VodSourceSpeedOutcome
import com.fongmi.android.tv.libre.domain.EpisodeLabelFormatter
import com.fongmi.android.tv.libre.domain.VodAggregator
import com.fongmi.android.tv.libre.ui.AdaptiveMetrics
import com.fongmi.android.tv.libre.ui.player.GlassVideoPlayer
import com.fongmi.android.tv.libre.ui.screens.settings.BatchDownloadDialog
import com.fongmi.android.tv.libre.ui.screens.vod.SearchResultSuggestionStrip
import com.fongmi.android.tv.libre.ui.screens.vod.TvBoxSearchHub
import com.fongmi.android.tv.libre.ui.theme.CinemaPosterCard
import com.fongmi.android.tv.libre.ui.theme.EpisodeTileButton
import com.fongmi.android.tv.libre.ui.theme.GlassIconButton
import com.fongmi.android.tv.libre.ui.theme.GlassModalDialog
import com.fongmi.android.tv.libre.ui.theme.GlassPillTab
import com.fongmi.android.tv.libre.ui.theme.GlassSegmentedControl
import com.fongmi.android.tv.libre.ui.theme.GlassTextField
import com.fongmi.android.tv.libre.ui.theme.LiquidButton
import com.fongmi.android.tv.libre.ui.theme.LiquidGlassBox
import com.fongmi.android.tv.libre.ui.theme.LocalGlassPalette
import com.fongmi.android.tv.libre.viewmodel.MainViewModel

/** 同一片源下的多线路切换条（如 玩偶的 夸克4K / UC4K / 百度4K），支持一键选定并自动滚动到当前选中线路 */
@Composable
internal fun PlayRouteSelectorStrip(
    routes: List<PlayRouteGroup>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    compact: Boolean = false,
) {
    if (routes.size <= 1) return
    val p = LocalGlassPalette.current
    val listState = rememberLazyListState()
    LaunchedEffect(selectedIndex, routes.size) {
        if (selectedIndex in routes.indices) {
            listState.animateScrollToItem(selectedIndex)
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 6.dp),
    ) {
        Text(
            text = "线路",
            color = p.textSecondary,
            fontSize = if (compact) 11.sp else 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
        LazyRow(
            state = listState,
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 6.dp),
            contentPadding = PaddingValues(vertical = if (compact) 1.dp else 2.dp),
        ) {
            itemsIndexed(routes, key = { idx, r -> "route_${idx}_${r.flag}" }) { idx, route ->
                val label = route.flag.ifBlank { "线路${idx + 1}" }
                GlassPillTab(
                    label = "$label(${route.episodes.size})",
                    selected = idx == selectedIndex,
                    compact = compact,
                    onClick = { onSelect(idx) },
                )
            }
        }
    }
}

/** 当选集原始文件名较长时，在网格上方紧凑滚动展示当前集完整文件名（含分辨率/编码信息） */
@Composable
internal fun CurrentEpisodeFullNameBanner(
    shortLabel: String,
    fullName: String,
    compact: Boolean = false,
) {
    val p = LocalGlassPalette.current
    if (compact) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = shortLabel.ifBlank { "当前" },
                color = p.accent,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
            )
            Text(
                text = fullName,
                color = p.textMuted,
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Clip,
                modifier = Modifier
                    .weight(1f)
                    .basicMarquee(
                        iterations = Int.MAX_VALUE,
                        initialDelayMillis = 800,
                        repeatDelayMillis = 1400,
                        velocity = 34.dp,
                    ),
            )
        }
    } else {
        LiquidGlassBox(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            subtle = true,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = shortLabel.ifBlank { "当前" },
                    color = p.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                )
                Text(
                    text = fullName,
                    color = p.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier
                        .weight(1f)
                        .basicMarquee(
                            iterations = Int.MAX_VALUE,
                            initialDelayMillis = 800,
                            repeatDelayMillis = 1400,
                            velocity = 34.dp,
                        ),
                )
            }
        }
    }
}

/** 竖向「片源与线路」统一面板（TV / 横屏侧栏与竖屏换源弹窗共用，同页切换当前源线路与不同片源） */
@Composable
internal fun LandscapeSourceListPanel(
    variants: List<SearchResultItem>,
    selected: SearchResultItem,
    speedOutcomes: Map<String, VodSourceSpeedOutcome>,
    isTesting: Boolean,
    progressText: String,
    onSelect: (SearchResultItem) -> Unit,
    onToggleProbe: () -> Unit,
    onSelectFastest: () -> Unit,
    modifier: Modifier = Modifier,
    routes: List<PlayRouteGroup> = emptyList(),
    selectedRouteIndex: Int = 0,
    onSelectRoute: ((Int) -> Unit)? = null,
    compact: Boolean = false,
) {
    val p = LocalGlassPalette.current
    val bestKey = remember(speedOutcomes) {
        speedOutcomes.values.filter { it.ok }.minByOrNull { it.rankScore() }?.variantKey
    }
    val sortedVariants = remember(variants, selected, speedOutcomes) {
        sortVodVariants(variants, selected, speedOutcomes)
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp)) {
        // 同一页顶部直接呈现当前片源的所有播放线路（如 夸克 / UC / 百度 / 天翼），取消扫码后可一步换线路再扫码
        if (routes.size > 1 && onSelectRoute != null) {
            PlayRouteSelectorStrip(
                routes = routes,
                selectedIndex = selectedRouteIndex,
                onSelect = onSelectRoute,
                compact = compact,
            )
        }

        if (variants.size > 1) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LiquidGlassBox(
                    modifier = Modifier.weight(1f).height(32.dp),
                    shape = RoundedCornerShape(999.dp),
                    selected = isTesting,
                    subtle = !isTesting,
                    onClick = onToggleProbe,
                    focusScale = 1f,
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (isTesting) {
                            CircularProgressIndicator(modifier = Modifier.size(12.dp), color = p.accent, trackColor = Color.Transparent, strokeWidth = 1.8.dp)
                            Icon(Icons.Rounded.Stop, contentDescription = "停止测速", tint = p.warning, modifier = Modifier.size(13.dp))
                        } else {
                            Icon(Icons.Rounded.Speed, contentDescription = "片源测速", tint = p.textSecondary, modifier = Modifier.size(13.dp))
                        }
                        Text(if (isTesting) "停止" else "测速", color = p.textPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                    }
                }
                LiquidGlassBox(
                    modifier = Modifier.weight(1f).height(32.dp),
                    shape = RoundedCornerShape(999.dp),
                    selected = bestKey != null,
                    onClick = onSelectFastest,
                    focusScale = 1f,
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(Icons.Rounded.Bolt, contentDescription = "选最速", tint = if (bestKey != null) p.success else p.accent, modifier = Modifier.size(13.dp))
                        Text("选最速", color = p.textPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            if (progressText.isNotBlank()) {
                Text(progressText, color = p.textMuted, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            val colState = rememberLazyListState()
            LaunchedEffect(selected.sourceKey, selected.vodId) {
                colState.animateScrollToItem(0)
            }
            LazyColumn(
                state = colState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                itemsIndexed(
                    sortedVariants,
                    key = { _, v -> "lsv_${v.sourceKey}_${v.vodId}" },
                    contentType = { _, _ -> "vod_variant_row" },
                ) { _, variant ->
                    val vKey = "${variant.sourceKey}_${variant.vodId}"
                    val isCurrent = variant.sourceKey == selected.sourceKey && variant.vodId == selected.vodId
                    val outcome = speedOutcomes[vKey]
                    val isFastest = bestKey != null && bestKey == vKey
                    val speedColor = speedBadgeColor(outcome, p)

                    LiquidGlassBox(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(11.dp),
                        selected = isCurrent,
                        subtle = !isCurrent,
                        onClick = { onSelect(variant) },
                        focusScale = 1f,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (isFastest) {
                                    Icon(Icons.Rounded.Bolt, contentDescription = "最速", tint = p.success, modifier = Modifier.size(13.dp))
                                }
                                Text(
                                    text = variant.sourceName.ifBlank { variant.sourceKey },
                                    color = if (outcome?.ok == false && !outcome.authRequired) p.textMuted else p.textPrimary,
                                    fontSize = 12.5.sp,
                                    fontWeight = if (isCurrent || isFastest) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            val badge = outcome?.formatBadge()
                                ?: variant.remarks?.takeIf { it.isNotBlank() }?.take(8)
                                ?: if (isTesting) "测速中..." else ""
                            if (badge.isNotBlank()) {
                                Text(badge, color = speedColor, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 统一片源排序：当前已选中片源永远排在最前，其余按测速最速 → 待测速 → 需扫码 → 不可用排序 */
internal fun sortVodVariants(
    variants: List<SearchResultItem>,
    selected: SearchResultItem,
    speedOutcomes: Map<String, VodSourceSpeedOutcome>,
): List<SearchResultItem> {
    return variants.sortedWith(
        compareBy<SearchResultItem>(
            { !(it.sourceKey == selected.sourceKey && it.vodId == selected.vodId) },
            {
                val out = speedOutcomes["${it.sourceKey}_${it.vodId}"]
                when {
                    out == null -> Long.MAX_VALUE - 2
                    out.ok -> out.rankScore()
                    out.authRequired -> Long.MAX_VALUE - 1
                    else -> Long.MAX_VALUE
                }
            },
        )
    )
}

/** 根据真实下载带宽（优先）与延迟分级着色：高速绿、中速/需扫码黄、慢速/失效红 */
internal fun speedBadgeColor(
    outcome: VodSourceSpeedOutcome?,
    p: com.fongmi.android.tv.libre.ui.theme.GlassPalette,
): Color = when {
    outcome == null -> p.textMuted
    !outcome.ok && outcome.authRequired -> p.warning
    !outcome.ok -> p.danger
    outcome.kbps != null -> when {
        outcome.kbps >= 800 -> p.success
        outcome.kbps >= 250 -> p.warning
        else -> p.danger
    }
    outcome.latencyMs <= 600 -> p.success
    outcome.latencyMs <= 1400 -> p.warning
    else -> p.textSecondary
}

/** 单部影片独立的「跳过片头 / 片尾」设置弹窗（支持预设秒数 + 一键以当前播放进度/剩余时长设定） */
@Composable
fun VodSkipIntroOutroDialog(
    filmTitle: String,
    currentIntroSec: Int,
    currentOutroSec: Int,
    currentPlaybackSec: Int,
    durationSec: Int,
    onSelectIntroSec: (Int) -> Unit,
    onSelectOutroSec: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalGlassPalette.current
    val introPresets = listOf(0 to "关闭", 30 to "30秒", 60 to "60秒", 90 to "90秒", 120 to "120秒")
    val outroPresets = listOf(0 to "关闭", 60 to "60秒", 90 to "90秒", 120 to "120秒", 180 to "180秒")
    val canUseIntroPos = currentPlaybackSec in 5..300
    val remainingSec = if (durationSec > 0) (durationSec - currentPlaybackSec) else -1
    val canUseOutroPos = remainingSec in 10..300

    GlassModalDialog(
        title = "本剧跳过片头 / 片尾",
        onDismiss = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = "仅对《$filmTitle》生效（换源同样记住）；片尾仅在有下一集时自动提前切集。",
                color = p.textMuted,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
            )

            // 1. 跳过片头
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = if (currentIntroSec > 0) "跳过片头（当前：开头 ${currentIntroSec} 秒）" else "跳过片头（当前：关闭）",
                    color = p.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    itemsIndexed(introPresets, key = { _, pair -> "skip_in_${pair.first}" }) { _, (sec, label) ->
                        GlassPillTab(
                            label = label,
                            selected = currentIntroSec == sec,
                            onClick = { onSelectIntroSec(sec) },
                        )
                    }
                }
                if (canUseIntroPos) {
                    val fmt = String.format("%02d:%02d", currentPlaybackSec / 60, currentPlaybackSec % 60)
                    LiquidButton(
                        compact = true,
                        height = 34.dp,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { onSelectIntroSec(currentPlaybackSec) },
                    ) {
                        Icon(Icons.Rounded.FastForward, contentDescription = null, modifier = Modifier.size(14.dp))
                        Text("设当前进度为片头 ($fmt)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    }
                }
            }

            // 2. 跳过片尾
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = if (currentOutroSec > 0) "跳过片尾（当前：剩 ${currentOutroSec} 秒切下集）" else "跳过片尾（当前：关闭）",
                    color = p.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    itemsIndexed(outroPresets, key = { _, pair -> "skip_out_${pair.first}" }) { _, (sec, label) ->
                        GlassPillTab(
                            label = label,
                            selected = currentOutroSec == sec,
                            onClick = { onSelectOutroSec(sec) },
                        )
                    }
                }
                if (canUseOutroPos) {
                    val fmt = String.format("%02d:%02d", remainingSec / 60, remainingSec % 60)
                    LiquidButton(
                        compact = true,
                        height = 34.dp,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { onSelectOutroSec(remainingSec) },
                    ) {
                        Icon(Icons.Rounded.SkipNext, contentDescription = null, modifier = Modifier.size(14.dp))
                        Text("设当前剩余为片尾 (剩 $fmt)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

/** 超过 30 集时的轻量区间分段条（去掉沉重玻璃胶囊边框，仅选中项保留柔和强调底色） */
@Composable
internal fun EpisodeRangeStrip(
    totalEpisodes: Int,
    totalRanges: Int,
    selectedRange: Int,
    descending: Boolean,
    onSelectRange: (Int) -> Unit,
    compact: Boolean = false,
) {
    val p = LocalGlassPalette.current
    val listState = rememberLazyListState()
    LaunchedEffect(selectedRange, totalRanges) {
        if (selectedRange in 0 until totalRanges) {
            listState.animateScrollToItem(selectedRange)
        }
    }
    LazyRow(
        state = listState,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(vertical = 1.dp),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp),
    ) {
        items(totalRanges) { pageIdx ->
            val startPos = pageIdx * EPISODE_RANGE_SIZE + 1
            val endPos = ((pageIdx + 1) * EPISODE_RANGE_SIZE).coerceAtMost(totalEpisodes)
            val label = if (!descending) {
                "$startPos-$endPos"
            } else {
                val hi = totalEpisodes - startPos + 1
                val lo = totalEpisodes - endPos + 1
                "$hi-$lo"
            }
            val selected = selectedRange == pageIdx
            val interaction = remember { MutableInteractionSource() }
            val focused by interaction.collectIsFocusedAsState()
            val chipShape = RoundedCornerShape(8.dp)
            Box(
                modifier = Modifier
                    .height(if (compact) 24.dp else 28.dp)
                    .clip(chipShape)
                    .background(
                        when {
                            selected -> p.accent.copy(alpha = 0.18f)
                            focused -> p.accent.copy(alpha = 0.10f)
                            else -> Color.Transparent
                        }
                    )
                    .then(if (focused) Modifier.border(BorderStroke(1.3.dp, p.focusRing), chipShape) else Modifier)
                    .clickable(interactionSource = interaction, indication = null) { onSelectRange(pageIdx) }
                    .padding(horizontal = if (compact) 8.dp else 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (selected) p.accent else p.textMuted,
                    fontSize = if (compact) 11.sp else 12.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/** 极简选集标题与快捷排序/连播行（无边框轻量排布，一步直达零弹窗） */
@Composable
internal fun EpisodeHeaderControlBar(
    showTitle: Boolean,
    episodeCount: Int,
    descending: Boolean,
    onToggleDescending: () -> Unit,
    playOrderReverse: Boolean = false,
    onToggleDirection: (() -> Unit)? = null,
    onOpenDownload: (() -> Unit)? = null,
    compact: Boolean = false,
) {
    val p = LocalGlassPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        if (showTitle) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "选集",
                    color = p.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "共 $episodeCount 集",
                    color = p.textMuted,
                    fontSize = 12.sp,
                )
            }
        }
        Row(
            modifier = if (showTitle) Modifier else Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (showTitle) Arrangement.spacedBy(4.dp) else Arrangement.SpaceBetween,
        ) {
            if (episodeCount > 1) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SubtleTextToggle(
                        label = if (descending) "倒序" else "正序",
                        active = descending,
                        compact = compact,
                        onClick = onToggleDescending,
                        icon = {
                            Icon(
                                Icons.Rounded.SwapVert,
                                contentDescription = "切换排序",
                                tint = if (descending) p.accent else p.textMuted,
                                modifier = Modifier.size(if (compact) 13.dp else 14.dp),
                            )
                        },
                    )
                    if (onToggleDirection != null) {
                        SubtleTextToggle(
                            label = if (playOrderReverse) "向左连播" else "向右连播",
                            active = playOrderReverse,
                            compact = compact,
                            onClick = onToggleDirection,
                            icon = {
                                Icon(
                                    if (playOrderReverse) Icons.AutoMirrored.Rounded.ArrowBack else Icons.AutoMirrored.Rounded.ArrowForward,
                                    contentDescription = "连播方向",
                                    tint = if (playOrderReverse) p.accent else p.textMuted,
                                    modifier = Modifier.size(if (compact) 13.dp else 14.dp),
                                )
                            },
                        )
                    }
                }
            } else if (!showTitle) {
                Spacer(modifier = Modifier.width(1.dp))
            }
            if (onOpenDownload != null) {
                SubtleActionIcon(
                    size = if (compact) 26.dp else 30.dp,
                    onClick = onOpenDownload,
                ) {
                    Icon(
                        Icons.Rounded.Download,
                        contentDescription = "离线缓存",
                        tint = p.textSecondary,
                        modifier = Modifier.size(if (compact) 15.dp else 17.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun SubtleTextToggle(
    label: String,
    active: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    val p = LocalGlassPalette.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .height(if (compact) 26.dp else 28.dp)
            .clip(shape)
            .background(if (focused) p.accent.copy(alpha = 0.14f) else Color.Transparent)
            .then(if (focused) Modifier.border(BorderStroke(1.3.dp, p.focusRing), shape) else Modifier)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        icon()
        Text(
            text = label,
            color = if (active) p.accent else p.textSecondary,
            fontSize = if (compact) 11.5.sp else 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** 轻量无边框图标按钮：替代满屏厚重圆框，保留清晰触控区与 TV 焦点高亮 */
@Composable
internal fun SubtleActionIcon(
    size: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
    active: Boolean = false,
    content: @Composable () -> Unit,
) {
    val p = LocalGlassPalette.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(
                when {
                    focused -> p.accent.copy(alpha = 0.22f)
                    active -> p.accent.copy(alpha = 0.10f)
                    else -> Color.Transparent
                }
            )
            .then(if (focused) Modifier.border(BorderStroke(1.5.dp, p.focusRing), CircleShape) else Modifier)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/** 竖屏详情页「换源 / 切线路」弹窗：集中承载多线路切换、片源测速、选最速与完整竖向片源清单 */
@Composable
internal fun VodSourceRouteDialog(
    variants: List<SearchResultItem>,
    selected: SearchResultItem,
    speedOutcomes: Map<String, VodSourceSpeedOutcome>,
    isTesting: Boolean,
    progressText: String,
    routes: List<PlayRouteGroup>,
    selectedRouteIndex: Int,
    onSelectVariant: (SearchResultItem) -> Unit,
    onSelectRoute: (Int) -> Unit,
    onToggleProbe: () -> Unit,
    onSelectFastest: () -> Unit,
    onDismiss: () -> Unit,
) {
    val title = when {
        variants.size > 1 && routes.size > 1 -> "片源与线路 (${variants.size})"
        variants.size > 1 -> "切换片源 (${variants.size})"
        else -> "切换线路 (${routes.size})"
    }
    GlassModalDialog(
        title = title,
        onDismiss = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (routes.size > 1) {
                PlayRouteSelectorStrip(
                    routes = routes,
                    selectedIndex = selectedRouteIndex,
                    onSelect = onSelectRoute,
                )
            }
            if (variants.size > 1) {
                LandscapeSourceListPanel(
                    variants = variants,
                    selected = selected,
                    speedOutcomes = speedOutcomes,
                    isTesting = isTesting,
                    progressText = progressText,
                    onSelect = onSelectVariant,
                    onToggleProbe = onToggleProbe,
                    onSelectFastest = onSelectFastest,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 140.dp, max = 320.dp),
                )
            }
        }
    }
}
