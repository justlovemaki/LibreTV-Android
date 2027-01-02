package com.fongmi.android.tv.libre.server

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import com.fongmi.android.tv.libre.BuildConfig
import com.fongmi.android.tv.libre.data.local.CrashLogStore
import com.fongmi.android.tv.libre.data.local.SettingsStore
import com.fongmi.android.tv.libre.data.model.AdultRecommendPolicy
import com.fongmi.android.tv.libre.data.model.LiveSourceConfig
import com.fongmi.android.tv.libre.data.model.SourceConfig
import com.fongmi.android.tv.libre.data.model.VodFavoriteItem
import com.fongmi.android.tv.libre.data.remote.LibreTvApiClient
import com.fongmi.android.tv.libre.domain.ConfigSyncManager
import com.fongmi.android.tv.libre.domain.VodAggregator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

data class WebPushActivityLog(
    val time: String,
    val message: String,
)

data class WebPushState(
    val running: Boolean = false,
    val port: Int = 0,
    val lanIps: List<String> = emptyList(),
    val primaryUrl: String = "",
    val qrUrl: String = "",
    val pin: String = "",
    val requirePin: Boolean = true,
    val error: String? = null,
    val recentLogs: List<WebPushActivityLog> = emptyList(),
)

/**
 * 网页推送配置控制器（Facade / Controller）：
 * - 统一管理局域网 HTTP 服务生命周期、随机 4 位访问码保护与实时推送日志；
 * - 暴露完整读写 API，支持在网页端编辑 App 所有设置项、源列表、订阅、文件上传与直链推送。
 */
