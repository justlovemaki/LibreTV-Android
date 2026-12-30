package com.libretv.android.ui.components

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.ScreenShare
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.libretv.android.cast.CastProtocol
import com.libretv.android.ui.screens.settings.ClipboardHelper
import com.libretv.android.ui.theme.GlassIconButton
import com.libretv.android.ui.theme.GlassModalDialog
import com.libretv.android.ui.theme.GlassPillTab
import com.libretv.android.ui.theme.GlassTextField
import com.libretv.android.ui.theme.LiquidButton
import com.libretv.android.ui.theme.LiquidGlassBox
import com.libretv.android.ui.theme.LocalGlassPalette
import com.libretv.android.viewmodel.MainViewModel

@Composable
fun CastDialog(
    vm: MainViewModel,
    onDismiss: () -> Unit,
) {
    val cast by vm.castState.collectAsState()
    val state by vm.uiState.collectAsState()
    val p = LocalGlassPalette.current
    val context = LocalContext.current
    val playback = state.playback

    var selectedProtoFilter by remember { mutableStateOf<CastProtocol?>(null) }
    var showManualAdd by remember { mutableStateOf(false) }
    var manualProto by remember { mutableStateOf(CastProtocol.AIRPLAY) }
    var manualHost by remember { mutableStateOf("") }
    var manualPort by remember { mutableStateOf("7000") }
    var manualName by remember { mutableStateOf("") }
    var manualPin by remember { mutableStateOf("") }

    val filteredDevices = remember(cast.devices, selectedProtoFilter) {
        if (selectedProtoFilter == null) cast.devices
        else cast.devices.filter { it.protocol == selectedProtoFilter }
    }

    GlassModalDialog(
        title = if (cast.connectedDevice != null) {
            "投屏中 · ${cast.connectedDevice?.friendlyName} (${cast.connectedDevice?.protocol?.label})"
        } else {
            "多协议局域网投屏"
        },
        onDismiss = onDismiss,
    ) {
        // 1. 若正在投屏：显示跨协议统一遥控器（DLNA / AirPlay / Kodi）
        cast.connectedDevice?.let { dev ->
            LiquidGlassBox(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                selected = true,
                contentPadding = PaddingValues(12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(p.accent.copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.CastConnected, contentDescription = null, tint = p.accent, modifier = Modifier.size(20.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = cast.castingTitle.ifBlank { dev.friendlyName },
                                color = p.textPrimary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val progText = if (cast.durationSec > 0) {
                                "${formatSec(cast.positionSec)} / ${formatSec(cast.durationSec)}"
                            } else cast.statusText
                            Text(progText, color = p.accent, fontSize = 11.5.sp, maxLines = 1)
                        }
                    }

                    if (dev.protocol != CastProtocol.LIBRETV) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceEvenly,
                        ) {
                            GlassIconButton(size = 38.dp, subtle = true, onClick = { vm.seekCastRelative(-15) }) {
                                Icon(Icons.Rounded.Replay10, contentDescription = "后退15秒", tint = p.textPrimary, modifier = Modifier.size(18.dp))
                            }
                            GlassIconButton(size = 42.dp, selected = true, onClick = { vm.toggleCastPlayPause() }) {
                                Icon(
                                    if (cast.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (cast.isPlaying) "暂停" else "播放",
                                    tint = p.textPrimary,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            GlassIconButton(size = 38.dp, subtle = true, onClick = { vm.seekCastRelative(15) }) {
                                Icon(Icons.Rounded.Forward10, contentDescription = "快进15秒", tint = p.textPrimary, modifier = Modifier.size(18.dp))
                            }
                            if (dev.renderingControlUrl != null || dev.protocol == CastProtocol.KODI) {
                                GlassIconButton(size = 36.dp, subtle = true, onClick = { vm.adjustCastVolume(-10) }) {
                                    Icon(Icons.AutoMirrored.Rounded.VolumeDown, contentDescription = "音量减", tint = p.textSecondary, modifier = Modifier.size(17.dp))
                                }
                                GlassIconButton(size = 36.dp, subtle = true, onClick = { vm.adjustCastVolume(10) }) {
                                    Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = "音量加", tint = p.textSecondary, modifier = Modifier.size(17.dp))
                                }
                            }
                        }
                    }

                    LiquidButton(
                        danger = true,
                        compact = true,
                        onClick = { vm.stopCasting() },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("停止投屏并断开", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // 2. 协议筛选条 + 扫描与手动添加按钮
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                if (cast.scanning) {
                    CircularProgressIndicator(modifier = Modifier.size(15.dp), color = p.accent, strokeWidth = 2.dp)
                }
                Text(
                    text = cast.statusText.ifBlank { "支持 DLNA / AirPlay / Kodi / LibreTV / Cast" },
                    color = if (cast.error != null) p.danger else p.textSecondary,
                    fontSize = 11.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GlassIconButton(size = 34.dp, selected = showManualAdd, subtle = !showManualAdd, onClick = { showManualAdd = !showManualAdd }) {
                    Icon(Icons.Rounded.Add, contentDescription = "手动添加设备", tint = p.textPrimary, modifier = Modifier.size(17.dp))
                }
                LiquidButton(
                    compact = true,
                    enabled = !cast.scanning,
                    onClick = { vm.refreshCastDevices() },
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                    Text(if (cast.scanning) "扫描中" else "扫描", fontSize = 12.sp)
                }
            }
        }

        // 协议过滤胶囊
        LazyRow(
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item {
                GlassPillTab(label = "全部 (${cast.devices.size})", selected = selectedProtoFilter == null, onClick = { selectedProtoFilter = null })
            }
            items(CastProtocol.entries) { proto ->
                val cnt = cast.devices.count { it.protocol == proto }
                GlassPillTab(
                    label = if (cnt > 0) "${proto.label} ($cnt)" else proto.label,
                    selected = selectedProtoFilter == proto,
                    onClick = { selectedProtoFilter = proto },
                )
            }
        }

        // 手动添加设备面板（应对禁止组播/mDNS 的路由器环境）
        if (showManualAdd) {
            LiquidGlassBox(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                subtle = true,
                contentPadding = PaddingValues(10.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("手动添加局域网接收端", color = p.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(listOf(CastProtocol.AIRPLAY, CastProtocol.KODI, CastProtocol.LIBRETV)) { proto ->
                            GlassPillTab(
                                label = proto.label,
                                selected = manualProto == proto,
                                onClick = {
                                    manualProto = proto
                                    manualPort = when (proto) {
                                        CastProtocol.AIRPLAY -> "7000"
                                        CastProtocol.KODI -> "8080"
                                        CastProtocol.LIBRETV -> "9978"
                                        else -> "7000"
                                    }
                                },
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        GlassTextField(value = manualHost, onValueChange = { manualHost = it }, placeholder = "设备 IP（如 192.168.1.50）", height = 38.dp, modifier = Modifier.weight(1.4f))
                        GlassTextField(value = manualPort, onValueChange = { manualPort = it }, placeholder = "端口", height = 38.dp, modifier = Modifier.weight(0.6f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        GlassTextField(value = manualName, onValueChange = { manualName = it }, placeholder = "备注名（可选）", height = 38.dp, modifier = Modifier.weight(1f))
                        if (manualProto == CastProtocol.LIBRETV) {
                            GlassTextField(value = manualPin, onValueChange = { manualPin = it }, placeholder = "4位访问码(可选)", height = 38.dp, modifier = Modifier.weight(0.8f))
                        }
                    }
                    LiquidButton(
                        primary = true,
                        compact = true,
                        onClick = {
                            val msg = vm.addManualCastDevice(manualProto, manualHost, manualPort, manualName, manualPin)
                            vm.showToast(msg)
                            if (msg.startsWith("已添加")) {
                                manualHost = ""
                                manualName = ""
                                manualPin = ""
                                showManualAdd = false
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("添加到投屏列表", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        if (!cast.error.isNullOrBlank()) {
            Text(cast.error ?: "", color = p.danger, fontSize = 12.sp)
        }

        // 3. 已发现的多协议设备列表
        if (filteredDevices.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                filteredDevices.forEach { dev ->
                    val isCurrent = cast.connectedDevice?.id == dev.id
                    LiquidGlassBox(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        selected = isCurrent,
                        subtle = !isCurrent,
                        onClick = { vm.castActivePlaybackTo(dev) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                Icons.Rounded.Tv,
                                contentDescription = null,
                                tint = if (isCurrent) p.accent else p.textSecondary,
                                modifier = Modifier.size(20.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = dev.friendlyName,
                                        color = p.textPrimary,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    Text(
                                        text = dev.protocol.label,
                                        color = p.accent,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(p.accent.copy(alpha = 0.16f))
                                            .padding(horizontal = 5.dp, vertical = 1.dp),
                                    )
                                }
                                Text(
                                    text = dev.subtitle.ifBlank { "${dev.host}:${dev.port}" },
                                    color = p.textMuted,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = if (isCurrent) "已投屏" else "投屏",
                                color = if (isCurrent) p.success else p.accent,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }

        HorizontalDivider(thickness = 0.5.dp, color = p.hairline)

        // 4. 系统无线投屏 (Miracast / Cast) + 外部投屏/播放器转发 + 复制流地址
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            LiquidButton(
                compact = true,
                onClick = {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_CAST_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }.onFailure {
                        vm.showToast("当前设备不支持直接打开系统无线投屏设置")
                    }
                },
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.AutoMirrored.Rounded.ScreenShare, contentDescription = null, modifier = Modifier.size(14.dp))
                Text("系统投屏", fontSize = 11.5.sp)
            }
            if (playback != null) {
                val shareUrl = playback.rawUrl.takeIf { it.startsWith("http", true) } ?: playback.playableUrl
                LiquidButton(
                    compact = true,
                    onClick = {
                        runCatching {
                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(Uri.parse(shareUrl), "video/*")
                                putExtra("title", playback.title)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            context.startActivity(Intent.createChooser(intent, "选择外部投屏或播放器"))
                        }.onFailure {
                            vm.showToast("未找到可接收视频流的外部应用")
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                    Text("外部投屏", fontSize = 11.5.sp)
                }
                GlassIconButton(
                    size = 36.dp,
                    subtle = true,
                    onClick = {
                        ClipboardHelper.writeText(context, "LibreTV Stream URL", shareUrl)
                        vm.showToast("已复制流地址")
                    },
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "复制链接", tint = p.textPrimary, modifier = Modifier.size(15.dp))
                }
            }
        }
    }
}

private fun formatSec(totalSec: Int): String {
    val s = totalSec.coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) String.format("%02d:%02d:%02d", h, m, sec) else String.format("%02d:%02d", m, sec)
}
