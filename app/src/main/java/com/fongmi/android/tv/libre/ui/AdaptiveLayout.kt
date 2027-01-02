package com.fongmi.android.tv.libre.ui

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext

enum class DeviceFormFactor {
    PHONE_PORTRAIT,
    PHONE_LANDSCAPE,
    TABLET_LANDSCAPE,
    TV,
}

@Immutable
data class AdaptiveMetrics(
    val formFactor: DeviceFormFactor,
    val screenWidthDp: Int,
    val screenHeightDp: Int,
) {
    val isTv: Boolean get() = formFactor == DeviceFormFactor.TV
    val isPortrait: Boolean get() = formFactor == DeviceFormFactor.PHONE_PORTRAIT
    val isLandscapeOrWide: Boolean get() = formFactor != DeviceFormFactor.PHONE_PORTRAIT
    val isCompactHeight: Boolean get() = screenHeightDp < 500
}

enum class MainDestination(val label: String) {
    HOME("发现"),
    VOD("点播"),
    IPTV("直播"),
    SETTINGS("设置"),
}

@Composable
fun rememberAdaptiveMetrics(forceTvMode: Boolean = false): AdaptiveMetrics {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val detectedTv = remember(context) {
        val uiModeManager = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        val isTvUiMode = uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        val pm = context.packageManager
        val hasLeanback = pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        val noTouchscreen = !pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
        isTvUiMode || hasLeanback || noTouchscreen
    }
    val w = configuration.screenWidthDp
    val h = configuration.screenHeightDp
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE || w > h
    val isTv = detectedTv || (forceTvMode && isLandscape)
    val formFactor = when {
        isTv -> DeviceFormFactor.TV
        isLandscape && h < 520 -> DeviceFormFactor.PHONE_LANDSCAPE
        isLandscape || w >= 680 -> DeviceFormFactor.TABLET_LANDSCAPE
        else -> DeviceFormFactor.PHONE_PORTRAIT
    }
    return AdaptiveMetrics(
        formFactor = formFactor,
        screenWidthDp = w,
        screenHeightDp = h,
    )
}
