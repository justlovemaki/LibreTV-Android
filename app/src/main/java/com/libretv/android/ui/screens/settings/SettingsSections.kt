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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import com.libretv.android.data.model.VodSourceHealthOutcome
import com.libretv.android.ui.theme.GlassConfirmDialog
import com.libretv.android.ui.theme.GlassIconButton
import com.libretv.android.ui.theme.GlassPillTab
import com.libretv.android.ui.theme.GlassTextField
import com.libretv.android.ui.theme.LiquidButton
import com.libretv.android.ui.theme.LocalGlassPalette
import com.libretv.android.viewmodel.MainViewModel

enum class SettingsSection(val title: String, val icon: ImageVector) {
    VOD("点播源", Icons.Rounded.Movie),
    LIVE("直播源", Icons.Rounded.LiveTv),
    DOWNLOADS("下载管理", Icons.Rounded.DownloadForOffline),
    WEB_PUSH("网页推送", Icons.Rounded.QrCode2),
    SUBS("导入与备份", Icons.Rounded.Download),
    PREFS("外观与偏好", Icons.Rounded.Tune),
}

@Composable
internal fun SettingsSectionContent(
    section: SettingsSection,
    vm: MainViewModel,
    onOpenAddLive: () -> Unit,
    onOpenEditLive: (LiveSourceConfig) -> Unit,
    onOpenAddVod: () -> Unit,
    onOpenEditVod: (SourceConfig) -> Unit,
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
    var vodFilterQuery by remember { mutableStateOf("") }
    var vodStatusFilter by remember { mutableStateOf("all") } // "all" | "enabled" | "disabled" | "failed"
    var showJsonImportDialog by remember { mutableStateOf(false) }
    var showClearHistoryConfirm by remember { mutableStateOf(false) }
    var showClearCookiesConfirm by remember { mutableStateOf(false) }
    var showRemoveFailedConfirm by remember { mutableStateOf(false) }
    var pendingRemoveGroup by remember { mutableStateOf<Pair<String, List<SourceConfig>>?>(null) }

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

    if (showClearHistoryConfirm) {
        GlassConfirmDialog(
            title = "清空本地观看历史",
            message = "确定要清空全部本地观看历史与续播进度吗？此操作不可恢复。",
            confirmText = "确认清空",
            onConfirm = { vm.clearWatchHistory() },
            onDismiss = { showClearHistoryConfirm = false },
        )
    }

    if (showClearCookiesConfirm) {
        GlassConfirmDialog(
            title = "清理网盘 Cookie / 授权",
            message = "将清除夸克、UC、百度、阿里等 TVBox 网盘爬虫已保存的登录态与 Cookie，并重置爬虫会话（不会影响点播源、收藏和历史）。下次播放网盘片源需重新扫码授权。",
            confirmText = "确认清理",
            onConfirm = { vm.clearCloudDriveCookies() },
            onDismiss = { showClearCookiesConfirm = false },
        )
    }

    val failedRemovableCount = remember(allVodSources, state.vodSourceHealth) {
        allVodSources.count { src -> src.origin != "server" && src.origin != "default" && state.vodSourceHealth[src.key]?.ok == false }
    }
    if (showRemoveFailedConfirm) {
        GlassConfirmDialog(
            title = "清理失效点播源",
            message = "确定删除测活已判定失效的 $failedRemovableCount 个本地/订阅点播源吗？",
            confirmText = "确认删除",
            onConfirm = { vm.removeFailedVodSources() },
            onDismiss = { showRemoveFailedConfirm = false },
        )
    }

    pendingRemoveGroup?.let { (groupLabel, groupSources) ->
        GlassConfirmDialog(
            title = "删除「$groupLabel」点播源",
            message = "确定一次性删除「$groupLabel」分组下的全部 ${groupSources.size} 个 TVBox 点播源吗？",
            confirmText = "确认删除",
            onConfirm = {
                vm.removeVodSourceGroup(groupSources, groupLabel)
                vodStatusFilter = "all"
            },
            onDismiss = { pendingRemoveGroup = null },
        )
    }

    // 统一虚拟化 LazyColumn：无论竖屏手机还是横屏老电视盒子，百级点播源/直播源都按需复用零卡顿
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when (section) {
            SettingsSection.WEB_PUSH -> {
                item(key = "sec_web_push") {
                    WebPushSettingsSection(vm = vm)
                }
            }

            SettingsSection.DOWNLOADS -> {
                item(key = "sec_downloads") {
                    DownloadManagerSection(vm = vm)
                }
            }

            SettingsSection.SUBS -> {
                item(key = "sec_subs") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("配置导入 / 备份（兼容 LibreTV / TVBOX）", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Text("支持导入导出 .json 配置与本地 .m3u 直播列表，完整保留片源、收藏、历史与偏好。", color = p.textMuted, fontSize = 12.sp)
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
                }
            }

            SettingsSection.LIVE -> {
                item(key = "live_header") {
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
                }
                items(allLiveSources, key = { src -> "live_${src.key}_${src.url}" }) { src ->
                    val editable = src.origin == "custom" || src.origin == "subscription"
                    val urlLabel = if (src.url.startsWith(SettingsStore.LOCAL_M3U_SCHEME)) "已持久化的本地 M3U 文件" else src.url
                    Column {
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
            }

            SettingsSection.VOD -> {
                val enabledCount = allVodSources.count { !disabledVodKeys.contains(it.key) }
                val builtinSources = allVodSources.filter { it.origin == "default" || SettingsStore.isBuiltinVodUrl(it.url) }
                val builtinCount = builtinSources.size
                val tvboxSources = allVodSources.filter { it.isSpider }
                val cmsSources = allVodSources.filter { src ->
                    !src.isSpider && src.origin != "default" && !SettingsStore.isBuiltinVodUrl(src.url)
                }
                val adultSources = allVodSources.filter { it.isAdult }
                val tvboxGroups = LinkedHashMap<String, MutableList<SourceConfig>>().apply {
                    tvboxSources.forEach { src ->
                        getOrPut(src.resolvedTvBoxGroup()) { mutableListOf() }.add(src)
                    }
                }.entries.map { it.key to it.value.toList() }
                val disabledCount = allVodSources.size - enabledCount
                val failedTotal = allVodSources.count { state.vodSourceHealth[it.key]?.ok == false }

                // 当前选中的来源分类/分组（支持「内置 / 采集站 / TVBox / 各 TVBox 分组」统一批量管理；删空自动回退到全部）
                val activeManageGroup: VodManageGroup? = when {
                    vodStatusFilter == "builtin" && builtinSources.isNotEmpty() -> VodManageGroup(
                        label = "内置源",
                        tagText = "内置分组",
                        sources = builtinSources,
                        isTvBox = false,
                        canDelete = false,
                    )
                    vodStatusFilter == "cms" && cmsSources.isNotEmpty() -> VodManageGroup(
                        label = "采集站",
                        tagText = "采集站分组",
                        sources = cmsSources,
                        isTvBox = false,
                        canDelete = cmsSources.any { it.origin != "server" && it.origin != "default" },
                    )
                    vodStatusFilter == "tvbox" && tvboxSources.isNotEmpty() -> VodManageGroup(
                        label = "TVBox 全部",
                        tagText = "TVBox 分组",
                        sources = tvboxSources,
                        isTvBox = true,
                        canDelete = true,
                    )
                    vodStatusFilter == "adult" && adultSources.isNotEmpty() -> VodManageGroup(
                        label = "18+ 点播源",
                        tagText = "18+ 分组",
                        sources = adultSources,
                        isTvBox = false,
                        canDelete = adultSources.any { it.origin != "server" && it.origin != "default" },
                    )
                    vodStatusFilter.startsWith("tvbox_group:") -> {
                        val gName = vodStatusFilter.removePrefix("tvbox_group:")
                        tvboxGroups.find { it.first == gName }?.let { (name, list) ->
                            VodManageGroup(
                                label = name,
                                tagText = "TVBox 分组",
                                sources = list,
                                isTvBox = true,
                                canDelete = true,
                            )
                        }
                    }
                    else -> null
                }
                val effectiveFilter = if (
                    (vodStatusFilter == "builtin" && builtinSources.isEmpty()) ||
                    (vodStatusFilter == "cms" && cmsSources.isEmpty()) ||
                    (vodStatusFilter == "tvbox" && tvboxSources.isEmpty()) ||
                    (vodStatusFilter.startsWith("tvbox_group:") && activeManageGroup == null)
                ) "all" else vodStatusFilter

                val trimmedQuery = vodFilterQuery.trim()
                val filteredVodSources = allVodSources.filter { src ->
                    val enabled = !disabledVodKeys.contains(src.key)
                    val isBuiltin = src.origin == "default" || SettingsStore.isBuiltinVodUrl(src.url)
                    val isFailed = state.vodSourceHealth[src.key]?.ok == false
                    val statusOk = when {
                        effectiveFilter == "builtin" -> isBuiltin
                        effectiveFilter == "cms" -> !src.isSpider && !isBuiltin
                        effectiveFilter == "tvbox" -> src.isSpider
                        effectiveFilter.startsWith("tvbox_group:") ->
                            src.isSpider && src.resolvedTvBoxGroup() == effectiveFilter.removePrefix("tvbox_group:")
                        effectiveFilter == "adult" -> src.isAdult
                        effectiveFilter == "enabled" -> enabled
                        effectiveFilter == "disabled" -> !enabled
                        effectiveFilter == "failed" -> isFailed
                        else -> true
                    }
                    val queryOk = trimmedQuery.isEmpty() ||
                        src.name.contains(trimmedQuery, ignoreCase = true) ||
                        src.url.contains(trimmedQuery, ignoreCase = true) ||
                        (src.isSpider && src.resolvedTvBoxGroup().contains(trimmedQuery, ignoreCase = true))
                    statusOk && queryOk
                }

                item(key = "vod_header") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        // 第一行：标题 + 测活/暂停 + 添加，严格单行等高（36.dp）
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

                        // 第二行（紧贴顶栏下方）：测活/停用摘要与批量操作按钮（摘要文本独立占行不截断）
                        if (state.vodSourceProbeProgress.isNotBlank() || disabledCount > 0 || failedRemovableCount > 0) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = state.vodSourceProbeProgress.ifBlank { "已停用 $disabledCount 个源" },
                                    color = if (state.vodSourceProbing) p.accent else p.textMuted,
                                    fontSize = 11.5.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (!state.vodSourceProbing && (disabledCount > 0 || failedRemovableCount > 0)) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        if (disabledCount > 0) {
                                            LiquidButton(
                                                compact = true,
                                                height = 28.dp,
                                                horizontalPadding = 10.dp,
                                                onClick = { vm.enableAllVodSources() },
                                            ) {
                                                Text("全部启用", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                                            }
                                        }
                                        if (failedRemovableCount > 0) {
                                            LiquidButton(
                                                danger = true,
                                                compact = true,
                                                height = 28.dp,
                                                horizontalPadding = 10.dp,
                                                onClick = { showRemoveFailedConfirm = true },
                                            ) {
                                                Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(13.dp))
                                                Text("清理失效", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // 第三行：源数量 >= 4 时展示紧凑搜索框
                        if (allVodSources.size >= 4) {
                            GlassTextField(
                                value = vodFilterQuery,
                                onValueChange = { vodFilterQuery = it },
                                placeholder = "筛选点播源名称或地址...",
                                height = 36.dp,
                                leadingIcon = {
                                    Icon(Icons.Rounded.Search, contentDescription = null, tint = p.textMuted, modifier = Modifier.size(16.dp))
                                },
                                trailingIcon = if (vodFilterQuery.isNotEmpty()) {
                                    {
                                        Box(
                                            modifier = Modifier
                                                .size(26.dp)
                                                .clip(CircleShape)
                                                .clickable { vodFilterQuery = "" },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(Icons.Rounded.Close, contentDescription = "清空", tint = p.textMuted, modifier = Modifier.size(14.dp))
                                        }
                                    }
                                } else null,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        // 第四行（紧贴列表上方）：状态/来源筛选胶囊（全部 / 内置 / TVBox / 各TVBox分组 / 已启用 / 已停用 / 失效）
                        if (allVodSources.isNotEmpty()) {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                item(key = "vf_all") {
                                    GlassPillTab(
                                        label = "全部 (${allVodSources.size})",
                                        selected = effectiveFilter == "all",
                                        onClick = { vodStatusFilter = "all" },
                                    )
                                }
                                if (builtinCount > 0) {
                                    item(key = "vf_builtin") {
                                        GlassPillTab(
                                            label = "内置 ($builtinCount)",
                                            selected = effectiveFilter == "builtin",
                                            onClick = { vodStatusFilter = "builtin" },
                                        )
                                    }
                                }
                                if (cmsSources.isNotEmpty()) {
                                    item(key = "vf_cms") {
                                        GlassPillTab(
                                            label = "采集站 (${cmsSources.size})",
                                            selected = effectiveFilter == "cms",
                                            onClick = { vodStatusFilter = "cms" },
                                        )
                                    }
                                }
                                if (tvboxSources.isNotEmpty()) {
                                    item(key = "vf_tvbox") {
                                        GlassPillTab(
                                            label = "TVBox (${tvboxSources.size})",
                                            selected = effectiveFilter == "tvbox",
                                            onClick = { vodStatusFilter = "tvbox" },
                                        )
                                    }
                                    tvboxGroups.forEach { (gName, gList) ->
                                        val filterKey = "tvbox_group:$gName"
                                        item(key = "vf_tb_$gName") {
                                            GlassPillTab(
                                                label = "$gName (${gList.size})",
                                                selected = effectiveFilter == filterKey,
                                                onClick = { vodStatusFilter = filterKey },
                                            )
                                        }
                                    }
                                }
                                item(key = "vf_adult") {
                                    GlassPillTab(
                                        label = "18+ (${adultSources.size})",
                                        selected = effectiveFilter == "adult",
                                        onClick = { vodStatusFilter = "adult" },
                                    )
                                }
                                item(key = "vf_en") {
                                    GlassPillTab(
                                        label = "已启用 ($enabledCount)",
                                        selected = effectiveFilter == "enabled",
                                        onClick = { vodStatusFilter = "enabled" },
                                    )
                                }
                                if (disabledCount > 0) {
                                    item(key = "vf_dis") {
                                        GlassPillTab(
                                            label = "已停用 ($disabledCount)",
                                            selected = effectiveFilter == "disabled",
                                            onClick = { vodStatusFilter = "disabled" },
                                        )
                                    }
                                }
                                if (failedTotal > 0) {
                                    item(key = "vf_fail") {
                                        GlassPillTab(
                                            label = "失效 ($failedTotal)",
                                            selected = effectiveFilter == "failed",
                                            onClick = { vodStatusFilter = "failed" },
                                        )
                                    }
                                }
                            }
                        }

                        // 选中任意来源分类（内置 / 采集站 / TVBox / 各 TVBox 分组）时，统一展示分组批量管理条
                        if (activeManageGroup != null) {
                            val gLabel = activeManageGroup.label
                            val gSources = activeManageGroup.sources
                            val gEnabled = gSources.count { !disabledVodKeys.contains(it.key) }
                            val tagColor = if (activeManageGroup.isTvBox) p.warning else p.accent
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(tagColor.copy(alpha = 0.10f))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = "$gLabel · 已启用 $gEnabled / ${gSources.size}",
                                        color = p.textPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = activeManageGroup.tagText,
                                        color = tagColor,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                LazyRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (gEnabled < gSources.size) {
                                        item(key = "grp_en_all") {
                                            LiquidButton(
                                                compact = true,
                                                height = 28.dp,
                                                horizontalPadding = 10.dp,
                                                onClick = { vm.setVodSourceGroupEnabled(gSources, true, gLabel) },
                                            ) {
                                                Text("全启用", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                                            }
                                        }
                                    }
                                    if (gEnabled > 0) {
                                        item(key = "grp_dis_all") {
                                            LiquidButton(
                                                compact = true,
                                                height = 28.dp,
                                                horizontalPadding = 10.dp,
                                                onClick = { vm.setVodSourceGroupEnabled(gSources, false, gLabel) },
                                            ) {
                                                Text("全停用", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                                            }
                                        }
                                    }
                                    if (!state.vodSourceProbing) {
                                        item(key = "grp_probe") {
                                            LiquidButton(
                                                compact = true,
                                                height = 28.dp,
                                                horizontalPadding = 10.dp,
                                                onClick = {
                                                    vm.toggleVodSourceHealthProbe(
                                                        autoDisableFailed = true,
                                                        targetSources = gSources,
                                                        groupLabel = gLabel,
                                                    )
                                                },
                                            ) {
                                                Text("测活本组", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                                            }
                                        }
                                    }
                                    if (activeManageGroup.isTvBox) {
                                        item(key = "grp_clear_ck") {
                                            LiquidButton(
                                                compact = true,
                                                height = 28.dp,
                                                horizontalPadding = 10.dp,
                                                onClick = { showClearCookiesConfirm = true },
                                            ) {
                                                Text("清Cookie", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                                            }
                                        }
                                    }
                                    if (activeManageGroup.canDelete) {
                                        item(key = "grp_del") {
                                            LiquidButton(
                                                danger = true,
                                                compact = true,
                                                height = 28.dp,
                                                horizontalPadding = 10.dp,
                                                onClick = {
                                                    val deletable = gSources.filter { it.origin != "server" && it.origin != "default" }
                                                    if (deletable.isNotEmpty()) pendingRemoveGroup = gLabel to deletable
                                                },
                                            ) {
                                                Text("删除组", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (allVodSources.isEmpty()) {
                    item(key = "vod_empty") {
                        Text("暂无点播源，点击右上角「添加」、去「网页推送」或「导入与备份」批量导入。", color = p.textMuted, fontSize = 12.sp)
                    }
                } else if (filteredVodSources.isEmpty()) {
                    item(key = "vod_filter_empty") {
                        Text("没有符合筛选条件的点播源。", color = p.textMuted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 12.dp))
                    }
                } else {
                    val canStepReorder = effectiveFilter == "all" && vodFilterQuery.isBlank() && allVodSources.size > 1
                    val globalIndexByKey = allVodSources.withIndex().associate { it.value.key to it.index }
                    items(
                        filteredVodSources,
                        key = { src -> "vod_${src.key}_${SettingsStore.normalizeVodUrl(src.url)}" },
                    ) { src ->
                        val globalIdx = globalIndexByKey[src.key] ?: 0
                        val enabled = !disabledVodKeys.contains(src.key)
                        val isBuiltin = src.origin == "default" || SettingsStore.isBuiltinVodUrl(src.url)
                        val health = state.vodSourceHealth[src.key]
                        val probingThis = state.vodProbingSourceKeys.contains(src.key)
                        val editable = src.origin != "server" && src.origin != "default"
                        Column(modifier = Modifier.animateItem()) {
                            VodSourceManageRow(
                                source = src,
                                orderIndex = globalIdx,
                                totalCount = allVodSources.size,
                                canStepReorder = canStepReorder,
                                enabled = enabled,
                                isBuiltin = isBuiltin,
                                editable = editable,
                                health = health,
                                isProbing = probingThis,
                                onToggleEnabled = { vm.toggleVodSourceEnabled(src.key) },
                                onMoveUp = { vm.moveVodSource(src.url, -1) },
                                onMoveDown = { vm.moveVodSource(src.url, 1) },
                                onMoveToTop = { vm.moveVodSourceToTop(src.url, src.name) },
                                onProbeSingle = { vm.probeSingleVodSource(src) },
                                onToggleAdult = { vm.toggleVodSourceAdult(src.url) },
                                onEdit = { onOpenEditVod(src) },
                                onDelete = { vm.removeLocalVodSource(src.url) },
                            )
                            HorizontalDivider(thickness = 0.4.dp, color = p.hairline)
                        }
                    }
                }
            }

            SettingsSection.PREFS -> {
                item(key = "sec_prefs") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("外观与播放偏好", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        CleanSwitchRow(
                            title = "深色影院玻璃主题",
                            subtitle = "开启深邃暗色液态玻璃，关闭切换柔和浅色主题",
                            checked = state.serverConfig.darkTheme,
                        ) { v ->
                            vm.updateServerPreferences { it.copy(darkTheme = v) }
                        }
                        CleanSwitchRow(
                            title = "TV 大屏模式",
                            subtitle = "横屏强制使用 TV 客厅安全边距与遥控器大屏间距（适配非标准电视盒子）",
                            checked = state.serverConfig.forceTvMode,
                        ) { v ->
                            vm.updateServerPreferences { it.copy(forceTvMode = v) }
                        }
                        CleanSwitchRow("过滤成人分类", "点播搜索时跳过标记 18+ 的源与成人分类", state.serverConfig.filterAdult) { v ->
                            vm.updateServerPreferences { it.copy(filterAdult = v) }
                        }
                        CleanSwitchRow(
                            title = "直播自动续播上次频道",
                            subtitle = "进入直播页时自动恢复上次观看的频道",
                            checked = state.serverConfig.autoResumeLastLive,
                        ) { v ->
                            vm.updateServerPreferences { it.copy(autoResumeLastLive = v) }
                        }
                        CleanSwitchRow(
                            title = "多线程预缓冲加速",
                            subtitle = "点播 HLS 后台并发预拉取后续分片（老盒子自动限流 2 线程/12MB）",
                            checked = state.serverConfig.enableMultiThreadBuffer,
                        ) { v ->
                            vm.updateServerPreferences { it.copy(enableMultiThreadBuffer = v) }
                        }
                        HorizontalDivider(thickness = 0.5.dp, color = p.hairline)
                        Text("自定义回退代理前缀（可选）", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text("仅在直连失败时兜底，作用于封面图、热榜/豆瓣/新番、远程订阅/M3U、直播与点播流（支持 {url} 占位符或直接拼接）", color = p.textMuted, fontSize = 11.5.sp)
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
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("网盘授权与本地数据", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text("清理夸克 / UC / 百度 / 阿里等 TVBox 网盘爬虫保存的 Cookie，方便切换账号或解决授权过期。", color = p.textMuted, fontSize = 11.5.sp)
                            LiquidButton(
                                compact = true,
                                height = 40.dp,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { showClearCookiesConfirm = true },
                            ) {
                                Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text("清理网盘 Cookie / 授权", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                            }
                            LiquidButton(
                                danger = true,
                                compact = true,
                                height = 40.dp,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { showClearHistoryConfirm = true },
                            ) {
                                Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text("清空本地观看历史", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        }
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

/**
 * 点播源管理双行列表项（保持原透明无套盒风格 + 分割线）：
 * - 第一行：勾选启用 + 充裕宽度的名称/来源标签 + 完整接口地址；
 * - 第二行：左侧展示测活状态/耗时/失效原因徽标，右侧整齐排列「单个测活 / 常规·18+ / 编辑 / 删除」。
 */
@Composable
private fun VodSourceManageRow(
    source: SourceConfig,
    orderIndex: Int,
    totalCount: Int,
    canStepReorder: Boolean,
    enabled: Boolean,
    isBuiltin: Boolean,
    editable: Boolean,
    health: VodSourceHealthOutcome?,
    isProbing: Boolean,
    onToggleEnabled: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onMoveToTop: () -> Unit,
    onProbeSingle: () -> Unit,
    onToggleAdult: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val p = LocalGlassPalette.current
    val originText = if (isBuiltin) "内置" else originLabel(source.origin)
    val canMoveUp = canStepReorder && orderIndex > 0
    val canMoveDown = canStepReorder && orderIndex < totalCount - 1
    val canMoveTop = totalCount > 1 && orderIndex > 0

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // 第一行：勾选框 + 名称/顺位 + URL + 右侧排序操作（上移 / 下移 / 置顶）
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(modifier = Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                Checkbox(
                    checked = enabled,
                    onCheckedChange = { onToggleEnabled() },
                    colors = CheckboxDefaults.colors(checkedColor = p.accent),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "#${orderIndex + 1}",
                        color = p.textMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Text(
                        text = source.name,
                        color = if (enabled) p.textPrimary else p.textMuted,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (isBuiltin) {
                        Text(
                            text = "内置",
                            color = p.accent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(p.accent.copy(alpha = 0.15f))
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    } else if (source.isSpider) {
                        val tvbGroup = source.resolvedTvBoxGroup()
                        Text(
                            text = tvbGroup,
                            color = p.warning,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(p.warning.copy(alpha = 0.16f))
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                    if (source.isAdult && !editable) {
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
                val subtitleText = if (source.isSpider) {
                    val apiLabel = source.spiderApi ?: source.url.removePrefix("tvbox://")
                    "TVBox · $apiLabel"
                } else {
                    "$originText · ${source.url}"
                }
                Text(
                    text = subtitleText,
                    color = p.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (totalCount > 1) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (canStepReorder) {
                        if (canMoveUp) {
                            GlassIconButton(size = 28.dp, subtle = true, onClick = onMoveUp) {
                                Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "上移", tint = p.textSecondary, modifier = Modifier.size(16.dp))
                            }
                        } else {
                            Box(modifier = Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = null, tint = p.textMuted.copy(alpha = 0.28f), modifier = Modifier.size(16.dp))
                            }
                        }
                        if (canMoveDown) {
                            GlassIconButton(size = 28.dp, subtle = true, onClick = onMoveDown) {
                                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "下移", tint = p.textSecondary, modifier = Modifier.size(16.dp))
                            }
                        } else {
                            Box(modifier = Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = p.textMuted.copy(alpha = 0.28f), modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                    if (canMoveTop) {
                        GlassIconButton(size = 28.dp, subtle = true, onClick = onMoveToTop) {
                            Icon(Icons.Rounded.VerticalAlignTop, contentDescription = "置顶", tint = p.accent, modifier = Modifier.size(14.dp))
                        }
                    } else if (canStepReorder) {
                        Box(modifier = Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.VerticalAlignTop, contentDescription = null, tint = p.textMuted.copy(alpha = 0.28f), modifier = Modifier.size(14.dp))
                        }
                    }
                }
            }
        }

        // 第二行：左侧专注展示完整测活状态/耗时，右侧「单源测活 / 常规·18+ / 编辑 / 删除」操作条
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 36.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                when {
                    isProbing -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(12.dp),
                                color = p.accent,
                                strokeWidth = 1.8.dp,
                            )
                            Text(
                                text = "测活中...",
                                color = p.accent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    health != null -> {
                        val (hText, hColor) = if (health.ok) {
                            val lat = if (health.ms >= 1000) String.format("%.1fs", health.ms / 1000f) else "${health.ms}ms"
                            "✓ $lat" to (if (health.ms < 1500) p.success else p.warning)
                        } else {
                            "✕ ${health.error ?: "不可用"}" to p.danger
                        }
                        Text(
                            text = hText,
                            color = hColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(hColor.copy(alpha = 0.15f))
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                        )
                    }
                    else -> {
                        Text(
                            text = if (enabled) "未测活" else "已停用",
                            color = p.textMuted.copy(alpha = 0.75f),
                            fontSize = 11.sp,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CompactProbePill(
                    isProbing = isProbing,
                    onClick = onProbeSingle,
                )
                if (editable) {
                    CompactTagToggle(
                        label = if (source.isAdult) "18+" else "常规",
                        active = source.isAdult,
                        onClick = onToggleAdult,
                    )
                    if (!source.isSpider) {
                        GlassIconButton(size = 30.dp, subtle = true, onClick = onEdit) {
                            Icon(Icons.Rounded.Edit, contentDescription = "编辑", tint = p.textSecondary, modifier = Modifier.size(14.dp))
                        }
                    }
                    GlassIconButton(size = 30.dp, subtle = true, onClick = onDelete) {
                        Icon(Icons.Rounded.Delete, contentDescription = "删除", tint = p.danger, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }
    }
}

/** 单源测活紧凑胶囊按钮（支持触控与 TV 焦点高亮，测活中自动显示进度圈） */
@Composable
private fun CompactProbePill(
    isProbing: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalGlassPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val shape = RoundedCornerShape(999.dp)
    val bg = if (isProbing) p.accent.copy(alpha = 0.18f) else p.glassSurface
    val fg = if (isProbing) p.accent else p.textPrimary

    Row(
        modifier = Modifier
            .height(30.dp)
            .clip(shape)
            .background(bg)
            .then(
                if (isFocused) Modifier.border(BorderStroke(1.6.dp, p.focusRing), shape)
                else Modifier
            )
            .clickable(
                enabled = !isProbing,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (isProbing) {
            CircularProgressIndicator(
                modifier = Modifier.size(11.dp),
                color = p.accent,
                strokeWidth = 1.6.dp,
            )
        } else {
            Icon(
                Icons.Rounded.NetworkCheck,
                contentDescription = "单个测活",
                tint = p.accent,
                modifier = Modifier.size(13.dp),
            )
        }
        Text(
            text = if (isProbing) "探测中" else "测活",
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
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

private data class VodManageGroup(
    val label: String,
    val tagText: String,
    val sources: List<SourceConfig>,
    val isTvBox: Boolean,
    val canDelete: Boolean,
)

private fun originLabel(origin: String): String = when (origin) {
    "subscription" -> "订阅"
    "tvbox" -> "TVBox"
    "default" -> "内置"
    else -> "本地"
}
