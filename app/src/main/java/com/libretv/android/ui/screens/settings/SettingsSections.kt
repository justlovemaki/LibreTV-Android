package com.libretv.android.ui.screens.settings

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.libretv.android.data.local.SettingsStore
import com.libretv.android.data.model.LiveSourceConfig
import com.libretv.android.data.model.SourceConfig
import com.libretv.android.ui.theme.GlassIconButton
import com.libretv.android.ui.theme.GlassPillTab
import com.libretv.android.ui.theme.GlassTextField
import com.libretv.android.ui.theme.LiquidButton
import com.libretv.android.ui.theme.LiquidGlassBox
import com.libretv.android.ui.theme.LocalGlassPalette
import com.libretv.android.viewmodel.MainViewModel

enum class SettingsSection(val title: String, val icon: ImageVector) {
    SERVER("服务端", Icons.Rounded.CloudDone),
    WEB_PUSH("网页推送", Icons.Rounded.QrCode2),
    DOWNLOADS("下载管理", Icons.Rounded.DownloadForOffline),
    SUBS("订阅与同步", Icons.Rounded.Download),
    LIVE("直播源", Icons.Rounded.LiveTv),
    VOD("点播源", Icons.Rounded.Movie),
    PREFS("外观与偏好", Icons.Rounded.Tune),
}

@Composable
internal fun ServerStatusHeroCard(
    vm: MainViewModel,
    onOpenDialog: () -> Unit,
) {
    val state by vm.uiState.collectAsState()
    val p = LocalGlassPalette.current

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        LiquidGlassBox(
            modifier = Modifier.weight(1f),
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
                        text = state.serverConfig.baseUrl.ifBlank { "未配置 · 点击登录同步云端源与可选代理回退" },
                        color = p.textMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.textMuted)
            }
        }
        if (state.serverVerified) {
            GlassIconButton(
                size = 44.dp,
                subtle = true,
                onClick = { vm.logoutServer() },
            ) {
                Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = "断开", tint = p.danger, modifier = Modifier.size(19.dp))
            }
        }
    }
}

