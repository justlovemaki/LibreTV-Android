package com.libretv.android.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.libretv.android.data.model.LiveChannel
import com.libretv.android.data.model.LiveEpgResponse
import com.libretv.android.data.model.LiveProbeOutcome
import com.libretv.android.ui.DeviceFormFactor
import com.libretv.android.ui.player.GlassVideoPlayer
import com.libretv.android.ui.theme.GlassActionButton
import com.libretv.android.ui.theme.GlassChip
import com.libretv.android.ui.theme.GlassSurface
import com.libretv.android.ui.theme.LocalGlassPalette
import com.libretv.android.viewmodel.MainViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun IptvScreen(
    vm: MainViewModel,
    formFactor: DeviceFormFactor,
    bottomPadding: PaddingValues,
) {
    val state by vm.uiState.collectAsState()
    val liveSources by vm.allLiveSources.collectAsState()
    val favorites by vm.favoriteChannels.collectAsState()
    val p = LocalGlassPalette.current
    val filteredChannels = remember(
        state.channels,
        state.selectedGroup,
        state.channelSearchQuery,
        state.channelFilter,
        state.probeOutcomes,
        favorites,
    ) {
        vm.getFilteredChannels()
    }

    val isWide = formFactor != DeviceFormFactor.PHONE_PORTRAIT
    val padH = if (formFactor == DeviceFormFactor.TV) 22.dp else 12.dp

    if (isWide) {
        // 横屏 / 平板 / Android TV：左侧大屏播放器 + EPG，右侧频道分组与列表
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = padH, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(
                modifier = Modifier.weight(1.45f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                LivePlayerPane(vm = vm, modifier = Modifier.fillMaxWidth().weight(1f))
                state.currentEpg?.let { epg ->
                    EpgGlassCard(epg = epg)
                }
            }
            ChannelBrowserPane(
                vm = vm,
                liveSources = liveSources,
                filteredChannels = filteredChannels,
                favorites = favorites,
                modifier = Modifier.weight(1f).fillMaxHeight(),
                bottomSpace = 12.dp,
            )
        }
    } else {
        // 手机竖屏：顶部 16:9 播放器 + EPG + 底部频道浏览
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = padH, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            LivePlayerPane(
                vm = vm,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f),
            )
            state.currentEpg?.let { epg ->
                EpgGlassCard(epg = epg)
            }
            ChannelBrowserPane(
                vm = vm,
                liveSources = liveSources,
                filteredChannels = filteredChannels,
                favorites = favorites,
                modifier = Modifier.fillMaxWidth().weight(1f),
                bottomSpace = bottomPadding.calculateBottomPadding() + 12.dp,
            )
        }
    }
}

