package com.libretv.android.data.remote

import com.libretv.android.data.model.EpgProgram
import com.libretv.android.data.model.LiveEpgResponse
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.zip.GZIPInputStream

/**
 * 纯客户端 XMLTV 节目单解析器（自动识别 .gz 压缩流），无需 LibreTV 服务端即可本地显示 EPG。
 */
object XmltvLocalParser {

    private val epgCache = LinkedHashMap<String, Pair<Long, Map<String, List<EpgProgram>>>>()
    private const val CACHE_TTL_MS = 3 * 60 * 60 * 1000L

    fun getCached(epgUrl: String): Map<String, List<EpgProgram>>? {
        val entry = epgCache[epgUrl] ?: return null
        if (System.currentTimeMillis() - entry.first > CACHE_TTL_MS) {
            epgCache.remove(epgUrl)
            return null
        }
        return entry.second
    }

    fun parseAndCache(epgUrl: String, bytes: ByteArray): Map<String, List<EpgProgram>> {
        val isGzip = bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()
        val stream: InputStream = if (isGzip) {
            GZIPInputStream(ByteArrayInputStream(bytes))
        } else {
            ByteArrayInputStream(bytes)
        }
        val map = parseStream(stream)
        if (epgCache.size >= 6) {
            epgCache.keys.firstOrNull()?.let { epgCache.remove(it) }
        }
        epgCache[epgUrl] = System.currentTimeMillis() to map
        return map
    }

    fun queryChannel(map: Map<String, List<EpgProgram>>, channelKey: String): LiveEpgResponse {
        val programs = map[channelKey]
            ?: map.entries.firstOrNull { it.key.equals(channelKey, ignoreCase = true) }?.value
            ?: emptyList()
        val now = System.currentTimeMillis()
        val current = programs.firstOrNull { it.start <= now && now < it.stop }
        val next = programs.firstOrNull { it.start >= (current?.stop ?: now) }
        return LiveEpgResponse(
            channelId = channelKey,
            current = current,
            next = next,
            programs = programs,
        )
    }

    private fun parseStream(input: InputStream): Map<String, List<EpgProgram>> {
        val now = System.currentTimeMillis()
        val windowStart = now - 6 * 3600_000L
        val windowEnd = now + 24 * 3600_000L
        val result = HashMap<String, MutableList<EpgProgram>>()

        val factory = XmlPullParserFactory.newInstance()
        val parser = factory.newPullParser()
        parser.setInput(input, "UTF-8")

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
                    if (curTag == "programme") {
                        curChannel = parser.getAttributeValue(null, "channel")?.trim().orEmpty()
                        curStart = parseXmltvTime(parser.getAttributeValue(null, "start"))
                        curStop = parseXmltvTime(parser.getAttributeValue(null, "stop"))
                        curTitle = ""
                        curDesc = null
                        inProgramme = curChannel.isNotEmpty() && curStop >= windowStart && curStart <= windowEnd
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inProgramme) {
                        val txt = parser.text?.trim().orEmpty()
                        if (txt.isNotEmpty()) {
                            if (curTag == "title" && curTitle.isEmpty()) curTitle = txt
                            else if (curTag == "desc" && curDesc == null) curDesc = txt
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.equals("programme", ignoreCase = true) && inProgramme) {
                        if (curTitle.isNotEmpty()) {
                            val list = result.getOrPut(curChannel) { mutableListOf() }
                            list.add(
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

        result.values.forEach { it.sortBy { p -> p.start } }
        return result
    }

    /** 解析标准 XMLTV 时间格式，如 "20261230180000 +0800" 或 "20261230180000" */
    private fun parseXmltvTime(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val cleaned = raw.trim()
        val match = Regex("""^(\d{14})(?:\s*([+-]\d{4}))?""").find(cleaned) ?: return 0L
        val digits = match.groupValues[1]
        val tz = match.groupValues[2].ifEmpty { "+0800" }
        val fmt = SimpleDateFormat("yyyyMMddHHmmssZ", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return runCatching { fmt.parse("$digits$tz")?.time ?: 0L }.getOrDefault(0L)
    }
}
