package com.fongmi.android.tv.libre.ui.screens

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.fongmi.android.tv.libre.ui.AdaptiveMetrics
import com.fongmi.android.tv.libre.ui.screens.home.LandscapeHomeScreen
import com.fongmi.android.tv.libre.ui.screens.home.PortraitHomeScreen
import com.fongmi.android.tv.libre.viewmodel.MainViewModel

@Composable
fun HomeScreen(
    vm: MainViewModel,
    metrics: AdaptiveMetrics,
    bottomPadding: PaddingValues,
) {
    val state by vm.homeUiState.collectAsState()
    val history by vm.watchHistory.collectAsState()
    val vodFavorites by vm.vodFavorites.collectAsState()

    // 进入首页且有追剧收藏时，按需触发一次静默追更检查（单次会话仅执行一次，带 3 小时冷却）
    LaunchedEffect(vodFavorites.isNotEmpty()) {
        if (vodFavorites.isNotEmpty()) {
            vm.maybeAutoCheckVodFavorites()
        }
    }

    if (metrics.isPortrait) {
        PortraitHomeScreen(
            vm = vm,
            state = state,
            history = history,
            favorites = vodFavorites,
            metrics = metrics,
            bottomPadding = bottomPadding,
        )
    } else {
        LandscapeHomeScreen(
            vm = vm,
            state = state,
            history = history,
            favorites = vodFavorites,
            metrics = metrics,
        )
    }
}
