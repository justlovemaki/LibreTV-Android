package com.libretv.android.ui.screens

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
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
import com.libretv.android.data.model.DownloadStatus
import com.libretv.android.data.model.PlayRouteGroup
import com.libretv.android.data.model.SearchResultItem
import com.libretv.android.data.model.SourceConfig
import com.libretv.android.data.model.VodSourceSpeedOutcome
import com.libretv.android.domain.EpisodeLabelFormatter
import com.libretv.android.domain.VodAggregator
import com.libretv.android.ui.AdaptiveMetrics
import com.libretv.android.ui.player.GlassVideoPlayer
import com.libretv.android.ui.screens.settings.BatchDownloadDialog
import com.libretv.android.ui.screens.vod.SearchResultSuggestionStrip
import com.libretv.android.ui.screens.vod.TvBoxSearchHub
import com.libretv.android.ui.theme.CinemaPosterCard
import com.libretv.android.ui.theme.EpisodeTileButton
import com.libretv.android.ui.theme.GlassIconButton
import com.libretv.android.ui.theme.GlassModalDialog
import com.libretv.android.ui.theme.GlassPillTab
import com.libretv.android.ui.theme.GlassSegmentedControl
import com.libretv.android.ui.theme.GlassTextField
import com.libretv.android.ui.theme.LiquidButton
import com.libretv.android.ui.theme.LiquidGlassBox
import com.libretv.android.ui.theme.LocalGlassPalette
import com.libretv.android.viewmodel.MainViewModel

