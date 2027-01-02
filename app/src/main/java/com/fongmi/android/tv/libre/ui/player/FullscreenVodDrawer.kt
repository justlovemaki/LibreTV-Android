package com.fongmi.android.tv.libre.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fongmi.android.tv.libre.data.model.EpisodeItem
import com.fongmi.android.tv.libre.data.model.PlayRouteGroup
import com.fongmi.android.tv.libre.data.model.SearchResultItem
import com.fongmi.android.tv.libre.data.model.VodSourceSpeedOutcome
import com.fongmi.android.tv.libre.domain.EpisodeLabelFormatter
import com.fongmi.android.tv.libre.ui.theme.EpisodeTileButton
import com.fongmi.android.tv.libre.ui.theme.GlassPillTab
import com.fongmi.android.tv.libre.ui.theme.GlassSegmentedControl
import com.fongmi.android.tv.libre.ui.theme.LiquidGlassBox
import com.fongmi.android.tv.libre.ui.theme.LocalGlassPalette

private const val OSD_EPISODE_PAGE_SIZE = 30

/**
 * 全屏点播悬浮玻璃选集 / 换源抽屉（OSD）：
 * TV / 横屏全屏追剧时无需退出全屏即可按区间选集或切换聚合片源，打开自动聚焦当前集。
 */
