package com.fongmi.android.tv.libre.ui.screens.vod

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fongmi.android.tv.libre.ui.AdaptiveMetrics
import com.fongmi.android.tv.libre.ui.theme.GlassIconButton
import com.fongmi.android.tv.libre.ui.theme.GlassPillTab
import com.fongmi.android.tv.libre.ui.theme.LiquidButton
import com.fongmi.android.tv.libre.ui.theme.LiquidGlassBox
import com.fongmi.android.tv.libre.ui.theme.LocalGlassPalette

private val TVBOX_KEYS: List<String> = ('A'..'Z').map { it.toString() } + ('0'..'9').map { it.toString() }

/**
 * TVBox 风格搜索中枢：
 * - 横屏 / TV 模式：左侧 6×6 A-Z/0-9 拼音首字母虚拟键盘，右侧实时拼音联想 + 最近 10 条搜索记录 + 热门搜索；
 * - 竖屏手机模式：顶部实时拼音联想列表 + 最近 10 条搜索记录（可单删/清空）+ 热门搜索。
 */
@Composable
internal fun TvBoxSearchHub(
    query: String,
    suggestions: List<String>,
    suggestLoading: Boolean,
    searchHistory: List<String>,
    hotTitles: List<String>,
    metrics: AdaptiveMetrics,
    bottomPadding: Dp,
    onAppendChar: (String) -> Unit,
    onBackspace: () -> Unit,
    onClearQuery: () -> Unit,
    onExecuteSearch: (keyword: String, forceRaw: Boolean) -> Unit,
    onRemoveHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (metrics.isLandscapeOrWide) {
        Row(
            modifier = modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 左侧 44%：TVBox 经典 A-Z / 0-9 拼音首字母键盘（遥控器 2 秒拼出 qyn -> 庆余年）
            TvBoxAlphaKeypad(
                isCompactHeight = metrics.isCompactHeight,
                onAppendChar = onAppendChar,
                onBackspace = onBackspace,
                onClear = onClearQuery,
                onSearch = { onExecuteSearch(query, false) },
                modifier = Modifier
                    .weight(0.44f)
                    .fillMaxHeight(),
            )

            // 右侧 56%：实时拼音联想 + 最近 10 条搜索记录 + 热门搜索
            LiquidGlassBox(
                modifier = Modifier
                    .weight(0.56f)
                    .fillMaxHeight(),
                shape = RoundedCornerShape(20.dp),
                subtle = true,
                contentPadding = PaddingValues(12.dp),
            ) {
                SearchDiscoveryColumn(
                    query = query,
                    suggestions = suggestions,
                    suggestLoading = suggestLoading,
                    searchHistory = searchHistory,
                    hotTitles = hotTitles,
                    bottomPadding = 8.dp,
                    onExecuteSearch = onExecuteSearch,
                    onRemoveHistory = onRemoveHistory,
                    onClearHistory = onClearHistory,
                )
            }
        }
    } else {
        SearchDiscoveryColumn(
            query = query,
            suggestions = suggestions,
            suggestLoading = suggestLoading,
            searchHistory = searchHistory,
            hotTitles = hotTitles,
            bottomPadding = bottomPadding,
            onExecuteSearch = onExecuteSearch,
            onRemoveHistory = onRemoveHistory,
            onClearHistory = onClearHistory,
            modifier = modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun TvBoxAlphaKeypad(
    isCompactHeight: Boolean,
    onAppendChar: (String) -> Unit,
    onBackspace: () -> Unit,
    onClear: () -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalGlassPalette.current
    LiquidGlassBox(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        subtle = true,
        contentPadding = PaddingValues(if (isCompactHeight) 8.dp else 12.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(if (isCompactHeight) 6.dp else 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(Icons.Rounded.Keyboard, contentDescription = null, tint = p.accent, modifier = Modifier.size(15.dp))
                    Text("拼音首字母键盘", color = p.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GlassIconButton(size = 32.dp, subtle = true, onClick = onBackspace) {
                        Icon(Icons.AutoMirrored.Rounded.Backspace, contentDescription = "退格", tint = p.textPrimary, modifier = Modifier.size(15.dp))
                    }
                    LiquidButton(compact = true, height = 32.dp, horizontalPadding = 10.dp, onClick = onClear) {
                        Text("清空", fontSize = 11.5.sp, maxLines = 1, softWrap = false)
                    }
                    LiquidButton(primary = true, compact = true, height = 32.dp, horizontalPadding = 12.dp, onClick = onSearch) {
                        Text("搜", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                    }
                }
            }

            LazyVerticalGrid(
                columns = GridCells.Fixed(6),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(2.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                items(TVBOX_KEYS, key = { "k_$it" }, contentType = { "tvbox_key" }) { ch ->
                    LiquidGlassBox(
                        modifier = Modifier.height(if (isCompactHeight) 32.dp else 38.dp),
                        shape = RoundedCornerShape(10.dp),
                        subtle = true,
                        onClick = { onAppendChar(ch.lowercase()) },
                        focusScale = 1f,
                    ) {
                        Text(
                            text = ch,
                            color = p.textPrimary,
                            fontSize = if (isCompactHeight) 13.sp else 14.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchDiscoveryColumn(
    query: String,
    suggestions: List<String>,
    suggestLoading: Boolean,
    searchHistory: List<String>,
    hotTitles: List<String>,
    bottomPadding: Dp,
    onExecuteSearch: (keyword: String, forceRaw: Boolean) -> Unit,
    onRemoveHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalGlassPalette.current
    val trimmed = query.trim()
    val listState = rememberLazyListState()

    // 只要输入了关键词或联想结果刷新，立即滚动到顶部，避免被历史/热搜顶出可视区
    LaunchedEffect(trimmed, suggestions.firstOrNull()) {
        if (trimmed.isNotEmpty()) {
            listState.scrollToItem(0)
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 2.dp, bottom = bottomPadding + 14.dp),
    ) {
        // 1. 始终锚定在 index 0 的实时拼音缩写 / 关键词联想槽位（防止 LazyColumn 按旧 item key 保持锚点而把新联想挤到视口上方）
        item(key = "sec_suggest_slot") {
            if (trimmed.isNotEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = p.accent, modifier = Modifier.size(16.dp))
                            Text("拼音联想推荐", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                        if (suggestLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                color = p.accent,
                                trackColor = Color.Transparent,
                                strokeWidth = 2.dp,
                            )
                        }
                    }

                    if (suggestions.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            suggestions.forEach { cand ->
                                GlassPillTab(
                                    label = cand,
                                    selected = false,
                                    onClick = { onExecuteSearch(cand, true) },
                                    leading = {
                                        Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(13.dp))
                                    },
                                )
                            }
                            if (suggestions.none { it.equals(trimmed, ignoreCase = true) }) {
                                GlassPillTab(
                                    label = "原词「$trimmed」",
                                    selected = false,
                                    onClick = { onExecuteSearch(trimmed, true) },
                                )
                            }
                        }
                    } else if (!suggestLoading) {
                        GlassPillTab(
                            label = "直接搜索「$trimmed」",
                            selected = true,
                            onClick = { onExecuteSearch(trimmed, true) },
                        )
                    }
                }
            }
        }

        // 2. 最近搜索（最多保留 10 条，带平级独立删除按钮与一键清空）
        if (searchHistory.isNotEmpty()) {
            item(key = "sec_history") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Rounded.History, contentDescription = null, tint = p.accent, modifier = Modifier.size(16.dp))
                            Text("最近搜索 (${searchHistory.size}/10)", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                        LiquidGlassBox(
                            shape = RoundedCornerShape(999.dp),
                            subtle = true,
                            onClick = onClearHistory,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(Icons.Rounded.DeleteSweep, contentDescription = "清空搜索记录", tint = p.textMuted, modifier = Modifier.size(13.dp))
                                Text("清空", color = p.textMuted, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        searchHistory.forEach { kw ->
                            SearchHistoryChip(
                                keyword = kw,
                                onSearch = { onExecuteSearch(kw, true) },
                                onRemove = { onRemoveHistory(kw) },
                            )
                        }
                    }
                }
            }
        }

        // 3. 热门搜索（自动取首页热榜片名，一键直搜）
        if (hotTitles.isNotEmpty()) {
            item(key = "sec_hot") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.LocalFireDepartment, contentDescription = null, tint = Color(0xFFFB923C), modifier = Modifier.size(16.dp))
                        Text("热门搜索", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        hotTitles.take(12).forEach { title ->
                            GlassPillTab(
                                label = title,
                                selected = false,
                                onClick = { onExecuteSearch(title, true) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 平级双焦点搜索历史胶囊：点击片名直搜，独立右侧 × 按钮精准删除（遥控器与触控零冲突） */
@Composable
private fun SearchHistoryChip(
    keyword: String,
    onSearch: () -> Unit,
    onRemove: () -> Unit,
) {
    val p = LocalGlassPalette.current
    val textInteraction = remember { MutableInteractionSource() }
    val textFocused by textInteraction.collectIsFocusedAsState()
    val delInteraction = remember { MutableInteractionSource() }
    val delFocused by delInteraction.collectIsFocusedAsState()

    val chipShape = RoundedCornerShape(999.dp)
    Row(
        modifier = Modifier
            .height(34.dp)
            .clip(chipShape)
            .background(if (p.isDark) Color(0x1CFFFFFF) else Color(0xCCFFFFFF))
            .then(if (textFocused) Modifier.border(BorderStroke(1.6.dp, p.focusRing), chipShape) else Modifier)
            .padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .clickable(interactionSource = textInteraction, indication = null, onClick = onSearch),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = keyword,
                color = p.textPrimary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(if (delFocused) p.danger.copy(alpha = 0.28f) else Color.Transparent)
                .then(if (delFocused) Modifier.border(BorderStroke(1.4.dp, p.danger), CircleShape) else Modifier)
                .clickable(interactionSource = delInteraction, indication = null, onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.Close,
                contentDescription = "删除",
                tint = if (delFocused) p.danger else p.textMuted,
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

/** 搜索结果页上方的紧凑拼音联想切换条（方便从「庆余年」1 键切到「庆余年第二季」或原词） */
@Composable
internal fun SearchResultSuggestionStrip(
    currentQuery: String,
    resolvedFromPinyin: String?,
    suggestions: List<String>,
    onSelect: (keyword: String, forceRaw: Boolean) -> Unit,
) {
    val others = remember(currentQuery, suggestions) {
        suggestions.filterNot { it.equals(currentQuery, ignoreCase = true) }.take(8)
    }
    if (others.isEmpty() && resolvedFromPinyin.isNullOrBlank()) return

    LazyRow(
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (!resolvedFromPinyin.isNullOrBlank()) {
            item(key = "raw_pinyin") {
                GlassPillTab(
                    label = "原词「$resolvedFromPinyin」",
                    selected = false,
                    onClick = { onSelect(resolvedFromPinyin, true) },
                )
            }
        }
        items(others, key = { "res_sug_$it" }) { cand ->
            GlassPillTab(
                label = cand,
                selected = false,
                onClick = { onSelect(cand, true) },
            )
        }
    }
}
