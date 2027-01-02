package com.fongmi.android.tv.libre.data.remote

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.fongmi.android.tv.libre.data.config.AppEndpoints
import com.fongmi.android.tv.libre.data.model.BangumiCalendarDay
import com.fongmi.android.tv.libre.data.model.BangumiCalendarResponse
import com.fongmi.android.tv.libre.data.model.BangumiRawDay
import com.fongmi.android.tv.libre.data.model.DoubanCategories
import com.fongmi.android.tv.libre.data.model.RecommendItem
import com.fongmi.android.tv.libre.data.model.RecommendListResponse
import com.fongmi.android.tv.libre.data.model.ServerConnectionConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.InputStream
import java.io.InputStreamReader
import java.net.URLEncoder
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 首页推荐与多平台榜单独立客户端（从 LibreTvApiClient 拆出）：
 * - 涵盖豆瓣分类、60s/豆瓣热榜、Bangumi 新番、红果四大榜单、黄果榜单、JavRanking 流式索引与 JavBus 目录；
 * - 所有纯解析逻辑开放为 internal 方法，支持独立单元测试直接覆盖。
 */
internal class RecommendationApiClient(
    private val okHttpClient: OkHttpClient,
    private val json: Json,
    private val jsonMediaType: MediaType,
    private val defaultUa: String,
    private val buildServerRequest: (ServerConnectionConfig, String, Boolean) -> Request.Builder,
    private val applyProxyTemplate: (String, String) -> String,
) {
    private val doubanMobileUa =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"
    private val bangumiUa = AppEndpoints.PROJECT_USER_AGENT

    private val recommendHttpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private val javRankingHttpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    private val doubanEffectiveSortCache = ConcurrentHashMap<String, String>()

    @Volatile
    private var activeHgOrigin: String? = null

    private data class JavRankingCacheSnapshot(
        val revision: String,
        val fetchedAtMs: Long,
        val buckets: Map<String, List<RecommendItem>>,
    )

    @Volatile
    private var javRankingCache: JavRankingCacheSnapshot? = null
    private val javRankingFetchLock = Any()

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    // ==================== 豆瓣分类推荐 ====================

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
                        lastErr = attempt.exceptionOrNull()
                        baseGotEmpty = false
                        break
                    }
                }
                if (baseGotEmpty) {
                    confirmedEmpty = true
                    break
                }
            }
            if (pageStart > 0 && confirmedEmpty) {
                return@withContext Result.success(emptyList())
            }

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

            if (serverVerified && config.baseUrl.isNotBlank()) {
                val req = buildServerRequest(
                    config,
                    "/api/douban?type=${enc(type)}&tag=${enc(tag)}&pageStart=$pageStart&pageSize=$pageSize",
                    false,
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

    internal fun parseDoubanSubjects(rawJson: String, isTv: Boolean): List<RecommendItem> {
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

    // ==================== 60s / 豆瓣周榜 ====================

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
                    val req = buildServerRequest(config, "/api/hot-list?id=${enc(listId)}", false).get().build()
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

    internal fun parseDoubanRexxarItems(rawJson: String, isTv: Boolean): List<RecommendItem> {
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
                    ?: (o["cover"] as? JsonPrimitive)?.contentOrNull
                )?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapIndexedNotNull null
            val ratingObj = o["rating"] as? JsonObject
            val ratingVal = ratingObj?.get("value")?.jsonPrimitive?.doubleOrNull
            val rating = ratingVal?.takeIf { it > 0.0 }?.let { String.format(Locale.US, "%.1f", it) }
            val id = o["id"]?.jsonPrimitive?.contentOrNull ?: "rexxar_$idx"
            RecommendItem(id = id, title = title, cover = cover, rating = rating, isTv = isTv)
        }
    }

    internal fun parseHotListItems(rawJson: String, isTv: Boolean): List<RecommendItem> {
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

    // ==================== Bangumi 新番放送表 ====================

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
                val req = buildServerRequest(config, "/api/bangumi/calendar", false).get().build()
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

    internal fun parseBangumiCalendar(rawJson: String): List<BangumiCalendarDay> {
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
                        rating = item.rating?.score?.takeIf { it > 0 }?.let { String.format(Locale.US, "%.1f", it) },
                        isTv = true,
                    )
                },
            )
        }
    }

    // ==================== 红果短剧四大官方热播榜 ====================

    suspend fun getHongguoRankList(
        rankSlug: String = "hot-drama",
        page: Int = 1,
    ): Result<List<RecommendItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val safeSlug = when (rankSlug) {
                "hot-real-drama", "hot-comic-drama", "hot-ai-drama" -> rankSlug
                else -> "hot-drama"
            }
            val safePage = page.coerceIn(1, 5)
            val url = if (safePage <= 1) {
                "${AppEndpoints.HongguoRank.BASE_URL}/rank/$safeSlug"
            } else {
                "${AppEndpoints.HongguoRank.BASE_URL}/rank/$safeSlug?page=$safePage"
            }
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", defaultUa)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "zh-CN,zh;q=0.9")
                .header("Referer", AppEndpoints.HongguoRank.REFERER)
                .get()
                .build()
            recommendHttpClient.newCall(req).execute().use { res ->
                val html = res.body?.string().orEmpty()
                if (!res.isSuccessful) error("HTTP ${res.code}")
                if (html.isBlank()) error("响应内容为空")
                parseHongguoRankHtml(html)
            }
        }
    }

    internal fun parseHongguoRankHtml(html: String): List<RecommendItem> {
        val articleRegex = Regex("""<article[^>]*aria-labelledby="rank-title-(\d+)"[^>]*>([\s\S]*?)</article>""")
        val imgSrcRegex = Regex("""<img[^>]+src="([^"]+)"""")
        val sourceSrcSetRegex = Regex("""<source[^>]+srcSet="([^"]+)"""")
        val scoreRegex = Regex("""(\d+(?:\.\d+)?)分""")
        val list = mutableListOf<RecommendItem>()
        val seen = HashSet<String>()
        articleRegex.findAll(html).forEach { match ->
            val seriesId = match.groupValues[1].trim()
            if (seriesId.isBlank() || !seen.add(seriesId)) return@forEach
            val body = match.groupValues[2]
            val titleMatch = Regex("""id="rank-title-${Regex.escape(seriesId)}"[^>]*>([^<]+)<""").find(body)
            val rawTitle = titleMatch?.groupValues?.get(1)?.trim().orEmpty()
            val title = decodeBasicHtmlEntities(rawTitle)
            if (title.isBlank()) return@forEach
            val rawCover = imgSrcRegex.find(body)?.groupValues?.get(1)
                ?: sourceSrcSetRegex.find(body)?.groupValues?.get(1)
                ?: ""
            val cover = decodeBasicHtmlEntities(rawCover).trim()
            val rating = scoreRegex.find(body)?.groupValues?.get(1)
                ?.toDoubleOrNull()
                ?.takeIf { it in 0.1..10.0 }
                ?.let { String.format(Locale.US, "%.1f", it) }
            list.add(
                RecommendItem(
                    id = seriesId,
                    title = title,
                    cover = cover,
                    rating = rating,
                    isTv = true,
                )
            )
        }
        return list
    }

    internal fun decodeBasicHtmlEntities(input: String): String {
        if (!input.contains('&')) return input
        return input
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
    }

    // ==================== 黄果短剧榜单 ====================

    suspend fun getHgRankList(
        rankId: String = "hot",
        page: Int = 1,
        pageSize: Int = 20,
    ): Result<List<RecommendItem>> = withContext(Dispatchers.IO) {
        val safePage = page.coerceAtLeast(1)
        val safeSize = pageSize.coerceIn(10, 40)
        val path = when (rankId) {
            "recommend" -> "/api/ranks/recommend"
            "potential" -> "/api/ranks/potential"
            "videos_hot" -> "/api/videos?page=$safePage&size=$safeSize&sort=hot"
            "videos_new" -> "/api/videos?page=$safePage&size=$safeSize&sort=new"
            else -> "/api/ranks/hot"
        }
        val payloadJson = buildJsonObject {
            put("method", JsonPrimitive("GET"))
            put("path", JsonPrimitive(path))
            put("body", JsonPrimitive(""))
            put("content_type", JsonPrimitive(""))
        }.toString()

        val baseOrigins = AppEndpoints.HgRank.ORIGINS
        val orderedOrigins = activeHgOrigin?.takeIf { it in baseOrigins }?.let { active ->
            listOf(active) + baseOrigins.filter { it != active }
        } ?: baseOrigins

        var lastErr: Throwable? = null
        for (origin in orderedOrigins) {
            try {
                val bodyText = fetchHgPublicEndpoint(origin, payloadJson)
                val items = parseHgRankItems(bodyText, origin)
                if (items.isNotEmpty() || safePage > 1) {
                    activeHgOrigin = origin
                    return@withContext Result.success(items)
                }
            } catch (t: Throwable) {
                lastErr = t
            }
        }
        Result.failure(lastErr ?: IllegalStateException("短剧榜单加载失败"))
    }

    private fun fetchHgPublicEndpoint(origin: String, payloadJson: String): String {
        val endpoints = listOf("$origin/api/public/request", "$origin/api/edge/request")
        var lastErr: Throwable? = null
        for (endpoint in endpoints) {
            try {
                val req = Request.Builder()
                    .url(endpoint)
                    .header("User-Agent", defaultUa)
                    .header("Accept", "application/json")
                    .header("Referer", "$origin/")
                    .header("X-HG-Public-JSON", "1")
                    .post(payloadJson.toRequestBody(jsonMediaType))
                    .build()
                recommendHttpClient.newCall(req).execute().use { res ->
                    if (res.code == 404 || res.code == 405) {
                        lastErr = IllegalStateException("HTTP ${res.code}")
                        return@use
                    }
                    val text = res.body?.string().orEmpty()
                    if (!res.isSuccessful) error("HTTP ${res.code}")
                    if (text.isBlank()) error("响应内容为空")
                    return text
                }
            } catch (t: Throwable) {
                lastErr = t
            }
        }
        throw lastErr ?: IllegalStateException("上游接口不可用")
    }

    internal fun parseHgRankItems(rawJson: String, origin: String): List<RecommendItem> {
        val root = json.parseToJsonElement(rawJson) as? JsonObject ?: return emptyList()
        val dataObj = (root["data"] as? JsonObject) ?: root
        val arr = (dataObj["items"] as? JsonArray) ?: return emptyList()
        val frag = AppEndpoints.HgRank.IMG_AES_FRAGMENT
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val title = (o["title"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (title.isBlank()) return@mapNotNull null
            val id = ((o["video_id"] ?: o["id"]) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty().ifBlank { title }
            val rawCover = (o["cover"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val fullCover = when {
                rawCover.isBlank() -> ""
                rawCover.startsWith("//") -> "https:$rawCover"
                rawCover.startsWith("/") -> "$origin$rawCover"
                else -> rawCover
            }
            val taggedCover = if (fullCover.startsWith("http", ignoreCase = true) && !fullCover.contains("#$frag")) {
                "$fullCover#$frag"
            } else fullCover
            val score = (o["score"] as? JsonPrimitive)?.doubleOrNull
                ?.takeIf { it > 0.0 }
                ?.let { String.format(Locale.US, "%.1f", it) }
            val epCount = (o["episode_count"] as? JsonPrimitive)?.intOrNull ?: 0
            RecommendItem(
                id = id,
                title = title,
                cover = taggedCover,
                rating = score,
                isTv = epCount > 1,
            )
        }
    }

    // ==================== JavRanking 简体流式榜单 ====================

    suspend fun getJavRankingList(
        tabId: String = "all",
        offset: Int = 0,
        limit: Int = 24,
    ): Result<List<RecommendItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val buckets = loadOrRefreshJavRankingBuckets()
            val full = buckets[tabId] ?: buckets["all"].orEmpty()
            val start = offset.coerceAtLeast(0)
            if (start >= full.size) emptyList()
            else full.subList(start, (start + limit.coerceIn(10, 50)).coerceAtMost(full.size))
        }
    }

    private fun loadOrRefreshJavRankingBuckets(): Map<String, List<RecommendItem>> {
        val softTtlMs = 12L * 60L * 60L * 1000L
        val existing = javRankingCache
        val now = System.currentTimeMillis()
        if (existing != null && (now - existing.fetchedAtMs) < softTtlMs) {
            return existing.buckets
        }
        synchronized(javRankingFetchLock) {
            val rechecked = javRankingCache
            val ts = System.currentTimeMillis()
            if (rechecked != null && (ts - rechecked.fetchedAtMs) < softTtlMs) {
                return rechecked.buckets
            }
            val remoteRevision = fetchJavRankingManifestRevision()
            if (rechecked != null && !remoteRevision.isNullOrBlank() && remoteRevision == rechecked.revision) {
                javRankingCache = rechecked.copy(fetchedAtMs = ts)
                return rechecked.buckets
            }
            val parsedBuckets = streamParseJavRankingIndex()
            val snapshot = JavRankingCacheSnapshot(
                revision = remoteRevision.orEmpty(),
                fetchedAtMs = System.currentTimeMillis(),
                buckets = parsedBuckets,
            )
            javRankingCache = snapshot
            return parsedBuckets
        }
    }

    private fun fetchJavRankingManifestRevision(): String? = runCatching {
        val req = Request.Builder()
            .url(AppEndpoints.JavRanking.MANIFEST_URL)
            .header("User-Agent", defaultUa)
            .header("Accept", "application/json")
            .get()
            .build()
        recommendHttpClient.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return@runCatching null
            val text = res.body?.string().orEmpty()
            if (text.isBlank()) return@runCatching null
            val obj = json.parseToJsonElement(text) as? JsonObject ?: return@runCatching null
            (obj["revision"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        }
    }.getOrNull()

    private data class JrCandidate(
        val id: Long,
        val code: String,
        val title: String,
        val score: Int,
        val scope: Int,
        val cover: String,
        val date: String,
        val rank: Int,
        val firstActor: String,
    )

    private fun streamParseJavRankingIndex(): Map<String, List<RecommendItem>> {
        val req = Request.Builder()
            .url(AppEndpoints.JavRanking.INDEX_URL)
            .header("User-Agent", defaultUa)
            .header("Accept", "application/json")
            .get()
            .build()
        javRankingHttpClient.newCall(req).execute().use { res ->
            if (!res.isSuccessful) error("HTTP ${res.code}")
            val bodyStream = res.body?.byteStream() ?: error("响应流为空")
            return streamParseJavRankingFromStream(bodyStream)
        }
    }

    internal fun streamParseJavRankingFromStream(
        bodyStream: InputStream,
        recentCutoffOverride: String? = null,
    ): Map<String, List<RecommendItem>> {
        val recentCutoff = recentCutoffOverride ?: run {
            val cal = Calendar.getInstance().apply { add(Calendar.MONTH, -12) }
            String.format(
                Locale.US,
                "%04d-%02d-%02d",
                cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH) + 1,
                cal.get(Calendar.DAY_OF_MONTH),
            )
        }

        val maxPerBucket = 100
        fun newTopHeap(): java.util.PriorityQueue<JrCandidate> =
            java.util.PriorityQueue(maxPerBucket + 1, compareByDescending<JrCandidate> { it.rank }.thenBy { it.score })

        fun offerTop(heap: java.util.PriorityQueue<JrCandidate>, cand: JrCandidate) {
            if (heap.size < maxPerBucket) {
                heap.offer(cand)
            } else {
                val worst = heap.peek()
                if (worst != null && (cand.rank < worst.rank || (cand.rank == worst.rank && cand.score > worst.score))) {
                    heap.poll()
                    heap.offer(cand)
                }
            }
        }

        val allHeap = newTopHeap()
        val recentHeap = newTopHeap()
        val censoredHeap = newTopHeap()
        val uncensoredHeap = newTopHeap()
        val fc2Heap = newTopHeap()
        val westernHeap = newTopHeap()

        JsonReader(InputStreamReader(bodyStream, Charsets.UTF_8)).use { reader ->
            reader.strictness = Strictness.LENIENT
            reader.beginObject()
            while (reader.hasNext()) {
                val key = reader.nextName()
                if (key == "videos") {
                    reader.beginArray()
                    while (reader.hasNext()) {
                        val cand = readJrVideoTuple(reader)
                        if (cand != null && cand.rank > 0 && cand.cover.isNotBlank()) {
                            offerTop(allHeap, cand)
                            if (cand.date.length >= 10 && cand.date >= recentCutoff) {
                                offerTop(recentHeap, cand)
                            }
                            when (cand.scope) {
                                0 -> offerTop(censoredHeap, cand)
                                1 -> offerTop(uncensoredHeap, cand)
                                2 -> offerTop(fc2Heap, cand)
                                3 -> offerTop(westernHeap, cand)
                            }
                        }
                    }
                    reader.endArray()
                } else {
                    reader.skipValue()
                }
            }
            reader.endObject()
        }

        fun toItems(heap: java.util.PriorityQueue<JrCandidate>): List<RecommendItem> {
            return heap.sortedWith(compareBy<JrCandidate> { it.rank }.thenByDescending { it.score })
                .map { c ->
                    val label = when {
                        c.code.isNotBlank() && c.firstActor.isNotBlank() -> "${c.code} ${c.firstActor}"
                        c.code.isNotBlank() && c.title.isNotBlank() -> "${c.code} ${c.title}"
                        c.code.isNotBlank() -> c.code
                        else -> c.title
                    }
                    RecommendItem(
                        id = "jr_${c.id}",
                        title = label,
                        cover = c.cover,
                        rating = if (c.score > 0) c.score.toString() else null,
                        isTv = false,
                        searchKeyword = c.code.ifBlank { c.title },
                    )
                }
        }

        return mapOf(
            "all" to toItems(allHeap),
            "recent" to toItems(recentHeap),
            "censored" to toItems(censoredHeap),
            "uncensored" to toItems(uncensoredHeap),
            "fc2" to toItems(fc2Heap),
            "western" to toItems(westernHeap),
        )
    }

    private fun readJrVideoTuple(reader: JsonReader): JrCandidate? {
        if (reader.peek() != JsonToken.BEGIN_ARRAY) {
            reader.skipValue()
            return null
        }
        reader.beginArray()
        var idx = 0
        var id = 0L
        var code = ""
        var title = ""
        var score = 0
        var scope = -1
        var coverRaw = ""
        var coverNum = 0
        var date = ""
        var rank = 0
        var firstActor = ""

        while (reader.hasNext()) {
            when (idx) {
                0 -> id = readLongOrZero(reader)
                1 -> code = readStringOrEmpty(reader)
                2 -> title = readStringOrEmpty(reader)
                3 -> score = readIntOrZero(reader)
                4 -> scope = readIntOrZero(reader)
                5 -> when (reader.peek()) {
                    JsonToken.STRING -> coverRaw = reader.nextString().trim()
                    JsonToken.NUMBER -> coverNum = runCatching { reader.nextInt() }.getOrDefault(0)
                    else -> reader.skipValue()
                }
                6 -> date = readStringOrEmpty(reader)
                8 -> rank = readIntOrZero(reader)
                9 -> firstActor = readFirstJrActorName(reader)
                else -> reader.skipValue()
            }
            idx++
        }
        reader.endArray()

        if (id <= 0L || (code.isBlank() && title.isBlank())) return null
        val resolvedCover = when {
            coverRaw.startsWith("http", ignoreCase = true) -> coverRaw
            coverNum == 1 -> "${AppEndpoints.JavRanking.COVER_WEBP_PREFIX}$id.webp"
            else -> ""
        }
        return JrCandidate(
            id = id,
            code = code.trim(),
            title = title.trim(),
            score = score,
            scope = scope,
            cover = resolvedCover,
            date = date.trim(),
            rank = rank,
            firstActor = firstActor.trim(),
        )
    }

    private fun readLongOrZero(reader: JsonReader): Long = when (reader.peek()) {
        JsonToken.NUMBER -> runCatching { reader.nextLong() }.getOrDefault(0L)
        JsonToken.STRING -> reader.nextString().toLongOrNull() ?: 0L
        else -> {
            reader.skipValue()
            0L
        }
    }

    private fun readIntOrZero(reader: JsonReader): Int = when (reader.peek()) {
        JsonToken.NUMBER -> runCatching { reader.nextInt() }.getOrDefault(0)
        JsonToken.STRING -> reader.nextString().toIntOrNull() ?: 0
        else -> {
            reader.skipValue()
            0
        }
    }

    private fun readStringOrEmpty(reader: JsonReader): String = when (reader.peek()) {
        JsonToken.STRING -> reader.nextString()
        JsonToken.NUMBER -> reader.nextString()
        else -> {
            reader.skipValue()
            ""
        }
    }

    private fun readFirstJrActorName(reader: JsonReader): String {
        if (reader.peek() != JsonToken.BEGIN_ARRAY) {
            reader.skipValue()
            return ""
        }
        var found = ""
        reader.beginArray()
        while (reader.hasNext()) {
            if (found.isEmpty() && reader.peek() == JsonToken.BEGIN_ARRAY) {
                reader.beginArray()
                var aIdx = 0
                while (reader.hasNext()) {
                    if (aIdx == 1) {
                        val name = readStringOrEmpty(reader).trim()
                        if (name.isNotBlank() && name != "其他") found = name
                    } else {
                        reader.skipValue()
                    }
                    aIdx++
                }
                reader.endArray()
            } else {
                reader.skipValue()
            }
        }
        reader.endArray()
        return found
    }

    // ==================== JavBus 公开目录 ====================

    suspend fun getJavBusList(tabId: String = "censored"): Result<List<RecommendItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val url = if (tabId == "uncensored") {
                "${AppEndpoints.JavBus.BASE_URL}/uncensored"
            } else {
                "${AppEndpoints.JavBus.BASE_URL}/"
            }
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", defaultUa)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "zh-CN,zh;q=0.9")
                .header("Referer", AppEndpoints.JavBus.REFERER)
                .header("Cookie", "existmag=all")
                .get()
                .build()
            recommendHttpClient.newCall(req).execute().use { res ->
                val html = res.body?.string().orEmpty()
                if (!res.isSuccessful) error("HTTP ${res.code}")
                if (html.isBlank()) error("响应内容为空")
                parseJavBusHtml(html)
            }
        }
    }

    internal fun parseJavBusHtml(html: String): List<RecommendItem> {
        val boxRegex = Regex("""<a\s+class="movie-box"[^>]*href="([^"]+)"[^>]*>([\s\S]*?)</a>""")
        val imgRegex = Regex("""<img[^>]+src="([^"]+)"[^>]*title="([^"]*)"""")
        val imgSrcFallbackRegex = Regex("""<img[^>]+src="([^"]+)"""")
        val dateRegex = Regex("""<date>([^<]+)</date>""")
        val list = mutableListOf<RecommendItem>()
        val seen = HashSet<String>()

        boxRegex.findAll(html).forEach { match ->
            val href = match.groupValues[1].trim()
            val body = match.groupValues[2]
            val dates = dateRegex.findAll(body).map { it.groupValues[1].trim() }.toList()
            val code = dates.firstOrNull()?.takeIf { it.isNotBlank() }
                ?: href.trimEnd('/').substringAfterLast('/')
            if (code.isBlank() || !seen.add(code)) return@forEach

            val imgMatch = imgRegex.find(body)
            val rawSrc = imgMatch?.groupValues?.get(1)?.trim()
                ?: imgSrcFallbackRegex.find(body)?.groupValues?.get(1)?.trim().orEmpty()
            val rawTitle = decodeBasicHtmlEntities(imgMatch?.groupValues?.get(2)?.trim().orEmpty())
            val cover = when {
                rawSrc.isBlank() -> ""
                rawSrc.startsWith("http", ignoreCase = true) -> rawSrc
                rawSrc.startsWith("//") -> "https:$rawSrc"
                rawSrc.startsWith("/") -> "${AppEndpoints.JavBus.BASE_URL}$rawSrc"
                else -> "${AppEndpoints.JavBus.BASE_URL}/$rawSrc"
            }
            val dateBadge = dates.getOrNull(1)?.takeIf { it.length >= 7 }?.take(10)
            val displayTitle = if (rawTitle.isNotBlank()) "$code $rawTitle" else code
            list.add(
                RecommendItem(
                    id = "jb_$code",
                    title = displayTitle,
                    cover = cover,
                    rating = dateBadge,
                    isTv = false,
                    searchKeyword = code,
                )
            )
        }
        return list
    }
}
