package com.libretv.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.libretv.android.data.model.SearchResultItem
import com.libretv.android.data.model.WatchHistoryItem
import com.libretv.android.ui.AdaptiveMetrics
import com.libretv.android.ui.MainDestination
import com.libretv.android.ui.theme.CinemaPosterCard
import com.libretv.android.ui.theme.GlassPillTab
import com.libretv.android.ui.theme.GlassSegmentedControl
import com.libretv.android.ui.theme.LiquidButton
import com.libretv.android.ui.theme.LiquidGlassBox
import com.libretv.android.ui.theme.LocalGlassPalette
import com.libretv.android.viewmodel.MainUiState
import com.libretv.android.viewmodel.MainViewModel

private val HOT_LIST_TABS = listOf(
    "douban_movie_weekly" to "电影周榜",
    "douban_tv_chinese" to "华语剧集",
    "douban_tv_global" to "全球剧集",
    "douban_show_chinese" to "国内综艺",
    "douban_show_global" to "国外综艺",
    "baidu_teleplay" to "百度热播",
)

private val DOUBAN_TAGS = listOf("热门", "最新", "豆瓣高分", "华语", "欧美", "日本", "韩国", "动画", "科幻", "悬疑")

private val WEEKDAYS = listOf(
    1 to "周一",
    2 to "周二",
    3 to "周三",
    4 to "周四",
    5 to "周五",
    6 to "周六",
    7 to "周日",
)

private val SOURCE_SEGMENTS = listOf(
    "hot-list" to "热榜",
    "douban" to "豆瓣",
    "bangumi" to "新番",
)

@Composable
fun HomeScreen(
    vm: MainViewModel,
    metrics: AdaptiveMetrics,
    bottomPadding: PaddingValues,
) {
    val state by vm.uiState.collectAsState()
    val history by vm.watchHistory.collectAsState()

    if (metrics.isPortrait) {
        PortraitHomeLayout(vm = vm, state = state, history = history, bottomPadding = bottomPadding)
    } else {
        LandscapeAndTvHomeLayout(vm = vm, state = state, history = history, metrics = metrics)
    }
}

/**
 * 手机竖屏专属首页：
 * 发挥纵向沉浸浏览优势 —— 顶部全出血大片 Hero 焦点卡片 + 极简分段毛玻璃切换 + 3列纯净无外框海报瀑布流
 */
