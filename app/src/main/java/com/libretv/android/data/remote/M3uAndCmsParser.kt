package com.libretv.android.data.remote

import android.util.Base64
import com.libretv.android.data.model.EpisodeItem
import com.libretv.android.data.model.ImportedConfigBundle
import com.libretv.android.data.model.LiveChannel
import com.libretv.android.data.model.LivePlaylistResponse
import com.libretv.android.data.model.LiveSourceConfig
import com.libretv.android.data.model.PlayRouteGroup
import com.libretv.android.data.model.PlayRouteTarget
import com.libretv.android.data.model.SearchResultItem
import com.libretv.android.data.model.SourceConfig
import com.libretv.android.data.model.VideoDetail
import com.libretv.android.data.model.VideoInfo
import com.libretv.android.data.model.VodFavoriteItem
import com.libretv.android.data.model.WatchHistoryItem
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.net.URI

/**
 * 纯客户端独立解析器：不连接 LibreTV 服务端时，直接在手机/电视端完成
 * M3U 直播列表解析、Apple CMS V10 点播接口解析，以及 LibreTV/TVBOX 订阅解析。
 */
object M3uAndCmsParser {

    @OptIn(ExperimentalSerializationApi::class)
    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
        allowTrailingComma = true
    }

    private val attrRegex = Regex("""([a-zA-Z0-9_-]+)="([^"]*)"""")

    fun parseM3u(content: String, baseUrl: String? = null): LivePlaylistResponse {
        val lines = content.split('\r', '\n')
        val channels = mutableListOf<LiveChannel>()
        var playlistName: String? = null
        var pendingName: String? = null
        var pendingAttrs: Map<String, String> = emptyMap()

        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#PLAYLIST:", ignoreCase = true)) {
                playlistName = line.substringAfter(':').trim().takeIf { it.isNotEmpty() }
            } else if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                val commaIdx = line.lastIndexOf(',')
                val meta = if (commaIdx >= 0) line.substring(8, commaIdx) else line.substring(8)
                val name = if (commaIdx >= 0) line.substring(commaIdx + 1).trim() else ""
                val map = mutableMapOf<String, String>()
                attrRegex.findAll(meta).forEach { m ->
                    map[m.groupValues[1].lowercase()] = m.groupValues[2].trim()
                }
                pendingAttrs = map
                pendingName = name.ifEmpty { map["tvg-name"] ?: "未知频道" }
            } else if (!line.startsWith("#")) {
                val name = pendingName
                if (name != null) {
                    val resolvedUrl = resolveRelative(line, baseUrl)
                    val tvgId = pendingAttrs["tvg-id"]?.takeIf { it.isNotEmpty() }
                    val rawName = pendingAttrs["tvg-name"]?.takeIf { it.isNotEmpty() }
                    val logo = pendingAttrs["tvg-logo"]?.takeIf { it.isNotEmpty() }
                    val group = pendingAttrs["group-title"]?.takeIf { it.isNotEmpty() } ?: "未分组"
                    channels.add(
                        LiveChannel(
                            id = tvgId ?: resolvedUrl.hashCode().toUInt().toString(16),
                            name = name,
                            url = resolvedUrl,
                            logo = logo,
                            group = group,
                            tvgId = tvgId,
                            rawName = rawName,
                        )
                    )
                    pendingName = null
                    pendingAttrs = emptyMap()
                }
            }
        }
        val groups = channels.mapNotNull { it.group }.distinct().sorted()
        return LivePlaylistResponse(name = playlistName, channels = channels, groups = groups)
    }

    private fun resolveRelative(url: String, baseUrl: String?): String {
        if (url.contains("://") || baseUrl.isNullOrBlank()) {
            return url
        }
        return runCatching { URI(baseUrl).resolve(url).toString() }.getOrDefault(url)
    }

    /** 解析 Apple CMS V10 搜索列表 JSON */
    fun parseCmsSearchList(rawJson: String, source: SourceConfig): List<SearchResultItem> {
        val root = runCatching { lenientJson.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
        val listEl = root["list"] as? JsonArray ?: return emptyList()
        return listEl.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val vodId = obj.str("vod_id") ?: return@mapNotNull null
            val name = obj.str("vod_name") ?: return@mapNotNull null
            SearchResultItem(
                sourceKey = source.key,
                sourceName = source.name,
                vodId = vodId,
                name = name,
                pic = obj.str("vod_pic"),
                typeName = obj.str("type_name"),
                year = obj.str("vod_year"),
                area = obj.str("vod_area"),
                remarks = obj.str("vod_remarks"),
                sourceUrl = source.url,
                isAdult = source.isAdult,
            )
        }
    }

    /** 解析 Apple CMS V10 / TVBox 爬虫影片详情与播放分集 */
    fun parseCmsDetail(
        rawJson: String,
        source: SourceConfig,
        allowNonHttpEpisodes: Boolean = false,
    ): VideoDetail? {
        val root = runCatching { lenientJson.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
        val listEl = root["list"] as? JsonArray ?: return null
        val obj = listEl.firstOrNull() as? JsonObject ?: return null

        val playFrom = (obj.str("vod_play_from") ?: "").split("$$$")
        val playUrlGroups = (obj.str("vod_play_url") ?: "").split("$$$")

        fun parseGroupEntries(raw: String): List<Pair<String, String>> = raw
            .split('#')
            .mapNotNull { entry ->
                val trimmed = entry.trim()
                if (trimmed.isEmpty()) return@mapNotNull null
                val parts = trimmed.split('$', limit = 2)
                val (epName, epUrl) = if (parts.size == 2) {
                    parts[0].trim() to parts[1].trim()
                } else {
                    "" to parts[0].trim()
                }
                if (epUrl.isEmpty()) return@mapNotNull null
                if (!allowNonHttpEpisodes && !epUrl.startsWith("http://", true) && !epUrl.startsWith("https://", true)) {
                    return@mapNotNull null
                }
                epName to epUrl
            }

        val allParsedGroups: List<Pair<String, List<Pair<String, String>>>> = playUrlGroups.mapIndexedNotNull { idx, grp ->
            val entries = parseGroupEntries(grp)
            if (entries.isEmpty()) return@mapIndexedNotNull null
            val flag = playFrom.getOrNull(idx)?.trim()?.takeIf { it.isNotEmpty() } ?: "线路${idx + 1}"
            flag to entries
        }
        if (allParsedGroups.isEmpty()) return null

        val resolvedChosenIdx = run {
            val byFrom = allParsedGroups.indexOfFirst { it.first.contains("m3u8", ignoreCase = true) }
            if (byFrom >= 0) byFrom
            else {
                val byUrl = allParsedGroups.indexOfFirst { (_, eps) -> eps.any { it.second.contains(".m3u8", ignoreCase = true) } }
                if (byUrl >= 0) byUrl else 0
            }
        }

        val routeGroups = allParsedGroups.map { (grpFlag, entries) ->
            val eps = entries.map { (epName, epUrl) ->
                // 不再在解析层做隐蔽跨线路 altTargets 回退；所有线路均展示在 UI 中，由播放器层按「同源多线路 → 换源」显式切换（弹二维码即止）
                EpisodeItem(
                    url = epUrl,
                    name = epName.ifEmpty { null },
                    flag = grpFlag,
                    altTargets = emptyList(),
                )
            }
            PlayRouteGroup(flag = grpFlag, episodes = eps)
        }
        val episodeItems = routeGroups[resolvedChosenIdx].episodes

        if (episodeItems.isEmpty()) return null

        val info = VideoInfo(
            title = obj.str("vod_name"),
            cover = obj.str("vod_pic"),
            desc = cleanDetailText(obj.str("vod_content") ?: obj.str("vod_blurb")),
            typeName = obj.str("type_name"),
            year = obj.str("vod_year"),
            area = obj.str("vod_area"),
            director = cleanPeopleList(obj.str("vod_director") ?: obj.str("director")),
            actor = cleanPeopleList(obj.str("vod_actor") ?: obj.str("actor")),
            remarks = obj.str("vod_remarks"),
            sourceKey = source.key,
            sourceName = source.name,
            sourceUrl = source.url,
        )

        return VideoDetail(
            episodes = episodeItems.map { it.url },
            episodeItems = episodeItems,
            videoInfo = info,
            routes = routeGroups,
            selectedRouteIndex = resolvedChosenIdx,
        )
    }

    /**
     * 从原始响应字节提取配置 JSON 文本：
     * - 兼容 TVBox 常见的「图片隐写 + `**` + Base64」格式（如 BMP/PNG/JPG 后拼接 `**<Base64>`），
     *   直接按字节定位 `**` 避免二进制图片头经 UTF-8 转换损坏；
     * - 普通明文 JSON 或纯 Base64 文本同样自动识别。
     */
    fun extractSubscriptionJsonText(rawBytes: ByteArray): String {
        if (rawBytes.isEmpty()) return ""
        val decodedFromMarker = tryDecodeAfterDoubleStar(rawBytes)
        if (decodedFromMarker != null) return decodedFromMarker
        val utf8 = rawBytes.toString(Charsets.UTF_8).trimStart('\uFEFF').trim()
        return decodeTvboxStringIfNeeded(utf8)
    }

    private fun tryDecodeAfterDoubleStar(bytes: ByteArray): String? {
        // 先判断开头是否已经是明文 JSON（跳过 UTF-8 BOM 与空白），若是则无需走隐写解码
        var head = 0
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            head = 3
        }
        while (head < bytes.size && (bytes[head] == ' '.code.toByte() || bytes[head] == '\t'.code.toByte() || bytes[head] == '\r'.code.toByte() || bytes[head] == '\n'.code.toByte())) {
            head++
        }
        if (head < bytes.size && (bytes[head] == '{'.code.toByte() || bytes[head] == '['.code.toByte())) {
            return null
        }
        // 查找 `**` (0x2A, 0x2A) 分隔符，提取其后的 Base64 文本解码
        val star = '*'.code.toByte()
        var idx = 0
        while (idx < bytes.size - 2) {
            if (bytes[idx] == star && bytes[idx + 1] == star) {
                val tail = String(bytes, idx + 2, bytes.size - (idx + 2), Charsets.ISO_8859_1)
                    .replace(Regex("\\s+"), "")
                val decoded = tryDecodeBase64Json(tail)
                if (decoded != null) return decoded
            }
            idx++
        }
        return null
    }

    private fun decodeTvboxStringIfNeeded(rawText: String): String {
        val trimmed = rawText.trimStart('\uFEFF').trim()
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) return trimmed
        val starIdx = trimmed.indexOf("**")
        if (starIdx >= 0) {
            val tail = trimmed.substring(starIdx + 2).replace(Regex("\\s+"), "")
            tryDecodeBase64Json(tail)?.let { return it }
        }
        // 兼容整段直接为 Base64 编码的 JSON
        if (trimmed.length >= 16 && !trimmed.contains('<')) {
            tryDecodeBase64Json(trimmed.replace(Regex("\\s+"), ""))?.let { return it }
        }
        return trimmed
    }

    private fun tryDecodeBase64Json(b64: String): String? {
        if (b64.length < 12) return null
        val bytes = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull() ?: return null
        val text = bytes.toString(Charsets.UTF_8).trimStart('\uFEFF').trim()
        return if (text.startsWith("{") || text.startsWith("[") || text.contains("\"sites\"") || text.contains("\"lives\"")) {
            text
        } else null
    }

    /** 保留字符串字面量内的 `http://` / `https://`，仅剔除 JSON 字符串外部的 `//` 单行注释与 `/* ... */` 块注释 */
    private fun stripJsonComments(input: String): String {
        val out = StringBuilder(input.length)
        var i = 0
        var inString = false
        var escaped = false
        val n = input.length
        while (i < n) {
            val c = input[i]
            if (inString) {
                out.append(c)
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    inString = false
                }
                i++
                continue
            }
            if (c == '"') {
                inString = true
                out.append(c)
                i++
            } else if (c == '/' && i + 1 < n && input[i + 1] == '/') {
                i += 2
                while (i < n && input[i] != '\n' && input[i] != '\r') i++
            } else if (c == '/' && i + 1 < n && input[i + 1] == '*') {
                i += 2
                while (i + 1 < n && !(input[i] == '*' && input[i + 1] == '/')) i++
                i = (i + 2).coerceAtMost(n)
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    /** 客户端独立解析 LibreTV-Settings v2.0.0（完整对称还原）、LibreTV-SourceList JSON 或 TVBOX 配置 JSON（含图片隐写 Base64） */
    fun parseSubscriptionJson(rawText: String): ImportedConfigBundle {
        val decoded = decodeTvboxStringIfNeeded(rawText)
        val cleaned = stripJsonComments(decoded).trim()
        val element = lenientJson.parseToJsonElement(cleaned)
        val vodList = mutableListOf<SourceConfig>()
        val liveList = mutableListOf<LiveSourceConfig>()
        var skippedSpiderCount = 0
        var name: String? = null

        if (element is JsonObject) {
            name = element.str("name")
            // 0. 兼容 LibreTV 网页端导出的 LibreTV-Settings 完整配置 JSON（对称还原全部字段）
            if (name == "LibreTV-Settings" && element["data"] is JsonObject) {
                val dataObj = element["data"]!!.jsonObject
                var selectedVodKeys: Set<String>? = null
                var liveFavorites: Set<String>? = null
                var filterAdult: Boolean? = null
                var recommendSource: String? = null
                val historyList = mutableListOf<WatchHistoryItem>()

                val rawSettingsStr = dataObj.str("libretv-settings")
                    ?: dataObj.entries.firstOrNull { it.key.contains("settings", true) }?.value?.let {
                        (it as? JsonPrimitive)?.contentOrNull
                    }
                if (!rawSettingsStr.isNullOrBlank()) {
                    val settingsRoot = runCatching { lenientJson.parseToJsonElement(rawSettingsStr).jsonObject }.getOrNull()
                    val stateObj = (settingsRoot?.get("state") as? JsonObject) ?: settingsRoot
                    if (stateObj != null) {
                        (stateObj["customAPIs"] as? JsonArray)?.forEachIndexed { idx, el ->
                            val o = el as? JsonObject ?: return@forEachIndexed
                            val url = o.str("url") ?: o.str("api") ?: return@forEachIndexed
                            if (!url.startsWith("http", true)) return@forEachIndexed
                            vodList.add(
                                SourceConfig(
                                    key = o.str("key") ?: "ltv_vod_${System.currentTimeMillis()}_$idx",
                                    name = o.str("name") ?: url,
                                    url = url,
                                    detail = o.str("detail"),
                                    isAdult = o["isAdult"]?.jsonPrimitive?.booleanOrNull
                                        ?: (o["isAdult"]?.jsonPrimitive?.contentOrNull == "true"),
                                    origin = "custom",
                                )
                            )
                        }
                        (stateObj["selectedKeys"] as? JsonArray)?.let { arr ->
                            selectedVodKeys = arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }.toSet()
                        }
                        val liveArr = (stateObj["liveSubscriptions"] as? JsonArray)
                            ?: (stateObj["customLiveSources"] as? JsonArray)
                        liveArr?.forEachIndexed { idx, el ->
                            val o = el as? JsonObject ?: return@forEachIndexed
                            val url = o.str("url") ?: return@forEachIndexed
                            if (!url.startsWith("http", true)) return@forEachIndexed
                            liveList.add(
                                LiveSourceConfig(
                                    key = o.str("key") ?: "ltv_live_${System.currentTimeMillis()}_$idx",
                                    name = o.str("name") ?: url,
                                    url = url,
                                    epg = o.str("epg"),
                                    origin = "custom",
                                )
                            )
                        }
                        (stateObj["liveFavorites"] as? JsonArray)?.let { arr ->
                            liveFavorites = arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }.toSet()
                        }
                        filterAdult = (stateObj["yellowFilter"] as? JsonPrimitive)?.booleanOrNull
                        recommendSource = stateObj.str("recommendSource")?.takeIf { it in setOf("hot-list", "douban", "bangumi", "hongguo", "hg-rank", "javranking", "javbus") }
                    }
                }

                // 还原观看历史（viewingHistory）
                val rawHistoryStr = dataObj.str("viewingHistory")
                if (!rawHistoryStr.isNullOrBlank()) {
                    val arr = runCatching { lenientJson.parseToJsonElement(rawHistoryStr).jsonArray }.getOrNull()
                    arr?.forEach { el ->
                        val o = el as? JsonObject ?: return@forEach
                        val sKey = o.str("sourceKey") ?: o.str("sourceCode") ?: return@forEach
                        val vId = o.str("vodId") ?: o.str("vod_id") ?: return@forEach
                        val title = o.str("title") ?: return@forEach
                        val epIdx = (o["episodeIndex"] as? JsonPrimitive)?.intOrNull ?: 0
                        val posSec = (o["playbackPosition"] as? JsonPrimitive)?.longOrNull ?: 0L
                        val ts = (o["timestamp"] as? JsonPrimitive)?.longOrNull ?: System.currentTimeMillis()
                        historyList.add(
                            WatchHistoryItem(
                                sourceKey = sKey,
                                sourceName = o.str("sourceName") ?: sKey,
                                sourceUrl = o.str("sourceUrl"),
                                vodId = vId,
                                title = title,
                                cover = o.str("pic"),
                                episodeIndex = epIdx,
                                episodeName = "第${epIdx + 1}集",
                                positionMs = (posSec * 1000L).coerceAtLeast(0L),
                                updatedAt = ts,
                            )
                        )
                    }
                }

                // 还原追剧收藏（vodFavorites，LibreTV-Android 扩展字段，向后兼容 Web 版）
                val vodFavoritesList = mutableListOf<VodFavoriteItem>()
                val rawVodFavStr = dataObj.str("vodFavorites")
                if (!rawVodFavStr.isNullOrBlank()) {
                    val arr = runCatching { lenientJson.parseToJsonElement(rawVodFavStr).jsonArray }.getOrNull()
                    arr?.forEach { el ->
                        val o = el as? JsonObject ?: return@forEach
                        val sKey = o.str("sourceKey") ?: o.str("sourceCode") ?: return@forEach
                        val vId = o.str("vodId") ?: o.str("vod_id") ?: return@forEach
                        val title = o.str("title") ?: return@forEach
                        vodFavoritesList.add(
                            VodFavoriteItem(
                                sourceKey = sKey,
                                sourceName = o.str("sourceName") ?: sKey,
                                sourceUrl = o.str("sourceUrl"),
                                vodId = vId,
                                title = title,
                                cover = o.str("cover") ?: o.str("pic"),
                                remarks = o.str("remarks"),
                                addedAt = (o["addedAt"] as? JsonPrimitive)?.longOrNull ?: System.currentTimeMillis(),
                                knownEpisodeCount = (o["knownEpisodeCount"] as? JsonPrimitive)?.intOrNull ?: 0,
                                latestEpisodeName = o.str("latestEpisodeName"),
                                lastWatchedEpisodeIndex = (o["lastWatchedEpisodeIndex"] as? JsonPrimitive)?.intOrNull ?: -1,
                                hasUpdate = (o["hasUpdate"] as? JsonPrimitive)?.booleanOrNull ?: false,
                                newEpisodeCount = (o["newEpisodeCount"] as? JsonPrimitive)?.intOrNull ?: 0,
                                pinned = (o["pinned"] as? JsonPrimitive)?.booleanOrNull ?: false,
                                lastCheckedAt = (o["lastCheckedAt"] as? JsonPrimitive)?.longOrNull ?: 0L,
                                updatedAt = (o["updatedAt"] as? JsonPrimitive)?.longOrNull ?: 0L,
                            )
                        )
                    }
                }

                return ImportedConfigBundle(
                    name = "LibreTV 网页配置导入",
                    sources = vodList,
                    liveSources = liveList,
                    selectedVodKeys = selectedVodKeys,
                    liveFavorites = liveFavorites,
                    filterAdult = filterAdult,
                    recommendSource = recommendSource,
                    watchHistory = historyList,
                    vodFavorites = vodFavoritesList,
                )
            }
            // 1. LibreTV-SourceList 格式
            (element["sources"] as? JsonArray)?.forEachIndexed { idx, el ->
                val o = el as? JsonObject ?: return@forEachIndexed
                val url = o.str("url") ?: o.str("api") ?: return@forEachIndexed
                if (!url.startsWith("http", true)) return@forEachIndexed
                vodList.add(
                    SourceConfig(
                        key = "sub_vod_${System.currentTimeMillis()}_$idx",
                        name = o.str("name") ?: url,
                        url = url,
                        detail = o.str("detail"),
                        isAdult = o["isAdult"]?.jsonPrimitive?.booleanOrNull
                            ?: (o["isAdult"]?.jsonPrimitive?.contentOrNull == "true"),
                        origin = "subscription",
                    )
                )
            }
            (element["liveSources"] as? JsonArray)?.forEachIndexed { idx, el ->
                val o = el as? JsonObject ?: return@forEachIndexed
                val url = o.str("url") ?: return@forEachIndexed
                if (!url.startsWith("http", true)) return@forEachIndexed
                liveList.add(
                    LiveSourceConfig(
                        key = "sub_live_${System.currentTimeMillis()}_$idx",
                        name = o.str("name") ?: url,
                        url = url,
                        epg = o.str("epg"),
                        origin = "subscription",
                    )
                )
            }
            // 2. TVBOX 格式 (sites / lives)
            val topSpider = element.str("spider")
            (element["sites"] as? JsonArray)?.forEachIndexed { idx, el ->
                val o = el as? JsonObject ?: return@forEachIndexed
                val typeNum = o["type"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                val rawApi = o.str("api") ?: return@forEachIndexed
                if (typeNum == 1 && rawApi.startsWith("http", true)) {
                    val cleanApi = cleanCmsApiUrl(rawApi)
                    vodList.add(
                        SourceConfig(
                            key = "tvbox_vod_${System.currentTimeMillis()}_$idx",
                            name = o.str("name") ?: o.str("key") ?: cleanApi,
                            url = cleanApi,
                            origin = "subscription",
                            type = 1,
                        )
                    )
                } else if (typeNum == 3 || rawApi.startsWith("csp_", true)) {
                    val searchable = o["searchable"]?.jsonPrimitive?.intOrNull ?: 1
                    val siteJar = o.str("jar") ?: topSpider
                    val isJsOrUnsupported = rawApi.endsWith(".js", true) ||
                        rawApi.endsWith(".py", true) ||
                        rawApi.contains("DRPY", true) ||
                        rawApi.contains("XYQ", true) ||
                        rawApi.contains("Push", true) ||
                        rawApi.contains("Local", true) ||
                        rawApi.contains("Config", true) ||
                        rawApi.contains("MyDrive", true) ||
                        rawApi.contains("Live", true) ||
                        rawApi.contains("DouDou", true)
                    if (searchable == 0 || isJsOrUnsupported || siteJar.isNullOrBlank() || !siteJar.startsWith("http", true) || !rawApi.startsWith("csp_", true)) {
                        skippedSpiderCount++
                        return@forEachIndexed
                    }
                    val extEl = o["ext"]
                    val extStr = when (extEl) {
                        null -> null
                        is JsonPrimitive -> extEl.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                        else -> extEl.toString()
                    }
                    val siteHash = "$siteJar|$rawApi|${extStr.orEmpty()}".hashCode().toUInt().toString(16)
                    val siteKey = o.str("key")?.replace(Regex("[^a-zA-Z0-9_-]"), "_")?.take(24)
                        ?.takeIf { it.isNotBlank() } ?: "sp_$idx"
                    vodList.add(
                        SourceConfig(
                            key = "tvbox_sp_${siteKey}_$siteHash",
                            name = o.str("name") ?: o.str("key") ?: rawApi,
                            url = "tvbox://$rawApi/$siteHash",
                            origin = "tvbox",
                            type = 3,
                            spider = siteJar,
                            spiderApi = rawApi,
                            ext = extStr,
                        )
                    )
                }
            }
            (element["lives"] as? JsonArray)?.forEachIndexed { idx, el ->
                val o = el as? JsonObject ?: return@forEachIndexed
                val directUrl = o.str("url")
                if (directUrl != null && directUrl.startsWith("http", true) &&
                    (directUrl.contains(".m3u", true) || o.str("name")?.contains("m3u", true) == true)
                ) {
                    liveList.add(
                        LiveSourceConfig(
                            key = "tvbox_live_${System.currentTimeMillis()}_$idx",
                            name = o.str("name") ?: "TVBOX 直播源 ${idx + 1}",
                            url = directUrl,
                            epg = o.str("epg"),
                            origin = "subscription",
                        )
                    )
                }
            }
        } else if (element is JsonArray) {
            // 裸数组接口目录
            element.forEachIndexed { idx, el ->
                val o = el as? JsonObject ?: return@forEachIndexed
                val url = o.str("url") ?: o.str("baseUrl") ?: o.str("api") ?: return@forEachIndexed
                if (!url.startsWith("http", true)) return@forEachIndexed
                vodList.add(
                    SourceConfig(
                        key = "sub_arr_${System.currentTimeMillis()}_$idx",
                        name = o.str("name") ?: url,
                        url = url,
                        origin = "subscription",
                    )
                )
            }
        }

        return ImportedConfigBundle(
            name = name,
            sources = vodList,
            liveSources = liveList,
            skippedSpiderCount = skippedSpiderCount,
        )
    }

    /** 清理 TVBox 采集站 URL 尾部自带的 `?ac=list` / `&ac=list` 等冗余参数，避免与后续 `ac=videolist` 冲突 */
    private fun cleanCmsApiUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        val qIdx = trimmed.indexOf('?')
        if (qIdx < 0) return trimmed.trimEnd('/')
        val base = trimmed.substring(0, qIdx).trimEnd('/')
        val keptParams = trimmed.substring(qIdx + 1)
            .split('&')
            .filter { part ->
                val key = part.substringBefore('=').lowercase()
                part.isNotBlank() && key != "ac" && key != "at"
            }
        return if (keptParams.isEmpty()) base else "$base?${keptParams.joinToString("&")}"
    }

    private fun cleanDetailText(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw
            .replace(Regex("<[^>]+>"), "")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace(Regex("\\s+"), " ")
            .trim()
        return cleaned.takeIf { it.isNotEmpty() }
    }

    private fun cleanPeopleList(raw: String?): String? {
        val base = cleanDetailText(raw) ?: return null
        val stripped = base
            .replace(Regex("^(导演|主演|演员)\\s*[:：]\\s*"), "")
            .trim(',', '，', '/', '、', ' ')
        return stripped.takeIf { it.isNotEmpty() && it != "未知" && it != "内详" && it != "暂无" }
    }

    private fun JsonObject.str(key: String): String? {
        val v = this[key] as? JsonPrimitive ?: return null
        return v.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    }
}
