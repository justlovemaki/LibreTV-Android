package com.libretv.android.ui.screens.home

import android.os.Build
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.libretv.android.data.model.RecommendItem
import com.libretv.android.data.model.WatchHistoryItem
import com.libretv.android.ui.AdaptiveMetrics
import com.libretv.android.ui.MainDestination
import com.libretv.android.ui.theme.CinemaPosterCard
import com.libretv.android.ui.theme.GlassModalDialog
import com.libretv.android.ui.theme.GlassSegmentedControl
import com.libretv.android.ui.theme.LiquidButton
import com.libretv.android.ui.theme.LiquidGlassBox
import com.libretv.android.ui.theme.LocalGlassPalette
import com.libretv.android.ui.theme.glassOuterShadow
import com.libretv.android.viewmodel.MainUiState
import com.libretv.android.viewmodel.MainViewModel

/**
 * V3 手机横屏 / 平板 / Android TV 专属首页（左右双栏影院工作台）：
 * - 彻底告别把横屏当矮竖屏上下硬滚！
 * - 左侧 37% 固定「动态焦点舞台」：Crossfade 实时联动展示焦点大片海报/评分/一键播放，底部收纳紧凑「继续观看」续播胶囊；
 * - 右侧 63% 独立「宽屏多列海报画廊」：顶栏清爽两行，下方 4~5 列完整海报墙，首屏直览 8~12 部影片，右手拇指与 TV 遥控器均极顺手。
 */
