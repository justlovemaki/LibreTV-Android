package com.libretv.android.ui.screens.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.libretv.android.data.model.DoubanCategories
import com.libretv.android.data.model.VodFavoriteItem
import com.libretv.android.data.model.WatchHistoryItem
import com.libretv.android.ui.theme.GlassConfirmDialog
import com.libretv.android.ui.theme.GlassIconButton
import com.libretv.android.ui.theme.GlassPillTab
import com.libretv.android.ui.theme.GlassSegmentedControl
import com.libretv.android.ui.theme.LiquidButton
import com.libretv.android.ui.theme.LiquidGlassBox
import com.libretv.android.ui.theme.LocalGlassPalette
import com.libretv.android.viewmodel.MainUiState
import com.libretv.android.viewmodel.MainViewModel

internal val HOT_LIST_TABS = listOf(
    "douban_movie_weekly" to "电影周榜",
    "douban_tv_chinese" to "华语剧集",
    "douban_tv_global" to "全球剧集",
    "douban_show_chinese" to "国内综艺",
    "douban_show_global" to "国外综艺",
    "baidu_teleplay" to "百度热播",
)

internal val WEEKDAYS = listOf(
    1 to "周一",
    2 to "周二",
    3 to "周三",
    4 to "周四",
    5 to "周五",
    6 to "周六",
    7 to "周日",
)

internal val SOURCE_SEGMENTS = listOf(
    "hot-list" to "热榜",
    "douban" to "豆瓣",
    "bangumi" to "新番",
)

@Composable
internal fun SubCategoryStrip(vm: MainViewModel, state: MainUiState) {
    val stripPad = PaddingValues(horizontal = 6.dp, vertical = 7.dp)
    when (state.recommendSource) {
        "hot-list" -> LazyRow(contentPadding = stripPad, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            items(HOT_LIST_TABS) { (id, label) ->
                GlassPillTab(label = label, selected = state.hotListId == id, onClick = { vm.setHotListId(id) })
            }
        }
        "douban" -> LazyRow(contentPadding = stripPad, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            item(key = "douban_type_toggle") {
                GlassPillTab(
                    label = if (state.doubanType == "movie") "电影 ▾" else "剧集 ▾",
                    selected = true,
                    onClick = { vm.setDoubanFilter(type = if (state.doubanType == "movie") "tv" else "movie") },
                )
            }
            items(
                items = DoubanCategories.tagsFor(state.doubanType),
                key = { tag -> "${state.doubanType}_$tag" },
            ) { tag ->
                GlassPillTab(label = tag, selected = state.doubanTag == tag, onClick = { vm.setDoubanFilter(tag = tag) })
            }
        }
        "bangumi" -> LazyRow(contentPadding = stripPad, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            items(WEEKDAYS) { (day, label) ->
                GlassPillTab(label = label, selected = state.bangumiWeekday == day, onClick = { vm.setBangumiWeekday(day) })
            }
        }
    }
}

/** 推荐首页双行筛选栏（热榜/豆瓣/新番分段器 + 刷新/搜索 + 子分类胶囊） */
@Composable
internal fun RecommendFilterBar(
    vm: MainViewModel,
    state: MainUiState,
    showSearchButton: Boolean,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val p = LocalGlassPalette.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (compact) 7.dp else 9.dp),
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
                if (showSearchButton) {
                    GlassIconButton(
                        size = 36.dp,
                        onClick = { vm.openVodSearch() },
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = "搜索", tint = p.textPrimary, modifier = Modifier.size(17.dp))
                    }
                }
            }
        }
        SubCategoryStrip(vm = vm, state = state)
    }
}

/** 滚动超过双行筛选栏后自动悬浮置顶的磨砂玻璃吸顶层 */
@Composable
internal fun FloatingStickyFilterOverlay(
    visible: Boolean,
    vm: MainViewModel,
    state: MainUiState,
    showSearchButton: Boolean,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(durationMillis = 120)),
        exit = fadeOut(animationSpec = tween(durationMillis = 100)),
        modifier = modifier,
    ) {
        LiquidGlassBox(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent(PointerEventPass.Final)
                        }
                    }
                },
            shape = RoundedCornerShape(18.dp),
            strong = true,
            contentPadding = PaddingValues(
                horizontal = if (compact) 8.dp else 10.dp,
                vertical = if (compact) 6.dp else 8.dp,
            ),
        ) {
            RecommendFilterBar(
                vm = vm,
                state = state,
                showSearchButton = showSearchButton,
                compact = compact,
            )
        }
    }
}

