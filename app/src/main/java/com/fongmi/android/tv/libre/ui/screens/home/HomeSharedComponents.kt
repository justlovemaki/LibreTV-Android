package com.fongmi.android.tv.libre.ui.screens.home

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
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.fongmi.android.tv.libre.data.model.AdultRecommendPolicy
import com.fongmi.android.tv.libre.data.model.DoubanCategories
import com.fongmi.android.tv.libre.data.model.VodFavoriteItem
import com.fongmi.android.tv.libre.data.model.WatchHistoryItem
import com.fongmi.android.tv.libre.domain.VodAggregator
import com.fongmi.android.tv.libre.ui.theme.GlassConfirmDialog
import com.fongmi.android.tv.libre.ui.theme.GlassIconButton
import com.fongmi.android.tv.libre.ui.theme.GlassModalDialog
import com.fongmi.android.tv.libre.ui.theme.GlassPillTab
import com.fongmi.android.tv.libre.ui.theme.GlassSegmentedControl
import com.fongmi.android.tv.libre.ui.theme.LiquidButton
import com.fongmi.android.tv.libre.ui.theme.LiquidGlassBox
import com.fongmi.android.tv.libre.ui.theme.LocalGlassPalette
import com.fongmi.android.tv.libre.viewmodel.HomeUiState
import com.fongmi.android.tv.libre.viewmodel.MainViewModel
import com.fongmi.android.tv.libre.viewmodel.VodFavoritesCoordinator
import kotlinx.coroutines.delay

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

internal val HONGGUO_RANK_TABS = listOf(
    "hot-drama" to "综合热播",
    "hot-real-drama" to "真人热播",
    "hot-comic-drama" to "漫剧热播",
    "hot-ai-drama" to "AI剧热播",
)

internal val HG_RANK_TABS = listOf(
    "hot" to "热播榜",
    "recommend" to "推荐榜",
    "potential" to "潜力榜",
    "videos_hot" to "热门推荐",
    "videos_new" to "最近上新",
)

internal val JAVRANKING_TABS = listOf(
    "all" to "综合总榜",
    "recent" to "近期热门",
    "censored" to "有码榜",
    "uncensored" to "无码榜",
    "fc2" to "FC2榜",
    "western" to "欧美榜",
)

internal val JAVBUS_TABS = listOf(
    "censored" to "有码最新",
    "uncensored" to "无码最新",
)

internal val SOURCE_SEGMENTS_DEFAULT = listOf(
    "hot-list" to "热榜",
    "douban" to "豆瓣",
    "bangumi" to "新番",
    "hongguo" to "红果",
)

internal val SOURCE_SEGMENTS_WITH_ADULT = SOURCE_SEGMENTS_DEFAULT + listOf(
    "hg-rank" to "黄果",
    "javranking" to "JavRank",
    "javbus" to "JavBus",
)

@Composable
internal fun SubCategoryStrip(vm: MainViewModel, state: HomeUiState) {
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
        "hongguo" -> LazyRow(contentPadding = stripPad, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            items(HONGGUO_RANK_TABS) { (id, label) ->
                GlassPillTab(label = label, selected = state.hongguoRankId == id, onClick = { vm.setHongguoRankId(id) })
            }
        }
        "hg-rank" -> if (state.showAdultRecommendSources) {
            LazyRow(contentPadding = stripPad, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                items(HG_RANK_TABS) { (id, label) ->
                    GlassPillTab(label = label, selected = state.hgRankId == id, onClick = { vm.setHgRankId(id) })
                }
            }
        }
        "javranking" -> if (state.showAdultRecommendSources) {
            LazyRow(contentPadding = stripPad, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                items(JAVRANKING_TABS) { (id, label) ->
                    GlassPillTab(label = label, selected = state.javRankingTabId == id, onClick = { vm.setJavRankingTabId(id) })
                }
            }
        }
        "javbus" -> if (state.showAdultRecommendSources) {
            LazyRow(contentPadding = stripPad, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                items(JAVBUS_TABS) { (id, label) ->
                    GlassPillTab(label = label, selected = state.javBusTabId == id, onClick = { vm.setJavBusTabId(id) })
                }
            }
        }
    }
}