@Composable
internal fun LandscapeHomeScreen(
    vm: MainViewModel,
    state: MainUiState,
    history: List<WatchHistoryItem>,
    metrics: AdaptiveMetrics,
) {
    val p = LocalGlassPalette.current
    val gridState = rememberLazyGridState()
    val shimmer = rememberGlassShimmerBrush()
    val isHotList = state.recommendSource == "hot-list"
    var showHistoryModal by remember { mutableStateOf(false) }

    // 左侧动态预览舞台的当前焦点影片（默认第 1 条；TV/平板移动焦点时自动联动）
    var spotlightItem by remember(state.recommendSource, state.hotListId, state.doubanType, state.doubanTag, state.bangumiWeekday) {
        mutableStateOf<RecommendItem?>(null)
    }
    val activeSpotlight = spotlightItem ?: state.recommendItems.firstOrNull()

    val gridColumns = when {
        metrics.isTv -> GridCells.Fixed(5)
        metrics.isCompactHeight -> GridCells.Fixed(4)
        else -> GridCells.Adaptive(118.dp)
    }
    val padH = if (metrics.isTv) 20.dp else 10.dp
    val padV = if (metrics.isCompactHeight) 8.dp else 12.dp

    val shouldLoadMore by remember(state.recommendCanLoadMore, state.recommendLoadingMore, state.recommendItems.size) {
        derivedStateOf {
            if (!state.recommendCanLoadMore || state.recommendLoadingMore) return@derivedStateOf false
            val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val total = gridState.layoutInfo.totalItemsCount
            total > 8 && lastVisible >= total - 6
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) vm.loadMoreRecommendations()
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = padH, vertical = padV),
        horizontalArrangement = Arrangement.spacedBy(if (metrics.isTv) 18.dp else 12.dp),
    ) {
        // ==================== 左侧 37%：固定动态焦点舞台 + 紧凑继续观看 ====================
        LandscapeSpotlightPane(
            vm = vm,
            item = activeSpotlight,
            history = history,
            loading = state.recommendLoading,
            isCompactHeight = metrics.isCompactHeight,
            shimmer = shimmer,
            onOpenAllHistory = { showHistoryModal = true },
            modifier = Modifier
                .weight(0.37f)
                .fillMaxHeight(),
        )

        // ==================== 右侧 63%：独立宽屏多列海报画廊 ====================
        Column(
            modifier = Modifier
                .weight(0.63f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(if (metrics.isCompactHeight) 8.dp else 10.dp),
        ) {
            // 第一行：分段器 + 刷新 + 搜索（右手拇指自然触达）
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                GlassSegmentedControl(
                    options = SOURCE_SEGMENTS,
                    selectedKey = state.recommendSource,
                    onSelect = vm::setRecommendSource,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LiquidGlassBox(
                        shape = CircleShape,
                        subtle = true,
                        onClick = { vm.loadRecommendations() },
                        contentPadding = PaddingValues(8.dp),
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "刷新", tint = p.textSecondary, modifier = Modifier.size(16.dp))
                    }
                    LiquidGlassBox(
                        shape = CircleShape,
                        onClick = { vm.openVodSearch() },
                        contentPadding = PaddingValues(8.dp),
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = "搜索", tint = p.textPrimary, modifier = Modifier.size(16.dp))
                    }
                }
            }

            // 第二行：完整宽度横向子分类胶囊（不再被挤压）
            SubCategoryStrip(vm = vm, state = state)

            // 海报网格主体
            if (state.recommendLoading) {
                LazyVerticalGrid(
                    columns = gridColumns,
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(12) { PosterSkeletonCard(shimmer = shimmer) }
                }
            } else if (state.recommendError != null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    RecommendErrorCard(vm = vm, state = state)
                }
            } else {
                LazyVerticalGrid(
                    state = gridState,
                    columns = gridColumns,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(
                        state.recommendItems,
                        key = { idx, item -> "lg_${idx}_${item.id}_${item.title}" },
                    ) { idx, item ->
                        CinemaPosterCard(
                            title = item.title,
                            imageUrl = vm.resolveImageUrl(item.cover),
                            imageCandidates = vm.resolveImageCandidates(item.cover),
                            rating = item.rating,
                            rankNumber = if (isHotList && idx < 10) idx + 1 else null,
                            onFocused = { spotlightItem = item },
                            onClick = {
                                spotlightItem = item
                                vm.searchFromRecommendation(item.title)
                            },
                        )
                    }
                    if (state.recommendCanLoadMore) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                LiquidButton(
                                    compact = true,
                                    enabled = !state.recommendLoadingMore,
                                    onClick = { vm.loadMoreRecommendations() },
                                ) {
                                    Text(
                                        text = if (state.recommendLoadingMore) "正在加载..." else "加载更多",
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showHistoryModal) {
        GlassModalDialog(
            title = "继续观看 (${history.size})",
            onDismiss = { showHistoryModal = false },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                LiquidButton(
                    danger = true,
                    compact = true,
                    onClick = {
                        vm.clearWatchHistory()
                        showHistoryModal = false
                    },
                ) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(15.dp))
                    Text("清空全部", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().height(260.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(history, key = { idx, h -> "hm_${idx}_${h.sourceKey}_${h.vodId}" }) { _, h ->
                    LiquidGlassBox(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        subtle = true,
                        onClick = {
                            showHistoryModal = false
                            resumeFromHistory(vm, h)
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(h.title, color = p.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${formatHistoryProgress(h)} · ${h.sourceName}", color = p.accent, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = "移除",
                                tint = p.textMuted,
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .clickable { vm.removeWatchHistoryItem(h.sourceKey, h.vodId, h.title) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LandscapeSpotlightPane(
    vm: MainViewModel,
    item: RecommendItem?,
    history: List<WatchHistoryItem>,
    loading: Boolean,
    isCompactHeight: Boolean,
    shimmer: Brush,
    onOpenAllHistory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalGlassPalette.current
    val stageShape = RoundedCornerShape(22.dp)
    val blurMod = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Modifier.blur(24.dp) else Modifier

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(if (isCompactHeight) 8.dp else 10.dp),
    ) {
        // 主焦点舞台
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .glassOuterShadow(shape = stageShape, blurRadius = 14.dp, offsetY = 4.dp, color = Color(0x88000000))
                .clip(stageShape)
                .background(if (p.isDark) Color(0xFF0E1422) else Color(0xFFE2E8F0)),
        ) {
            if (loading || item == null) {
                Box(modifier = Modifier.fillMaxSize().background(shimmer))
            } else {
                Crossfade(targetState = item, label = "landscapeSpotlight") { active ->
                    val coverUrl = vm.resolveImageUrl(active.cover)
                    Box(modifier = Modifier.fillMaxSize()) {
                        if (coverUrl.isNotBlank()) {
                            AsyncImage(
                                model = coverUrl,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                alignment = Alignment.TopCenter,
                                alpha = 0.50f,
                                modifier = Modifier.fillMaxSize().then(blurMod),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        0.0f to Color(0x4407090F),
                                        0.55f to Color(0x9907090F),
                                        1.0f to Color(0xEE07090F),
                                    )
                                ),
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(if (isCompactHeight) 14.dp else 18.dp),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            // 顶部：高清小竖卡 + 评分徽章
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top,
                            ) {
                                if (coverUrl.isNotBlank()) {
                                    val thumbShape = RoundedCornerShape(12.dp)
                                    AsyncImage(
                                        model = coverUrl,
                                        contentDescription = active.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(
                                                width = if (isCompactHeight) 66.dp else 94.dp,
                                                height = if (isCompactHeight) 96.dp else 136.dp,
                                            )
                                            .glassOuterShadow(shape = thumbShape, blurRadius = 10.dp, offsetY = 3.dp, color = Color(0xAA000000))
                                            .clip(thumbShape),
                                    )
                                }
                                if (!active.rating.isNullOrBlank()) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(Color(0x8007090F))
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                    ) {
                                        Icon(Icons.Rounded.Star, contentDescription = null, tint = Color(0xFFFBBF24), modifier = Modifier.size(13.dp))
                                        Text(active.rating, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }

                            // 底部：影片标题 + 一键播放 + 快捷直播
                            Column(verticalArrangement = Arrangement.spacedBy(if (isCompactHeight) 7.dp else 10.dp)) {
                                Text(
                                    text = active.title,
                                    color = Color.White,
                                    fontSize = if (isCompactHeight) 17.sp else 21.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    LiquidButton(
                                        primary = true,
                                        compact = true,
                                        onClick = { vm.searchFromRecommendation(active.title) },
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Text("立即播放", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                    LiquidGlassBox(
                                        shape = CircleShape,
                                        strong = true,
                                        onClick = { vm.selectTab(MainDestination.IPTV) },
                                        contentPadding = PaddingValues(8.dp),
                                    ) {
                                        Icon(Icons.Rounded.LiveTv, contentDescription = "电视直播", tint = Color.White, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 底部紧凑「继续观看」一键续播胶囊（不占用右侧海报空间）
        val latestHistory = history.firstOrNull()
        if (latestHistory != null) {
            LiquidGlassBox(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                subtle = true,
                onClick = { resumeFromHistory(vm, latestHistory) },
                contentPadding = PaddingValues(horizontal = 11.dp, vertical = 8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.History, contentDescription = null, tint = p.accent, modifier = Modifier.size(16.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = latestHistory.title,
                            color = p.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${formatHistoryProgress(latestHistory)} · ${latestHistory.sourceName}",
                            color = p.accent,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (history.size > 1) {
                        Text(
                            text = "全部(${history.size})",
                            color = p.textSecondary,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(onClick = onOpenAllHistory)
                                .padding(horizontal = 5.dp, vertical = 2.dp),
                        )
                    }
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "移除",
                        tint = p.textMuted,
                        modifier = Modifier
                            .size(15.dp)
                            .clip(CircleShape)
                            .clickable {
                                vm.removeWatchHistoryItem(latestHistory.sourceKey, latestHistory.vodId, latestHistory.title)
                            },
                    )
                }
            }
        }
    }
}