/** 精致剧场「继续观看」横向滑动条（竖屏与横屏共用，支持单条移除、一键清空与进度指示） */
@Composable
internal fun VodFavoritesRow(
    vm: MainViewModel,
    favorites: List<VodFavoriteItem>,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val p = LocalGlassPalette.current
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                Icons.Rounded.Bookmark,
                contentDescription = null,
                tint = Color(0xFFFBBF24),
                modifier = Modifier.size(if (compact) 15.dp else 16.dp),
            )
            Text(
                text = "追剧收藏 (${favorites.size})",
                color = p.textPrimary,
                fontSize = if (compact) 13.5.sp else 15.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            itemsIndexed(favorites, key = { idx, fav -> "fav_${idx}_${fav.sourceKey}_${fav.vodId}" }) { _, fav ->
                val cardW = if (compact) 118.dp else 132.dp
                val coverUrl = vm.resolveImageUrl(fav.cover)
                val shape = RoundedCornerShape(14.dp)
                val interaction = remember { MutableInteractionSource() }
                val isFocused by interaction.collectIsFocusedAsState()
                Column(
                    modifier = Modifier
                        .width(cardW)
                        .clip(shape)
                        .then(if (isFocused) Modifier.border(BorderStroke(1.8.dp, p.focusRing), shape) else Modifier)
                        .clickable(interactionSource = interaction, indication = null) { vm.openVodFromFavorite(fav) },
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 10f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (p.isDark) Color(0xFF141B2D) else Color(0xFFE2E8F0)),
                    ) {
                        if (coverUrl.isNotBlank()) {
                            AsyncImage(
                                model = coverUrl,
                                contentDescription = fav.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(5.dp)
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(Color(0x99020617))
                                .clickable { vm.removeVodFavorite(fav.title) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "取消收藏", tint = Color.White, modifier = Modifier.size(12.dp))
                        }
                        fav.remarks?.takeIf { it.isNotBlank() }?.let { r ->
                            Text(
                                text = r,
                                color = Color.White,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(5.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(Color(0xAA020617))
                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                    }
                    Text(
                        text = fav.title,
                        color = p.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** 精致剧场「继续观看」横向滑动条（竖屏与横屏共用，支持单条移除、一键清空与进度指示） */
@Composable
internal fun ContinueWatchingTheaterRow(
    vm: MainViewModel,
    history: List<WatchHistoryItem>,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val p = LocalGlassPalette.current
    var showClearConfirm by remember { mutableStateOf(false) }
    if (showClearConfirm) {
        GlassConfirmDialog(
            title = "清空观看历史",
            message = "确定要清空全部本地观看历史与续播进度吗？此操作不可恢复。",
            confirmText = "确认清空",
            onConfirm = { vm.clearWatchHistory() },
            onDismiss = { showClearConfirm = false },
        )
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(
                    Icons.Rounded.History,
                    contentDescription = null,
                    tint = p.accent,
                    modifier = Modifier.size(if (compact) 15.dp else 16.dp),
                )
                Text(
                    text = "继续观看",
                    color = p.textPrimary,
                    fontSize = if (compact) 13.5.sp else 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            LiquidGlassBox(
                shape = RoundedCornerShape(999.dp),
                subtle = true,
                onClick = { showClearConfirm = true },
                contentPadding = PaddingValues(horizontal = if (compact) 8.dp else 10.dp, vertical = if (compact) 3.dp else 4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = "清空记录", tint = p.textMuted, modifier = Modifier.size(13.dp))
                    Text("清空", color = p.textMuted, fontSize = if (compact) 11.sp else 11.5.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 12.dp),
        ) {
            itemsIndexed(history.take(20), key = { idx, item -> "cw_${idx}_${item.sourceKey}_${item.vodId}" }) { _, item ->
                ContinueWatchingTheaterCard(
                    item = item,
                    coverUrl = vm.resolveImageUrl(item.cover),
                    compact = compact,
                    onResume = { resumeFromHistory(vm, item) },
                    onRemove = { vm.removeWatchHistoryItem(item.sourceKey, item.vodId, item.title) },
                )
            }
        }
    }
}

@Composable
private fun ContinueWatchingTheaterCard(
    item: WatchHistoryItem,
    coverUrl: String,
    compact: Boolean,
    onResume: () -> Unit,
    onRemove: () -> Unit,
) {
    val p = LocalGlassPalette.current
    val epLabel = formatHistoryProgress(item)
    val playInteraction = remember { MutableInteractionSource() }
    val playFocused by playInteraction.collectIsFocusedAsState()
    val delInteraction = remember { MutableInteractionSource() }
    val delFocused by delInteraction.collectIsFocusedAsState()
    val cardShape = RoundedCornerShape(if (compact) 14.dp else 16.dp)

    // 外层容器不做整体 clickable，拆分为「左侧续播区」与「右侧独立删除按钮」两个平级焦点区，遥控器与触控都能精准点到删除！
    LiquidGlassBox(
        modifier = Modifier
            .width(if (compact) 192.dp else 222.dp)
            .height(if (compact) 68.dp else 94.dp)
            .then(
                if (playFocused) Modifier.border(BorderStroke(1.8.dp, p.focusRing), cardShape) else Modifier
            ),
        shape = cardShape,
        subtle = true,
    ) {
        // 底层柔和电影海报羽化氛围
        if (coverUrl.isNotBlank()) {
            AsyncImage(
                model = coverUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = if (p.isDark) 0.24f else 0.14f,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            0.0f to if (p.isDark) Color(0xCC090D16) else Color(0xE8FFFFFF),
                            0.7f to if (p.isDark) Color(0xB3090D16) else Color(0xD9FFFFFF),
                            1.0f to if (p.isDark) Color(0x99090D16) else Color(0xCCFFFFFF),
                        )
                    )
            )
        }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = if (compact) 8.dp else 10.dp, end = 6.dp, top = if (compact) 6.dp else 8.dp, bottom = if (compact) 7.dp else 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // 平级焦点区 1：主体续播点击区
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (playFocused) p.accentSoft else Color.Transparent)
                    .clickable(interactionSource = playInteraction, indication = null, onClick = onResume)
                    .padding(horizontal = 2.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(
                            width = if (compact) 42.dp else 50.dp,
                            height = if (compact) 56.dp else 68.dp,
                        )
                        .clip(RoundedCornerShape(if (compact) 8.dp else 10.dp))
                        .background(Color(0x22FFFFFF)),
                ) {
                    if (coverUrl.isNotBlank()) {
                        AsyncImage(
                            model = coverUrl,
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(if (compact) 20.dp else 22.dp)
                            .clip(CircleShape)
                            .background(Color(0xB307090F)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(if (compact) 12.dp else 14.dp),
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 3.dp),
                ) {
                    Text(
                        text = item.title,
                        color = p.textPrimary,
                        fontSize = if (compact) 12.sp else 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = epLabel,
                        color = p.accent,
                        fontSize = if (compact) 10.5.sp else 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = item.sourceName,
                        color = p.textMuted,
                        fontSize = if (compact) 9.5.sp else 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // 平级焦点区 2：独立大热区删除按钮（带清晰聚焦环与高亮底色）
            Box(
                modifier = Modifier
                    .size(if (compact) 30.dp else 32.dp)
                    .clip(CircleShape)
                    .background(if (delFocused) p.danger.copy(alpha = 0.28f) else Color(0x1EFFFFFF))
                    .then(
                        if (delFocused) Modifier.border(BorderStroke(1.5.dp, p.danger), CircleShape) else Modifier
                    )
                    .clickable(interactionSource = delInteraction, indication = null, onClick = onRemove),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = "移除记录",
                    tint = if (delFocused) p.danger else p.textSecondary,
                    modifier = Modifier.size(if (compact) 15.dp else 16.dp),
                )
            }
        }

        // 底部极细流光进度指示条
        val visualFraction = if (item.positionMs > 3_000L) {
            ((item.positionMs / 1000f) / 2700f).coerceIn(0.12f, 0.92f)
        } else 0.08f
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .height(2.5.dp)
                .background(Color(0x22FFFFFF)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(visualFraction)
                    .background(p.accent),
            )
        }
    }
}

/** 优雅玻璃流光骨架屏（Shimmer）：替代切换分类时的突兀空白转圈 */
@Composable
internal fun rememberGlassShimmerBrush(): Brush {
    val p = LocalGlassPalette.current
    val transition = rememberInfiniteTransition(label = "glassShimmer")
    val translate by transition.animateFloat(
        initialValue = -300f,
        targetValue = 900f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shimmerTranslate",
    )
    val base = if (p.isDark) Color(0x16FFFFFF) else Color(0x220F172A)
    val highlight = if (p.isDark) Color(0x2EFFFFFF) else Color(0x40FFFFFF)
    return Brush.linearGradient(
        colors = listOf(base, highlight, base),
        start = Offset(translate, 0f),
        end = Offset(translate + 280f, 220f),
    )
}

@Composable
internal fun PosterSkeletonCard(shimmer: Brush, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.68f)
                .clip(RoundedCornerShape(14.dp))
                .background(shimmer),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(0.76f)
                .height(11.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(shimmer),
        )
    }
}

@Composable
internal fun RecommendErrorCard(vm: MainViewModel, state: MainUiState) {
    val p = LocalGlassPalette.current
    LiquidGlassBox(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(20.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(state.recommendError ?: "加载失败", color = p.textSecondary, fontSize = 13.sp)
            LiquidButton(primary = true, compact = true, onClick = { vm.loadRecommendations() }) {
                Text("重试", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

internal fun resumeFromHistory(vm: MainViewModel, item: WatchHistoryItem) {
    vm.openVodFromHistory(item)
}

internal fun formatHistoryProgress(item: WatchHistoryItem): String {
    return if (item.positionMs > 3_000L) {
        val sec = item.positionMs / 1000L
        "${item.episodeName} · ${String.format("%02d:%02d", sec / 60, sec % 60)}"
    } else item.episodeName
}