@Composable
private fun LivePlayerPane(
    vm: MainViewModel,
    modifier: Modifier,
) {
    val state by vm.uiState.collectAsState()
    val p = LocalGlassPalette.current
    val livePlayback = state.playback?.takeIf { it.isLive }

    GlassSurface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        elevated = true,
    ) {
        if (livePlayback != null) {
            GlassVideoPlayer(
                playback = livePlayback,
                okHttpClient = vm.apiClient.okHttpClient,
                onToggleFullscreen = { vm.setPlayerFullscreen(!livePlayback.isFullscreen) },
                onPrev = { vm.switchChannelRelative(-1) },
                onNext = { vm.switchChannelRelative(1) },
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(20.dp)),
            )
        } else {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.LiveTv, contentDescription = null, tint = p.accent, modifier = Modifier.size(44.dp))
                    Text("选择一个频道开始观看直播", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = if (state.serverVerified && state.serverConfig.useServerLiveProxy)
                            "已启用 LibreTV 服务端直播流代理与分片测活"
                        else
                            "当前为客户端直连模式（可在设置中连接 LibreTV 开启代理）",
                        color = p.textMuted,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun EpgGlassCard(epg: LiveEpgResponse) {
    val p = LocalGlassPalette.current
    var expanded by remember(epg.channelId) { mutableStateOf(false) }
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        onClick = { if (epg.programs.isNotEmpty()) expanded = !expanded },
        focusScale = 1.01f,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.CalendarMonth, contentDescription = null, tint = p.accent, modifier = Modifier.size(16.dp))
                Text(
                    text = epg.current?.let { "正在播出：${it.title} (${fmt.format(Date(it.start))}-${fmt.format(Date(it.stop))})" }
                        ?: "暂无当前节目单",
                    color = p.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            epg.next?.let { next ->
                Text(
                    text = "稍后：${next.title} (${fmt.format(Date(next.start))})",
                    color = p.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (expanded && epg.programs.isNotEmpty()) {
                Spacer(modifier = Modifier.height(4.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    epg.programs.take(8).forEach { prog ->
                        Text(
                            text = "${fmt.format(Date(prog.start))} - ${fmt.format(Date(prog.stop))}  ${prog.title}",
                            color = if (prog.start == epg.current?.start) p.accent else p.textSecondary,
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

@Composable
private fun ChannelBrowserPane(
    vm: MainViewModel,
    liveSources: List<com.libretv.android.data.model.LiveSourceConfig>,
    filteredChannels: List<LiveChannel>,
    favorites: Set<String>,
    modifier: Modifier,
    bottomSpace: androidx.compose.ui.unit.Dp,
) {
    val state by vm.uiState.collectAsState()
    val p = LocalGlassPalette.current

    GlassSurface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        contentPadding = PaddingValues(12.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 直播源选择条
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(liveSources, key = { it.url }) { src ->
                    GlassChip(
                        label = src.name,
                        selected = state.selectedLiveSourceUrl == src.url,
                        onClick = { vm.loadLiveSource(src) },
                    )
                }
            }

            // 搜索 + 测活 + 刷新
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedTextField(
                    value = state.channelSearchQuery,
                    onValueChange = vm::setChannelSearchQuery,
                    placeholder = { Text("搜索频道 (${filteredChannels.size})", fontSize = 12.sp, color = p.textMuted) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = p.textMuted, modifier = Modifier.size(16.dp)) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f).height(48.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = p.accent,
                        unfocusedBorderColor = p.glassBorderTop,
                        focusedTextColor = p.textPrimary,
                        unfocusedTextColor = p.textPrimary,
                    ),
                )
                GlassActionButton(
                    primary = state.isProbing,
                    onClick = { vm.toggleLiveProbe() },
                ) {
                    Icon(
                        if (state.isProbing) Icons.Rounded.Stop else Icons.Rounded.NetworkCheck,
                        contentDescription = "测活",
                        modifier = Modifier.size(16.dp),
                    )
                    Text(if (state.isProbing) "停止" else "测活", fontSize = 12.sp)
                }
                GlassSurface(
                    shape = RoundedCornerShape(12.dp),
                    onClick = {
                        liveSources.find { it.url == state.selectedLiveSourceUrl }?.let { vm.loadLiveSource(it, force = true) }
                    },
                    contentPadding = PaddingValues(10.dp),
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "刷新", tint = p.textPrimary, modifier = Modifier.size(18.dp))
                }
            }

            // 筛选条 + 测活进度
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GlassChip(label = "全部", selected = state.channelFilter == "all", onClick = { vm.setChannelFilter("all") })
                    GlassChip(label = "可用", selected = state.channelFilter == "available", onClick = { vm.setChannelFilter("available") })
                    GlassChip(label = "收藏", selected = state.channelFilter == "favorites", onClick = { vm.setChannelFilter("favorites") })
                }
                if (state.probeProgressText.isNotBlank()) {
                    Text(state.probeProgressText, color = p.accent, fontSize = 11.sp, maxLines = 1)
                }
            }

            // 分组芯片
            if (state.channelGroups.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        GlassChip(
                            label = "全部分组",
                            selected = state.selectedGroup == "__all__",
                            onClick = { vm.setChannelGroup("__all__") },
                        )
                    }
                    items(state.channelGroups) { grp ->
                        GlassChip(
                            label = grp,
                            selected = state.selectedGroup == grp,
                            onClick = { vm.setChannelGroup(grp) },
                        )
                    }
                }
            }

            // 频道列表
            if (state.liveLoading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = p.accent)
                }
            } else if (state.liveError != null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(state.liveError ?: "加载失败", color = p.danger, fontSize = 13.sp)
                }
            } else if (filteredChannels.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("没有匹配的频道", color = p.textMuted, fontSize = 13.sp)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = bottomSpace),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(filteredChannels, key = { "${it.id}_${it.url}" }) { ch ->
                        ChannelRowCard(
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
}

@Composable
private fun ChannelRowCard(
    channel: LiveChannel,
    selected: Boolean,
    isFavorite: Boolean,
    probe: LiveProbeOutcome?,
    onClick: () -> Unit,
    onToggleFav: () -> Unit,
) {
    val p = LocalGlassPalette.current
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        selected = selected,
        onClick = onClick,
        focusScale = 1.02f,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!channel.logo.isNullOrBlank()) {
                AsyncImage(
                    model = channel.logo,
                    contentDescription = channel.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0x18FFFFFF))
                        .padding(2.dp),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0x18FFFFFF)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.LiveTv, contentDescription = null, tint = p.accent, modifier = Modifier.size(16.dp))
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = channel.name,
                    color = p.textPrimary,
                    fontSize = 13.sp,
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
                        val spd = probe.kbps?.let {
                            if (it >= 1000) String.format("%.1fM", it / 1000f) else "${it}K"
                        }.orEmpty()
                        val combined = listOf(ms, spd).filter { it.isNotEmpty() }.joinToString("·").ifEmpty { "可用" }
                        combined to if ((probe.kbps ?: 9999) < 350) p.warning else p.success
                    }
                    probe.timedOut == true -> "超时" to p.warning
                    else -> "无效" to p.danger
                }
                Text(
                    text = badgeText,
                    color = badgeColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            IconButton(onClick = onToggleFav, modifier = Modifier.size(30.dp)) {
                Icon(
                    if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = "收藏",
                    tint = if (isFavorite) Color(0xFFF43F5E) else p.textMuted,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
