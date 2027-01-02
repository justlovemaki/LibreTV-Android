package com.fongmi.android.tv.libre.player

import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

/**
 * App 原生内置弹幕引擎（零登录、不依赖 TVBox 爬虫宿主，全站影视/网盘/自建源通用）：
 * 1. 通过 360 影视聚合检索自动匹配正版平台分集 ID（智能区分电影/剧集/动漫与年份）；
 * 2. 原生直连五大正版弹幕接口：
 *    - 哔哩哔哩（comment.bilibili.com XML，单次请求全集）
 *    - 腾讯视频（dm.video.qq.com 分段 JSON）
 *    - 爱奇艺（cmts.iqiyi.com 5 分钟分片 zlib XML）
 *    - 优酷（acs.youku.com mopen.youku.danmu.list 1 分钟分片）
 *    - 芒果 TV（galaxy.bz.mgtv.com + bullet CDN 1 分钟分片 JSON）
 * 3. 分阶段渐进式拉取：先并发拉取当前播放位置附近 5 分钟弹幕（约 1 秒内出字），
 *    随后后台静默补全整集弹幕，并做密度平滑裁剪与缓存。
 */
object NativeDanmakuRepository {
    private const val TAG = "LibreTV-NativeDM"
    private const val WEB_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    private const val YOUKU_APP_KEY = "24679788"
    private const val YOUKU_WEB_SALT = "MkmC9SoIw6xCkSKHhJ7b5D2r51kBiREr"
    private const val YOUKU_CLIENT_ID = "53e6cc67237fc59a"
    private const val MAX_TOTAL_ITEMS = 12_000
    private const val MAX_PER_MINUTE = 160

    private val lenientJson = Json { ignoreUnknownKeys = true; isLenient = true }

    // 平台优先级：B站单请求最快，其次腾/爱/优/芒
    private val PLATFORM_ORDER = listOf("bilibili1", "qq", "qiyi", "youku", "imgo")

    data class Query(
        val title: String,
        val year: String? = null,
        val typeName: String? = null,
        val episodeName: String? = null,
        val episodeIndex: Int = 0,
        val totalEpisodes: Int = 1,
        val startPositionMs: Long = 0L,
    )

    data class MatchResult(
        val platform: String,
        val platformLabel: String,
        val items: List<DanmakuItem>,
    )

    private data class KanRow(
        val title: String,
        val catId: Int,
        val catName: String,
        val enId: String,
        val year: String,
        val playlinks: Map<String, String>,
    )

    private data class EpisodeTarget(
        val site: String,
        val url: String,
        val apiId: String,
        val apiVideoId: String,
        val exactMatched: Boolean = true,
    )

