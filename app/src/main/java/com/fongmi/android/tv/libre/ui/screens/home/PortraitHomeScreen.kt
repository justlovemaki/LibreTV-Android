package com.fongmi.android.tv.libre.ui.screens.home

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.fongmi.android.tv.libre.data.model.AdultRecommendPolicy
import com.fongmi.android.tv.libre.data.model.RecommendItem
import com.fongmi.android.tv.libre.data.model.VodFavoriteItem
import com.fongmi.android.tv.libre.data.model.WatchHistoryItem
import com.fongmi.android.tv.libre.ui.AdaptiveMetrics
import com.fongmi.android.tv.libre.ui.MainDestination
import com.fongmi.android.tv.libre.ui.theme.CinemaPosterCard
import com.fongmi.android.tv.libre.ui.theme.GlassIconButton
import com.fongmi.android.tv.libre.ui.theme.LiquidButton
import com.fongmi.android.tv.libre.ui.theme.LiquidGlassBox
import com.fongmi.android.tv.libre.ui.theme.LocalGlassPalette
import com.fongmi.android.tv.libre.viewmodel.HomeUiState
import com.fongmi.android.tv.libre.viewmodel.MainViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** 在带左右 contentPadding 的列表内让 Hero 轮播全出血撑满屏幕左右边缘，同时保证下方 3 列海报卡片严格等宽 */
private fun Modifier.fullBleedHorizontal(horizontalPadding: Dp): Modifier = this.layout { measurable, constraints ->
    val extraPx = (horizontalPadding * 2).roundToPx()
    val placeable = measurable.measure(
        constraints.copy(
            minWidth = constraints.minWidth + extraPx,
            maxWidth = constraints.maxWidth + extraPx,
        )
    )
    layout(placeable.width, placeable.height) {
        placeable.place(0, 0)
    }
}

