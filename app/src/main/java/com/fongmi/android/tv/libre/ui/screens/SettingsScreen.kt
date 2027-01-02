package com.fongmi.android.tv.libre.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import com.fongmi.android.tv.libre.BuildConfig
import com.fongmi.android.tv.libre.data.model.LiveSourceConfig
import com.fongmi.android.tv.libre.data.model.SourceConfig
import com.fongmi.android.tv.libre.ui.AdaptiveMetrics
import com.fongmi.android.tv.libre.ui.screens.settings.LiveSourceEditorDialog
import com.fongmi.android.tv.libre.ui.screens.settings.SettingsSection
import com.fongmi.android.tv.libre.ui.screens.settings.SettingsSectionContent
import com.fongmi.android.tv.libre.ui.screens.settings.VodSourceEditorDialog
import com.fongmi.android.tv.libre.ui.theme.GlassPillTab
import com.fongmi.android.tv.libre.ui.theme.LiquidGlassBox
import com.fongmi.android.tv.libre.ui.theme.LocalGlassPalette
import com.fongmi.android.tv.libre.viewmodel.MainViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
fun SettingsScreen(
    vm: MainViewModel,
    metrics: AdaptiveMetrics,
    bottomPadding: PaddingValues,
) {
    val sectionKey by remember(vm) {
        vm.settingsUiState.map { it.settingsSectionKey }.distinctUntilChanged()
    }.collectAsState(initial = vm.settingsUiState.value.settingsSectionKey)
    val p = LocalGlassPalette.current

    val activeSection = remember(sectionKey) {
        SettingsSection.entries.find { it.name == sectionKey } ?: SettingsSection.VOD
    }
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
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "设置",
                            color = p.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                        Text(
                            text = "v${BuildConfig.VERSION_NAME}",
                            color = p.textMuted,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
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
                    onOpenAddLive = { showAddLiveDialog = true },
                    onOpenEditLive = { editingLiveSource = it },
                    onOpenAddVod = { showAddVodDialog = true },
                    onOpenEditVod = { editingVodSource = it },
                )
            }
        }
    } else {
        // 手机竖屏专属：顶部固定标题与 6 分组横滑标签 + 下方独立虚拟化滚动玻璃内容卡（百源零卡顿）
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = 14.dp,
                    end = 14.dp,
                    top = 10.dp,
                    bottom = bottomPadding.calculateBottomPadding() + 10.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("设置", color = p.textPrimary, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                Text(
                    text = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    color = p.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(bottom = 3.dp),
                )
            }
            LazyRow(
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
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
            LiquidGlassBox(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                shape = RoundedCornerShape(20.dp),
                subtle = true,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            ) {
                SettingsSectionContent(
                    section = activeSection,
                    vm = vm,
                    onOpenAddLive = { showAddLiveDialog = true },
                    onOpenEditLive = { editingLiveSource = it },
                    onOpenAddVod = { showAddVodDialog = true },
                    onOpenEditVod = { editingVodSource = it },
                )
            }
        }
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