@Composable
fun FullscreenVodDrawer(
    visible: Boolean,
    episodes: List<EpisodeItem>,
    currentEpisodeIndex: Int,
    onSelectEpisode: (Int) -> Unit,
    filmTitle: String = "",
    descending: Boolean = false,
    onToggleDescending: (() -> Unit)? = null,
    playRoutes: List<PlayRouteGroup> = emptyList(),
    selectedRouteIndex: Int = 0,
    onSelectRoute: ((Int) -> Unit)? = null,
    variants: List<SearchResultItem>,
    currentVariantKey: String?,
    speedOutcomes: Map<String, VodSourceSpeedOutcome>,
    isSpeedTesting: Boolean = false,
    speedProgressText: String = "",
    onSelectVariant: ((SearchResultItem) -> Unit)?,
    onToggleSpeedProbe: (() -> Unit)? = null,
    onSelectFastest: (() -> Unit)? = null,
    initialTab: String = "episodes",
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalGlassPalette.current
    val hasMultiSources = variants.size > 1 && onSelectVariant != null
    val hasMultiRoutes = playRoutes.size > 1 && onSelectRoute != null
    val hasSourcesOrRoutesTab = hasMultiSources || hasMultiRoutes
    var activeTab by remember { mutableStateOf(if (initialTab == "sources" && hasSourcesOrRoutesTab) "sources" else "episodes") }
    LaunchedEffect(visible, initialTab, hasSourcesOrRoutesTab) {
        if (visible) {
            activeTab = if (initialTab == "sources" && hasSourcesOrRoutesTab) "sources" else "episodes"
        }
    }
    if (activeTab == "sources" && !hasSourcesOrRoutesTab) activeTab = "episodes"

    val orderedEpisodes = remember(episodes, descending) {
        val indexed = episodes.mapIndexed { idx, ep -> idx to ep }
        if (descending) indexed.reversed() else indexed
    }
    val totalPages = ((orderedEpisodes.size + OSD_EPISODE_PAGE_SIZE - 1) / OSD_EPISODE_PAGE_SIZE).coerceAtLeast(1)
    var selectedPage by remember(orderedEpisodes.size, descending) {
        val pos = orderedEpisodes.indexOfFirst { it.first == currentEpisodeIndex }.coerceAtLeast(0)
        mutableIntStateOf((pos / OSD_EPISODE_PAGE_SIZE).coerceIn(0, totalPages - 1))
    }
    LaunchedEffect(visible, currentEpisodeIndex, descending) {
        if (visible && currentEpisodeIndex >= 0) {
            val pos = orderedEpisodes.indexOfFirst { it.first == currentEpisodeIndex }
            if (pos >= 0) {
                selectedPage = (pos / OSD_EPISODE_PAGE_SIZE).coerceIn(0, totalPages - 1)
            }
        }
    }

    val currentFocusRequester = remember { FocusRequester() }
    LaunchedEffect(visible, activeTab, selectedPage) {
        if (visible) {
            runCatching { currentFocusRequester.requestFocus() }
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier.fillMaxSize(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x66020617))
                .pointerInput(Unit) { detectTapGestures { onDismiss() } },
        ) {
            AnimatedVisibility(
                visible = visible,
                enter = slideInHorizontally(initialOffsetX = { it }),
                exit = slideOutHorizontally(targetOffsetX = { it }),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width(312.dp)
                    .padding(12.dp),
            ) {
                LiquidGlassBox(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) { detectTapGestures { } },
                    shape = RoundedCornerShape(22.dp),
                    strong = true,
                    contentPadding = PaddingValues(12.dp),
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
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
                                Icon(Icons.Rounded.Movie, contentDescription = null, tint = palette.accent, modifier = Modifier.size(18.dp))
                                Text(
                                    text = when {
                                        activeTab == "sources" && hasMultiSources && hasMultiRoutes -> "片源与线路 (${variants.size})"
                                        activeTab == "sources" && hasMultiSources -> "切换片源 (${variants.size})"
                                        activeTab == "sources" -> "切换线路 (${playRoutes.size})"
                                        else -> "选集 (${episodes.size})"
                                    },
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (activeTab == "episodes" && episodes.size > 1 && onToggleDescending != null) {
                                    val sortInteraction = remember { MutableInteractionSource() }
                                    val sortFocused by sortInteraction.collectIsFocusedAsState()
                                    val sortShape = RoundedCornerShape(8.dp)
                                    Row(
                                        modifier = Modifier
                                            .height(28.dp)
                                            .clip(sortShape)
                                            .background(
                                                when {
                                                    sortFocused -> palette.accent.copy(alpha = 0.28f)
                                                    descending -> palette.accent.copy(alpha = 0.16f)
                                                    else -> Color(0x1AFFFFFF)
                                                }
                                            )
                                            .then(if (sortFocused) Modifier.border(BorderStroke(1.3.dp, palette.focusRing), sortShape) else Modifier)
                                            .clickable(interactionSource = sortInteraction, indication = null, onClick = onToggleDescending)
                                            .padding(horizontal = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Icon(
                                            Icons.Rounded.SwapVert,
                                            contentDescription = "切换正倒序",
                                            tint = if (descending) palette.accent else Color(0xFFCBD5E1),
                                            modifier = Modifier.size(13.dp),
                                        )
                                        Text(
                                            text = if (descending) "倒序" else "正序",
                                            color = if (descending) palette.accent else Color.White,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                }
                                LiquidGlassBox(
                                    shape = CircleShape,
                                    onClick = onDismiss,
                                    contentPadding = PaddingValues(6.dp),
                                ) {
                                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = Color.White, modifier = Modifier.size(15.dp))
                                }
                            }
                        }

                        if (hasSourcesOrRoutesTab) {
                            val tabOptions = remember(episodes.size, variants.size, playRoutes.size, hasMultiSources, hasMultiRoutes) {
                                val srcTabLabel = when {
                                    hasMultiSources && hasMultiRoutes -> "源/线路"
                                    hasMultiSources -> "片源(${variants.size})"
                                    else -> "线路(${playRoutes.size})"
                                }
                                listOf("episodes" to "选集(${episodes.size})", "sources" to srcTabLabel)
                            }
                            GlassSegmentedControl(
                                options = tabOptions,
                                selectedKey = activeTab,
                                onSelect = { activeTab = it },
                                modifier = Modifier.fillMaxWidth(),
                                fillWidth = true,
                            )
                        }

                        if (activeTab == "sources" && hasSourcesOrRoutesTab) {
                            if (hasMultiRoutes) {
                                val selectRoute = onSelectRoute
                                val routeRowState = rememberLazyListState()
                                LaunchedEffect(visible, selectedRouteIndex, playRoutes.size) {
                                    if (visible && selectedRouteIndex in playRoutes.indices) {
                                        routeRowState.animateScrollToItem(selectedRouteIndex)
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = "线路",
                                        color = Color(0xFFCBD5E1),
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                    LazyRow(
                                        state = routeRowState,
                                        modifier = Modifier.weight(1f),
                                        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        itemsIndexed(playRoutes, key = { idx, r -> "osd_src_rt_${idx}_${r.flag}" }) { idx, route ->
                                            val label = route.flag.ifBlank { "线路${idx + 1}" }
                                            GlassPillTab(
                                                label = "$label(${route.episodes.size})",
                                                selected = idx == selectedRouteIndex,
                                                compact = true,
                                                onClick = { selectRoute?.invoke(idx) },
                                            )
                                        }
                                    }
                                }
                            }
                            if (hasMultiSources) {
                                val bestKey = remember(speedOutcomes) {
                                    speedOutcomes.values.filter { it.ok }.minByOrNull { it.rankScore() }?.variantKey
                                }
                                val sortedVariants = remember(variants, currentVariantKey, speedOutcomes) {
                                    variants.sortedWith(
                                        compareBy<SearchResultItem>(
                                            { "${it.sourceKey}_${it.vodId}" != currentVariantKey },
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
                                if (onToggleSpeedProbe != null || onSelectFastest != null) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        if (onToggleSpeedProbe != null) {
                                            LiquidGlassBox(
                                                modifier = Modifier.weight(1f).height(32.dp),
                                                shape = RoundedCornerShape(999.dp),
                                                selected = isSpeedTesting,
                                                subtle = !isSpeedTesting,
                                                onClick = onToggleSpeedProbe,
                                                focusScale = 1f,
                                                contentPadding = PaddingValues(horizontal = 10.dp),
                                            ) {
                                                Row(
                                                    modifier = Modifier.align(Alignment.Center),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                ) {
                                                    if (isSpeedTesting) {
                                                        CircularProgressIndicator(
                                                            modifier = Modifier.size(12.dp),
                                                            color = palette.accent,
                                                            trackColor = Color.Transparent,
                                                            strokeWidth = 1.8.dp,
                                                        )
                                                        Icon(Icons.Rounded.Stop, contentDescription = "停止测速", tint = palette.warning, modifier = Modifier.size(13.dp))
                                                    } else {
                                                        Icon(Icons.Rounded.Speed, contentDescription = "片源测速", tint = Color(0xFFCBD5E1), modifier = Modifier.size(13.dp))
                                                    }
                                                    Text(
                                                        text = if (isSpeedTesting) "停止" else "测速",
                                                        color = Color.White,
                                                        fontSize = 11.5.sp,
                                                        fontWeight = FontWeight.Medium,
                                                    )
                                                }
                                            }
                                        }
                                        if (onSelectFastest != null) {
                                            LiquidGlassBox(
                                                modifier = Modifier.weight(1f).height(32.dp),
                                                shape = RoundedCornerShape(999.dp),
                                                selected = bestKey != null,
                                                onClick = {
                                                    onSelectFastest()
                                                    onDismiss()
                                                },
                                                focusScale = 1f,
                                                contentPadding = PaddingValues(horizontal = 10.dp),
                                            ) {
                                                Row(
                                                    modifier = Modifier.align(Alignment.Center),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                                ) {
                                                    Icon(
                                                        Icons.Rounded.Bolt,
                                                        contentDescription = "选最速",
                                                        tint = if (bestKey != null) palette.success else palette.accent,
                                                        modifier = Modifier.size(13.dp),
                                                    )
                                                    Text(
                                                        text = "选最速",
                                                        color = Color.White,
                                                        fontSize = 11.5.sp,
                                                        fontWeight = FontWeight.Bold,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                if (speedProgressText.isNotBlank()) {
                                    Text(
                                        text = speedProgressText,
                                        color = Color(0xFF94A3B8),
                                        fontSize = 10.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    itemsIndexed(
                                        sortedVariants,
                                        key = { _, v -> "vod_osd_src_${v.sourceKey}_${v.vodId}" },
                                        contentType = { _, _ -> "osd_vod_variant_row" },
                                    ) { idx, v ->
                                        val vKey = "${v.sourceKey}_${v.vodId}"
                                        val isCurrent = vKey == currentVariantKey
                                        val outcome = speedOutcomes[vKey]
                                        val isFastest = bestKey != null && bestKey == vKey
                                        val speedColor = when {
                                            outcome == null -> Color(0xFF94A3B8)
                                            !outcome.ok && outcome.authRequired -> palette.warning
                                            !outcome.ok -> palette.danger
                                            outcome.kbps != null -> when {
                                                outcome.kbps >= 800 -> palette.success
                                                outcome.kbps >= 250 -> palette.warning
                                                else -> palette.danger
                                            }
                                            outcome.latencyMs <= 600 -> palette.success
                                            outcome.latencyMs <= 1400 -> palette.warning
                                            else -> Color(0xFFCBD5E1)
                                        }
                                        LiquidGlassBox(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .then(if (isCurrent || (currentVariantKey == null && idx == 0)) Modifier.focusRequester(currentFocusRequester) else Modifier),
                                            shape = RoundedCornerShape(12.dp),
                                            selected = isCurrent,
                                            subtle = !isCurrent,
                                            onClick = {
                                                onSelectVariant?.invoke(v)
                                            },
                                            focusScale = 1f,
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Row(
                                                    modifier = Modifier.weight(1f),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                                ) {
                                                    if (isFastest) {
                                                        Icon(Icons.Rounded.Bolt, contentDescription = null, tint = palette.success, modifier = Modifier.size(14.dp))
                                                    }
                                                    Text(
                                                        text = v.sourceName.ifBlank { v.sourceKey },
                                                        color = if (outcome?.ok == false && !outcome.authRequired) Color(0xFF94A3B8) else Color.White,
                                                        fontSize = 13.sp,
                                                        fontWeight = if (isCurrent || isFastest) FontWeight.Bold else FontWeight.Medium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                                val rightLabel = outcome?.formatBadge()
                                                    ?: v.remarks?.takeIf { it.isNotBlank() }?.take(8)
                                                    ?: if (isSpeedTesting) "测速中..." else if (isCurrent) "当前" else ""
                                                if (rightLabel.isNotBlank()) {
                                                    Text(
                                                        text = rightLabel,
                                                        color = if (outcome != null) speedColor else if (isCurrent) palette.accent else Color(0xFF94A3B8),
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            if (totalPages > 1) {
                                val pageRowState = rememberLazyListState()
                                LaunchedEffect(visible, selectedPage) {
                                    if (visible && selectedPage in 0 until totalPages) {
                                        pageRowState.animateScrollToItem(selectedPage)
                                    }
                                }
                                LazyRow(
                                    state = pageRowState,
                                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    items(totalPages) { pageIdx ->
                                        val start = pageIdx * OSD_EPISODE_PAGE_SIZE + 1
                                        val end = ((pageIdx + 1) * OSD_EPISODE_PAGE_SIZE).coerceAtMost(orderedEpisodes.size)
                                        val label = if (!descending) {
                                            "$start-$end"
                                        } else {
                                            val hi = orderedEpisodes.size - start + 1
                                            val lo = orderedEpisodes.size - end + 1
                                            "$hi-$lo"
                                        }
                                        GlassPillTab(
                                            label = label,
                                            selected = selectedPage == pageIdx,
                                            compact = true,
                                            onClick = { selectedPage = pageIdx },
                                        )
                                    }
                                }
                            }

                            val shortLabels = remember(episodes, filmTitle) {
                                EpisodeLabelFormatter.formatLabels(episodes, filmTitle)
                            }
                            val curRawName = episodes.getOrNull(currentEpisodeIndex)?.name?.trim().orEmpty()
                            val curShort = shortLabels.getOrNull(currentEpisodeIndex).orEmpty()
                            if (curRawName.isNotBlank() && curRawName != curShort && curRawName.length > 10) {
                                Text(
                                    text = "$curShort · $curRawName",
                                    color = Color(0xFF94A3B8),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Clip,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp)
                                        .basicMarquee(
                                            iterations = Int.MAX_VALUE,
                                            initialDelayMillis = 800,
                                            repeatDelayMillis = 1400,
                                            velocity = 34.dp,
                                        ),
                                )
                            }

                            val startIdx = (selectedPage * OSD_EPISODE_PAGE_SIZE).coerceAtMost(orderedEpisodes.size)
                            val endIdx = ((selectedPage + 1) * OSD_EPISODE_PAGE_SIZE).coerceAtMost(orderedEpisodes.size)
                            val pageSlice = remember(orderedEpisodes, startIdx, endIdx) {
                                orderedEpisodes.subList(startIdx, endIdx)
                            }
                            val hasCurrentInPage = remember(pageSlice, currentEpisodeIndex) {
                                pageSlice.any { it.first == currentEpisodeIndex }
                            }

                            LazyVerticalGrid(
                                columns = GridCells.Fixed(3),
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                verticalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                itemsIndexed(pageSlice, key = { _, pair -> "vod_osd_ep_${selectedRouteIndex}_${pair.first}" }) { slicePos, (origIdx, ep) ->
                                    val isCurrent = origIdx == currentEpisodeIndex
                                    val shouldAnchor = isCurrent || (!hasCurrentInPage && slicePos == 0)
                                    val shortText = shortLabels.getOrElse(origIdx) { ep.name ?: "第${origIdx + 1}集" }
                                    EpisodeTileButton(
                                        label = shortText,
                                        selected = isCurrent,
                                        darkSurface = true,
                                        onClick = {
                                            onSelectEpisode(origIdx)
                                            onDismiss()
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .then(if (shouldAnchor) Modifier.focusRequester(currentFocusRequester) else Modifier),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