@Composable
private fun PortraitHomeLayout(
    vm: MainViewModel,
    state: MainUiState,
    history: List<WatchHistoryItem>,
    bottomPadding: PaddingValues,
) {
    val p = LocalGlassPalette.current
    val featured = state.recommendItems.firstOrNull()
    val gridItems = state.recommendItems

    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 14.dp,
            end = 14.dp,
            top = 8.dp,
            bottom = bottomPadding.calculateBottomPadding() + 24.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 顶部精简透明栏：品牌 + 状态微胶囊 + 搜索球
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "LibreTV",
                    color = p.textPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.5).sp,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LiquidGlassBox(
                        shape = RoundedCornerShape(999.dp),
                        subtle = true,
                        onClick = { vm.selectTab(MainDestination.SETTINGS) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Icon(
                                if (state.serverVerified) Icons.Rounded.CloudDone else Icons.Rounded.CloudOff,
                                contentDescription = null,
                                tint = if (state.serverVerified) p.success else p.textMuted,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = if (state.serverVerified) "云端已连" else "独立模式",
                                color = p.textSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                    LiquidGlassBox(
                        shape = CircleShape,
                        onClick = { vm.selectTab(MainDestination.VOD) },
                        contentPadding = PaddingValues(8.dp),
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = "搜索", tint = p.textPrimary, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // 沉浸式 Hero 推荐大片卡片（全宽 16:10，海报羽化 + 悬浮玻璃操作）
        if (featured != null && !state.recommendLoading) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                PortraitHeroCard(
                    item = featured,
                    imageUrl = vm.resolveImageUrl(featured.cover),
                    onPlayClick = { vm.searchFromRecommendation(featured.title) },
                )
            }
        }

        // 继续观看横向条：独立置于分类推荐区上方（不夹在标签和海报墙之间），支持单条删除与一键清空
        if (history.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                ContinueWatchingRow(vm = vm, history = history, cardWidthDp = 204)
            }
        }

        // 紧凑两行筛选：紧接其下即为对应分类的海报墙
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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

        // 加载 / 错误 / 3列无外框影院海报墙
        if (state.recommendLoading) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = p.accent, strokeWidth = 2.5.dp)
                }
            }
        } else if (state.recommendError != null) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                RecommendErrorCard(vm = vm, state = state)
            }
        } else {
            itemsIndexed(gridItems, key = { idx, item -> "g_${idx}_${item.id}_${item.title}" }) { _, item ->
                CinemaPosterCard(
                    title = item.title,
                    imageUrl = vm.resolveImageUrl(item.cover),
                    imageCandidates = vm.resolveImageCandidates(item.cover),
                    rating = item.rating,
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
                                text = if (state.recommendLoadingMore) "正在加载更多..." else "加载更多 (${gridItems.size})",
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
private fun PortraitHeroCard(
    item: RecommendItem,
    imageUrl: String,
    onPlayClick: () -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(238.dp)
            .clip(shape)
            .background(Color(0xFF121726))
            .border(0.8.dp, Color(0x38FFFFFF), shape),
    ) {
        if (imageUrl.isNotBlank()) {
            AsyncImage(
                model = imageUrl,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color(0x1407090F),
                        0.45f to Color(0x5507090F),
                        1.0f to Color(0xEB07090F),
                    )
                )
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "今日焦点",
                    color = Color(0xFFBAE6FD),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0x3338BDF8))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
                if (!item.rating.isNullOrBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Icon(Icons.Rounded.Star, contentDescription = null, tint = Color(0xFFFBBF24), modifier = Modifier.size(13.dp))
                        Text(item.rating, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Text(
                text = item.title,
                color = Color.White,
                fontSize = 21.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LiquidButton(primary = true, compact = true, onClick = onPlayClick) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(17.dp))
                    Text("立即搜索播放", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/**
 * 手机横屏 / 平板 / Android TV 专属首页：
 * 解决横屏纵高较矮的痛点 ——
 * 1. 顶栏压缩为单行 44dp（分段控制器 + 分类标签同排或极紧凑）；
 * 2. 采用 Apple TV+ 影院横向货架（Compact Split Hero + 横向大片卡片流），绝不把横屏塞成拥挤的小方块！
 */
@Composable
private fun LandscapeAndTvHomeLayout(
    vm: MainViewModel,
    state: MainUiState,
    history: List<WatchHistoryItem>,
    metrics: AdaptiveMetrics,
) {
    val p = LocalGlassPalette.current
    val featured = state.recommendItems.firstOrNull()
    val restItems = state.recommendItems
    val padH = if (metrics.isTv) 28.dp else 18.dp
    val posterWidth = when {
        metrics.isTv -> 152.dp
        metrics.isCompactHeight -> 114.dp
        else -> 136.dp
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = padH, vertical = if (metrics.isCompactHeight) 8.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(if (metrics.isCompactHeight) 12.dp else 18.dp),
    ) {
        // 单行极简顶栏（高度可控，横屏不挡内容）
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GlassSegmentedControl(
                    options = SOURCE_SEGMENTS,
                    selectedKey = state.recommendSource,
                    onSelect = vm::setRecommendSource,
                )
                Box(modifier = Modifier.weight(1f)) {
                    SubCategoryStrip(vm = vm, state = state)
                }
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
                    onClick = { vm.selectTab(MainDestination.VOD) },
                    contentPadding = PaddingValues(8.dp),
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = "搜索", tint = p.textPrimary, modifier = Modifier.size(16.dp))
                }
            }
        }

        // 横向紧凑 Split Hero 焦点横幅（左海报 + 右大字与操作，高度随横屏动态收缩）
        if (featured != null && !state.recommendLoading) {
            item {
                val heroHeight = when {
                    metrics.isTv -> 240.dp
                    metrics.isCompactHeight -> 158.dp
                    else -> 210.dp
                }
                val shape = RoundedCornerShape(22.dp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(heroHeight)
                        .clip(shape)
                        .background(Color(0xFF101522))
                        .border(0.8.dp, Color(0x30FFFFFF), shape),
                ) {
                    val coverUrl = vm.resolveImageUrl(featured.cover)
                    if (coverUrl.isNotBlank()) {
                        AsyncImage(
                            model = coverUrl,
                            contentDescription = featured.title,
                            contentScale = ContentScale.Crop,
                            alpha = 0.45f,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.horizontalGradient(
                                    0.0f to Color(0xF007090F),
                                    0.55f to Color(0xAA07090F),
                                    1.0f to Color(0x3307090F),
                                )
                            )
                    )
                    Row(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = if (state.serverVerified) "LibreTV 精选" else "热门推荐",
                                    color = Color(0xFF93C5FD),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                if (!featured.rating.isNullOrBlank()) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Icon(Icons.Rounded.Star, contentDescription = null, tint = Color(0xFFFBBF24), modifier = Modifier.size(13.dp))
                                        Text(featured.rating, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                            Text(
                                text = featured.title,
                                color = Color.White,
                                fontSize = if (metrics.isCompactHeight) 20.sp else 26.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                LiquidButton(primary = true, compact = metrics.isCompactHeight, onClick = { vm.searchFromRecommendation(featured.title) }) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Text("立即搜索播放", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                }
                                LiquidButton(compact = metrics.isCompactHeight, onClick = { vm.selectTab(MainDestination.IPTV) }) {
                                    Text("看电视直播", fontSize = 12.5.sp)
                                }
                            }
                        }
                        if (coverUrl.isNotBlank()) {
                            AsyncImage(
                                model = coverUrl,
                                contentDescription = featured.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .width(if (metrics.isCompactHeight) 92.dp else 132.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .border(0.8.dp, Color(0x44FFFFFF), RoundedCornerShape(14.dp)),
                            )
                        }
                    }
                }
            }
        }

        // 继续观看横向货架
        if (history.isNotEmpty()) {
            item {
                ContinueWatchingRow(vm = vm, history = history, cardWidthDp = 220)
            }
        }

        // 加载 / 错误 / 横向影院海报货架（分成两排优雅浏览，天然契合横屏与 TV 遥控器左右滑动！）
        if (state.recommendLoading) {
            item {
                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = p.accent, strokeWidth = 2.5.dp)
                }
            }
        } else if (state.recommendError != null) {
            item { RecommendErrorCard(vm = vm, state = state) }
        } else if (restItems.isNotEmpty()) {
            val firstRow = restItems.take(12)
            val secondRow = restItems.drop(12)
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("热门推荐", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        itemsIndexed(firstRow, key = { idx, item -> "r1_${idx}_${item.id}_${item.title}" }) { _, item ->
                            CinemaPosterCard(
                                title = item.title,
                                imageUrl = vm.resolveImageUrl(item.cover),
                                imageCandidates = vm.resolveImageCandidates(item.cover),
                                rating = item.rating,
                                onClick = { vm.searchFromRecommendation(item.title) },
                                modifier = Modifier.width(posterWidth),
                            )
                        }
                    }
                }
            }
            if (secondRow.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("更多精彩 (${secondRow.size})", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            if (state.recommendCanLoadMore) {
                                LiquidButton(
                                    compact = true,
                                    enabled = !state.recommendLoadingMore,
                                    onClick = { vm.loadMoreRecommendations() },
                                ) {
                                    Text(
                                        text = if (state.recommendLoadingMore) "加载中..." else "加载更多",
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            itemsIndexed(secondRow, key = { idx, item -> "r2_${idx}_${item.id}_${item.title}" }) { _, item ->
                                CinemaPosterCard(
                                    title = item.title,
                                    imageUrl = vm.resolveImageUrl(item.cover),
                                    imageCandidates = vm.resolveImageCandidates(item.cover),
                                    rating = item.rating,
                                    onClick = { vm.searchFromRecommendation(item.title) },
                                    modifier = Modifier.width(posterWidth),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SubCategoryStrip(vm: MainViewModel, state: MainUiState) {
    when (state.recommendSource) {
        "hot-list" -> LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            items(HOT_LIST_TABS) { (id, label) ->
                GlassPillTab(label = label, selected = state.hotListId == id, onClick = { vm.setHotListId(id) })
            }
        }
        "douban" -> LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            item {
                GlassPillTab(
                    label = if (state.doubanType == "movie") "电影 ▾" else "剧集 ▾",
                    selected = true,
                    onClick = { vm.setDoubanFilter(type = if (state.doubanType == "movie") "tv" else "movie") },
                )
            }
            items(DOUBAN_TAGS) { tag ->
                GlassPillTab(label = tag, selected = state.doubanTag == tag, onClick = { vm.setDoubanFilter(tag = tag) })
            }
        }
        "bangumi" -> LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            items(WEEKDAYS) { (day, label) ->
                GlassPillTab(label = label, selected = state.bangumiWeekday == day, onClick = { vm.setBangumiWeekday(day) })
            }
        }
    }
}

@Composable
private fun ContinueWatchingRow(
    vm: MainViewModel,
    history: List<WatchHistoryItem>,
    cardWidthDp: Int,
) {
    val p = LocalGlassPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Rounded.History, contentDescription = null, tint = p.accent, modifier = Modifier.size(16.dp))
                Text("继续观看", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
            LiquidGlassBox(
                shape = RoundedCornerShape(999.dp),
                subtle = true,
                onClick = { vm.clearWatchHistory() },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = "清空记录", tint = p.textMuted, modifier = Modifier.size(13.dp))
                    Text("清空", color = p.textMuted, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            itemsIndexed(history.take(10), key = { idx, item -> "h_${idx}_${item.sourceKey}_${item.vodId}" }) { _, item ->
                LiquidGlassBox(
                    modifier = Modifier.width(cardWidthDp.dp),
                    shape = RoundedCornerShape(16.dp),
                    subtle = true,
                    onClick = {
                        vm.selectTab(MainDestination.VOD)
                        vm.openVodDetail(
                            SearchResultItem(
                                sourceKey = item.sourceKey,
                                sourceName = item.sourceName,
                                sourceUrl = item.sourceUrl,
                                vodId = item.vodId,
                                name = item.title,
                                pic = item.cover,
                            ),
                            resumeEpisode = item.episodeIndex,
                            resumePositionMs = item.positionMs,
                        )
                    },
                    contentPadding = PaddingValues(9.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        AsyncImage(
                            model = vm.resolveImageUrl(item.cover),
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(width = 44.dp, height = 58.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0x18FFFFFF)),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.title, color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(modifier = Modifier.height(2.dp))
                            val epLabel = if (item.positionMs > 3_000L) {
                                val sec = item.positionMs / 1000L
                                "${item.episodeName} · ${String.format("%02d:%02d", sec / 60, sec % 60)}"
                            } else item.episodeName
                            Text(epLabel, color = p.accent, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(item.sourceName, color = p.textMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = "移除记录",
                            tint = p.textMuted,
                            modifier = Modifier
                                .align(Alignment.Top)
                                .size(16.dp)
                                .clip(CircleShape)
                                .clickable { vm.removeWatchHistoryItem(item.sourceKey, item.vodId) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RecommendErrorCard(vm: MainViewModel, state: MainUiState) {
    val p = LocalGlassPalette.current
    LiquidGlassBox(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(20.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(state.recommendError ?: "", color = p.textSecondary, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LiquidButton(primary = true, compact = true, onClick = { vm.loadRecommendations() }) {
                    Text("重试", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                }
                if (!state.serverVerified) {
                    LiquidButton(compact = true, onClick = { vm.selectTab(MainDestination.SETTINGS) }) {
                        Text("连接服务端", fontSize = 12.5.sp)
                    }
                }
            }
        }
    }
}
