package com.libretv.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.RssFeed
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.libretv.android.ui.DeviceFormFactor
import com.libretv.android.ui.theme.GlassActionButton
import com.libretv.android.ui.theme.GlassChip
import com.libretv.android.ui.theme.GlassSurface
import com.libretv.android.ui.theme.LocalGlassPalette
import com.libretv.android.viewmodel.MainViewModel

@Composable
fun SettingsScreen(
    vm: MainViewModel,
    formFactor: DeviceFormFactor,
    bottomPadding: PaddingValues,
) {
    val state by vm.uiState.collectAsState()
    val allVodSources by vm.allVodSources.collectAsState()
    val disabledVodKeys by vm.disabledVodKeys.collectAsState()
    val allLiveSources by vm.allLiveSources.collectAsState()
    val p = LocalGlassPalette.current

    var serverUrlInput by remember { mutableStateOf(state.serverConfig.baseUrl) }
    var serverPasswordInput by remember { mutableStateOf("") }
    var subUrlInput by remember { mutableStateOf("") }
    var customEpgInput by remember { mutableStateOf(state.serverConfig.customEpgUrl) }
    var newLiveName by remember { mutableStateOf("") }
    var newLiveUrl by remember { mutableStateOf("") }
    var newLiveEpg by remember { mutableStateOf("") }
    var newVodName by remember { mutableStateOf("") }
    var newVodUrl by remember { mutableStateOf("") }

    LaunchedEffect(state.serverConfig.baseUrl) {
        if (serverUrlInput.isBlank() && state.serverConfig.baseUrl.isNotBlank()) {
            serverUrlInput = state.serverConfig.baseUrl
        }
    }
    LaunchedEffect(state.serverConfig.customEpgUrl) {
        if (customEpgInput.isBlank() && state.serverConfig.customEpgUrl.isNotBlank()) {
            customEpgInput = state.serverConfig.customEpgUrl
        }
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = p.accent,
        unfocusedBorderColor = p.glassBorderTop,
        focusedTextColor = p.textPrimary,
        unfocusedTextColor = p.textPrimary,
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = if (formFactor == DeviceFormFactor.TV) 26.dp else 14.dp,
            end = if (formFactor == DeviceFormFactor.TV) 26.dp else 14.dp,
            top = 14.dp,
            bottom = bottomPadding.calculateBottomPadding() + 28.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. LibreTV 服务端连接
        item {
            GlassSurface(elevated = true, shape = RoundedCornerShape(22.dp), contentPadding = PaddingValues(16.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.CloudDone, contentDescription = null, tint = p.accent)
                            Column {
                                Text("LibreTV 服务端连接（可选）", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                Text("连接后自动同步服务端点播源、直播源、豆瓣推荐、代理与分片测活", color = p.textMuted, fontSize = 12.sp)
                            }
                        }
                        GlassChip(
                            label = if (state.serverConfig.darkTheme) "暗色玻璃" else "浅色玻璃",
                            selected = false,
                            onClick = { vm.updateServerPreferences { it.copy(darkTheme = !it.darkTheme) } },
                            leadingContent = {
                                Icon(
                                    if (state.serverConfig.darkTheme) Icons.Rounded.DarkMode else Icons.Rounded.LightMode,
                                    contentDescription = null,
                                    tint = p.accent,
                                    modifier = Modifier.size(14.dp),
                                )
                            },
                        )
                    }

                    OutlinedTextField(
                        value = serverUrlInput,
                        onValueChange = { serverUrlInput = it },
                        label = { Text("服务端地址（如 http://192.168.1.100:8080 或 https://tv.example.com）", fontSize = 12.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                        colors = fieldColors,
                    )
                    OutlinedTextField(
                        value = serverPasswordInput,
                        onValueChange = { serverPasswordInput = it },
                        label = { Text("访问密码（本地仅保存会话 Token，不保存明文密码）", fontSize = 12.sp) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                        colors = fieldColors,
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassActionButton(
                            primary = true,
                            enabled = !state.serverBusy,
                            onClick = {
                                vm.loginServer(serverUrlInput, serverPasswordInput)
                                serverPasswordInput = ""
                            },
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Login, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(if (state.serverBusy) "连接中..." else "登录并同步", fontSize = 13.sp)
                        }
                        GlassActionButton(
                            enabled = !state.serverBusy,
                            onClick = { vm.checkServerStatus(serverUrlInput) },
                        ) {
                            Text("检测状态", fontSize = 13.sp)
                        }
                        if (state.serverVerified || state.serverConfig.token.isNotBlank()) {
                            GlassActionButton(onClick = { vm.logoutServer() }) {
                                Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text("断开", fontSize = 13.sp)
                            }
                        }
                    }

                    GlassSurface(shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(10.dp)) {
                        Text(
                            text = state.serverDiagMessage,
                            color = if (state.serverVerified) p.success else p.textSecondary,
                            fontSize = 12.sp,
                        )
                    }

                    // 协同策略开关
                    SettingsSwitchRow(
                        title = "服务端解析 M3U 列表",
                        subtitle = "经 /api/live/playlist 解析分组与台标，规避客户端网络限制",
                        checked = state.serverConfig.useServerPlaylist,
                        onCheckedChange = { v -> vm.updateServerPreferences { it.copy(useServerPlaylist = v) } },
                    )
                    SettingsSwitchRow(
                        title = "服务端代理直播流",
                        subtitle = "经 /api/live/stream 转发 HLS/FLV，支持内网源与防盗链源",
                        checked = state.serverConfig.useServerLiveProxy,
                        onCheckedChange = { v -> vm.updateServerPreferences { it.copy(useServerLiveProxy = v) } },
                    )
                    SettingsSwitchRow(
                        title = "服务端分片级测活",
                        subtitle = "经 /api/live/probe?stream=1 流式返回真实延迟、速率与 HEVC 提示",
                        checked = state.serverConfig.useServerProbe,
                        onCheckedChange = { v -> vm.updateServerPreferences { it.copy(useServerProbe = v) } },
                    )
                    SettingsSwitchRow(
                        title = "服务端代理点播流",
                        subtitle = "经 /api/proxy 代理点播 m3u8 播放",
                        checked = state.serverConfig.useServerVodProxy,
                        onCheckedChange = { v -> vm.updateServerPreferences { it.copy(useServerVodProxy = v) } },
                    )
                    SettingsSwitchRow(
                        title = "过滤成人内容",
                        subtitle = "搜索点播结果时自动过滤成人分类",
                        checked = state.serverConfig.filterAdult,
                        onCheckedChange = { v -> vm.updateServerPreferences { it.copy(filterAdult = v) } },
                    )
                }
            }
        }

        // 2. 订阅导入与 EPG
        item {
            GlassSurface(shape = RoundedCornerShape(22.dp), contentPadding = PaddingValues(16.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.RssFeed, contentDescription = null, tint = p.accent)
                        Text("远程订阅导入与 EPG", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        "支持 LibreTV-SourceList JSON 与 TVBOX 配置链接（一次导入点播源 + 直播源，独立模式也可用）",
                        color = p.textMuted,
                        fontSize = 12.sp,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = subUrlInput,
                            onValueChange = { subUrlInput = it },
                            placeholder = { Text("https://example.com/sources.json", fontSize = 12.sp, color = p.textMuted) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f),
                            colors = fieldColors,
                        )
                        GlassActionButton(primary = true, onClick = { vm.importSubscription(subUrlInput) }) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text("导入", fontSize = 13.sp)
                        }
                    }

                    if (state.serverDefaultSubscriptions.isNotEmpty()) {
                        Text("服务端预置订阅（点击一键导入）：", color = p.textSecondary, fontSize = 12.sp)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(state.serverDefaultSubscriptions) { sub ->
                                GlassChip(
                                    label = sub.name?.takeIf { it.isNotBlank() } ?: sub.url,
                                    selected = false,
                                    onClick = { vm.importSubscription(sub.url) },
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = customEpgInput,
                            onValueChange = { customEpgInput = it },
                            label = { Text("默认 XMLTV EPG 地址（可选）", fontSize = 12.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f),
                            colors = fieldColors,
                        )
                        GlassActionButton(onClick = {
                            vm.updateServerPreferences { it.copy(customEpgUrl = customEpgInput.trim()) }
                            vm.showToast("已保存默认 EPG 地址")
                        }) {
                            Text("保存", fontSize = 13.sp)
                        }
                    }
                }
            }
        }

        // 3. 本地直播源配置
        item {
            GlassSurface(shape = RoundedCornerShape(22.dp), contentPadding = PaddingValues(16.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.LiveTv, contentDescription = null, tint = p.accent)
                        Text("IPTV 直播源管理（共 ${allLiveSources.size} 个）", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedTextField(
                        value = newLiveName,
                        onValueChange = { newLiveName = it },
                        label = { Text("直播源名称", fontSize = 12.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                        colors = fieldColors,
                    )
                    OutlinedTextField(
                        value = newLiveUrl,
                        onValueChange = { newLiveUrl = it },
                        label = { Text("M3U 订阅 URL", fontSize = 12.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                        colors = fieldColors,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = newLiveEpg,
                            onValueChange = { newLiveEpg = it },
                            label = { Text("专属 EPG 地址（可选）", fontSize = 12.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                            colors = fieldColors,
                        )
                        GlassActionButton(
                            primary = true,
                            onClick = {
                                vm.addLocalLiveSource(newLiveName, newLiveUrl, newLiveEpg)
                                newLiveName = ""
                                newLiveUrl = ""
                                newLiveEpg = ""
                            },
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text("添加", fontSize = 13.sp)
                        }
                    }

                    allLiveSources.forEach { src ->
                        GlassSurface(shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${src.name}  [${originLabel(src.origin)}]", color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                    Text(src.url, color = p.textMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (src.origin == "custom" || src.origin == "subscription") {
                                    IconButton(onClick = { vm.removeLocalLiveSource(src.url) }) {
                                        Icon(Icons.Rounded.Delete, contentDescription = "删除", tint = p.danger, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. 本地与服务端点播源管理
        item {
            GlassSurface(shape = RoundedCornerShape(22.dp), contentPadding = PaddingValues(16.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Movie, contentDescription = null, tint = p.accent)
                        Text("影视点播源管理（共 ${allVodSources.size} 个）", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedTextField(
                        value = newVodName,
                        onValueChange = { newVodName = it },
                        label = { Text("点播源名称", fontSize = 12.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                        colors = fieldColors,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = newVodUrl,
                            onValueChange = { newVodUrl = it },
                            label = { Text("Apple CMS API 地址 (api.php/provide/vod)", fontSize = 12.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                            colors = fieldColors,
                        )
                        GlassActionButton(
                            primary = true,
                            onClick = {
                                vm.addLocalVodSource(newVodName, newVodUrl)
                                newVodName = ""
                                newVodUrl = ""
                            },
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text("添加", fontSize = 13.sp)
                        }
                    }

                    if (allVodSources.isEmpty()) {
                        Text("暂无点播源，可连接 LibreTV、导入订阅或在上方手动添加。", color = p.textMuted, fontSize = 12.sp)
                    } else {
                        allVodSources.forEach { src ->
                            val enabled = !disabledVodKeys.contains(src.key)
                            GlassSurface(shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Checkbox(
                                        checked = enabled,
                                        onCheckedChange = { vm.toggleVodSourceEnabled(src.key) },
                                        colors = CheckboxDefaults.colors(checkedColor = p.accent),
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${src.name}  [${originLabel(src.origin)}]", color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                        Text(src.url, color = p.textMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (src.origin != "server") {
                                        IconButton(onClick = { vm.removeLocalVodSource(src.url) }) {
                                            Icon(Icons.Rounded.Delete, contentDescription = "删除", tint = p.danger, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    GlassActionButton(onClick = { vm.clearWatchHistory() }) {
                        Text("清空本地观看历史", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val p = LocalGlassPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = p.textMuted, fontSize = 11.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedTrackColor = p.accent),
        )
    }
}

private fun originLabel(origin: String): String = when (origin) {
    "server" -> "服务端同步"
    "subscription" -> "订阅"
    "default" -> "内置默认"
    else -> "本地自定义"
}
