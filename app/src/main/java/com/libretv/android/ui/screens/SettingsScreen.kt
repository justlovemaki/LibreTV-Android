package com.libretv.android.ui.screens

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.RssFeed
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.libretv.android.ui.AdaptiveMetrics
import com.libretv.android.ui.theme.GlassModalDialog
import com.libretv.android.ui.theme.GlassPillTab
import com.libretv.android.ui.theme.GlassTextField
import com.libretv.android.ui.theme.LiquidButton
import com.libretv.android.ui.theme.LiquidGlassBox
import com.libretv.android.ui.theme.LocalGlassPalette
import com.libretv.android.viewmodel.MainViewModel

private enum class SettingsSection(val title: String, val icon: ImageVector) {
    SERVER("LibreTV 服务端", Icons.Rounded.CloudDone),
    SUBS("订阅与 EPG", Icons.Rounded.RssFeed),
    LIVE("IPTV 直播源", Icons.Rounded.LiveTv),
    VOD("影视点播源", Icons.Rounded.Movie),
    PREFS("外观与偏好", Icons.Rounded.Tune),
}

@Composable
fun SettingsScreen(
    vm: MainViewModel,
    metrics: AdaptiveMetrics,
    bottomPadding: PaddingValues,
) {
    val state by vm.uiState.collectAsState()
    val p = LocalGlassPalette.current

    var activeSection by remember { mutableStateOf(SettingsSection.SERVER) }
    var showServerDialog by remember { mutableStateOf(false) }
    var showAddLiveDialog by remember { mutableStateOf(false) }
    var showAddVodDialog by remember { mutableStateOf(false) }

    if (metrics.isLandscapeOrWide) {
        // 横屏 / 平板 / TV 专属：主从双栏（左侧毛玻璃分类栏 + 右侧宽敞详情区）
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = if (metrics.isTv) 22.dp else 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            LiquidGlassBox(
                modifier = Modifier.weight(0.36f).fillMaxHeight(),
                shape = RoundedCornerShape(22.dp),
                subtle = true,
                contentPadding = PaddingValues(10.dp),
            ) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(SettingsSection.entries) { sec ->
                        val selected = sec == activeSection
                        LiquidGlassBox(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            selected = selected,
                            subtle = !selected,
                            onClick = { activeSection = sec },
                            focusScale = 1.02f,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(sec.icon, contentDescription = null, tint = if (selected) p.accent else p.textSecondary, modifier = Modifier.size(18.dp))
                                Text(sec.title, color = p.textPrimary, fontSize = 13.5.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                            }
                        }
                    }
                }
            }

            LiquidGlassBox(
                modifier = Modifier.weight(0.64f).fillMaxHeight(),
                shape = RoundedCornerShape(22.dp),
                subtle = true,
                contentPadding = PaddingValues(18.dp),
            ) {
                SettingsSectionContent(
                    section = activeSection,
                    vm = vm,
                    onOpenServerDialog = { showServerDialog = true },
                    onOpenAddLive = { showAddLiveDialog = true },
                    onOpenAddVod = { showAddVodDialog = true },
                )
            }
        }
    } else {
        // 手机竖屏专属：iOS 分组卡片式设置（绝不把 10 个表单直接摊在屏幕上，点开弹窗编辑！）
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 14.dp,
                end = 14.dp,
                top = 10.dp,
                bottom = bottomPadding.calculateBottomPadding() + 26.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Text("设置", color = p.textPrimary, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
            }
            // 顶部醒目服务端状态卡片（点击弹出登录窗）
            item {
                ServerStatusHeroCard(vm = vm, onOpenDialog = { showServerDialog = true })
            }
            // 分组横向切页，单次只聚焦一个模块，告别超长滚屏表单！
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(SettingsSection.entries.filter { it != SettingsSection.SERVER }) { sec ->
                        GlassPillTab(
                            label = sec.title,
                            selected = activeSection == sec || (activeSection == SettingsSection.SERVER && sec == SettingsSection.LIVE),
                            onClick = { activeSection = sec },
                        )
                    }
                }
            }
            item {
                val displaySec = if (activeSection == SettingsSection.SERVER) SettingsSection.LIVE else activeSection
                LiquidGlassBox(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    subtle = true,
                    contentPadding = PaddingValues(16.dp),
                ) {
                    SettingsSectionContent(
                        section = displaySec,
                        vm = vm,
                        onOpenServerDialog = { showServerDialog = true },
                        onOpenAddLive = { showAddLiveDialog = true },
                        onOpenAddVod = { showAddVodDialog = true },
                        embedScroll = false,
                    )
                }
            }
        }
    }

    // 弹窗 1：LibreTV 服务端登录
    if (showServerDialog) {
        var urlInput by remember { mutableStateOf(state.serverConfig.baseUrl) }
        var pwdInput by remember { mutableStateOf("") }
        GlassModalDialog(title = "连接 LibreTV 服务端", onDismiss = { showServerDialog = false }) {
            GlassTextField(
                value = urlInput,
                onValueChange = { urlInput = it },
                placeholder = "服务端地址，如 https://xxx.vercel.app",
                modifier = Modifier.fillMaxWidth(),
            )
            GlassTextField(
                value = pwdInput,
                onValueChange = { pwdInput = it },
                placeholder = "访问密码（仅用于换取会话 Token）",
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(state.serverDiagMessage, color = if (state.serverVerified) p.success else p.textMuted, fontSize = 12.sp)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LiquidButton(
                    primary = true,
                    enabled = !state.serverBusy,
                    onClick = {
                        vm.loginServer(urlInput, pwdInput)
                        pwdInput = ""
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Login, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(if (state.serverBusy) "连接中..." else "登录并同步", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                LiquidButton(
                    enabled = !state.serverBusy,
                    onClick = { vm.checkServerStatus(urlInput) },
                ) {
                    Text("检测", fontSize = 13.sp)
                }
            }
        }
    }

    // 弹窗 2：添加本地直播源
    if (showAddLiveDialog) {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("") }
        var epg by remember { mutableStateOf("") }
        GlassModalDialog(title = "添加本地 IPTV 直播源", onDismiss = { showAddLiveDialog = false }) {
            GlassTextField(value = name, onValueChange = { name = it }, placeholder = "名称（如 我的直播源）", modifier = Modifier.fillMaxWidth())
            GlassTextField(value = url, onValueChange = { url = it }, placeholder = "M3U 订阅地址 (http/https)", modifier = Modifier.fillMaxWidth())
            GlassTextField(value = epg, onValueChange = { epg = it }, placeholder = "专属 EPG 地址（可选）", modifier = Modifier.fillMaxWidth())
            LiquidButton(
                primary = true,
                onClick = {
                    vm.addLocalLiveSource(name, url, epg)
                    showAddLiveDialog = false
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("保存直播源", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
    }

    // 弹窗 3：添加本地点播源
    if (showAddVodDialog) {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("") }
        var isAdult by remember { mutableStateOf(false) }
        GlassModalDialog(title = "添加本地 Apple CMS 点播源", onDismiss = { showAddVodDialog = false }) {
            GlassTextField(value = name, onValueChange = { name = it }, placeholder = "名称（如 影视采集源 A）", modifier = Modifier.fillMaxWidth())
            GlassTextField(value = url, onValueChange = { url = it }, placeholder = "API 地址 (api.php/provide/vod)", modifier = Modifier.fillMaxWidth())
            CleanSwitchRow(
                title = "标记为成人内容源 (18+)",
                subtitle = "在「外观与偏好」开启过滤成人内容时自动跳过此源",
                checked = isAdult,
                onCheckedChange = { isAdult = it },
            )
            LiquidButton(
                primary = true,
                onClick = {
                    vm.addLocalVodSource(name, url, isAdult)
                    showAddVodDialog = false
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("保存点播源", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun ServerStatusHeroCard(
    vm: MainViewModel,
    onOpenDialog: () -> Unit,
) {
    val state by vm.uiState.collectAsState()
    val p = LocalGlassPalette.current

    LiquidGlassBox(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        onClick = onOpenDialog,
        contentPadding = PaddingValues(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(if (state.serverVerified) p.success.copy(alpha = 0.18f) else p.glassSurface),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (state.serverVerified) Icons.Rounded.CloudDone else Icons.Rounded.CloudOff,
                    contentDescription = null,
                    tint = if (state.serverVerified) p.success else p.textMuted,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (state.serverVerified) "LibreTV ${state.serverVersion.ifBlank { "已连接" }}" else "连接 LibreTV 服务端",
                    color = p.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = state.serverConfig.baseUrl.ifBlank { "未配置 · 点击登录同步云端源、代理与豆瓣推荐" },
                    color = p.textMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (state.serverVerified) {
                IconButton(onClick = { vm.logoutServer() }) {
                    Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = "断开", tint = p.danger, modifier = Modifier.size(18.dp))
                }
            } else {
                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.textMuted)
            }
        }
    }
}

@Composable
private fun SettingsSectionContent(
    section: SettingsSection,
    vm: MainViewModel,
    onOpenServerDialog: () -> Unit,
    onOpenAddLive: () -> Unit,
    onOpenAddVod: () -> Unit,
    embedScroll: Boolean = true,
) {
    val state by vm.uiState.collectAsState()
    val allLiveSources by vm.allLiveSources.collectAsState()
    val allVodSources by vm.allVodSources.collectAsState()
    val disabledVodKeys by vm.disabledVodKeys.collectAsState()
    val p = LocalGlassPalette.current

    var subInput by remember { mutableStateOf("") }
    var epgInput by remember(state.serverConfig.customEpgUrl) { mutableStateOf(state.serverConfig.customEpgUrl) }
    var fallbackProxyInput by remember(state.serverConfig.fallbackProxyUrl) { mutableStateOf(state.serverConfig.fallbackProxyUrl) }
    var showJsonImportDialog by remember { mutableStateOf(false) }
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current

    // 系统文件选择器：支持选择 .json / .txt（LibreTV 导出配置 / SourceList / TVBOX）以及 .m3u / .m3u8 本地直播列表
    val openFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val fileName = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
            val text = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: error("无法读取文件内容")
            vm.importConfigJsonText(text, fileName = fileName)
        }.onFailure { err ->
            vm.showToast("读取文件失败：${err.message}")
        }
    }

    // 系统文件保存器：将所有点播源与直播源导出为 JSON 文件
    val saveFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val exported = vm.exportConfigJsonText()
            context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(exported) }
                ?: error("无法写入文件")
            vm.showToast("配置已成功导出为 JSON 文件")
        }.onFailure { err ->
            vm.showToast("导出文件失败：${err.message}")
        }
    }

    if (showJsonImportDialog) {
        var jsonText by remember { mutableStateOf("") }
        GlassModalDialog(title = "导入配置 JSON（兼容 LibreTV 网页导出 / TVBOX）", onDismiss = { showJsonImportDialog = false }) {
            GlassTextField(
                value = jsonText,
                onValueChange = { jsonText = it },
                placeholder = "粘贴 LibreTV 导出配置、SourceList 或 TVBOX JSON...",
                singleLine = false,
                height = 120.dp,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                LiquidButton(compact = true, onClick = {
                    val clip = clipboardManager.getText()?.text.orEmpty()
                    if (clip.isBlank()) vm.showToast("剪贴板为空") else jsonText = clip
                }) {
                    Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(15.dp))
                    Text("从剪贴板粘贴", fontSize = 12.sp)
                }
                LiquidButton(primary = true, compact = true, onClick = {
                    vm.importConfigJsonText(jsonText)
                    showJsonImportDialog = false
                }, modifier = Modifier.weight(1f)) {
                    Text("立即导入", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    val contentBlock: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (section) {
                SettingsSection.SERVER -> {
                    ServerStatusHeroCard(vm = vm, onOpenDialog = onOpenServerDialog)
                    Text(
                        "安卓端可 100% 脱离服务端独立运行；连接服务端后，直播与点播均默认直连，报错时自动回退代理并支持在播放器顶栏手动切换。",
                        color = p.textMuted,
                        fontSize = 12.sp,
                    )
                    Text(state.serverDiagMessage, color = if (state.serverVerified) p.success else p.textSecondary, fontSize = 12.sp)
                    HorizontalDivider(thickness = 0.5.dp, color = p.hairline)
                    CleanSwitchRow("优先服务端分片级测活", "开启后测活走 /api/live/probe，默认走本机直测", state.serverConfig.useServerProbe) { v ->
                        vm.updateServerPreferences { it.copy(useServerProbe = v) }
                    }
                    CleanSwitchRow("点播优先走服务端代理", "关闭时默认直连播放，直连报错会自动回退代理", state.serverConfig.useServerVodProxy) { v ->
                        vm.updateServerPreferences { it.copy(useServerVodProxy = v) }
                    }
                }

                SettingsSection.SUBS -> {
                    Text("配置导入 / 导出（同步 LibreTV 网页源）", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text("支持直接选择文件导入（LibreTV 网页导出的 .json / TVBOX 配置 / 本地 .m3u 直播列表），也支持剪贴板粘贴与导出文件。", color = p.textMuted, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiquidButton(primary = true, compact = true, onClick = {
                            openFileLauncher.launch(arrayOf("application/json", "text/*", "audio/x-mpegurl", "*/*"))
                        }) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(15.dp))
                            Text("选择文件导入", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                        }
                        LiquidButton(compact = true, onClick = { showJsonImportDialog = true }) {
                            Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(15.dp))
                            Text("粘贴 JSON", fontSize = 12.5.sp)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiquidButton(compact = true, onClick = {
                            saveFileLauncher.launch("libretv-settings.json")
                        }) {
                            Icon(Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(15.dp))
                            Text("导出为文件", fontSize = 12.5.sp)
                        }
                        LiquidButton(compact = true, onClick = {
                            val exported = vm.exportConfigJsonText()
                            clipboardManager.setText(AnnotatedString(exported))
                            vm.showToast("已导出所有点播源与直播源 JSON 到剪贴板")
                        }) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                            Text("复制到剪贴板", fontSize = 12.5.sp)
                        }
                    }
                    HorizontalDivider(thickness = 0.5.dp, color = p.hairline)
                    Text("远程订阅链接导入", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text("支持 LibreTV-SourceList JSON 与 TVBOX 订阅 URL（内置 GitHub 镜像回退）", color = p.textMuted, fontSize = 12.sp)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassTextField(value = subInput, onValueChange = { subInput = it }, placeholder = "https://example.com/sources.json", modifier = Modifier.weight(1f))
                        LiquidButton(primary = true, compact = true, onClick = { vm.importSubscription(subInput) }) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(15.dp))
                            Text("导入", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    if (state.serverDefaultSubscriptions.isNotEmpty()) {
                        Text("服务端预置订阅（点击一键导入）", color = p.textSecondary, fontSize = 12.sp)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(state.serverDefaultSubscriptions) { sub ->
                                GlassPillTab(
                                    label = sub.name?.takeIf { it.isNotBlank() } ?: sub.url,
                                    selected = false,
                                    onClick = { vm.importSubscription(sub.url) },
                                )
                            }
                        }
                    }
                    HorizontalDivider(thickness = 0.5.dp, color = p.hairline)
                    Text("默认 XMLTV EPG 地址（支持 .xml / .xml.gz 本地直连解析）", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassTextField(value = epgInput, onValueChange = { epgInput = it }, placeholder = "https://epg.example.com/e.xml.gz", modifier = Modifier.weight(1f))
                        LiquidButton(compact = true, onClick = {
                            vm.updateServerPreferences { it.copy(customEpgUrl = epgInput.trim()) }
                            vm.showToast("已保存默认 EPG")
                        }) {
                            Text("保存", fontSize = 12.5.sp)
                        }
                    }
                }

                SettingsSection.LIVE -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("IPTV 直播源 (${allLiveSources.size})", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        LiquidButton(primary = true, compact = true, onClick = onOpenAddLive) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                            Text("添加源", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    allLiveSources.forEach { src ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(src.name, color = p.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                                Text("${originLabel(src.origin)} · ${src.url}", color = p.textMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (src.origin == "custom" || src.origin == "subscription") {
                                IconButton(onClick = { vm.removeLocalLiveSource(src.url) }) {
                                    Icon(Icons.Rounded.Delete, contentDescription = "删除", tint = p.danger, modifier = Modifier.size(17.dp))
                                }
                            }
                        }
                        HorizontalDivider(thickness = 0.4.dp, color = p.hairline)
                    }
                }

                SettingsSection.VOD -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("点播源 (${allVodSources.size})", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        LiquidButton(primary = true, compact = true, onClick = onOpenAddVod) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                            Text("添加源", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    if (allVodSources.isEmpty()) {
                        Text("暂无点播源，点击右上角「添加源」或去「订阅与 EPG」批量导入。", color = p.textMuted, fontSize = 12.sp)
                    } else {
                        allVodSources.forEach { src ->
                            val enabled = !disabledVodKeys.contains(src.key)
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = enabled,
                                    onCheckedChange = { vm.toggleVodSourceEnabled(src.key) },
                                    colors = CheckboxDefaults.colors(checkedColor = p.accent),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(src.name, color = p.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (src.isAdult) {
                                            Text(
                                                text = "18+",
                                                color = p.danger,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(5.dp))
                                                    .background(p.danger.copy(alpha = 0.16f))
                                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                                            )
                                        }
                                    }
                                    Text("${originLabel(src.origin)} · ${src.url}", color = p.textMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (src.origin != "server") {
                                    GlassPillTab(
                                        label = if (src.isAdult) "18+" else "常规",
                                        selected = src.isAdult,
                                        onClick = { vm.toggleVodSourceAdult(src.url) },
                                    )
                                    IconButton(onClick = { vm.removeLocalVodSource(src.url) }) {
                                        Icon(Icons.Rounded.Delete, contentDescription = "删除", tint = p.danger, modifier = Modifier.size(17.dp))
                                    }
                                }
                            }
                            HorizontalDivider(thickness = 0.4.dp, color = p.hairline)
                        }
                    }
                }

                SettingsSection.PREFS -> {
                    Text("外观与播放偏好", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(
                                if (state.serverConfig.darkTheme) Icons.Rounded.DarkMode else Icons.Rounded.LightMode,
                                contentDescription = null,
                                tint = p.accent,
                                modifier = Modifier.size(18.dp),
                            )
                            Text("深色影院玻璃主题", color = p.textPrimary, fontSize = 13.5.sp)
                        }
                        Switch(
                            checked = state.serverConfig.darkTheme,
                            onCheckedChange = { v -> vm.updateServerPreferences { it.copy(darkTheme = v) } },
                            colors = SwitchDefaults.colors(checkedTrackColor = p.accent),
                        )
                    }
                    CleanSwitchRow("过滤成人分类", "点播搜索时隐藏成人内容", state.serverConfig.filterAdult) { v ->
                        vm.updateServerPreferences { it.copy(filterAdult = v) }
                    }
                    HorizontalDivider(thickness = 0.5.dp, color = p.hairline)
                    Text("自定义回退代理前缀（可选）", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text("直连与内置镜像均报错时自动回退（支持 {url} 占位符或直接拼接）", color = p.textMuted, fontSize = 11.5.sp)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassTextField(
                            value = fallbackProxyInput,
                            onValueChange = { fallbackProxyInput = it },
                            placeholder = "如 https://your-proxy.example.com/?url=",
                            modifier = Modifier.weight(1f),
                        )
                        LiquidButton(compact = true, onClick = {
                            vm.updateServerPreferences { it.copy(fallbackProxyUrl = fallbackProxyInput.trim()) }
                            vm.showToast("已保存自定义回退代理")
                        }) {
                            Text("保存", fontSize = 12.5.sp)
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    LiquidButton(danger = true, compact = true, onClick = { vm.clearWatchHistory() }) {
                        Text("清空本地观看历史", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }

    if (embedScroll) {
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            item { contentBlock() }
        }
    } else {
        contentBlock()
    }
}

@Composable
private fun CleanSwitchRow(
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
            Text(title, color = p.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = p.textMuted, fontSize = 11.5.sp)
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
