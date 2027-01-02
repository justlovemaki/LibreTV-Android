package com.fongmi.android.tv.libre.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fongmi.android.tv.libre.data.model.LiveChannel
import com.fongmi.android.tv.libre.ui.theme.GlassPillTab
import com.fongmi.android.tv.libre.ui.theme.LiquidGlassBox
import com.fongmi.android.tv.libre.ui.theme.LocalGlassPalette

/**
 * 全屏直播悬浮玻璃选台抽屉（OSD）：
 * 支持手机横屏 / 平板 / Android TV 全屏观影时不退出全屏即可快速浏览分组与切台。
 */
@Composable
fun FullscreenChannelDrawer(
    visible: Boolean,
    channels: List<LiveChannel>,
    groups: List<String>,
    currentChannelUrl: String?,
    onSelectChannel: (LiveChannel) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalGlassPalette.current
    var selectedGroup by remember { mutableStateOf("__all__") }

    val shownChannels = remember(channels, selectedGroup) {
        if (selectedGroup == "__all__") channels
        else channels.filter { (it.group ?: "未分组") == selectedGroup }
    }

    val listState = rememberLazyListState()
    val currentChannelFocusRequester = remember { FocusRequester() }
    val targetIdx = remember(shownChannels, currentChannelUrl) {
        shownChannels.indexOfFirst { it.url == currentChannelUrl }.takeIf { it >= 0 } ?: 0
    }
    LaunchedEffect(visible, currentChannelUrl, selectedGroup) {
        if (visible && shownChannels.isNotEmpty()) {
            listState.scrollToItem((targetIdx - 2).coerceAtLeast(0))
            runCatching { currentChannelFocusRequester.requestFocus() }
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier.fillMaxSize(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x66020617))
                .pointerInput(Unit) { detectTapGestures { onDismiss() } },
        ) {
            AnimatedVisibility(
                visible = visible,
                enter = slideInHorizontally(initialOffsetX = { -it }),
                exit = slideOutHorizontally(targetOffsetX = { -it }),
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxHeight()
                    .width(296.dp)
                    .padding(12.dp),
            ) {
                LiquidGlassBox(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) { detectTapGestures { } },
                    shape = RoundedCornerShape(22.dp),
                    strong = true,
                    contentPadding = PaddingValues(12.dp),
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(Icons.Rounded.LiveTv, contentDescription = null, tint = palette.accent, modifier = Modifier.size(18.dp))
                                Text(
                                    text = "频道列表 (${shownChannels.size})",
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            LiquidGlassBox(
                                shape = CircleShape,
                                onClick = onDismiss,
                                contentPadding = PaddingValues(6.dp),
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = Color.White, modifier = Modifier.size(15.dp))
                            }
                        }

                        if (groups.isNotEmpty()) {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                item {
                                    GlassPillTab(
                                        label = "全部",
                                        selected = selectedGroup == "__all__",
                                        onClick = { selectedGroup = "__all__" },
                                    )
                                }
                                items(groups) { g ->
                                    GlassPillTab(
                                        label = g,
                                        selected = selectedGroup == g,
                                        onClick = { selectedGroup = g },
                                    )
                                }
                            }
                        }

                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            itemsIndexed(
                                shownChannels,
                                key = { idx, ch -> "osd_${idx}_${ch.url}" },
                                contentType = { _, _ -> "osd_channel_row" },
                            ) { idx, ch ->
                                val isCurrent = ch.url == currentChannelUrl
                                LiquidGlassBox(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(if (idx == targetIdx) Modifier.focusRequester(currentChannelFocusRequester) else Modifier),
                                    shape = RoundedCornerShape(12.dp),
                                    selected = isCurrent,
                                    subtle = !isCurrent,
                                    onClick = {
                                        onSelectChannel(ch)
                                        onDismiss()
                                    },
                                    focusScale = 1f,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = "${idx + 1}",
                                            color = if (isCurrent) palette.accent else Color(0xFF94A3B8),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = ch.name,
                                                color = Color.White,
                                                fontSize = 13.sp,
                                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            ch.group?.takeIf { it.isNotBlank() }?.let { g ->
                                                Text(
                                                    text = g,
                                                    color = Color(0xFF94A3B8),
                                                    fontSize = 10.5.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                        if (isCurrent) {
                                            Text(
                                                text = "播放中",
                                                color = palette.accent,
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.Bold,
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
    }
}
