package com.fongmi.android.tv.libre.ui.components

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import com.fongmi.android.tv.libre.cast.CastDevice
import com.fongmi.android.tv.libre.cast.CastProtocol
import com.fongmi.android.tv.libre.ui.theme.GlassIconButton
import com.fongmi.android.tv.libre.ui.theme.GlassModalDialog
import com.fongmi.android.tv.libre.ui.theme.GlassPillTab
import com.fongmi.android.tv.libre.ui.theme.GlassTextField
import com.fongmi.android.tv.libre.ui.theme.LiquidButton
import com.fongmi.android.tv.libre.ui.theme.LiquidGlassBox
import com.fongmi.android.tv.libre.ui.theme.LocalGlassPalette
import com.fongmi.android.tv.libre.viewmodel.MainViewModel

private data class MergedCastGroup(
    val groupKey: String,
    val displayName: String,
    val host: String,
    val endpoints: List<CastDevice>,
)

@OptIn(ExperimentalLayoutApi::class)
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

    var showManualAdd by remember { mutableStateOf(false) }
    var manualProto by remember { mutableStateOf(CastProtocol.AIRPLAY) }
    var manualHost by remember { mutableStateOf("") }
    var manualPort by remember { mutableStateOf("7000") }
    var manualName by remember { mutableStateOf("") }
    var manualPin by remember { mutableStateOf("") }

    // 仅合并「同一 IP 且同一设备名」的多协议端点；同 IP 但不同名称的服务各自独立展示，避免误合并
    val mergedDevices = remember(cast.devices) {
        val grouped = LinkedHashMap<String, MutableList<CastDevice>>()
        cast.devices.forEach { dev ->
            val normalizedHost = dev.host.trim().lowercase()
            val normalizedName = dev.friendlyName.trim().lowercase()
            val key = if (normalizedHost.isNotBlank() && normalizedName.isNotBlank()) {
                "$normalizedHost|$normalizedName"
            } else {
                dev.id
            }
            grouped.getOrPut(key) { mutableListOf() }.add(dev)
        }
        grouped.map { (groupKey, list) ->
            val deduped = list
                .sortedBy { it.protocol.ordinal }
                .distinctBy { it.protocol }
            MergedCastGroup(
                groupKey = groupKey,
                displayName = deduped.first().friendlyName,
                host = deduped.first().host,
                endpoints = deduped,
            )
        }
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

        // 2. 扫描与手动添加栏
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
                    CircularProgressIndicator(
                        modifier = Modifier.size(15.dp),
                        color = p.accent,
                        trackColor = androidx.compose.ui.graphics.Color.Transparent,
                        strokeWidth = 2.dp,
                    )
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
                GlassIconButton(size = 36.dp, selected = showManualAdd, subtle = !showManualAdd, onClick = { showManualAdd = !showManualAdd }) {
                    Icon(Icons.Rounded.Add, contentDescription = "手动添加设备", tint = p.textPrimary, modifier = Modifier.size(17.dp))
                }
                LiquidButton(
                    compact = true,
                    height = 36.dp,
                    enabled = !cast.scanning,
                    onClick = { vm.refreshCastDevices() },
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                    Text(if (cast.scanning) "扫描中" else "扫描", fontSize = 12.sp, maxLines = 1, softWrap = false)
                }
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

        // 3. 按物理设备合并展示，同设备支持的多协议直接平铺为可点击胶囊
        if (mergedDevices.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                mergedDevices.forEach { group ->
                    val connectedOnGroup = group.endpoints.any { cast.connectedDevice?.id == it.id }
                    LiquidGlassBox(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        selected = connectedOnGroup,
                        subtle = !connectedOnGroup,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.Tv,
                                    contentDescription = null,
                                    tint = if (connectedOnGroup) p.accent else p.textSecondary,
                                    modifier = Modifier.size(20.dp),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = group.displayName,
                                        color = p.textPrimary,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (group.host.isNotBlank()) {
                                        Text(
                                            text = group.host,
                                            color = p.textMuted,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                        )
                                    }
                                }
                                if (connectedOnGroup) {
                                    Text(
                                        text = "已投屏",
                                        color = p.success,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }

                            // 点击该设备支持的任意协议即可按对应协议投屏
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                verticalArrangement = Arrangement.spacedBy(7.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                group.endpoints.forEach { ep ->
                                    val isCurrent = cast.connectedDevice?.id == ep.id
                                    GlassPillTab(
                                        label = if (isCurrent) "${ep.protocol.label} ✓" else "${ep.protocol.label} 投屏",
                                        selected = isCurrent,
                                        onClick = { vm.castActivePlaybackTo(ep) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        HorizontalDivider(thickness = 0.5.dp, color = p.hairline)

        // 4. 系统无线投屏 (Miracast / Cast) + 外部投屏/播放器转发
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LiquidButton(
                compact = true,
                height = 38.dp,
                horizontalPadding = 10.dp,
                onClick = {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_CAST_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }.onFailure {
                        vm.showToast("当前设备不支持直接打开系统无线投屏设置")
                    }
                },
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.AutoMirrored.Rounded.ScreenShare, contentDescription = null, modifier = Modifier.size(15.dp))
                Text("系统投屏", fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
            }
            if (playback != null) {
                val shareUrl = playback.rawUrl.takeIf { it.startsWith("http", true) } ?: playback.playableUrl
                LiquidButton(
                    compact = true,
                    height = 38.dp,
                    horizontalPadding = 10.dp,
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
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                    Text("外部投屏", fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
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
