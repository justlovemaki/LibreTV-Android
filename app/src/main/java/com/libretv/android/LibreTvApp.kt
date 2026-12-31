package com.libretv.android

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.libretv.android.cast.MultiProtocolCastManager
import com.libretv.android.data.config.AppEndpoints
import com.libretv.android.data.local.SettingsStore
import com.libretv.android.data.remote.LibreTvApiClient
import com.libretv.android.domain.ConfigSyncManager
import com.libretv.android.domain.VodSpeedTester
import com.libretv.android.download.VideoDownloadManager
import com.libretv.android.tvbox.TvBoxSpiderManager

class LibreTvApp : Application(), ImageLoaderFactory {

    lateinit var apiClient: LibreTvApiClient
        private set

    lateinit var settingsStore: SettingsStore
        private set

    lateinit var configSyncManager: ConfigSyncManager
        private set

    lateinit var vodSpeedTester: VodSpeedTester
        private set

    lateinit var castManager: MultiProtocolCastManager
        private set

    lateinit var downloadManager: VideoDownloadManager
        private set

    lateinit var tvBoxSpiderManager: TvBoxSpiderManager
        private set

    /** 主窗口当前是否持有焦点（当 TVBox 爬虫弹出网盘扫码二维码 Dialog 或用户切去夸克/阿里 App 扫码时为 false） */
    @Volatile
    var isMainWindowFocused: Boolean = true

    override fun onCreate() {
        super.onCreate()
        apiClient = LibreTvApiClient()
        tvBoxSpiderManager = TvBoxSpiderManager(
            context = this,
            baseHttpClient = apiClient.okHttpClient,
            isMainWindowFocused = { isMainWindowFocused },
        )
        apiClient.tvBoxSpiderManager = tvBoxSpiderManager
        settingsStore = SettingsStore(this)
        configSyncManager = ConfigSyncManager(settingsStore)
        vodSpeedTester = VodSpeedTester(apiClient)
        castManager = MultiProtocolCastManager(this, apiClient.okHttpClient)
        downloadManager = VideoDownloadManager(this, settingsStore, apiClient.okHttpClient)
    }

    override fun newImageLoader(): ImageLoader {
        val imageHttpClient = apiClient.okHttpClient.newBuilder()
            .addInterceptor { chain ->
                val req = chain.request()
                val host = req.url.host.lowercase()
                val builder = req.newBuilder()
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0.0.0 Mobile Safari/537.36")
                if (host.contains("doubanio.com") || host.contains("douban.com")) {
                    builder.header("Referer", AppEndpoints.Douban.REFERER_WEB)
                }
                chain.proceed(builder.build())
            }
            .build()
        return ImageLoader.Builder(this)
            .okHttpClient(imageHttpClient)
            .crossfade(true)
            .build()
    }
}
