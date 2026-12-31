package com.libretv.android.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.libretv.android.data.model.EpisodeItem
import com.libretv.android.data.model.PlayRouteGroup
import com.libretv.android.data.model.SearchResultItem
import com.libretv.android.data.model.VodSourceSpeedOutcome
import com.libretv.android.domain.EpisodeLabelFormatter
import com.libretv.android.ui.theme.EpisodeTileButton
import com.libretv.android.ui.theme.GlassPillTab
import com.libretv.android.ui.theme.GlassSegmentedControl
import com.libretv.android.ui.theme.LiquidGlassBox
import com.libretv.android.ui.theme.LocalGlassPalette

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
    playRoutes: List<PlayRouteGroup> = emptyList(),
    selectedRouteIndex: Int = 0,
    onSelectRoute: ((Int) -> Unit)? = null,
    variants: List<SearchResultItem>,
    currentVariantKey: String?,
    speedOutcomes: Map<String, VodSourceSpeedOutcome>,
    onSelectVariant: ((SearchResultItem) -> Unit)?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalGlassPalette.current
    val hasMultiSources = variants.size > 1 && onSelectVariant != null
    var activeTab by remember { mutableStateOf("episodes") }
    if (activeTab == "sources" && !hasMultiSources) activeTab = "episodes"

    val totalPages = ((episodes.size + OSD_EPISODE_PAGE_SIZE - 1) / OSD_EPISODE_PAGE_SIZE).coerceAtLeast(1)
    var selectedPage by remember(episodes.size) {
        mutableIntStateOf((currentEpisodeIndex.coerceAtLeast(0) / OSD_EPISODE_PAGE_SIZE).coerceIn(0, totalPages - 1))
    }
    LaunchedEffect(visible, currentEpisodeIndex) {
        if (visible && currentEpisodeIndex >= 0) {
            selectedPage = (currentEpisodeIndex / OSD_EPISODE_PAGE_SIZE).coerceIn(0, totalPages - 1)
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
                                    text = if (activeTab == "sources") "切换片源 (${variants.size})" else "选集 (${episodes.size})",
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                            }
                            LiquidGlassBox(
                                shape = CircleShape,
                                onClick = onDismiss,
                                contentPadding = PaddingValues(6.dp),
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = Color.White, modifier = Modifier.size(15.dp))
                            }
                        }

                        if (hasMultiSources) {
                            val tabOptions = remember(episodes.size, variants.size) {
                                listOf("episodes" to "选集(${episodes.size})", "sources" to "片源(${variants.size})")
                            }
                            GlassSegmentedControl(
                                options = tabOptions,
                                selectedKey = activeTab,
                                onSelect = { activeTab = it },
                                modifier = Modifier.fillMaxWidth(),
                                fillWidth = true,
                            )
                        }

                        if (activeTab == "sources" && hasMultiSources) {
                            val bestKey = remember(speedOutcomes) {
                                speedOutcomes.values.filter { it.ok }.minByOrNull { it.rankScore() }?.variantKey
                            }
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                itemsIndexed(variants, key = { idx, v -> "vod_osd_src_${idx}_${v.sourceKey}_${v.vodId}" }) { idx, v ->
                                    val vKey = "${v.sourceKey}_${v.vodId}"
                                    val isCurrent = vKey == currentVariantKey
                                    val outcome = speedOutcomes[vKey]
                                    val isFastest = bestKey != null && bestKey == vKey
                                    LiquidGlassBox(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .then(if (isCurrent || (currentVariantKey == null && idx == 0)) Modifier.focusRequester(currentFocusRequester) else Modifier),
                                        shape = RoundedCornerShape(12.dp),
                                        selected = isCurrent,
                                        onClick = {
                                            onSelectVariant?.invoke(v)
                                            onDismiss()
                                        },
                                        focusScale = 1.02f,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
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
                                                    color = Color.White,
                                                    fontSize = 13.sp,
                                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            val rightLabel = when {
                                                isCurrent -> "当前"
                                                outcome != null -> outcome.formatBadge()
                                                else -> v.remarks?.take(8).orEmpty()
                                            }
                                            if (rightLabel.isNotBlank()) {
                                                Text(
                                                    text = rightLabel,
                                                    color = if (isCurrent) palette.accent else Color(0xFF94A3B8),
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
                        } else {
                            if (playRoutes.size > 1 && onSelectRoute != null) {
                                val routeRowState = rememberLazyListState()
                                LaunchedEffect(visible, selectedRouteIndex, playRoutes.size) {
                                    if (visible && selectedRouteIndex in playRoutes.indices) {
                                        routeRowState.animateScrollToItem(selectedRouteIndex)
                                    }
                                }
                                LazyRow(
                                    state = routeRowState,
                                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    itemsIndexed(playRoutes, key = { idx, r -> "osd_rt_${idx}_${r.flag}" }) { idx, route ->
                                        val label = route.flag.ifBlank { "线路${idx + 1}" }
                                        GlassPillTab(
                                            label = "$label(${route.episodes.size})",
                                            selected = idx == selectedRouteIndex,
                                            compact = true,
                                            onClick = { onSelectRoute(idx) },
                                        )
                                    }
                                }
                            }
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
                                        val end = ((pageIdx + 1) * OSD_EPISODE_PAGE_SIZE).coerceAtMost(episodes.size)
                                        GlassPillTab(
                                            label = "$start-$end",
                                            selected = selectedPage == pageIdx,
                                            compact = true,
                                            onClick = { selectedPage = pageIdx },
                                        )
                                    }
                                }
                            }

                            val shortLabels = remember(episodes) {
                                EpisodeLabelFormatter.formatLabels(episodes)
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

                            val startIdx = (selectedPage * OSD_EPISODE_PAGE_SIZE).coerceAtMost(episodes.size)
                            val endIdx = ((selectedPage + 1) * OSD_EPISODE_PAGE_SIZE).coerceAtMost(episodes.size)
                            val pageSlice = remember(episodes, startIdx, endIdx) {
                                (startIdx until endIdx).map { it to episodes[it] }
                            }

                            LazyVerticalGrid(
                                columns = GridCells.Fixed(3),
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                verticalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                itemsIndexed(pageSlice, key = { _, pair -> "vod_osd_ep_${pair.first}" }) { slicePos, (origIdx, ep) ->
                                    val isCurrent = origIdx == currentEpisodeIndex
                                    val shouldAnchor = isCurrent || (currentEpisodeIndex !in startIdx until endIdx && slicePos == 0)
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
