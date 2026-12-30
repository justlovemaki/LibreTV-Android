package com.libretv.android.data.remote

import com.libretv.android.data.model.AuthLoginResponse
import com.libretv.android.data.model.AuthStatusResponse
import com.libretv.android.data.model.BangumiCalendarDay
import com.libretv.android.data.model.BangumiCalendarResponse
import com.libretv.android.data.model.BangumiRawDay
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class LibreTvApiClient {

    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val defaultUa = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0.0.0 Mobile Safari/537.36"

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

    // ==================== URL Builders for Media3 & Coil ====================

    fun buildLiveStreamUrl(rawUrl: String, config: ServerConnectionConfig, serverVerified: Boolean): String {
        if (!rawUrl.startsWith("http", true)) return rawUrl
        if (serverVerified && config.useServerLiveProxy && config.baseUrl.isNotBlank() && config.token.isNotBlank()) {
            return "${cleanBase(config.baseUrl)}/api/live/stream?url=${enc(rawUrl)}&token=${enc(config.token)}"
        }
        return rawUrl
    }

    fun buildVodPlayUrl(rawUrl: String, config: ServerConnectionConfig, serverVerified: Boolean): String {
        if (!rawUrl.startsWith("http", true)) return rawUrl
        if (serverVerified && config.useServerVodProxy && config.baseUrl.isNotBlank() && config.token.isNotBlank()) {
            return "${cleanBase(config.baseUrl)}/api/proxy?url=${enc(rawUrl)}&token=${enc(config.token)}"
        }
        return rawUrl
    }

    fun buildImageUrl(picUrl: String?, config: ServerConnectionConfig, serverVerified: Boolean): String {
        if (picUrl.isNullOrBlank()) return ""
        if (!picUrl.startsWith("http", true)) return picUrl
        if (serverVerified && config.baseUrl.isNotBlank()) {
            val tokenPart = if (config.token.isNotBlank()) "&token=${enc(config.token)}" else ""
            return "${cleanBase(config.baseUrl)}/api/proxy?url=${enc(picUrl)}$tokenPart"
        }
        return picUrl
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

    // ==================== Home Recommendations ====================

    suspend fun getDoubanRecommend(
        config: ServerConnectionConfig,
        type: String,
        tag: String,
    ): Result<List<RecommendItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val req = buildServerRequest(
                config,
                "/api/douban?type=${enc(type)}&tag=${enc(tag)}&pageStart=0&pageSize=24"
            ).get().build()
            okHttpClient.newCall(req).execute().use { res ->
                val text = res.body?.string().orEmpty()
                if (!res.isSuccessful) error("豆瓣推荐加载失败 (HTTP ${res.code})")
                json.decodeFromString<RecommendListResponse>(text).items
            }
        }
    }

    suspend fun getHotList(
        config: ServerConnectionConfig,
        serverVerified: Boolean,
        listId: String,
    ): Result<List<RecommendItem>> = withContext(Dispatchers.IO) {
        runCatching {
            if (serverVerified && config.baseUrl.isNotBlank()) {
                val req = buildServerRequest(config, "/api/hot-list?id=${enc(listId)}").get().build()
                okHttpClient.newCall(req).execute().use { res ->
                    val text = res.body?.string().orEmpty()
                    if (!res.isSuccessful) error("榜单加载失败 (HTTP ${res.code})")
                    return@runCatching json.decodeFromString<RecommendListResponse>(text).items
                }
            }
            // 客户端独立直连 60s API（无服务端时也能展示影视热榜）
            fetchStandaloneHotList(listId)
        }
    }

    private fun fetchStandaloneHotList(listId: String): List<RecommendItem> {
        val (endpoint, isTv) = when (listId) {
            "douban_movie_weekly" -> "/v2/douban/weekly?type=movie" to false
            "douban_tv_chinese" -> "/v2/douban/weekly?type=tv_chinese" to true
            "douban_tv_global" -> "/v2/douban/weekly?type=tv_global" to true
            "douban_show_chinese" -> "/v2/douban/weekly?type=show_chinese" to true
            "douban_show_global" -> "/v2/douban/weekly?type=show_global" to true
            "baidu_teleplay" -> "/v2/baidu/teleplay" to true
            else -> "/v2/douban/weekly?type=movie" to false
        }
        val bases = listOf("https://60s.crystelf.top", "https://60s.viki.moe")
        var lastErr: Throwable? = null
        for (base in bases) {
            try {
                val req = Request.Builder().url("$base$endpoint").header("User-Agent", defaultUa).get().build()
                okHttpClient.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) error("HTTP ${res.code}")
                    val root = json.parseToJsonElement(res.body?.string().orEmpty()).jsonObject
                    val dataArr = root["data"] as? JsonArray ?: return emptyList()
                    return dataArr.mapIndexedNotNull { idx, el ->
                        val o = el as? JsonObject ?: return@mapIndexedNotNull null
                        val title = o["title"]?.jsonPrimitive?.contentOrNull?.trim() ?: return@mapIndexedNotNull null
                        val cover = (o["cover_proxy"] ?: o["cover"])?.jsonPrimitive?.contentOrNull?.trim()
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

    suspend fun getBangumiCalendar(
        config: ServerConnectionConfig,
        serverVerified: Boolean,
    ): Result<List<BangumiCalendarDay>> = withContext(Dispatchers.IO) {
        runCatching {
            if (serverVerified && config.baseUrl.isNotBlank()) {
                val req = buildServerRequest(config, "/api/bangumi/calendar").get().build()
                okHttpClient.newCall(req).execute().use { res ->
                    val text = res.body?.string().orEmpty()
                    if (!res.isSuccessful) error("新番表加载失败 (HTTP ${res.code})")
                    return@runCatching json.decodeFromString<BangumiCalendarResponse>(text).days
                }
            }
            // 独立直连 Bangumi 公开日历 API
            val req = Request.Builder()
                .url("https://api.bgm.tv/calendar")
                .header("User-Agent", "LibreTV-Android/1.0")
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
    }

    // ==================== IPTV Live ====================

    suspend fun loadLivePlaylist(
        url: String,
        config: ServerConnectionConfig,
        serverVerified: Boolean,
        force: Boolean = false,
    ): Result<LivePlaylistResponse> = withContext(Dispatchers.IO) {
        runCatching {
            if (serverVerified && config.useServerPlaylist && config.baseUrl.isNotBlank()) {
                val forceQ = if (force) "&force=1" else ""
                val req = buildServerRequest(config, "/api/live/playlist?url=${enc(url)}$forceQ").get().build()
                okHttpClient.newCall(req).execute().use { res ->
                    val text = res.body?.string().orEmpty()
                    if (!res.isSuccessful) error("服务端解析失败 (HTTP ${res.code})")
                    return@runCatching json.decodeFromString<LivePlaylistResponse>(text)
                }
            }
            // 纯客户端直接下载并解析 M3U
            val req = Request.Builder().url(url).header("User-Agent", defaultUa).get().build()
            okHttpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) error("下载 M3U 失败 (HTTP ${res.code})")
                val text = res.body?.string().orEmpty()
                M3uAndCmsParser.parseM3u(text, url)
            }
        }
    }

    /** 流式测活：连服务端时走 /api/live/probe?stream=1；独立模式本地并发探测 */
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

        // 独立本地探测（OkHttp 直连）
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
                        }.getOrElse { err ->
                            LiveProbeOutcome(url = u, ok = false, error = err.message)
                        }
                        send(outcome)
                    }
                }.awaitAll()
            }
        }
    }

    suspend fun getLiveEpg(
        epgUrl: String,
        channelKey: String,
        config: ServerConnectionConfig,
        serverVerified: Boolean,
    ): Result<LiveEpgResponse> = withContext(Dispatchers.IO) {
        runCatching {
            if (!serverVerified || config.baseUrl.isBlank()) {
                error("EPG 解析需连接 LibreTV 服务端")
            }
            val req = buildServerRequest(
                config,
                "/api/live/epg?url=${enc(epgUrl)}&channel=${enc(channelKey)}"
            ).get().build()
            okHttpClient.newCall(req).execute().use { res ->
                val text = res.body?.string().orEmpty()
                if (!res.isSuccessful) error("HTTP ${res.code}")
                json.decodeFromString<LiveEpgResponse>(text)
            }
        }
    }

    // ==================== VOD Search, Detail, Subscriptions ====================

    fun searchVodStream(
        keyword: String,
        sources: List<SourceConfig>,
        config: ServerConnectionConfig,
        serverVerified: Boolean,
    ): Flow<SearchStreamChunk> {
        if (serverVerified && config.baseUrl.isNotBlank()) {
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
                    if (!res.isSuccessful) {
                        error("搜索失败 (HTTP ${res.code})")
                    }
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

        // 纯客户端并行直连 Apple CMS V10 接口搜索
        return channelFlow {
            val allResults = mutableListOf<SearchResultItem>()
            coroutineScope {
                sources.take(25).map { src ->
                    async(Dispatchers.IO) {
                        val start = System.currentTimeMillis()
                        val items = runCatching {
                            val sep = if (src.url.contains('?')) '&' else '?'
                            val req = Request.Builder()
                                .url("${src.url.trimEnd('/')}${sep}ac=videolist&wd=${enc(keyword)}&pg=1")
                                .header("User-Agent", defaultUa)
                                .get()
                                .build()
                            okHttpClient.newCall(req).execute().use { res ->
                                if (!res.isSuccessful) error("HTTP ${res.code}")
                                M3uAndCmsParser.parseCmsSearchList(res.body?.string().orEmpty(), src)
                            }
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
            // 纯客户端直连 Apple CMS 获取详情
            val sep = if (source.url.contains('?')) '&' else '?'
            val req = Request.Builder()
                .url("${source.url.trimEnd('/')}${sep}ac=videolist&ids=${enc(vodId)}")
                .header("User-Agent", defaultUa)
                .get()
                .build()
            okHttpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) error("详情请求失败 (HTTP ${res.code})")
                M3uAndCmsParser.parseCmsDetail(res.body?.string().orEmpty(), source)
                    ?: error("未找到可播放的分集地址")
            }
        }
    }

    suspend fun importSubscription(
        subUrl: String,
        config: ServerConnectionConfig,
        serverVerified: Boolean,
    ): Result<SourceListPayload> = withContext(Dispatchers.IO) {
        runCatching {
            if (serverVerified && config.baseUrl.isNotBlank()) {
                val req = buildServerRequest(config, "/api/source-list?url=${enc(subUrl)}").get().build()
                okHttpClient.newCall(req).execute().use { res ->
                    val text = res.body?.string().orEmpty()
                    if (!res.isSuccessful) error("订阅导入失败 (HTTP ${res.code})")
                    return@runCatching json.decodeFromString<SourceListPayload>(text)
                }
            }
            // 纯客户端直接下载并解析 LibreTV-SourceList / TVBOX 订阅
            val req = Request.Builder().url(subUrl).header("User-Agent", defaultUa).get().build()
            okHttpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) error("订阅下载失败 (HTTP ${res.code})")
                M3uAndCmsParser.parseSubscriptionJson(res.body?.string().orEmpty())
            }
        }
    }
}
