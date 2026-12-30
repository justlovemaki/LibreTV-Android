package com.libretv.android.ui

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext

enum class DeviceFormFactor {
    PHONE_PORTRAIT,
    TABLET_OR_LANDSCAPE,
    TV,
}

enum class MainDestination(val label: String) {
    HOME("推荐"),
    IPTV("直播"),
    VOD("点播"),
    SETTINGS("设置"),
}

@Composable
fun rememberFormFactor(): DeviceFormFactor {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val isTv = remember(context) {
        val uiModeManager = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    }
    return when {
        isTv -> DeviceFormFactor.TV
        configuration.orientation == Configuration.ORIENTATION_LANDSCAPE || configuration.screenWidthDp >= 640 ->
            DeviceFormFactor.TABLET_OR_LANDSCAPE
        else -> DeviceFormFactor.PHONE_PORTRAIT
    }
}
