package com.fongmi.android.tv.libre.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fongmi.android.tv.libre.data.model.AdultRecommendPolicy
import com.fongmi.android.tv.libre.data.model.DownloadStatus
import com.fongmi.android.tv.libre.data.model.PlayRouteGroup
import com.fongmi.android.tv.libre.data.model.SearchResultItem
import com.fongmi.android.tv.libre.data.model.SourceConfig
import com.fongmi.android.tv.libre.data.model.VodSourceSpeedOutcome
import com.fongmi.android.tv.libre.domain.EpisodeLabelFormatter
import com.fongmi.android.tv.libre.domain.VodAggregator
import com.fongmi.android.tv.libre.domain.VodPreferenceResolver
import com.fongmi.android.tv.libre.ui.AdaptiveMetrics
import com.fongmi.android.tv.libre.ui.player.GlassVideoPlayer
import com.fongmi.android.tv.libre.ui.screens.settings.BatchDownloadDialog
import com.fongmi.android.tv.libre.ui.screens.vod.SearchResultSuggestionStrip
import com.fongmi.android.tv.libre.ui.screens.vod.TvBoxSearchHub
import com.fongmi.android.tv.libre.ui.theme.CinemaPosterCard
import com.fongmi.android.tv.libre.ui.theme.EpisodeTileButton
import com.fongmi.android.tv.libre.ui.theme.GlassIconButton
import com.fongmi.android.tv.libre.ui.theme.GlassModalDialog
import com.fongmi.android.tv.libre.ui.theme.GlassPillTab
import com.fongmi.android.tv.libre.ui.theme.GlassSegmentedControl
import com.fongmi.android.tv.libre.ui.theme.GlassTextField
import com.fongmi.android.tv.libre.ui.theme.LiquidButton
import com.fongmi.android.tv.libre.ui.theme.LiquidGlassBox
import com.fongmi.android.tv.libre.ui.theme.LocalGlassPalette
import com.fongmi.android.tv.libre.viewmodel.MainViewModel

