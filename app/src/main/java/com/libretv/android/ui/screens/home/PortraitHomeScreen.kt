package com.libretv.android.ui.screens.home

import android.os.Build
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.rounded.Refresh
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
import com.libretv.android.ui.MainDestination
import com.libretv.android.ui.theme.CinemaPosterCard
import com.libretv.android.ui.theme.GlassSegmentedControl
import com.libretv.android.ui.theme.LiquidButton
import com.libretv.android.ui.theme.LiquidGlassBox
import com.libretv.android.ui.theme.LocalGlassPalette
import com.libretv.android.ui.theme.glassOuterShadow
import com.libretv.android.viewmodel.MainUiState
import com.libretv.android.viewmodel.MainViewModel
import kotlinx.coroutines.delay

/**
 * V3 手机竖屏影院首页（Apple TV+ / Infuse 风格）：
 * - 顶部全出血可滑动 Hero 轮播舞台（双层构图：柔焦氛围底图 + 完整竖版海报，杜绝人物裁头）
 * - 品牌与搜索悬浮融合于顶部，零冗余顶栏留白
 * - 16:9 精致剧场「继续观看」横滑条（带进度条、单条清理与清空）
 * - 热榜专属 TOP 1-10 徽章 + 玻璃 Shimmer 骨架屏 + 滚到底自动翻页加载更多
 */
