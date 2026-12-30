package com.libretv.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Movie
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
import com.libretv.android.ui.DeviceFormFactor
import com.libretv.android.ui.MainDestination
import com.libretv.android.ui.theme.GlassActionButton
import com.libretv.android.ui.theme.GlassChip
import com.libretv.android.ui.theme.GlassSurface
import com.libretv.android.ui.theme.LocalGlassPalette
import com.libretv.android.viewmodel.MainViewModel

private val HOT_LIST_TABS = listOf(
    "douban_movie_weekly" to "豆瓣电影周榜",
    "douban_tv_chinese" to "华语口碑剧",
    "douban_tv_global" to "全球口碑剧",
    "douban_show_chinese" to "国内口碑综艺",
    "douban_show_global" to "国外口碑综艺",
    "baidu_teleplay" to "百度热播剧",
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

@Composable
fun HomeScreen(
    vm: MainViewModel,
    formFactor: DeviceFormFactor,
    bottomPadding: PaddingValues,
) {
    val state by vm.uiState.collectAsState()
    val history by vm.watchHistory.collectAsState()
    val p = LocalGlassPalette.current

    val minCardWidth = when (formFactor) {
        DeviceFormFactor.TV -> 164.dp
        DeviceFormFactor.TABLET_OR_LANDSCAPE -> 144.dp
        DeviceFormFactor.PHONE_PORTRAIT -> 114.dp
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = minCardWidth),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = if (formFactor == DeviceFormFactor.TV) 24.dp else 14.dp,
            end = if (formFactor == DeviceFormFactor.TV) 24.dp else 14.dp,
            top = 14.dp,
            bottom = bottomPadding.calculateBottomPadding() + 20.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Header Banner
        item(span = { GridItemSpan(maxLineSpan) }) {
            GlassSurface(
                elevated = true,
                shape = RoundedCornerShape(22.dp),
                contentPadding = PaddingValues(16.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Brush.linearGradient(listOf(p.accent, p.accentSecondary))),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                            }
                            Column {
                                Text(
                                    text = "精选发现",
                                    color = p.textPrimary,
                                    fontSize = if (formFactor == DeviceFormFactor.TV) 22.sp else 19.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = "点击任意海报即可聚合搜索与播放",
                                    color = p.textMuted,
                                    fontSize = 12.sp,
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            GlassChip(
                                label = if (state.serverVerified) "LibreTV ${state.serverVersion.ifBlank { "在线" }}" else "本地独立模式",
                                selected = state.serverVerified,
                                onClick = { vm.selectTab(MainDestination.SETTINGS) },
                                leadingContent = {
                                    Icon(
                                        if (state.serverVerified) Icons.Rounded.CloudDone else Icons.Rounded.CloudOff,
                                        contentDescription = null,
                                        tint = if (state.serverVerified) p.success else p.textMuted,
                                        modifier = Modifier.size(14.dp),
                                    )
                                },
                            )
                            GlassSurface(
                                shape = CircleShape,
                                onClick = { vm.selectTab(MainDestination.VOD) },
                                contentPadding = PaddingValues(9.dp),
                            ) {
                                Icon(Icons.Rounded.Search, contentDescription = "搜索", tint = p.textPrimary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    // Primary recommendation source selector
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            GlassChip(
                                label = "影视热榜",
                                selected = state.recommendSource == "hot-list",
                                onClick = { vm.setRecommendSource("hot-list") },
                            )
                        }
                        item {
                            GlassChip(
                                label = "豆瓣分类",
                                selected = state.recommendSource == "douban",
                                onClick = { vm.setRecommendSource("douban") },
                            )
                        }
                        item {
                            GlassChip(
                                label = "新番放送",
                                selected = state.recommendSource == "bangumi",
                                onClick = { vm.setRecommendSource("bangumi") },
                            )
                        }
                        item {
                            GlassChip(
                                label = "刷新",
                                selected = false,
                                onClick = { vm.loadRecommendations() },
                                leadingContent = {
                                    Icon(Icons.Rounded.Refresh, contentDescription = null, tint = p.textSecondary, modifier = Modifier.size(14.dp))
                                },
                            )
                        }
                    }

                    // Secondary category chips
                    when (state.recommendSource) {
                        "hot-list" -> {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(HOT_LIST_TABS) { (id, label) ->
                                    GlassChip(
                                        label = label,
                                        selected = state.hotListId == id,
                                        onClick = { vm.setHotListId(id) },
                                    )
                                }
                            }
                        }
                        "douban" -> {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                item {
                                    GlassChip(
                                        label = "电影",
                                        selected = state.doubanType == "movie",
                                        onClick = { vm.setDoubanFilter(type = "movie") },
                                    )
                                }
                                item {
                                    GlassChip(
                                        label = "剧集",
                                        selected = state.doubanType == "tv",
                                        onClick = { vm.setDoubanFilter(type = "tv") },
                                    )
                                }
                                items(DOUBAN_TAGS) { tag ->
                                    GlassChip(
                                        label = tag,
                                        selected = state.doubanTag == tag,
                                        onClick = { vm.setDoubanFilter(tag = tag) },
                                    )
                                }
                            }
                        }
                        "bangumi" -> {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(WEEKDAYS) { (day, label) ->
                                    GlassChip(
                                        label = label,
                                        selected = state.bangumiWeekday == day,
                                        onClick = { vm.setBangumiWeekday(day) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Continue Watching Strip
        if (history.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Rounded.History, contentDescription = null, tint = p.accent, modifier = Modifier.size(18.dp))
                        Text("继续观看", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(history.take(10), key = { "${it.sourceKey}_${it.vodId}" }) { item ->
                            GlassSurface(
                                modifier = Modifier.width(210.dp),
                                shape = RoundedCornerShape(16.dp),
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
                                    )
                                },
                                contentPadding = PaddingValues(10.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    AsyncImage(
                                        model = vm.resolveImageUrl(item.cover),
                                        contentDescription = item.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(width = 46.dp, height = 62.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(Color(0x22FFFFFF)),
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.title,
                                            color = p.textPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Spacer(modifier = Modifier.height(3.dp))
                                        Text(
                                            text = "上次看到 ${item.episodeName}",
                                            color = p.accent,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = item.sourceName,
                                            color = p.textMuted,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Loading / Error / Poster Grid
        if (state.recommendLoading) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = p.accent)
                }
            }
        } else if (state.recommendError != null) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                GlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(20.dp),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(state.recommendError ?: "", color = p.textSecondary, fontSize = 13.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            GlassActionButton(primary = true, onClick = { vm.loadRecommendations() }) {
                                Text("重试", fontSize = 13.sp)
                            }
                            if (!state.serverVerified) {
                                GlassActionButton(onClick = { vm.selectTab(MainDestination.SETTINGS) }) {
                                    Text("连接 LibreTV", fontSize = 13.sp)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            items(state.recommendItems, key = { "${it.id}_${it.title}" }) { item ->
                RecommendPosterCard(
                    item = item,
                    imageUrl = vm.resolveImageUrl(item.cover),
                    onClick = { vm.searchFromRecommendation(item.title) },
                )
            }
        }
    }
}

@Composable
private fun RecommendPosterCard(
    item: RecommendItem,
    imageUrl: String,
    onClick: () -> Unit,
) {
    val p = LocalGlassPalette.current
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        onClick = onClick,
        focusScale = 1.05f,
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.70f)
                    .background(Color(0x1FFFFFFF)),
            ) {
                if (imageUrl.isNotBlank()) {
                    AsyncImage(
                        model = imageUrl,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        Icons.Rounded.Movie,
                        contentDescription = null,
                        tint = p.textMuted,
                        modifier = Modifier.align(Alignment.Center).size(32.dp),
                    )
                }

                // Bottom gradient scrim
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(listOf(Color.Transparent, Color(0xBB020617)))
                        )
                )

                // Rating glass pill
                if (!item.rating.isNullOrBlank()) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(7.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0xAA020617))
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(Icons.Rounded.Star, contentDescription = null, tint = Color(0xFFFBBF24), modifier = Modifier.size(12.dp))
                        Text(item.rating, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            Text(
                text = item.title,
                color = p.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            )
        }
    }
}
