package com.fongmi.android.tv.libre.ui.screens.settings

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.fongmi.android.tv.libre.ui.theme.LiquidButton
import com.fongmi.android.tv.libre.ui.theme.LiquidGlassBox
import com.fongmi.android.tv.libre.ui.theme.LocalGlassPalette
import com.fongmi.android.tv.libre.viewmodel.MainViewModel

@Composable
internal fun WebPushSettingsSection(vm: MainViewModel) {
    val webState by vm.webPushState.collectAsState()
    val p = LocalGlassPalette.current
    val context = LocalContext.current

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("局域网网页推送", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Text(
            "开启后，在同一 Wi-Fi / 局域网下的电脑或手机浏览器中打开下方地址（或直接扫码），即可推送片名搜片或直链播放、导入/刷新远程订阅、上传本地 JSON/M3U 文件、追加片源以及配置 EPG/代理网址。",
            color = p.textMuted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )

        CleanSwitchRow(
            title = "开启网页推送服务",
            subtitle = if (webState.running) "服务运行中（端口 ${webState.port}）· 离开设置仍保持运行，关闭即释放端口" else "默认关闭以保障局域网隐私，开启后即可浏览器访问",
            checked = webState.running,
            onCheckedChange = { vm.toggleWebPushServer(it) },
        )

        CleanSwitchRow(
            title = "启用 4 位访问码保护",
            subtitle = "防止局域网陌生设备修改配置；手机扫二维码会自动携带访问码免输入",
            checked = webState.requirePin,
            onCheckedChange = { vm.setWebPushRequirePin(it) },
        )

        if (!webState.error.isNullOrBlank()) {
            Text(webState.error ?: "", color = p.danger, fontSize = 12.sp)
        }

        if (webState.running && webState.primaryUrl.isNotBlank()) {
            val qrBitmap = remember(webState.qrUrl) { generateQrImageBitmap(webState.qrUrl, sizePx = 420) }

            LiquidGlassBox(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                subtle = true,
                contentPadding = PaddingValues(14.dp),
            ) {
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val isWide = maxWidth >= 420.dp
                    val qrBlock: @Composable () -> Unit = {
                        if (qrBitmap != null) {
                            Box(
                                modifier = Modifier
                                    .size(if (isWide) 136.dp else 156.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.White)
                                    .padding(8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(
                                    bitmap = qrBitmap,
                                    contentDescription = "扫码进入网页配置台",
                                    modifier = Modifier.size(if (isWide) 120.dp else 140.dp),
                                )
                            }
                        }
                    }

                    val infoBlock: @Composable (Modifier) -> Unit = { mod ->
                        Column(
                            modifier = mod,
                            horizontalAlignment = if (isWide) Alignment.Start else Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(p.success),
                                )
                                Text("同局域网浏览器访问地址", color = p.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }

                            Text(
                                text = webState.primaryUrl,
                                color = p.accent,
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )

                            if (webState.requirePin) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(Icons.Rounded.Key, contentDescription = null, tint = p.warning, modifier = Modifier.size(14.dp))
                                    Text("访问码：", color = p.textMuted, fontSize = 12.sp)
                                    Text(
                                        text = webState.pin,
                                        color = p.textPrimary,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontFamily = FontFamily.Monospace,
                                        letterSpacing = 2.sp,
                                    )
                                }
                            }

                            Row(
                                modifier = if (isWide) Modifier else Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                LiquidButton(
                                    primary = true,
                                    compact = true,
                                    height = 38.dp,
                                    horizontalPadding = 12.dp,
                                    modifier = if (isWide) Modifier.widthIn(min = 112.dp) else Modifier.weight(1f),
                                    onClick = {
                                        ClipboardHelper.writeText(context, "LibreTV Web Config URL", webState.primaryUrl)
                                        vm.showToast("已复制网页配置地址")
                                    },
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Text("复制地址", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                                }
                                LiquidButton(
                                    compact = true,
                                    height = 38.dp,
                                    horizontalPadding = 12.dp,
                                    modifier = if (isWide) Modifier.widthIn(min = 112.dp) else Modifier.weight(1f),
                                    onClick = { vm.refreshWebPushNetwork(regeneratePin = true) },
                                ) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Text(if (webState.requirePin) "换访问码" else "刷新 IP", fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }

                    if (isWide) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            qrBlock()
                            infoBlock(Modifier.weight(1f))
                        }
                    } else {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            qrBlock()
                            infoBlock(Modifier.fillMaxWidth())
                        }
                    }
                }
            }

            if (webState.lanIps.size > 1) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Rounded.Lan, contentDescription = null, tint = p.textMuted, modifier = Modifier.size(14.dp))
                    Text(
                        text = "其他可用局域网地址：${webState.lanIps.drop(1).joinToString(" · ") { "http://$it:${webState.port}" }}",
                        color = p.textMuted,
                        fontSize = 11.5.sp,
                    )
                }
            }
        }

        if (webState.recentLogs.isNotEmpty()) {
            HorizontalDivider(thickness = 0.5.dp, color = p.hairline)
            Text("最近推送记录", color = p.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                webState.recentLogs.take(6).forEach { log ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = log.time,
                            color = p.accent,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                        Text(
                            text = log.message,
                            color = p.textSecondary,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

private fun generateQrImageBitmap(content: String, sizePx: Int): ImageBitmap? {
    if (content.isBlank()) return null
    return runCatching {
        val hints = mapOf(
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.MARGIN to 1,
        )
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val pixels = IntArray(sizePx * sizePx)
        for (y in 0 until sizePx) {
            val rowOffset = y * sizePx
            for (x in 0 until sizePx) {
                pixels[rowOffset + x] = if (matrix[x, y]) 0xFF0B1120.toInt() else 0xFFFFFFFF.toInt()
            }
        }
        Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
        }.asImageBitmap()
    }.getOrNull()
}
