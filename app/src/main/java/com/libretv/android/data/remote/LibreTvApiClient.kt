package com.libretv.android.data.remote

import com.libretv.android.data.model.AuthLoginResponse
import com.libretv.android.data.model.AuthStatusResponse
import com.libretv.android.data.model.BangumiCalendarDay
import com.libretv.android.data.model.BangumiCalendarResponse
import com.libretv.android.data.model.BangumiRawDay
import com.libretv.android.data.model.ImportedConfigBundle
import com.libretv.android.data.model.LiveEpgResponse
import com.libretv.android.data.model.LivePlaylistResponse
import com.libretv.android.data.model.LiveProbeOutcome
import com.libretv.android.data.model.LoginRequestBody
import com.libretv.android.data.model.ProbeRequestBody
import com.libretv.android.data.model.RecommendItem
import com.libretv.android.data.model.RecommendListResponse
import com.libretv.android.data.model.SearchRequestBody
import com.libretv.android.data.model.SearchResultItem
import com.libretv.android.data.model.SearchStreamChunk
import com.libretv.android.data.model.ServerConnectionConfig
import com.libretv.android.data.model.SourceConfig
import com.libretv.android.data.model.SourceListPayload
import com.libretv.android.data.model.SourcePayload
import com.libretv.android.data.model.VideoDetail
import com.libretv.android.data.model.VodSourceHealthOutcome
import com.libretv.android.domain.VodAggregator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.ConnectionSpec
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 独立优先 + 内置多级回退链网络客户端：
 * - 电视直播（IPTV）：始终客户端直连播放（不走服务端中转流），M3U 订阅内置 GitHub 镜像回退；
 * - 封面图：直连 → cmliussss 豆瓣镜像（.net / .com）→ 自定义回退代理 / 可选 LibreTV 代理；
 * - 首页推荐（热榜 / 豆瓣 / 新番）：全部内置直连与公开镜像回退，零服务端即可完整使用；
 * - 节目单（EPG）：本地直连解析 .xml / .xml.gz，失败才回退可选服务端；
 * - 点播播放：默认直连，出错时由播放器自动切换到内置/自定义/服务端回退代理。
 */
