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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.libretv.android.data.model.SearchResultItem
import com.libretv.android.ui.DeviceFormFactor
import com.libretv.android.ui.MainDestination
import com.libretv.android.ui.player.GlassVideoPlayer
import com.libretv.android.ui.theme.GlassActionButton
import com.libretv.android.ui.theme.GlassSurface
import com.libretv.android.ui.theme.LocalGlassPalette
import com.libretv.android.viewmodel.MainViewModel

@Composable
fun VodScreen(
    vm: MainViewModel,
    formFactor: DeviceFormFactor,
    bottomPadding: PaddingValues,
) {
    val state by vm.uiState.collectAsState()
    val allVodSources by vm.allVodSources.collectAsState()
    val disabledKeys by vm.disabledVodKeys.collectAsState()
    val p = LocalGlassPalette.current

    if (state.selectedVodItem != null) {
        VodDetailScreen(vm = vm, formFactor = formFactor, bottomPadding = bottomPadding)
        return
    }

    val enabledCount = allVodSources.count { !disabledKeys.contains(it.key) }
    val padH = if (formFactor == DeviceFormFactor.TV) 24.dp else 14.dp
    val minCardWidth = when (formFactor) {
        DeviceFormFactor.TV -> 168.dp
        DeviceFormFactor.TABLET_OR_LANDSCAPE -> 148.dp
        DeviceFormFactor.PHONE_PORTRAIT -> 114.dp
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = padH, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Glass Search Header
        GlassSurface(
            elevated = true,
            shape = RoundedCornerShape(20.dp),
            contentPadding = PaddingValues(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = state.vodSearchQuery,
                        onValueChange = vm::setVodSearchQuery,
                        placeholder = { Text("输入片名、演员，跨源聚合搜索...", fontSize = 13.sp, color = p.textMuted) },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = p.accent, modifier = Modifier.size(18.dp)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { vm.searchVod() }),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = p.accent,
                            unfocusedBorderColor = p.glassBorderTop,
                            focusedTextColor = p.textPrimary,
                            unfocusedTextColor = p.textPrimary,
                        ),
                    )
                    GlassActionButton(primary = true, onClick = { vm.searchVod() }) {
                        Text(if (state.vodSearching) "搜索中" else "搜索", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    GlassSurface(
                        shape = RoundedCornerShape(14.dp),
                        onClick = { vm.selectTab(MainDestination.SETTINGS) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Icon(Icons.Rounded.Tune, contentDescription = "管理点播源", tint = p.textPrimary, modifier = Modifier.size(16.dp))
                            Text("源($enabledCount)", color = p.textPrimary, fontSize = 12.sp)
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(state.vodSearchStatus, color = p.textSecondary, fontSize = 12.sp)
                    if (state.vodSearching) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), color = p.accent, strokeWidth = 2.dp)
                    }
                }
            }
        }

        // Results Grid
        if (state.vodResults.isEmpty() && !state.vodSearching) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                GlassSurface(contentPadding = PaddingValues(24.dp)) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.Movie, contentDescription = null, tint = p.accent, modifier = Modifier.size(40.dp))
                        Text(
                            text = if (enabledCount == 0) "尚未配置点播源" else "输入片名开始聚合搜索",
                            color = p.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (enabledCount == 0) "可连接 LibreTV 服务端同步，或在设置中导入订阅 / 添加 Apple CMS 点播源" else "支持 LibreTV 服务端加速聚合或纯客户端直连搜索",
                            color = p.textMuted,
                            fontSize = 12.sp,
                        )
                        if (enabledCount == 0) {
                            GlassActionButton(primary = true, onClick = { vm.selectTab(MainDestination.SETTINGS) }) {
                                Text("前往配置点播源", fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = minCardWidth),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = bottomPadding.calculateBottomPadding() + 20.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(state.vodResults, key = { "${it.sourceKey}_${it.vodId}" }) { item ->
                    VodResultCard(
                        item = item,
                        imageUrl = vm.resolveImageUrl(item.pic),
                        onClick = { vm.openVodDetail(item) },
                    )
                }
            }
        }
    }
}

