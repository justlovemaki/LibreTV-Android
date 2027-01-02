package com.fongmi.android.tv.libre.data.remote

import android.util.Base64
import com.fongmi.android.tv.libre.data.model.EpisodeItem
import com.fongmi.android.tv.libre.data.model.ImportedConfigBundle
import com.fongmi.android.tv.libre.data.model.LastLivePlayback
import com.fongmi.android.tv.libre.data.model.LiveChannel
import com.fongmi.android.tv.libre.data.model.LivePlaylistResponse
import com.fongmi.android.tv.libre.data.model.LiveSourceConfig
import com.fongmi.android.tv.libre.data.model.LocalLiveBackupItem
import com.fongmi.android.tv.libre.data.model.PlayRouteGroup
import com.fongmi.android.tv.libre.data.model.PlayRouteTarget
import com.fongmi.android.tv.libre.data.model.SavedSubscription
import com.fongmi.android.tv.libre.data.model.SearchResultItem
import com.fongmi.android.tv.libre.data.model.ServerConnectionConfig
import com.fongmi.android.tv.libre.data.model.SourceConfig
import com.fongmi.android.tv.libre.data.model.VideoDetail
import com.fongmi.android.tv.libre.data.model.VideoInfo
import com.fongmi.android.tv.libre.data.model.VodFavoriteItem
import com.fongmi.android.tv.libre.data.model.VodOrderPreference
import com.fongmi.android.tv.libre.data.model.WatchHistoryItem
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
    private val xmlVideoBlockRegex = Regex("""<video\b[^>]*>([\s\S]*?)</video>""", RegexOption.IGNORE_CASE)
    private val xmlDdTagRegex = Regex("""<dd\b([^>]*)>([\s\S]*?)</dd>""", RegexOption.IGNORE_CASE)
    private val xmlFlagAttrRegex = Regex("""flag\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""", RegexOption.IGNORE_CASE)
    private val xmlCdataRegex = Regex("""<!\[CDATA\[([\s\S]*?)]]>""")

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

    /** 判断响应文本是否为标准 Apple CMS / TVBox type=0 XML（排除 HTML 报错页/JS 挑战页） */
    fun isCmsXmlResponse(raw: String): Boolean {
        val trimmed = raw.trimStart('\uFEFF').trim()
        if (!trimmed.startsWith("<")) return false
        val head = trimmed.take(512)
        if (head.contains("<html", ignoreCase = true) || head.contains("<!doctype html", ignoreCase = true)) {
            return false
        }
        return trimmed.contains("<rss", ignoreCase = true) ||
            (trimmed.contains("<list", ignoreCase = true) &&
                (trimmed.contains("</list>", ignoreCase = true) || trimmed.contains("<video", ignoreCase = true))) ||
            trimmed.contains("<video>", ignoreCase = true)
    }

    /** 解析 Apple CMS 搜索列表（自动兼容 V10 JSON 与 type=0 XML） */
    fun parseCmsSearchList(rawJson: String, source: SourceConfig): List<SearchResultItem> {
        val trimmed = rawJson.trimStart('\uFEFF').trim()
        if (isCmsXmlResponse(trimmed)) {
            return parseCmsXmlSearchList(trimmed, source)
        }
        val root = runCatching { lenientJson.parseToJsonElement(trimmed).jsonObject }.getOrNull() ?: return emptyList()
        val listEl = root["list"] as? JsonArray ?: return emptyList()
        return listEl.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val vodId = obj.str("vod_id") ?: return@mapNotNull null
            val name = cleanDetailText(obj.str("vod_name")) ?: return@mapNotNull null
            SearchResultItem(
                sourceKey = source.key,
                sourceName = source.name,
                vodId = vodId,
                name = name,
                pic = obj.str("vod_pic"),
                typeName = cleanDetailText(obj.str("type_name")),
                year = cleanDetailText(obj.str("vod_year")),
                area = cleanDetailText(obj.str("vod_area")),
                remarks = cleanDetailText(obj.str("vod_remarks")),
                sourceUrl = source.url,
                isAdult = source.isAdult,
            )
        }
    }

    private fun parseCmsXmlSearchList(rawXml: String, source: SourceConfig): List<SearchResultItem> {
        return xmlVideoBlockRegex.findAll(rawXml).mapNotNull { match ->
            val block = match.groupValues[1]
            val vodId = extractXmlTag(block, "id") ?: return@mapNotNull null
            val name = cleanDetailText(extractXmlTag(block, "name")) ?: return@mapNotNull null
            SearchResultItem(
                sourceKey = source.key,
                sourceName = source.name,
                vodId = vodId,
                name = name,
                pic = extractXmlTag(block, "pic"),
                typeName = cleanDetailText(extractXmlTag(block, "type")),
                year = cleanDetailText(extractXmlTag(block, "year"))?.takeIf { it != "0" },
                area = cleanDetailText(extractXmlTag(block, "area")),
                remarks = cleanDetailText(extractXmlTag(block, "note")),
                sourceUrl = source.url,
                isAdult = source.isAdult,
            )
        }.toList()
    }

    /** 解析 Apple CMS / TVBox 爬虫影片详情与播放分集（自动兼容 V10 JSON 与 type=0 XML） */
    fun parseCmsDetail(
        rawJson: String,
        source: SourceConfig,
        allowNonHttpEpisodes: Boolean = false,
    ): VideoDetail? {
        val trimmed = rawJson.trimStart('\uFEFF').trim()
        if (isCmsXmlResponse(trimmed)) {
            return parseCmsXmlDetail(trimmed, source, allowNonHttpEpisodes)
        }
        val root = runCatching { lenientJson.parseToJsonElement(trimmed).jsonObject }.getOrNull() ?: return null
        val listEl = root["list"] as? JsonArray ?: return null
        val obj = listEl.firstOrNull() as? JsonObject ?: return null

        val playFrom = (obj.str("vod_play_from") ?: "").split("$$$")
        val playUrlGroups = (obj.str("vod_play_url") ?: "").split("$$$")
        val rawRoutePairs = playUrlGroups.mapIndexed { idx, grp ->
            val flag = playFrom.getOrNull(idx)?.trim()?.takeIf { it.isNotEmpty() } ?: "线路${idx + 1}"
            flag to grp
        }

        return buildVideoDetail(
            rawRoutePairs = rawRoutePairs,
            title = obj.str("vod_name"),
            cover = obj.str("vod_pic"),
            desc = obj.str("vod_content") ?: obj.str("vod_blurb"),
            typeName = obj.str("type_name"),
            year = obj.str("vod_year"),
            area = obj.str("vod_area"),
            director = obj.str("vod_director") ?: obj.str("director"),
            actor = obj.str("vod_actor") ?: obj.str("actor"),
            remarks = obj.str("vod_remarks"),
            source = source,
            allowNonHttpEpisodes = allowNonHttpEpisodes,
        )
    }

    private fun parseCmsXmlDetail(
        rawXml: String,
        source: SourceConfig,
        allowNonHttpEpisodes: Boolean,
    ): VideoDetail? {
        val firstVideo = xmlVideoBlockRegex.find(rawXml)?.groupValues?.get(1) ?: return null
        val dlSection = Regex("""<dl\b[^>]*>([\s\S]*?)</dl>""", RegexOption.IGNORE_CASE)
            .find(firstVideo)?.groupValues?.get(1) ?: firstVideo

        val rawRoutePairs = mutableListOf<Pair<String, String>>()
        xmlDdTagRegex.findAll(dlSection).forEachIndexed { idx, m ->
            val attrs = m.groupValues[1]
            val rawFlag = xmlFlagAttrRegex.find(attrs)?.let { fm ->
                fm.groupValues[1].ifEmpty { fm.groupValues[2].ifEmpty { fm.groupValues[3] } }
            }?.trim().orEmpty()
            val rawUrls = unwrapCdataAndDecodeXml(m.groupValues[2])
            if (rawUrls.isBlank()) return@forEachIndexed

            if (rawUrls.contains("$$$")) {
                val flags = rawFlag.split("$$$")
                rawUrls.split("$$$").forEachIndexed { subIdx, grp ->
                    val f = flags.getOrNull(subIdx)?.trim()?.takeIf { it.isNotEmpty() }
                        ?: "线路${rawRoutePairs.size + 1}"
                    rawRoutePairs.add(f to grp)
                }
            } else {
                val f = rawFlag.takeIf { it.isNotEmpty() } ?: "线路${idx + 1}"
                rawRoutePairs.add(f to rawUrls)
            }
        }

        return buildVideoDetail(
            rawRoutePairs = rawRoutePairs,
            title = extractXmlTag(firstVideo, "name"),
            cover = extractXmlTag(firstVideo, "pic"),
            desc = extractXmlTag(firstVideo, "des"),
            typeName = extractXmlTag(firstVideo, "type"),
            year = extractXmlTag(firstVideo, "year")?.takeIf { it != "0" },
            area = extractXmlTag(firstVideo, "area"),
            director = extractXmlTag(firstVideo, "director"),
            actor = extractXmlTag(firstVideo, "actor"),
            remarks = extractXmlTag(firstVideo, "note"),
            source = source,
            allowNonHttpEpisodes = allowNonHttpEpisodes,
        )
    }

    private fun buildVideoDetail(
        rawRoutePairs: List<Pair<String, String>>,
        title: String?,
        cover: String?,
        desc: String?,
        typeName: String?,
        year: String?,
        area: String?,
        director: String?,
        actor: String?,
        remarks: String?,
        source: SourceConfig,
        allowNonHttpEpisodes: Boolean,
    ): VideoDetail? {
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

        val allParsedGroups: List<Pair<String, List<Pair<String, String>>>> = rawRoutePairs.mapIndexedNotNull { idx, (rawFlag, grp) ->
            val entries = parseGroupEntries(grp)
            if (entries.isEmpty()) return@mapIndexedNotNull null
            val flag = rawFlag.trim().takeIf { it.isNotEmpty() } ?: "线路${idx + 1}"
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
            title = cleanDetailText(title),
            cover = cover,
            desc = cleanDetailText(desc),
            typeName = cleanDetailText(typeName),
            year = cleanDetailText(year),
            area = cleanDetailText(area),
            director = cleanPeopleList(director),
            actor = cleanPeopleList(actor),
            remarks = cleanDetailText(remarks),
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

    private fun extractXmlTag(block: String, tag: String): String? {
        val m = Regex("""<$tag\b[^>]*>([\s\S]*?)</$tag>""", RegexOption.IGNORE_CASE).find(block) ?: return null
        return unwrapCdataAndDecodeXml(m.groupValues[1]).takeIf { it.isNotEmpty() }
    }

    private fun unwrapCdataAndDecodeXml(raw: String): String {
        val trimmed = raw.trim()
        val unwrapped = if (trimmed.startsWith("<![CDATA[") && trimmed.endsWith("]]>")) {
            trimmed.substring(9, trimmed.length - 3)
        } else {
            xmlCdataRegex.replace(trimmed) { it.groupValues[1] }
        }
        return unwrapped
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&amp;", "&")
            .trim()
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
                            val isTvBoxScheme = url.startsWith("tvbox://", true) ||
                                url.startsWith("tvbox-py://", true) ||
                                url.startsWith("tvbox-js://", true)
                            if (!url.startsWith("http", true) && !isTvBoxScheme) return@forEachIndexed
                            val srcType = (o["type"] as? JsonPrimitive)?.intOrNull
                                ?: if (isTvBoxScheme) 3 else 1
                            val rawOrigin = o.str("origin")?.takeIf { it.isNotBlank() }
                                ?: if (srcType == 3) "tvbox" else "custom"
                            vodList.add(
                                SourceConfig(
                                    key = o.str("key") ?: "ltv_vod_${System.currentTimeMillis()}_$idx",
                                    name = o.str("name") ?: url,
                                    url = url,
                                    detail = o.str("detail"),
                                    isAdult = o["isAdult"]?.jsonPrimitive?.booleanOrNull
                                        ?: (o["isAdult"]?.jsonPrimitive?.contentOrNull == "true"),
                                    origin = rawOrigin,
                                    type = srcType,
                                    spider = o.str("spider"),
                                    spiderApi = o.str("spiderApi"),
                                    ext = o.str("ext"),
                                    groupName = o.str("groupName"),
                                    userEdited = (o["userEdited"] as? JsonPrimitive)?.booleanOrNull == true,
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
                                    userEdited = (o["userEdited"] as? JsonPrimitive)?.booleanOrNull == true,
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
                        val posMs = (o["positionMs"] as? JsonPrimitive)?.longOrNull
                            ?: ((o["playbackPosition"] as? JsonPrimitive)?.longOrNull?.times(1000L))
                            ?: 0L
                        val durMs = (o["durationMs"] as? JsonPrimitive)?.longOrNull ?: 0L
                        val ts = (o["timestamp"] as? JsonPrimitive)?.longOrNull
                            ?: (o["updatedAt"] as? JsonPrimitive)?.longOrNull
                            ?: System.currentTimeMillis()
                        historyList.add(
                            WatchHistoryItem(
                                sourceKey = sKey,
                                sourceName = o.str("sourceName") ?: sKey,
                                sourceUrl = o.str("sourceUrl"),
                                vodId = vId,
                                title = title,
                                cover = o.str("pic") ?: o.str("cover"),
                                year = o.str("year"),
                                typeName = o.str("typeName"),
                                episodeCount = (o["episodeCount"] as? JsonPrimitive)?.intOrNull ?: 0,
                                episodeIndex = epIdx,
                                episodeName = o.str("episodeName")?.takeIf { it.isNotBlank() } ?: "第${epIdx + 1}集",
                                routeFlag = o.str("routeFlag"),
                                positionMs = posMs.coerceAtLeast(0L),
                                durationMs = durMs.coerceAtLeast(0L),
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
                                year = o.str("year"),
                                remarks = o.str("remarks"),
                                addedAt = (o["addedAt"] as? JsonPrimitive)?.longOrNull ?: System.currentTimeMillis(),
                                knownEpisodeCount = (o["knownEpisodeCount"] as? JsonPrimitive)?.intOrNull ?: 0,
                                latestEpisodeNumber = (o["latestEpisodeNumber"] as? JsonPrimitive)?.intOrNull ?: 0,
                                latestEpisodeName = o.str("latestEpisodeName"),
                                lastWatchedEpisodeIndex = (o["lastWatchedEpisodeIndex"] as? JsonPrimitive)?.intOrNull ?: -1,
                                lastWatchedEpisodeNumber = (o["lastWatchedEpisodeNumber"] as? JsonPrimitive)?.intOrNull ?: 0,
                                lastWatchedEpisodeName = o.str("lastWatchedEpisodeName"),
                                hasUpdate = (o["hasUpdate"] as? JsonPrimitive)?.booleanOrNull ?: false,
                                newEpisodeCount = (o["newEpisodeCount"] as? JsonPrimitive)?.intOrNull ?: 0,
                                pinned = (o["pinned"] as? JsonPrimitive)?.booleanOrNull ?: false,
                                lastCheckedAt = (o["lastCheckedAt"] as? JsonPrimitive)?.longOrNull ?: 0L,
                                updatedAt = (o["updatedAt"] as? JsonPrimitive)?.longOrNull ?: 0L,
                            )
                        )
                    }
                }

                // 还原已保存的远程订阅列表（subscriptions，LibreTV-Android 扩展字段）
                val subscriptionsList = mutableListOf<SavedSubscription>()
                val rawSubsStr = dataObj.str("subscriptions")
                if (!rawSubsStr.isNullOrBlank()) {
                    val arr = runCatching { lenientJson.parseToJsonElement(rawSubsStr).jsonArray }.getOrNull()
                    arr?.forEachIndexed { idx, el ->
                        val o = el as? JsonObject ?: return@forEachIndexed
                        val subUrl = o.str("url")?.trim().orEmpty()
                        if (!subUrl.startsWith("http", ignoreCase = true)) return@forEachIndexed
                        val vodUrls = (o["vodUrls"] as? JsonArray)?.mapNotNull {
                            (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() }
                        }.orEmpty()
                        val liveUrls = (o["liveUrls"] as? JsonArray)?.mapNotNull {
                            (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() }
                        }.orEmpty()
                        val ignoredVodUrls = (o["ignoredVodUrls"] as? JsonArray)?.mapNotNull {
                            (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() }
                        }.orEmpty()
                        val ignoredLiveUrls = (o["ignoredLiveUrls"] as? JsonArray)?.mapNotNull {
                            (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() }
                        }.orEmpty()
                        subscriptionsList.add(
                            SavedSubscription(
                                id = o.str("id")?.takeIf { it.isNotBlank() } ?: "sub_imp_${System.currentTimeMillis()}_$idx",
                                name = o.str("name")?.takeIf { it.isNotBlank() } ?: subUrl,
                                url = subUrl,
                                vodUrls = vodUrls,
                                liveUrls = liveUrls,
                                vodCount = (o["vodCount"] as? JsonPrimitive)?.intOrNull ?: vodUrls.size,
                                liveCount = (o["liveCount"] as? JsonPrimitive)?.intOrNull ?: liveUrls.size,
                                syncLiveSources = (o["syncLiveSources"] as? JsonPrimitive)?.booleanOrNull ?: true,
                                ignoredVodUrls = ignoredVodUrls,
                                ignoredLiveUrls = ignoredLiveUrls,
                                createdAt = (o["createdAt"] as? JsonPrimitive)?.longOrNull ?: System.currentTimeMillis(),
                                lastSyncedAt = (o["lastSyncedAt"] as? JsonPrimitive)?.longOrNull ?: System.currentTimeMillis(),
                                lastError = o.str("lastError"),
                            )
                        )
                    }
                }

                // 还原 LibreTV-Android 完整应用状态（排序、禁用表、本地 M3U、全部偏好、影片级跳过/顺序、搜索历史、上次直播）
                var disabledVodKeys: Set<String>? = null
                var vodSourceOrder: List<String>? = null
                val localLiveFiles = mutableListOf<LocalLiveBackupItem>()
                var fullServerConfig: ServerConnectionConfig? = null
                val vodSkipIntros = LinkedHashMap<String, Int>()
                val vodSkipOutros = LinkedHashMap<String, Int>()
                val vodOrderPrefs = LinkedHashMap<String, VodOrderPreference>()
                val searchHistory = mutableListOf<String>()
                var lastLivePlayback: LastLivePlayback? = null

                val rawAndroidStateStr = dataObj.str("androidFullState")
                if (!rawAndroidStateStr.isNullOrBlank()) {
                    val androidObj = runCatching { lenientJson.parseToJsonElement(rawAndroidStateStr).jsonObject }.getOrNull()
                    if (androidObj != null) {
                        (androidObj["disabledVodKeys"] as? JsonArray)?.let { arr ->
                            disabledVodKeys = arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }.toSet()
                        }
                        (androidObj["vodSourceOrder"] as? JsonArray)?.let { arr ->
                            vodSourceOrder = arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
                        }
                        (androidObj["localLiveFiles"] as? JsonArray)?.forEach { el ->
                            val o = el as? JsonObject ?: return@forEach
                            val content = o.str("content").orEmpty()
                            if (content.isNotBlank()) {
                                localLiveFiles.add(
                                    LocalLiveBackupItem(
                                        name = o.str("name").orEmpty().ifBlank { "本地直播列表" },
                                        epg = o.str("epg"),
                                        userEdited = (o["userEdited"] as? JsonPrimitive)?.booleanOrNull == true,
                                        content = content,
                                    )
                                )
                            }
                        }
                        (androidObj["serverConfig"] as? JsonObject)?.let { scEl ->
                            fullServerConfig = runCatching {
                                lenientJson.decodeFromJsonElement(ServerConnectionConfig.serializer(), scEl)
                            }.getOrNull()
                        }
                        (androidObj["vodSkipIntros"] as? JsonObject)?.forEach { (k, v) ->
                            val sec = (v as? JsonPrimitive)?.intOrNull
                            if (k.isNotBlank() && sec != null && sec >= 0) vodSkipIntros[k] = sec
                        }
                        (androidObj["vodSkipOutros"] as? JsonObject)?.forEach { (k, v) ->
                            val sec = (v as? JsonPrimitive)?.intOrNull
                            if (k.isNotBlank() && sec != null && sec >= 0) vodSkipOutros[k] = sec
                        }
                        (androidObj["vodOrderPrefs"] as? JsonObject)?.forEach { (k, v) ->
                            val o = v as? JsonObject ?: return@forEach
                            if (k.isNotBlank()) {
                                vodOrderPrefs[k] = VodOrderPreference(
                                    episodeDescending = (o["episodeDescending"] as? JsonPrimitive)?.booleanOrNull == true,
                                    playOrderReverse = (o["playOrderReverse"] as? JsonPrimitive)?.booleanOrNull == true,
                                )
                            }
                        }
                        (androidObj["searchHistory"] as? JsonArray)?.forEach { el ->
                            (el as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let { searchHistory.add(it) }
                        }
                        (androidObj["lastLivePlayback"] as? JsonObject)?.let { lp ->
                            val srcUrl = lp.str("sourceUrl").orEmpty()
                            val chUrl = lp.str("channelUrl").orEmpty()
                            if (srcUrl.isNotBlank() || chUrl.isNotBlank()) {
                                lastLivePlayback = LastLivePlayback(sourceUrl = srcUrl, channelUrl = chUrl)
                            }
                        }
                        // 若导出时把完整 TVBox 爬虫列表放在 androidFullState.allVodSources（兜底补充，避免与 customAPIs 重复）
                        val existingUrls = vodList.map { it.url.trim().trimEnd('/').lowercase() }.toMutableSet()
                        (androidObj["vodSources"] as? JsonArray)?.forEachIndexed { idx, el ->
                            val o = el as? JsonObject ?: return@forEachIndexed
                            val src = runCatching {
                                lenientJson.decodeFromJsonElement(SourceConfig.serializer(), o)
                            }.getOrNull() ?: return@forEachIndexed
                            val norm = src.url.trim().trimEnd('/').lowercase()
                            if (norm.isNotEmpty() && existingUrls.add(norm)) {
                                vodList.add(src.copy(key = src.key.ifBlank { "ltv_and_vod_${System.currentTimeMillis()}_$idx" }))
                            }
                        }
                    }
                }

                return ImportedConfigBundle(
                    name = "LibreTV 全量配置备份",
                    sources = vodList,
                    liveSources = liveList,
                    selectedVodKeys = selectedVodKeys,
                    disabledVodKeys = disabledVodKeys,
                    vodSourceOrder = vodSourceOrder,
                    localLiveFiles = localLiveFiles,
                    liveFavorites = liveFavorites,
                    filterAdult = filterAdult,
                    recommendSource = recommendSource,
                    fullServerConfig = fullServerConfig,
                    watchHistory = historyList,
                    vodFavorites = vodFavoritesList,
                    subscriptions = subscriptionsList,
                    vodSkipIntros = vodSkipIntros,
                    vodSkipOutros = vodSkipOutros,
                    vodOrderPrefs = vodOrderPrefs,
                    searchHistory = searchHistory,
                    lastLivePlayback = lastLivePlayback,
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
                if ((typeNum == 0 || typeNum == 1) && rawApi.startsWith("http", true)) {
                    val cleanApi = cleanCmsApiUrl(rawApi, keepFormatParam = (typeNum == 0))
                    vodList.add(
                        SourceConfig(
                            key = "tvbox_vod_${System.currentTimeMillis()}_$idx",
                            name = o.str("name") ?: o.str("key") ?: cleanApi,
                            url = cleanApi,
                            origin = "subscription",
                            type = typeNum,
                        )
                    )
                } else if (typeNum == 3 || rawApi.startsWith("csp_", true)) {
                    val searchable = o["searchable"]?.jsonPrimitive?.intOrNull ?: 1
                    val siteJar = o.str("jar") ?: topSpider
                    val apiPathNoQuery = rawApi.substringBefore('?')
                    val isPySite = apiPathNoQuery.endsWith(".py", true) || rawApi.startsWith("py_", true)
                    val isJsSite = apiPathNoQuery.endsWith(".js", true) || rawApi.contains("DRPY", true)
                    val isUnsupportedUtility =
                        rawApi.contains("Push", true) ||
                        rawApi.contains("Local", true) ||
                        rawApi.contains("Config", true) ||
                        rawApi.contains("MyDrive", true) ||
                        rawApi.contains("Live", true) ||
                        rawApi.contains("DouDou", true)

                    val extEl = o["ext"]
                    val extStr = when (extEl) {
                        null -> null
                        is JsonPrimitive -> extEl.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                        else -> extEl.toString()
                    }

                    val canLoad = when {
                        searchable == 0 || isUnsupportedUtility -> false
                        isPySite -> rawApi.startsWith("http", true) ||
                            (extStr?.startsWith("http", true) == true && extStr.substringBefore('?').endsWith(".py", true))
                        isJsSite -> rawApi.startsWith("http", true) ||
                            rawApi.startsWith("assets://", true) ||
                            (rawApi.contains("DRPY", true) && !extStr.isNullOrBlank())
                        else -> !siteJar.isNullOrBlank() && siteJar.startsWith("http", true) && rawApi.startsWith("csp_", true)
                    }

                    if (!canLoad) {
                        skippedSpiderCount++
                        return@forEachIndexed
                    }
                    val resolvedSpider = if (isPySite || isJsSite) {
                        siteJar?.takeIf { it.startsWith("http", true) }
                    } else {
                        siteJar
                    }
                    val siteHash = "${resolvedSpider.orEmpty()}|$rawApi|${extStr.orEmpty()}".hashCode().toUInt().toString(16)
                    val rawKey = o.str("key")?.trim().orEmpty()
                    val asciiKey = rawKey.replace(Regex("[^a-zA-Z0-9_-]"), "_").trim('_')
                    val siteKey = when {
                        rawKey.isEmpty() -> "sp_$idx"
                        rawKey.all { it.code < 128 } && asciiKey.isNotEmpty() -> asciiKey.take(24)
                        else -> {
                            val keyHash = rawKey.hashCode().toUInt().toString(16)
                            if (asciiKey.isNotEmpty()) "${asciiKey.take(15)}_$keyHash" else "k_$keyHash"
                        }
                    }
                    val schemePrefix = when {
                        isPySite -> "tvbox-py"
                        isJsSite -> "tvbox-js"
                        else -> "tvbox"
                    }
                    vodList.add(
                        SourceConfig(
                            key = "tvbox_sp_${siteKey}_$siteHash",
                            name = o.str("name") ?: o.str("key") ?: rawApi,
                            url = "$schemePrefix://$siteKey/$siteHash",
                            origin = "tvbox",
                            type = 3,
                            spider = resolvedSpider,
                            spiderApi = rawApi,
                            ext = extStr,
                        )
                    )
                }
            }
            (element["lives"] as? JsonArray)?.forEachIndexed { idx, el ->
                val o = el as? JsonObject ?: return@forEachIndexed
                val directUrl = o.str("url")
                val isLocalProxy = directUrl != null && (
                    directUrl.contains("://127.0.0.1", ignoreCase = true) ||
                        directUrl.contains("://localhost", ignoreCase = true)
                    )
                if (directUrl != null && !isLocalProxy && directUrl.startsWith("http", true) &&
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
    private fun cleanCmsApiUrl(rawUrl: String, keepFormatParam: Boolean = false): String {
        val trimmed = rawUrl.trim()
        val qIdx = trimmed.indexOf('?')
        if (qIdx < 0) return trimmed.trimEnd('/')
        val base = trimmed.substring(0, qIdx).trimEnd('/')
        val keptParams = trimmed.substring(qIdx + 1)
            .split('&')
            .filter { part ->
                val key = part.substringBefore('=').lowercase()
                part.isNotBlank() &&
                    key != "ac" &&
                    key != "wd" &&
                    key != "ids" &&
                    key != "pg" &&
                    (keepFormatParam || key != "at")
            }
        return if (keptParams.isEmpty()) base else "$base?${keptParams.joinToString("&")}"
    }

    private val tvboxLinkTagRegex = Regex("""\[a=[^\]]*?/?\]([\s\S]*?)\[/a\]""", RegexOption.IGNORE_CASE)
    private val tvboxOrphanTagRegex = Regex("""\[/?a(?:=[^\]]*)?\]""", RegexOption.IGNORE_CASE)
    private val htmlDecEntityRegex = Regex("""&#(\d+);""")
    private val htmlHexEntityRegex = Regex("""&#x([0-9a-fA-F]+);""")

    private fun cleanDetailText(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        var cleaned = tvboxLinkTagRegex.replace(raw) { it.groupValues[1] }
        cleaned = tvboxOrphanTagRegex.replace(cleaned, "")
        cleaned = cleaned
            .replace(Regex("<[^>]+>"), "")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
        cleaned = htmlDecEntityRegex.replace(cleaned) { m ->
            val cp = m.groupValues[1].toIntOrNull()
            if (cp != null && cp in 32..0x10FFFF) String(Character.toChars(cp)) else m.value
        }
        cleaned = htmlHexEntityRegex.replace(cleaned) { m ->
            val cp = m.groupValues[1].toIntOrNull(16)
            if (cp != null && cp in 32..0x10FFFF) String(Character.toChars(cp)) else m.value
        }
        cleaned = cleaned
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