@Composable
internal fun SettingsSectionContent(
    section: SettingsSection,
    vm: MainViewModel,
    onOpenServerDialog: () -> Unit,
    onOpenAddLive: () -> Unit,
    onOpenEditLive: (LiveSourceConfig) -> Unit,
    onOpenAddVod: () -> Unit,
    onOpenEditVod: (SourceConfig) -> Unit,
    showServerHeroInside: Boolean = true,
    embedScroll: Boolean = true,
) {
    val state by vm.uiState.collectAsState()
    val allLiveSources by vm.allLiveSources.collectAsState()
    val allVodSources by vm.allVodSources.collectAsState()
    val disabledVodKeys by vm.disabledVodKeys.collectAsState()
    val p = LocalGlassPalette.current
    val context = LocalContext.current

    var subInput by remember { mutableStateOf("") }
    var epgInput by remember(state.serverConfig.customEpgUrl) { mutableStateOf(state.serverConfig.customEpgUrl) }
    var fallbackProxyInput by remember(state.serverConfig.fallbackProxyUrl) { mutableStateOf(state.serverConfig.fallbackProxyUrl) }
    var showJsonImportDialog by remember { mutableStateOf(false) }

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

    // 系统文件保存器：将所有点播源与直播源导出为与服务端一致的 LibreTV-Settings JSON 文件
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
        JsonImportDialog(
            onImport = { vm.importConfigJsonText(it) },
            onToast = { vm.showToast(it) },
            onDismiss = { showJsonImportDialog = false },
        )
    }

    val contentBlock: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (section) {
                SettingsSection.SERVER -> {
                    if (showServerHeroInside) {
                        ServerStatusHeroCard(vm = vm, onOpenDialog = onOpenServerDialog)
                    }
                    Text(
                        "安卓端可 100% 脱离服务端独立运行；连接服务端后，直播与点播均默认直连，报错时自动回退代理并支持在播放器顶栏手动切换。",
                        color = p.textMuted,
                        fontSize = 12.sp,
                    )
                    Text(state.serverDiagMessage, color = if (state.serverVerified) p.success else p.textSecondary, fontSize = 12.sp)
                    HorizontalDivider(thickness = 0.5.dp, color = p.hairline)
                    CleanSwitchRow(
                        title = "优先服务端分片级测活",
                        subtitle = "开启后测活走 /api/live/probe，默认走本机直测",
                        checked = state.serverConfig.useServerProbe,
                    ) { v ->
                        vm.updateServerPreferences { it.copy(useServerProbe = v) }
                    }
                    CleanSwitchRow(
                        title = "点播优先走服务端代理",
                        subtitle = "关闭时默认直连播放，直连报错会自动回退代理",
                        checked = state.serverConfig.useServerVodProxy,
                    ) { v ->
                        vm.updateServerPreferences { it.copy(useServerVodProxy = v) }
                    }
                }

                SettingsSection.WEB_PUSH -> {
                    WebPushSettingsSection(vm = vm)
                }

                SettingsSection.DOWNLOADS -> {
                    DownloadManagerSection(vm = vm)
                }

                SettingsSection.SUBS -> {
                    Text("配置导入 / 导出（与 LibreTV 网页版完全互通）", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text("支持文件导入（LibreTV 导出 .json / TVBOX 配置 / 本地持久化 .m3u 列表），导入与导出对称保留源、收藏、历史与偏好。", color = p.textMuted, fontSize = 12.sp)
                    // 对称 2×2 等宽玻璃操作网格，任意屏宽下左右边缘严丝合缝对齐
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            LiquidButton(
                                primary = true,
                                compact = true,
                                height = 38.dp,
                                horizontalPadding = 10.dp,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    runCatching {
                                        openFileLauncher.launch(arrayOf("application/json", "text/*", "audio/x-mpegurl", "*/*"))
                                    }.onFailure {
                                        vm.showToast("当前设备不支持系统文件选择器，请使用「粘贴 JSON」或远程订阅")
                                    }
                                },
                            ) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(15.dp))
                                Text("文件导入", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                            }
                            LiquidButton(
                                compact = true,
                                height = 38.dp,
                                horizontalPadding = 10.dp,
                                modifier = Modifier.weight(1f),
                                onClick = { showJsonImportDialog = true },
                            ) {
                                Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(15.dp))
                                Text("粘贴 JSON", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            LiquidButton(
                                compact = true,
                                height = 38.dp,
                                horizontalPadding = 10.dp,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    runCatching {
                                        saveFileLauncher.launch("libretv-settings.json")
                                    }.onFailure {
                                        vm.showToast("当前设备不支持系统文件保存，请使用「复制配置」")
                                    }
                                },
                            ) {
                                Icon(Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(15.dp))
                                Text("导出文件", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
                            }
                            LiquidButton(
                                compact = true,
                                height = 38.dp,
                                horizontalPadding = 10.dp,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    val exported = vm.exportConfigJsonText()
                                    ClipboardHelper.writeText(context, "LibreTV Settings", exported)
                                    vm.showToast("已导出配置 JSON 到剪贴板")
                                },
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                                Text("复制配置", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                    HorizontalDivider(thickness = 0.5.dp, color = p.hairline)
                    Text("远程订阅链接导入", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text("支持 LibreTV-SourceList JSON 与 TVBOX 订阅 URL（内置 GitHub 镜像回退）", color = p.textMuted, fontSize = 12.sp)
                    SettingInputActionRow(
                        value = subInput,
                        onValueChange = { subInput = it },
                        placeholder = "https://example.com/sources.json",
                        actionLabel = "导入",
                        actionIcon = Icons.Rounded.Download,
                        primary = true,
                        onAction = { vm.importSubscription(subInput) },
                    )
                    if (state.serverDefaultSubscriptions.isNotEmpty()) {
                        Text("服务端预置订阅（点击一键导入）", color = p.textSecondary, fontSize = 12.sp)
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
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
                    Text("默认 XMLTV EPG 地址（支持 .xml / .xml.gz 与频道名模糊匹配）", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    SettingInputActionRow(
                        value = epgInput,
                        onValueChange = { epgInput = it },
                        placeholder = "https://epg.example.com/e.xml.gz",
                        actionLabel = "保存",
                        onAction = {
                            vm.updateServerPreferences { it.copy(customEpgUrl = epgInput.trim()) }
                            vm.showToast("已保存默认 EPG")
                        },
                    )
                }

                SettingsSection.LIVE -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "IPTV 直播源 (${allLiveSources.size})",
                            color = p.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        LiquidButton(
                            primary = true,
                            compact = true,
                            height = 36.dp,
                            horizontalPadding = 12.dp,
                            onClick = onOpenAddLive,
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                            Text("添加", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                        }
                    }
                    allLiveSources.forEach { src ->
                        val editable = src.origin == "custom" || src.origin == "subscription"
                        val urlLabel = if (src.url.startsWith(SettingsStore.LOCAL_M3U_SCHEME)) "已持久化的本地 M3U 文件" else src.url
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(src.name, color = p.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${originLabel(src.origin)} · $urlLabel", color = p.textMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (editable) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    GlassIconButton(size = 32.dp, subtle = true, onClick = { onOpenEditLive(src) }) {
                                        Icon(Icons.Rounded.Edit, contentDescription = "编辑", tint = p.textSecondary, modifier = Modifier.size(15.dp))
                                    }
                                    GlassIconButton(size = 32.dp, subtle = true, onClick = { vm.removeLocalLiveSource(src.url) }) {
                                        Icon(Icons.Rounded.Delete, contentDescription = "删除", tint = p.danger, modifier = Modifier.size(15.dp))
                                    }
                                }
                            }
                        }
                        HorizontalDivider(thickness = 0.4.dp, color = p.hairline)
                    }
                }

                SettingsSection.VOD -> {
                    val enabledCount = allVodSources.count { !disabledVodKeys.contains(it.key) }
                    // 第一行始终保持单行均衡对齐：标题 + 测活/暂停 + 添加，绝不折行跳动
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "点播源 ($enabledCount/${allVodSources.size})",
                            color = p.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (allVodSources.isNotEmpty()) {
                            LiquidButton(
                                primary = !state.vodSourceProbing,
                                danger = state.vodSourceProbing,
                                compact = true,
                                height = 36.dp,
                                horizontalPadding = 12.dp,
                                onClick = { vm.toggleVodSourceHealthProbe(autoDisableFailed = true) },
                            ) {
                                Icon(
                                    if (state.vodSourceProbing) Icons.Rounded.Pause else Icons.Rounded.NetworkCheck,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = if (state.vodSourceProbing) "暂停" else "测活",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                        LiquidButton(
                            compact = true,
                            height = 36.dp,
                            horizontalPadding = 12.dp,
                            onClick = onOpenAddVod,
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                            Text("添加", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                        }
                    }

                    // 第二行仅展示测活进度/停用汇总 + 单个「全部启用」按钮（测活本身已自动停用失效源，无需多出一排按钮）
                    if (state.vodSourceProbeProgress.isNotBlank() || disabledVodKeys.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = state.vodSourceProbeProgress.ifBlank { "已停用 ${disabledVodKeys.size} 个失效/禁用源" },
                                color = if (state.vodSourceProbing) p.accent else p.textMuted,
                                fontSize = 11.5.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (disabledVodKeys.isNotEmpty() && !state.vodSourceProbing) {
                                LiquidButton(
                                    compact = true,
                                    height = 30.dp,
                                    horizontalPadding = 10.dp,
                                    onClick = { vm.enableAllVodSources() },
                                ) {
                                    Text("全部启用", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }

                    if (allVodSources.isEmpty()) {
                        Text("暂无点播源，点击右上角「添加」或去「订阅与同步」批量导入。", color = p.textMuted, fontSize = 12.sp)
                    } else {
                        allVodSources.forEach { src ->
                            val enabled = !disabledVodKeys.contains(src.key)
                            val health = state.vodSourceHealth[src.key]
                            val editable = src.origin != "server"
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(modifier = Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                                    Checkbox(
                                        checked = enabled,
                                        onCheckedChange = { vm.toggleVodSourceEnabled(src.key) },
                                        colors = CheckboxDefaults.colors(checkedColor = p.accent),
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Text(
                                            text = src.name,
                                            color = if (enabled) p.textPrimary else p.textMuted,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        if (health != null) {
                                            val (hText, hColor) = if (health.ok) {
                                                val lbl = if (health.ms >= 1000) String.format("%.1fs", health.ms / 1000f) else "${health.ms}ms"
                                                lbl to (if (health.ms < 1200) p.success else p.warning)
                                            } else {
                                                (health.error ?: "失效") to p.danger
                                            }
                                            Text(
                                                text = hText,
                                                color = hColor,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(5.dp))
                                                    .background(hColor.copy(alpha = 0.16f))
                                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                                            )
                                        }
                                        // 仅对不可编辑的服务端源在标题旁显示 18+ 标签（本地源右侧自带紧凑 18+/常规切换胶囊，避免重复）
                                        if (src.isAdult && !editable) {
                                            Text(
                                                text = "18+",
                                                color = p.danger,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(5.dp))
                                                    .background(p.danger.copy(alpha = 0.16f))
                                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                                            )
                                        }
                                    }
                                    Text("${originLabel(src.origin)} · ${src.url}", color = p.textMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (editable) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        CompactTagToggle(
                                            label = if (src.isAdult) "18+" else "常规",
                                            active = src.isAdult,
                                            onClick = { vm.toggleVodSourceAdult(src.url) },
                                        )
                                        GlassIconButton(size = 32.dp, subtle = true, onClick = { onOpenEditVod(src) }) {
                                            Icon(Icons.Rounded.Edit, contentDescription = "编辑", tint = p.textSecondary, modifier = Modifier.size(15.dp))
                                        }
                                        GlassIconButton(size = 32.dp, subtle = true, onClick = { vm.removeLocalVodSource(src.url) }) {
                                            Icon(Icons.Rounded.Delete, contentDescription = "删除", tint = p.danger, modifier = Modifier.size(15.dp))
                                        }
                                    }
                                }
                            }
                            HorizontalDivider(thickness = 0.4.dp, color = p.hairline)
                        }
                    }
                }

                SettingsSection.PREFS -> {
                    Text("外观与播放偏好", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    CleanSwitchRow(
                        title = "深色影院玻璃主题",
                        subtitle = "开启深邃暗色液态玻璃，关闭切换柔和浅色主题",
                        checked = state.serverConfig.darkTheme,
                    ) { v ->
                        vm.updateServerPreferences { it.copy(darkTheme = v) }
                    }
                    CleanSwitchRow("过滤成人分类", "点播搜索时跳过标记 18+ 的源与成人分类", state.serverConfig.filterAdult) { v ->
                        vm.updateServerPreferences { it.copy(filterAdult = v) }
                    }
                    HorizontalDivider(thickness = 0.5.dp, color = p.hairline)
                    Text("自定义回退代理前缀（可选）", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text("直连与内置镜像均报错时自动回退（支持 {url} 占位符或直接拼接）", color = p.textMuted, fontSize = 11.5.sp)
                    SettingInputActionRow(
                        value = fallbackProxyInput,
                        onValueChange = { fallbackProxyInput = it },
                        placeholder = "如 https://your-proxy.example.com/?url=",
                        actionLabel = "保存",
                        onAction = {
                            vm.updateServerPreferences { it.copy(fallbackProxyUrl = fallbackProxyInput.trim()) }
                            vm.showToast("已保存自定义回退代理")
                        },
                    )
                    HorizontalDivider(thickness = 0.5.dp, color = p.hairline)
                    LiquidButton(
                        danger = true,
                        compact = true,
                        height = 40.dp,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { vm.clearWatchHistory() },
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("清空本地观看历史", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }

    if (embedScroll) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
        ) {
            item { contentBlock() }
        }
    } else {
        contentBlock()
    }
}

@Composable
internal fun CleanSwitchRow(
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

/** 统一等高（40dp）的输入框 + 右侧动作按钮行，彻底消除输入框与按钮高度落差 */
@Composable
private fun SettingInputActionRow(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    actionLabel: String,
    onAction: () -> Unit,
    actionIcon: ImageVector? = null,
    primary: Boolean = false,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GlassTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = placeholder,
            height = 40.dp,
            modifier = Modifier.weight(1f),
        )
        LiquidButton(
            primary = primary,
            compact = true,
            height = 40.dp,
            horizontalPadding = 12.dp,
            modifier = Modifier.widthIn(min = 76.dp),
            onClick = onAction,
        ) {
            if (actionIcon != null) {
                Icon(actionIcon, contentDescription = null, modifier = Modifier.size(15.dp))
            }
            Text(
                text = actionLabel,
                fontSize = 12.5.sp,
                fontWeight = if (primary) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/** 列表行内紧凑切换胶囊（如 点播源「常规 / 18+」），节省窄屏宽度且支持 TV 焦点高亮 */
@Composable
private fun CompactTagToggle(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalGlassPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val shape = RoundedCornerShape(999.dp)
    val bg = if (active) p.danger.copy(alpha = 0.22f) else p.glassSurface
    val fg = if (active) p.danger else p.textSecondary

    Box(
        modifier = Modifier
            .height(30.dp)
            .clip(shape)
            .background(bg)
            .then(
                if (isFocused) Modifier.border(BorderStroke(1.6.dp, p.focusRing), shape)
                else Modifier
            )
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
        )
    }
}

private fun originLabel(origin: String): String = when (origin) {
    "server" -> "服务端同步"
    "subscription" -> "订阅"
    "default" -> "内置默认"
    else -> "本地自定义"
}
