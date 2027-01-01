package com.libretv.android.data.remote

import com.libretv.android.data.config.AppEndpoints
import com.libretv.android.data.model.AuthLoginResponse
import com.libretv.android.data.model.AuthStatusResponse
import com.libretv.android.data.model.BangumiCalendarDay
import com.libretv.android.data.model.BangumiCalendarResponse
import com.libretv.android.data.model.BangumiRawDay
import com.libretv.android.data.model.DoubanCategories
import com.libretv.android.data.model.EpisodeItem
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
import com.libretv.android.tvbox.ResolvedPlayMedia
import com.libretv.android.tvbox.TvBoxSpiderManager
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
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.ConnectionSpec
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.IDN
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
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

    @Volatile
    var tvBoxSpiderManager: TvBoxSpiderManager? = null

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
    private val doubanMobileUa = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"
    private val bangumiUa = AppEndpoints.PROJECT_USER_AGENT
    // 首页推荐/热榜/新番专用轻量客户端：复用连接池，单节点快速失败以便及时切入下一个 CDN 镜像
    private val recommendHttpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }
    // 记录每个 (type|tag) 首页实际命中的 sort，确保后续分页与首页保持同一排序
    private val doubanEffectiveSortCache = ConcurrentHashMap<String, String>()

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
        // 豆瓣图优先：公共 CDN 镜像（腾讯/阿里）→ 原站直连（带 Referer）→ 官方备用子域 → 自定义/服务端兜底
        if (picUrl.contains("doubanio.com", ignoreCase = true)) {
            val doubanImgRegex = Regex("img\\d+\\.doubanio\\.com")
            AppEndpoints.Douban.IMAGE_MIRROR_HOSTS.forEach { host ->
                candidates.add(picUrl.replace(doubanImgRegex, host))
            }
            candidates.add(picUrl)
            candidates.add(picUrl.replace(doubanImgRegex, AppEndpoints.Douban.IMAGE_FALLBACK_HOST))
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
        val primaryJsdelivr = AppEndpoints.GitHubMirror.JSDELIVR_PRIMARY_HOST
        if (url.contains("raw.githubusercontent.com")) {
            list.add("${AppEndpoints.GitHubMirror.RAW_PROXY_PREFIX}$url")
            // raw.githubusercontent.com/<user>/<repo>/<branch>/<path> -> <primaryJsdelivr>/gh/<user>/<repo>@<branch>/<path>
            val m = Regex("""https?://raw\.githubusercontent\.com/([^/]+)/([^/]+)/([^/]+)/(.+)""").find(url)
            if (m != null) {
                list.add("https://$primaryJsdelivr/gh/${m.groupValues[1]}/${m.groupValues[2]}@${m.groupValues[3]}/${m.groupValues[4]}")
            }
        } else if (url.contains("$primaryJsdelivr/gh/")) {
            AppEndpoints.GitHubMirror.JSDELIVR_FALLBACK_HOSTS.forEach { host ->
                list.add(url.replace(primaryJsdelivr, host))
            }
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

    /**
     * 豆瓣分类推荐（支持分页加载更多）：
     * 1. 原站直连 movie.douban.com（带 Referer 与 sort 自动回退）
     * 2. 内置 cmliussss CDN 镜像（腾讯云 .net → 阿里云 .com）
     * 3. 用户自定义回退代理（如有）
     * 4. 已连 LibreTV 服务端回退（如有）
     */
    suspend fun getDoubanRecommend(
        config: ServerConnectionConfig,
        serverVerified: Boolean,
        type: String,
        tag: String,
        pageStart: Int = 0,
        pageSize: Int = 30,
    ): Result<List<RecommendItem>> = withContext(Dispatchers.IO) {
        try {
            val cacheKey = "$type|$tag"
            val defaultSort = if (type == "movie" && tag in DoubanCategories.MOVIE_RANK_FIRST_TAGS) "rank" else "recommend"
            val preferredSort = doubanEffectiveSortCache[cacheKey] ?: defaultSort
            // 仅首页(pageStart==0)允许在「HTTP成功但返回空列表」时回退其它 sort；
            // 分页加载始终沿用首页已验证生效的 sort，避免翻页乱序或重复。
            val sortCandidates = if (pageStart == 0) {
                listOf(preferredSort, defaultSort, "rank", "time", "recommend").distinct()
            } else {
                listOf(preferredSort)
            }

            fun buildDoubanPath(sort: String): String =
                "/j/search_subjects?type=${enc(type)}&tag=${enc(tag)}&sort=$sort&page_limit=$pageSize&page_start=$pageStart"

            val directAndMirrorBases = AppEndpoints.Douban.RECOMMEND_BASES

            var lastErr: Throwable? = null
            var confirmedEmpty = false
            for (base in directAndMirrorBases) {
                var baseGotEmpty = false
                for (sort in sortCandidates) {
                    val target = "$base${buildDoubanPath(sort)}"
                    val attempt = try {
                        val req = Request.Builder()
                            .url(target)
                            .header("User-Agent", defaultUa)
                            .header("Referer", AppEndpoints.Douban.REFERER_WEB)
                            .header("Accept", "application/json")
                            .get()
                            .build()
                        recommendHttpClient.newCall(req).execute().use { res ->
                            if (!res.isSuccessful) error("HTTP ${res.code}")
                            Result.success(parseDoubanSubjects(res.body?.string().orEmpty(), type == "tv"))
                        }
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        Result.failure(t)
                    }
                    if (attempt.isSuccess) {
                        val list = attempt.getOrDefault(emptyList())
                        if (list.isNotEmpty()) {
                            if (pageStart == 0) doubanEffectiveSortCache[cacheKey] = sort
                            return@withContext Result.success(list)
                        }
                        baseGotEmpty = true
                    } else {
                        // 当前节点出现网络故障 / 403 限流时立即切下一个镜像，不在故障节点上重复打其他 sort
                        lastErr = attempt.exceptionOrNull()
                        baseGotEmpty = false
                        break
                    }
                }
                if (baseGotEmpty) {
                    confirmedEmpty = true
                    // 该节点所有候选 sort 均返回合法空数组（如分页翻到底），无需继续重复打镜像
                    break
                }
            }
            // 分页翻到末尾返回空列表属于正常结束，不再报错
            if (pageStart > 0 && confirmedEmpty) {
                return@withContext Result.success(emptyList())
            }

            // 回退 1：自定义代理（仅在直连与内置镜像均未拿到有效数据时触发）
            if (!confirmedEmpty && config.fallbackProxyUrl.isNotBlank()) {
                var proxyGotEmpty = false
                for (sort in sortCandidates) {
                    val target = "${AppEndpoints.Douban.WEB_BASE}${buildDoubanPath(sort)}"
                    val proxyAttempt = try {
                        val req = Request.Builder()
                            .url(applyProxyTemplate(config.fallbackProxyUrl, target))
                            .header("User-Agent", defaultUa)
                            .header("Accept", "application/json")
                            .get()
                            .build()
                        recommendHttpClient.newCall(req).execute().use { res ->
                            if (!res.isSuccessful) error("HTTP ${res.code}")
                            Result.success(parseDoubanSubjects(res.body?.string().orEmpty(), type == "tv"))
                        }
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        Result.failure(t)
                    }
                    if (proxyAttempt.isSuccess) {
                        val list = proxyAttempt.getOrDefault(emptyList())
                        if (list.isNotEmpty()) {
                            if (pageStart == 0) doubanEffectiveSortCache[cacheKey] = sort
                            return@withContext Result.success(list)
                        }
                        proxyGotEmpty = true
                    } else {
                        break
                    }
                }
                if (pageStart > 0 && proxyGotEmpty) {
                    return@withContext Result.success(emptyList())
                }
            }

            // 回退 2：若已连 LibreTV 服务端，则走服务端接口
            if (serverVerified && config.baseUrl.isNotBlank()) {
                val req = buildServerRequest(
                    config,
                    "/api/douban?type=${enc(type)}&tag=${enc(tag)}&pageStart=$pageStart&pageSize=$pageSize"
                ).get().build()
                recommendHttpClient.newCall(req).execute().use { res ->
                    val text = res.body?.string().orEmpty()
                    if (!res.isSuccessful) error("豆瓣推荐加载失败 (HTTP ${res.code})")
                    return@withContext Result.success(json.decodeFromString<RecommendListResponse>(text).items)
                }
            }

            Result.failure(lastErr ?: IllegalStateException("豆瓣推荐获取失败"))
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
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
     * 影视热榜：直连 60s 主实例 → 官方实例回退 → 自定义回退代理 → 可选 LibreTV 服务端回退；
     * 因豆瓣周榜上游仅返回 Top 10（扣去焦点卡片后仅剩 9 条），不足 24 条时自动补齐同分类豆瓣热门片单（去重）。
     */
    suspend fun getHotList(
        config: ServerConnectionConfig,
        serverVerified: Boolean,
        listId: String,
    ): Result<List<RecommendItem>> = withContext(Dispatchers.IO) {
        try {
            val baseList = try {
                fetchStandaloneHotList(listId, config).takeIf { it.isNotEmpty() }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            } ?: run {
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

            if (baseList.size >= 24) return@withContext Result.success(baseList)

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
            Result.success(merged)
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun fetchStandaloneHotList(listId: String, config: ServerConnectionConfig): List<RecommendItem> {
        val (endpoint, isTv, rexxarCollectionId) = when (listId) {
            "douban_movie_weekly" -> Triple("/v2/douban/weekly/movie", false, "movie_weekly_best")
            "douban_tv_chinese" -> Triple("/v2/douban/weekly/tv_chinese", true, "tv_chinese_best_weekly")
            "douban_tv_global" -> Triple("/v2/douban/weekly/tv_global", true, "tv_global_best_weekly")
            "douban_show_chinese" -> Triple("/v2/douban/weekly/show_chinese", true, "show_chinese_best_weekly")
            "douban_show_global" -> Triple("/v2/douban/weekly/show_global", true, "show_global_best_weekly")
            "baidu_teleplay" -> Triple("/v2/baidu/teleplay", true, null)
            else -> Triple("/v2/douban/weekly/movie", false, "movie_weekly_best")
        }
        val bases = AppEndpoints.HotList.API_BASES
        var lastErr: Throwable? = null

        // 1. 优先 60s 双实例直连
        for (base in bases) {
            try {
                val req = Request.Builder()
                    .url("$base$endpoint")
                    .header("User-Agent", bangumiUa)
                    .header("Accept", "application/json")
                    .get()
                    .build()
                recommendHttpClient.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) error("HTTP ${res.code}")
                    val parsed = parseHotListItems(res.body?.string().orEmpty(), isTv)
                    if (parsed.isNotEmpty()) return parsed
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                lastErr = t
            }
        }

        // 2. 若 60s 双实例均不可用，5 个豆瓣周榜自动回退豆瓣 Rexxar CDN 镜像（腾讯/阿里/原站）
        if (rexxarCollectionId != null) {
            val rexxarPath = "/rexxar/api/v2/subject_collection/$rexxarCollectionId/items?start=0&count=20"
            for (base in AppEndpoints.Douban.REXXAR_BASES) {
                try {
                    val req = Request.Builder()
                        .url("$base$rexxarPath")
                        .header("User-Agent", doubanMobileUa)
                        .header("Referer", AppEndpoints.Douban.REFERER_MOBILE)
                        .header("Accept", "application/json")
                        .get()
                        .build()
                    recommendHttpClient.newCall(req).execute().use { res ->
                        if (!res.isSuccessful) error("HTTP ${res.code}")
                        val parsed = parseDoubanRexxarItems(res.body?.string().orEmpty(), isTv)
                        if (parsed.isNotEmpty()) return parsed
                    }
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    lastErr = t
                }
            }
        }

        // 3. 若配置了自定义回退代理，经代理重试 60s 实例
        if (config.fallbackProxyUrl.isNotBlank()) {
            for (base in bases) {
                try {
                    val req = Request.Builder()
                        .url(applyProxyTemplate(config.fallbackProxyUrl, "$base$endpoint"))
                        .header("User-Agent", bangumiUa)
                        .header("Accept", "application/json")
                        .get()
                        .build()
                    recommendHttpClient.newCall(req).execute().use { res ->
                        if (!res.isSuccessful) error("HTTP ${res.code}")
                        val parsed = parseHotListItems(res.body?.string().orEmpty(), isTv)
                        if (parsed.isNotEmpty()) return parsed
                    }
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    lastErr = t
                }
            }
        }

        throw lastErr ?: IllegalStateException("热榜获取失败")
    }

    private fun parseDoubanRexxarItems(rawJson: String, isTv: Boolean): List<RecommendItem> {
        val root = json.parseToJsonElement(rawJson).jsonObject
        val arr = root["subject_collection_items"] as? JsonArray ?: return emptyList()
        return arr.mapIndexedNotNull { idx, el ->
            val o = el as? JsonObject ?: return@mapIndexedNotNull null
            val title = o["title"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                ?: return@mapIndexedNotNull null
            val picObj = o["pic"] as? JsonObject
            val coverObj = o["cover"] as? JsonObject
            val cover = (
                picObj?.get("large")?.jsonPrimitive?.contentOrNull
                    ?: picObj?.get("normal")?.jsonPrimitive?.contentOrNull
                    ?: coverObj?.get("url")?.jsonPrimitive?.contentOrNull
                    ?: (o["cover"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
                )?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapIndexedNotNull null
            val ratingObj = o["rating"] as? JsonObject
            val ratingVal = ratingObj?.get("value")?.jsonPrimitive?.doubleOrNull
            val rating = ratingVal?.takeIf { it > 0.0 }?.let { String.format(Locale.US, "%.1f", it) }
            val id = o["id"]?.jsonPrimitive?.contentOrNull ?: "rexxar_$idx"
            RecommendItem(id = id, title = title, cover = cover, rating = rating, isTv = isTv)
        }
    }

    private fun parseHotListItems(rawJson: String, isTv: Boolean): List<RecommendItem> {
        val root = json.parseToJsonElement(rawJson).jsonObject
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

    /** Bangumi 新番表：直连 api.bgm.tv → 自定义回退代理 → 可选服务端回退 */
    suspend fun getBangumiCalendar(
        config: ServerConnectionConfig,
        serverVerified: Boolean,
    ): Result<List<BangumiCalendarDay>> = withContext(Dispatchers.IO) {
        try {
            val baseUrls = AppEndpoints.Bangumi.CALENDAR_URLS
            val candidates = buildList {
                addAll(baseUrls)
                if (config.fallbackProxyUrl.isNotBlank()) {
                    baseUrls.forEach { add(applyProxyTemplate(config.fallbackProxyUrl, it)) }
                }
            }.distinct()

            var lastErr: Throwable? = null
            for (url in candidates) {
                try {
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", bangumiUa)
                        .header("Accept", "application/json")
                        .get()
                        .build()
                    recommendHttpClient.newCall(req).execute().use { res ->
                        val text = res.body?.string().orEmpty()
                        if (!res.isSuccessful) error("Bangumi API 返回 HTTP ${res.code}")
                        val days = parseBangumiCalendar(text)
                        if (days.isNotEmpty()) return@withContext Result.success(days)
                    }
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    lastErr = t
                }
            }

            if (serverVerified && config.baseUrl.isNotBlank()) {
                val req = buildServerRequest(config, "/api/bangumi/calendar").get().build()
                okHttpClient.newCall(req).execute().use { res ->
                    val text = res.body?.string().orEmpty()
                    if (!res.isSuccessful) error("新番表加载失败 (HTTP ${res.code})")
                    return@withContext Result.success(json.decodeFromString<BangumiCalendarResponse>(text).days)
                }
            }
            Result.failure(lastErr ?: IllegalStateException("新番放送表获取失败"))
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun parseBangumiCalendar(rawJson: String): List<BangumiCalendarDay> {
        val rawDays = json.decodeFromString<List<BangumiRawDay>>(rawJson)
        return rawDays.mapNotNull { d ->
            val weekday = d.weekday?.id?.takeIf { it in 1..7 } ?: return@mapNotNull null
            BangumiCalendarDay(
                weekday = weekday,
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
                },
            )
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
                .url("${AppEndpoints.SearchSuggest.IQIYI_URL_PREFIX}${enc(q)}")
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
                .url("${AppEndpoints.SearchSuggest.BILIBILI_URL_PREFIX}${enc(q)}")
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
            .connectTimeout(7, TimeUnit.SECONDS)
            .readTimeout(7, TimeUnit.SECONDS)
            .writeTimeout(7, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    /**
     * 单个点播源测活（与 LibreTV Web `/api/source/test` 完全一致）：
     * 1. 请求 `${url}?ac=videolist&wd=test`（单次超时 8s，遇瞬时连接重置/超时自动重试 1 次，降低移动/联通抖动误杀）；
     * 2. 严格校验 HTTP 2xx、响应体必须能解析为合法 JSON 对象，且 `list` 字段为数组或 null/缺省；
     * 3. 非 JSON 文本（如「暂不支持搜索」或运营商拦截页）直接判失效并保留简洁提示。
     */
    suspend fun probeSingleVodSource(
        source: SourceConfig,
        config: ServerConnectionConfig,
    ): VodSourceHealthOutcome = withContext(Dispatchers.IO) {
        if (source.isSpider) {
            val mgr = tvBoxSpiderManager
                ?: return@withContext VodSourceHealthOutcome(source.key, ok = false, ms = 0, error = "爬虫引擎未就绪")
            return@withContext mgr.probeSource(source)
        }
        val cleanUrl = source.url.trim().trimEnd('/')
        if (!cleanUrl.startsWith("http://", true) && !cleanUrl.startsWith("https://", true)) {
            return@withContext VodSourceHealthOutcome(source.key, ok = false, ms = 0, error = "无效的源地址")
        }
        val sep = if (cleanUrl.contains('?')) '&' else '?'
        val target = "${cleanUrl}${sep}ac=videolist&wd=test"

        fun runOnce(): Pair<VodSourceHealthOutcome, Boolean> {
            val start = System.currentTimeMillis()
            return runCatching {
                val req = Request.Builder()
                    .url(target)
                    .header("User-Agent", defaultUa)
                    .header("Accept", "application/json")
                    .get()
                    .build()
                vodProbeHttpClient.newCall(req).execute().use { res ->
                    val ms = (System.currentTimeMillis() - start).toInt()
                    if (!res.isSuccessful) {
                        return@use VodSourceHealthOutcome(source.key, ok = false, ms = ms, error = "HTTP ${res.code}") to (res.code >= 500)
                    }
                    val rawBody = res.body?.string()?.trimStart('\uFEFF')?.trim().orEmpty()
                    if (rawBody.isEmpty()) {
                        return@use VodSourceHealthOutcome(source.key, ok = false, ms = ms, error = "响应为空") to true
                    }
                    val parsedRoot = runCatching { json.parseToJsonElement(rawBody) }.getOrNull()
                    if (parsedRoot !is JsonObject) {
                        val hint = if (!rawBody.startsWith("<") && rawBody.length in 1..24) {
                            rawBody.replace(Regex("\\s+"), " ")
                        } else {
                            "非有效搜索接口"
                        }
                        return@use VodSourceHealthOutcome(source.key, ok = false, ms = ms, error = hint) to false
                    }
                    val listEl = parsedRoot["list"]
                    val count = when {
                        listEl == null || listEl is JsonNull -> 0
                        listEl is JsonArray -> {
                            // 拦截「关闭搜索后强行返回最新目录（通常 20 条无关片单）」的假存活采集站（如无尽/最大）
                            // MacCMS 搜索会命中 vod_name / vod_sub / vod_en / vod_tag（如英文别名含 The Test）
                            if (listEl.size >= 10) {
                                val hasRelevant = listEl.any { el ->
                                    val obj = el as? JsonObject ?: return@any false
                                    listOf("vod_name", "vod_sub", "vod_en", "vod_tag").any { field ->
                                        (obj[field] as? JsonPrimitive)?.contentOrNull
                                            ?.contains("test", ignoreCase = true) == true
                                    }
                                }
                                if (!hasRelevant) {
                                    return@use VodSourceHealthOutcome(
                                        source.key,
                                        ok = false,
                                        ms = ms,
                                        error = "不支持搜索",
                                    ) to false
                                }
                            }
                            listEl.size
                        }
                        else -> return@use VodSourceHealthOutcome(source.key, ok = false, ms = ms, error = "返回格式无效") to false
                    }
                    VodSourceHealthOutcome(source.key, ok = true, ms = ms, count = count) to false
                }
            }.getOrElse { err ->
                val ms = (System.currentTimeMillis() - start).toInt()
                val isTimeout = err is java.io.InterruptedIOException ||
                    err.javaClass.simpleName.contains("Timeout", true) ||
                    err.message?.contains("timeout", true) == true
                val msg = if (isTimeout) "超时" else "无法连接"
                VodSourceHealthOutcome(source.key, ok = false, ms = ms, error = msg) to true
            }
        }

        val (first, shouldRetry) = runOnce()
        if (first.ok || !shouldRetry) return@withContext first
        runOnce().first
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
            val spiderSemaphore = Semaphore(4)
            coroutineScope {
                filteredSources.take(50).map { src ->
                    async(Dispatchers.IO) {
                        val start = System.currentTimeMillis()
                        val items = runCatching {
                            val parsed = if (src.isSpider) {
                                val mgr = tvBoxSpiderManager ?: error("爬虫引擎未就绪")
                                spiderSemaphore.withPermit { mgr.search(src, keyword) }
                            } else {
                                val sep = if (src.url.contains('?')) '&' else '?'
                                val target = "${src.url.trimEnd('/')}${sep}ac=videolist&wd=${enc(keyword)}&pg=1"
                                val raw = fetchTextWithFallback(target, config, mapOf("Accept" to "application/json"))
                                M3uAndCmsParser.parseCmsSearchList(raw, src)
                            }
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
        if (source.isSpider) {
            val mgr = tvBoxSpiderManager ?: return@withContext Result.failure(IllegalStateException("爬虫引擎未就绪"))
            return@withContext runCatching { mgr.getDetail(source, vodId) }
        }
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

    /** 解析单个分集的实际可播地址与自定义请求头（普通 CMS 直接返回，TVBox type=3 调用 playerContent） */
    suspend fun resolveVodEpisodePlay(
        source: SourceConfig,
        episode: EpisodeItem,
    ): Result<ResolvedPlayMedia> = withContext(Dispatchers.IO) {
        if (!source.isSpider) {
            return@withContext Result.success(ResolvedPlayMedia(url = episode.url))
        }
        val mgr = tvBoxSpiderManager ?: return@withContext Result.failure(IllegalStateException("爬虫引擎未就绪"))
        runCatching {
            mgr.resolvePlayUrl(
                source = source,
                flag = episode.flag.orEmpty(),
                epId = episode.url,
                altTargets = episode.altTargets,
            )
        }
    }

    /** 将含中文域名/中文路径的 URL 转为 ASCII Punycode + UTF-8 百分号编码，兼容各类 TVBox 订阅链接 */
    private fun normalizeIdnUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        return runCatching {
            val m = Regex("""^(https?://)([^/?#]+)(.*)$""", RegexOption.IGNORE_CASE).find(trimmed) ?: return trimmed
            val scheme = m.groupValues[1]
            val authority = m.groupValues[2]
            val rest = m.groupValues[3]
            val hostPort = authority.substringAfterLast('@')
            val userInfo = if (authority.contains('@')) authority.substringBeforeLast('@') + "@" else ""
            val host = hostPort.substringBefore(':')
            val portPart = if (hostPort.contains(':')) ":" + hostPort.substringAfter(':') else ""
            val asciiHost = IDN.toASCII(host)
            val encodedRest = buildString(rest.length) {
                for (ch in rest) {
                    if (ch.code in 0x21..0x7E) {
                        append(ch)
                    } else {
                        ch.toString().toByteArray(Charsets.UTF_8).forEach { b ->
                            append(String.format(Locale.US, "%%%02X", b.toInt() and 0xFF))
                        }
                    }
                }
            }
            "$scheme$userInfo$asciiHost$portPart$encodedRest"
        }.getOrDefault(trimmed)
    }

    private fun fetchBytesWithFallback(
        url: String,
        config: ServerConnectionConfig,
        userAgent: String,
        headers: Map<String, String> = emptyMap(),
    ): ByteArray {
        val candidates = buildTextFetchCandidates(url, config)
        var lastErr: Throwable? = null
        for (target in candidates) {
            try {
                val rb = Request.Builder().url(target).header("User-Agent", userAgent)
                headers.forEach { (k, v) -> rb.header(k, v) }
                recommendHttpClient.newCall(rb.get().build()).execute().use { res ->
                    if (!res.isSuccessful) error("HTTP ${res.code}")
                    val bytes = res.body?.bytes() ?: error("响应内容为空")
                    if (bytes.isEmpty()) error("响应内容为空")
                    return bytes
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                lastErr = t
            }
        }
        throw lastErr ?: IllegalStateException("请求失败")
    }

    /** 根据 TVBox 订阅原始 URL 智能推断易读分组名（如「肥猫」「饭太硬」「王二小」） */
    private fun inferTvBoxGroupName(rawUrl: String, bundleName: String?): String {
        val lower = rawUrl.lowercase()
        return when {
            rawUrl.contains("饭太硬") || lower.contains("fty") || lower.contains("sss604efuw") -> "饭太硬"
            rawUrl.contains("肥猫") || lower.contains("feimao") -> "肥猫"
            rawUrl.contains("王二小") || lower.contains("wangerxiao") || lower.contains("wex") -> "王二小"
            rawUrl.contains("盒子迷") || lower.contains("hezimi") -> "盒子迷"
            rawUrl.contains("摸鱼") || lower.contains("moyu") -> "摸鱼儿"
            lower.contains("xhztv") -> "小盒子"
            lower.contains("liucn") -> "liucn"
            !bundleName.isNullOrBlank() && bundleName != "LibreTV 网页配置导入" -> bundleName.trim().take(12)
            else -> {
                val hostMatch = Regex("""^https?://([^/?#:]+)""", RegexOption.IGNORE_CASE).find(rawUrl.trim())
                val rawHost = hostMatch?.groupValues?.getOrNull(1)?.removePrefix("www.")?.removePrefix("new.")?.removePrefix("tvbox.").orEmpty()
                val shortHost = rawHost.substringBeforeLast('.').takeIf { it.isNotBlank() } ?: rawHost
                shortHost.take(12).ifBlank { "TVBox" }
            }
        }
    }

    suspend fun importSubscription(
        subUrl: String,
        config: ServerConnectionConfig,
        serverVerified: Boolean,
    ): Result<ImportedConfigBundle> = withContext(Dispatchers.IO) {
        try {
            val asciiUrl = normalizeIdnUrl(subUrl)
            // 部分 TVBox 源（如饭太硬）在 http:// 下会被网关重置连接，自动补充 https:// 候选
            val urlVariants = buildList {
                add(asciiUrl)
                if (asciiUrl.startsWith("http://", ignoreCase = true)) {
                    add("https://" + asciiUrl.removePrefix("http://").removePrefix("HTTP://"))
                }
            }.distinct()

            // 先试浏览器 UA；若返回伪装 HTML / 非法 JSON / 0 条有效源，则自动以 TVBox 标准 UA (okhttp/3.15) 重试
            val uaList = listOf(defaultUa, AppEndpoints.TVBOX_USER_AGENT)
            var lastErr: Throwable? = null
            var spiderOnlyBundle: ImportedConfigBundle? = null

            for (ua in uaList) {
                val headers = if (ua == AppEndpoints.TVBOX_USER_AGENT) emptyMap() else mapOf("Accept" to "application/json")
                for (candidateUrl in urlVariants) {
                    val attempt = try {
                        val rawBytes = fetchBytesWithFallback(candidateUrl, config, userAgent = ua, headers = headers)
                        val jsonText = M3uAndCmsParser.extractSubscriptionJsonText(rawBytes)
                        Result.success(M3uAndCmsParser.parseSubscriptionJson(jsonText))
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        Result.failure(t)
                    }
                    if (attempt.isSuccess) {
                        val bundle = attempt.getOrThrow()
                        if (bundle.sources.isNotEmpty() || bundle.liveSources.isNotEmpty()) {
                            val inferredGroup = inferTvBoxGroupName(subUrl, bundle.name)
                            val taggedSources = bundle.sources.map { s ->
                                if (s.isSpider && s.groupName.isNullOrBlank()) s.copy(groupName = inferredGroup) else s
                            }
                            return@withContext Result.success(bundle.copy(sources = taggedSources))
                        }
                        if (bundle.skippedSpiderCount > 0) {
                            spiderOnlyBundle = bundle
                        }
                    } else {
                        lastErr = attempt.exceptionOrNull()
                    }
                }
            }

            if (spiderOnlyBundle != null) {
                return@withContext Result.failure(
                    IllegalStateException(
                        "该 TVBox 配置仅含 ${spiderOnlyBundle.skippedSpiderCount} 个 JAR 爬虫源（type=3），暂不支持执行 spider.jar，未找到可用的点播或 M3U 直播源"
                    )
                )
            }

            if (serverVerified && config.baseUrl.isNotBlank()) {
                val req = buildServerRequest(config, "/api/source-list?url=${enc(subUrl)}").get().build()
                okHttpClient.newCall(req).execute().use { res ->
                    val text = res.body?.string().orEmpty()
                    if (!res.isSuccessful) error("订阅导入失败 (HTTP ${res.code})")
                    val srvPayload = json.decodeFromString<SourceListPayload>(text)
                    return@withContext Result.success(
                        ImportedConfigBundle(
                            name = srvPayload.name,
                            sources = srvPayload.sources,
                            liveSources = srvPayload.liveSources,
                        )
                    )
                }
            }
            Result.failure(lastErr ?: IllegalStateException("订阅解析失败（未发现可用的点播源或 M3U 直播源）"))
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }
}