@Composable
private fun VodResultCard(
    item: SearchResultItem,
    imageUrl: String,
    onClick: () -> Unit,
) {
    val p = LocalGlassPalette.current
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        onClick = onClick,
        focusScale = 1.045f,
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.72f)
                    .background(Color(0x1FFFFFFF)),
            ) {
                if (imageUrl.isNotBlank()) {
                    AsyncImage(
                        model = imageUrl,
                        contentDescription = item.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(Icons.Rounded.Movie, contentDescription = null, tint = p.textMuted, modifier = Modifier.align(Alignment.Center).size(30.dp))
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .align(Alignment.BottomCenter)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC020617))))
                )
                if (item.sourceName.isNotBlank()) {
                    Text(
                        text = item.sourceName,
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xB32563EB))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                if (!item.remarks.isNullOrBlank()) {
                    Text(
                        text = item.remarks,
                        color = Color(0xFF86EFAC),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp),
                    )
                }
            }
            Column(modifier = Modifier.padding(horizontal = 9.dp, vertical = 8.dp)) {
                Text(
                    text = item.name,
                    color = p.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = listOfNotNull(item.year, item.typeName).filter { it.isNotBlank() }.joinToString(" · ")
                if (sub.isNotBlank()) {
                    Text(sub, color = p.textMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun VodDetailScreen(
    vm: MainViewModel,
    formFactor: DeviceFormFactor,
    bottomPadding: PaddingValues,
) {
    val state by vm.uiState.collectAsState()
    val p = LocalGlassPalette.current
    val item = state.selectedVodItem ?: return
    val detail = state.currentVodDetail
    val episodes = detail?.normalizedEpisodes().orEmpty()
    val vodPlayback = state.playback?.takeIf { !it.isLive }
    val isWide = formFactor != DeviceFormFactor.PHONE_PORTRAIT
    val padH = if (formFactor == DeviceFormFactor.TV) 22.dp else 12.dp

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = padH, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Top back bar
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GlassActionButton(onClick = { vm.closeVodDetail() }) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", modifier = Modifier.size(16.dp))
                Text("返回搜索", fontSize = 13.sp)
            }
            Text(
                text = detail?.videoInfo?.title ?: item.name,
                color = p.textPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(item.sourceName, color = p.accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }

        if (state.vodDetailLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = p.accent)
            }
            return
        }

        if (state.vodDetailError != null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                GlassSurface(contentPadding = PaddingValues(20.dp)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(state.vodDetailError ?: "加载失败", color = p.danger, fontSize = 13.sp)
                        GlassActionButton(primary = true, onClick = { vm.openVodDetail(item) }) {
                            Text("重试", fontSize = 13.sp)
                        }
                    }
                }
            }
            return
        }

        if (isWide) {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1.45f).fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GlassSurface(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        shape = RoundedCornerShape(20.dp),
                        elevated = true,
                    ) {
                        if (vodPlayback != null) {
                            GlassVideoPlayer(
                                playback = vodPlayback,
                                okHttpClient = vm.apiClient.okHttpClient,
                                onToggleFullscreen = { vm.setPlayerFullscreen(!vodPlayback.isFullscreen) },
                                onPrev = if (state.currentEpisodeIndex > 0) ({ vm.playVodEpisode(state.currentEpisodeIndex - 1) }) else null,
                                onNext = if (state.currentEpisodeIndex + 1 < episodes.size) ({ vm.playVodEpisode(state.currentEpisodeIndex + 1) }) else null,
                                onEnded = { vm.playNextEpisodeIfAvailable() },
                                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(20.dp)),
                            )
                        }
                    }
                    detail?.videoInfo?.desc?.takeIf { it.isNotBlank() }?.let { desc ->
                        GlassSurface(contentPadding = PaddingValues(12.dp), shape = RoundedCornerShape(14.dp)) {
                            Text(desc, color = p.textSecondary, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                // Right Episode Grid
                GlassSurface(
                    modifier = Modifier.weight(0.95f).fillMaxHeight(),
                    shape = RoundedCornerShape(20.dp),
                    contentPadding = PaddingValues(12.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("选集列表（共 ${episodes.size} 集）", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 84.dp),
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            itemsIndexed(episodes) { idx, ep ->
                                GlassSurface(
                                    shape = RoundedCornerShape(12.dp),
                                    selected = idx == state.currentEpisodeIndex,
                                    onClick = { vm.playVodEpisode(idx) },
                                    focusScale = 1.05f,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                                ) {
                                    Text(
                                        text = ep.name ?: "第${idx + 1}集",
                                        color = p.textPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = if (idx == state.currentEpisodeIndex) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.align(Alignment.Center),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            // Portrait Phone layout
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = bottomPadding.calculateBottomPadding() + 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GlassSurface(
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                    shape = RoundedCornerShape(18.dp),
                    elevated = true,
                ) {
                    if (vodPlayback != null) {
                        GlassVideoPlayer(
                            playback = vodPlayback,
                            okHttpClient = vm.apiClient.okHttpClient,
                            onToggleFullscreen = { vm.setPlayerFullscreen(!vodPlayback.isFullscreen) },
                            onPrev = if (state.currentEpisodeIndex > 0) ({ vm.playVodEpisode(state.currentEpisodeIndex - 1) }) else null,
                            onNext = if (state.currentEpisodeIndex + 1 < episodes.size) ({ vm.playVodEpisode(state.currentEpisodeIndex + 1) }) else null,
                            onEnded = { vm.playNextEpisodeIfAvailable() },
                            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp)),
                        )
                    }
                }

                // Meta & Synopsis
                detail?.videoInfo?.let { info ->
                    GlassSurface(contentPadding = PaddingValues(14.dp), shape = RoundedCornerShape(16.dp)) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val meta = listOfNotNull(info.year, info.area, info.typeName, info.remarks)
                                .filter { it.isNotBlank() }
                                .joinToString(" · ")
                            if (meta.isNotBlank()) Text(meta, color = p.accent, fontSize = 12.sp)
                            if (!info.director.isNullOrBlank()) Text("导演：${info.director}", color = p.textSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (!info.actor.isNullOrBlank()) Text("主演：${info.actor}", color = p.textSecondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (!info.desc.isNullOrBlank()) Text(info.desc, color = p.textMuted, fontSize = 12.sp, lineHeight = 18.sp)
                        }
                    }
                }

                // Episodes
                GlassSurface(contentPadding = PaddingValues(14.dp), shape = RoundedCornerShape(16.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("选集（共 ${episodes.size} 集）", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        episodes.chunked(4).forEachIndexed { rowIdx, rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                rowItems.forEachIndexed { colIdx, ep ->
                                    val idx = rowIdx * 4 + colIdx
                                    GlassSurface(
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(10.dp),
                                        selected = idx == state.currentEpisodeIndex,
                                        onClick = { vm.playVodEpisode(idx) },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp),
                                    ) {
                                        Text(
                                            text = ep.name ?: "第${idx + 1}集",
                                            color = p.textPrimary,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.align(Alignment.Center),
                                        )
                                    }
                                }
                                repeat(4 - rowItems.size) { Spacer(modifier = Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
        }
    }
}
