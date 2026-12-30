package com.libretv.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.libretv.android.data.model.DownloadStatus
import com.libretv.android.data.model.SearchResultItem
import com.libretv.android.data.model.VodSourceSpeedOutcome
import com.libretv.android.ui.AdaptiveMetrics
import com.libretv.android.ui.player.GlassVideoPlayer
import com.libretv.android.ui.screens.settings.BatchDownloadDialog
import com.libretv.android.ui.screens.vod.SearchResultSuggestionStrip
import com.libretv.android.ui.screens.vod.TvBoxSearchHub
import com.libretv.android.ui.theme.CinemaPosterCard
import com.libretv.android.ui.theme.GlassIconButton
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
) {
    val state by vm.uiState.collectAsState()
    val allVodSources by vm.allVodSources.collectAsState()
    val disabledKeys by vm.disabledVodKeys.collectAsState()
    val vodGroups by vm.vodGroups.collectAsState()
    val searchHistory by vm.searchHistory.collectAsState()
    val downloadTasks by vm.downloadTasks.collectAsState()
    val activeDlCount = downloadTasks.count { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED }
    val p = LocalGlassPalette.current

    if (state.selectedVodItem != null) {
        VodDetailScreen(vm = vm, metrics = metrics, bottomPadding = bottomPadding)
        return
    }

    val enabledCount = allVodSources.count { !disabledKeys.contains(it.key) }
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
                keyboardActions = KeyboardActions(onSearch = { vm.searchVod() }),
                modifier = Modifier.weight(1f),
            )
            if (metrics.isLandscapeOrWide && (vodGroups.isNotEmpty() || state.vodSearching)) {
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
                onClick = { vm.searchVod() },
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
                    if (vodGroups.isNotEmpty() || state.vodSearching) {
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

        if (vodGroups.isEmpty() && !state.vodSearching) {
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
                    onExecuteSearch = { kw, forceRaw -> vm.searchVod(keywordOverride = kw, forceRaw = forceRaw) },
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
                onSelect = { kw, forceRaw -> vm.searchVod(keywordOverride = kw, forceRaw = forceRaw) },
            )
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

@Composable
private fun VodDetailScreen(
    vm: MainViewModel,
    metrics: AdaptiveMetrics,
    bottomPadding: PaddingValues,
) {
    val state by vm.uiState.collectAsState()
    val castState by vm.castState.collectAsState()
    val downloadTasks by vm.downloadTasks.collectAsState()
    val p = LocalGlassPalette.current
    val item = state.selectedVodItem ?: return
    val detail = state.currentVodDetail
    val episodes = detail?.normalizedEpisodes().orEmpty()
    val orderedEpisodes = remember(episodes, state.episodeDescending) {
        val indexed = episodes.mapIndexed { idx, ep -> idx to ep }
        if (state.episodeDescending) indexed.reversed() else indexed
    }
    val vodPlayback = state.playback?.takeIf { !it.isLive }
    var showBatchDownload by remember { mutableStateOf(false) }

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
        // 横屏 / 平板 / TV 专属详情页：左 62% 极简一键全屏预览窗 + 底部常驻 TV 快捷栏 + 右 38% 选集/片源/简介侧栏
        var sideTab by remember { mutableStateOf("episodes") }
        val hasMultiSources = state.vodSourceVariants.size > 1
        val playerStageFocusRequester = remember { FocusRequester() }
        val engineState by vm.playbackEngine.state.collectAsState()

        // 进入点播详情并起播时，自动将遥控器焦点放到视频预览窗：按 1 下确认键即可秒进全屏！
        LaunchedEffect(item.vodId, vodPlayback != null) {
            if (vodPlayback != null && !vodPlayback.isFullscreen) {
                runCatching { playerStageFocusRequester.requestFocus() }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = if (metrics.isTv) 18.dp else 10.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier
                    .weight(1.62f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(18.dp))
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
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }

                // 播放器正下方常驻 TV 快捷操作条（遥控器 1 步直达全屏 / 播放暂停 / 下一集 / 最速源 / 返回，绝不重叠遮挡视频）
                LiquidGlassBox(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    subtle = true,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        GlassIconButton(size = 36.dp, subtle = true, onClick = { vm.closeVodDetail() }) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = p.textPrimary, modifier = Modifier.size(17.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = detail?.videoInfo?.title ?: item.name,
                                color = p.textPrimary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val curEpLabel = episodes.getOrNull(state.currentEpisodeIndex)?.name?.takeIf { it.isNotBlank() }
                            Text(
                                text = listOfNotNull(item.sourceName, curEpLabel).joinToString(" · "),
                                color = p.accent,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (vodPlayback != null) {
                            GlassIconButton(
                                size = 36.dp,
                                subtle = true,
                                onClick = { vm.playbackEngine.togglePlayPause() },
                            ) {
                                Icon(
                                    if (engineState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (engineState.isPlaying) "暂停" else "播放",
                                    tint = p.textPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            GlassIconButton(
                                size = 36.dp,
                                selected = castState.connectedDevice != null,
                                subtle = castState.connectedDevice == null,
                                onClick = { vm.openCastDialog() },
                            ) {
                                Icon(
                                    if (castState.connectedDevice != null) Icons.Rounded.CastConnected else Icons.Rounded.Cast,
                                    contentDescription = "多协议投屏",
                                    tint = if (castState.connectedDevice != null) p.accent else p.textPrimary,
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                        }
                        if (hasMultiSources) {
                            LiquidButton(
                                compact = true,
                                onClick = { vm.selectFastestVodSource() },
                            ) {
                                Icon(Icons.Rounded.Bolt, contentDescription = null, tint = p.success, modifier = Modifier.size(15.dp))
                                Text("最速源", fontSize = 12.sp)
                            }
                        }
                        if (vm.hasAdjacentEpisode(forward = true)) {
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

            LiquidGlassBox(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                shape = RoundedCornerShape(20.dp),
                subtle = true,
                contentPadding = PaddingValues(12.dp),
            ) {
                val sideOptions = remember(episodes.size, state.vodSourceVariants.size) {
                    buildList {
                        add("episodes" to "选集(${episodes.size})")
                        if (hasMultiSources) add("sources" to "片源(${state.vodSourceVariants.size})")
                        add("info" to "简介")
                    }
                }
                if (sideTab == "sources" && !hasMultiSources) sideTab = "episodes"

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassSegmentedControl(
                        options = sideOptions,
                        selectedKey = sideTab,
                        onSelect = { sideTab = it },
                        modifier = Modifier.fillMaxWidth(),
                        fillWidth = true,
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
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (episodes.isNotEmpty()) {
                                EpisodeSortAndDirectionBar(
                                    showTitle = false,
                                    episodeCount = episodes.size,
                                    descending = state.episodeDescending,
                                    playOrderReverse = state.playOrderReverse,
                                    onToggleDescending = vm::toggleEpisodeDescending,
                                    onToggleDirection = vm::togglePlayOrderReverse,
                                    onOpenDownload = { showBatchDownload = true },
                                )
                            }
                            LazyVerticalGrid(
                                columns = GridCells.Adaptive(minSize = 72.dp),
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(6.dp),
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                verticalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                itemsIndexed(orderedEpisodes, key = { _, pair -> "lep_${pair.first}" }) { _, (origIdx, ep) ->
                                    LiquidGlassBox(
                                        shape = RoundedCornerShape(10.dp),
                                        selected = origIdx == state.currentEpisodeIndex,
                                        onClick = { vm.playVodEpisode(origIdx) },
                                        focusScale = 1.05f,
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 9.dp),
                                    ) {
                                        Text(
                                            text = ep.name ?: "第${origIdx + 1}集",
                                            color = p.textPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = if (origIdx == state.currentEpisodeIndex) FontWeight.Bold else FontWeight.Normal,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.align(Alignment.Center),
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            detail?.videoInfo?.let { info ->
                                val meta = listOfNotNull(info.year, info.area, info.typeName, info.remarks)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · ")
                                if (meta.isNotBlank()) Text(meta, color = p.accent, fontSize = 12.sp)
                                if (!info.director.isNullOrBlank()) Text("导演：${info.director}", color = p.textSecondary, fontSize = 12.sp)
                                if (!info.actor.isNullOrBlank()) Text("主演：${info.actor}", color = p.textSecondary, fontSize = 12.sp)
                                if (!info.desc.isNullOrBlank()) Text(info.desc, color = p.textMuted, fontSize = 12.sp, lineHeight = 18.sp)
                            }
                        }
                    }
                }
            }
        }
    } else {
        // 手机竖屏专属详情页：贴顶 16:9 播放器 + 紧凑标题信息 + 简洁 4 列选集网格
        var descExpanded by remember { mutableStateOf(false) }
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
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    LiquidGlassBox(
                        modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
                        shape = CircleShape,
                        strong = true,
                        onClick = { vm.closeVodDetail() },
                        contentPadding = PaddingValues(7.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = Color.White, modifier = Modifier.size(17.dp))
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 12.dp)
                    .padding(bottom = bottomPadding.calculateBottomPadding() + 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = detail?.videoInfo?.title ?: item.name,
                        color = p.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    val meta = listOfNotNull(
                        item.sourceName,
                        detail?.videoInfo?.year,
                        detail?.videoInfo?.area,
                        detail?.videoInfo?.typeName,
                        detail?.videoInfo?.remarks,
                    ).filter { it.isNotBlank() }.joinToString(" · ")
                    if (meta.isNotBlank()) Text(meta, color = p.accent, fontSize = 12.sp)
                    detail?.videoInfo?.desc?.takeIf { it.isNotBlank() }?.let { desc ->
                        LiquidGlassBox(
                            shape = RoundedCornerShape(12.dp),
                            subtle = true,
                            onClick = { descExpanded = !descExpanded },
                            focusScale = 1.0f,
                            contentPadding = PaddingValues(10.dp),
                        ) {
                            Text(
                                text = desc,
                                color = p.textMuted,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                maxLines = if (descExpanded) 12 else 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                if (state.vodSourceVariants.size > 1) {
                    SourceVariantSection(
                        variants = state.vodSourceVariants,
                        selected = item,
                        speedOutcomes = state.vodSpeedOutcomes,
                        isTesting = state.vodSpeedTesting,
                        progressText = state.vodSpeedProgress,
                        compact = false,
                        onSelect = vm::switchVodSource,
                        onToggleProbe = { vm.probeVodSources() },
                        onSelectFastest = { vm.selectFastestVodSource() },
                    )
                }

                if (state.vodDetailError != null) {
                    Text(state.vodDetailError ?: "加载失败", color = p.danger, fontSize = 13.sp)
                } else {
                    EpisodeSortAndDirectionBar(
                        showTitle = true,
                        episodeCount = episodes.size,
                        descending = state.episodeDescending,
                        playOrderReverse = state.playOrderReverse,
                        onToggleDescending = vm::toggleEpisodeDescending,
                        onToggleDirection = vm::togglePlayOrderReverse,
                        onOpenDownload = if (episodes.isNotEmpty()) ({ showBatchDownload = true }) else null,
                    )
                    orderedEpisodes.chunked(4).forEach { row ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { (origIdx, ep) ->
                                LiquidGlassBox(
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(11.dp),
                                    selected = origIdx == state.currentEpisodeIndex,
                                    onClick = { vm.playVodEpisode(origIdx) },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp),
                                ) {
                                    Text(
                                        text = ep.name ?: "第${origIdx + 1}集",
                                        color = p.textPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = if (origIdx == state.currentEpisodeIndex) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.align(Alignment.Center),
                                    )
                                }
                            }
                            repeat(4 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

/** 复用的片源测速与一键选最速模块（竖屏/横屏/TV 共享） */
@Composable
private fun SourceVariantSection(
    variants: List<SearchResultItem>,
    selected: SearchResultItem,
    speedOutcomes: Map<String, VodSourceSpeedOutcome>,
    isTesting: Boolean,
    progressText: String,
    compact: Boolean,
    onSelect: (SearchResultItem) -> Unit,
    onToggleProbe: () -> Unit,
    onSelectFastest: () -> Unit,
) {
    val p = LocalGlassPalette.current
    val bestKey = remember(speedOutcomes) {
        speedOutcomes.values.filter { it.ok }.minByOrNull { it.rankScore() }?.variantKey
    }
    val sortedVariants = remember(variants, selected, speedOutcomes) {
        sortVodVariants(variants, selected, speedOutcomes)
    }

    Column(verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "片源 (${variants.size})",
                    color = p.textPrimary,
                    fontSize = if (compact) 12.5.sp else 13.5.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (progressText.isNotBlank()) {
                    Text(
                        text = progressText,
                        color = p.textMuted,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LiquidGlassBox(
                    modifier = Modifier.height(32.dp),
                    shape = RoundedCornerShape(999.dp),
                    selected = isTesting,
                    subtle = !isTesting,
                    onClick = onToggleProbe,
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxHeight(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (isTesting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(12.dp),
                                color = p.accent,
                                strokeWidth = 1.8.dp,
                            )
                            Icon(Icons.Rounded.Stop, contentDescription = "停止测速", tint = p.warning, modifier = Modifier.size(13.dp))
                        } else {
                            Icon(Icons.Rounded.Speed, contentDescription = "片源测速", tint = p.textSecondary, modifier = Modifier.size(13.dp))
                        }
                        Text(
                            text = if (isTesting) "停止" else "测速",
                            color = p.textPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                LiquidGlassBox(
                    modifier = Modifier.height(32.dp),
                    shape = RoundedCornerShape(999.dp),
                    selected = bestKey != null,
                    onClick = onSelectFastest,
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxHeight(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Bolt,
                            contentDescription = "选最速片源",
                            tint = if (bestKey != null) p.success else p.accent,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = "选最速",
                            color = p.textPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }

        val cardWidth = if (compact) 118.dp else 132.dp
        val rowState = rememberLazyListState()
        LaunchedEffect(selected.sourceKey, selected.vodId) {
            rowState.animateScrollToItem(0)
        }
        LazyRow(
            state = rowState,
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(sortedVariants, key = { _, v -> "sv_${v.sourceKey}_${v.vodId}" }) { _, variant ->
                val vKey = "${variant.sourceKey}_${variant.vodId}"
                val isCurrent = variant.sourceKey == selected.sourceKey && variant.vodId == selected.vodId
                val outcome = speedOutcomes[vKey]
                val isFastest = bestKey != null && bestKey == vKey
                val speedColor = speedBadgeColor(outcome, p)

                LiquidGlassBox(
                    modifier = Modifier.width(cardWidth).animateItem(),
                    shape = RoundedCornerShape(12.dp),
                    selected = isCurrent,
                    subtle = !isCurrent,
                    onClick = { onSelect(variant) },
                    focusScale = 1.03f,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (isFastest) {
                                Icon(
                                    Icons.Rounded.Bolt,
                                    contentDescription = "最速",
                                    tint = p.success,
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                            Text(
                                text = variant.sourceName.ifBlank { variant.sourceKey },
                                color = if (outcome?.ok == false) p.textMuted else p.textPrimary,
                                fontSize = 12.sp,
                                fontWeight = if (isCurrent || isFastest) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val subLine = outcome?.formatBadge()
                            ?: variant.remarks?.takeIf { it.isNotBlank() }?.take(10)
                            ?: if (isTesting) "测速中..." else "待测速"
                        Text(
                            text = subLine,
                            color = speedColor,
                            fontSize = 10.sp,
                            fontWeight = if (outcome != null) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** 横屏/平板/TV 详情页侧栏专属的竖向「片源」面板（充分利用侧栏高度，彻底避免横屏窄栏拥挤） */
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

/** 选集正序/倒序、连播方向与收起式缓存入口统一控制栏（竖屏/横屏共用，等高 30.dp） */
@Composable
private fun EpisodeSortAndDirectionBar(
    showTitle: Boolean,
    episodeCount: Int,
    descending: Boolean,
    playOrderReverse: Boolean,
    onToggleDescending: () -> Unit,
    onToggleDirection: () -> Unit,
    onOpenDownload: (() -> Unit)? = null,
) {
    val p = LocalGlassPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        if (showTitle) {
            Text(
                text = "选集 ($episodeCount)",
                color = p.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Row(
            modifier = if (showTitle) Modifier else Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (episodeCount > 1) {
                LiquidGlassBox(
                    modifier = (if (showTitle) Modifier else Modifier.weight(1f)).height(30.dp),
                    shape = RoundedCornerShape(999.dp),
                    selected = descending,
                    subtle = !descending,
                    onClick = onToggleDescending,
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Rounded.SwapVert, contentDescription = "切换排序", tint = if (descending) p.accent else p.textSecondary, modifier = Modifier.size(13.dp))
                        Text(
                            text = if (descending) "倒序" else "正序",
                            color = p.textPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                LiquidGlassBox(
                    modifier = (if (showTitle) Modifier else Modifier.weight(1f)).height(30.dp),
                    shape = RoundedCornerShape(999.dp),
                    selected = playOrderReverse,
                    subtle = !playOrderReverse,
                    onClick = onToggleDirection,
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            if (playOrderReverse) Icons.AutoMirrored.Rounded.ArrowBack else Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = "连播方向",
                            tint = if (playOrderReverse) p.accent else p.textSecondary,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = if (playOrderReverse) "向左连播" else "向右连播",
                            color = p.textPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            } else if (!showTitle) {
                Spacer(modifier = Modifier.weight(1f))
            }
            if (onOpenDownload != null) {
                GlassIconButton(
                    size = 30.dp,
                    subtle = true,
                    onClick = onOpenDownload,
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = "离线缓存", tint = p.textSecondary, modifier = Modifier.size(15.dp))
                }
            }
        }
    }
}