class LibreTvApiClient {

    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.COMPATIBLE_TLS, ConnectionSpec.CLEARTEXT))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val defaultUa = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    private val bangumiUa = "LibreTV (+https://github.com/LibreSpark/LibreTV)"

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
    private fun cleanBase(baseUrl: String): String = baseUrl.trim().trimEnd('/')

    private fun buildServerRequest(
        config: ServerConnectionConfig,
        path: String,
        skipAuth: Boolean = false,
    ): Request.Builder {
        val base = cleanBase(config.baseUrl)
        val builder = Request.Builder()
            .url("$base$path")
            .header("User-Agent", defaultUa)
        if (!skipAuth && config.token.isNotBlank()) {
            builder.header("Authorization", "Bearer ${config.token}")
        }
        return builder
    }

    private fun applyProxyTemplate(template: String, targetUrl: String): String {
        val t = template.trim()
        return if (t.contains("{url}")) t.replace("{url}", enc(targetUrl)) else t + enc(targetUrl)
    }

    // ==================== URL & Fallback Candidate Builders ====================

    /**
     * 封面图多级降级候选链（与 LibreTV utils.ts buildImageCandidates 一致）：
     * 1. 原站直连（App 内 Coil 已自动附加豆瓣 Referer）
     * 2. 豆瓣公共镜像（img.doubanio.cmliussss.net → img.doubanio.cmliussss.com）
     * 3. 用户自定义回退代理（如有）
     * 4. 已连接 LibreTV 服务端图片代理（如有）
     */
    fun buildImageCandidates(
        picUrl: String?,
        config: ServerConnectionConfig,
        serverVerified: Boolean,
    ): List<String> {
        if (picUrl.isNullOrBlank()) return emptyList()
        if (!picUrl.startsWith("http", true)) return listOf(picUrl)

        val candidates = LinkedHashSet<String>()
        // 豆瓣图优先：公共镜像极稳且免防盗链 → 原站直连（带 Referer）→ 自定义/服务端兜底
        if (picUrl.contains("doubanio.com", ignoreCase = true)) {
            candidates.add(picUrl.replace(Regex("img\\d+\\.doubanio\\.com"), "img.doubanio.cmliussss.net"))
            candidates.add(picUrl.replace(Regex("img\\d+\\.doubanio\\.com"), "img.doubanio.cmliussss.com"))
            candidates.add(picUrl)
        } else {
            candidates.add(picUrl)
        }
        if (config.fallbackProxyUrl.isNotBlank()) {
            candidates.add(applyProxyTemplate(config.fallbackProxyUrl, picUrl))
        }
        if (serverVerified && config.baseUrl.isNotBlank()) {
            val tokenPart = if (config.token.isNotBlank()) "&token=${enc(config.token)}" else ""
            candidates.add("${cleanBase(config.baseUrl)}/api/proxy?url=${enc(picUrl)}$tokenPart")
        }
        return candidates.toList()
    }

    /** 直播流候选链：默认直连优先，报错时按序自动回退（内置代理 → 已连 LibreTV 服务端代理），也支持播放器内手动切换 */
    fun buildLivePlayCandidates(
        rawUrl: String,
        config: ServerConnectionConfig,
        serverVerified: Boolean,
    ): List<Pair<String, String>> {
        if (!rawUrl.startsWith("http", true)) return listOf(rawUrl to "直连")
        val list = mutableListOf(rawUrl to "直连")
        if (config.fallbackProxyUrl.isNotBlank()) {
            list.add(applyProxyTemplate(config.fallbackProxyUrl, rawUrl) to "自定义代理")
        }
        if (serverVerified && config.baseUrl.isNotBlank() && config.token.isNotBlank()) {
            val serverLiveProxy = "${cleanBase(config.baseUrl)}/api/live/stream?url=${enc(rawUrl)}&token=${enc(config.token)}"
            list.add(serverLiveProxy to "服务端代理")
        }
        return list.distinctBy { it.first }
    }

    /** 点播流候选链：默认直连优先，报错时自动按序回退到内置代理 / LibreTV 服务端代理 */
    fun buildVodPlayCandidates(
        rawUrl: String,
        config: ServerConnectionConfig,
        serverVerified: Boolean,
    ): List<Pair<String, String>> {
        if (!rawUrl.startsWith("http", true)) return listOf(rawUrl to "直连")
        val list = mutableListOf<Pair<String, String>>()
        val serverProxy = if (serverVerified && config.baseUrl.isNotBlank() && config.token.isNotBlank()) {
            "${cleanBase(config.baseUrl)}/api/proxy?url=${enc(rawUrl)}&token=${enc(config.token)}"
        } else null
        val customProxy = config.fallbackProxyUrl.takeIf { it.isNotBlank() }?.let { applyProxyTemplate(it, rawUrl) }

        if (config.useServerVodProxy && serverProxy != null) {
            list.add(serverProxy to "服务端代理")
            list.add(rawUrl to "直连")
            if (customProxy != null) list.add(customProxy to "自定义代理")
        } else {
            list.add(rawUrl to "直连")
            if (customProxy != null) list.add(customProxy to "自定义代理")
            if (serverProxy != null) list.add(serverProxy to "服务端代理")
        }
        return list.distinctBy { it.first }
    }

    /** M3U / 订阅远程地址的内置 GitHub 镜像回退候选 */
    private fun buildTextFetchCandidates(url: String, config: ServerConnectionConfig): List<String> {
        val list = mutableListOf(url)
        if (url.contains("raw.githubusercontent.com")) {
            list.add("https://ghfast.top/$url")
            // raw.githubusercontent.com/<user>/<repo>/<branch>/<path> -> cdn.jsdmirror.com/gh/<user>/<repo>@<branch>/<path>
            val m = Regex("""https?://raw\.githubusercontent\.com/([^/]+)/([^/]+)/([^/]+)/(.+)""").find(url)
            if (m != null) {
                list.add("https://cdn.jsdmirror.com/gh/${m.groupValues[1]}/${m.groupValues[2]}@${m.groupValues[3]}/${m.groupValues[4]}")
            }
        } else if (url.contains("cdn.jsdmirror.com/gh/")) {
            list.add(url.replace("cdn.jsdmirror.com", "fastly.jsdelivr.net"))
            list.add(url.replace("cdn.jsdmirror.com", "gcore.jsdelivr.net"))
        }
        if (config.fallbackProxyUrl.isNotBlank()) {
            list.add(applyProxyTemplate(config.fallbackProxyUrl, url))
        }
        return list.distinct()
    }

    private fun fetchTextWithFallback(url: String, config: ServerConnectionConfig, headers: Map<String, String> = emptyMap()): String {
        val candidates = buildTextFetchCandidates(url, config)
        var lastErr: Throwable? = null
        for (target in candidates) {
            try {
                val rb = Request.Builder().url(target).header("User-Agent", defaultUa)
                headers.forEach { (k, v) -> rb.header(k, v) }
                okHttpClient.newCall(rb.get().build()).execute().use { res ->
                    if (!res.isSuccessful) error("HTTP ${res.code}")
                    val text = res.body?.string().orEmpty()
                    if (text.isBlank()) error("响应内容为空")
                    return text
                }
            } catch (t: Throwable) {
                lastErr = t
            }
        }
        throw lastErr ?: IllegalStateException("请求失败")
    }

    // ==================== Auth & Status ====================

    suspend fun getStatus(config: ServerConnectionConfig): Result<AuthStatusResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val req = buildServerRequest(config, "/api/status").get().build()
            okHttpClient.newCall(req).execute().use { res ->
                val text = res.body?.string().orEmpty()
                if (!res.isSuccessful) error("HTTP ${res.code}: $text")
                json.decodeFromString<AuthStatusResponse>(text)
            }
        }
    }

    suspend fun login(baseUrl: String, password: String): Result<AuthLoginResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val body = json.encodeToString(LoginRequestBody(password)).toRequestBody(jsonMediaType)
            val req = Request.Builder()
                .url("${cleanBase(baseUrl)}/api/auth")
                .header("User-Agent", defaultUa)
                .post(body)
                .build()
            okHttpClient.newCall(req).execute().use { res ->
                val text = res.body?.string().orEmpty()
                val parsed = runCatching { json.decodeFromString<AuthLoginResponse>(text) }.getOrNull()
                if (!res.isSuccessful) {
                    error(parsed?.error ?: "登录失败 (HTTP ${res.code})")
                }
                parsed ?: error("服务端返回格式异常")
            }
        }
    }

    // ==================== Home Recommendations (100% Standalone + Fallback) ====================

    /** 豆瓣分类推荐（支持分页加载更多）：客户端直连豆瓣（带 Referer）→ 自定义代理回退 → 已连服务端回退 */
    suspend fun getDoubanRecommend(
        config: ServerConnectionConfig,
        serverVerified: Boolean,
        type: String,
        tag: String,
        pageStart: Int = 0,
        pageSize: Int = 30,
    ): Result<List<RecommendItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val target = "https://movie.douban.com/j/search_subjects?type=${enc(type)}&tag=${enc(tag)}&sort=recommend&page_limit=$pageSize&page_start=$pageStart"
            val directAttempt = runCatching {
                val req = Request.Builder()
                    .url(target)
                    .header("User-Agent", defaultUa)
                    .header("Referer", "https://movie.douban.com/")
                    .header("Accept", "application/json")
                    .get()
                    .build()
                okHttpClient.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) error("HTTP ${res.code}")
                    parseDoubanSubjects(res.body?.string().orEmpty(), type == "tv")
                }
            }
            if (directAttempt.isSuccess && directAttempt.getOrDefault(emptyList()).isNotEmpty()) {
                return@runCatching directAttempt.getOrThrow()
            }

            // 回退 1：自定义代理
            if (config.fallbackProxyUrl.isNotBlank()) {
                val proxyAttempt = runCatching {
                    val req = Request.Builder()
                        .url(applyProxyTemplate(config.fallbackProxyUrl, target))
                        .header("User-Agent", defaultUa)
                        .header("Accept", "application/json")
                        .get()
                        .build()
                    okHttpClient.newCall(req).execute().use { res ->
                        if (!res.isSuccessful) error("HTTP ${res.code}")
                        parseDoubanSubjects(res.body?.string().orEmpty(), type == "tv")
                    }
                }
                if (proxyAttempt.isSuccess && proxyAttempt.getOrDefault(emptyList()).isNotEmpty()) {
                    return@runCatching proxyAttempt.getOrThrow()
                }
            }

            // 回退 2：若已连 LibreTV 服务端，则走服务端接口
            if (serverVerified && config.baseUrl.isNotBlank()) {
                val req = buildServerRequest(
                    config,
                    "/api/douban?type=${enc(type)}&tag=${enc(tag)}&pageStart=$pageStart&pageSize=$pageSize"
                ).get().build()
                okHttpClient.newCall(req).execute().use { res ->
                    val text = res.body?.string().orEmpty()
                    if (!res.isSuccessful) error("豆瓣推荐加载失败 (HTTP ${res.code})")
                    return@runCatching json.decodeFromString<RecommendListResponse>(text).items
                }
            }

            throw directAttempt.exceptionOrNull() ?: IllegalStateException("豆瓣推荐获取失败")
        }
    }

    private fun parseDoubanSubjects(rawJson: String, isTv: Boolean): List<RecommendItem> {
        val root = json.parseToJsonElement(rawJson).jsonObject
        val arr = root["subjects"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val title = o["title"]?.jsonPrimitive?.contentOrNull?.trim() ?: return@mapNotNull null
            val cover = o["cover"]?.jsonPrimitive?.contentOrNull?.trim() ?: return@mapNotNull null
            val rate = o["rate"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() && it != "0" }
            RecommendItem(id = id, title = title, cover = cover, rating = rate, isTv = isTv)
        }
    }

    /**
     * 影视热榜：直连 60s 主实例 → 官方实例回退 → 可选 LibreTV 服务端回退；
     * 因豆瓣周榜上游仅返回 Top 10（扣去焦点卡片后仅剩 9 条），不足 20 条时自动补齐同分类豆瓣热门片单（去重）。
     */
    suspend fun getHotList(
        config: ServerConnectionConfig,
        serverVerified: Boolean,
        listId: String,
    ): Result<List<RecommendItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val baseList = runCatching { fetchStandaloneHotList(listId) }
                .getOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?: run {
                    if (serverVerified && config.baseUrl.isNotBlank()) {
                        val req = buildServerRequest(config, "/api/hot-list?id=${enc(listId)}").get().build()
                        okHttpClient.newCall(req).execute().use { res ->
                            val text = res.body?.string().orEmpty()
                            if (!res.isSuccessful) error("榜单加载失败 (HTTP ${res.code})")
                            json.decodeFromString<RecommendListResponse>(text).items
                        }
                    } else emptyList()
                }

            val supplementPair = when (listId) {
                "douban_movie_weekly" -> "movie" to "热门"
                "douban_tv_chinese" -> "tv" to "国产剧"
                "douban_tv_global" -> "tv" to "美剧"
                "douban_show_chinese" -> "tv" to "综艺"
                "douban_show_global" -> "tv" to "热门"
                "baidu_teleplay" -> "tv" to "国产剧"
                else -> "movie" to "热门"
            }

            if (baseList.size >= 24) return@runCatching baseList

            val extra = getDoubanRecommend(
                config = config,
                serverVerified = serverVerified,
                type = supplementPair.first,
                tag = supplementPair.second,
                pageStart = 0,
                pageSize = 24,
            ).getOrDefault(emptyList())

            val seenTitles = LinkedHashSet<String>()
            val merged = buildList {
                baseList.forEach { if (seenTitles.add(it.title.trim().lowercase())) add(it) }
                extra.forEach { if (seenTitles.add(it.title.trim().lowercase())) add(it) }
            }
            if (merged.isEmpty()) error("热榜获取失败")
            merged
        }
    }

    private fun fetchStandaloneHotList(listId: String): List<RecommendItem> {
        val (endpoint, isTv) = when (listId) {
            "douban_movie_weekly" -> "/v2/douban/weekly/movie" to false
            "douban_tv_chinese" -> "/v2/douban/weekly/tv_chinese" to true
            "douban_tv_global" -> "/v2/douban/weekly/tv_global" to true
            "douban_show_chinese" -> "/v2/douban/weekly/show_chinese" to true
            "douban_show_global" -> "/v2/douban/weekly/show_global" to true
            "baidu_teleplay" -> "/v2/baidu/teleplay" to true
            else -> "/v2/douban/weekly/movie" to false
        }
        val bases = listOf("https://60s.crystelf.top", "https://60s.viki.moe")
        var lastErr: Throwable? = null
        for (base in bases) {
            try {
                val req = Request.Builder()
                    .url("$base$endpoint")
                    .header("User-Agent", bangumiUa)
                    .header("Accept", "application/json")
                    .get()
                    .build()
                okHttpClient.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) error("HTTP ${res.code}")
                    val root = json.parseToJsonElement(res.body?.string().orEmpty()).jsonObject
                    val dataArr = root["data"] as? JsonArray ?: return emptyList()
                    return dataArr.mapIndexedNotNull { idx, el ->
                        val o = el as? JsonObject ?: return@mapIndexedNotNull null
                        val title = o["title"]?.jsonPrimitive?.contentOrNull?.trim() ?: return@mapIndexedNotNull null
                        val cover = (o["cover"] ?: o["cover_proxy"])?.jsonPrimitive?.contentOrNull?.trim()
                            ?: return@mapIndexedNotNull null
                        val rating = o["rating"]?.jsonPrimitive?.contentOrNull?.takeIf { it != "0" && it != "0.0" }
                        val id = o["id"]?.jsonPrimitive?.contentOrNull ?: "hot_$idx"
                        RecommendItem(id = id, title = title, cover = cover, rating = rating, isTv = isTv)
                    }
                }
            } catch (t: Throwable) {
                lastErr = t
            }
        }
        throw lastErr ?: IllegalStateException("热榜获取失败")
    }

    /** Bangumi 新番表：直连 api.bgm.tv → 可选服务端回退 */
    suspend fun getBangumiCalendar(
        config: ServerConnectionConfig,
        serverVerified: Boolean,
    ): Result<List<BangumiCalendarDay>> = withContext(Dispatchers.IO) {
        runCatching {
            val direct = runCatching {
                val req = Request.Builder()
                    .url("https://api.bgm.tv/calendar")
                    .header("User-Agent", bangumiUa)
                    .header("Accept", "application/json")
                    .get()
                    .build()
                okHttpClient.newCall(req).execute().use { res ->
                    val text = res.body?.string().orEmpty()
                    if (!res.isSuccessful) error("Bangumi API 返回 HTTP ${res.code}")
                    val rawDays = json.decodeFromString<List<BangumiRawDay>>(text)
                    rawDays.map { d ->
                        BangumiCalendarDay(
                            weekday = d.weekday?.id ?: 1,
                            items = d.items.mapNotNull { item ->
                                val title = item.nameCn.ifBlank { item.name }.trim()
                                val cover = item.images?.large ?: item.images?.common ?: item.images?.medium ?: ""
                                if (title.isBlank() || cover.isBlank()) return@mapNotNull null
                                RecommendItem(
                                    id = item.id.toString(),
                                    title = title,
                                    cover = cover.replace("http://", "https://"),
                                    rating = item.rating?.score?.takeIf { it > 0 }?.let { String.format("%.1f", it) },
                                    isTv = true,
                                )
                            }
                        )
                    }
                }
            }
            if (direct.isSuccess && direct.getOrDefault(emptyList()).isNotEmpty()) {
                return@runCatching direct.getOrThrow()
            }
            if (serverVerified && config.baseUrl.isNotBlank()) {
                val req = buildServerRequest(config, "/api/bangumi/calendar").get().build()
                okHttpClient.newCall(req).execute().use { res ->
                    val text = res.body?.string().orEmpty()
                    if (!res.isSuccessful) error("新番表加载失败 (HTTP ${res.code})")
                    return@runCatching json.decodeFromString<BangumiCalendarResponse>(text).days
                }
            }
            throw direct.exceptionOrNull() ?: IllegalStateException("新番放送表获取失败")
        }
    }

    // ==================== IPTV Live (Direct + Built-in Mirror Fallback) ====================

    suspend fun loadLivePlaylist(
        url: String,
        config: ServerConnectionConfig,
        serverVerified: Boolean,
        force: Boolean = false,
        localFileReader: ((String) -> String?)? = null,
    ): Result<LivePlaylistResponse> = withContext(Dispatchers.IO) {
        runCatching {
            // 本地持久化导入的 M3U 文件直接读取解析
            if (url.startsWith("localfile://")) {
                val localText = localFileReader?.invoke(url) ?: error("本地 M3U 文件不存在或已被移除")
                val parsed = M3uAndCmsParser.parseM3u(localText, null)
                if (parsed.channels.isEmpty()) error("本地 M3U 文件未解析到有效频道")
                return@runCatching parsed
            }
            // 优先客户端直连 + 内置 GitHub/jsDelivr 镜像回退（零服务端依赖）
            val direct = runCatching {
                val text = fetchTextWithFallback(url, config)
                M3uAndCmsParser.parseM3u(text, url)
            }
            if (direct.isSuccess && direct.getOrNull()?.channels?.isNotEmpty() == true) {
                return@runCatching direct.getOrThrow()
            }

            // 全部直连与镜像均失败时，如已连 LibreTV 服务端则自动回退
            if (serverVerified && config.baseUrl.isNotBlank()) {
                val forceQ = if (force) "&force=1" else ""
                val req = buildServerRequest(config, "/api/live/playlist?url=${enc(url)}$forceQ").get().build()
                okHttpClient.newCall(req).execute().use { res ->
                    val text = res.body?.string().orEmpty()
                    if (!res.isSuccessful) error("服务端解析失败 (HTTP ${res.code})")
                    return@runCatching json.decodeFromString<LivePlaylistResponse>(text)
                }
            }
            throw direct.exceptionOrNull() ?: IllegalStateException("加载 M3U 直播列表失败")
        }
    }

    /** 流式测活：默认客户端并发直测（反映手机真实网络可达性），显式开启服务端测活时走服务端 */
    fun probeLiveUrls(
        urls: List<String>,
        config: ServerConnectionConfig,
        serverVerified: Boolean,
    ): Flow<LiveProbeOutcome> {
        if (serverVerified && config.useServerProbe && config.baseUrl.isNotBlank()) {
            return flow {
                for (batch in urls.distinct().chunked(50)) {
                    val body = json.encodeToString(ProbeRequestBody(batch)).toRequestBody(jsonMediaType)
                    val req = buildServerRequest(config, "/api/live/probe?stream=1").post(body).build()
                    okHttpClient.newCall(req).execute().use { res ->
                        if (!res.isSuccessful) {
                            batch.forEach { u -> emit(LiveProbeOutcome(url = u, ok = false, error = "HTTP ${res.code}")) }
                            return@use
                        }
                        val source = res.body?.source() ?: return@use
                        while (!source.exhausted()) {
                            val line = source.readUtf8Line()?.trim() ?: break
                            if (line.isEmpty()) continue
                            runCatching { json.decodeFromString<LiveProbeOutcome>(line) }
                                .getOrNull()
                                ?.let { emit(it) }
                        }
                    }
                }
            }.flowOn(Dispatchers.IO)
        }

        // 客户端本地直接探测（真实反映本机直连可用性，不经过服务端）
        return channelFlow {
            val probeClient = okHttpClient.newBuilder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
            for (batch in urls.distinct().chunked(8)) {
                batch.map { u ->
                    async(Dispatchers.IO) {
                        val start = System.currentTimeMillis()
                        val outcome = runCatching {
                            if (u.startsWith("rtsp://", true) || u.startsWith("rtmp://", true) || u.startsWith("rtmps://", true)) {
                                val uri = java.net.URI(u)
                                val host = uri.host ?: error("无效主机名")
                                val port = if (uri.port > 0) uri.port else when {
                                    u.startsWith("rtsp://", true) -> 554
                                    u.startsWith("rtmps://", true) -> 443
                                    else -> 1935
                                }
                                java.net.Socket().use { sock ->
                                    sock.connect(java.net.InetSocketAddress(host, port), 3500)
                                }
                                val ms = (System.currentTimeMillis() - start).toInt()
                                LiveProbeOutcome(url = u, ok = true, status = 200, ms = ms, level = "tcp")
                            } else {
                                val req = Request.Builder()
                                    .url(u)
                                    .header("User-Agent", defaultUa)
                                    .header("Range", "bytes=0-1")
                                    .get()
                                    .build()
                                probeClient.newCall(req).execute().use { res ->
                                    val ms = (System.currentTimeMillis() - start).toInt()
                                    LiveProbeOutcome(url = u, ok = res.isSuccessful, status = res.code, ms = ms, level = "head")
                                }
                            }
                        }.getOrElse { err ->
                            LiveProbeOutcome(url = u, ok = false, error = err.message)
                        }
                        send(outcome)
                    }
                }.awaitAll()
            }
        }
    }

    /** EPG 节目单：客户端本地直连解析 .xml/.xml.gz（带 3 小时缓存与频道名模糊匹配）→ 失败回退服务端 */
    suspend fun getLiveEpg(
        epgUrl: String,
        channelKey: String,
        channelAliases: List<String>,
        config: ServerConnectionConfig,
        serverVerified: Boolean,
    ): Result<LiveEpgResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val cached = XmltvLocalParser.getCached(epgUrl)
            if (cached != null) {
                return@runCatching XmltvLocalParser.queryChannel(cached, channelKey, channelAliases)
            }

            val direct = runCatching {
                val candidates = buildTextFetchCandidates(epgUrl, config)
                var lastErr: Throwable? = null
                for (target in candidates) {
                    try {
                        val req = Request.Builder().url(target).header("User-Agent", defaultUa).get().build()
                        okHttpClient.newCall(req).execute().use { res ->
                            if (!res.isSuccessful) error("HTTP ${res.code}")
                            val bytes = res.body?.bytes() ?: error("空响应")
                            val parsed = XmltvLocalParser.parseAndCache(epgUrl, bytes)
                            return@runCatching XmltvLocalParser.queryChannel(parsed, channelKey, channelAliases)
                        }
                    } catch (t: Throwable) {
                        lastErr = t
                    }
                }
                throw lastErr ?: IllegalStateException("EPG 下载失败")
            }
            if (direct.isSuccess) return@runCatching direct.getOrThrow()

            if (serverVerified && config.baseUrl.isNotBlank()) {
                val req = buildServerRequest(
                    config,
                    "/api/live/epg?url=${enc(epgUrl)}&channel=${enc(channelKey)}"
                ).get().build()
                okHttpClient.newCall(req).execute().use { res ->
                    val text = res.body?.string().orEmpty()
                    if (!res.isSuccessful) error("HTTP ${res.code}")
                    return@runCatching json.decodeFromString<LiveEpgResponse>(text)
                }
            }
            throw direct.exceptionOrNull() ?: IllegalStateException("EPG 加载失败")
        }
    }

    // ==================== Search Suggestions (TVBox-style Pinyin Initials) ====================

    private val suggestHttpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .build()
    }

    /**
     * TVBox 风格影视拼音缩写/关键词联想：
     * 主源：爱奇艺影视联想接口（原生极速支持 `qyn -> 庆余年`、`lldq -> 流浪地球` 等拼音首字母缩写）；
     * 回退：Bilibili 联想接口。
     */
    suspend fun getSearchSuggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty()) return@withContext emptyList()

        // 1. 爱奇艺影视联想（主力，影视剧精准度最高，支持拼音首字母）
        val iqiyi = runCatching {
            val req = Request.Builder()
                .url("https://suggest.video.iqiyi.com/?if=mobile&key=${enc(q)}")
                .header("User-Agent", defaultUa)
                .header("Accept", "application/json")
                .get()
                .build()
            suggestHttpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@runCatching emptyList()
                val root = json.parseToJsonElement(res.body?.string().orEmpty()).jsonObject
                val arr = root["data"] as? JsonArray ?: return@runCatching emptyList()
                arr.mapNotNull { el ->
                    val o = el as? JsonObject ?: return@mapNotNull null
                    (o["name"] ?: o["normalize_query"])?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                }.distinct().take(10)
            }
        }.getOrDefault(emptyList())

        if (iqiyi.isNotEmpty()) return@withContext iqiyi

        // 2. Bilibili 搜索联想（备用回退，同样支持拼音首字母缩写）
        runCatching {
            val req = Request.Builder()
                .url("https://s.search.bilibili.com/main/suggest?term=${enc(q)}")
                .header("User-Agent", defaultUa)
                .header("Accept", "application/json")
                .get()
                .build()
            suggestHttpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@runCatching emptyList()
                val root = json.parseToJsonElement(res.body?.string().orEmpty()).jsonObject
                val resultObj = root["result"] as? JsonObject ?: return@runCatching emptyList()
                val arr = resultObj["tag"] as? JsonArray ?: return@runCatching emptyList()
                arr.mapNotNull { el ->
                    val o = el as? JsonObject ?: return@mapNotNull null
                    (o["value"] ?: o["term"] ?: o["name"])?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                }.distinct().take(10)
            }
        }.getOrDefault(emptyList())
    }

    private val vodProbeHttpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .writeTimeout(6, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    /**
     * 单个点播源测活（与 LibreTV Web `/api/source/test` 完全一致）：
     * 1. 请求 `${url}?ac=videolist&wd=test`（总超时 6s），而非仅查 `ac=list`（避免「暂不支持搜索」的站被误判为存活）；
     * 2. 严格校验 HTTP 2xx、响应体必须能解析为合法 JSON 对象，且 `list` 字段为数组或 null/缺省；
     * 3. 非 JSON 文本（如「暂不支持搜索」）直接判失效并保留简洁提示。
     */
    suspend fun probeSingleVodSource(
        source: SourceConfig,
        config: ServerConnectionConfig,
    ): VodSourceHealthOutcome = withContext(Dispatchers.IO) {
        val cleanUrl = source.url.trim().trimEnd('/')
        if (!cleanUrl.startsWith("http://", true) && !cleanUrl.startsWith("https://", true)) {
            return@withContext VodSourceHealthOutcome(source.key, ok = false, ms = 0, error = "无效的源地址")
        }
        val sep = if (cleanUrl.contains('?')) '&' else '?'
        val target = "${cleanUrl}${sep}ac=videolist&wd=test"
        val start = System.currentTimeMillis()
        runCatching {
            val req = Request.Builder()
                .url(target)
                .header("User-Agent", defaultUa)
                .header("Accept", "application/json")
                .get()
                .build()
            vodProbeHttpClient.newCall(req).execute().use { res ->
                val ms = (System.currentTimeMillis() - start).toInt()
                if (!res.isSuccessful) {
                    return@use VodSourceHealthOutcome(source.key, ok = false, ms = ms, error = "HTTP ${res.code}")
                }
                val rawBody = res.body?.string()?.trimStart('\uFEFF')?.trim().orEmpty()
                if (rawBody.isEmpty()) {
                    return@use VodSourceHealthOutcome(source.key, ok = false, ms = ms, error = "响应为空")
                }
                val parsedRoot = runCatching { json.parseToJsonElement(rawBody) }.getOrNull()
                if (parsedRoot !is JsonObject) {
                    val hint = if (!rawBody.startsWith("<") && rawBody.length in 1..24) {
                        rawBody.replace(Regex("\\s+"), " ")
                    } else {
                        "非有效搜索接口"
                    }
                    return@use VodSourceHealthOutcome(source.key, ok = false, ms = ms, error = hint)
                }
                val listEl = parsedRoot["list"]
                val count = when {
                    listEl == null || listEl is JsonNull -> 0
                    listEl is JsonArray -> listEl.size
                    else -> return@use VodSourceHealthOutcome(source.key, ok = false, ms = ms, error = "返回格式无效")
                }
                VodSourceHealthOutcome(source.key, ok = true, ms = ms, count = count)
            }
        }.getOrElse { err ->
            val ms = (System.currentTimeMillis() - start).toInt()
            val isTimeout = err is java.io.InterruptedIOException ||
                err.javaClass.simpleName.contains("Timeout", true) ||
                err.message?.contains("timeout", true) == true
            val msg = if (isTimeout) "超时" else "无法连接"
            VodSourceHealthOutcome(source.key, ok = false, ms = ms, error = msg)
        }
    }

    /** 并发测活所有点播源（与 LibreTV Web `use-source-probe.ts` 一致：受控并发 4，单源走 `ac=videolist&wd=test`） */
    fun probeVodSources(
        sources: List<SourceConfig>,
        config: ServerConnectionConfig,
    ): Flow<VodSourceHealthOutcome> = channelFlow {
        val semaphore = Semaphore(4)
        coroutineScope {
            sources.map { src ->
                async(Dispatchers.IO) {
                    val outcome = semaphore.withPermit {
                        probeSingleVodSource(src, config)
                    }
                    send(outcome)
                }
            }.awaitAll()
        }
    }

    // ==================== VOD Search, Detail, Subscriptions ====================

    fun searchVodStream(
        keyword: String,
        sources: List<SourceConfig>,
        config: ServerConnectionConfig,
        serverVerified: Boolean,
    ): Flow<SearchStreamChunk> {
        // 默认客户端并行直连搜索（快、零服务端超时限制）；仅在连接服务端且开启服务端代理时走服务端聚合
        if (serverVerified && config.useServerVodProxy && config.baseUrl.isNotBlank()) {
            return flow {
                val payload = SearchRequestBody(
                    wd = keyword,
                    sources = sources.take(50).map {
                        SourcePayload(it.key, it.name, it.url, it.detail, it.isAdult)
                    },
                    filterAdult = config.filterAdult,
                )
                val body = json.encodeToString(payload).toRequestBody(jsonMediaType)
                val req = buildServerRequest(config, "/api/search?stream=1").post(body).build()
                okHttpClient.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) error("搜索失败 (HTTP ${res.code})")
                    val source = res.body?.source() ?: return@use
                    while (!source.exhausted()) {
                        val line = source.readUtf8Line()?.trim() ?: break
                        if (line.isEmpty()) continue
                        runCatching { json.decodeFromString<SearchStreamChunk>(line) }
                            .getOrNull()
                            ?.let { emit(it) }
                    }
                }
            }.flowOn(Dispatchers.IO)
        }

        // 客户端并行直连 Apple CMS V10（单源失败自动回退自定义代理；开启过滤成人时跳过成人源与成人分类）
        val adultCategoryRegex = Regex("伦理|情色|福利|成人|写真|三级|里番|无码|有码|美女视频|涩|AV", RegexOption.IGNORE_CASE)
        val filteredSources = if (config.filterAdult) sources.filterNot { it.isAdult } else sources

        return channelFlow {
            val allResults = mutableListOf<SearchResultItem>()
            coroutineScope {
                filteredSources.take(50).map { src ->
                    async(Dispatchers.IO) {
                        val start = System.currentTimeMillis()
                        val items = runCatching {
                            val sep = if (src.url.contains('?')) '&' else '?'
                            val target = "${src.url.trimEnd('/')}${sep}ac=videolist&wd=${enc(keyword)}&pg=1"
                            val raw = fetchTextWithFallback(target, config, mapOf("Accept" to "application/json"))
                            val parsed = M3uAndCmsParser.parseCmsSearchList(raw, src)
                            val relevant = VodAggregator.filterRelevant(parsed, keyword)
                            if (config.filterAdult) {
                                relevant.filterNot { item ->
                                    item.isAdult == true || (!item.typeName.isNullOrBlank() && adultCategoryRegex.containsMatchIn(item.typeName))
                                }
                            } else relevant
                        }
                        val ms = (System.currentTimeMillis() - start).toInt()
                        if (items.isSuccess) {
                            val list = items.getOrDefault(emptyList())
                            synchronized(allResults) { allResults.addAll(list) }
                            send(SearchStreamChunk(type = "source", sourceKey = src.key, ok = true, list = list, ms = ms))
                        } else {
                            send(SearchStreamChunk(type = "source", sourceKey = src.key, ok = false, error = items.exceptionOrNull()?.message, ms = ms))
                        }
                    }
                }.awaitAll()
            }
            send(SearchStreamChunk(type = "done", list = allResults.distinctBy { "${it.sourceKey}_${it.vodId}" }))
        }
    }

    suspend fun getVodDetail(
        vodId: String,
        source: SourceConfig,
        config: ServerConnectionConfig,
        serverVerified: Boolean,
    ): Result<VideoDetail> = withContext(Dispatchers.IO) {
        runCatching {
            val sep = if (source.url.contains('?')) '&' else '?'
            val target = "${source.url.trimEnd('/')}${sep}ac=videolist&ids=${enc(vodId)}"
            val direct = runCatching {
                val raw = fetchTextWithFallback(target, config, mapOf("Accept" to "application/json"))
                M3uAndCmsParser.parseCmsDetail(raw, source) ?: error("未找到分集地址")
            }
            if (direct.isSuccess) return@runCatching direct.getOrThrow()

            // 直连失败（如源站需爬详情页 HTML 或封本地 IP）→ 自动回退到 LibreTV 服务端 /api/detail
            if (serverVerified && config.baseUrl.isNotBlank()) {
                val srcJson = json.encodeToString(
                    SourcePayload(source.key, source.name, source.url, source.detail, source.isAdult)
                )
                val req = buildServerRequest(
                    config,
                    "/api/detail?id=${enc(vodId)}&source=${enc(srcJson)}"
                ).get().build()
                okHttpClient.newCall(req).execute().use { res ->
                    val text = res.body?.string().orEmpty()
                    if (!res.isSuccessful) error("详情加载失败 (HTTP ${res.code})")
                    return@runCatching json.decodeFromString<VideoDetail>(text)
                }
            }
            throw direct.exceptionOrNull() ?: IllegalStateException("获取影片详情失败")
        }
    }

    suspend fun importSubscription(
        subUrl: String,
        config: ServerConnectionConfig,
        serverVerified: Boolean,
    ): Result<ImportedConfigBundle> = withContext(Dispatchers.IO) {
        runCatching {
            val direct = runCatching {
                val text = fetchTextWithFallback(subUrl, config, mapOf("Accept" to "application/json"))
                M3uAndCmsParser.parseSubscriptionJson(text)
            }
            if (direct.isSuccess && (direct.getOrNull()?.sources?.isNotEmpty() == true || direct.getOrNull()?.liveSources?.isNotEmpty() == true)) {
                return@runCatching direct.getOrThrow()
            }
            if (serverVerified && config.baseUrl.isNotBlank()) {
                val req = buildServerRequest(config, "/api/source-list?url=${enc(subUrl)}").get().build()
                okHttpClient.newCall(req).execute().use { res ->
                    val text = res.body?.string().orEmpty()
                    if (!res.isSuccessful) error("订阅导入失败 (HTTP ${res.code})")
                    val srvPayload = json.decodeFromString<SourceListPayload>(text)
                    return@runCatching ImportedConfigBundle(
                        name = srvPayload.name,
                        sources = srvPayload.sources,
                        liveSources = srvPayload.liveSources,
                    )
                }
            }
            throw direct.exceptionOrNull() ?: IllegalStateException("订阅解析失败")
        }
    }
}
