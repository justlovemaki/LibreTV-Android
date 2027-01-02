package com.fongmi.android.tv.libre.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.MenuOpen
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.fongmi.android.tv.libre.data.model.LiveChannel
import com.fongmi.android.tv.libre.data.model.LiveEpgResponse
import com.fongmi.android.tv.libre.data.model.LiveProbeOutcome
import com.fongmi.android.tv.libre.data.model.LiveSourceConfig
import com.fongmi.android.tv.libre.ui.AdaptiveMetrics
import com.fongmi.android.tv.libre.ui.player.GlassVideoPlayer
import com.fongmi.android.tv.libre.ui.theme.GlassIconButton
import com.fongmi.android.tv.libre.ui.theme.GlassModalDialog
import com.fongmi.android.tv.libre.ui.theme.GlassPillTab
import com.fongmi.android.tv.libre.ui.theme.GlassTextField
import com.fongmi.android.tv.libre.ui.theme.LiquidButton
import com.fongmi.android.tv.libre.ui.theme.LiquidGlassBox
import com.fongmi.android.tv.libre.ui.theme.LocalGlassPalette
import com.fongmi.android.tv.libre.viewmodel.MainViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IptvScreen(
    vm: MainViewModel,
    metrics: AdaptiveMetrics,
    bottomPadding: PaddingValues,
    onEnterPip: (() -> Unit)? = null,
) {
    val state by vm.iptvUiState.collectAsState()
    val castState by vm.castState.collectAsState()
    val liveSources by vm.allLiveSources.collectAsState()
    val favorites by vm.favoriteChannels.collectAsState()
    val filteredChannels by vm.filteredChannels.collectAsState()
    var showSourcePicker by remember { mutableStateOf(false) }

    val activeSource = liveSources.find { it.url == state.selectedLiveSourceUrl } ?: liveSources.firstOrNull()
    val activeSourceName = activeSource?.name ?: "选择直播源"

    if (metrics.isPortrait) {
        val p = LocalGlassPalette.current
        val pullRefreshState = rememberPullToRefreshState()
        val isListRefreshing = state.liveLoading && state.channels.isNotEmpty()
        // 手机竖屏专属排版：无边距贴顶 16:9 播放器 + 极简 EPG 条 + 支持下拉刷新的清爽频道列表
        Column(modifier = Modifier.fillMaxSize()) {
            LivePlayerStage(
                vm = vm,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f),
                cornerRadius = 0.dp,
                onEnterPip = onEnterPip,
            )
            state.currentEpg?.let { epg ->
                CompactEpgStrip(epg = epg)
            }
            PullToRefreshBox(
                isRefreshing = isListRefreshing,
                onRefresh = { activeSource?.let { vm.loadLiveSource(it, force = true) } },
                state = pullRefreshState,
                indicator = {
                    val pullFraction = pullRefreshState.distanceFraction.coerceIn(0f, 1f)
                    if (isListRefreshing || pullFraction > 0.05f) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 12.dp * if (isListRefreshing) 1f else pullFraction),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isListRefreshing) {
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
                modifier = Modifier.fillMaxWidth().weight(1f),
            ) {
                ChannelBrowserSection(
                    vm = vm,
                    activeSourceName = activeSourceName,
                    liveSources = liveSources,
                    filteredChannels = filteredChannels,
                    favorites = favorites,
                    onOpenSourcePicker = { showSourcePicker = true },
                    bottomSpace = bottomPadding.calculateBottomPadding() + 14.dp,
                    compactHeader = false,
                    hasPullToRefresh = true,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    } else {
        // 横屏 / 平板 / TV 专属排版：左 62% 极简一键全屏预览窗 + 底部常驻 TV 快捷栏 + 右 38% 选台列表
        var drawerVisible by remember { mutableStateOf(true) }
        val p = LocalGlassPalette.current
        val livePlayback = state.playback?.takeIf { it.isLive }
        val engineState by vm.playbackEngine.state.collectAsState()
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = if (metrics.isTv) 18.dp else 10.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier
                    .weight(if (drawerVisible) 1.62f else 1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 纯净一键全屏预览窗：不叠 10 个小控制按钮，点击画面或按确认键 1 步直达全屏！
                LivePlayerStage(
                    vm = vm,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    cornerRadius = 18.dp,
                    inlinePreviewMode = true,
                )

                // 播放器正下方常驻 TV 快捷操作与 EPG 信息条
                LiquidGlassBox(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    subtle = true,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
                        val epgCur = state.currentEpg?.current
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = state.currentChannel?.name ?: "未选择频道",
                                color = p.textPrimary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (epgCur != null) {
                                    "${epgCur.title} (${fmt.format(Date(epgCur.start))}-${fmt.format(Date(epgCur.stop))})"
                                } else {
                                    "点击视频画面或再次确认在播频道即可全屏"
                                },
                                color = if (epgCur != null) p.accent else p.textMuted,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        if (livePlayback != null) {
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
                            if (livePlayback.candidates.size > 1) {
                                LiquidButton(
                                    compact = true,
                                    onClick = { vm.cyclePlaybackRoute() },
                                ) {
                                    Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Text("换线路", fontSize = 12.sp)
                                }
                            }
                        }

                        GlassIconButton(
                            size = 36.dp,
                            subtle = true,
                            onClick = { drawerVisible = !drawerVisible },
                        ) {
                            Icon(
                                if (drawerVisible) Icons.AutoMirrored.Rounded.KeyboardArrowRight else Icons.AutoMirrored.Rounded.MenuOpen,
                                contentDescription = if (drawerVisible) "收起频道列表" else "展开频道列表",
                                tint = p.textPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            if (drawerVisible) {
                LiquidGlassBox(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    shape = RoundedCornerShape(20.dp),
                    subtle = true,
                ) {
                    ChannelBrowserSection(
                        vm = vm,
                        activeSourceName = activeSourceName,
                        liveSources = liveSources,
                        filteredChannels = filteredChannels,
                        favorites = favorites,
                        onOpenSourcePicker = { showSourcePicker = true },
                        bottomSpace = 12.dp,
                        compactHeader = true,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    if (showSourcePicker) {
        val selectedUrl = activeSource?.url.orEmpty()
        val selectedIdx = remember(liveSources, selectedUrl) {
            liveSources.indexOfFirst { it.url == selectedUrl }.coerceAtLeast(0)
        }
        val pickerListState = rememberLazyListState(
            initialFirstVisibleItemIndex = (selectedIdx - 1).coerceAtLeast(0),
        )
        val selectedFocusRequester = remember { FocusRequester() }
        LaunchedEffect(selectedIdx, liveSources.size) {
            if (liveSources.isNotEmpty() && selectedIdx in liveSources.indices) {
                pickerListState.scrollToItem((selectedIdx - 1).coerceAtLeast(0))
                runCatching { selectedFocusRequester.requestFocus() }
            }
        }
        GlassModalDialog(title = "选择 IPTV 直播源", onDismiss = { showSourcePicker = false }) {
            val pickerPalette = LocalGlassPalette.current
            LazyColumn(
                state = pickerListState,
                modifier = Modifier.fillMaxWidth().height(if (metrics.isCompactHeight) 220.dp else 300.dp),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(liveSources, key = { idx, src -> "${idx}_${src.url}" }) { idx, src ->
                    val selected = src.url == selectedUrl
                    LiquidGlassBox(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (idx == selectedIdx) Modifier.focusRequester(selectedFocusRequester) else Modifier),
                        shape = RoundedCornerShape(14.dp),
                        selected = selected,
                        onClick = {
                            vm.loadLiveSource(src)
                            showSourcePicker = false
                        },
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 11.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = src.name,
                                    color = if (selected) pickerPalette.accent else pickerPalette.textPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = src.url,
                                    color = pickerPalette.textMuted,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (selected) {
                                Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = "已选中",
                                    tint = pickerPalette.accent,
                                    modifier = Modifier.size(18.dp),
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
private fun LivePlayerStage(
    vm: MainViewModel,
    modifier: Modifier,
    cornerRadius: Dp,
    inlinePreviewMode: Boolean = false,
    onEnterPip: (() -> Unit)? = null,
) {
    val state by vm.iptvUiState.collectAsState()
    val castState by vm.castState.collectAsState()
    val p = LocalGlassPalette.current
    val livePlayback = state.playback?.takeIf { it.isLive }
    val shape = RoundedCornerShape(cornerRadius)

    Box(
        modifier = modifier
            .clip(shape)
            .background(Color.Black),
    ) {
        if (livePlayback != null) {
            GlassVideoPlayer(
                playback = livePlayback,
                engine = vm.playbackEngine,
                onToggleFullscreen = { vm.setPlayerFullscreen(!livePlayback.isFullscreen) },
                onPrev = { vm.switchChannelRelative(-1) },
                onNext = { vm.switchChannelRelative(1) },
                onSwitchRoute = { vm.cyclePlaybackRoute() },
                onCast = { vm.openCastDialog() },
                isCasting = castState.connectedDevice != null,
                onEnterPip = onEnterPip,
                inlinePreviewMode = inlinePreviewMode,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF0A0E1A)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.LiveTv, contentDescription = null, tint = p.accent, modifier = Modifier.size(38.dp))
                    Text("选择频道即刻播放", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun CompactEpgStrip(epg: LiveEpgResponse) {
    val p = LocalGlassPalette.current
    var expanded by remember(epg.channelId) { mutableStateOf(false) }
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val epgInteraction = remember { MutableInteractionSource() }
    val epgFocused by epgInteraction.collectIsFocusedAsState()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (epgFocused) p.glassSurface else p.glassSurfaceSubtle)
            .then(if (epgFocused) Modifier.border(BorderStroke(1.5.dp, p.focusRing)) else Modifier)
            .clickable(
                interactionSource = epgInteraction,
                indication = null,
                enabled = epg.programs.isNotEmpty(),
                onClick = { expanded = !expanded },
            )
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Rounded.CalendarMonth, contentDescription = null, tint = p.accent, modifier = Modifier.size(14.dp))
            Text(
                text = epg.current?.let { "${it.title} (${fmt.format(Date(it.start))}-${fmt.format(Date(it.stop))})" }
                    ?: "暂无当前节目单",
                color = p.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            epg.next?.let { next ->
                Text(
                    text = "稍后 ${next.title}",
                    color = p.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (expanded && epg.programs.isNotEmpty()) {
            epg.programs.take(6).forEach { prog ->
                Text(
                    text = "${fmt.format(Date(prog.start))}  ${prog.title}",
                    color = if (prog.start == epg.current?.start) p.accent else p.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    HorizontalDivider(thickness = 0.5.dp, color = p.hairline)
}

@Composable
private fun ChannelBrowserSection(
    vm: MainViewModel,
    activeSourceName: String,
    liveSources: List<LiveSourceConfig>,
    filteredChannels: List<LiveChannel>,
    favorites: Set<String>,
    onOpenSourcePicker: () -> Unit,
    bottomSpace: Dp,
    compactHeader: Boolean,
    hasPullToRefresh: Boolean = false,
    modifier: Modifier,
) {
    val state by vm.iptvUiState.collectAsState()
    val p = LocalGlassPalette.current
    var searchOpen by remember { mutableStateOf(false) }

    Column(modifier = modifier) {
        // 清晰不拥挤的操作栏：横屏窄栏时分两行，避免源名称与多个按钮挤压重叠
        if (compactHeader) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    LiquidGlassBox(
                        modifier = Modifier.weight(1f).height(34.dp),
                        shape = RoundedCornerShape(999.dp),
                        subtle = true,
                        onClick = onOpenSourcePicker,
                        contentPadding = PaddingValues(horizontal = 11.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "$activeSourceName (${filteredChannels.size})",
                                color = p.textPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(Icons.Rounded.ExpandMore, contentDescription = null, tint = p.textMuted, modifier = Modifier.size(16.dp))
                        }
                    }
                    GlassIconButton(
                        size = 34.dp,
                        selected = searchOpen || state.channelSearchQuery.isNotBlank(),
                        onClick = {
                            searchOpen = !searchOpen
                            if (!searchOpen) vm.setChannelSearchQuery("")
                        },
                    ) {
                        Icon(
                            if (searchOpen) Icons.Rounded.Close else Icons.Rounded.Search,
                            contentDescription = "搜索频道",
                            tint = p.textPrimary,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                    GlassIconButton(
                        size = 34.dp,
                        selected = state.isProbing,
                        onClick = { vm.toggleLiveProbe() },
                    ) {
                        Icon(
                            if (state.isProbing) Icons.Rounded.Stop else Icons.Rounded.NetworkCheck,
                            contentDescription = "测活",
                            tint = if (state.isProbing) p.warning else p.textPrimary,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                    GlassIconButton(
                        size = 34.dp,
                        subtle = true,
                        onClick = {
                            if (!state.liveLoading) {
                                liveSources.find { it.url == state.selectedLiveSourceUrl }?.let { vm.loadLiveSource(it, force = true) }
                            }
                        },
                    ) {
                        if (!hasPullToRefresh && state.liveLoading && state.channels.isNotEmpty()) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                color = p.accent,
                                trackColor = Color.Transparent,
                                strokeWidth = 1.8.dp,
                            )
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = "刷新", tint = p.textSecondary, modifier = Modifier.size(15.dp))
                        }
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LiquidGlassBox(
                    modifier = Modifier.weight(1f).height(36.dp),
                    shape = RoundedCornerShape(999.dp),
                    subtle = true,
                    onClick = onOpenSourcePicker,
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "$activeSourceName (${filteredChannels.size})",
                            color = p.textPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(Icons.Rounded.ExpandMore, contentDescription = null, tint = p.textMuted, modifier = Modifier.size(16.dp))
                    }
                }

                GlassIconButton(
                    size = 36.dp,
                    selected = searchOpen || state.channelSearchQuery.isNotBlank(),
                    onClick = {
                        searchOpen = !searchOpen
                        if (!searchOpen) vm.setChannelSearchQuery("")
                    },
                ) {
                    Icon(
                        if (searchOpen) Icons.Rounded.Close else Icons.Rounded.Search,
                        contentDescription = "搜索频道",
                        tint = p.textPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                }

                GlassIconButton(
                    size = 36.dp,
                    selected = state.isProbing,
                    onClick = { vm.toggleLiveProbe() },
                ) {
                    Icon(
                        if (state.isProbing) Icons.Rounded.Stop else Icons.Rounded.NetworkCheck,
                        contentDescription = "测活",
                        tint = if (state.isProbing) p.warning else p.textPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                }

                GlassIconButton(
                    size = 36.dp,
                    subtle = true,
                    onClick = {
                        if (!state.liveLoading) {
                            liveSources.find { it.url == state.selectedLiveSourceUrl }?.let { vm.loadLiveSource(it, force = true) }
                        }
                    },
                ) {
                    if (!hasPullToRefresh && state.liveLoading && state.channels.isNotEmpty()) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = p.accent,
                            trackColor = Color.Transparent,
                            strokeWidth = 1.8.dp,
                        )
                    } else {
                        Icon(Icons.Rounded.Refresh, contentDescription = "刷新", tint = p.textSecondary, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        // 按需展开的纤细玻璃搜索栏（平时不占空间！）
        AnimatedVisibility(visible = searchOpen) {
            GlassTextField(
                value = state.channelSearchQuery,
                onValueChange = vm::setChannelSearchQuery,
                placeholder = "搜索频道名或分组...",
                height = 38.dp,
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = p.textMuted, modifier = Modifier.size(15.dp)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 8.dp),
            )
        }

        if (state.probeProgressText.isNotBlank()) {
            Text(
                text = state.probeProgressText,
                color = p.accent,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
            )
        }

        // 一体化横向筛选胶囊：全部 / 收藏 / 可用 + 所有分组
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            modifier = Modifier.padding(bottom = 2.dp),
        ) {
            item {
                GlassPillTab(
                    label = "全部",
                    selected = state.channelFilter == "all" && state.selectedGroup == "__all__",
                    onClick = {
                        vm.setChannelFilter("all")
                        vm.setChannelGroup("__all__")
                    },
                )
            }
            item {
                GlassPillTab(
                    label = "收藏",
                    selected = state.channelFilter == "favorites",
                    onClick = {
                        vm.setChannelFilter("favorites")
                        vm.setChannelGroup("__all__")
                    },
                )
            }
            if (state.probeOutcomes.isNotEmpty()) {
                item {
                    GlassPillTab(
                        label = "仅可用",
                        selected = state.channelFilter == "available",
                        onClick = {
                            vm.setChannelFilter("available")
                            vm.setChannelGroup("__all__")
                        },
                    )
                }
            }
            items(state.channelGroups) { grp ->
                GlassPillTab(
                    label = grp,
                    selected = state.channelFilter == "all" && state.selectedGroup == grp,
                    onClick = {
                        vm.setChannelFilter("all")
                        vm.setChannelGroup(grp)
                    },
                )
            }
        }

        HorizontalDivider(thickness = 0.5.dp, color = p.hairline)

        // 清爽无套盒频道列表（仅首次无频道时居中转圈，已有列表刷新时由顶部指示器/按钮单一提示，避免重叠）
        if (state.liveLoading && state.channels.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    color = p.accent,
                    trackColor = Color.Transparent,
                    strokeWidth = 2.6.dp,
                )
            }
        } else if (state.liveError != null && state.channels.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                Text(state.liveError ?: "加载失败", color = p.danger, fontSize = 13.sp)
            }
        } else if (filteredChannels.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("暂无匹配频道", color = p.textMuted, fontSize = 13.sp)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 4.dp, bottom = bottomSpace),
            ) {
                itemsIndexed(
                    filteredChannels,
                    key = { idx, ch -> "${idx}_${ch.id}_${ch.url}" },
                    contentType = { _, _ -> "live_channel_row" },
                ) { _, ch ->
                    CleanChannelRow(
                        channel = ch,
                        selected = state.currentChannel?.url == ch.url,
                        isFavorite = favorites.contains(ch.url),
                        probe = state.probeOutcomes[ch.url],
                        onClick = { vm.playLiveChannel(ch) },
                        onToggleFav = { vm.toggleFavoriteChannel(ch.url) },
                    )
                }
            }
        }
    }
}

@Composable
private fun CleanChannelRow(
    channel: LiveChannel,
    selected: Boolean,
    isFavorite: Boolean,
    probe: LiveProbeOutcome?,
    onClick: () -> Unit,
    onToggleFav: () -> Unit,
) {
    val p = LocalGlassPalette.current
    val context = LocalContext.current
    val logoUrl = channel.logo
    val logoRequest = remember(context, logoUrl) {
        if (logoUrl.isNullOrBlank()) null
        else ImageRequest.Builder(context)
            .data(logoUrl)
            .size(84, 84)
            .precision(Precision.INEXACT)
            .crossfade(false)
            .build()
    }
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val favInteraction = remember { MutableInteractionSource() }
    val favFocused by favInteraction.collectIsFocusedAsState()

    val selectedAndFocused = selected && isFocused
    val rowBg = when {
        selectedAndFocused -> p.selectedFocusGlass
        selected -> p.accentSoft
        isFocused -> p.glassSurface
        else -> Color.Transparent
    }
    val rowFocusBorder = if (selectedAndFocused) p.selectedFocusRing else p.focusRing

    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // 平级焦点区 1：频道播放主体（遥控器与触控清晰高亮，不再与收藏按钮嵌套抢焦点）
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(rowBg)
                    .then(if (isFocused) Modifier.border(BorderStroke(if (selectedAndFocused) 1.8.dp else 1.5.dp, rowFocusBorder), RoundedCornerShape(12.dp)) else Modifier)
                    .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (logoRequest != null) {
                    AsyncImage(
                        model = logoRequest,
                        contentDescription = channel.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(Color(0x14FFFFFF))
                            .padding(2.dp),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (selected) p.accent.copy(alpha = 0.2f) else Color(0x12FFFFFF)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.LiveTv,
                            contentDescription = null,
                            tint = if (selected) p.accent else p.textMuted,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = channel.name,
                        color = if (selected) p.accent else p.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (!channel.group.isNullOrBlank()) {
                            Text(channel.group, color = p.textMuted, fontSize = 11.sp, maxLines = 1)
                        }
                        if (probe?.codec?.contains("hvc", true) == true || probe?.codec?.contains("hev", true) == true) {
                            Text("HEVC", color = p.warning, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                if (probe != null) {
                    val (badgeText, badgeColor) = when {
                        probe.ok -> {
                            val ms = probe.ms?.let { "${it}ms" }.orEmpty()
                            val spd = probe.kbps?.let { kb ->
                                if (kb >= 1000) "${kb / 1000}.${(kb % 1000) / 100}M" else "${kb}K"
                            }.orEmpty()
                            val text = when {
                                ms.isNotEmpty() && spd.isNotEmpty() -> "$ms·$spd"
                                ms.isNotEmpty() -> ms
                                spd.isNotEmpty() -> spd
                                else -> "可用"
                            }
                            text to if ((probe.kbps ?: 9999) < 350) p.warning else p.success
                        }
                        probe.timedOut == true -> "超时" to p.warning
                        else -> "失效" to p.danger
                    }
                    Text(badgeText, color = badgeColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            // 平级焦点区 2：独立收藏按钮（大热区 + 清晰焦点框）
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(if (favFocused) Color(0x30F43F5E) else Color.Transparent)
                    .then(if (favFocused) Modifier.border(BorderStroke(1.5.dp, Color(0xFFF43F5E)), CircleShape) else Modifier)
                    .clickable(interactionSource = favInteraction, indication = null, onClick = onToggleFav),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = "收藏",
                    tint = if (isFavorite) Color(0xFFF43F5E) else p.textMuted.copy(alpha = 0.75f),
                    modifier = Modifier.size(17.dp),
                )
            }
        }
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 18.dp),
            thickness = 0.4.dp,
            color = p.hairline,
        )
    }
}
