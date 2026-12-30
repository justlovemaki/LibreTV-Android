package com.libretv.android.ui.screens.home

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
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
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
import com.libretv.android.data.model.RecommendItem
import com.libretv.android.data.model.WatchHistoryItem
import com.libretv.android.ui.MainDestination
import com.libretv.android.ui.theme.CinemaPosterCard
import com.libretv.android.ui.theme.GlassIconButton
import com.libretv.android.ui.theme.LiquidButton
import com.libretv.android.ui.theme.LiquidGlassBox
import com.libretv.android.ui.theme.LocalGlassPalette
import com.libretv.android.viewmodel.MainUiState
import com.libretv.android.viewmodel.MainViewModel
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
@Composable
internal fun PortraitHomeScreen(
    vm: MainViewModel,
    state: MainUiState,
    history: List<WatchHistoryItem>,
    bottomPadding: PaddingValues,
) {
    val gridState = rememberLazyGridState()
    val heroItems = remember(state.recommendItems) { state.recommendItems.take(5) }
    val isHotList = state.recommendSource == "hot-list"
    val shimmer = rememberGlassShimmerBrush()
    val edgePad = 14.dp
    val filterItemIndex = if (history.isNotEmpty()) 2 else 1

    val showStickyFilters by remember(filterItemIndex) {
        derivedStateOf {
            gridState.firstVisibleItemIndex > filterItemIndex ||
                (gridState.firstVisibleItemIndex == filterItemIndex && gridState.firstVisibleItemScrollOffset > 0)
        }
    }

    LaunchedEffect(state.recommendSource, state.hotListId, state.doubanType, state.doubanTag, state.bangumiWeekday) {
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

    Box(modifier = Modifier.fillMaxSize()) {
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
            // 1. 顶部全出血自动轮播大幅封面 Hero（利用 fullBleedHorizontal 撑满全宽，不影响下方 3 列等宽）
            item(span = { GridItemSpan(maxLineSpan) }) {
                PortraitHeroCarouselStage(
                    vm = vm,
                    state = state,
                    heroItems = heroItems,
                    shimmer = shimmer,
                    modifier = Modifier.fullBleedHorizontal(edgePad),
                )
            }

            // 2. 精致 16:9 继续观看剧场条
            if (history.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    ContinueWatchingTheaterRow(vm = vm, history = history)
                }
            }

            // 3. 分类筛选区（滚动超过后自动由顶部玻璃层悬浮置顶）
            item(span = { GridItemSpan(maxLineSpan) }) {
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
            ) { idx, item ->
                CinemaPosterCard(
                    title = item.title,
                    imageUrl = vm.resolveImageUrl(item.cover),
                    imageCandidates = vm.resolveImageCandidates(item.cover),
                    rating = item.rating,
                    rankNumber = if (isHotList && idx < 10) idx + 1 else null,
                    onClick = { vm.searchFromRecommendation(item.title) },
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
    state: MainUiState,
    heroItems: List<RecommendItem>,
    shimmer: Brush,
    modifier: Modifier = Modifier,
) {
    val p = LocalGlassPalette.current
    val stageHeight = 360.dp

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
                    isHotList = state.recommendSource == "hot-list",
                    coverUrl = vm.resolveImageUrl(item.cover),
                    onPlayClick = { vm.searchFromRecommendation(item.title) },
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.serverVerified) {
                    LiquidGlassBox(
                        modifier = Modifier.height(36.dp),
                        shape = RoundedCornerShape(999.dp),
                        strong = true,
                        onClick = { vm.selectTab(MainDestination.SETTINGS) },
                        contentPadding = PaddingValues(horizontal = 12.dp),
                    ) {
                        Row(
                            modifier = Modifier.align(Alignment.Center),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(Icons.Rounded.CloudDone, contentDescription = null, tint = p.success, modifier = Modifier.size(14.dp))
                            Text("云端已连", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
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
