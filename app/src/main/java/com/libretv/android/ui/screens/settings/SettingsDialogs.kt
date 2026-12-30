package com.libretv.android.ui.screens.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.libretv.android.data.local.SettingsStore
import com.libretv.android.data.model.LiveSourceConfig
import com.libretv.android.data.model.SourceConfig
import com.libretv.android.ui.theme.GlassModalDialog
import com.libretv.android.ui.theme.GlassTextField
import com.libretv.android.ui.theme.LiquidButton
import com.libretv.android.ui.theme.LocalGlassPalette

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

@Composable
internal fun ServerLoginDialog(
    initialBaseUrl: String,
    diagMessage: String,
    serverVerified: Boolean,
    serverBusy: Boolean,
    onLogin: (baseUrl: String, password: String) -> Unit,
    onCheckStatus: (baseUrl: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalGlassPalette.current
    var urlInput by remember(initialBaseUrl) { mutableStateOf(initialBaseUrl) }
    var pwdInput by remember { mutableStateOf("") }

    GlassModalDialog(title = "连接 LibreTV 服务端", onDismiss = onDismiss) {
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
        Text(diagMessage, color = if (serverVerified) p.success else p.textMuted, fontSize = 12.sp)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LiquidButton(
                primary = true,
                enabled = !serverBusy,
                height = 40.dp,
                onClick = {
                    onLogin(urlInput, pwdInput)
                    pwdInput = ""
                },
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.AutoMirrored.Rounded.Login, contentDescription = null, modifier = Modifier.size(16.dp))
                Text(if (serverBusy) "连接中..." else "登录并同步", fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            }
            LiquidButton(
                enabled = !serverBusy,
                height = 40.dp,
                modifier = Modifier.widthIn(min = 80.dp),
                onClick = { onCheckStatus(urlInput) },
            ) {
                Text("检测", fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
            }
        }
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
        GlassTextField(
            value = url,
            onValueChange = { url = it },
            placeholder = "API 地址 (api.php/provide/vod)",
            modifier = Modifier.fillMaxWidth(),
        )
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
