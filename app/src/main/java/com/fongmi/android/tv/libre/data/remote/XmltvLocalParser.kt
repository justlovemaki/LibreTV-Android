package com.fongmi.android.tv.libre.data.remote

import com.fongmi.android.tv.libre.data.model.EpgProgram
import com.fongmi.android.tv.libre.data.model.LiveEpgResponse
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.zip.GZIPInputStream

/**
 * 纯客户端 XMLTV 节目单解析器（自动识别 .gz 压缩流）：
 * - 解析 `<channel><display-name>` 别名并构建标准化倒排索引
 * - 支持中英文/CCTV/卫视模糊匹配（如 `CCTV-1 综合 HD` ↔ `CCTV1`、`湖南卫视超清` ↔ `湖南卫视`）
 */
object XmltvLocalParser {

    data class XmltvIndex(
        val byExactId: Map<String, List<EpgProgram>>,
        val byLowerId: Map<String, List<EpgProgram>>,
        val byNormalizedKey: Map<String, List<EpgProgram>>,
    )

    private val epgCache = LinkedHashMap<String, Pair<Long, XmltvIndex>>()
    private const val CACHE_TTL_MS = 3 * 60 * 60 * 1000L

    private val bracketRegex = Regex("""[\[\(（【].*?[\]\)）】]""")
    private val qualitySuffixRegex = Regex("""(?i)(uhd|fhd|hd|sd|4k|8k|1080p|720p|50fps|60fps|hdr|hevc|h265|超清|高清|标清|蓝光|流畅|测试|备用|频道)$""")
    private val cctvRegex = Regex("""(?i)(?:cctv|中央)[\s\-_]*(\d{1,2}\+?|[一二三四五六七八九十]+)""")
    private val nonWordRegex = Regex("""[\s\-_·•./|]+""")

    @Synchronized
    fun getCached(epgUrl: String): XmltvIndex? {
        val entry = epgCache[epgUrl] ?: return null
        if (System.currentTimeMillis() - entry.first > CACHE_TTL_MS) {
            epgCache.remove(epgUrl)
            return null
        }
        return entry.second
    }

    fun parseAndCache(epgUrl: String, bytes: ByteArray): XmltvIndex {
        val isGzip = bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()
        val stream: InputStream = if (isGzip) {
            GZIPInputStream(ByteArrayInputStream(bytes))
        } else {
            ByteArrayInputStream(bytes)
        }
        val index = parseStream(stream)
        synchronized(this) {
            if (epgCache.size >= 6) {
                epgCache.keys.firstOrNull()?.let { epgCache.remove(it) }
            }
            epgCache[epgUrl] = System.currentTimeMillis() to index
        }
        return index
    }

    fun queryChannel(
        index: XmltvIndex,
        primaryKey: String,
        aliases: List<String> = emptyList(),
    ): LiveEpgResponse {
        val candidates = (listOf(primaryKey) + aliases)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

        val programs = resolvePrograms(index, candidates)
        val now = System.currentTimeMillis()
        val current = programs.firstOrNull { it.start <= now && now < it.stop }
        val next = programs.firstOrNull { it.start >= (current?.stop ?: now) }
        return LiveEpgResponse(
            channelId = primaryKey,
            current = current,
            next = next,
            programs = programs,
        )
    }

    private fun resolvePrograms(index: XmltvIndex, candidates: List<String>): List<EpgProgram> {
        // 1. 精确 ID 匹配
        for (c in candidates) {
            index.byExactId[c]?.let { return it }
        }
        // 2. 忽略大小写匹配
        for (c in candidates) {
            index.byLowerId[c.lowercase(Locale.ROOT)]?.let { return it }
        }
        // 3. 标准化名称匹配（含 CCTV / 卫视 / 清晰度后缀剥离与 display-name 别名）
        val normalizedCandidates = candidates.mapNotNull { normalizeChannelKey(it).takeIf { k -> k.isNotEmpty() } }.distinct()
        for (norm in normalizedCandidates) {
            index.byNormalizedKey[norm]?.let { return it }
        }
        // 4. 保守前缀匹配（针对带副标题的频道，如 "cctv1综合" ↔ "cctv1"）
        for (norm in normalizedCandidates) {
            if (norm.length < 3) continue
            val hit = index.byNormalizedKey.entries.firstOrNull { (k, _) ->
                (k.startsWith(norm) && !k.drop(norm.length).firstOrNull().let { ch -> ch != null && ch.isDigit() }) ||
                    (norm.startsWith(k) && k.length >= 3 && !norm.drop(k.length).firstOrNull().let { ch -> ch != null && ch.isDigit() })
            }?.value
            if (hit != null) return hit
        }
        return emptyList()
    }

    internal fun normalizeChannelKey(raw: String): String {
        var s = raw.trim()
        if (s.isEmpty()) return ""
        s = bracketRegex.replace(s, "").trim()

        // 优先识别 CCTV / 中央台编号（如 "CCTV-5+ 体育赛事" → "cctv5plus"，"中央一台" → "cctv1"）
        val cctvMatch = cctvRegex.find(s)
        if (cctvMatch != null) {
            val token = cctvMatch.groupValues[1]
            val num = chineseNumToArabic(token).replace("+", "plus")
            if (num.isNotEmpty()) return "cctv$num"
        }

        // 反复剥离末尾清晰度/画质词
        var prev: String
        do {
            prev = s
            s = qualitySuffixRegex.replace(s.trim(), "").trim()
        } while (s != prev && s.isNotEmpty())

        s = nonWordRegex.replace(s, "").lowercase(Locale.ROOT)
        // 统一「XX卫视台」→「XX卫视」
        if (s.endsWith("卫视台")) s = s.removeSuffix("台")
        return s
    }