class LanConfigController(
    private val context: Context,
    private val store: SettingsStore,
    private val configSync: ConfigSyncManager,
    private val apiClient: LibreTvApiClient,
    private val hooks: Hooks,
) {
    interface Hooks {
        fun getRecommendSource(): String
        fun getAllVodSources(): List<SourceConfig>
        fun getAllLiveSources(): List<LiveSourceConfig>
        fun onRecommendSourceUpdated(newSource: String)
        fun onLocalM3uImported(source: LiveSourceConfig, rawContent: String)
        fun onPushDirectPlay(url: String, title: String)
        fun onPushSearch(keyword: String)
        fun onPushFavoritePlay(fav: VodFavoriteItem)
        suspend fun invalidateSpiderCache()
        fun showToast(message: String)
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    private val htmlAsset: String by lazy {
        runCatching {
            context.assets.open("web_config.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrElse {
            "<html><body><h2>web_config.html missing</h2></body></html>"
        }
    }

    private val _state = MutableStateFlow(WebPushState(pin = generatePin()))
    val state: StateFlow<WebPushState> = _state.asStateFlow()

    private val server = LanConfigHttpServer { req -> routeRequest(req) }
    private var nsdRegistrationListener: NsdManager.RegistrationListener? = null

    private fun generatePin(): String = Random.nextInt(1000, 10000).toString()

    private fun registerMdnsService(port: Int) {
        unregisterMdnsService()
        runCatching {
            val nsdMgr = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
            val info = NsdServiceInfo().apply {
                serviceName = "LibreTV-${Build.MODEL}".take(32)
                serviceType = "_libretv._tcp."
                setPort(port)
            }
            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo?) = Unit
                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) = Unit
                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo?) = Unit
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) = Unit
            }
            nsdMgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
            nsdRegistrationListener = listener
        }
    }

    private fun unregisterMdnsService() {
        val listener = nsdRegistrationListener ?: return
        nsdRegistrationListener = null
        runCatching {
            val nsdMgr = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
            nsdMgr?.unregisterService(listener)
        }
    }

    fun startServer() {
        runCatching {
            val port = server.start()
            registerMdnsService(port)
            val ips = LanConfigHttpServer.detectLanIpv4Addresses()
            val mainIp = ips.firstOrNull() ?: "127.0.0.1"
            val baseUrl = "http://$mainIp:$port"
            val st = _state.value
            val pin = st.pin.ifBlank { generatePin() }
            val qr = if (st.requirePin) "$baseUrl/?pin=$pin" else "$baseUrl/"
            _state.update {
                it.copy(
                    running = true,
                    port = port,
                    lanIps = ips,
                    primaryUrl = baseUrl,
                    qrUrl = qr,
                    pin = pin,
                    error = if (ips.isEmpty()) "未检测到局域网 Wi-Fi/以太网 IP，请先连接同一路由器网络" else null,
                )
            }
            hooks.showToast("网页配置服务已开启：$baseUrl")
        }.onFailure { err ->
            _state.update { it.copy(running = false, error = err.message ?: "启动失败") }
            hooks.showToast("开启网页配置服务失败：${err.message}")
        }
    }

    fun stopServer() {
        unregisterMdnsService()
        server.stop()
        _state.update {
            it.copy(
                running = false,
                port = 0,
                primaryUrl = "",
                qrUrl = "",
                error = null,
            )
        }
    }

    fun toggleServer(enable: Boolean) {
        if (enable) startServer() else stopServer()
    }

    fun refreshNetworkAndPin(regeneratePin: Boolean = false) {
        val st = _state.value
        val newPin = if (regeneratePin) generatePin() else st.pin.ifBlank { generatePin() }
        val ips = LanConfigHttpServer.detectLanIpv4Addresses()
        val mainIp = ips.firstOrNull() ?: "127.0.0.1"
        val baseUrl = if (st.running && st.port > 0) "http://$mainIp:${st.port}" else ""
        val qr = if (baseUrl.isNotBlank()) {
            if (st.requirePin) "$baseUrl/?pin=$newPin" else "$baseUrl/"
        } else ""
        _state.update {
            it.copy(
                lanIps = ips,
                primaryUrl = baseUrl,
                qrUrl = qr,
                pin = newPin,
                error = if (st.running && ips.isEmpty()) "未检测到局域网 Wi-Fi/以太网 IP" else null,
            )
        }
    }

    fun setRequirePin(require: Boolean) {
        _state.update { st ->
            val qr = if (st.running && st.primaryUrl.isNotBlank()) {
                if (require) "${st.primaryUrl}/?pin=${st.pin}" else "${st.primaryUrl}/"
            } else ""
            st.copy(requirePin = require, qrUrl = qr)
        }
    }

    private fun recordActivity(message: String, toast: Boolean = true) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        _state.update { st ->
            st.copy(recentLogs = (listOf(WebPushActivityLog(time, message)) + st.recentLogs).take(12))
        }
        if (toast) hooks.showToast("网页推送：$message")
    }

    private fun checkAuth(req: LanHttpRequest): Boolean {
        val st = _state.value
        if (!st.requirePin) return true
        val provided = req.headers["x-config-pin"]?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: req.queryParams["pin"]?.trim().orEmpty()
        return provided == st.pin
    }

    private suspend fun routeRequest(req: LanHttpRequest): LanHttpResponse {
        // 根路径静态控制台页面无需鉴权（页面内提供 PIN 输入或自动读取 ?pin=）
        if (req.method == "GET" && (req.path == "/" || req.path == "/index.html")) {
            return LanHttpResponse.html(htmlAsset)
        }

        // 轻量状态探测（仅暴露是否需要 PIN 与设备名，不泄露配置数据）
        if (req.method == "GET" && req.path == "/api/ping") {
            val payload = buildJsonObject {
                put("ok", true)
                put("requirePin", _state.value.requirePin)
                put("device", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
                put("appVersion", BuildConfig.VERSION_NAME)
            }
            return LanHttpResponse.json(payload.toString())
        }

        // 其余 /api/* 接口全部校验 PIN
        if (!checkAuth(req)) {
            return LanHttpResponse.json(
                """{"ok":false,"code":"UNAUTHORIZED","error":"访问码错误或未输入，请查看 App 页面上的 4 位访问码"}""",
                statusCode = 401,
                statusText = "Unauthorized",
            )
        }

        return when {
            req.method == "GET" && req.path == "/api/config" -> handleGetConfig()
            req.method == "GET" && req.path == "/api/export" -> handleExportConfig()
            req.method == "POST" && req.path == "/api/prefs" -> handleUpdatePrefs(req.body)
            req.method == "POST" && req.path == "/api/vod/save" -> handleSaveVodSources(req.body)
            req.method == "POST" && req.path == "/api/vod/append" -> handleAppendVodSources(req.body)
            req.method == "POST" && req.path == "/api/live/save" -> handleSaveLiveSources(req.body)
            req.method == "POST" && req.path == "/api/live/append" -> handleAppendLiveSource(req.body)
            req.method == "POST" && req.path == "/api/import/subscription" -> handleImportSubscription(req.body)
            req.method == "POST" && req.path == "/api/subscriptions/refresh" -> handleRefreshSubscription(req.body)
            req.method == "POST" && req.path == "/api/subscriptions/update" -> handleUpdateSubscription(req.body)
            req.method == "POST" && req.path == "/api/subscriptions/remove" -> handleRemoveSubscription(req.body)
            req.method == "POST" && req.path == "/api/import/raw" -> handleImportRaw(req.body)
            req.method == "POST" && req.path == "/api/history/remove" -> handleRemoveHistory(req.body)
            req.method == "POST" && req.path == "/api/history/clear" -> handleClearHistory()
            req.method == "POST" && req.path == "/api/favorites/remove" -> handleRemoveFavorite(req.body)
            req.method == "POST" && req.path == "/api/favorites/clear" -> handleClearFavorites()
            req.method == "POST" && req.path == "/api/vod-favorites/pin" -> handleTogglePinVodFavorite(req.body)
            req.method == "POST" && req.path == "/api/vod-favorites/remove" -> handleRemoveVodFavorite(req.body)
            req.method == "POST" && req.path == "/api/vod-favorites/clear" -> handleClearVodFavorites()
            req.method == "POST" && req.path == "/api/vod-favorites/play" -> handlePlayVodFavorite(req.body)
            req.method == "POST" && req.path == "/api/push/play" -> handlePushPlayOrSearch(req.body)
            req.method == "GET" && req.path == "/api/crash-logs" -> handleListCrashLogs()
            req.method == "GET" && req.path == "/api/crash-logs/view" -> handleViewCrashLog(req.queryParams["name"].orEmpty())
            req.method == "GET" && req.path == "/api/crash-logs/download" -> handleDownloadCrashLog(req.queryParams["name"])
            req.method == "POST" && req.path == "/api/crash-logs/clear" -> handleClearCrashLogs()
            else -> LanHttpResponse.json("""{"ok":false,"error":"接口不存在: ${req.path}"}""", 404, "Not Found")
        }
    }

    private suspend fun handleGetConfig(): LanHttpResponse {
        val cfg = store.serverConfigFlow.first()
        val disabled = store.disabledVodKeysFlow.first()
        val allVod = hooks.getAllVodSources()
        val allLive = hooks.getAllLiveSources()
        val favs = store.favoriteChannelsFlow.first()
        val vodFavs = store.vodFavoritesFlow.first()
            .distinctBy { it.identityKey() }
            .sortedWith(
                compareByDescending<VodFavoriteItem> { it.hasUpdate }
                    .thenByDescending { it.pinned }
                    .thenByDescending { maxOf(it.updatedAt, it.addedAt) }
            )
        val history = store.watchHistoryFlow.first()
            .sortedByDescending { it.updatedAt }
            .distinctBy { "${it.sourceKey}::${it.vodId}" }
        val savedSubs = store.savedSubscriptionsFlow.first()

        val hasAdultVodSource = AdultRecommendPolicy.hasEnabledAdultVodSource(allVod, disabled)
        val safeRecommendSource = AdultRecommendPolicy.sanitizeRecommendSource(
            rawSource = hooks.getRecommendSource(),
            filterAdult = cfg.filterAdult,
            hasAdultVodSource = hasAdultVodSource,
        )

        val root = buildJsonObject {
            put("ok", true)
            put("device", buildJsonObject {
                put("model", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
                put("androidVersion", "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                put("appVersion", BuildConfig.VERSION_NAME)
            })
            put("serverConfig", buildJsonObject {
                put("fallbackProxyUrl", cfg.fallbackProxyUrl)
                put("filterAdult", cfg.filterAdult)
                put("hasAdultVodSource", hasAdultVodSource)
                put("enableMultiThreadBuffer", cfg.enableMultiThreadBuffer)
                put("customEpgUrl", cfg.customEpgUrl)
                put("darkTheme", cfg.darkTheme)
                put("recommendSource", safeRecommendSource)
            })
            put("vodSources", buildJsonArray {
                allVod.forEach { s ->
                    add(buildJsonObject {
                        put("key", s.key)
                        put("name", s.name)
                        put("url", s.url)
                        put("detail", s.detail.orEmpty())
                        put("isAdult", s.isAdult)
                        put("origin", s.origin)
                        put("enabled", !disabled.contains(s.key))
                    })
                }
            })
            put("liveSources", buildJsonArray {
                allLive.forEach { s ->
                    add(buildJsonObject {
                        put("key", s.key)
                        put("name", s.name)
                        put("url", s.url)
                        put("epg", s.epg.orEmpty())
                        put("origin", s.origin)
                        put("isLocalM3u", s.url.startsWith(SettingsStore.LOCAL_M3U_SCHEME))
                    })
                }
            })
            put("favoriteChannels", buildJsonArray {
                favs.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
            })
            put("vodFavorites", buildJsonArray {
                vodFavs.forEach { f ->
                    add(buildJsonObject {
                        put("title", f.title)
                        put("sourceKey", f.sourceKey)
                        put("sourceName", f.sourceName)
                        put("vodId", f.vodId)
                        put("remarks", f.remarks.orEmpty())
                        put("knownEpisodeCount", f.knownEpisodeCount)
                        put("latestEpisodeName", f.latestEpisodeName.orEmpty())
                        put("lastWatchedEpisodeIndex", f.lastWatchedEpisodeIndex)
                        put("hasUpdate", f.hasUpdate)
                        put("newEpisodeCount", f.newEpisodeCount)
                        put("pinned", f.pinned)
                        put("addedAt", f.addedAt)
                        put("updatedAt", f.updatedAt)
                    })
                }
            })
            put("watchHistory", buildJsonArray {
                history.forEach { h ->
                    add(buildJsonObject {
                        put("title", h.title)
                        put("sourceKey", h.sourceKey)
                        put("sourceName", h.sourceName)
                        put("vodId", h.vodId)
                        put("episodeName", h.episodeName)
                        put("positionMs", h.positionMs)
                        put("updatedAt", h.updatedAt)
                    })
                }
            })
            put("subscriptions", buildJsonArray {
                savedSubs.forEach { sub ->
                    add(buildJsonObject {
                        put("id", sub.id)
                        put("name", sub.name)
                        put("url", sub.url)
                        put("vodCount", sub.vodCount)
                        put("liveCount", sub.liveCount)
                        put("createdAt", sub.createdAt)
                        put("lastSyncedAt", sub.lastSyncedAt)
                        put("lastError", sub.lastError.orEmpty())
                    })
                }
            })
            put("crashLogs", buildJsonArray {
                CrashLogStore.listLogs().forEach { entry ->
                    add(buildJsonObject {
                        put("name", entry.fileName)
                        put("time", entry.timeText)
                        put("summary", entry.summary)
                        put("intercepted", entry.intercepted)
                        put("size", entry.sizeBytes)
                    })
                }
            })
        }
        return LanHttpResponse.json(root.toString())
    }

    private fun handleListCrashLogs(): LanHttpResponse {
        val payload = buildJsonObject {
            put("ok", true)
            put("logs", buildJsonArray {
                CrashLogStore.listLogs().forEach { entry ->
                    add(buildJsonObject {
                        put("name", entry.fileName)
                        put("time", entry.timeText)
                        put("summary", entry.summary)
                        put("intercepted", entry.intercepted)
                        put("size", entry.sizeBytes)
                    })
                }
            })
        }
        return LanHttpResponse.json(payload.toString())
    }

    private fun handleViewCrashLog(name: String): LanHttpResponse {
        val content = CrashLogStore.readLog(name.trim())
            ?: return LanHttpResponse.json("""{"ok":false,"error":"日志不存在"}""", 404, "Not Found")
        val payload = buildJsonObject {
            put("ok", true)
            put("name", name.trim())
            put("content", content)
        }
        return LanHttpResponse.json(payload.toString())
    }

    private fun handleDownloadCrashLog(name: String?): LanHttpResponse {
        val trimmed = name?.trim().orEmpty()
        if (trimmed.isNotEmpty()) {
            val content = CrashLogStore.readLog(trimmed)
                ?: return LanHttpResponse.json("""{"ok":false,"error":"日志不存在"}""", 404, "Not Found")
            recordActivity("已下载崩溃日志 $trimmed", toast = false)
            return LanHttpResponse.downloadText(content, trimmed)
        }
        val combined = CrashLogStore.exportAllText()
        recordActivity("已导出全部崩溃日志", toast = false)
        return LanHttpResponse.downloadText(combined, "libretv-crash-logs.txt")
    }

    private fun handleClearCrashLogs(): LanHttpResponse {
        val removed = CrashLogStore.clearAll()
        recordActivity("已清空本地崩溃日志（$removed 条）", toast = false)
        return okJson("已清空 $removed 条崩溃日志")
    }

    private suspend fun handleExportConfig(): LanHttpResponse {
        val cfg = store.serverConfigFlow.first()
        val exported = configSync.exportSettingsJson(
            serverConfig = cfg,
            recommendSource = hooks.getRecommendSource(),
            allVodSources = hooks.getAllVodSources(),
            disabledVodKeys = store.disabledVodKeysFlow.first(),
            allLiveSources = hooks.getAllLiveSources(),
            favoriteChannels = store.favoriteChannelsFlow.first(),
            watchHistory = store.watchHistoryFlow.first(),
            vodFavorites = store.vodFavoritesFlow.first(),
            savedSubscriptions = store.savedSubscriptionsFlow.first(),
            vodSourceOrder = store.vodSourceOrderFlow.first(),
            vodSkipIntros = store.vodSkipIntrosFlow.first(),
            vodSkipOutros = store.vodSkipOutrosFlow.first(),
            vodOrderPrefs = store.vodOrderPrefsFlow.first(),
            searchHistory = store.searchHistoryFlow.first(),
            lastLivePlayback = store.lastLivePlaybackFlow.first(),
        )
        recordActivity("已导出全量配置备份 JSON 到浏览器", toast = false)
        return LanHttpResponse.downloadJson(exported, "libretv-settings.json")
    }

    private suspend fun handleUpdatePrefs(body: String): LanHttpResponse {
        val obj = parseObject(body) ?: return badRequest("无效 JSON 请求")
        val cur = store.serverConfigFlow.first()
        val nextFilterAdult = obj.bool("filterAdult") ?: cur.filterAdult
        val rawRec = obj.str("recommendSource")?.takeIf { it in setOf("hot-list", "douban", "bangumi", "hongguo", "hg-rank", "javranking", "javbus") }
            ?: cur.recommendSource
        val disabled = store.disabledVodKeysFlow.first()
        val hasAdultVodSource = AdultRecommendPolicy.hasEnabledAdultVodSource(hooks.getAllVodSources(), disabled)
        val nextRec = AdultRecommendPolicy.sanitizeRecommendSource(
            rawSource = rawRec,
            filterAdult = nextFilterAdult,
            hasAdultVodSource = hasAdultVodSource,
        )
        val updated = cur.copy(
            darkTheme = obj.bool("darkTheme") ?: cur.darkTheme,
            filterAdult = nextFilterAdult,
            enableMultiThreadBuffer = obj.bool("enableMultiThreadBuffer") ?: cur.enableMultiThreadBuffer,
            fallbackProxyUrl = obj.str("fallbackProxyUrl")?.trim() ?: cur.fallbackProxyUrl,
            customEpgUrl = obj.str("customEpgUrl")?.trim() ?: cur.customEpgUrl,
            recommendSource = nextRec,
        )
        store.saveServerConfig(updated)
        if (nextRec != hooks.getRecommendSource()) {
            hooks.onRecommendSourceUpdated(nextRec)
        }
        recordActivity("已更新外观与播放偏好")
        return okJson("偏好设置已推送并实时生效")
    }

    private suspend fun handleSaveVodSources(body: String): LanHttpResponse {
        val obj = parseObject(body) ?: return badRequest("无效 JSON 请求")
        val arr = obj["sources"]?.jsonArray ?: return badRequest("缺少 sources 数组")
        val prevCustom = store.customVodSourcesFlow.first()
        val prevByKey = prevCustom.associateBy { it.key }
        val prevByNormUrl = prevCustom.associateBy { SettingsStore.normalizeVodUrl(it.url) }
        val customList = mutableListOf<SourceConfig>()
        val disabled = store.disabledVodKeysFlow.first().toMutableSet()
        val seenUrls = LinkedHashSet<String>()

        arr.forEachIndexed { idx, el ->
            val o = el.jsonObject
            val url = o.str("url")?.trim().orEmpty()
            val origin = o.str("origin")?.trim().orEmpty().ifBlank { "custom" }
            val key = o.str("key")?.trim().orEmpty().ifBlank { "web_vod_${System.currentTimeMillis()}_$idx" }
            val enabled = o.bool("enabled") ?: true
            if (enabled) disabled.remove(key) else disabled.add(key)

            val prev = prevByKey[key] ?: prevByNormUrl[SettingsStore.normalizeVodUrl(url)]
            val isValidUrl = url.startsWith("http", ignoreCase = true) ||
                url.startsWith("tvbox://", ignoreCase = true) ||
                url.startsWith("tvbox-py://", ignoreCase = true) ||
                url.startsWith("tvbox-js://", ignoreCase = true)
            // 服务端下发源只同步启用/禁用状态，本地自定义/订阅源完整保存（保留 TVBox 爬虫字段与已编辑标记）
            if (origin != "server" && origin != "default" && isValidUrl && seenUrls.add(SettingsStore.normalizeVodUrl(url))) {
                val nextName = o.str("name")?.trim().orEmpty().ifBlank { url }
                val nextDetail = o.str("detail")?.trim()?.takeIf { it.isNotEmpty() }
                val nextAdult = o.bool("isAdult") ?: false
                val editedNow = prev != null && (
                    prev.name != nextName ||
                        SettingsStore.normalizeVodUrl(prev.url) != SettingsStore.normalizeVodUrl(url) ||
                        prev.detail != nextDetail ||
                        prev.isAdult != nextAdult
                    )
                customList.add(
                    if (prev != null) {
                        prev.copy(
                            key = key,
                            name = nextName,
                            url = url,
                            detail = nextDetail,
                            isAdult = nextAdult,
                            userEdited = prev.userEdited || editedNow,
                        )
                    } else {
                        SourceConfig(
                            key = key,
                            name = nextName,
                            url = url,
                            detail = nextDetail,
                            isAdult = nextAdult,
                            origin = if (origin == "subscription") "subscription" else "custom",
                        )
                    }
                )
            }
        }
        val keptVodNorms = customList.map { SettingsStore.normalizeVodUrl(it.url) }.toSet()
        val deletedVodUrls = prevCustom.map { SettingsStore.normalizeVodUrl(it.url) }.filterNot { it in keptVodNorms }
        store.saveCustomVodSources(customList)
        store.saveDisabledVodKeys(disabled)
        if (deletedVodUrls.isNotEmpty()) {
            configSync.markSourcesIgnoredInSubscriptions(deletedVodUrls = deletedVodUrls)
        }
        recordActivity("已更新点播源（${customList.size} 个本地源）")
        return okJson("点播源列表已保存并同步到 App")
    }

    private suspend fun handleSaveLiveSources(body: String): LanHttpResponse {
        val obj = parseObject(body) ?: return badRequest("无效 JSON 请求")
        val arr = obj["sources"]?.jsonArray ?: return badRequest("缺少 sources 数组")
        val prevCustom = store.customLiveSourcesFlow.first()
        val prevByKey = prevCustom.associateBy { it.key }
        val prevByUrl = prevCustom.associateBy { it.url.trim() }
        val nextCustom = mutableListOf<LiveSourceConfig>()
        val seenUrls = LinkedHashSet<String>()

        arr.forEachIndexed { idx, el ->
            val o = el.jsonObject
            val url = o.str("url")?.trim().orEmpty()
            val origin = o.str("origin")?.trim().orEmpty().ifBlank { "custom" }
            if (origin == "server" || origin == "default") return@forEachIndexed
            val isLocal = url.startsWith(SettingsStore.LOCAL_M3U_SCHEME)
            if (!isLocal && !url.startsWith("http", ignoreCase = true)) return@forEachIndexed
            if (!seenUrls.add(url)) return@forEachIndexed

            val key = o.str("key")?.trim().orEmpty().ifBlank { "web_live_${System.currentTimeMillis()}_$idx" }
            val nextName = o.str("name")?.trim().orEmpty().ifBlank { url }
            val nextEpg = o.str("epg")?.trim()?.takeIf { it.isNotEmpty() }
            val prev = prevByKey[key] ?: prevByUrl[url]
            val editedNow = prev != null && (
                prev.name != nextName ||
                    prev.url.trim() != url ||
                    prev.epg != nextEpg
                )
            nextCustom.add(
                LiveSourceConfig(
                    key = key,
                    name = nextName,
                    url = url,
                    epg = nextEpg,
                    origin = if (origin == "subscription") "subscription" else "custom",
                    userEdited = (prev?.userEdited == true) || editedNow,
                )
            )
        }

        // 清理被删除的本地 M3U 持久化文件，并登记已删除的订阅直播源防止刷新拉回
        val keptUrls = nextCustom.map { it.url.trim() }.toSet()
        val deletedLiveUrls = mutableListOf<String>()
        prevCustom.forEach { old ->
            val trimmed = old.url.trim()
            if (!keptUrls.contains(trimmed)) {
                if (old.url.startsWith(SettingsStore.LOCAL_M3U_SCHEME)) {
                    store.deleteLocalM3uFile(old.url)
                } else {
                    deletedLiveUrls.add(trimmed)
                }
            }
        }
        store.saveCustomLiveSources(nextCustom)
        if (deletedLiveUrls.isNotEmpty()) {
            configSync.markSourcesIgnoredInSubscriptions(deletedLiveUrls = deletedLiveUrls)
        }
        recordActivity("已更新直播源（${nextCustom.size} 个自定义源）")
        return okJson("直播源列表已保存并同步到 App")
    }

    /** 仅向 App 追加新的点播源（去重），绝不覆盖或改动已有片源 */
    private suspend fun handleAppendVodSources(body: String): LanHttpResponse {
        val obj = parseObject(body) ?: return badRequest("无效 JSON 请求")
        val arr = obj["sources"]?.jsonArray ?: return badRequest("缺少 sources 数组")
        val cur = store.customVodSourcesFlow.first().toMutableList()
        val existingNorms = cur.map { SettingsStore.normalizeVodUrl(it.url) }.toMutableSet()
        val now = System.currentTimeMillis()
        var added = 0
        var skipped = 0

        arr.forEachIndexed { idx, el ->
            val o = el.jsonObject
            val url = o.str("url")?.trim().orEmpty()
            if (!url.startsWith("http", ignoreCase = true)) return@forEachIndexed
            val norm = SettingsStore.normalizeVodUrl(url)
            if (!existingNorms.add(norm)) {
                skipped++
                return@forEachIndexed
            }
            val name = o.str("name")?.trim().orEmpty().ifBlank { url }
            cur.add(
                0,
                SourceConfig(
                    key = "web_vod_${now}_$idx",
                    name = name,
                    url = url,
                    isAdult = o.bool("isAdult") ?: false,
                    origin = "custom",
                ),
            )
            added++
        }
        if (added == 0) {
            return badRequest(if (skipped > 0) "提交的点播源均已存在" else "请输入有效的 http(s) 点播源地址")
        }
        store.saveCustomVodSources(cur)
        val msg = "已新增 $added 个点播源" + if (skipped > 0) "（跳过 $skipped 个重复）" else ""
        recordActivity(msg)
        return okJson(msg)
    }

    /** 仅向 App 追加单个直播源（去重），绝不覆盖已有直播源 */
    private suspend fun handleAppendLiveSource(body: String): LanHttpResponse {
        val obj = parseObject(body) ?: return badRequest("无效 JSON 请求")
        val url = obj.str("url")?.trim().orEmpty()
        if (!url.startsWith("http", ignoreCase = true)) return badRequest("请输入有效的 http(s) M3U 直播源地址")
        val name = obj.str("name")?.trim().orEmpty().ifBlank { url }
        val epg = obj.str("epg")?.trim()?.takeIf { it.isNotEmpty() }
        val cur = store.customLiveSourcesFlow.first().toMutableList()
        if (cur.any { it.url.trim() == url }) {
            return badRequest("该直播源已存在")
        }
        cur.add(
            0,
            LiveSourceConfig(
                key = "web_live_${System.currentTimeMillis()}",
                name = name,
                url = url,
                epg = epg,
                origin = "custom",
            ),
        )
        store.saveCustomLiveSources(cur)
        val msg = "已新增直播源：$name"
        recordActivity(msg)
        return okJson(msg)
    }

    private suspend fun handleImportSubscription(body: String): LanHttpResponse {
        val obj = parseObject(body) ?: return badRequest("无效 JSON 请求")
        val url = obj.str("url")?.trim().orEmpty()
        val customName = obj.str("name")?.trim()?.takeIf { it.isNotEmpty() }
        if (!url.startsWith("http", ignoreCase = true)) return badRequest("请输入有效的 http(s) 订阅链接")
        val cfg = store.serverConfigFlow.first()
        hooks.invalidateSpiderCache()
        val res = apiClient.importSubscription(url, cfg, false)
        return res.fold(
            onSuccess = { bundle ->
                val summary = configSync.syncSubscription(
                    subUrl = url,
                    bundle = bundle,
                    currentServerConfig = cfg,
                    customName = customName,
                )
                val msg = summary.toUserMessage()
                recordActivity(msg)
                okJson(msg)
            },
            onFailure = { err -> badRequest("订阅导入失败：${err.message}") },
        )
    }

    private suspend fun handleRefreshSubscription(body: String): LanHttpResponse {
        val obj = parseObject(body) ?: return badRequest("无效 JSON 请求")
        val refreshAll = obj.bool("all") == true
        val id = obj.str("id")?.trim().orEmpty()
        val cfg = store.serverConfigFlow.first()
        val subs = store.savedSubscriptionsFlow.first()
        if (subs.isEmpty()) return badRequest("暂无已保存的订阅")

        hooks.invalidateSpiderCache()
        if (refreshAll) {
            var okCount = 0
            var failCount = 0
            for (sub in subs) {
                val res = apiClient.importSubscription(sub.url, cfg, false)
                res.onSuccess { bundle ->
                    configSync.syncSubscription(
                        subUrl = sub.url,
                        bundle = bundle,
                        currentServerConfig = cfg,
                        existingId = sub.id,
                        customName = sub.name,
                    )
                    okCount++
                }.onFailure { err ->
                    failCount++
                    configSync.markSubscriptionError(sub.id, err.message ?: "刷新失败")
                }
            }
            val msg = "全部订阅刷新完成：成功 $okCount 个" + if (failCount > 0) "，失败 $failCount 个" else ""
            recordActivity(msg)
            return okJson(msg)
        }

        val target = subs.find { it.id == id } ?: return badRequest("未找到该订阅记录")
        val res = apiClient.importSubscription(target.url, cfg, false)
        return res.fold(
            onSuccess = { bundle ->
                val summary = configSync.syncSubscription(
                    subUrl = target.url,
                    bundle = bundle,
                    currentServerConfig = cfg,
                    existingId = target.id,
                    customName = target.name,
                )
                val msg = summary.toUserMessage()
                recordActivity(msg)
                okJson(msg)
            },
            onFailure = { err ->
                configSync.markSubscriptionError(target.id, err.message ?: "刷新失败")
                badRequest("刷新「${target.name}」失败：${err.message}")
            },
        )
    }

    private suspend fun handleUpdateSubscription(body: String): LanHttpResponse {
        val obj = parseObject(body) ?: return badRequest("无效 JSON 请求")
        val id = obj.str("id")?.trim().orEmpty()
        val name = obj.str("name")?.trim().orEmpty()
        val url = obj.str("url")?.trim().orEmpty()
        if (id.isBlank()) return badRequest("缺少订阅 ID")
        return runCatching {
            configSync.updateSubscriptionMeta(id, name, url)
        }.fold(
            onSuccess = { (updated, _) ->
                val msg = "已更新订阅「${updated.name}」"
                recordActivity(msg)
                okJson(msg)
            },
            onFailure = { err -> badRequest(err.message ?: "更新订阅失败") },
        )
    }

    private suspend fun handleRemoveSubscription(body: String): LanHttpResponse {
        val obj = parseObject(body) ?: return badRequest("无效 JSON 请求")
        val id = obj.str("id")?.trim().orEmpty()
        val deleteOwned = obj.bool("deleteOwnedSources") ?: true
        if (id.isBlank()) return badRequest("缺少订阅 ID")
        val target = store.savedSubscriptionsFlow.first().find { it.id == id }
            ?: return badRequest("未找到该订阅记录")
        val (removedVod, removedLive) = configSync.removeSubscription(id, deleteOwned)
        val msg = buildString {
            append("已删除订阅「${target.name}」")
            if (deleteOwned && (removedVod > 0 || removedLive > 0)) {
                append("（清理 $removedVod 点播 / $removedLive 直播）")
            }
        }
        recordActivity(msg)
        return okJson(msg)
    }

    private suspend fun handleImportRaw(body: String): LanHttpResponse {
        val obj = parseObject(body) ?: return badRequest("无效 JSON 请求")
        val content = obj.str("content")?.trim().orEmpty()
        val fileName = obj.str("fileName")?.trim()?.takeIf { it.isNotEmpty() }
        if (content.isBlank()) return badRequest("推送内容为空")

        if (content.startsWith("#EXTM3U", ignoreCase = true) || content.contains("#EXTINF:", ignoreCase = true)) {
            val res = configSync.importLocalM3u(content, fileName)
            return res.fold(
                onSuccess = { imported ->
                    hooks.onLocalM3uImported(imported.source, content)
                    val msg = "已推送本地 M3U「${imported.source.name}」（${imported.playlist.channels.size} 个频道）"
                    recordActivity(msg)
                    okJson(msg)
                },
                onFailure = { err -> badRequest("M3U 解析失败：${err.message}") },
            )
        }

        val parsed = configSync.parseConfigJson(content)
        return parsed.fold(
            onSuccess = { bundle ->
                val cfg = store.serverConfigFlow.first()
                val summary = configSync.mergeBundle(bundle, cfg, defaultOrigin = "custom")
                val msg = summary.toUserMessage()
                recordActivity(msg)
                okJson(msg)
            },
            onFailure = { err -> badRequest("配置 JSON 解析失败：${err.message}") },
        )
    }

    private suspend fun handleRemoveHistory(body: String): LanHttpResponse {
        val obj = parseObject(body) ?: return badRequest("无效 JSON 请求")
        val sourceKey = obj.str("sourceKey").orEmpty()
        val vodId = obj.str("vodId").orEmpty()
        val title = obj.str("title").orEmpty()
        val norm = title.takeIf { it.isNotBlank() }?.let { VodAggregator.normalizeTitle(it) }
        val remaining = store.watchHistoryFlow.first().filterNot {
            it.sourceKey == sourceKey && it.vodId == vodId
        }
        store.saveWatchHistory(remaining)
        recordActivity("已移除观看历史：$title", toast = false)
        return okJson("已删除该条观看历史")
    }

    private suspend fun handleClearHistory(): LanHttpResponse {
        store.saveWatchHistory(emptyList())
        recordActivity("已清空全部观看历史")
        return okJson("已清空全部观看历史")
    }

    private suspend fun handleRemoveFavorite(body: String): LanHttpResponse {
        val obj = parseObject(body) ?: return badRequest("无效 JSON 请求")
        val url = obj.str("url").orEmpty()
        val next = store.favoriteChannelsFlow.first().toMutableSet().apply { remove(url) }
        store.saveFavoriteChannels(next)
        recordActivity("已取消收藏频道", toast = false)
        return okJson("已移除该频道收藏")
    }

    private suspend fun handleClearFavorites(): LanHttpResponse {
        store.saveFavoriteChannels(emptySet())
        recordActivity("已清空全部频道收藏")
        return okJson("已清空全部直播收藏")
    }

    private suspend fun handleTogglePinVodFavorite(body: String): LanHttpResponse {
        val obj = parseObject(body) ?: return badRequest("无效 JSON 请求")
        val title = obj.str("title").orEmpty().trim()
        val sourceKey = obj.str("sourceKey").orEmpty().trim()
        val vodId = obj.str("vodId").orEmpty().trim()
        if (title.isBlank() && (sourceKey.isBlank() || vodId.isBlank())) return badRequest("缺少剧名或影片标识")
        val norm = VodAggregator.normalizeTitle(title)
        val exactKey = if (sourceKey.isNotBlank() && vodId.isNotBlank()) "${sourceKey}::${vodId}" else null
        val cur = store.vodFavoritesFlow.first()
        var pinnedAfter = false
        val next = cur.map { item ->
            val matched = if (exactKey != null) item.identityKey() == exactKey else VodAggregator.normalizeTitle(item.title) == norm
            if (matched) {
                pinnedAfter = !item.pinned
                item.copy(pinned = pinnedAfter)
            } else item
        }
        store.saveVodFavorites(next)
        val msg = if (pinnedAfter) "已置顶追剧：$title" else "已取消置顶：$title"
        recordActivity(msg, toast = false)
        return okJson(msg)
    }

    private suspend fun handleRemoveVodFavorite(body: String): LanHttpResponse {
        val obj = parseObject(body) ?: return badRequest("无效 JSON 请求")
        val title = obj.str("title").orEmpty().trim()
        val sourceKey = obj.str("sourceKey").orEmpty().trim()
        val vodId = obj.str("vodId").orEmpty().trim()
        if (title.isBlank() && (sourceKey.isBlank() || vodId.isBlank())) return badRequest("缺少剧名或影片标识")
        val norm = VodAggregator.normalizeTitle(title)
        val exactKey = if (sourceKey.isNotBlank() && vodId.isNotBlank()) "${sourceKey}::${vodId}" else null
        val remaining = store.vodFavoritesFlow.first().filterNot { item ->
            if (exactKey != null) item.identityKey() == exactKey else VodAggregator.normalizeTitle(item.title) == norm
        }
        store.saveVodFavorites(remaining)
        recordActivity("已移除追剧收藏：$title", toast = false)
        return okJson("已移除该追剧收藏")
    }

    private suspend fun handleClearVodFavorites(): LanHttpResponse {
        store.saveVodFavorites(emptyList())
        recordActivity("已清空全部追剧收藏")
        return okJson("已清空全部追剧收藏")
    }

    private suspend fun handlePlayVodFavorite(body: String): LanHttpResponse {
        val obj = parseObject(body) ?: return badRequest("无效 JSON 请求")
        val title = obj.str("title").orEmpty().trim()
        val sourceKey = obj.str("sourceKey").orEmpty().trim()
        val vodId = obj.str("vodId").orEmpty().trim()
        if (title.isBlank() && (sourceKey.isBlank() || vodId.isBlank())) return badRequest("缺少剧名或影片标识")
        val norm = VodAggregator.normalizeTitle(title)
        val exactKey = if (sourceKey.isNotBlank() && vodId.isNotBlank()) "${sourceKey}::${vodId}" else null
        val target = store.vodFavoritesFlow.first().find { item ->
            if (exactKey != null) item.identityKey() == exactKey else VodAggregator.normalizeTitle(item.title) == norm
        } ?: return badRequest("未找到该追剧收藏")
        hooks.onPushFavoritePlay(target)
        recordActivity("推送播放追剧：${target.title}")
        return okJson("已推送至设备开始播放《${target.title}》")
    }

    private fun handlePushPlayOrSearch(body: String): LanHttpResponse {
        val obj = parseObject(body) ?: return badRequest("无效 JSON 请求")
        val input = obj.str("input")?.trim().orEmpty()
        val title = obj.str("title")?.trim().orEmpty()
        if (input.isBlank()) return badRequest("请输入片名或视频直链")

        val isUrl = input.contains("://") && (
            input.startsWith("http://", true) ||
                input.startsWith("https://", true) ||
                input.startsWith("rtsp://", true) ||
                input.startsWith("rtmp://", true) ||
                input.startsWith("rtmps://", true)
            )
        return if (isUrl) {
            val label = title.ifBlank { "网页推送播放" }
            hooks.onPushDirectPlay(input, label)
            recordActivity("推送直链播放：$label")
            okJson("已推送至设备开始播放")
        } else {
            hooks.onPushSearch(input)
            recordActivity("推送搜索：$input")
            okJson("已推送至设备搜索「$input」")
        }
    }

    private fun parseObject(raw: String): JsonObject? =
        runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()

    private fun JsonObject.str(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.bool(key: String): Boolean? = this[key]?.jsonPrimitive?.booleanOrNull

    private fun okJson(message: String): LanHttpResponse =
        LanHttpResponse.json(
            buildJsonObject {
                put("ok", true)
                put("message", message)
            }.toString(),
        )

    private fun badRequest(error: String): LanHttpResponse =
        LanHttpResponse.json(
            buildJsonObject {
                put("ok", false)
                put("error", error)
            }.toString(),
            400,
            "Bad Request",
        )
}
