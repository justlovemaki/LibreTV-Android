package com.libretv.android.ui.screens

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.libretv.android.ui.AdaptiveMetrics
import com.libretv.android.ui.screens.home.LandscapeHomeScreen
import com.libretv.android.ui.screens.home.PortraitHomeScreen
import com.libretv.android.viewmodel.MainViewModel

@Composable
fun HomeScreen(
    vm: MainViewModel,
    metrics: AdaptiveMetrics,
    bottomPadding: PaddingValues,
) {
    val state by vm.uiState.collectAsState()
    val history by vm.watchHistory.collectAsState()
    val vodFavorites by vm.vodFavorites.collectAsState()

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