    private fun chineseNumToArabic(token: String): String {
        if (token.firstOrNull()?.isDigit() == true) return token
        val map = mapOf(
            "一" to "1", "二" to "2", "三" to "3", "四" to "4", "五" to "5",
            "六" to "6", "七" to "7", "八" to "8", "九" to "9", "十" to "10",
            "十一" to "11", "十二" to "12", "十三" to "13", "十四" to "14",
            "十五" to "15", "十六" to "16", "十七" to "17",
        )
        return map[token] ?: token
    }

    private fun parseStream(input: InputStream): XmltvIndex {
        val now = System.currentTimeMillis()
        val windowStart = now - 6 * 3600_000L
        val windowEnd = now + 24 * 3600_000L
        val result = HashMap<String, MutableList<EpgProgram>>()
        val channelAliases = HashMap<String, MutableList<String>>()

        val factory = XmlPullParserFactory.newInstance()
        val parser = factory.newPullParser()
        parser.setInput(input, "UTF-8")

        var inChannel = false
        var channelDefId = ""
        var inProgramme = false
        var curChannel = ""
        var curStart = 0L
        var curStop = 0L
        var curTitle = ""
        var curDesc: String? = null
        var curTag = ""

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    curTag = parser.name.lowercase(Locale.ROOT)
                    when (curTag) {
                        "channel" -> {
                            channelDefId = parser.getAttributeValue(null, "id")?.trim().orEmpty()
                            inChannel = channelDefId.isNotEmpty()
                        }
                        "programme" -> {
                            curChannel = parser.getAttributeValue(null, "channel")?.trim().orEmpty()
                            curStart = parseXmltvTime(parser.getAttributeValue(null, "start"))
                            curStop = parseXmltvTime(parser.getAttributeValue(null, "stop"))
                            curTitle = ""
                            curDesc = null
                            inProgramme = curChannel.isNotEmpty() && curStop >= windowStart && curStart <= windowEnd
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    val txt = parser.text?.trim().orEmpty()
                    if (txt.isNotEmpty()) {
                        if (inChannel && curTag == "display-name") {
                            channelAliases.getOrPut(channelDefId) { mutableListOf() }.add(txt)
                        } else if (inProgramme) {
                            if (curTag == "title" && curTitle.isEmpty()) curTitle = txt
                            else if (curTag == "desc" && curDesc == null) curDesc = txt
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val endName = parser.name.lowercase(Locale.ROOT)
                    if (endName == "channel") {
                        inChannel = false
                        channelDefId = ""
                    } else if (endName == "programme" && inProgramme) {
                        if (curTitle.isNotEmpty()) {
                            result.getOrPut(curChannel) { mutableListOf() }.add(
                                EpgProgram(
                                    channelId = curChannel,
                                    start = curStart,
                                    stop = curStop,
                                    title = curTitle,
                                    desc = curDesc,
                                )
                            )
                        }
                        inProgramme = false
                    }
                    curTag = ""
                }
            }
            eventType = parser.next()
        }

        val sortedExact = HashMap<String, List<EpgProgram>>(result.size)
        val byLower = HashMap<String, List<EpgProgram>>(result.size * 2)
        val byNormalized = HashMap<String, List<EpgProgram>>(result.size * 2)

        result.forEach { (chId, list) ->
            list.sortBy { it.start }
            sortedExact[chId] = list
            val lowerId = chId.lowercase(Locale.ROOT)
            if (!byLower.containsKey(lowerId)) byLower[lowerId] = list
            normalizeChannelKey(chId).takeIf { it.isNotEmpty() }?.let { k ->
                if (!byNormalized.containsKey(k)) byNormalized[k] = list
            }
            channelAliases[chId]?.forEach { alias ->
                val lowerAlias = alias.lowercase(Locale.ROOT)
                if (!byLower.containsKey(lowerAlias)) byLower[lowerAlias] = list
                normalizeChannelKey(alias).takeIf { it.isNotEmpty() }?.let { k ->
                    if (!byNormalized.containsKey(k)) byNormalized[k] = list
                }
            }
        }
        return XmltvIndex(
            byExactId = sortedExact,
            byLowerId = byLower,
            byNormalizedKey = byNormalized,
        )
    }

    private fun parseXmltvTime(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val cleaned = raw.trim()
        val formats = listOf("yyyyMMddHHmmss Z", "yyyyMMddHHmmss", "yyyyMMddHHmm Z")
        for (pattern in formats) {
            val sdf = SimpleDateFormat(pattern, Locale.US)
            if (!pattern.contains('Z')) sdf.timeZone = TimeZone.getDefault()
            runCatching { sdf.parse(cleaned)?.time }.getOrNull()?.let { return it }
        }
        return 0L
    }
}