/**
 * V3 手机竖屏影院首页（Apple TV+ / Infuse 风格）：
 * - 顶部全出血大幅封面自动轮播 Hero（4 秒自动循环滚动，文字与主按钮优雅覆盖在封面下方渐变区）
 * - 统一 14.dp 左右 contentPadding，保证 3 列海报墙左/中/右卡片像素级完全等宽等高
 * - 同排按钮严格等高（36.dp），无大小不一现象
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PortraitHomeScreen(
    vm: MainViewModel,
    state: HomeUiState,
    history: List<WatchHistoryItem>,
    favorites: List<VodFavoriteItem>,
    metrics: AdaptiveMetrics,
    bottomPadding: PaddingValues,
) {
    val gridState = rememberLazyGridState()
    val heroItems = remember(state.recommendItems) { state.recommendItems.take(5) }
    val preferAdultSearch = AdultRecommendPolicy.isAdultRecommendSource(state.recommendSource)
    val isHotList = state.recommendSource == "hot-list" ||
        state.recommendSource == "hongguo" ||
        state.recommendSource == "javranking" ||
        (state.recommendSource == "hg-rank" && state.hgRankId in setOf("hot", "recommend", "potential"))
    val shimmer = rememberGlassShimmerBrush()
    val edgePad = 14.dp
    val filterItemIndex = 1 + (if (history.isNotEmpty()) 1 else 0) + (if (favorites.isNotEmpty()) 1 else 0)
    val heroHeight = (metrics.screenHeightDp * 0.44f).dp.coerceIn(280.dp, 370.dp)
    val historyFirstFocusRequester = remember { FocusRequester() }
    val favoritesFirstFocusRequester = remember { FocusRequester() }
    val posterFirstFocusRequester = remember { FocusRequester() }
    var pendingCrossRowFocus by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(pendingCrossRowFocus, history.isEmpty(), favorites.isEmpty(), state.recommendItems.isNotEmpty()) {
        val target = pendingCrossRowFocus ?: return@LaunchedEffect
        withFrameNanos {}
        val req = when (target) {
            "favorites" -> if (favorites.isNotEmpty()) favoritesFirstFocusRequester else posterFirstFocusRequester
            "history" -> if (history.isNotEmpty()) historyFirstFocusRequester else posterFirstFocusRequester
            else -> posterFirstFocusRequester
        }
        runCatching { req.requestFocus() }
        delay(80)
        runCatching { req.requestFocus() }
        pendingCrossRowFocus = null
    }

    val showStickyFilters by remember(filterItemIndex) {
        derivedStateOf {
            gridState.firstVisibleItemIndex > filterItemIndex ||
                (gridState.firstVisibleItemIndex == filterItemIndex && gridState.firstVisibleItemScrollOffset > 0)
        }
    }

    LaunchedEffect(state.recommendSource, state.hotListId, state.doubanType, state.doubanTag, state.bangumiWeekday, state.hongguoRankId, state.hgRankId, state.javRankingTabId, state.javBusTabId) {
        if (gridState.firstVisibleItemIndex > filterItemIndex) {
            gridState.scrollToItem(filterItemIndex)
        }
    }

    // 豆瓣分类滚动到接近底部时自动触发加载更多
    val shouldLoadMore by remember(state.recommendCanLoadMore, state.recommendLoadingMore, state.recommendItems.size) {
        derivedStateOf {
            if (!state.recommendCanLoadMore || state.recommendLoadingMore) return@derivedStateOf false
            val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val total = gridState.layoutInfo.totalItemsCount
            total > 6 && lastVisible >= total - 5
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) vm.loadMoreRecommendations()
    }

    val p = LocalGlassPalette.current
    val pullRefreshState = rememberPullToRefreshState()
    val isHomeRefreshing = state.recommendLoading && state.recommendItems.isNotEmpty()
    PullToRefreshBox(
        isRefreshing = isHomeRefreshing,
        onRefresh = { vm.loadRecommendations() },
        state = pullRefreshState,
        indicator = {
            val pullFraction = pullRefreshState.distanceFraction.coerceIn(0f, 1f)
            if (isHomeRefreshing || pullFraction > 0.05f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 14.dp * if (isHomeRefreshing) 1f else pullFraction),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isHomeRefreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            color = p.accent,
                            trackColor = Color.Transparent,
                            strokeWidth = 2.4.dp,
                        )
                    } else {
                        CircularProgressIndicator(
                            progress = { pullFraction },
                            modifier = Modifier.size(24.dp),
                            color = p.accent.copy(alpha = pullFraction.coerceAtLeast(0.25f)),
                            trackColor = Color.Transparent,
                            strokeWidth = 2.4.dp,
                        )
                    }
                }
            }
        },
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(3),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = edgePad,
                end = edgePad,
                bottom = bottomPadding.calculateBottomPadding() + 26.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 1. 顶部全出血自动轮播大幅封面 Hero（按屏高自适应高度，利用 fullBleedHorizontal 撑满全宽）
            item(key = "pg_hero", span = { GridItemSpan(maxLineSpan) }) {
                PortraitHeroCarouselStage(
                    vm = vm,
                    state = state,
                    heroItems = heroItems,
                    stageHeight = heroHeight,
                    shimmer = shimmer,
                    modifier = Modifier.fullBleedHorizontal(edgePad),
                )
            }

            // 2. 精致 16:9 继续观看剧场条
            if (history.isNotEmpty()) {
                item(key = "pg_history_top", span = { GridItemSpan(maxLineSpan) }) {
                    ContinueWatchingTheaterRow(
                        vm = vm,
                        history = history,
                        firstItemFocusRequester = historyFirstFocusRequester,
                        onRowEmptied = {
                            val nextTarget = if (favorites.isNotEmpty()) "favorites" else "poster"
                            runCatching {
                                (if (nextTarget == "favorites") favoritesFirstFocusRequester else posterFirstFocusRequester).requestFocus()
                            }
                            pendingCrossRowFocus = nextTarget
                        },
                    )
                }
            }

            // 2b. 追剧收藏条
            if (favorites.isNotEmpty()) {
                item(key = "pg_fav_top", span = { GridItemSpan(maxLineSpan) }) {
                    VodFavoritesRow(
                        vm = vm,
                        favorites = favorites,
                        history = history,
                        isChecking = state.vodFavoritesChecking,
                        checkProgress = state.vodFavoritesCheckProgress,
                        firstItemFocusRequester = favoritesFirstFocusRequester,
                        onRowEmptied = {
                            val nextTarget = if (state.recommendItems.isNotEmpty()) "poster" else if (history.isNotEmpty()) "history" else "poster"
                            runCatching {
                                (if (nextTarget == "history") historyFirstFocusRequester else posterFirstFocusRequester).requestFocus()
                            }
                            pendingCrossRowFocus = nextTarget
                        },
                    )
                }
            }

            // 3. 分类筛选区（滚动超过后自动由顶部玻璃层悬浮置顶）
            item(key = "pg_filter_bar", span = { GridItemSpan(maxLineSpan) }) {
                RecommendFilterBar(
                    vm = vm,
                    state = state,
                    showSearchButton = false,
                    compact = false,
                    modifier = Modifier.focusProperties { canFocus = !showStickyFilters },
                )
            }

        // 4. 骨架屏 / 错误 / 严格等宽 3 列影院海报墙
        if (state.recommendLoading) {
            items(9) {
                PosterSkeletonCard(shimmer = shimmer)
            }
        } else if (state.recommendError != null) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                RecommendErrorCard(vm = vm, state = state)
            }
        } else {
            itemsIndexed(
                state.recommendItems,
                key = { idx, item -> "pg_${idx}_${item.id}_${item.title}" },
                contentType = { _, _ -> "home_poster_card" },
            ) { idx, item ->
                val imageUrl = remember(item.cover) { vm.resolveImageUrl(item.cover) }
                val imageCandidates = remember(item.cover) { vm.resolveImageCandidates(item.cover) }
                CinemaPosterCard(
                    title = item.title,
                    imageUrl = imageUrl,
                    imageCandidates = imageCandidates,
                    rating = item.rating,
                    rankNumber = if (isHotList && idx < 10) idx + 1 else null,
                    modifier = if (idx == 0) Modifier.focusRequester(posterFirstFocusRequester) else Modifier,
                    onClick = {
                        vm.searchFromRecommendation(
                            title = item.searchKeyword?.takeIf { it.isNotBlank() } ?: item.title,
                            preferAdultSources = preferAdultSearch,
                        )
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
                                text = if (state.recommendLoadingMore) "正在加载更多..." else "加载更多 (${state.recommendItems.size})",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
        }

        // 滚动后悬浮置顶的液态磨砂玻璃双行筛选栏
        FloatingStickyFilterOverlay(
            visible = showStickyFilters,
            vm = vm,
            state = state,
            showSearchButton = false,
            compact = false,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun PortraitHeroCarouselStage(
    vm: MainViewModel,
    state: HomeUiState,
    heroItems: List<RecommendItem>,
    stageHeight: Dp,
    shimmer: Brush,
    modifier: Modifier = Modifier,
) {
    val p = LocalGlassPalette.current

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(stageHeight),
    ) {
        if (heroItems.isNotEmpty() && !state.recommendLoading) {
            val pagerState = rememberPagerState(pageCount = { heroItems.size })

            // 稳定自动循环轮播（仅在手指拖拽时暂停；用 isDragged 避免 animateScrollToPage 触发 isScrollInProgress 自取消）
            val isDragged by pagerState.interactionSource.collectIsDraggedAsState()
            LaunchedEffect(heroItems.size, isDragged) {
                if (heroItems.size > 1 && !isDragged) {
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
                val item = heroItems[page]
                PortraitHeroSlide(
                    item = item,
                    rankIndex = page + 1,
                    isHotList = state.recommendSource == "hot-list" ||
                        state.recommendSource == "hongguo" ||
                        state.recommendSource == "javranking" ||
                        (state.recommendSource == "hg-rank" && state.hgRankId in setOf("hot", "recommend", "potential")),
                    coverUrl = vm.resolveImageUrl(item.cover),
                    onPlayClick = {
                        vm.searchFromRecommendation(
                            title = item.searchKeyword?.takeIf { it.isNotBlank() } ?: item.title,
                            preferAdultSources = AdultRecommendPolicy.isAdultRecommendSource(state.recommendSource),
                        )
                    },
                )
            }

            // 底部动画胶囊指示点
            if (heroItems.size > 1) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    repeat(heroItems.size) { idx ->
                        val active = pagerState.currentPage == idx
                        val w by animateDpAsState(targetValue = if (active) 22.dp else 6.dp, label = "dotW")
                        Box(
                            modifier = Modifier
                                .height(5.dp)
                                .width(w)
                                .clip(CircleShape)
                                .background(if (active) p.accent else Color(0x66FFFFFF)),
                        )
                    }
                }
            }
        } else {
            Box(modifier = Modifier.fillMaxSize().background(shimmer))
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, p.canvas))),
            )
        }

        // 悬浮透明顶栏：直接覆盖在大幅封面顶部
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "LibreTV",
                color = Color.White,
                fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.5).sp,
            )
            GlassIconButton(
                size = 36.dp,
                strong = true,
                onClick = { vm.openVodSearch() },
            ) {
                Icon(Icons.Rounded.Search, contentDescription = "搜索", tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun PortraitHeroSlide(
    item: RecommendItem,
    rankIndex: Int,
    isHotList: Boolean,
    coverUrl: String,
    onPlayClick: () -> Unit,
) {
    val p = LocalGlassPalette.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(onClick = onPlayClick),
    ) {
        // 大幅高清全出血封面（Alignment.TopCenter 保人物头部完整），文字与按钮直接叠加在封面下方渐变区
        if (coverUrl.isNotBlank()) {
            AsyncImage(
                model = coverUrl,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter,
                modifier = Modifier.fillMaxSize(),
            )
        }
        // 顶部柔和暗角（保证顶栏清晰）+ 底部深邃羽化渐变（让叠加文字高对比且自然融入下方画布）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color(0x8A07090F),
                        0.26f to Color(0x1407090F),
                        0.55f to Color(0x5507090F),
                        0.84f to p.canvas.copy(alpha = 0.90f),
                        1.0f to p.canvas,
                    )
                ),
        )

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(start = 18.dp, end = 18.dp, bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (isHotList) "本周 TOP $rankIndex" else "精选焦点",
                    color = Color(0xFFBAE6FD),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0x5538BDF8))
                        .padding(horizontal = 9.dp, vertical = 3.dp),
                )
                if (!item.rating.isNullOrBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0x7307090F))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Icon(Icons.Rounded.Star, contentDescription = null, tint = Color(0xFFFBBF24), modifier = Modifier.size(12.dp))
                        Text(item.rating, color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Text(
                text = item.title,
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.ExtraBold,
                lineHeight = 29.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            LiquidButton(primary = true, compact = true, onClick = onPlayClick) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("立即搜索播放", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
