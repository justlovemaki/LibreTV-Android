package com.libretv.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.libretv.android.data.model.LiveSourceConfig
import com.libretv.android.data.model.SourceConfig
import com.libretv.android.ui.AdaptiveMetrics
import com.libretv.android.ui.screens.settings.LiveSourceEditorDialog
import com.libretv.android.ui.screens.settings.ServerLoginDialog
import com.libretv.android.ui.screens.settings.ServerStatusHeroCard
import com.libretv.android.ui.screens.settings.SettingsSection
import com.libretv.android.ui.screens.settings.SettingsSectionContent
import com.libretv.android.ui.screens.settings.VodSourceEditorDialog
import com.libretv.android.ui.theme.GlassPillTab
import com.libretv.android.ui.theme.LiquidGlassBox
import com.libretv.android.ui.theme.LocalGlassPalette
import com.libretv.android.viewmodel.MainViewModel

@Composable
fun SettingsScreen(
    vm: MainViewModel,
    metrics: AdaptiveMetrics,
    bottomPadding: PaddingValues,
) {
    val state by vm.uiState.collectAsState()
    val p = LocalGlassPalette.current

    val activeSection = remember(state.settingsSectionKey) {
        SettingsSection.entries.find { it.name == state.settingsSectionKey } ?: SettingsSection.SERVER
    }
    var showServerDialog by remember { mutableStateOf(false) }
    var showAddLiveDialog by remember { mutableStateOf(false) }
    var editingLiveSource by remember { mutableStateOf<LiveSourceConfig?>(null) }
    var showAddVodDialog by remember { mutableStateOf(false) }
    var editingVodSource by remember { mutableStateOf<SourceConfig?>(null) }

    if (metrics.isLandscapeOrWide) {
        // 横屏 / 平板 / TV 专属：双栏 Master-Detail 玻璃设置中心
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = if (metrics.isTv) 22.dp else 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            LiquidGlassBox(
                modifier = Modifier
                    .width(if (metrics.isTv) 230.dp else 196.dp)
                    .fillMaxHeight(),
                shape = RoundedCornerShape(22.dp),
                subtle = true,
                contentPadding = PaddingValues(6.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 5.dp, vertical = 5.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "设置",
                        color = p.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                    SettingsSection.entries.forEach { sec ->
                        val selected = activeSection == sec
                        LiquidGlassBox(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            selected = selected,
                            onClick = { vm.setSettingsSection(sec.name) },
                            focusScale = 1.03f,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 11.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    sec.icon,
                                    contentDescription = null,
                                    tint = if (selected) p.accent else p.textSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = sec.title,
                                    color = if (selected) p.textPrimary else p.textSecondary,
                                    fontSize = 13.5.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
            }

            LiquidGlassBox(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                shape = RoundedCornerShape(22.dp),
                subtle = true,
                contentPadding = PaddingValues(18.dp),
            ) {
                SettingsSectionContent(
                    section = activeSection,
                    vm = vm,
                    onOpenServerDialog = { showServerDialog = true },
                    onOpenAddLive = { showAddLiveDialog = true },
                    onOpenEditLive = { editingLiveSource = it },
                    onOpenAddVod = { showAddVodDialog = true },
                    onOpenEditVod = { editingVodSource = it },
                    showServerHeroInside = true,
                )
            }
        }
    } else {
        // 手机竖屏专属：顶部服务端状态卡片 + 完整 5 分组横滑标签（含服务端策略开关，竖屏不再遗漏！）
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
            item {
                ServerStatusHeroCard(vm = vm, onOpenDialog = { showServerDialog = true })
            }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(SettingsSection.entries) { sec ->
                        GlassPillTab(
                            label = sec.title,
                            selected = activeSection == sec,
                            onClick = { vm.setSettingsSection(sec.name) },
                        )
                    }
                }
            }
            item {
                LiquidGlassBox(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    subtle = true,
                    contentPadding = PaddingValues(16.dp),
                ) {
                    SettingsSectionContent(
                        section = activeSection,
                        vm = vm,
                        onOpenServerDialog = { showServerDialog = true },
                        onOpenAddLive = { showAddLiveDialog = true },
                        onOpenEditLive = { editingLiveSource = it },
                        onOpenAddVod = { showAddVodDialog = true },
                        onOpenEditVod = { editingVodSource = it },
                        showServerHeroInside = false,
                        embedScroll = false,
                    )
                }
            }
        }
    }

    if (showServerDialog) {
        ServerLoginDialog(
            initialBaseUrl = state.serverConfig.baseUrl,
            diagMessage = state.serverDiagMessage,
            serverVerified = state.serverVerified,
            serverBusy = state.serverBusy,
            onLogin = { url, pwd -> vm.loginServer(url, pwd) },
            onCheckStatus = { url -> vm.checkServerStatus(url) },
            onDismiss = { showServerDialog = false },
        )
    }

    if (showAddLiveDialog || editingLiveSource != null) {
        val target = editingLiveSource
        LiveSourceEditorDialog(
            editing = target,
            onSave = { name, url, epg ->
                if (target == null) vm.addLocalLiveSource(name, url, epg)
                else vm.editLocalLiveSource(target.url, name, url, epg)
            },
            onDismiss = {
                showAddLiveDialog = false
                editingLiveSource = null
            },
        )
    }

    if (showAddVodDialog || editingVodSource != null) {
        val target = editingVodSource
        VodSourceEditorDialog(
            editing = target,
            onSave = { name, url, isAdult ->
                if (target == null) vm.addLocalVodSource(name, url, isAdult)
                else vm.editLocalVodSource(target.url, name, url, isAdult)
            },
            onDismiss = {
                showAddVodDialog = false
                editingVodSource = null
            },
        )
    }
}