@Composable
fun VodScreen(
    vm: MainViewModel,
    metrics: AdaptiveMetrics,
    bottomPadding: PaddingValues,
    onEnterPip: (() -> Unit)? = null,
) {
    val state by vm.uiState.collectAsState()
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
                enabledSources = enabledSources,
                selectedSourceKey = state.vodSelectedSourceKey,
                searchedScopeKey = state.vodSearchedScopeKey,
                hasResults = state.vodResults.isNotEmpty(),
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
                    itemsIndexed(vodGroups, key = { idx, group -> "vg_${idx}_${group.groupKey}" }) { _, group ->
                        val item = group.primary
                        val sub = listOfNotNull(item.year, item.typeName).filter { it.isNotBlank() }.joinToString(" · ")
                        val sourceBadge = if (group.sourceCount > 1) "${group.sourceCount} 源" else item.sourceName.ifBlank { null }
                        CinemaPosterCard(
                            title = item.name,
                            imageUrl = vm.resolveImageUrl(item.pic),
                            imageCandidates = vm.resolveImageCandidates(item.pic),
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
    enabledSources: List<SourceConfig>,
    selectedSourceKey: String?,
    searchedScopeKey: String?,
    hasResults: Boolean,
    allGroupCount: Int,
    hitCounts: Map<String, Int>,
    onSelect: (String?) -> Unit,
) {
    val activeKey = selectedSourceKey?.takeIf { key -> enabledSources.any { it.key == key } }
    val orderedSources = remember(enabledSources, hasResults, searchedScopeKey, hitCounts) {
        if (hasResults && searchedScopeKey == null) {
            // 严格保持用户设置的点播源顺序，仅将无结果的源后置
            val (withHits, withoutHits) = enabledSources.partition { (hitCounts[it.key] ?: 0) > 0 }
            withHits + withoutHits
        } else {
            enabledSources
        }
    }
    val allLabel = if (hasResults && searchedScopeKey == null) {
        "全部 ($allGroupCount)"
    } else {
        "全部源 (${enabledSources.size})"
    }

    LazyRow(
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
            val showCount = hasResults && (searchedScopeKey == null || searchedScopeKey == src.key) && hits > 0
            val label = if (showCount) "${src.name} ($hits)" else src.name
            GlassPillTab(
                label = label,
                selected = activeKey == src.key,
                onClick = { onSelect(src.key) },
            )
        }
    }
}

private const val EPISODE_RANGE_SIZE = 30

@Composable
private fun VodDetailScreen(
    vm: MainViewModel,
    metrics: AdaptiveMetrics,
    bottomPadding: PaddingValues,
    onEnterPip: (() -> Unit)? = null,
) {
    val state by vm.uiState.collectAsState()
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

    val isFavorited = remember(vodFavorites, filmTitle) {
        val norm = VodAggregator.normalizeTitle(filmTitle)
        vodFavorites.any { VodAggregator.normalizeTitle(it.title) == norm }
    }
    val currentSkipIntroSec = remember(vodSkipIntros, filmTitle) {
        vm.skipIntroSecForTitle(filmTitle)
    }
    val currentSkipOutroSec = remember(vodSkipOutros, filmTitle) {
        vm.skipOutroSecForTitle(filmTitle)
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
                vm.switchVodPlayRoute(it)
                if (state.vodSourceVariants.size <= 1) showSourceRouteDialog = false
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
                        CircularProgressIndicator(color = p.accent, modifier = Modifier.align(Alignment.Center))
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
                            Text(
                                text = listOfNotNull(item.sourceName, curRouteFlag, curEpLabel).joinToString(" · "),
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
                val sideOptions = remember(episodes.size, state.vodSourceVariants.size) {
                    buildList {
                        add("episodes" to "选集(${episodes.size})")
                        if (hasMultiSources) add("sources" to "片源(${state.vodSourceVariants.size})")
                        add("info" to "简介")
                    }
                }
                if (sideTab == "sources" && !hasMultiSources) sideTab = "episodes"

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
                    } else if (sideTab == "sources" && hasMultiSources) {
                        LandscapeSourceListPanel(
                            variants = state.vodSourceVariants,
                            selected = item,
                            speedOutcomes = state.vodSpeedOutcomes,
                            isTesting = state.vodSpeedTesting,
                            progressText = state.vodSpeedProgress,
                            onSelect = vm::switchVodSource,
                            onToggleProbe = { vm.probeVodSources() },
                            onSelectFastest = { vm.selectFastestVodSource() },
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else if (sideTab == "episodes") {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(if (compactLandscape) 4.dp else 8.dp),
                        ) {
                            if (playRoutes.size > 1) {
                                PlayRouteSelectorStrip(
                                    routes = playRoutes,
                                    selectedIndex = selectedRouteIndex,
                                    compact = compactLandscape,
                                    onSelect = vm::switchVodPlayRoute,
                                )
                            }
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
                    CircularProgressIndicator(color = p.accent, modifier = Modifier.align(Alignment.Center))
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

/** 同一片源下的多线路切换条（如 玩偶的 夸克4K / UC4K / 百度4K），支持一键选定并自动滚动到当前选中线路 */
@Composable
private fun PlayRouteSelectorStrip(
    routes: List<PlayRouteGroup>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    compact: Boolean = false,
) {
    if (routes.size <= 1) return
    val p = LocalGlassPalette.current
    val listState = rememberLazyListState()
    LaunchedEffect(selectedIndex, routes.size) {
        if (selectedIndex in routes.indices) {
            listState.animateScrollToItem(selectedIndex)
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 6.dp),
    ) {
        Text(
            text = "线路",
            color = p.textSecondary,
            fontSize = if (compact) 11.sp else 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
        LazyRow(
            state = listState,
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 6.dp),
            contentPadding = PaddingValues(vertical = if (compact) 1.dp else 2.dp),
        ) {
            itemsIndexed(routes, key = { idx, r -> "route_${idx}_${r.flag}" }) { idx, route ->
                val label = route.flag.ifBlank { "线路${idx + 1}" }
                GlassPillTab(
                    label = "$label(${route.episodes.size})",
                    selected = idx == selectedIndex,
                    compact = compact,
                    onClick = { onSelect(idx) },
                )
            }
        }
    }
}

/** 当选集原始文件名较长时，在网格上方紧凑滚动展示当前集完整文件名（含分辨率/编码信息） */
@Composable
private fun CurrentEpisodeFullNameBanner(
    shortLabel: String,
    fullName: String,
    compact: Boolean = false,
) {
    val p = LocalGlassPalette.current
    if (compact) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = shortLabel.ifBlank { "当前" },
                color = p.accent,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
            )
            Text(
                text = fullName,
                color = p.textMuted,
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Clip,
                modifier = Modifier
                    .weight(1f)
                    .basicMarquee(
                        iterations = Int.MAX_VALUE,
                        initialDelayMillis = 800,
                        repeatDelayMillis = 1400,
                        velocity = 34.dp,
                    ),
            )
        }
    } else {
        LiquidGlassBox(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            subtle = true,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = shortLabel.ifBlank { "当前" },
                    color = p.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                )
                Text(
                    text = fullName,
                    color = p.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier
                        .weight(1f)
                        .basicMarquee(
                            iterations = Int.MAX_VALUE,
                            initialDelayMillis = 800,
                            repeatDelayMillis = 1400,
                            velocity = 34.dp,
                        ),
                )
            }
        }
    }
}

/** 竖向「片源」面板（横屏/平板/TV 侧栏与竖屏换源弹窗共用，充分利用纵向空间避免长片源名被截断） */
@Composable
private fun LandscapeSourceListPanel(
    variants: List<SearchResultItem>,
    selected: SearchResultItem,
    speedOutcomes: Map<String, VodSourceSpeedOutcome>,
    isTesting: Boolean,
    progressText: String,
    onSelect: (SearchResultItem) -> Unit,
    onToggleProbe: () -> Unit,
    onSelectFastest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalGlassPalette.current
    val bestKey = remember(speedOutcomes) {
        speedOutcomes.values.filter { it.ok }.minByOrNull { it.rankScore() }?.variantKey
    }
    val sortedVariants = remember(variants, selected, speedOutcomes) {
        sortVodVariants(variants, selected, speedOutcomes)
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LiquidGlassBox(
                modifier = Modifier.weight(1f).height(32.dp),
                shape = RoundedCornerShape(999.dp),
                selected = isTesting,
                subtle = !isTesting,
                onClick = onToggleProbe,
                contentPadding = PaddingValues(horizontal = 10.dp),
            ) {
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (isTesting) {
                        CircularProgressIndicator(modifier = Modifier.size(12.dp), color = p.accent, strokeWidth = 1.8.dp)
                        Icon(Icons.Rounded.Stop, contentDescription = "停止测速", tint = p.warning, modifier = Modifier.size(13.dp))
                    } else {
                        Icon(Icons.Rounded.Speed, contentDescription = "片源测速", tint = p.textSecondary, modifier = Modifier.size(13.dp))
                    }
                    Text(if (isTesting) "停止" else "测速", color = p.textPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                }
            }
            LiquidGlassBox(
                modifier = Modifier.weight(1f).height(32.dp),
                shape = RoundedCornerShape(999.dp),
                selected = bestKey != null,
                onClick = onSelectFastest,
                contentPadding = PaddingValues(horizontal = 10.dp),
            ) {
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(Icons.Rounded.Bolt, contentDescription = "选最速", tint = if (bestKey != null) p.success else p.accent, modifier = Modifier.size(13.dp))
                    Text("选最速", color = p.textPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (progressText.isNotBlank()) {
            Text(progressText, color = p.textMuted, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }

        val colState = rememberLazyListState()
        LaunchedEffect(selected.sourceKey, selected.vodId) {
            colState.animateScrollToItem(0)
        }
        LazyColumn(
            state = colState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            itemsIndexed(sortedVariants, key = { _, v -> "lsv_${v.sourceKey}_${v.vodId}" }) { _, variant ->
                val vKey = "${variant.sourceKey}_${variant.vodId}"
                val isCurrent = variant.sourceKey == selected.sourceKey && variant.vodId == selected.vodId
                val outcome = speedOutcomes[vKey]
                val isFastest = bestKey != null && bestKey == vKey
                val speedColor = speedBadgeColor(outcome, p)

                LiquidGlassBox(
                    modifier = Modifier.fillMaxWidth().animateItem(),
                    shape = RoundedCornerShape(11.dp),
                    selected = isCurrent,
                    subtle = !isCurrent,
                    onClick = { onSelect(variant) },
                    focusScale = 1.02f,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (isFastest) {
                                Icon(Icons.Rounded.Bolt, contentDescription = "最速", tint = p.success, modifier = Modifier.size(13.dp))
                            }
                            Text(
                                text = variant.sourceName.ifBlank { variant.sourceKey },
                                color = if (outcome?.ok == false) p.textMuted else p.textPrimary,
                                fontSize = 12.5.sp,
                                fontWeight = if (isCurrent || isFastest) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val badge = outcome?.formatBadge()
                            ?: variant.remarks?.takeIf { it.isNotBlank() }?.take(8)
                            ?: if (isTesting) "测速中..." else ""
                        if (badge.isNotBlank()) {
                            Text(badge, color = speedColor, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

/** 统一片源排序：当前已选中片源永远排在最前，其余按测速最速 → 待测速 → 不可用排序 */
private fun sortVodVariants(
    variants: List<SearchResultItem>,
    selected: SearchResultItem,
    speedOutcomes: Map<String, VodSourceSpeedOutcome>,
): List<SearchResultItem> {
    return variants.sortedWith(
        compareBy<SearchResultItem>(
            { !(it.sourceKey == selected.sourceKey && it.vodId == selected.vodId) },
            {
                val out = speedOutcomes["${it.sourceKey}_${it.vodId}"]
                when {
                    out == null -> Long.MAX_VALUE - 2
                    out.ok -> out.rankScore()
                    else -> Long.MAX_VALUE
                }
            },
        )
    )
}

/** 根据真实下载带宽（优先）与延迟分级着色：高速绿、中速黄、慢速/失效红 */
private fun speedBadgeColor(
    outcome: VodSourceSpeedOutcome?,
    p: com.libretv.android.ui.theme.GlassPalette,
): Color = when {
    outcome == null -> p.textMuted
    !outcome.ok -> p.danger
    outcome.kbps != null -> when {
        outcome.kbps >= 800 -> p.success
        outcome.kbps >= 250 -> p.warning
        else -> p.danger
    }
    outcome.latencyMs <= 600 -> p.success
    outcome.latencyMs <= 1400 -> p.warning
    else -> p.textSecondary
}

/** 单部影片独立的「跳过片头 / 片尾」设置弹窗（支持预设秒数 + 一键以当前播放进度/剩余时长设定） */
@Composable
fun VodSkipIntroOutroDialog(
    filmTitle: String,
    currentIntroSec: Int,
    currentOutroSec: Int,
    currentPlaybackSec: Int,
    durationSec: Int,
    onSelectIntroSec: (Int) -> Unit,
    onSelectOutroSec: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalGlassPalette.current
    val introPresets = listOf(0 to "关闭", 30 to "30秒", 60 to "60秒", 90 to "90秒", 120 to "120秒")
    val outroPresets = listOf(0 to "关闭", 60 to "60秒", 90 to "90秒", 120 to "120秒", 180 to "180秒")
    val canUseIntroPos = currentPlaybackSec in 5..300
    val remainingSec = if (durationSec > 0) (durationSec - currentPlaybackSec) else -1
    val canUseOutroPos = remainingSec in 10..300

    GlassModalDialog(
        title = "本剧跳过片头 / 片尾",
        onDismiss = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = "仅对《$filmTitle》生效（换源同样记住）；片尾仅在有下一集时自动提前切集。",
                color = p.textMuted,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
            )

            // 1. 跳过片头
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = if (currentIntroSec > 0) "跳过片头（当前：开头 ${currentIntroSec} 秒）" else "跳过片头（当前：关闭）",
                    color = p.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    itemsIndexed(introPresets, key = { _, pair -> "skip_in_${pair.first}" }) { _, (sec, label) ->
                        GlassPillTab(
                            label = label,
                            selected = currentIntroSec == sec,
                            onClick = { onSelectIntroSec(sec) },
                        )
                    }
                }
                if (canUseIntroPos) {
                    val fmt = String.format("%02d:%02d", currentPlaybackSec / 60, currentPlaybackSec % 60)
                    LiquidButton(
                        compact = true,
                        height = 34.dp,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { onSelectIntroSec(currentPlaybackSec) },
                    ) {
                        Icon(Icons.Rounded.FastForward, contentDescription = null, modifier = Modifier.size(14.dp))
                        Text("设当前进度为片头 ($fmt)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    }
                }
            }

            // 2. 跳过片尾
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = if (currentOutroSec > 0) "跳过片尾（当前：剩 ${currentOutroSec} 秒切下集）" else "跳过片尾（当前：关闭）",
                    color = p.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    itemsIndexed(outroPresets, key = { _, pair -> "skip_out_${pair.first}" }) { _, (sec, label) ->
                        GlassPillTab(
                            label = label,
                            selected = currentOutroSec == sec,
                            onClick = { onSelectOutroSec(sec) },
                        )
                    }
                }
                if (canUseOutroPos) {
                    val fmt = String.format("%02d:%02d", remainingSec / 60, remainingSec % 60)
                    LiquidButton(
                        compact = true,
                        height = 34.dp,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { onSelectOutroSec(remainingSec) },
                    ) {
                        Icon(Icons.Rounded.SkipNext, contentDescription = null, modifier = Modifier.size(14.dp))
                        Text("设当前剩余为片尾 (剩 $fmt)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

/** 超过 30 集时的轻量区间分段条（去掉沉重玻璃胶囊边框，仅选中项保留柔和强调底色） */
@Composable
private fun EpisodeRangeStrip(
    totalEpisodes: Int,
    totalRanges: Int,
    selectedRange: Int,
    descending: Boolean,
    onSelectRange: (Int) -> Unit,
    compact: Boolean = false,
) {
    val p = LocalGlassPalette.current
    val listState = rememberLazyListState()
    LaunchedEffect(selectedRange, totalRanges) {
        if (selectedRange in 0 until totalRanges) {
            listState.animateScrollToItem(selectedRange)
        }
    }
    LazyRow(
        state = listState,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(vertical = 1.dp),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp),
    ) {
        items(totalRanges) { pageIdx ->
            val startPos = pageIdx * EPISODE_RANGE_SIZE + 1
            val endPos = ((pageIdx + 1) * EPISODE_RANGE_SIZE).coerceAtMost(totalEpisodes)
            val label = if (!descending) {
                "$startPos-$endPos"
            } else {
                val hi = totalEpisodes - startPos + 1
                val lo = totalEpisodes - endPos + 1
                "$hi-$lo"
            }
            val selected = selectedRange == pageIdx
            val interaction = remember { MutableInteractionSource() }
            val focused by interaction.collectIsFocusedAsState()
            val chipShape = RoundedCornerShape(8.dp)
            Box(
                modifier = Modifier
                    .height(if (compact) 24.dp else 28.dp)
                    .clip(chipShape)
                    .background(
                        when {
                            selected -> p.accent.copy(alpha = 0.18f)
                            focused -> p.accent.copy(alpha = 0.10f)
                            else -> Color.Transparent
                        }
                    )
                    .then(if (focused) Modifier.border(BorderStroke(1.3.dp, p.focusRing), chipShape) else Modifier)
                    .clickable(interactionSource = interaction, indication = null) { onSelectRange(pageIdx) }
                    .padding(horizontal = if (compact) 8.dp else 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (selected) p.accent else p.textMuted,
                    fontSize = if (compact) 11.sp else 12.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/** 极简选集标题与快捷排序/连播行（无边框轻量排布，一步直达零弹窗） */
@Composable
private fun EpisodeHeaderControlBar(
    showTitle: Boolean,
    episodeCount: Int,
    descending: Boolean,
    onToggleDescending: () -> Unit,
    playOrderReverse: Boolean = false,
    onToggleDirection: (() -> Unit)? = null,
    onOpenDownload: (() -> Unit)? = null,
    compact: Boolean = false,
) {
    val p = LocalGlassPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        if (showTitle) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "选集",
                    color = p.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "共 $episodeCount 集",
                    color = p.textMuted,
                    fontSize = 12.sp,
                )
            }
        }
        Row(
            modifier = if (showTitle) Modifier else Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (showTitle) Arrangement.spacedBy(4.dp) else Arrangement.SpaceBetween,
        ) {
            if (episodeCount > 1) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SubtleTextToggle(
                        label = if (descending) "倒序" else "正序",
                        active = descending,
                        compact = compact,
                        onClick = onToggleDescending,
                        icon = {
                            Icon(
                                Icons.Rounded.SwapVert,
                                contentDescription = "切换排序",
                                tint = if (descending) p.accent else p.textMuted,
                                modifier = Modifier.size(if (compact) 13.dp else 14.dp),
                            )
                        },
                    )
                    if (onToggleDirection != null) {
                        SubtleTextToggle(
                            label = if (playOrderReverse) "向左连播" else "向右连播",
                            active = playOrderReverse,
                            compact = compact,
                            onClick = onToggleDirection,
                            icon = {
                                Icon(
                                    if (playOrderReverse) Icons.AutoMirrored.Rounded.ArrowBack else Icons.AutoMirrored.Rounded.ArrowForward,
                                    contentDescription = "连播方向",
                                    tint = if (playOrderReverse) p.accent else p.textMuted,
                                    modifier = Modifier.size(if (compact) 13.dp else 14.dp),
                                )
                            },
                        )
                    }
                }
            } else if (!showTitle) {
                Spacer(modifier = Modifier.width(1.dp))
            }
            if (onOpenDownload != null) {
                SubtleActionIcon(
                    size = if (compact) 26.dp else 30.dp,
                    onClick = onOpenDownload,
                ) {
                    Icon(
                        Icons.Rounded.Download,
                        contentDescription = "离线缓存",
                        tint = p.textSecondary,
                        modifier = Modifier.size(if (compact) 15.dp else 17.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SubtleTextToggle(
    label: String,
    active: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    val p = LocalGlassPalette.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .height(if (compact) 26.dp else 28.dp)
            .clip(shape)
            .background(if (focused) p.accent.copy(alpha = 0.14f) else Color.Transparent)
            .then(if (focused) Modifier.border(BorderStroke(1.3.dp, p.focusRing), shape) else Modifier)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        icon()
        Text(
            text = label,
            color = if (active) p.accent else p.textSecondary,
            fontSize = if (compact) 11.5.sp else 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** 轻量无边框图标按钮：替代满屏厚重圆框，保留清晰触控区与 TV 焦点高亮 */
@Composable
private fun SubtleActionIcon(
    size: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
    active: Boolean = false,
    content: @Composable () -> Unit,
) {
    val p = LocalGlassPalette.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(
                when {
                    focused -> p.accent.copy(alpha = 0.22f)
                    active -> p.accent.copy(alpha = 0.10f)
                    else -> Color.Transparent
                }
            )
            .then(if (focused) Modifier.border(BorderStroke(1.5.dp, p.focusRing), CircleShape) else Modifier)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/** 竖屏详情页「换源 / 切线路」弹窗：集中承载多线路切换、片源测速、选最速与完整竖向片源清单 */
@Composable
private fun VodSourceRouteDialog(
    variants: List<SearchResultItem>,
    selected: SearchResultItem,
    speedOutcomes: Map<String, VodSourceSpeedOutcome>,
    isTesting: Boolean,
    progressText: String,
    routes: List<PlayRouteGroup>,
    selectedRouteIndex: Int,
    onSelectVariant: (SearchResultItem) -> Unit,
    onSelectRoute: (Int) -> Unit,
    onToggleProbe: () -> Unit,
    onSelectFastest: () -> Unit,
    onDismiss: () -> Unit,
) {
    val title = when {
        variants.size > 1 && routes.size > 1 -> "片源与线路 (${variants.size})"
        variants.size > 1 -> "切换片源 (${variants.size})"
        else -> "切换线路 (${routes.size})"
    }
    GlassModalDialog(
        title = title,
        onDismiss = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (routes.size > 1) {
                PlayRouteSelectorStrip(
                    routes = routes,
                    selectedIndex = selectedRouteIndex,
                    onSelect = onSelectRoute,
                )
            }
            if (variants.size > 1) {
                LandscapeSourceListPanel(
                    variants = variants,
                    selected = selected,
                    speedOutcomes = speedOutcomes,
                    isTesting = isTesting,
                    progressText = progressText,
                    onSelect = onSelectVariant,
                    onToggleProbe = onToggleProbe,
                    onSelectFastest = onSelectFastest,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 140.dp, max = 320.dp),
                )
            }
        }
    }
}
