package com.libretv.android

import android.content.pm.ActivityInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.libretv.android.ui.DeviceFormFactor
import com.libretv.android.ui.MainDestination
import com.libretv.android.ui.player.GlassVideoPlayer
import com.libretv.android.ui.rememberFormFactor
import com.libretv.android.ui.screens.HomeScreen
import com.libretv.android.ui.screens.IptvScreen
import com.libretv.android.ui.screens.SettingsScreen
import com.libretv.android.ui.screens.VodScreen
import com.libretv.android.ui.theme.AuroraGlassBackground
import com.libretv.android.ui.theme.GlassSurface
import com.libretv.android.ui.theme.LibreTvGlassTheme
import com.libretv.android.ui.theme.LocalGlassPalette
import com.libretv.android.viewmodel.MainViewModel

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: MainViewModel = viewModel()
            val state by vm.uiState.collectAsState()
            val formFactor = rememberFormFactor()

            // Manage immersive fullscreen & landscape orientation on phone when fullscreen player is active
            val isFullscreen = state.playback?.isFullscreen == true
            DisposableEffect(isFullscreen, formFactor) {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (isFullscreen) {
                    controller.hide(WindowInsetsCompat.Type.systemBars())
                    if (formFactor != DeviceFormFactor.TV) {
                        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    }
                } else {
                    controller.show(WindowInsetsCompat.Type.systemBars())
                    if (formFactor != DeviceFormFactor.TV) {
                        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
                }
                onDispose {}
            }

            LibreTvGlassTheme(darkTheme = state.serverConfig.darkTheme) {
                MainRootScaffold(vm = vm, formFactor = formFactor)
            }
        }
    }
}

@Composable
private fun MainRootScaffold(
    vm: MainViewModel,
    formFactor: DeviceFormFactor,
) {
    val state by vm.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.toastMessage) {
        val msg = state.toastMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            vm.clearToast()
        }
    }

    val fullscreenPlayback = state.playback?.takeIf { it.isFullscreen }
    if (fullscreenPlayback != null) {
        BackHandler {
            vm.setPlayerFullscreen(false)
        }
        val episodes = state.currentVodDetail?.normalizedEpisodes().orEmpty()
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            GlassVideoPlayer(
                playback = fullscreenPlayback,
                okHttpClient = vm.apiClient.okHttpClient,
                onToggleFullscreen = { vm.setPlayerFullscreen(false) },
                onCloseFullscreen = { vm.setPlayerFullscreen(false) },
                onPrev = when {
                    fullscreenPlayback.isLive -> ({ vm.switchChannelRelative(-1) })
                    state.currentEpisodeIndex > 0 -> ({ vm.playVodEpisode(state.currentEpisodeIndex - 1, fullscreen = true) })
                    else -> null
                },
                onNext = when {
                    fullscreenPlayback.isLive -> ({ vm.switchChannelRelative(1) })
                    state.currentEpisodeIndex + 1 < episodes.size -> ({ vm.playVodEpisode(state.currentEpisodeIndex + 1, fullscreen = true) })
                    else -> null
                },
                onEnded = if (!fullscreenPlayback.isLive) ({ vm.playNextEpisodeIfAvailable() }) else null,
                modifier = Modifier.fillMaxSize(),
            )
        }
        return
    }

    AuroraGlassBackground {
        val useLeftRail = formFactor != DeviceFormFactor.PHONE_PORTRAIT
        if (useLeftRail) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                GlassNavigationRail(
                    current = state.currentTab,
                    onSelect = vm::selectTab,
                    isTv = formFactor == DeviceFormFactor.TV,
                )
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    DestinationContent(
                        vm = vm,
                        tab = state.currentTab,
                        formFactor = formFactor,
                        bottomPadding = PaddingValues(0.dp),
                    )
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                DestinationContent(
                    vm = vm,
                    tab = state.currentTab,
                    formFactor = formFactor,
                    bottomPadding = PaddingValues(bottom = 86.dp),
                )
                FloatingGlassBottomBar(
                    current = state.currentTab,
                    onSelect = vm::selectTab,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 10.dp),
        )
    }
}

@Composable
private fun DestinationContent(
    vm: MainViewModel,
    tab: MainDestination,
    formFactor: DeviceFormFactor,
    bottomPadding: PaddingValues,
) {
    when (tab) {
        MainDestination.HOME -> HomeScreen(vm = vm, formFactor = formFactor, bottomPadding = bottomPadding)
        MainDestination.IPTV -> IptvScreen(vm = vm, formFactor = formFactor, bottomPadding = bottomPadding)
        MainDestination.VOD -> VodScreen(vm = vm, formFactor = formFactor, bottomPadding = bottomPadding)
        MainDestination.SETTINGS -> SettingsScreen(vm = vm, formFactor = formFactor, bottomPadding = bottomPadding)
    }
}

private fun MainDestination.icon(): ImageVector = when (this) {
    MainDestination.HOME -> Icons.Rounded.AutoAwesome
    MainDestination.IPTV -> Icons.Rounded.LiveTv
    MainDestination.VOD -> Icons.Rounded.Movie
    MainDestination.SETTINGS -> Icons.Rounded.Settings
}

@Composable
private fun GlassNavigationRail(
    current: MainDestination,
    onSelect: (MainDestination) -> Unit,
    isTv: Boolean,
) {
    val p = LocalGlassPalette.current
    GlassSurface(
        modifier = Modifier
            .fillMaxHeight()
            .padding(start = 12.dp, top = 12.dp, bottom = 12.dp)
            .width(if (isTv) 104.dp else 82.dp),
        shape = RoundedCornerShape(24.dp),
        elevated = true,
        contentPadding = PaddingValues(vertical = 18.dp, horizontal = 10.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Brush.linearGradient(listOf(p.accent, p.accentSecondary))),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.LiveTv, contentDescription = "LibreTV", tint = Color.White, modifier = Modifier.size(24.dp))
            }
            Spacer(modifier = Modifier.height(8.dp))

            MainDestination.entries.forEach { dest ->
                val selected = dest == current
                GlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    selected = selected,
                    onClick = { onSelect(dest) },
                    focusScale = 1.06f,
                    contentPadding = PaddingValues(vertical = 11.dp),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            dest.icon(),
                            contentDescription = dest.label,
                            tint = if (selected) p.accent else p.textSecondary,
                            modifier = Modifier.size(if (isTv) 24.dp else 21.dp),
                        )
                        Text(
                            text = dest.label,
                            color = if (selected) p.textPrimary else p.textMuted,
                            fontSize = if (isTv) 13.sp else 11.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingGlassBottomBar(
    current: MainDestination,
    onSelect: (MainDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalGlassPalette.current
    GlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        elevated = true,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MainDestination.entries.forEach { dest ->
                val selected = dest == current
                GlassSurface(
                    shape = RoundedCornerShape(20.dp),
                    selected = selected,
                    onClick = { onSelect(dest) },
                    focusScale = 1.05f,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            dest.icon(),
                            contentDescription = dest.label,
                            tint = if (selected) p.accent else p.textSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                        if (selected) {
                            Text(
                                text = dest.label,
                                color = p.textPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
    }
}