@Composable
internal fun PortraitHomeScreen(
    vm: MainViewModel,
    state: MainUiState,
    history: List<WatchHistoryItem>,
    bottomPadding: PaddingValues,
) {
    val p = LocalGlassPalette.current
    val gridState = rememberLazyGridState()
    val heroItems = remember(state.recommendItems) { state.recommendItems.take(5) }
    val isHotList = state.recommendSource == "hot-list"
    val shimmer = rememberGlassShimmerBrush()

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

    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(3),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomPadding.calculateBottomPadding() + 26.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. 顶部全出血沉浸轮播 Hero + 悬浮品牌与搜索栏
        item(span = { GridItemSpan(maxLineSpan) }) {
            PortraitHeroCarouselStage(
                vm = vm,
                state = state,
                heroItems = heroItems,
                shimmer = shimmer,
            )
        }

        // 2. 精致 16:9 继续观看剧场条（独立于分类筛选之外，逻辑清晰）
        if (history.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                ContinueWatchingTheaterRow(
                    vm = vm,
                    history = history,
                    modifier = Modifier.padding(horizontal = 14.dp),
                )
            }
        }

        // 3. 分类筛选区（分段器 + 刷新 + 横向子分类）
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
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
                    LiquidGlassBox(
                        shape = CircleShape,
                        subtle = true,
                        onClick = { vm.loadRecommendations() },
                        contentPadding = PaddingValues(8.dp),
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "刷新", tint = p.textSecondary, modifier = Modifier.size(16.dp))
                    }
                }
                SubCategoryStrip(vm = vm, state = state)
            }
        }

        // 4. 骨架屏 / 错误 / 3 列影院海报墙（左右通过单卡 padding 保持 14dp 齐边，同时允许 Hero 全出血）
        if (state.recommendLoading) {
            items(9) { idx ->
                val startPad = if (idx % 3 == 0) 14.dp else 0.dp
                val endPad = if (idx % 3 == 2) 14.dp else 0.dp
                PosterSkeletonCard(
                    shimmer = shimmer,
                    modifier = Modifier.padding(start = startPad, end = endPad),
                )
            }
        } else if (state.recommendError != null) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(modifier = Modifier.padding(horizontal = 14.dp)) {
                    RecommendErrorCard(vm = vm, state = state)
                }
            }
        } else {
            itemsIndexed(
                state.recommendItems,
                key = { idx, item -> "pg_${idx}_${item.id}_${item.title}" },
            ) { idx, item ->
                val startPad = if (idx % 3 == 0) 14.dp else 0.dp
                val endPad = if (idx % 3 == 2) 14.dp else 0.dp
                CinemaPosterCard(
                    title = item.title,
                    imageUrl = vm.resolveImageUrl(item.cover),
                    imageCandidates = vm.resolveImageCandidates(item.cover),
                    rating = item.rating,
                    rankNumber = if (isHotList && idx < 10) idx + 1 else null,
                    onClick = { vm.searchFromRecommendation(item.title) },
                    modifier = Modifier.padding(start = startPad, end = endPad),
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
}

@Composable
private fun PortraitHeroCarouselStage(
    vm: MainViewModel,
    state: MainUiState,
    heroItems: List<RecommendItem>,
    shimmer: Brush,
) {
    val p = LocalGlassPalette.current
    val stageHeight = 296.dp

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(stageHeight),
    ) {
        if (heroItems.isNotEmpty() && !state.recommendLoading) {
            val pagerState = rememberPagerState(pageCount = { heroItems.size })

            // 自动温和轮播（6 秒一帧，用户拖动时自动暂停）
            LaunchedEffect(heroItems.size, pagerState.isScrollInProgress) {
                if (heroItems.size > 1 && !pagerState.isScrollInProgress) {
                    delay(6_000)
                    val next = (pagerState.currentPage + 1) % heroItems.size
                    pagerState.animateScrollToPage(next)
                }
            }

            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val item = heroItems[page]
                val coverUrl = vm.resolveImageUrl(item.cover)
                PortraitHeroSlide(
                    item = item,
                    rankIndex = page + 1,
                    isHotList = state.recommendSource == "hot-list",
                    coverUrl = coverUrl,
                    onPlayClick = { vm.searchFromRecommendation(item.title) },
                )
            }

            // 底部极简动画胶囊指示点
            if (heroItems.size > 1) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    repeat(heroItems.size) { idx ->
                        val active = pagerState.currentPage == idx
                        val w by animateDpAsState(targetValue = if (active) 20.dp else 6.dp, label = "dotW")
                        Box(
                            modifier = Modifier
                                .height(5.dp)
                                .width(w)
                                .clip(CircleShape)
                                .background(if (active) p.accent else Color(0x55FFFFFF)),
                        )
                    }
                }
            }
        } else {
            // 首次加载时的柔和玻璃 Hero 骨架
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(shimmer),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, p.canvas))),
            )
        }

        // 悬浮透明顶栏：直接叠在 Hero 顶部，干净利落不占额外行高
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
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
                        shape = RoundedCornerShape(999.dp),
                        strong = true,
                        onClick = { vm.selectTab(MainDestination.SETTINGS) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Icon(Icons.Rounded.CloudDone, contentDescription = null, tint = p.success, modifier = Modifier.size(13.dp))
                            Text("云端已连", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
                LiquidGlassBox(
                    shape = CircleShape,
                    strong = true,
                    onClick = { vm.openVodSearch() },
                    contentPadding = PaddingValues(8.dp),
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
    val blurMod = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Modifier.blur(26.dp) else Modifier

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(onClick = onPlayClick),
    ) {
        // 底层：全出血柔焦氛围海报错位铺满，底部羽化无缝融入画布
        if (coverUrl.isNotBlank()) {
            AsyncImage(
                model = coverUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter,
                alpha = if (p.isDark) 0.58f else 0.42f,
                modifier = Modifier
                    .fillMaxSize()
                    .then(blurMod),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color(0x8807090F),
                        0.45f to Color(0x5507090F),
                        0.82f to p.canvas.copy(alpha = 0.88f),
                        1.0f to p.canvas,
                    )
                ),
        )

        // 前景双栏构图：左大标题 + 评分 + 主按钮，右高清完整 2:3 悬浮海报（永不裁头！）
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 30.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Text(
                        text = if (isHotList) "本周 TOP $rankIndex" else "精选焦点",
                        color = Color(0xFFBAE6FD),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0x4438BDF8))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                    if (!item.rating.isNullOrBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color(0x5507090F))
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                        ) {
                            Icon(Icons.Rounded.Star, contentDescription = null, tint = Color(0xFFFBBF24), modifier = Modifier.size(12.dp))
                            Text(item.rating, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Text(
                    text = item.title,
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.ExtraBold,
                    lineHeight = 27.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                LiquidButton(primary = true, compact = true, onClick = onPlayClick) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(17.dp))
                    Text("立即搜索播放", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                }
            }

            if (coverUrl.isNotBlank()) {
                val posterShape = RoundedCornerShape(14.dp)
                AsyncImage(
                    model = coverUrl,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 102.dp, height = 148.dp)
                        .glassOuterShadow(shape = posterShape, blurRadius = 14.dp, offsetY = 4.dp, color = Color(0xAA000000))
                        .clip(posterShape),
                )
            }
        }
    }
}