    // 轻量内存缓存：切集时免重复查 360kan 检索与分集表
    private val searchCache = Collections.synchronizedMap(
        object : LinkedHashMap<String, List<KanRow>>(24, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<KanRow>>?): Boolean = size > 32
        }
    )
    private val detailCache = Collections.synchronizedMap(
        object : LinkedHashMap<String, List<Pair<Int, EpisodeTarget>>>(48, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Pair<Int, EpisodeTarget>>>?): Boolean = size > 64
        }
    )

    fun platformDisplayName(site: String): String = when (site) {
        "bilibili1" -> "B站"
        "qq" -> "腾讯"
        "qiyi" -> "爱奇艺"
        "youku" -> "优酷"
        "imgo" -> "芒果"
        else -> site
    }

    /**
     * 查找并渐进加载弹幕。
     * @param onProgress 每当有新批次弹幕就绪时回调（已排序合并），用于秒出弹幕无闪烁刷新。
     */
    suspend fun loadDanmaku(
        query: Query,
        baseClient: OkHttpClient,
        onProgress: suspend (platformLabel: String, items: List<DanmakuItem>, isFinal: Boolean) -> Unit,
    ): MatchResult? = withContext(Dispatchers.IO) {
        val cleanTitle = cleanSearchTitle(query.title)
        if (cleanTitle.isBlank()) return@withContext null

        val client = baseClient.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(18, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        val epNum = extractEpisodeNumber(query.episodeName, query.episodeIndex, query.title)
        Log.i(TAG, "resolve start title='$cleanTitle' raw='${query.title}' epRaw='${query.episodeName}' year=${query.year} type=${query.typeName} ep=$epNum/${query.totalEpisodes}")

        val rows = search360Kan(cleanTitle, client)
        if (rows.isEmpty()) {
            Log.i(TAG, "360kan empty for '$cleanTitle'")
            return@withContext null
        }

        val rankedRows = rows
            .map { it to scoreRow(it, cleanTitle, query) }
            .sortedByDescending { it.second }
            .take(3)

        for ((row, score) in rankedRows) {
            if (score < 10) continue
            val availableSites = PLATFORM_ORDER.filter { row.playlinks.containsKey(it) }
            if (availableSites.isEmpty()) continue
            Log.i(TAG, "try row='${row.title}' cat=${row.catId}(${row.catName}) year=${row.year} score=$score sites=$availableSites")

            for (site in availableSites) {
                val target = resolveEpisodeTarget(row, site, epNum, client) ?: continue
                val label = platformDisplayName(site)
                val items = try {
                    fetchPlatformDanmaku(
                        site = site,
                        label = label,
                        target = target,
                        epNum = epNum,
                        startPositionMs = query.startPositionMs,
                        isMovie = row.catId == 1,
                        client = client,
                        onProgress = onProgress,
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    Log.w(TAG, "platform=$site failed: ${t.javaClass.simpleName}: ${t.message}")
                    emptyList()
                }
                if (items.isNotEmpty()) {
                    Log.i(TAG, "SUCCESS platform=$label title='${row.title}' ep=$epNum count=${items.size}")
                    return@withContext MatchResult(site, label, items)
                }
            }
        }
        Log.i(TAG, "no danmaku matched for '$cleanTitle' ep=$epNum")
        null
    }

    // ==================== 360kan 标题匹配与分集定位 ====================

    private fun search360Kan(cleanTitle: String, client: OkHttpClient): List<KanRow> {
        searchCache[cleanTitle]?.let { return it }
        val encoded = URLEncoder.encode(cleanTitle, "UTF-8")
        val url = "https://api.so.360kan.com/index?force_v=1&kw=$encoded&from=&pageno=1&v_ap=1&tab=all"
        val text = httpGetText(client, url) ?: return emptyList()
        val root = runCatching { lenientJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: return emptyList()
        val dataObj = root["data"] as? JsonObject ?: return emptyList()
        val longData = dataObj["longData"] as? JsonObject ?: return emptyList()
        val rowsArr = longData["rows"] as? JsonArray ?: return emptyList()

        val result = ArrayList<KanRow>(rowsArr.size)
        for (el in rowsArr) {
            val obj = el as? JsonObject ?: continue
            val enId = obj["en_id"]?.asStr().orEmpty()
            val catId = obj["cat_id"]?.asStr()?.toIntOrNull() ?: continue
            val titleTxt = obj["titleTxt"]?.asStr()?.trim().orEmpty()
            if (enId.isEmpty() || titleTxt.isEmpty()) continue
            val playlinksObj = obj["playlinks"] as? JsonObject ?: continue
            val links = LinkedHashMap<String, String>()
            for ((k, v) in playlinksObj) {
                val u = v.asStr().orEmpty().trim()
                if (u.startsWith("http")) links[k] = u
            }
            if (links.isEmpty()) continue
            result.add(
                KanRow(
                    title = titleTxt,
                    catId = catId,
                    catName = obj["cat_name"]?.asStr().orEmpty(),
                    enId = enId,
                    year = obj["year"]?.asStr().orEmpty(),
                    playlinks = links,
                )
            )
        }
        if (result.isNotEmpty()) searchCache[cleanTitle] = result
        return result
    }

    private fun scoreRow(row: KanRow, cleanTitle: String, query: Query): Int {
        var score = 0
        val normRow = normalizeForMatch(row.title)
        val normQuery = normalizeForMatch(cleanTitle)
        when {
            normRow == normQuery -> score += 100
            normRow.startsWith(normQuery) || normQuery.startsWith(normRow) -> score += 55
            normRow.contains(normQuery) || normQuery.contains(normRow) -> score += 30
            else -> score -= 40
        }

        // 排除衍生版本（字幕助听版/花絮/特别版/精编版等），除非用户标题明确包含
        val noiseKeywords = listOf("助听版", "解说", "花絮", "幕后", "彩蛋", "特别版", "精编版", "纯享", "合集", "抢先看", "有声")
        for (kw in noiseKeywords) {
            if (row.title.contains(kw) && !query.title.contains(kw)) {
                score -= 65
            }
        }

        // 类别匹配（1=电影, 2=电视剧, 3=综艺, 4=动漫）
        val typeHint = "${query.typeName.orEmpty()} ${query.title}".lowercase()
        val wantsAnime = listOf("动漫", "动画", "番剧", "国漫", "日漫", "anime").any { typeHint.contains(it) }
        val wantsMovie = listOf("电影", "院线", "大片", "动作片", "喜剧片", "科幻片", "爱情片", "恐怖片", "剧情片", "战争片").any { typeHint.contains(it) }
        val wantsVariety = listOf("综艺", "真人秀", "晚会").any { typeHint.contains(it) }
        val wantsDrama = listOf("剧", "连续剧", "国产剧", "港剧", "台剧", "韩剧", "美剧", "日剧", "泰剧", "短剧").any { typeHint.contains(it) }

        if (wantsAnime && row.catId == 4) score += 50
        if (wantsMovie && row.catId == 1) score += 50
        if (wantsVariety && row.catId == 3) score += 50
        if (wantsDrama && row.catId == 2) score += 50

        if (!wantsAnime && !wantsMovie && !wantsVariety && !wantsDrama) {
            if (query.totalEpisodes <= 1) {
                if (row.catId == 1) score += 35 else score -= 10
            } else {
                if (row.catId in listOf(2, 4, 3)) score += 30 else score -= 25
            }
        }

        // 年份匹配（例如 2025 真人版 vs 2020 动漫版《凡人修仙传》）
        val qYear = Regex("""(19|20)\d{2}""").find(query.year.orEmpty())?.value?.toIntOrNull()
        val rYear = Regex("""(19|20)\d{2}""").find(row.year)?.value?.toIntOrNull()
        if (qYear != null && rYear != null) {
            val diff = kotlin.math.abs(qYear - rYear)
            score += when {
                diff == 0 -> 45
                diff == 1 -> 15
                else -> -25
            }
        }

        // 支持平台加分
        if (PLATFORM_ORDER.any { row.playlinks.containsKey(it) }) score += 15
        return score
    }

    private fun resolveEpisodeTarget(
        row: KanRow,
        site: String,
        epNum: Int,
        client: OkHttpClient,
    ): EpisodeTarget? {
        // 电影直接取 playlinksdetail / playlinks
        if (row.catId == 1) {
            val detailUrl = "https://api.web.360kan.com/v1/detail?cat=${row.catId}&id=${row.enId}&site=$site"
            val detailText = httpGetText(client, detailUrl)
            val dataObj = detailText?.let { runCatching { lenientJson.parseToJsonElement(it).jsonObject["data"] as? JsonObject }.getOrNull() }
            val pld = (dataObj?.get("playlinksdetail") as? JsonObject)?.get(site) as? JsonObject
            val url = pld?.get("default_url")?.asStr()?.takeIf { it.startsWith("http") } ?: row.playlinks[site].orEmpty()
            val apiId = pld?.get("api_id")?.asStr().orEmpty()
            val apiVideoId = pld?.get("api_video_id")?.asStr().orEmpty()
            return if (url.isNotEmpty() || apiVideoId.isNotEmpty()) EpisodeTarget(site, url, apiId, apiVideoId) else null
        }

        // 剧集/动漫/综艺：先查默认分集页，超出范围再按 50 集一页精确查询
        val pageBlock = if (epNum > 30) ((epNum - 1) / 50) * 50 + 1 else 0
        val cacheKey = "${row.catId}_${row.enId}_${site}_$pageBlock"
        val eps = detailCache[cacheKey] ?: run {
            val rangeQuery = if (pageBlock > 0) "&start=$pageBlock&end=${pageBlock + 49}" else ""
            val detailUrl = "https://api.web.360kan.com/v1/detail?cat=${row.catId}&id=${row.enId}&site=$site$rangeQuery"
            val detailText = httpGetText(client, detailUrl)
            val parsed = parse360KanEpisodeList(detailText, site)
            if (parsed.isNotEmpty()) {
                detailCache[cacheKey] = parsed
                parsed
            } else if (pageBlock > 0) {
                // 部分站点带 start/end 会返回空，回退无分页默认接口
                val fallbackText = httpGetText(client, "https://api.web.360kan.com/v1/detail?cat=${row.catId}&id=${row.enId}&site=$site")
                parse360KanEpisodeList(fallbackText, site).also {
                    if (it.isNotEmpty()) detailCache[cacheKey] = it
                }
            } else {
                emptyList()
            }
        }

        // 精确按集号匹配
        val exact = eps.firstOrNull { it.first == epNum }?.second
        if (exact != null) return exact

        // 若未命中集号但有 playlinks 且为 B 站，可利用任意 ep_id 查整季列表再按集号定位（标记 exactMatched=false，避免误用第1集 cid）
        if (site == "bilibili1") {
            val anyUrl = eps.firstOrNull()?.second?.url ?: row.playlinks[site].orEmpty()
            if (anyUrl.isNotEmpty()) return EpisodeTarget(site, anyUrl, "", "", exactMatched = false)
        }

        // 仅当分集表没有可靠集号时才允许按索引兜底，防止把不同集号张冠李戴
        val idxInPage = if (pageBlock > 0) epNum - pageBlock else epNum - 1
        val indexedEntry = eps.getOrNull(idxInPage)
        if (indexedEntry != null && (indexedEntry.first == epNum || indexedEntry.first <= 0)) {
            return indexedEntry.second
        }

        val fallbackUrl = row.playlinks[site].orEmpty()
        return if (fallbackUrl.isNotEmpty() && epNum == 1) EpisodeTarget(site, fallbackUrl, "", "") else null
    }

    private fun parse360KanEpisodeList(detailText: String?, site: String): List<Pair<Int, EpisodeTarget>> {
        if (detailText.isNullOrBlank()) return emptyList()
        val dataObj = runCatching { lenientJson.parseToJsonElement(detailText).jsonObject["data"] as? JsonObject }.getOrNull()
            ?: return emptyList()
        val allEp = dataObj["allepidetail"] as? JsonObject ?: return emptyList()
        val arr = allEp[site] as? JsonArray ?: return emptyList()
        val out = ArrayList<Pair<Int, EpisodeTarget>>(arr.size)
        for ((idx, el) in arr.withIndex()) {
            val obj = el as? JsonObject ?: continue
            val url = obj["url"]?.asStr().orEmpty()
            val apiId = obj["api_id"]?.asStr().orEmpty()
            val apiVideoId = obj["api_video_id"]?.asStr().orEmpty()
            val num = obj["playlink_num"]?.asStr()?.toIntOrNull() ?: (idx + 1)
            if (url.isNotEmpty() || apiVideoId.isNotEmpty()) {
                out.add(num to EpisodeTarget(site, url, apiId, apiVideoId))
            }
        }
        return out
    }

    // ==================== 五大平台原生弹幕拉取 ====================

    private suspend fun fetchPlatformDanmaku(
        site: String,
        label: String,
        target: EpisodeTarget,
        epNum: Int,
        startPositionMs: Long,
        isMovie: Boolean,
        client: OkHttpClient,
        onProgress: suspend (String, List<DanmakuItem>, Boolean) -> Unit,
    ): List<DanmakuItem> = when (site) {
        "bilibili1" -> fetchBilibili(label, target, epNum, client, onProgress)
        "qq" -> fetchTencent(label, target, startPositionMs, client, onProgress)
        "qiyi" -> fetchIqiyi(label, target, startPositionMs, isMovie, client, onProgress)
        "youku" -> fetchYouku(label, target, startPositionMs, isMovie, client, onProgress)
        "imgo" -> fetchMangoTv(label, target, startPositionMs, isMovie, client, onProgress)
        else -> emptyList()
    }

    // ---------- 1. 哔哩哔哩（单次请求全集 XML，最快最稳）----------
    private suspend fun fetchBilibili(
        label: String,
        target: EpisodeTarget,
        epNum: Int,
        client: OkHttpClient,
        onProgress: suspend (String, List<DanmakuItem>, Boolean) -> Unit,
    ): List<DanmakuItem> {
        val epId = target.apiVideoId.takeIf { it.all(Char::isDigit) && it.isNotEmpty() }
            ?: Regex("""/ep(\d+)""").find(target.url)?.groupValues?.get(1)
            ?: return emptyList()

        val seasonText = httpGetText(
            client,
            "https://api.bilibili.com/pgc/view/web/season?ep_id=$epId",
            mapOf("Referer" to "https://www.bilibili.com/"),
        ) ?: return emptyList()

        val root = runCatching { lenientJson.parseToJsonElement(seasonText).jsonObject }.getOrNull() ?: return emptyList()
        val resultObj = root["result"] as? JsonObject ?: return emptyList()
        val episodes = resultObj["episodes"] as? JsonArray ?: return emptyList()
        val mainEps = episodes.mapNotNull { it as? JsonObject }
            .filter { (it["section_type"]?.asStr()?.toIntOrNull() ?: 0) == 0 }

        fun epObjMatchesNumber(ep: JsonObject, targetNum: Int): Boolean {
            val t = ep["title"]?.asStr().orEmpty().trim()
            if (t == targetNum.toString()) return true
            val parsed = extractEpisodeNumberOrNull(t, filmTitle = null)
            return parsed == targetNum
        }

        var cid: Long? = null
        // 1. 仅在 360kan 精确命中集号且 B 站该集标题未明显冲突时，直接采用目标 ep_id 的 cid
        if (target.exactMatched) {
            val exactEpObj = mainEps.firstOrNull { it["id"]?.asStr() == epId }
                ?: episodes.mapNotNull { it as? JsonObject }.firstOrNull { it["id"]?.asStr() == epId }
            if (exactEpObj != null) {
                val epTitleNum = extractEpisodeNumberOrNull(exactEpObj["title"]?.asStr(), filmTitle = null)
                if (epTitleNum == null || epTitleNum == epNum) {
                    cid = exactEpObj["cid"]?.asStr()?.toLongOrNull()
                }
            }
        }
        // 2. 按正片集号精确匹配（支持多季长篇番剧如 125/177 集，绝不误退回第 1 集弹幕）
        if (cid == null) {
            val byTitle = mainEps.firstOrNull { epObjMatchesNumber(it, epNum) }
                ?: run {
                    // 若正片数组按 1..N 连续排列且长度覆盖目标集号，才按索引兜底
                    val firstNum = mainEps.firstOrNull()?.let { extractEpisodeNumberOrNull(it["title"]?.asStr(), null) }
                    if (firstNum == null || firstNum == 1) mainEps.getOrNull(epNum - 1) else null
                }
            cid = byTitle?.get("cid")?.asStr()?.toLongOrNull()
        }
        if (cid == null || cid <= 0L) return emptyList()

        val xmlBytes = httpGetBytes(
            client,
            "https://comment.bilibili.com/$cid.xml",
            mapOf("Referer" to "https://www.bilibili.com/"),
        ) ?: return emptyList()
        val xmlStr = inflateAuto(xmlBytes).toString(Charsets.UTF_8)
        val parsed = downsampleAndSort(DanmakuParser.parseContent(xmlStr))
        if (parsed.isNotEmpty()) {
            onProgress(label, parsed, true)
        }
        return parsed
    }

    // ---------- 2. 腾讯视频（dm.video.qq.com JSON 分段）----------
    private suspend fun fetchTencent(
        label: String,
        target: EpisodeTarget,
        startPositionMs: Long,
        client: OkHttpClient,
        onProgress: suspend (String, List<DanmakuItem>, Boolean) -> Unit,
    ): List<DanmakuItem> {
        val vid = target.apiVideoId.takeIf { it.isNotBlank() && !it.contains('/') }
            ?: Regex("""/([a-zA-Z0-9]+)\.html""").find(target.url)?.groupValues?.get(1)
            ?: return emptyList()

        val baseText = httpGetText(client, "https://dm.video.qq.com/barrage/base/$vid") ?: return emptyList()
        val baseObj = runCatching { lenientJson.parseToJsonElement(baseText).jsonObject }.getOrNull() ?: return emptyList()
        val segIndexObj = baseObj["segment_index"] as? JsonObject ?: return emptyList()
        if (segIndexObj.isEmpty()) return emptyList()

        data class QqSeg(val startMs: Long, val name: String)
        val segs = segIndexObj.entries.mapNotNull { (k, v) ->
            val segName = (v as? JsonObject)?.get("segment_name")?.asStr() ?: return@mapNotNull null
            val startMs = k.toLongOrNull() ?: 0L
            QqSeg(startMs, segName)
        }.sortedBy { it.startMs }
        if (segs.isEmpty()) return emptyList()

        val orderedSegs = prioritizeByStartPos(segs, startPositionMs) { it.startMs }
        val priorityCount = minOf(10, orderedSegs.size) // 前 10 段（5 分钟）优先秒出

        val collected = Collections.synchronizedList(ArrayList<DanmakuItem>(2048))
        val sem = Semaphore(6)

        suspend fun fetchSeg(seg: QqSeg): List<DanmakuItem> = sem.withPermit {
            val txt = httpGetText(client, "https://dm.video.qq.com/barrage/segment/$vid/${seg.name}")
                ?: return@withPermit emptyList()
            parseTencentSegment(txt)
        }

        // Phase 1: 秒出当前位置附近 5 分钟弹幕
        val firstBatch = coroutineScope {
            orderedSegs.take(priorityCount).map { seg -> async { fetchSeg(seg) } }.awaitAll().flatten()
        }
        collected.addAll(firstBatch)
        val remaining = orderedSegs.drop(priorityCount)
        if (collected.isNotEmpty()) {
            onProgress(label, downsampleAndSort(collected), remaining.isEmpty())
        }

        // Phase 2: 后台分批补齐整集
        if (remaining.isNotEmpty()) {
            val chunkSize = 18
            for (batch in remaining.chunked(chunkSize)) {
                val batchItems = coroutineScope {
                    batch.map { seg -> async { fetchSeg(seg) } }.awaitAll().flatten()
                }
                if (batchItems.isNotEmpty()) {
                    collected.addAll(batchItems)
                    onProgress(label, downsampleAndSort(collected), false)
                }
            }
        }
        val finalList = downsampleAndSort(collected)
        if (finalList.isNotEmpty()) {
            onProgress(label, finalList, true)
        }
        return finalList
    }

    private fun parseTencentSegment(jsonText: String): List<DanmakuItem> {
        val obj = runCatching { lenientJson.parseToJsonElement(jsonText).jsonObject }.getOrNull() ?: return emptyList()
        val arr = obj["barrage_list"] as? JsonArray ?: return emptyList()
        val list = ArrayList<DanmakuItem>(minOf(arr.size, 120))
        val step = if (arr.size > 100) arr.size / 100 else 1
        var idx = 0
        for (el in arr) {
            if (idx++ % step != 0) continue
            val item = el as? JsonObject ?: continue
            val content = item["content"]?.asStr()?.replace('\n', ' ')?.trim().orEmpty()
            if (content.isEmpty() || content.length > 60) continue
            val timeMs = item["time_offset"]?.asStr()?.toLongOrNull() ?: continue
            if (timeMs < 0L) continue
            var color = 0xFFFFFF
            val styleStr = item["content_style"]?.asStr().orEmpty()
            if (styleStr.startsWith("{")) {
                val styleObj = runCatching { lenientJson.parseToJsonElement(styleStr).jsonObject }.getOrNull()
                val rawColor = styleObj?.get("color")?.asStr()
                    ?: (styleObj?.get("gradient_colors") as? JsonArray)?.firstOrNull()?.asStr()
                if (!rawColor.isNullOrBlank()) color = parseHexColor(rawColor)
            }
            list.add(DanmakuItem(timeMs = timeMs, text = content, mode = 1, color = color))
        }
        return list
    }

    // ---------- 3. 爱奇艺（cmts.iqiyi.com 5 分钟 zlib XML）----------
    private suspend fun fetchIqiyi(
        label: String,
        target: EpisodeTarget,
        startPositionMs: Long,
        isMovie: Boolean,
        client: OkHttpClient,
        onProgress: suspend (String, List<DanmakuItem>, Boolean) -> Unit,
    ): List<DanmakuItem> {
        val tvid = target.apiVideoId.takeIf { it.length >= 6 && it.all(Char::isDigit) }
            ?: return emptyList()
        val sub1 = tvid.substring(tvid.length - 4, tvid.length - 2)
        val sub2 = tvid.substring(tvid.length - 2)

        val maxParts = if (isMovie) 32 else 14 // 5 分钟/片：剧集最多 70 分钟，电影最多 160 分钟
        val startPart = ((startPositionMs / 300_000L).toInt() + 1).coerceIn(1, maxParts)

        val collected = Collections.synchronizedList(ArrayList<DanmakuItem>(2048))

        fun fetchPart(part: Int): List<DanmakuItem>? {
            val url = "https://cmts.iqiyi.com/bullet/$sub1/$sub2/${tvid}_300_$part.z"
            val bytes = httpGetBytes(client, url) ?: return null
            if (bytes.isEmpty()) return null
            val xml = inflateAuto(bytes).toString(Charsets.UTF_8)
            return parseIqiyiBulletXml(xml)
        }

        // Phase 1: 先拉当前播放位置所在 5 分钟片 + 下一片（1 秒内秒出）
        val p1 = fetchPart(startPart) ?: if (startPart != 1) fetchPart(1) else null
        if (p1 == null) return emptyList()
        collected.addAll(p1)
        if (collected.isNotEmpty()) {
            onProgress(label, downsampleAndSort(collected), false)
        }

        // Phase 2: 顺序并发补全其余分片，遇到 404 即停止（精确贴合视频真实时长）
        val sem = Semaphore(4)
        var part = 1
        while (part <= maxParts) {
            val batchParts = (part until minOf(part + 4, maxParts + 1)).filter { it != startPart }
            part += 4
            if (batchParts.isEmpty()) continue
            val results = coroutineScope {
                batchParts.map { p -> async { p to sem.withPermit { fetchPart(p) } } }.awaitAll()
            }
            var hitEnd = false
            var addedAny = false
            for ((_, items) in results.sortedBy { it.first }) {
                if (items == null) {
                    hitEnd = true
                } else if (items.isNotEmpty()) {
                    collected.addAll(items)
                    addedAny = true
                }
            }
            if (addedAny) {
                onProgress(label, downsampleAndSort(collected), false)
            }
            if (hitEnd) break
        }

        val finalList = downsampleAndSort(collected)
        if (finalList.isNotEmpty()) {
            onProgress(label, finalList, true)
        }
        return finalList
    }

    private val iqiyiBulletRegex = Regex("""<bulletInfo>(.*?)</bulletInfo>""", RegexOption.DOT_MATCHES_ALL)
    private val iqiyiContentRegex = Regex("""<content>(.*?)</content>""", RegexOption.DOT_MATCHES_ALL)
    private val iqiyiTimeRegex = Regex("""<showTime>([\d.]+)</showTime>""")
    private val iqiyiColorRegex = Regex("""<color>([0-9a-fA-F]+)</color>""")
    private val iqiyiPosRegex = Regex("""<position>(\d+)</position>""")

    private fun parseIqiyiBulletXml(xml: String): List<DanmakuItem> {
        val list = ArrayList<DanmakuItem>(512)
        for (m in iqiyiBulletRegex.findAll(xml)) {
            val block = m.groupValues[1]
            val rawText = iqiyiContentRegex.find(block)?.groupValues?.get(1)?.trim().orEmpty()
            if (rawText.isEmpty()) continue
            val text = unescapeXml(rawText.removePrefix("<![CDATA[").removeSuffix("]]>")).replace('\n', ' ').trim()
            if (text.isEmpty() || text.length > 60) continue
            val sec = iqiyiTimeRegex.find(block)?.groupValues?.get(1)?.toDoubleOrNull() ?: continue
            val colorHex = iqiyiColorRegex.find(block)?.groupValues?.get(1).orEmpty()
            val pos = iqiyiPosRegex.find(block)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val mode = when (pos) {
                1 -> 5
                2 -> 4
                else -> 1
            }
            list.add(DanmakuItem(timeMs = (sec * 1000.0).toLong(), text = text, mode = mode, color = parseHexColor(colorHex)))
        }
        return list
    }

    // ---------- 4. 优酷（acs.youku.com mopen.youku.danmu.list 1 分钟分片）----------
    private suspend fun fetchYouku(
        label: String,
        target: EpisodeTarget,
        startPositionMs: Long,
        isMovie: Boolean,
        client: OkHttpClient,
        onProgress: suspend (String, List<DanmakuItem>, Boolean) -> Unit,
    ): List<DanmakuItem> {
        val vid = target.apiVideoId.takeIf { it.startsWith("X") }
            ?: Regex("""(?:vid=|id_)(X[A-Za-z0-9=]+)""").find(target.url)?.groupValues?.get(1)
            ?: return emptyList()

        // 1. 查视频真实时长（秒），用于精确确定总分钟数
        val durationSec = runCatching {
            val infoTxt = httpGetText(
                client,
                "https://openapi.youku.com/v2/videos/show_basic.json?client_id=$YOUKU_CLIENT_ID&video_id=${URLEncoder.encode(vid, "UTF-8")}",
            )
            val infoObj = infoTxt?.let { lenientJson.parseToJsonElement(it).jsonObject }
            infoObj?.get("duration")?.asStr()?.toDoubleOrNull()?.toInt()
        }.getOrNull()?.takeIf { it in 30..20_000 } ?: if (isMovie) 7200 else 3000

        val totalMats = ((durationSec / 60) + 1).coerceIn(1, 180)
        val cna = "LibreTv${System.currentTimeMillis().toString(36)}"

        // 2. 握手获取 _m_h5_tk Cookie 与 token
        val handshake = fetchYoukuMtopToken(client, cna) ?: return emptyList()
        val (token, cookieHeader) = handshake

        val allMats = (0 until totalMats).toList()
        val orderedMats = prioritizeByStartPos(allMats, startPositionMs) { it * 60_000L }
        val priorityCount = minOf(5, orderedMats.size) // 前 5 分钟优先秒出

        val collected = Collections.synchronizedList(ArrayList<DanmakuItem>(2048))
        val sem = Semaphore(4)

        suspend fun fetchMat(mat: Int): List<DanmakuItem> = sem.withPermit {
            fetchYoukuMat(client, vid, mat, cna, token, cookieHeader)
        }

        // Phase 1: 当前位置附近 5 分钟秒出
        val firstBatch = coroutineScope {
            orderedMats.take(priorityCount).map { mat -> async { fetchMat(mat) } }.awaitAll().flatten()
        }
        collected.addAll(firstBatch)
        val remaining = orderedMats.drop(priorityCount)
        if (collected.isNotEmpty()) {
            onProgress(label, downsampleAndSort(collected), remaining.isEmpty())
        }

        // Phase 2: 后台分批补齐整集
        if (remaining.isNotEmpty()) {
            var emptyStreak = 0
            for (batch in remaining.chunked(10)) {
                val batchItems = coroutineScope {
                    batch.map { mat -> async { fetchMat(mat) } }.awaitAll().flatten()
                }
                if (batchItems.isNotEmpty()) {
                    emptyStreak = 0
                    collected.addAll(batchItems)
                    onProgress(label, downsampleAndSort(collected), false)
                } else {
                    emptyStreak++
                    if (emptyStreak >= 3 && collected.isEmpty()) break
                }
            }
        }

        val finalList = downsampleAndSort(collected)
        if (finalList.isNotEmpty()) {
            onProgress(label, finalList, true)
        }
        return finalList
    }

    private fun fetchYoukuMtopToken(client: OkHttpClient, cna: String): Pair<String, String>? {
        val t = System.currentTimeMillis().toString()
        val api = "mopen.youku.danmu.list"
        val url =
            "https://acs.youku.com/h5/$api/1.0/?jsv=2.5.6&appKey=$YOUKU_APP_KEY&t=$t&sign=0&api=$api&v=1.0&type=originaljson&dataType=jsonp&data=%7B%7D"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", WEB_UA)
            .header("Referer", "https://v.youku.com/")
            .header("Cookie", "cna=$cna")
            .get()
            .build()
        return runCatching {
            client.newCall(req).execute().use { res ->
                val setCookies = res.headers("Set-Cookie")
                val pairs = LinkedHashMap<String, String>()
                pairs["cna"] = cna
                var tk = ""
                for (sc in setCookies) {
                    val kv = sc.substringBefore(';').trim()
                    val eq = kv.indexOf('=')
                    if (eq > 0) {
                        val name = kv.substring(0, eq).trim()
                        val value = kv.substring(eq + 1).trim()
                        pairs[name] = value
                        if (name == "_m_h5_tk") {
                            tk = value.substringBefore('_')
                        }
                    }
                }
                if (tk.isBlank()) null else tk to pairs.entries.joinToString("; ") { "${it.key}=${it.value}" }
            }
        }.getOrNull()
    }

    private fun fetchYoukuMat(
        client: OkHttpClient,
        vid: String,
        mat: Int,
        cna: String,
        token: String,
        cookieHeader: String,
    ): List<DanmakuItem> {
        val t = System.currentTimeMillis()
        val msgJson =
            """{"pid":0,"ctype":10004,"sver":"3.1.0","cver":"v1.0","ctime":$t,"guid":"$cna","vid":"$vid","mat":$mat,"mcount":1,"type":1}"""
        val msgB64 = Base64.encodeToString(msgJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val msgSign = md5Hex(msgB64 + YOUKU_WEB_SALT)
        val dataJson =
            """{"pid":0,"ctype":10004,"sver":"3.1.0","cver":"v1.0","ctime":$t,"guid":"$cna","vid":"$vid","mat":$mat,"mcount":1,"type":1,"msg":"$msgB64","sign":"$msgSign"}"""
        val mtopSign = md5Hex("$token&$t&$YOUKU_APP_KEY&$dataJson")
        val api = "mopen.youku.danmu.list"
        val url =
            "https://acs.youku.com/h5/$api/1.0/?jsv=2.5.6&appKey=$YOUKU_APP_KEY&t=$t&sign=$mtopSign&api=$api&v=1.0&type=originaljson&dataType=jsonp"
        val body = FormBody.Builder().add("data", dataJson).build()
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", WEB_UA)
            .header("Referer", "https://v.youku.com/")
            .header("Cookie", cookieHeader)
            .post(body)
            .build()

        val respText = runCatching {
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) null else res.body?.string()
            }
        }.getOrNull() ?: return emptyList()

        val outer = runCatching { lenientJson.parseToJsonElement(respText).jsonObject }.getOrNull() ?: return emptyList()
        val innerStr = (outer["data"] as? JsonObject)?.get("result")?.asStr() ?: return emptyList()
        val innerObj = runCatching { lenientJson.parseToJsonElement(innerStr).jsonObject }.getOrNull() ?: return emptyList()
        val arr = (innerObj["data"] as? JsonObject)?.get("result") as? JsonArray ?: return emptyList()

        val list = ArrayList<DanmakuItem>(minOf(arr.size, MAX_PER_MINUTE))
        val step = if (arr.size > MAX_PER_MINUTE) arr.size / MAX_PER_MINUTE else 1
        var idx = 0
        for (el in arr) {
            if (idx++ % step != 0) continue
            val obj = el as? JsonObject ?: continue
            val content = obj["content"]?.asStr()?.replace('\n', ' ')?.trim().orEmpty()
            if (content.isEmpty() || content.length > 60) continue
            val playat = obj["playat"]?.asStr()?.toLongOrNull() ?: continue
            if (playat < 0L) continue
            var color = 0xFFFFFF
            var mode = 1
            val propsStr = obj["propertis"]?.asStr().orEmpty()
            if (propsStr.startsWith("{")) {
                val props = runCatching { lenientJson.parseToJsonElement(propsStr).jsonObject }.getOrNull()
                props?.get("color")?.asStr()?.toLongOrNull()?.let { c ->
                    val rgb = (c and 0xFFFFFFL).toInt()
                    if (rgb != 0) color = rgb
                }
                when (props?.get("pos")?.asStr()?.toIntOrNull()) {
                    5 -> mode = 5
                    4 -> mode = 4
                }
            }
            list.add(DanmakuItem(timeMs = playat, text = content, mode = mode, color = color))
        }
        return list
    }

    // ---------- 5. 芒果 TV（galaxy.bz.mgtv.com + bullet CDN 1 分钟 JSON）----------
    private suspend fun fetchMangoTv(
        label: String,
        target: EpisodeTarget,
        startPositionMs: Long,
        isMovie: Boolean,
        client: OkHttpClient,
        onProgress: suspend (String, List<DanmakuItem>, Boolean) -> Unit,
    ): List<DanmakuItem> {
        val m = Regex("""/b/(\d+)/(\d+)\.html""").find(target.url)
        val cid = m?.groupValues?.get(1) ?: target.apiId.takeIf { it.all(Char::isDigit) && it.isNotEmpty() } ?: return emptyList()
        val vid = m?.groupValues?.get(2) ?: target.apiVideoId.takeIf { it.all(Char::isDigit) && it.isNotEmpty() } ?: return emptyList()

        val ctlUrl =
            "https://galaxy.bz.mgtv.com/getctlbarrage?version=8.1.39&abroad=0&uuid=&os=10.3.1&mac=&platform=0&vid=$vid&cid=$cid"
        val ctlText = httpGetText(client, ctlUrl, mapOf("Referer" to "https://www.mgtv.com/")) ?: return emptyList()
        val ctlData = runCatching { lenientJson.parseToJsonElement(ctlText).jsonObject["data"] as? JsonObject }.getOrNull()
            ?: return emptyList()
        val cdnVer = ctlData["cdn_version"]?.asStr()?.trim()?.trimStart('/').orEmpty()
        if (cdnVer.isEmpty()) return emptyList()
        val host = ctlData["cdn_list"]?.asStr()?.split(',')?.firstOrNull { it.isNotBlank() }?.trim()
            ?: "bullet-ws.hitv.com"

        val maxMinutes = if (isMovie) 150 else 65
        val startMin = (startPositionMs / 60_000L).toInt().coerceIn(0, maxMinutes - 1)
        val collected = Collections.synchronizedList(ArrayList<DanmakuItem>(2048))
        val sem = Semaphore(6)

        fun fetchMinute(minute: Int): List<DanmakuItem>? {
            val txt = httpGetText(client, "https://$host/$cdnVer/$minute.json") ?: return null
            val dataObj = runCatching { lenientJson.parseToJsonElement(txt).jsonObject["data"] as? JsonObject }.getOrNull()
                ?: return emptyList()
            val items = dataObj["items"] as? JsonArray ?: return emptyList()
            val out = ArrayList<DanmakuItem>(minOf(items.size, MAX_PER_MINUTE))
            for (el in items) {
                val obj = el as? JsonObject ?: continue
                val content = obj["content"]?.asStr()?.replace('\n', ' ')?.trim().orEmpty()
                if (content.isEmpty() || content.length > 60) continue
                val timeMs = obj["time"]?.asStr()?.toLongOrNull() ?: continue
                if (timeMs < 0L) continue
                val color = (obj["v2_color"] as? JsonObject)?.get("color_left")?.let { cObj ->
                    val r = (cObj as? JsonObject)?.get("r")?.asStr()?.toIntOrNull() ?: 255
                    val g = (cObj as? JsonObject)?.get("g")?.asStr()?.toIntOrNull() ?: 255
                    val b = (cObj as? JsonObject)?.get("b")?.asStr()?.toIntOrNull() ?: 255
                    ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
                }?.takeIf { it != 0 } ?: 0xFFFFFF
                out.add(DanmakuItem(timeMs = timeMs, text = content, mode = 1, color = color))
            }
            return out
        }

        // Phase 1: 当前位置附近 5 分钟秒出
        val priorityMins = (startMin until minOf(startMin + 5, maxMinutes)).toList()
        val firstRes = coroutineScope {
            priorityMins.map { min -> async { sem.withPermit { fetchMinute(min) } } }.awaitAll()
        }
        val firstItems = firstRes.filterNotNull().flatten()
        if (firstItems.isEmpty() && startMin != 0) {
            fetchMinute(0)?.let { collected.addAll(it) }
        } else {
            collected.addAll(firstItems)
        }
        if (collected.isNotEmpty()) {
            onProgress(label, downsampleAndSort(collected), false)
        }

        // Phase 2: 顺序并发补全其余分钟，连续 404 时停止
        val prioritySet = priorityMins.toSet()
        var mIdx = 0
        while (mIdx < maxMinutes) {
            val batchMins = (mIdx until minOf(mIdx + 8, maxMinutes)).filter { it !in prioritySet }
            mIdx += 8
            if (batchMins.isEmpty()) continue
            val results = coroutineScope {
                batchMins.map { min -> async { min to sem.withPermit { fetchMinute(min) } } }.awaitAll()
            }
            var missCount = 0
            var addedAny = false
            for ((_, items) in results.sortedBy { it.first }) {
                if (items == null) {
                    missCount++
                } else if (items.isNotEmpty()) {
                    collected.addAll(items)
                    addedAny = true
                }
            }
            if (addedAny) {
                onProgress(label, downsampleAndSort(collected), false)
            }
            if (missCount >= batchMins.size && mIdx > startMin + 5) break
        }

        val finalList = downsampleAndSort(collected)
        if (finalList.isNotEmpty()) {
            onProgress(label, finalList, true)
        }
        return finalList
    }

    // ==================== 工具函数 ====================

    private fun <T> prioritizeByStartPos(items: List<T>, startPositionMs: Long, timeOf: (T) -> Long): List<T> {
        if (items.size <= 1) return items
        val startIdx = items.indexOfFirst { timeOf(it) >= (startPositionMs - 30_000L).coerceAtLeast(0L) }
            .takeIf { it >= 0 } ?: 0
        return items.subList(startIdx, items.size) + items.subList(0, startIdx)
    }

    private fun downsampleAndSort(raw: List<DanmakuItem>): List<DanmakuItem> {
        if (raw.isEmpty()) return emptyList()
        val copy = synchronized(raw) { ArrayList(raw) }
        copy.sortBy { it.timeMs }
        if (copy.size <= MAX_TOTAL_ITEMS) return copy
        val out = ArrayList<DanmakuItem>(MAX_TOTAL_ITEMS)
        val stride = copy.size.toDouble() / MAX_TOTAL_ITEMS.toDouble()
        var pos = 0.0
        while (out.size < MAX_TOTAL_ITEMS && pos.toInt() < copy.size) {
            out.add(copy[pos.toInt()])
            pos += stride
        }
        return out
    }

    private fun cleanSearchTitle(raw: String): String {
        var s = raw.trim()
        s = s.replace(Regex("""[\[\(（【][^\]\)）】]*(?:4K|2K|1080P|720P|HDR|蓝光|国语|粤语|双语|中字|未删减|修复|高码|杜比|更新|全\d+集)[^\]\)）】]*[\]\)）】]""", RegexOption.IGNORE_CASE), "")
        s = s.replace(Regex("""(?i)\b(?:4K|2K|1080P|720P|2160P|HDR|HD|BD|WEB-?DL|BluRay|HEVC|H265|AAC|DV)\b"""), "")
        s = s.replace(Regex("""\s+(?:国语|粤语|中字|中文字幕|未删减|高码率|蓝光版|珍藏版)$"""), "")
        return s.replace(Regex("""\s+"""), " ").trim()
    }

    private fun normalizeForMatch(s: String): String {
        return s.lowercase()
            .replace(Regex("""[\s·•:：\-—_《》〈〉「」『』\[\]()（）【】,.，。!！?？'"]"""), "")
    }

    /**
     * 从分集名精准提取集号（支持网盘/采集站常见命名：`第125集`、`S01E124`、`EP125`、`凡人修仙传 125 4K.mp4`、`143 4K(v3).mp4`、`177 4K（重置版）.mp4`）；
     * 提取不到时返回 null，由调用方决定是否回退到数组索引。
     */
    fun extractEpisodeNumberOrNull(episodeName: String?, filmTitle: String? = null): Int? {
        val raw = episodeName?.trim().orEmpty()
        if (raw.isEmpty()) return null

        // 1. S01E124 / EP125 / E125（最高优先级）
        Regex("""(?i)(?:S\d{1,2}\s*)?E(?:P)?\s*0*(\d{1,4})(?!\d)""").find(raw)?.groupValues?.get(1)?.toIntOrNull()
            ?.takeIf { it in 1..2000 }?.let { return it }

        // 2. 第125集 / 第125话 / 第125期 / 第125回
        Regex("""第\s*0*(\d{1,4})\s*[集话話期回]""").find(raw)?.groupValues?.get(1)?.toIntOrNull()
            ?.takeIf { it in 1..2000 }?.let { return it }

        // 3. 清洗片名前缀、扩展名、分辨率/编码/版本/年份噪声后再提取独立集号
        var cleaned = raw
        val cleanFilm = filmTitle?.let { cleanSearchTitle(it) }?.trim().orEmpty()
        if (cleanFilm.length >= 2) {
            cleaned = cleaned.replace(cleanFilm, " ", ignoreCase = true)
        }
        // 去掉常见视频扩展名
        cleaned = cleaned.replace(Regex("""(?i)\.(?:mp4|mkv|ts|avi|flv|mov|wmv|rmvb|webm|m4v)$"""), "")
        // 去掉括号内的版本/画质标注，如 (v3) / （重置版） / [4K HDR]
        cleaned = cleaned.replace(Regex("""[\(\[（【][^)\]）】]*(?:v\d+|重置|重制|修复|删减|4k|2k|8k|1080|720|2160|hdr|60fps|10bit|国语|粤语|中字|双语)[^)\]）】]*[\)\]）】]""", RegexOption.IGNORE_CASE), " ")
        // 去掉清晰度 / 编码 / 帧率 / 音轨 / 版本号 / 季号 / 年份
        cleaned = cleaned.replace(Regex("""(?i)(?<![a-z0-9])(?:2160p|1080p|720p|480p|360p|4k|2k|8k|60fps|120fps|30fps|10bit|8bit|h\.?26[45]|x26[45]|hevc|avc|hdr10\+?|hdr|dv|aac|ddp\d(?:\.\d)?|ac3|flac|v\d+|s\d{1,2}|第\d+季)(?![a-z0-9])"""), " ")
        cleaned = cleaned.replace(Regex("""(?<!\d)(?:19|20)\d{2}(?!\d)"""), " ")
        cleaned = cleaned.trim()

        // 纯数字（如 "125" 或清洗后只剩 "125"）
        Regex("""^0*(\d{1,4})$""").find(cleaned)?.groupValues?.get(1)?.toIntOrNull()
            ?.takeIf { it in 1..2000 }?.let { return it }

        // 清洗后所有独立数字候选（排除常见画质数值），优先取最后一个合理集号（网盘命名如「片名 2024 125 4K」集号总在末尾）
        val candidates = Regex("""(?<!\d)0*(\d{1,4})(?!\d)""").findAll(cleaned)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .filter { it in 1..2000 && it !in listOf(480, 720, 1080, 2160) }
            .toList()
        if (candidates.isNotEmpty()) {
            return candidates.last()
        }
        return null
    }

    fun extractEpisodeNumber(episodeName: String?, episodeIndex: Int, filmTitle: String? = null): Int {
        return extractEpisodeNumberOrNull(episodeName, filmTitle) ?: (episodeIndex + 1).coerceAtLeast(1)
    }

    private fun httpGetText(
        client: OkHttpClient,
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): String? {
        val bytes = httpGetBytes(client, url, headers) ?: return null
        return inflateAuto(bytes).toString(Charsets.UTF_8)
    }

    private fun httpGetBytes(
        client: OkHttpClient,
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): ByteArray? {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", WEB_UA)
            .get()
        headers.forEach { (k, v) -> builder.header(k, v) }
        return runCatching {
            client.newCall(builder.build()).execute().use { res ->
                if (!res.isSuccessful) return@use null
                res.body?.bytes()
            }
        }.getOrNull()
    }

    private fun inflateAuto(bytes: ByteArray): ByteArray {
        if (bytes.size < 2) return bytes
        // GZIP magic: 1F 8B
        if (bytes[0] == 0x1F.toByte() && bytes[1] == 0x8B.toByte()) {
            return runCatching { GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() } }
                .getOrDefault(bytes)
        }
        // ZLIB header (78 01 / 78 5E / 78 9C / 78 DA)
        if (bytes[0] == 0x78.toByte() && bytes[1] in setOf(0x01.toByte(), 0x5E.toByte(), 0x9C.toByte(), 0xDA.toByte())) {
            return runCatching { InflaterInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() } }
                .getOrDefault(bytes)
        }
        // Raw DEFLATE (Bilibili comment.bilibili.com XML)
        if (bytes[0] != '<'.code.toByte() && bytes[0] != '{'.code.toByte() && bytes[0] != '['.code.toByte()) {
            val rawDeflate = runCatching {
                val inflater = Inflater(true)
                try {
                    InflaterInputStream(ByteArrayInputStream(bytes), inflater).use { it.readBytes() }
                } finally {
                    inflater.end()
                }
            }.getOrNull()
            if (rawDeflate != null && rawDeflate.isNotEmpty()) return rawDeflate
        }
        return bytes
    }

    private fun parseHexColor(raw: String): Int {
        val s = raw.trim().removePrefix("#").removePrefix("0x").removePrefix("0X")
        if (s.isEmpty()) return 0xFFFFFF
        val parsed = s.toLongOrNull(16) ?: s.toLongOrNull(10) ?: 0xFFFFFFL
        val rgb = (parsed and 0xFFFFFFL).toInt()
        return if (rgb == 0) 0xFFFFFF else rgb
    }

    private fun unescapeXml(input: String): String {
        if (!input.contains('&')) return input
        return input
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
    }

    private fun md5Hex(input: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(32)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            if (v < 16) sb.append('0')
            sb.append(v.toString(16))
        }
        return sb.toString()
    }

    private fun JsonElement.asStr(): String? = when (this) {
        is JsonPrimitive -> contentOrNull
        else -> null
    }
}
