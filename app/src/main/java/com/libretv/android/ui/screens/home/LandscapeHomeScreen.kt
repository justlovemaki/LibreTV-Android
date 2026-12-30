package com.libretv.android.ui.screens.home

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.libretv.android.ui.theme.GlassIconButton
import com.libretv.android.ui.theme.GlassSegmentedControl
import com.libretv.android.ui.theme.LiquidButton
import com.libretv.android.ui.theme.LocalGlassPalette
import com.libretv.android.ui.theme.glassOuterShadow
import com.libretv.android.viewmodel.MainUiState
import com.libretv.android.viewmodel.MainViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * V3 手机横屏 / 平板 / Android TV 专属首页（左右双栏影院工作台）：
 * - 左侧 40% 满幅封面自动轮播舞台（与竖屏一致支持前 5 部大片左右滑动 + 4 秒自动滚动，文字与按钮覆盖在大幅高清封面上）；
 * - 右侧 60% 独立多列海报画廊（4~5 列等宽海报网格 + 同排等高 36.dp 控件 + 自动加载更多）；
 * - TV / 平板聚焦右侧任意海报时，左侧轮播平滑联动切换预览。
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

    // 左侧轮播前 5 部大片；若用户在右侧聚焦了第 6 部之后的影片，则平滑并入预览
    val baseHeroItems = remember(state.recommendItems) { state.recommendItems.take(5) }
    var focusedOverride by remember(state.recommendSource, state.hotListId, state.doubanType, state.doubanTag, state.bangumiWeekday) {
        mutableStateOf<RecommendItem?>(null)
    }
    val carouselItems = remember(baseHeroItems, focusedOverride) {
        val ov = focusedOverride
        if (ov != null && baseHeroItems.none { it.id == ov.id && it.title == ov.title }) {
            listOf(ov) + baseHeroItems
        } else baseHeroItems
    }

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
        // ==================== 左侧 40%：满幅高清封面自动轮播舞台 ====================
        LandscapeHeroCarouselPane(
            vm = vm,
            heroItems = carouselItems,
            focusedItem = focusedOverride,
            isHotList = isHotList,
            loading = state.recommendLoading,
            isCompactHeight = metrics.isCompactHeight,
            shimmer = shimmer,
            modifier = Modifier
                .weight(0.40f)
                .fillMaxHeight(),
        )

        // ==================== 右侧 60%：独立宽屏多列海报画廊 ====================
        Column(
            modifier = Modifier
                .weight(0.60f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(if (metrics.isCompactHeight) 8.dp else 10.dp),
        ) {
            // 第一行：分段器 + 刷新 + 搜索（全部统一 36.dp 高度，完全齐平）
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
                    GlassIconButton(
                        size = 36.dp,
                        subtle = true,
                        onClick = { vm.loadRecommendations() },
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "刷新", tint = p.textSecondary, modifier = Modifier.size(17.dp))
                    }
                    GlassIconButton(
                        size = 36.dp,
                        onClick = { vm.openVodSearch() },
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = "搜索", tint = p.textPrimary, modifier = Modifier.size(17.dp))
                    }
                }
            }

            // 第二行：完整宽度横向子分类胶囊
            SubCategoryStrip(vm = vm, state = state)

            // 顶部横向可滑动播放历史 + 海报网格主体（播放历史不折叠，直接左右滑动点选）
            if (state.recommendLoading) {
                LazyVerticalGrid(
                    columns = gridColumns,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (history.isNotEmpty()) {
                        item(key = "lg_history_loading", span = { GridItemSpan(maxLineSpan) }) {
                            ContinueWatchingTheaterRow(
                                vm = vm,
                                history = history,
                                compact = metrics.isCompactHeight,
                                modifier = Modifier.padding(bottom = 2.dp),
                            )
                        }
                    }
                    items(12) { PosterSkeletonCard(shimmer = shimmer) }
                }
            } else if (state.recommendError != null) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (history.isNotEmpty()) {
                        ContinueWatchingTheaterRow(
                            vm = vm,
                            history = history,
                            compact = metrics.isCompactHeight,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        RecommendErrorCard(vm = vm, state = state)
                    }
                }
            } else {
                LazyVerticalGrid(
                    state = gridState,
                    columns = gridColumns,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (history.isNotEmpty()) {
                        item(key = "lg_history", span = { GridItemSpan(maxLineSpan) }) {
                            ContinueWatchingTheaterRow(
                                vm = vm,
                                history = history,
                                compact = metrics.isCompactHeight,
                                modifier = Modifier.padding(bottom = 2.dp),
                            )
                        }
                    }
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
                            onFocused = { focusedOverride = item },
                            onClick = {
                                focusedOverride = item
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
}

@Composable
private fun LandscapeHeroCarouselPane(
    vm: MainViewModel,
    heroItems: List<RecommendItem>,
    focusedItem: RecommendItem?,
    isHotList: Boolean,
    loading: Boolean,
    isCompactHeight: Boolean,
    shimmer: Brush,
    modifier: Modifier = Modifier,
) {
    val p = LocalGlassPalette.current
    val stageShape = RoundedCornerShape(22.dp)
    val scope = rememberCoroutineScope()

    Box(
        modifier = modifier
            .glassOuterShadow(shape = stageShape, blurRadius = 14.dp, offsetY = 4.dp, color = Color(0x88000000))
            .clip(stageShape)
            .background(if (p.isDark) Color(0xFF0E1422) else Color(0xFFE2E8F0)),
    ) {
            if (loading || heroItems.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize().background(shimmer))
            } else {
                val pagerState = rememberPagerState(pageCount = { heroItems.size })

                // 右侧聚焦新影片时自动滚动到对应轮播页
                LaunchedEffect(focusedItem, heroItems) {
                    val target = focusedItem ?: return@LaunchedEffect
                    val idx = heroItems.indexOfFirst { it.id == target.id && it.title == target.title }
                    if (idx >= 0 && idx != pagerState.currentPage) {
                        scope.launch { pagerState.animateScrollToPage(idx) }
                    }
                }

                // 自动循环轮播（每 4 秒切换一帧，手动滑动期间自动暂停）
                LaunchedEffect(heroItems.size, pagerState.isScrollInProgress) {
                    if (heroItems.size > 1 && !pagerState.isScrollInProgress) {
                        while (isActive) {
                            delay(4_000)
                            val next = (pagerState.currentPage + 1) % heroItems.size
                            pagerState.animateScrollToPage(next)
                        }
                    }
                }

                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                ) { page ->
                    val active = heroItems[page]
                    val coverUrl = vm.resolveImageUrl(active.cover)
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable { vm.searchFromRecommendation(active.title) },
                    ) {
                        // 满幅高清海报直接铺满整个舞台（Alignment.TopCenter 防裁头），封面巨大清晰
                        if (coverUrl.isNotBlank()) {
                            AsyncImage(
                                model = coverUrl,
                                contentDescription = active.title,
                                contentScale = ContentScale.Crop,
                                alignment = Alignment.TopCenter,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        // 下半部深邃电影渐变遮罩，让直接叠加在封面上的文字与按钮清晰醒目
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        0.0f to Color(0x3307090F),
                                        0.38f to Color(0x1807090F),
                                        0.68f to Color(0xB807090F),
                                        1.0f to Color(0xF207090F),
                                    )
                                ),
                        )

                        // 左上角榜单/精选标签 + 右上角评分徽章（直接悬浮于封面上）
                        Row(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .padding(if (isCompactHeight) 11.dp else 14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (isHotList) "TOP ${page + 1}" else "精选推荐",
                                color = Color(0xFFBAE6FD),
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color(0x6607090F))
                                    .padding(horizontal = 9.dp, vertical = 3.dp),
                            )
                            if (!active.rating.isNullOrBlank()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(Color(0x8807090F))
                                        .padding(horizontal = 8.dp, vertical = 3.dp),
                                ) {
                                    Icon(Icons.Rounded.Star, contentDescription = null, tint = Color(0xFFFBBF24), modifier = Modifier.size(12.dp))
                                    Text(active.rating, color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        // 底部直接覆盖在封面上的大标题 + 严格等高（36.dp）的操作按钮
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .padding(
                                    start = if (isCompactHeight) 13.dp else 16.dp,
                                    end = if (isCompactHeight) 13.dp else 16.dp,
                                    bottom = if (heroItems.size > 1) 24.dp else 14.dp,
                                ),
                            verticalArrangement = Arrangement.spacedBy(if (isCompactHeight) 7.dp else 10.dp),
                        ) {
                            Text(
                                text = active.title,
                                color = Color.White,
                                fontSize = if (isCompactHeight) 18.sp else 22.sp,
                                fontWeight = FontWeight.ExtraBold,
                                lineHeight = if (isCompactHeight) 22.sp else 26.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                LiquidButton(
                                    primary = true,
                                    compact = true,
                                    onClick = { vm.searchFromRecommendation(active.title) },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Text("立即播放", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                                }
                                GlassIconButton(
                                    size = 36.dp,
                                    strong = true,
                                    onClick = { vm.selectTab(MainDestination.IPTV) },
                                ) {
                                    Icon(Icons.Rounded.LiveTv, contentDescription = "电视直播", tint = Color.White, modifier = Modifier.size(17.dp))
                                }
                            }
                        }
                    }
                }

                // 底部动画胶囊指示点
                if (heroItems.size > 1) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        repeat(heroItems.size) { idx ->
                            val active = pagerState.currentPage == idx
                            val w by animateDpAsState(targetValue = if (active) 18.dp else 5.dp, label = "lDotW")
                            Box(
                                modifier = Modifier
                                    .height(4.dp)
                                    .width(w)
                                    .clip(CircleShape)
                                    .background(if (active) p.accent else Color(0x66FFFFFF)),
                            )
                        }
                    }
                }
            }
    }
}