/** 推荐首页双行筛选栏（热榜/豆瓣/新番分段器 + 刷新/搜索 + 子分类胶囊） */
@Composable
internal fun RecommendFilterBar(
    vm: MainViewModel,
    state: HomeUiState,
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
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val segments = if (state.showAdultRecommendSources) SOURCE_SEGMENTS_WITH_ADULT else SOURCE_SEGMENTS_DEFAULT
            val activeSourceKey = AdultRecommendPolicy.sanitizeRecommendSource(
                rawSource = state.recommendSource,
                filterAdult = state.filterAdult,
                hasAdultVodSource = state.hasAdultVodSource,
            )
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassSegmentedControl(
                    options = segments,
                    selectedKey = activeSourceKey,
                    onSelect = vm::setRecommendSource,
                )
            }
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
    state: HomeUiState,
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

/** 追剧收藏横向滑动条（支持追更检测、未看角标、观看进度融合、置顶与 TV 遥控器平级焦点接力） */
@Composable
internal fun VodFavoritesRow(
    vm: MainViewModel,
    favorites: List<VodFavoriteItem>,
    history: List<WatchHistoryItem>,
    isChecking: Boolean = false,
    checkProgress: String = "",
    firstItemFocusRequester: FocusRequester? = null,
    onRowEmptied: () -> Unit = {},
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val p = LocalGlassPalette.current
    val listState = rememberLazyListState()
    val displayFavorites = remember(favorites) {
        favorites.distinctBy { VodAggregator.normalizeTitle(it.title) }
    }
    val displayKeys = remember(displayFavorites) {
        displayFavorites.map { VodAggregator.normalizeTitle(it.title) }
    }
    val itemFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    var pendingFocusKey by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(displayKeys) {
        val valid = displayKeys.toSet()
        itemFocusRequesters.keys.retainAll(valid)
    }

    val historyByExactKey = remember(history) {
        buildMap<String, WatchHistoryItem> {
            history.forEach { item ->
                putIfAbsent("${item.sourceKey}::${item.vodId}", item)
            }
        }
    }
    val historyByTitle = remember(history) {
        buildMap<String, WatchHistoryItem> {
            history.forEach { item ->
                putIfAbsent(VodAggregator.normalizeTitle(item.title), item)
            }
        }
    }
    fun matchHistory(fav: VodFavoriteItem): WatchHistoryItem? {
        return historyByExactKey["${fav.sourceKey}::${fav.vodId}"]
            ?: historyByTitle[VodAggregator.normalizeTitle(fav.title)]
    }
    val updateCount = remember(displayFavorites, historyByExactKey, historyByTitle) {
        displayFavorites.count { fav ->
            val hist = matchHistory(fav)
            VodFavoritesCoordinator.computeDisplayProgress(fav, hist).hasUnwatched
        }
    }
    var actionTarget by remember { mutableStateOf<VodFavoriteItem?>(null) }
    var confirmRemoveTarget by remember { mutableStateOf<VodFavoriteItem?>(null) }

    // 弹窗关闭或列表增删/重排后，将 TV 遥控器焦点稳稳交接给目标卡片（等待 Dialog 窗口退场交还窗口焦点，绝不跳回页面顶部）
    LaunchedEffect(pendingFocusKey, displayKeys, actionTarget, confirmRemoveTarget) {
        val targetKey = pendingFocusKey ?: return@LaunchedEffect
        if (actionTarget != null || confirmRemoveTarget != null) return@LaunchedEffect
        val targetIdx = displayKeys.indexOf(targetKey)
        if (targetIdx < 0) {
            if (displayKeys.isEmpty()) pendingFocusKey = null
            return@LaunchedEffect
        }
        val visible = listState.layoutInfo.visibleItemsInfo.any { it.index == targetIdx }
        if (!visible) {
            runCatching { listState.animateScrollToItem(targetIdx) }
        }
        withFrameNanos {}
        runCatching { itemFocusRequesters[targetKey]?.requestFocus() }
        // Dialog 关闭后部分 Android TV 系统会延迟 1~2 帧归还主窗口焦点，补做一次兜底聚焦确保不丢失
        delay(80)
        runCatching { itemFocusRequesters[targetKey]?.requestFocus() }
        pendingFocusKey = null
    }

    actionTarget?.let { target ->
        val targetKey = VodAggregator.normalizeTitle(target.title)
        val matchedHist = matchHistory(target)
        VodFavoriteActionDialog(
            fav = target,
            matchedHistory = matchedHist,
            onPlay = {
                actionTarget = null
                vm.openVodFromFavorite(target)
            },
            onTogglePin = {
                pendingFocusKey = targetKey
                actionTarget = null
                vm.togglePinVodFavorite(target.title)
            },
            onCheckUpdate = {
                pendingFocusKey = targetKey
                actionTarget = null
                vm.checkVodFavoritesUpdates(force = true, singleTitle = target.title)
            },
            onSearchAllSources = {
                actionTarget = null
                vm.searchFromRecommendation(target.title)
            },
            onRequestRemove = {
                actionTarget = null
                confirmRemoveTarget = target
            },
            onDismiss = {
                pendingFocusKey = targetKey
                actionTarget = null
            },
        )
    }

    confirmRemoveTarget?.let { target ->
        val targetKey = VodAggregator.normalizeTitle(target.title)
        GlassConfirmDialog(
            title = "取消追剧收藏",
            message = "确定要将《${target.title}》从追剧收藏中移除吗？本地观看历史仍会保留。",
            confirmText = "确认移除",
            onConfirm = {
                val idx = displayKeys.indexOf(targetKey)
                val neighborKey = when {
                    displayKeys.size <= 1 -> null
                    idx in 0 until displayKeys.lastIndex -> displayKeys[idx + 1]
                    idx > 0 -> displayKeys[idx - 1]
                    else -> displayKeys.firstOrNull { it != targetKey }
                }
                confirmRemoveTarget = null
                if (neighborKey != null) {
                    pendingFocusKey = neighborKey
                } else {
                    onRowEmptied()
                }
                vm.removeVodFavorite(target.title)
            },
            onDismiss = {
                pendingFocusKey = targetKey
                confirmRemoveTarget = null
            },
        )
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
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
                    text = "追剧收藏 (${displayFavorites.size})",
                    color = p.textPrimary,
                    fontSize = if (compact) 13.5.sp else 15.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (updateCount > 0) {
                    Text(
                        text = "${updateCount}部更新",
                        color = Color(0xFFFFFBEB),
                        fontSize = if (compact) 10.sp else 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0xFFD97706))
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
            LiquidGlassBox(
                shape = RoundedCornerShape(999.dp),
                subtle = true,
                onClick = { vm.checkVodFavoritesUpdates(force = true) },
                contentPadding = PaddingValues(horizontal = if (compact) 8.dp else 10.dp, vertical = if (compact) 3.dp else 4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (isChecking) {
                        CircularProgressIndicator(
                            color = p.accent,
                            trackColor = Color.Transparent,
                            strokeWidth = 1.6.dp,
                            modifier = Modifier.size(12.dp),
                        )
                    } else {
                        Icon(
                            Icons.Rounded.Refresh,
                            contentDescription = "检查追更",
                            tint = p.accent,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                    Text(
                        text = if (isChecking) checkProgress.ifBlank { "检查中..." } else "检查追更",
                        color = if (isChecking) p.accent else p.textMuted,
                        fontSize = if (compact) 11.sp else 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
        LazyRow(
            state = listState,
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 12.dp),
        ) {
            itemsIndexed(displayFavorites, key = { _, fav -> "fav_${VodAggregator.normalizeTitle(fav.title)}" }) { idx, fav ->
                val normKey = VodAggregator.normalizeTitle(fav.title)
                val cardRequester = remember(normKey) {
                    itemFocusRequesters.getOrPut(normKey) { FocusRequester() }
                }
                val matchedHist = matchHistory(fav)
                VodFavoriteCard(
                    fav = fav,
                    matchedHistory = matchedHist,
                    coverUrl = vm.resolveImageUrl(fav.cover ?: matchedHist?.cover),
                    playFocusRequester = cardRequester,
                    extraFocusRequester = if (idx == 0) firstItemFocusRequester else null,
                    onPlay = { vm.openVodFromFavorite(fav) },
                    onMoreActions = { actionTarget = fav },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VodFavoriteCard(
    fav: VodFavoriteItem,
    matchedHistory: WatchHistoryItem?,
    coverUrl: String,
    playFocusRequester: FocusRequester,
    extraFocusRequester: FocusRequester? = null,
    onPlay: () -> Unit,
    onMoreActions: () -> Unit,
) {
    val p = LocalGlassPalette.current
    // 竖屏与 TV/横屏保持完全一致的卡片宽度、16:9 比例与字号，杜绝横屏窄卡截断「看到第X集 · 差N集」造成两端显示不一致
    val cardW = 168.dp
    val cardShape = RoundedCornerShape(14.dp)
    val playInteraction = remember { MutableInteractionSource() }
    val playFocused by playInteraction.collectIsFocusedAsState()
    val moreInteraction = remember { MutableInteractionSource() }
    val moreFocused by moreInteraction.collectIsFocusedAsState()

    val prog = remember(fav, matchedHistory) {
        VodFavoritesCoordinator.computeDisplayProgress(fav, matchedHistory)
    }
    val watchedNum = prog.watchedNum
    val latestNum = prog.latestNum
    val diffCount = prog.diffCount
    val hasUnwatched = prog.hasUnwatched
    val progressLabel = when {
        watchedNum > 0 && diffCount > 0 -> "看到第${watchedNum}集 · 差${diffCount}集"
        watchedNum > 0 && latestNum > 0 && diffCount == 0 -> "已追至最新 · 第${watchedNum}集"
        watchedNum > 0 -> "看到第${watchedNum}集"
        latestNum > 0 -> "尚未观看 · 更新至${latestNum}集"
        else -> fav.sourceName.ifBlank { "尚未观看" }
    }
    val statusBadge = when {
        latestNum > 0 -> "最新第${latestNum}集"
        !fav.remarks.isNullOrBlank() -> fav.remarks
        !fav.latestEpisodeName.isNullOrBlank() -> fav.latestEpisodeName
        else -> null
    }
    val progressFraction = when {
        latestNum > 0 && watchedNum > 0 -> (watchedNum.toFloat() / latestNum.toFloat()).coerceIn(0.04f, 1f)
        matchedHistory != null && matchedHistory.durationMs > 0L && matchedHistory.positionMs > 0L ->
            (matchedHistory.positionMs.toFloat() / matchedHistory.durationMs.toFloat()).coerceIn(0.02f, 1f)
        else -> 0f
    }

    // 平级焦点拆分：卡片主体（封面+标题）为焦点区 1，右下独立操作按钮为焦点区 2，杜绝嵌套抢焦点和误删
    LiquidGlassBox(
        modifier = Modifier
            .width(cardW)
            .then(
                if (playFocused) Modifier.border(BorderStroke(1.8.dp, p.focusRing), cardShape) else Modifier
            ),
        shape = cardShape,
        subtle = true,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // 平级焦点区 1：封面点击/长按直接续播或呼出菜单
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp))
                    .background(if (p.isDark) Color(0xFF141B2D) else Color(0xFFE2E8F0))
                    .focusRequester(playFocusRequester)
                    .then(if (extraFocusRequester != null) Modifier.focusRequester(extraFocusRequester) else Modifier)
                    .combinedClickable(
                        interactionSource = playInteraction,
                        indication = null,
                        onClick = onPlay,
                        onLongClick = onMoreActions,
                    ),
            ) {
                if (coverUrl.isNotBlank()) {
                    AsyncImage(
                        model = coverUrl,
                        contentDescription = fav.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                // 左上角：差集更新角标（真实最新集号 - 真实已看集号） / 置顶角标
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(5.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (hasUnwatched) {
                        Text(
                            text = if (diffCount > 0) "更新 +$diffCount" else "有更新",
                            color = Color.White,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xF0EA580C))
                                .padding(horizontal = 5.5.dp, vertical = 1.5.dp),
                        )
                    }
                    if (fav.pinned) {
                        Box(
                            modifier = Modifier
                                .size(19.dp)
                                .clip(CircleShape)
                                .background(Color(0xCC0284C7)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Rounded.PushPin,
                                contentDescription = "已置顶",
                                tint = Color.White,
                                modifier = Modifier.size(11.dp),
                            )
                        }
                    }
                }
                // 右下角：最新集数 / 备注
                statusBadge?.let { badge ->
                    Text(
                        text = badge,
                        color = Color.White,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(start = 6.dp, end = 5.dp, bottom = 6.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(Color(0xB8020617))
                            .padding(horizontal = 5.dp, vertical = 1.5.dp),
                    )
                }
                // 底部极细追剧进度条
                if (progressFraction > 0f) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(2.5.dp)
                            .background(Color(0x33FFFFFF)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(progressFraction)
                                .background(if (hasUnwatched) Color(0xFFF59E0B) else p.accent),
                        )
                    }
                }
            }

            // 底部信息行：左标题与进度（非聚焦冗余区，点击也触发续播） + 右独立焦点区 2（管理菜单）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 5.dp, top = 6.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .focusProperties { canFocus = false }
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onPlay),
                    verticalArrangement = Arrangement.spacedBy(1.5.dp),
                ) {
                    Text(
                        text = fav.title,
                        color = p.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = progressLabel,
                        color = if (hasUnwatched) Color(0xFFF59E0B) else if (watchedNum > 0) p.accent else p.textMuted,
                        fontSize = 10.5.sp,
                        fontWeight = if (hasUnwatched || watchedNum > 0) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(if (moreFocused) p.accentSoft else Color(0x14FFFFFF))
                        .then(
                            if (moreFocused) Modifier.border(BorderStroke(1.5.dp, p.focusRing), CircleShape) else Modifier
                        )
                        .clickable(interactionSource = moreInteraction, indication = null, onClick = onMoreActions),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.MoreVert,
                        contentDescription = "追剧操作",
                        tint = if (moreFocused) p.accent else p.textSecondary,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun VodFavoriteActionDialog(
    fav: VodFavoriteItem,
    matchedHistory: WatchHistoryItem?,
    onPlay: () -> Unit,
    onTogglePin: () -> Unit,
    onCheckUpdate: () -> Unit,
    onSearchAllSources: () -> Unit,
    onRequestRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalGlassPalette.current
    val prog = remember(fav, matchedHistory) {
        VodFavoritesCoordinator.computeDisplayProgress(fav, matchedHistory)
    }
    val summaryParts = buildList {
        if (fav.sourceName.isNotBlank()) add("片源：${fav.sourceName}")
        if (prog.watchedNum > 0 && prog.latestNum > 0) {
            if (prog.diffCount > 0) {
                add("看到第${prog.watchedNum}集 / 最新第${prog.latestNum}集（差${prog.diffCount}集）")
            } else {
                add("已追至最新第${prog.watchedNum}集")
            }
        } else if (prog.watchedNum > 0) {
            add("看到第${prog.watchedNum}集")
        } else if (prog.latestNum > 0) {
            add("更新至第${prog.latestNum}集")
        } else {
            fav.remarks?.takeIf { it.isNotBlank() }?.let { add(it) }
        }
    }

    GlassModalDialog(
        title = fav.title,
        onDismiss = onDismiss,
        scrollable = false,
    ) {
        if (summaryParts.isNotEmpty()) {
            Text(
                text = summaryParts.joinToString(" · "),
                color = p.textSecondary,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LiquidButton(primary = true, onClick = onPlay, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(17.dp))
                Text(if (prog.watchedNum > 0) "继续观看（第${prog.watchedNum}集）" else "立即播放", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LiquidButton(onClick = onTogglePin, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.PushPin, contentDescription = null, modifier = Modifier.size(15.dp))
                    Text(if (fav.pinned) "取消置顶" else "置顶追剧", fontSize = 12.5.sp)
                }
                LiquidButton(onClick = onCheckUpdate, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                    Text("检查更新", fontSize = 12.5.sp)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LiquidButton(onClick = onSearchAllSources, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(15.dp))
                    Text("全源换源", fontSize = 12.5.sp)
                }
                LiquidButton(danger = true, onClick = onRequestRemove, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(15.dp))
                    Text("取消收藏", fontSize = 12.5.sp)
                }
            }
        }
    }
}

/** 精致剧场「继续观看」横向滑动条（竖屏与横屏共用，支持稳定 Key 与 TV 遥控器删除焦点接力，删除绝不跳回顶部） */
@Composable
internal fun ContinueWatchingTheaterRow(
    vm: MainViewModel,
    history: List<WatchHistoryItem>,
    firstItemFocusRequester: FocusRequester? = null,
    onRowEmptied: () -> Unit = {},
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val p = LocalGlassPalette.current
    val listState = rememberLazyListState()
    val displayHistory = remember(history) {
        history.take(20).distinctBy { "${it.sourceKey}_${it.vodId}" }
    }
    val displayKeys = remember(displayHistory) {
        displayHistory.map { "${it.sourceKey}_${it.vodId}" }
    }
    val itemFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    val clearBtnFocusRequester = remember { FocusRequester() }
    var pendingFocusKey by remember { mutableStateOf<String?>(null) }
    var restoreClearBtnFocus by remember { mutableStateOf(false) }

    LaunchedEffect(displayKeys) {
        val valid = displayKeys.toSet()
        itemFocusRequesters.keys.retainAll(valid)
    }

    var showClearConfirm by remember { mutableStateOf(false) }

    // 异步兜底焦点恢复：确保列表重排/删除或清空弹窗取消后焦点精确停在相邻卡片，不会跳回页面顶部
    LaunchedEffect(pendingFocusKey, displayKeys, showClearConfirm) {
        val targetKey = pendingFocusKey ?: return@LaunchedEffect
        if (showClearConfirm) return@LaunchedEffect
        val targetIdx = displayKeys.indexOf(targetKey)
        if (targetIdx < 0) {
            if (displayKeys.isEmpty()) pendingFocusKey = null
            return@LaunchedEffect
        }
        val visible = listState.layoutInfo.visibleItemsInfo.any { it.index == targetIdx }
        if (!visible) {
            runCatching { listState.animateScrollToItem(targetIdx) }
        }
        withFrameNanos {}
        runCatching { itemFocusRequesters[targetKey]?.requestFocus() }
        delay(50)
        runCatching { itemFocusRequesters[targetKey]?.requestFocus() }
        pendingFocusKey = null
    }

    LaunchedEffect(restoreClearBtnFocus, showClearConfirm) {
        if (!restoreClearBtnFocus || showClearConfirm) return@LaunchedEffect
        withFrameNanos {}
        delay(60)
        runCatching { clearBtnFocusRequester.requestFocus() }
        restoreClearBtnFocus = false
    }

    if (showClearConfirm) {
        GlassConfirmDialog(
            title = "清空观看历史",
            message = "确定要清空全部本地观看历史与续播进度吗？此操作不可恢复。",
            confirmText = "确认清空",
            onConfirm = {
                showClearConfirm = false
                onRowEmptied()
                vm.clearWatchHistory()
            },
            onDismiss = {
                showClearConfirm = false
                restoreClearBtnFocus = true
            },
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
                modifier = Modifier.focusRequester(clearBtnFocusRequester),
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
            state = listState,
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 12.dp),
        ) {
            itemsIndexed(displayHistory, key = { _, item -> "cw_${item.sourceKey}_${item.vodId}" }) { idx, item ->
                val itemKey = "${item.sourceKey}_${item.vodId}"
                val cardRequester = remember(itemKey) {
                    itemFocusRequesters.getOrPut(itemKey) { FocusRequester() }
                }
                ContinueWatchingTheaterCard(
                    item = item,
                    coverUrl = vm.resolveImageUrl(item.cover),
                    compact = compact,
                    playFocusRequester = cardRequester,
                    extraFocusRequester = if (idx == 0) firstItemFocusRequester else null,
                    onResume = { resumeFromHistory(vm, item) },
                    onRemove = {
                        // 删除前同步先将焦点平稳移交到相邻卡片（配合稳定 key 节点原地复用，连 1 帧都不会跳回顶部！）
                        val curIdx = displayKeys.indexOf(itemKey)
                        val neighborKey = when {
                            displayKeys.size <= 1 -> null
                            curIdx in 0 until displayKeys.lastIndex -> displayKeys[curIdx + 1]
                            curIdx > 0 -> displayKeys[curIdx - 1]
                            else -> displayKeys.firstOrNull { it != itemKey }
                        }
                        if (neighborKey != null) {
                            runCatching { itemFocusRequesters[neighborKey]?.requestFocus() }
                            pendingFocusKey = neighborKey
                        } else {
                            onRowEmptied()
                        }
                        vm.removeWatchHistoryItem(item.sourceKey, item.vodId, item.title)
                    },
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
    playFocusRequester: FocusRequester,
    extraFocusRequester: FocusRequester? = null,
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
                    .focusRequester(playFocusRequester)
                    .then(if (extraFocusRequester != null) Modifier.focusRequester(extraFocusRequester) else Modifier)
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

        // 底部极细流光进度指示条（按实际保存的 durationMs 与播放页 1:1 严格对齐；兼容旧记录兜底估算）
        val visualFraction = when {
            item.durationMs > 0L && item.positionMs > 0L ->
                (item.positionMs.toFloat() / item.durationMs.toFloat()).coerceIn(0.02f, 1f)
            item.durationMs > 0L -> 0f
            item.positionMs > 3_000L ->
                ((item.positionMs / 1000f) / 2700f).coerceIn(0.05f, 0.95f)
            else -> 0f
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .height(2.5.dp)
                .background(Color(0x22FFFFFF)),
        ) {
            if (visualFraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(visualFraction)
                        .background(p.accent),
                )
            }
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
internal fun RecommendErrorCard(vm: MainViewModel, state: HomeUiState) {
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
