package com.fongmi.android.tv.libre

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.fongmi.android.tv.libre.cast.MultiProtocolCastManager
import com.fongmi.android.tv.libre.data.config.AppEndpoints
import com.fongmi.android.tv.libre.data.local.CrashLogStore
import com.fongmi.android.tv.libre.data.local.SettingsStore
import com.fongmi.android.tv.libre.data.model.EpisodeItem
import com.fongmi.android.tv.libre.data.remote.LibreTvApiClient
import com.fongmi.android.tv.libre.data.remote.safeHeader
import com.fongmi.android.tv.libre.domain.ConfigSyncManager
import com.fongmi.android.tv.libre.domain.VodSpeedTester
import com.fongmi.android.tv.libre.download.VideoDownloadManager
import com.fongmi.android.tv.libre.tvbox.TvBoxSpiderManager
import kotlinx.coroutines.flow.first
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

    /** 主窗口失去焦点的单调递增序号：即使用户按返回键提前关掉扫码框后焦点立刻恢复，也能准确识别刚才弹过授权窗 */
    @Volatile
    var windowFocusLostSeq: Long = 0L

    override fun onCreate() {
        super.onCreate()
        CrashLogStore.install(this)
        apiClient = LibreTvApiClient()
        tvBoxSpiderManager = TvBoxSpiderManager(
            context = this,
            baseHttpClient = apiClient.okHttpClient,
            isMainWindowFocused = { isMainWindowFocused },
            windowFocusLostSeq = { windowFocusLostSeq },
        )
        apiClient.tvBoxSpiderManager = tvBoxSpiderManager
        settingsStore = SettingsStore(this)
        configSyncManager = ConfigSyncManager(settingsStore)
        vodSpeedTester = VodSpeedTester(apiClient)
        castManager = MultiProtocolCastManager(this, apiClient.okHttpClient)
        downloadManager = VideoDownloadManager(this, settingsStore, apiClient.okHttpClient).apply {
            // 离线缓存遇 401/403/410 签名过期时，自动按源与集数重新解析最新流地址与请求头并续传
            mediaRefreshResolver = { task ->
                runCatching {
                    val allSources = settingsStore.customVodSourcesFlow.first() + SettingsStore.BUILTIN_DEFAULT_VOD_SOURCES
                    val source = allSources.find { it.key == task.sourceKey }
                        ?: error("未找到对应片源")
                    val cfg = settingsStore.serverConfigFlow.first()
                    if (source.isSpider) {
                        val directEp = task.episodeUrl.takeIf { it.isNotBlank() }?.let {
                            EpisodeItem(url = it, name = task.episodeName, flag = task.episodeFlag)
                        }
                        val directRes = directEp?.let { apiClient.resolveVodEpisodePlay(source, it).getOrNull() }
                        if (directRes != null && directRes.url.startsWith("http", true)) {
                            return@runCatching directRes.url to directRes.headers
                        }
                        if (task.vodId.isNotBlank()) {
                            val detail = apiClient.getVodDetail(task.vodId, source, cfg, false).getOrThrow()
                            val eps = detail.normalizedEpisodes()
                            val ep = eps.getOrNull(task.episodeIndex) ?: eps.firstOrNull() ?: error("未找到分集")
                            val media = apiClient.resolveVodEpisodePlay(source, ep).getOrThrow()
                            return@runCatching media.url to media.headers
                        }
                        error("无法重新解析爬虫播放地址")
                    } else {
                        if (task.vodId.isBlank()) error("缺少影片 ID")
                        val detail = apiClient.getVodDetail(task.vodId, source, cfg, false).getOrThrow()
                        val eps = detail.normalizedEpisodes()
                        val ep = eps.getOrNull(task.episodeIndex) ?: eps.firstOrNull() ?: error("未找到分集")
                        ep.url to emptyMap()
                    }
                }
            }
        }
    }

    override fun newImageLoader(): ImageLoader {
        val imageHttpClient = apiClient.okHttpClient.newBuilder()
            .addInterceptor { chain ->
                val req = chain.request()
                val rawUrlStr = req.url.toString()
                val host = req.url.host.lowercase()
                val isHgAes = req.url.fragment == AppEndpoints.HgRank.IMG_AES_FRAGMENT
                val tvBoxHeaders = TvBoxSpiderManager.lookupImageHeaders(rawUrlStr)
                val builder = req.newBuilder()
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0.0.0 Mobile Safari/537.36")
                if (host.contains("doubanio.com") || host.contains("douban.com")) {
                    builder.header("Referer", AppEndpoints.Douban.REFERER_WEB)
                } else if (host.contains("javbus.com")) {
                    builder.header("Referer", AppEndpoints.JavBus.REFERER)
                } else if (isHgAes) {
                    builder.header("Referer", "${AppEndpoints.HgRank.ORIGINS.first()}/")
                }
                tvBoxHeaders.forEach { (k, v) ->
                    if (v.isNotBlank()) builder.safeHeader(k, v)
                }
                if (tvBoxHeaders.keys.none { it.equals("Cookie", ignoreCase = true) }) {
                    val webCookie = runCatching {
                        android.webkit.CookieManager.getInstance().getCookie(rawUrlStr)
                    }.getOrNull()
                    if (!webCookie.isNullOrBlank()) {
                        builder.safeHeader("Cookie", webCookie)
                    }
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
            .respectCacheHeaders(false)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.20)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(100L * 1024L * 1024L)
                    .build()
            }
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
