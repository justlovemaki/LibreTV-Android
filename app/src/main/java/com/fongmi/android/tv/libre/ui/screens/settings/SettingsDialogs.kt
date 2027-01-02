package com.fongmi.android.tv.libre.ui.screens.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fongmi.android.tv.libre.data.local.CrashLogStore
import com.fongmi.android.tv.libre.data.local.SettingsStore
import com.fongmi.android.tv.libre.data.model.LiveSourceConfig
import com.fongmi.android.tv.libre.data.model.SavedSubscription
import com.fongmi.android.tv.libre.data.model.SourceConfig
import com.fongmi.android.tv.libre.ui.theme.GlassModalDialog
import com.fongmi.android.tv.libre.ui.theme.GlassTextField
import com.fongmi.android.tv.libre.ui.theme.LiquidButton
import com.fongmi.android.tv.libre.ui.theme.LiquidGlassBox
import com.fongmi.android.tv.libre.ui.theme.LocalGlassPalette

internal object ClipboardHelper {
    fun readText(context: Context): String {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return ""
        val clip = cm.primaryClip ?: return ""
        if (clip.itemCount <= 0) return ""
        return clip.getItemAt(0).coerceToText(context)?.toString().orEmpty()
    }

    fun writeText(context: Context, label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }
}

/** 复用的 IPTV 直播源新增 / 编辑弹窗 */
@Composable
internal fun LiveSourceEditorDialog(
    editing: LiveSourceConfig?,
    onSave: (name: String, url: String, epg: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalGlassPalette.current
    val isLocalFile = editing?.url?.startsWith(SettingsStore.LOCAL_M3U_SCHEME) == true
    var name by remember(editing) { mutableStateOf(editing?.name.orEmpty()) }
    var url by remember(editing) { mutableStateOf(editing?.url.orEmpty()) }
    var epg by remember(editing) { mutableStateOf(editing?.epg.orEmpty()) }

    GlassModalDialog(
        title = if (editing == null) "添加本地 IPTV 直播源" else "编辑 IPTV 直播源",
        onDismiss = onDismiss,
    ) {
        GlassTextField(
            value = name,
            onValueChange = { name = it },
            placeholder = "名称（如 我的直播源）",
            modifier = Modifier.fillMaxWidth(),
        )
        if (isLocalFile) {
            Text(
                text = "本地持久化 M3U 文件（不可修改文件路径，可改名或配置专属 EPG）",
                color = p.textMuted,
                fontSize = 11.5.sp,
            )
        } else {
            GlassTextField(
                value = url,
                onValueChange = { url = it },
                placeholder = "M3U 订阅地址 (http/https)",
                modifier = Modifier.fillMaxWidth(),
            )
        }
        GlassTextField(
            value = epg,
            onValueChange = { epg = it },
            placeholder = "专属 EPG 地址（可选，支持 .xml / .xml.gz）",
            modifier = Modifier.fillMaxWidth(),
        )
        LiquidButton(
            primary = true,
            onClick = {
                onSave(name, url, epg)
                onDismiss()
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (editing == null) "保存直播源" else "保存修改", fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** 复用的 Apple CMS 点播源新增 / 编辑弹窗 */
@Composable
internal fun VodSourceEditorDialog(
    editing: SourceConfig?,
    onSave: (name: String, url: String, isAdult: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalGlassPalette.current
    val isTvBoxSpider = editing?.isSpider == true
    var name by remember(editing) { mutableStateOf(editing?.name.orEmpty()) }
    var url by remember(editing) { mutableStateOf(editing?.url.orEmpty()) }
    var isAdult by remember(editing) { mutableStateOf(editing?.isAdult == true) }

    GlassModalDialog(
        title = if (editing == null) "添加本地 Apple CMS 点播源" else "编辑点播源",
        onDismiss = onDismiss,
    ) {
        GlassTextField(
            value = name,
            onValueChange = { name = it },
            placeholder = "名称（如 影视采集源 A）",
            modifier = Modifier.fillMaxWidth(),
        )
        if (isTvBoxSpider) {
            Text(
                text = "TVBox 爬虫源（可修改名称或 18+ 标记，刷新订阅时会自动保留你的修改）",
                color = p.textMuted,
                fontSize = 11.5.sp,
            )
        } else {
            GlassTextField(
                value = url,
                onValueChange = { url = it },
                placeholder = "API 地址 (api.php/provide/vod)",
                modifier = Modifier.fillMaxWidth(),
            )
        }
        CleanSwitchRow(
            title = "标记为成人内容源 (18+)",
            subtitle = "在「外观与偏好」开启过滤成人内容时自动跳过此源",
            checked = isAdult,
            onCheckedChange = { isAdult = it },
        )
        LiquidButton(
            primary = true,
            onClick = {
                onSave(name, url, isAdult)
                onDismiss()
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (editing == null) "保存点播源" else "保存修改", fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
internal fun JsonImportDialog(
    onImport: (String) -> Unit,
    onToast: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var jsonText by remember { mutableStateOf("") }

    GlassModalDialog(title = "导入配置 JSON（兼容 LibreTV 网页导出 / TVBOX）", onDismiss = onDismiss) {
        GlassTextField(
            value = jsonText,
            onValueChange = { jsonText = it },
            placeholder = "粘贴 LibreTV 导出配置、SourceList 或 TVBOX JSON...",
            singleLine = false,
            height = 120.dp,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            LiquidButton(
                compact = true,
                height = 40.dp,
                horizontalPadding = 10.dp,
                modifier = Modifier.weight(1f),
                onClick = {
                    val clip = ClipboardHelper.readText(context)
                    if (clip.isBlank()) onToast("剪贴板为空") else jsonText = clip
                },
            ) {
                Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(15.dp))
                Text("剪贴板粘贴", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
            }
            LiquidButton(
                primary = true,
                compact = true,
                height = 40.dp,
                horizontalPadding = 10.dp,
                modifier = Modifier.weight(1f),
                onClick = {
                    onImport(jsonText)
                    onDismiss()
                },
            ) {
                Text("立即导入", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            }
        }
    }
}

/** 已导入订阅编辑弹窗（支持改名、修改链接、开关直播源同步、清理已导入直播源与恢复已删源） */
@Composable
internal fun SubscriptionEditorDialog(
    subscription: SavedSubscription,
    onSave: (name: String, url: String, syncLiveSources: Boolean, resetIgnored: Boolean) -> Unit,
    onClearLiveSources: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalGlassPalette.current
    var name by remember(subscription) { mutableStateOf(subscription.name) }
    var url by remember(subscription) { mutableStateOf(subscription.url) }
    var syncLive by remember(subscription) { mutableStateOf(subscription.syncLiveSources) }
    var resetIgnored by remember(subscription) { mutableStateOf(false) }
    val ignoredCount = subscription.ignoredVodUrls.size + subscription.ignoredLiveUrls.size

    GlassModalDialog(
        title = "编辑订阅",
        onDismiss = onDismiss,
    ) {
        GlassTextField(
            value = name,
            onValueChange = { name = it },
            placeholder = "订阅名称（如 饭太硬 / 影视订阅）",
            modifier = Modifier.fillMaxWidth(),
        )
        GlassTextField(
            value = url,
            onValueChange = { url = it },
            placeholder = "订阅地址 (http/https)",
            modifier = Modifier.fillMaxWidth(),
        )
        CleanSwitchRow(
            title = "同步该订阅中的直播源",
            subtitle = "关闭后刷新订阅只更新点播源，不再同步直播源",
            checked = syncLive,
            onCheckedChange = { syncLive = it },
        )
        if (subscription.liveUrls.isNotEmpty()) {
            LiquidButton(
                danger = true,
                compact = true,
                height = 36.dp,
                onClick = {
                    onClearLiveSources()
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "清理该订阅已导入的直播源并关闭同步",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        if (ignoredCount > 0) {
            CleanSwitchRow(
                title = "恢复已手动删除的 $ignoredCount 个源",
                subtitle = "开启保存后会重新拉取之前删掉的源",
                checked = resetIgnored,
                onCheckedChange = { resetIgnored = it },
            )
        }
        Text(
            text = "若修改了订阅链接、开启直播源同步或恢复已删源，保存后会自动重新拉取。",
            color = p.textMuted,
            fontSize = 11.5.sp,
        )
        LiquidButton(
            primary = true,
            onClick = {
                onSave(name, url, syncLive, resetIgnored)
                onDismiss()
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("保存修改", fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** 删除订阅确认弹窗（可选是否连带清理该订阅导入的点播/直播源） */
@Composable
internal fun DeleteSubscriptionDialog(
    subscription: SavedSubscription,
    onConfirm: (deleteOwnedSources: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalGlassPalette.current
    val ownedTotal = subscription.vodUrls.size + subscription.liveUrls.size
    var deleteSources by remember(subscription) { mutableStateOf(ownedTotal > 0) }

    GlassModalDialog(
        title = "删除订阅「${subscription.name}」",
        onDismiss = onDismiss,
    ) {
        Text(
            text = "确定移除这条订阅记录吗？",
            color = p.textSecondary,
            fontSize = 13.sp,
        )
        if (ownedTotal > 0) {
            CleanSwitchRow(
                title = "同时清理该订阅导入的片源",
                subtitle = "共 ${subscription.vodUrls.size} 个点播源、${subscription.liveUrls.size} 个直播源（其他订阅共用的源会保留）",
                checked = deleteSources,
                onCheckedChange = { deleteSources = it },
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            LiquidButton(
                compact = true,
                height = 40.dp,
                horizontalPadding = 10.dp,
                modifier = Modifier.weight(1f),
                onClick = onDismiss,
            ) {
                Text("取消", fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
            }
            LiquidButton(
                danger = true,
                compact = true,
                height = 40.dp,
                horizontalPadding = 10.dp,
                modifier = Modifier.weight(1f),
                onClick = {
                    onConfirm(deleteSources)
                    onDismiss()
                },
            ) {
                Text("确认删除", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** 本地崩溃日志查看弹窗（支持手机与 TV 遥控器浏览、一键复制堆栈及清空；也可在局域网网页控制台直接下载） */
@Composable
internal fun CrashLogViewerDialog(
    onToast: (String) -> Unit,
    onLogsChanged: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalGlassPalette.current
    val context = LocalContext.current
    var logs by remember { mutableStateOf(CrashLogStore.listLogs()) }
    var selectedFileName by remember(logs) {
        mutableStateOf(logs.firstOrNull()?.fileName)
    }
    val selectedContent = remember(selectedFileName, logs) {
        selectedFileName?.let { CrashLogStore.readLog(it) }.orEmpty()
    }

    GlassModalDialog(
        title = "本地崩溃日志 (${logs.size})",
        onDismiss = onDismiss,
        scrollable = false,
    ) {
        Text(
            text = "App 闪退或拦截异常爬虫时自动记录到本地（最多保留 10 条）。也可在「设置 → 网页推送」的浏览器页面直接下载 .txt 日志。",
            color = p.textMuted,
            fontSize = 11.5.sp,
        )

        if (logs.isEmpty()) {
            Text(
                text = "暂无本地崩溃记录。",
                color = p.textSecondary,
                fontSize = 13.sp,
                modifier = Modifier.padding(vertical = 18.dp),
            )
            LiquidButton(
                compact = true,
                height = 38.dp,
                modifier = Modifier.fillMaxWidth(),
                onClick = onDismiss,
            ) {
                Text("关闭", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 156.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                logs.forEach { entry ->
                    val isSelected = entry.fileName == selectedFileName
                    val tag = if (entry.intercepted) "[已拦截]" else "[闪退]"
                    LiquidGlassBox(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        selected = isSelected,
                        subtle = !isSelected,
                        onClick = { selectedFileName = entry.fileName },
                        focusScale = 1f,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "$tag ${entry.summary}",
                                color = if (entry.intercepted) p.warning else p.danger,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${entry.timeText} · ${((entry.sizeBytes + 1023L) / 1024L).coerceAtLeast(1L)} KB",
                                color = p.textMuted,
                                fontSize = 10.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            if (selectedContent.isNotBlank()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 210.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (p.isDark) Color(0xCC020617) else Color(0x140F172A))
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp),
                ) {
                    Text(
                        text = selectedContent,
                        color = p.textSecondary,
                        fontSize = 10.5.sp,
                        lineHeight = 14.5.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LiquidButton(
                    primary = true,
                    compact = true,
                    height = 38.dp,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val copyText = selectedContent.ifBlank { CrashLogStore.exportAllText() }
                        ClipboardHelper.writeText(context, "LibreTV Crash Log", copyText)
                        onToast("已复制当前崩溃日志到剪贴板")
                    },
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                    Text("复制日志", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                LiquidButton(
                    danger = true,
                    compact = true,
                    height = 38.dp,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val removed = CrashLogStore.clearAll()
                        logs = emptyList()
                        selectedFileName = null
                        onLogsChanged()
                        onToast("已清空 $removed 条崩溃日志")
                    },
                ) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(14.dp))
                    Text("清空", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                LiquidButton(
                    compact = true,
                    height = 38.dp,
                    onClick = onDismiss,
                ) {
                    Text("关闭", fontSize = 12.sp)
                }
            }
        }
    }
}
