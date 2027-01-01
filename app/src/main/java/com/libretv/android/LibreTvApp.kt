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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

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
                val isHgAes = req.url.fragment == AppEndpoints.HgRank.IMG_AES_FRAGMENT
                val builder = req.newBuilder()
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0.0.0 Mobile Safari/537.36")
                if (host.contains("doubanio.com") || host.contains("douban.com")) {
                    builder.header("Referer", AppEndpoints.Douban.REFERER_WEB)
                } else if (host.contains("javbus.com")) {
                    builder.header("Referer", AppEndpoints.JavBus.REFERER)
                } else if (isHgAes) {
                    builder.header("Referer", "${AppEndpoints.HgRank.ORIGINS.first()}/")
                }
                val resp = chain.proceed(builder.build())
                if (!isHgAes || !resp.isSuccessful) return@addInterceptor resp

                val rawBytes = resp.body?.bytes() ?: return@addInterceptor resp
                if (rawBytes.isEmpty()) {
                    return@addInterceptor resp.newBuilder()
                        .body(rawBytes.toResponseBody(resp.body?.contentType()))
                        .build()
                }
                val plainMime = detectImageMime(rawBytes)
                if (plainMime != null) {
                    return@addInterceptor resp.newBuilder()
                        .header("Content-Type", plainMime)
                        .body(rawBytes.toResponseBody(plainMime.toMediaType()))
                        .build()
                }
                if (rawBytes.size % 16 == 0) {
                    val decrypted = runCatching {
                        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
                        val keySpec = SecretKeySpec(AppEndpoints.HgRank.IMG_AES_KEY.toByteArray(Charsets.UTF_8), "AES")
                        val ivSpec = IvParameterSpec(AppEndpoints.HgRank.IMG_AES_IV.toByteArray(Charsets.UTF_8))
                        cipher.init(Cipher.DECRYPT_MODE, keySpec, ivSpec)
                        cipher.doFinal(rawBytes)
                    }.getOrNull()
                    val decMime = decrypted?.let { detectImageMime(it) }
                    if (decrypted != null && decMime != null) {
                        return@addInterceptor resp.newBuilder()
                            .header("Content-Type", decMime)
                            .body(decrypted.toResponseBody(decMime.toMediaType()))
                            .build()
                    }
                }
                resp.newBuilder()
                    .body(rawBytes.toResponseBody(resp.body?.contentType()))
                    .build()
            }
            .build()
        return ImageLoader.Builder(this)
            .okHttpClient(imageHttpClient)
            .crossfade(true)
            .build()
    }

    private fun detectImageMime(bytes: ByteArray): String? {
        if (bytes.size < 4) return null
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF
        if (b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF) return "image/jpeg"
        if (b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47) return "image/png"
        if (b0 == 0x47 && b1 == 0x49 && b2 == 0x46 && b3 == 0x38) return "image/gif"
        if (bytes.size >= 12 &&
            b0 == 0x52 && b1 == 0x49 && b2 == 0x46 && b3 == 0x46 &&
            (bytes[8].toInt() and 0xFF) == 0x57 &&
            (bytes[9].toInt() and 0xFF) == 0x45 &&
            (bytes[10].toInt() and 0xFF) == 0x42 &&
            (bytes[11].toInt() and 0xFF) == 0x50
        ) {
            return "image/webp"
        }
        return null
    }
}