@Composable
fun VodScreen(
    vm: MainViewModel,
    metrics: AdaptiveMetrics,
    bottomPadding: PaddingValues,
    onEnterPip: (() -> Unit)? = null,
) {
    val state by vm.vodUiState.collectAsState()
    val allVodSources by vm.allVodSources.collectAsState()
    val disabledKeys by vm.disabledVodKeys.collectAsState()
    val vodGroups by vm.vodGroups.collectAsState()
    val vodSourceHitCounts by vm.vodSourceHitCounts.collectAsState()
    val vodAllGroupCount by vm.vodAllGroupCount.collectAsState()
    val searchHistory by vm.searchHistory.collectAsState()
    val downloadTasks by vm.downloadTasks.collectAsState()
    val activeDlCount = downloadTasks.count { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED }
    val p = LocalGlassPalette.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val runSearch: (String?, Boolean) -> Unit = { kw, forceRaw ->
        keyboardController?.hide()
        focusManager.clearFocus()
        vm.searchVod(keywordOverride = kw, forceRaw = forceRaw)
    }
    // 提升到详情页分支之外，进入视频详情再回退时保留所选源标签横向滚动位置与结果网格位置
    val sourceFilterListState = rememberLazyListState()
    val resultGridState = rememberLazyGridState()

    if (state.selectedVodItem != null) {
        VodDetailScreen(vm = vm, metrics = metrics, bottomPadding = bottomPadding, onEnterPip = onEnterPip)
        return
    }

    val enabledSources = remember(allVodSources, disabledKeys) {
        allVodSources.filterNot { disabledKeys.contains(it.key) }
    }
    val enabledCount = enabledSources.size
    val hasSearchResults = state.vodResults.isNotEmpty() || state.vodSearching
    val padH = if (metrics.isTv) 26.dp else 14.dp
    val gridColumns = when {
        metrics.isTv -> GridCells.Adaptive(156.dp)
        metrics.isLandscapeOrWide -> GridCells.Adaptive(126.dp)
        else -> GridCells.Fixed(3)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = padH, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Spotlight 风格极简玻璃搜索栏：竖屏仅保留「搜索框 + 搜索」保证充裕输入宽度，工具胶囊自然收进次行右侧
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlassTextField(
                value = state.vodSearchQuery,
                onValueChange = vm::setVodSearchQuery,
                placeholder = "搜片名或拼音缩写（如 qyn → 庆余年）...",
                height = 40.dp,
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = p.accent, modifier = Modifier.size(18.dp)) },
                trailingIcon = if (state.vodSearchQuery.isNotEmpty()) {
                    {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .clickable { vm.clearVodSearchQuery() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = "清空",
                                tint = p.textMuted,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                } else null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { runSearch(null, false) }),
                modifier = Modifier.weight(1f),
            )
            if (metrics.isLandscapeOrWide && hasSearchResults) {
                GlassIconButton(
                    size = 40.dp,
                    subtle = true,
                    onClick = { vm.returnToVodSearchHub() },
                ) {
                    Icon(Icons.Rounded.Keyboard, contentDescription = "返回键盘与记录", tint = p.textPrimary, modifier = Modifier.size(18.dp))
                }
            }
            LiquidButton(
                primary = true,
                compact = true,
                height = 40.dp,
                horizontalPadding = 16.dp,
                onClick = { runSearch(null, false) },
            ) {
                Text(
                    text = if (state.vodSearching) "搜索中" else "搜索",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            if (metrics.isLandscapeOrWide) {
                LiquidGlassBox(
                    modifier = Modifier.height(40.dp),
                    shape = RoundedCornerShape(999.dp),
                    subtle = true,
                    selected = activeDlCount > 0,
                    onClick = { vm.openSettingsSection("DOWNLOADS") },
                    contentPadding = PaddingValues(horizontal = 11.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxHeight(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            Icons.Rounded.DownloadForOffline,
                            contentDescription = "下载管理",
                            tint = if (activeDlCount > 0) p.accent else p.textSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                        if (activeDlCount > 0) {
                            Text("$activeDlCount", color = p.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                LiquidGlassBox(
                    modifier = Modifier.height(40.dp),
                    shape = RoundedCornerShape(999.dp),
                    subtle = true,
                    onClick = { vm.openSettingsSection("VOD") },
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxHeight(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Rounded.Tune, contentDescription = "点播源", tint = p.textSecondary, modifier = Modifier.size(15.dp))
                        Text("$enabledCount", color = p.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = state.vodSearchStatus,
                    color = p.textMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (state.vodSearching) {
                    CircularProgressIndicator(modifier = Modifier.size(13.dp), color = p.accent, strokeWidth = 2.dp)
                }
            }
            if (!metrics.isLandscapeOrWide) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (hasSearchResults) {
                        GlassIconButton(
                            size = 30.dp,
                            subtle = true,
                            onClick = { vm.returnToVodSearchHub() },
                        ) {
                            Icon(Icons.Rounded.History, contentDescription = "返回搜索记录", tint = p.textSecondary, modifier = Modifier.size(15.dp))
                        }
                    }
                    LiquidGlassBox(
                        modifier = Modifier.height(30.dp),
                        shape = RoundedCornerShape(999.dp),
                        subtle = true,
                        selected = activeDlCount > 0,
                        onClick = { vm.openSettingsSection("DOWNLOADS") },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxHeight(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                Icons.Rounded.DownloadForOffline,
                                contentDescription = "下载管理",
                                tint = if (activeDlCount > 0) p.accent else p.textSecondary,
                                modifier = Modifier.size(14.dp),
                            )
                            if (activeDlCount > 0) {
                                Text("$activeDlCount", color = p.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    LiquidGlassBox(
                        modifier = Modifier.height(30.dp),
                        shape = RoundedCornerShape(999.dp),
                        subtle = true,
                        onClick = { vm.openSettingsSection("VOD") },
                        contentPadding = PaddingValues(horizontal = 9.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxHeight(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(Icons.Rounded.Tune, contentDescription = "点播源", tint = p.textSecondary, modifier = Modifier.size(14.dp))
                            Text("$enabledCount", color = p.textPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        if (enabledSources.size > 1) {
            VodSourceFilterBar(
                listState = sourceFilterListState,
                enabledSources = enabledSources,
                selectedSourceKey = state.vodSelectedSourceKey,
                searchedScopeKey = state.vodSearchedScopeKey,
                hasResults = state.vodSearchQuery.isNotBlank() && state.vodResults.isNotEmpty(),
                allGroupCount = vodAllGroupCount,
                hitCounts = vodSourceHitCounts,
                onSelect = vm::selectVodSourceFilter,
            )
        }

        if (!hasSearchResults) {
            if (enabledCount == 0) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(if (metrics.isCompactHeight) 7.dp else 10.dp),
                        modifier = Modifier.padding(
                            horizontal = 20.dp,
                            vertical = if (metrics.isCompactHeight) 10.dp else 24.dp,
                        ),
                    ) {
                        Icon(
                            Icons.Rounded.Movie,
                            contentDescription = null,
                            tint = p.textMuted.copy(alpha = 0.5f),
                            modifier = Modifier.size(if (metrics.isCompactHeight) 34.dp else 44.dp),
                        )
                        Text(
                            text = "尚未配置点播源",
                            color = p.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "前往设置通过网页推送、导入订阅/文件或手动添加点播源",
                            color = p.textMuted,
                            fontSize = 12.sp,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            LiquidButton(
                                primary = true,
                                compact = true,
                                onClick = { vm.openSettingsSection("VOD") },
                            ) {
                                Text("配置点播源", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                            LiquidButton(
                                compact = true,
                                onClick = { vm.openSettingsSection("WEB_PUSH") },
                            ) {
                                Text("网页推送配置", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            } else {
                val hotTitles = remember(state.recommendItems) {
                    state.recommendItems.map { it.title }.distinct().take(12)
                }
                TvBoxSearchHub(
                    query = state.vodSearchQuery,
                    suggestions = state.vodSuggestions,
                    suggestLoading = state.vodSuggestLoading,
                    searchHistory = searchHistory,
                    hotTitles = hotTitles,
                    metrics = metrics,
                    bottomPadding = bottomPadding.calculateBottomPadding() + 18.dp,
                    onAppendChar = vm::appendVodSearchChar,
                    onBackspace = vm::backspaceVodSearchQuery,
                    onClearQuery = vm::clearVodSearchQuery,
                    onExecuteSearch = { kw, forceRaw -> runSearch(kw, forceRaw) },
                    onRemoveHistory = vm::removeSearchHistoryItem,
                    onClearHistory = vm::clearSearchHistory,
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            SearchResultSuggestionStrip(
                currentQuery = state.vodSearchQuery,
                resolvedFromPinyin = state.vodResolvedFromPinyin,
                suggestions = state.vodSuggestions,
                onSelect = { kw, forceRaw -> runSearch(kw, forceRaw) },
            )
            if (vodGroups.isEmpty() && !state.vodSearching) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(24.dp),
                    ) {
                        Text(
                            text = "当前点播源下暂无匹配结果",
                            color = p.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (state.vodSelectedSourceKey != null) {
                            LiquidButton(
                                primary = true,
                                compact = true,
                                onClick = { vm.selectVodSourceFilter(null) },
                            ) {
                                val label = if (vodAllGroupCount > 0) "查看全部源 ($vodAllGroupCount)" else "切换全部源"
                                Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = gridColumns,
                    state = resultGridState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 4.dp,
                        end = 4.dp,
                        top = 4.dp,
                        bottom = bottomPadding.calculateBottomPadding() + 24.dp,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    itemsIndexed(
                        vodGroups,
                        key = { idx, group -> "vg_${idx}_${group.groupKey}" },
                        contentType = { _, _ -> "vod_poster_card" },
                    ) { _, group ->
                        val item = group.primary
                        val sub = remember(item.year, item.typeName) {
                            listOfNotNull(item.year, item.typeName).filter { it.isNotBlank() }.joinToString(" · ")
                        }
                        val sourceBadge = if (group.sourceCount > 1) "${group.sourceCount} 源" else item.sourceName.ifBlank { null }
                        val imageUrl = remember(item.pic) { vm.resolveImageUrl(item.pic) }
                        val imageCandidates = remember(item.pic) { vm.resolveImageCandidates(item.pic) }
                        CinemaPosterCard(
                            title = item.name,
                            imageUrl = imageUrl,
                            imageCandidates = imageCandidates,
                            subtitle = sub.ifBlank { null },
                            topLeftBadge = sourceBadge,
                            bottomRightBadge = item.remarks,
                            onClick = { vm.openVodGroup(group) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VodSourceFilterBar(
    listState: LazyListState,
    enabledSources: List<SourceConfig>,
    selectedSourceKey: String?,
    searchedScopeKey: String?,
    hasResults: Boolean,
    allGroupCount: Int,
    hitCounts: Map<String, Int>,
    onSelect: (String?) -> Unit,
) {
    val activeKey = selectedSourceKey?.takeIf { key -> enabledSources.any { it.key == key } }
    val isAdultOnlyScope = searchedScopeKey == AdultRecommendPolicy.ADULT_ONLY_SEARCH_SCOPE
    val orderedSources = remember(enabledSources, hasResults, searchedScopeKey, hitCounts) {
        if (hasResults && (searchedScopeKey == null || isAdultOnlyScope)) {
            // 严格保持用户设置的点播源顺序，仅将无结果的源后置（18+ 优先模式下再把其余 18+ 源排在常规源之前）
            val (withHits, withoutHits) = enabledSources.partition { (hitCounts[it.key] ?: 0) > 0 }
            if (isAdultOnlyScope) {
                val (adultRest, normalRest) = withoutHits.partition { it.isAdult }
                withHits + adultRest + normalRest
            } else {
                withHits + withoutHits
            }
        } else {
            enabledSources
        }
    }
    val allLabel = when {
        hasResults && isAdultOnlyScope -> "18+ ($allGroupCount)"
        hasResults && searchedScopeKey == null -> "全部 ($allGroupCount)"
        else -> "全部源"
    }

    // 选中项变化或从详情回退重建列表后，若当前选中标签不在可视区内，自动滚动使其可见
    LaunchedEffect(activeKey, orderedSources) {
        val targetIndex = if (activeKey == null) {
            0
        } else {
            val idx = orderedSources.indexOfFirst { it.key == activeKey }
            if (idx >= 0) idx + 1 else 0
        }
        val visible = listState.layoutInfo.visibleItemsInfo
        val isVisible = visible.any { it.index == targetIndex }
        if (!isVisible && targetIndex >= 0) {
            runCatching { listState.scrollToItem((targetIndex - 1).coerceAtLeast(0)) }
        }
    }

    LazyRow(
        state = listState,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        item(key = "vod_src_all") {
            GlassPillTab(
                label = allLabel,
                selected = activeKey == null,
                onClick = { onSelect(null) },
            )
        }
        itemsIndexed(
            orderedSources,
            key = { _, src -> "vod_src_${src.key}_${src.url.trim().trimEnd('/').lowercase()}" },
        ) { _, src ->
            val hits = hitCounts[src.key] ?: 0
            val showCount = hasResults &&
                (searchedScopeKey == null || searchedScopeKey == src.key || (isAdultOnlyScope && src.isAdult)) &&
                hits > 0
            val label = if (showCount) "${src.name} ($hits)" else src.name
            GlassPillTab(
                label = label,
                selected = activeKey == src.key,
                onClick = { onSelect(src.key) },
            )
        }
    }
}

internal const val EPISODE_RANGE_SIZE = 30

@Composable
private fun VodDetailScreen(
    vm: MainViewModel,
    metrics: AdaptiveMetrics,
    bottomPadding: PaddingValues,
    onEnterPip: (() -> Unit)? = null,
) {
    val state by vm.vodUiState.collectAsState()
    val castState by vm.castState.collectAsState()
    val downloadTasks by vm.downloadTasks.collectAsState()
    val vodFavorites by vm.vodFavorites.collectAsState()
    val vodSkipIntros by vm.vodSkipIntros.collectAsState()
    val vodSkipOutros by vm.vodSkipOutros.collectAsState()
    val danmakuItems by vm.danmakuItems.collectAsState()
    val p = LocalGlassPalette.current
    val item = state.selectedVodItem ?: return
    val detail = state.currentVodDetail
    val playRoutes = detail?.routes.orEmpty()
    val selectedRouteIndex = detail?.selectedRouteIndex ?: 0
    val episodes = detail?.normalizedEpisodes().orEmpty()
    val filmTitle = detail?.videoInfo?.title?.takeIf { it.isNotBlank() } ?: item.name
    val episodeShortLabels = remember(episodes, filmTitle) {
        EpisodeLabelFormatter.formatLabels(episodes, filmTitle)
    }
    val currentEpRawName = episodes.getOrNull(state.currentEpisodeIndex)?.name?.trim().orEmpty()
    val currentEpShortName = episodeShortLabels.getOrNull(state.currentEpisodeIndex).orEmpty()
    val showFullEpBanner = currentEpRawName.isNotBlank() &&
        currentEpRawName != currentEpShortName &&
        currentEpRawName.length > 10
    val orderedEpisodes = remember(episodes, state.episodeDescending) {
        val indexed = episodes.mapIndexed { idx, ep -> idx to ep }
        if (state.episodeDescending) indexed.reversed() else indexed
    }
    val totalEpRanges = ((orderedEpisodes.size + EPISODE_RANGE_SIZE - 1) / EPISODE_RANGE_SIZE).coerceAtLeast(1)
    var selectedEpRange by remember(item.vodId, selectedRouteIndex, state.episodeDescending, totalEpRanges) {
        val posInOrdered = orderedEpisodes.indexOfFirst { it.first == state.currentEpisodeIndex }.coerceAtLeast(0)
        mutableIntStateOf((posInOrdered / EPISODE_RANGE_SIZE).coerceIn(0, totalEpRanges - 1))
    }
    LaunchedEffect(state.currentEpisodeIndex, state.episodeDescending, selectedRouteIndex) {
        val posInOrdered = orderedEpisodes.indexOfFirst { it.first == state.currentEpisodeIndex }
        if (posInOrdered >= 0) {
            selectedEpRange = (posInOrdered / EPISODE_RANGE_SIZE).coerceIn(0, totalEpRanges - 1)
        }
    }
    val visibleEpisodes = remember(orderedEpisodes, selectedEpRange) {
        if (orderedEpisodes.size <= EPISODE_RANGE_SIZE) orderedEpisodes
        else {
            val from = (selectedEpRange * EPISODE_RANGE_SIZE).coerceAtMost(orderedEpisodes.size)
            val to = ((selectedEpRange + 1) * EPISODE_RANGE_SIZE).coerceAtMost(orderedEpisodes.size)
            orderedEpisodes.subList(from, to)
        }
    }

    val isFavorited = remember(vodFavorites, item.sourceKey, item.vodId, state.vodSourceVariants) {
        vodFavorites.any {
            VodPreferenceResolver.matchesSameWorkFavorite(it, item.sourceKey, item.vodId, state.vodSourceVariants)
        }
    }
    val currentSkipIntroSec = remember(vodSkipIntros, item.sourceKey, item.vodId, state.vodSourceVariants, filmTitle) {
        vm.skipIntroSecForCurrentVod(filmTitle)
    }
    val currentSkipOutroSec = remember(vodSkipOutros, item.sourceKey, item.vodId, state.vodSourceVariants, filmTitle) {
        vm.skipOutroSecForCurrentVod(filmTitle)
    }
    val vodPlayback = state.playback?.takeIf { !it.isLive }
    var showBatchDownload by remember { mutableStateOf(false) }
    var showSkipIntroDialog by remember { mutableStateOf(false) }
    var showSourceRouteDialog by remember { mutableStateOf(false) }

    if (showSkipIntroDialog) {
        VodSkipIntroOutroDialog(
            filmTitle = filmTitle,
            currentIntroSec = currentSkipIntroSec,
            currentOutroSec = currentSkipOutroSec,
            currentPlaybackSec = (vm.playbackEngine.currentPositionMs() / 1000L).toInt(),
            durationSec = (vm.playbackEngine.state.value.durationMs / 1000L).toInt(),
            onSelectIntroSec = { vm.setCurrentVodSkipIntroSec(it) },
            onSelectOutroSec = { vm.setCurrentVodSkipOutroSec(it) },
            onDismiss = { showSkipIntroDialog = false },
        )
    }

    if (showSourceRouteDialog && (state.vodSourceVariants.size > 1 || playRoutes.size > 1)) {
        VodSourceRouteDialog(
            variants = state.vodSourceVariants,
            selected = item,
            speedOutcomes = state.vodSpeedOutcomes,
            isTesting = state.vodSpeedTesting,
            progressText = state.vodSpeedProgress,
            routes = playRoutes,
            selectedRouteIndex = selectedRouteIndex,
            onSelectVariant = {
                vm.switchVodSource(it)
                showSourceRouteDialog = false
            },
            onSelectRoute = {
                showSourceRouteDialog = false
                vm.switchVodPlayRoute(it)
            },
            onToggleProbe = { vm.probeVodSources() },
            onSelectFastest = { vm.selectFastestVodSource() },
            onDismiss = { showSourceRouteDialog = false },
        )
    }

    if (showBatchDownload && episodes.isNotEmpty()) {
        BatchDownloadDialog(
            filmTitle = detail?.videoInfo?.title ?: item.name,
            episodes = episodes,
            currentEpisodeIndex = state.currentEpisodeIndex,
            descending = state.episodeDescending,
            existingUrls = downloadTasks.map { it.rawUrl }.toSet(),
            onOpenDownloads = { vm.openSettingsSection("DOWNLOADS") },
            onConfirm = { vm.downloadVodEpisodes(it) },
            onDismiss = { showBatchDownload = false },
        )
    }

    if (metrics.isLandscapeOrWide) {
        // 横屏 / 平板 / TV 专属详情页：左视频预览窗 + 极简底部栏 + 右选集/片源/简介侧栏
        val compactLandscape = metrics.isCompactHeight && !metrics.isTv
        var sideTab by remember { mutableStateOf("episodes") }
        val hasMultiSources = state.vodSourceVariants.size > 1
        val playerStageFocusRequester = remember { FocusRequester() }

        // 进入点播详情并起播时，自动将遥控器焦点放到视频预览窗：按 1 下确认键即可秒进全屏！
        LaunchedEffect(item.vodId, vodPlayback != null) {
            if (vodPlayback != null && !vodPlayback.isFullscreen) {
                runCatching { playerStageFocusRequester.requestFocus() }
            }
        }

        // TV/横屏详情页无需点开「片源」标签即自动兜底测速前 5 个片源
        LaunchedEffect(item.sourceKey, item.vodId, state.vodSourceVariants.size, state.currentVodDetail != null) {
            if (state.currentVodDetail != null && state.vodSourceVariants.size > 1) {
                vm.ensureVodSourcesAutoProbed()
            }
        }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    horizontal = if (metrics.isTv) 18.dp else if (compactLandscape) 8.dp else 10.dp,
                    vertical = if (compactLandscape) 6.dp else 10.dp,
                ),
            horizontalArrangement = Arrangement.spacedBy(if (compactLandscape) 8.dp else 12.dp),
        ) {
            Column(
                modifier = Modifier
                    .weight(if (compactLandscape) 1.48f else 1.62f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(if (compactLandscape) 5.dp else 8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(if (compactLandscape) 14.dp else 18.dp))
                        .background(Color.Black),
                ) {
                    if (state.vodDetailLoading) {
                        CircularProgressIndicator(
                            color = p.accent,
                            trackColor = Color.Transparent,
                            modifier = Modifier.align(Alignment.Center),
                        )
                    } else if (vodPlayback != null) {
                        GlassVideoPlayer(
                            playback = vodPlayback,
                            engine = vm.playbackEngine,
                            onToggleFullscreen = { vm.setPlayerFullscreen(!vodPlayback.isFullscreen) },
                            onPrev = if (vm.hasAdjacentEpisode(forward = false)) ({ vm.playAdjacentEpisode(forward = false) }) else null,
                            onNext = if (vm.hasAdjacentEpisode(forward = true)) ({ vm.playAdjacentEpisode(forward = true) }) else null,
                            onSwitchRoute = { vm.cyclePlaybackRoute() },
                            onSwitchSource = if (hasMultiSources) ({ vm.cycleNextVodSource() }) else null,
                            onSelectFastestSource = if (hasMultiSources) ({ vm.selectFastestVodSource() }) else null,
                            inlinePreviewMode = true,
                            previewFocusRequester = playerStageFocusRequester,
                            danmakuItems = danmakuItems,
                            danmakuEnabled = state.danmakuEnabled,
                            danmakuLoading = state.danmakuLoading,
                            danmakuSourceLabel = state.danmakuSourceLabel,
                            onToggleDanmaku = { vm.toggleDanmaku() },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }

                // 播放器正下方极简操作条：仅留「返回 + 标题 + 收藏 + 投屏 + 下一集」，去掉冗余暂停/最速按钮
                val barBtnSize = if (compactLandscape) 30.dp else 34.dp
                val barIconSize = if (compactLandscape) 16.dp else 18.dp
                LiquidGlassBox(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(if (compactLandscape) 13.dp else 16.dp),
                    subtle = true,
                    contentPadding = PaddingValues(
                        horizontal = if (compactLandscape) 8.dp else 10.dp,
                        vertical = if (compactLandscape) 5.dp else 7.dp,
                    ),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (compactLandscape) 6.dp else 8.dp),
                    ) {
                        SubtleActionIcon(size = barBtnSize, onClick = { vm.closeVodDetail() }) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = p.textPrimary, modifier = Modifier.size(barIconSize))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = detail?.videoInfo?.title ?: item.name,
                                color = p.textPrimary,
                                fontSize = if (compactLandscape) 12.5.sp else 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val curRouteFlag = playRoutes.getOrNull(selectedRouteIndex)?.flag?.takeIf { playRoutes.size > 1 && it.isNotBlank() }
                            val curEpLabel = currentEpShortName.ifBlank {
                                episodes.getOrNull(state.currentEpisodeIndex)?.name?.takeIf { it.isNotBlank() }.orEmpty()
                            }.takeIf { it.isNotBlank() }
                            val curSpeedLabel = state.vodSpeedOutcomes["${item.sourceKey}_${item.vodId}"]?.formatBadge()
                            val speedStatusLabel = when {
                                state.vodSpeedTesting && state.vodSpeedProgress.isNotBlank() -> state.vodSpeedProgress
                                !curSpeedLabel.isNullOrBlank() -> curSpeedLabel
                                else -> null
                            }
                            Text(
                                text = listOfNotNull(item.sourceName, curRouteFlag, curEpLabel, speedStatusLabel).joinToString(" · "),
                                color = p.textSecondary,
                                fontSize = if (compactLandscape) 10.5.sp else 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Clip,
                                modifier = Modifier.basicMarquee(
                                    iterations = Int.MAX_VALUE,
                                    initialDelayMillis = 1200,
                                    repeatDelayMillis = 1800,
                                    velocity = 30.dp,
                                ),
                            )
                        }
                        if (vodPlayback != null) {
                            SubtleActionIcon(
                                size = barBtnSize,
                                active = isFavorited,
                                onClick = { vm.toggleCurrentVodFavorite() },
                            ) {
                                Icon(
                                    if (isFavorited) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                                    contentDescription = if (isFavorited) "取消收藏" else "追剧收藏",
                                    tint = if (isFavorited) Color(0xFFFBBF24) else p.textSecondary,
                                    modifier = Modifier.size(barIconSize),
                                )
                            }
                            SubtleActionIcon(
                                size = barBtnSize,
                                active = castState.connectedDevice != null,
                                onClick = { vm.openCastDialog() },
                            ) {
                                Icon(
                                    if (castState.connectedDevice != null) Icons.Rounded.CastConnected else Icons.Rounded.Cast,
                                    contentDescription = "多协议投屏",
                                    tint = if (castState.connectedDevice != null) p.accent else p.textSecondary,
                                    modifier = Modifier.size(barIconSize),
                                )
                            }
                        }
                        if (vm.hasAdjacentEpisode(forward = true)) {
                            if (compactLandscape) {
                                SubtleActionIcon(
                                    size = barBtnSize,
                                    onClick = { vm.playAdjacentEpisode(forward = true) },
                                ) {
                                    Icon(Icons.Rounded.SkipNext, contentDescription = "下一集", tint = p.textPrimary, modifier = Modifier.size(barIconSize))
                                }
                            } else {
                                LiquidButton(
                                    compact = true,
                                    onClick = { vm.playAdjacentEpisode(forward = true) },
                                ) {
                                    Icon(Icons.Rounded.SkipNext, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text("下一集", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }

            LiquidGlassBox(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                shape = RoundedCornerShape(if (compactLandscape) 16.dp else 20.dp),
                subtle = true,
                contentPadding = PaddingValues(if (compactLandscape) 8.dp else 12.dp),
            ) {
                val hasMultiRoutes = playRoutes.size > 1
                val hasSourceOrRouteTab = hasMultiSources || hasMultiRoutes
                val sideOptions = remember(episodes.size, state.vodSourceVariants.size, playRoutes.size, state.vodSpeedTesting) {
                    buildList {
                        add("episodes" to "选集(${episodes.size})")
                        if (hasSourceOrRouteTab) {
                            val srcLabel = when {
                                state.vodSpeedTesting -> "测速中(${state.vodSourceVariants.size})"
                                hasMultiSources && hasMultiRoutes -> "源/线路"
                                hasMultiSources -> "片源(${state.vodSourceVariants.size})"
                                else -> "线路(${playRoutes.size})"
                            }
                            add("sources" to srcLabel)
                        }
                        add("info" to "简介")
                    }
                }
                if (sideTab == "sources" && !hasSourceOrRouteTab) sideTab = "episodes"

                Column(verticalArrangement = Arrangement.spacedBy(if (compactLandscape) 5.dp else 10.dp)) {
                    GlassSegmentedControl(
                        options = sideOptions,
                        selectedKey = sideTab,
                        onSelect = { sideTab = it },
                        modifier = Modifier.fillMaxWidth(),
                        fillWidth = true,
                        height = if (compactLandscape) 28.dp else 36.dp,
                    )

                    if (state.vodDetailError != null && sideTab == "episodes") {
                        Text(state.vodDetailError ?: "加载失败", color = p.danger, fontSize = 12.sp)
                    } else if (sideTab == "sources" && hasSourceOrRouteTab) {
                        LandscapeSourceListPanel(
                            variants = state.vodSourceVariants,
                            selected = item,
                            speedOutcomes = state.vodSpeedOutcomes,
                            isTesting = state.vodSpeedTesting,
                            progressText = state.vodSpeedProgress,
                            onSelect = vm::switchVodSource,
                            onToggleProbe = { vm.probeVodSources() },
                            onSelectFastest = { vm.selectFastestVodSource() },
                            routes = playRoutes,
                            selectedRouteIndex = selectedRouteIndex,
                            onSelectRoute = vm::switchVodPlayRoute,
                            compact = compactLandscape,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else if (sideTab == "episodes") {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(if (compactLandscape) 4.dp else 8.dp),
                        ) {
                            if (episodes.isNotEmpty()) {
                                EpisodeHeaderControlBar(
                                    showTitle = false,
                                    episodeCount = episodes.size,
                                    descending = state.episodeDescending,
                                    compact = compactLandscape,
                                    onToggleDescending = vm::toggleEpisodeDescending,
                                    onOpenDownload = { showBatchDownload = true },
                                )
                                if (totalEpRanges > 1) {
                                    EpisodeRangeStrip(
                                        totalEpisodes = orderedEpisodes.size,
                                        totalRanges = totalEpRanges,
                                        selectedRange = selectedEpRange,
                                        descending = state.episodeDescending,
                                        compact = compactLandscape,
                                        onSelectRange = { selectedEpRange = it },
                                    )
                                }
                                if (showFullEpBanner) {
                                    CurrentEpisodeFullNameBanner(
                                        shortLabel = currentEpShortName,
                                        fullName = currentEpRawName,
                                        compact = compactLandscape,
                                    )
                                }
                            }
                            LazyVerticalGrid(
                                columns = GridCells.Adaptive(minSize = if (compactLandscape) 64.dp else 74.dp),
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(if (compactLandscape) 2.dp else 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(if (compactLandscape) 5.dp else 7.dp),
                                verticalArrangement = Arrangement.spacedBy(if (compactLandscape) 5.dp else 7.dp),
                            ) {
                                itemsIndexed(visibleEpisodes, key = { _, pair -> "lep_${selectedRouteIndex}_${pair.first}" }) { _, (origIdx, ep) ->
                                    val isSelected = origIdx == state.currentEpisodeIndex
                                    val shortText = episodeShortLabels.getOrElse(origIdx) { ep.name ?: "第${origIdx + 1}集" }
                                    EpisodeTileButton(
                                        label = shortText,
                                        selected = isSelected,
                                        compact = compactLandscape,
                                        onClick = { vm.playVodEpisode(origIdx) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            // 影片元信息与简介置顶，低频播放偏好自然收在下方
                            detail?.videoInfo?.let { info ->
                                val meta = listOfNotNull(info.year, info.area, info.typeName, info.remarks)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · ")
                                if (meta.isNotBlank()) Text(meta, color = p.accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                if (!info.director.isNullOrBlank()) Text("导演：${info.director}", color = p.textSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                                if (!info.actor.isNullOrBlank()) Text("主演：${info.actor}", color = p.textSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                                if (!info.desc.isNullOrBlank()) Text(info.desc, color = p.textMuted, fontSize = 12.sp, lineHeight = 18.sp)
                            }
                            val skipSummary = when {
                                currentSkipIntroSec > 0 && currentSkipOutroSec > 0 ->
                                    "头 ${currentSkipIntroSec}s · 尾 ${currentSkipOutroSec}s"
                                currentSkipIntroSec > 0 -> "片头 ${currentSkipIntroSec}s"
                                currentSkipOutroSec > 0 -> "片尾剩 ${currentSkipOutroSec}s"
                                else -> "未开启"
                            }
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                LiquidGlassBox(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(11.dp),
                                    selected = currentSkipIntroSec > 0 || currentSkipOutroSec > 0,
                                    subtle = !(currentSkipIntroSec > 0 || currentSkipOutroSec > 0),
                                    onClick = { showSkipIntroDialog = true },
                                    focusScale = 1.01f,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text("跳过片头 / 片尾", color = p.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(
                                                text = skipSummary,
                                                color = if (currentSkipIntroSec > 0 || currentSkipOutroSec > 0) p.accent else p.textMuted,
                                                fontSize = 11.5.sp,
                                            )
                                            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.textMuted, modifier = Modifier.size(15.dp))
                                        }
                                    }
                                }
                                if (episodes.size > 1) {
                                    LiquidGlassBox(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(11.dp),
                                        selected = state.playOrderReverse,
                                        subtle = !state.playOrderReverse,
                                        onClick = { vm.togglePlayOrderReverse() },
                                        focusScale = 1.01f,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text("自动连播方向", color = p.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                            Text(
                                                text = if (state.playOrderReverse) "向左连播" else "向右连播",
                                                color = if (state.playOrderReverse) p.accent else p.textMuted,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Medium,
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
    } else {
        // 手机竖屏极简详情页：贴顶 16:9 播放器 + 轻量标题信息 + 单行换源/线路入口 + 清爽 4 列选集网格
        var descExpanded by remember(item.vodId) { mutableStateOf(false) }
        var directorOverflow by remember(item.vodId, detail?.videoInfo?.director) { mutableStateOf(false) }
        var actorOverflow by remember(item.vodId, detail?.videoInfo?.actor) { mutableStateOf(false) }
        var descOverflow by remember(item.vodId, detail?.videoInfo?.desc) { mutableStateOf(false) }
        val cardSurface = if (p.isDark) Color(0x12FFFFFF) else Color(0x0B0F172A)
        val hasSkipActive = currentSkipIntroSec > 0 || currentSkipOutroSec > 0

        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(Color.Black),
            ) {
                if (state.vodDetailLoading) {
                    CircularProgressIndicator(
                        color = p.accent,
                        trackColor = Color.Transparent,
                        modifier = Modifier.align(Alignment.Center),
                    )
                } else if (vodPlayback != null) {
                    GlassVideoPlayer(
                        playback = vodPlayback,
                        engine = vm.playbackEngine,
                        onToggleFullscreen = { vm.setPlayerFullscreen(!vodPlayback.isFullscreen) },
                        onBack = { vm.closeVodDetail() },
                        onPrev = if (vm.hasAdjacentEpisode(forward = false)) ({ vm.playAdjacentEpisode(forward = false) }) else null,
                        onNext = if (vm.hasAdjacentEpisode(forward = true)) ({ vm.playAdjacentEpisode(forward = true) }) else null,
                        onSwitchRoute = { vm.cyclePlaybackRoute() },
                        onSwitchSource = if (state.vodSourceVariants.size > 1) ({ vm.cycleNextVodSource() }) else null,
                        onSelectFastestSource = if (state.vodSourceVariants.size > 1) ({ vm.selectFastestVodSource() }) else null,
                        onCast = { vm.openCastDialog() },
                        isCasting = castState.connectedDevice != null,
                        onEnterPip = onEnterPip,
                        danmakuItems = danmakuItems,
                        danmakuEnabled = state.danmakuEnabled,
                        danmakuLoading = state.danmakuLoading,
                        danmakuSourceLabel = state.danmakuSourceLabel,
                        onToggleDanmaku = { vm.toggleDanmaku() },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp)
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color(0x66000000))
                            .clickable { vm.closeVodDetail() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .padding(bottom = bottomPadding.calculateBottomPadding() + 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // 1. 标题与元信息区（快捷操作一步直达：收藏 / 跳过片头尾 / 下载，无重复二级弹窗）
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = filmTitle,
                            color = p.textPrimary,
                            fontSize = 19.sp,
                            lineHeight = 25.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        SubtleActionIcon(
                            size = 34.dp,
                            active = isFavorited,
                            onClick = { vm.toggleCurrentVodFavorite() },
                        ) {
                            Icon(
                                if (isFavorited) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                                contentDescription = if (isFavorited) "取消收藏" else "追剧收藏",
                                tint = if (isFavorited) Color(0xFFFBBF24) else p.textSecondary,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                        SubtleActionIcon(
                            size = 34.dp,
                            active = hasSkipActive,
                            onClick = { showSkipIntroDialog = true },
                        ) {
                            Icon(
                                Icons.Rounded.FastForward,
                                contentDescription = "跳过片头片尾",
                                tint = if (hasSkipActive) p.accent else p.textSecondary,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                        if (episodes.isNotEmpty()) {
                            SubtleActionIcon(
                                size = 34.dp,
                                onClick = { showBatchDownload = true },
                            ) {
                                Icon(
                                    Icons.Rounded.Download,
                                    contentDescription = "离线缓存",
                                    tint = p.textSecondary,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                        }
                    }

                    val meta = listOfNotNull(
                        detail?.videoInfo?.year,
                        detail?.videoInfo?.area,
                        detail?.videoInfo?.typeName,
                        detail?.videoInfo?.remarks,
                    ).filter { it.isNotBlank() }.joinToString(" · ")
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            color = p.textSecondary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    val director = detail?.videoInfo?.director?.takeIf { it.isNotBlank() }
                    val actor = detail?.videoInfo?.actor?.takeIf { it.isNotBlank() }
                    val desc = detail?.videoInfo?.desc?.takeIf { it.isNotBlank() }
                    if (director != null || actor != null || desc != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(cardSurface)
                                .clickable { descExpanded = !descExpanded }
                                .padding(horizontal = 12.dp, vertical = 11.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            if (director != null) {
                                Text(
                                    text = "导演：$director",
                                    color = p.textSecondary,
                                    fontSize = 12.5.sp,
                                    lineHeight = 19.sp,
                                    maxLines = if (descExpanded) Int.MAX_VALUE else 2,
                                    overflow = TextOverflow.Ellipsis,
                                    onTextLayout = { if (!descExpanded) directorOverflow = it.hasVisualOverflow },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            if (actor != null) {
                                Text(
                                    text = "主演：$actor",
                                    color = p.textSecondary,
                                    fontSize = 12.5.sp,
                                    lineHeight = 19.sp,
                                    maxLines = if (descExpanded) Int.MAX_VALUE else 2,
                                    overflow = TextOverflow.Ellipsis,
                                    onTextLayout = { if (!descExpanded) actorOverflow = it.hasVisualOverflow },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            if (desc != null) {
                                Text(
                                    text = desc,
                                    color = p.textMuted,
                                    fontSize = 12.5.sp,
                                    lineHeight = 20.sp,
                                    maxLines = if (descExpanded) Int.MAX_VALUE else 3,
                                    overflow = TextOverflow.Ellipsis,
                                    onTextLayout = { if (!descExpanded) descOverflow = it.hasVisualOverflow },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            if (descExpanded || directorOverflow || actorOverflow || descOverflow) {
                                Text(
                                    text = if (descExpanded) "收起" else "展开详情",
                                    color = p.accent,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.align(Alignment.End),
                                )
                            }
                        }
                    }
                }

                // 2. 片源与线路单行紧凑入口（点开弹出独立面板进行测速/换源/切线路，告别主界面满屏胶囊）
                val curVarKey = "${item.sourceKey}_${item.vodId}"
                val curOutcome = state.vodSpeedOutcomes[curVarKey]
                val curRouteFlag = playRoutes.getOrNull(selectedRouteIndex)?.flag?.takeIf { playRoutes.size > 1 && it.isNotBlank() }
                val canSwitchSourceOrRoute = state.vodSourceVariants.size > 1 || playRoutes.size > 1
                val srcRowInteraction = remember { MutableInteractionSource() }
                val srcRowFocused by srcRowInteraction.collectIsFocusedAsState()
                val srcRowShape = RoundedCornerShape(12.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(srcRowShape)
                        .background(if (srcRowFocused) p.accent.copy(alpha = 0.14f) else cardSurface)
                        .then(if (srcRowFocused) Modifier.border(BorderStroke(1.5.dp, p.focusRing), srcRowShape) else Modifier)
                        .then(
                            if (canSwitchSourceOrRoute) {
                                Modifier.clickable(interactionSource = srcRowInteraction, indication = null) { showSourceRouteDialog = true }
                            } else Modifier
                        )
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = item.sourceName.ifBlank { item.sourceKey },
                                color = p.textPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            curOutcome?.formatBadge()?.let { badge ->
                                Text(
                                    text = badge,
                                    color = speedBadgeColor(curOutcome, p),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                        val subMeta = listOfNotNull(
                            curRouteFlag?.let { "线路：$it" },
                            state.vodSpeedProgress.takeIf { state.vodSpeedTesting && it.isNotBlank() },
                        ).joinToString(" · ")
                        if (subMeta.isNotBlank()) {
                            Text(
                                text = subMeta,
                                color = p.textMuted,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (canSwitchSourceOrRoute) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.padding(start = 8.dp),
                        ) {
                            val actionText = when {
                                state.vodSourceVariants.size > 1 -> "换源 (${state.vodSourceVariants.size})"
                                else -> "切线路 (${playRoutes.size})"
                            }
                            Text(
                                text = actionText,
                                color = p.accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                            )
                            Icon(
                                Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = p.accent,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }

                // 3. 选集区：极简标题行 + 轻量区间条 + 4 列选集网格
                if (state.vodDetailError != null) {
                    Text(state.vodDetailError ?: "加载失败", color = p.danger, fontSize = 13.sp)
                } else if (episodes.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        EpisodeHeaderControlBar(
                            showTitle = true,
                            episodeCount = episodes.size,
                            descending = state.episodeDescending,
                            playOrderReverse = state.playOrderReverse,
                            onToggleDescending = vm::toggleEpisodeDescending,
                            onToggleDirection = vm::togglePlayOrderReverse,
                            onOpenDownload = null,
                        )
                        if (totalEpRanges > 1) {
                            EpisodeRangeStrip(
                                totalEpisodes = orderedEpisodes.size,
                                totalRanges = totalEpRanges,
                                selectedRange = selectedEpRange,
                                descending = state.episodeDescending,
                                onSelectRange = { selectedEpRange = it },
                            )
                        }
                        if (showFullEpBanner) {
                            CurrentEpisodeFullNameBanner(
                                shortLabel = currentEpShortName,
                                fullName = currentEpRawName,
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            visibleEpisodes.chunked(4).forEach { row ->
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    row.forEach { (origIdx, ep) ->
                                        val isSelected = origIdx == state.currentEpisodeIndex
                                        val shortText = episodeShortLabels.getOrElse(origIdx) { ep.name ?: "第${origIdx + 1}集" }
                                        EpisodeTileButton(
                                            label = shortText,
                                            selected = isSelected,
                                            onClick = { vm.playVodEpisode(origIdx) },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    repeat(4 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

