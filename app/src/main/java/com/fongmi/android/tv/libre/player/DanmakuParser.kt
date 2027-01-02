package com.fongmi.android.tv.libre.player

import android.util.Log
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

@Immutable
data class DanmakuItem(
    val timeMs: Long,
    val text: String,
    val mode: Int = 1, // 1..3: 滚动弹幕, 5: 顶部固定, 4: 底部固定
    val color: Int = 0xFFFFFF,
)

/**
 * 轻量级弹幕拉取与解析器：
 * - 兼容标准 B 站 / 弹弹play / TVBox XML 格式：`<d p="秒,模式,字号,颜色,...">文本</d>`；
 * - 兼容部分站点返回的 JSON 弹幕数组格式；
 * - 单集上限 20,000 条并按时间升序排列，低内存稳定适配老电视盒子。
 */
object DanmakuParser {
    private const val TAG = "LibreTV-Danmaku"
    private const val MAX_ITEMS = 20_000

    private val xmlItemRegex = Regex("""<d\s+[^>]*p\s*=\s*["']([^"']+)["'][^>]*>(.*?)</d>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val lenientJson = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun loadFromUrl(
        url: String,
        baseClient: OkHttpClient,
        debugLogFile: java.io.File? = null,
    ): List<DanmakuItem> = withContext(Dispatchers.IO) {
        val cleanUrl = url.trim()
        if (!cleanUrl.startsWith("http://", true) && !cleanUrl.startsWith("https://", true)) {
            runCatching { debugLogFile?.writeText("invalid url: $cleanUrl\n") }
            return@withContext emptyList()
        }
        val client = baseClient.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        val traceSb = StringBuilder()
        traceSb.append("url=").append(cleanUrl).append('\n')

        suspend fun fetchOnce(ua: String, attempt: Int): List<DanmakuItem> {
            val req = Request.Builder()
                .url(cleanUrl)
                .header("User-Agent", ua)
                .get()
                .build()
            val raw = runCatching {
                client.newCall(req).execute().use { res ->
                    val ct = res.header("Content-Type").orEmpty()
                    val ce = res.header("Content-Encoding").orEmpty()
                    val rawBytes = res.body?.bytes() ?: ByteArray(0)
                    val decodedBytes = if (rawBytes.size >= 2 && rawBytes[0] == 0x1F.toByte() && rawBytes[1] == 0x8B.toByte()) {
                        runCatching { java.util.zip.GZIPInputStream(rawBytes.inputStream()).use { it.readBytes() } }
                            .getOrDefault(rawBytes)
                    } else {
                        rawBytes
                    }
                    val body = decodedBytes.toString(Charsets.UTF_8)
                    val line = "attempt=$attempt code=${res.code} final=${res.request.url} ct=$ct ce=$ce bytes=${rawBytes.size} len=${body.length} sample=${body.take(260).replace('\n', ' ')}"
                    traceSb.append(line).append('\n')
                    Log.i(TAG, line)
                    if (!res.isSuccessful) "" else body
                }
            }.getOrElse { err ->
                val line = "attempt=$attempt failed: ${err.javaClass.simpleName}: ${err.message}"
                traceSb.append(line).append('\n')
                Log.w(TAG, line)
                ""
            }
            if (raw.isBlank()) return emptyList()
            val parsed = parseContent(raw)
            traceSb.append("attempt=$attempt parsed=${parsed.size}\n")
            Log.i(TAG, "attempt=$attempt parsed=${parsed.size} items")
            return parsed
        }

        val first = fetchOnce("okhttp/3.15", 1)
        if (first.isNotEmpty()) {
            runCatching { debugLogFile?.writeText(traceSb.toString()) }
            return@withContext first
        }
        // 部分 TVBox 弹幕爬虫在首请求时才异步拉取爱优腾芒 B 站弹幕，延迟 2.5 秒重试一次
        kotlinx.coroutines.delay(2_500L)
        val second = fetchOnce("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0.0.0 Mobile Safari/537.36", 2)
        runCatching { debugLogFile?.writeText(traceSb.toString()) }
        second
    }

    fun parseContent(raw: String): List<DanmakuItem> {
        val trimmed = raw.trimStart('\uFEFF').trim()
        if (trimmed.isEmpty()) return emptyList()
        return if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            parseJson(trimmed)
        } else {
            parseXml(trimmed)
        }
    }

    private fun parseXml(xml: String): List<DanmakuItem> {
        val list = ArrayList<DanmakuItem>(512)
        for (match in xmlItemRegex.findAll(xml)) {
            if (list.size >= MAX_ITEMS) break
            val pAttr = match.groupValues[1]
            val rawText = match.groupValues[2].trim()
            if (rawText.isEmpty()) continue
            val parts = pAttr.split(',')
            val timeSec = parts.getOrNull(0)?.trim()?.toDoubleOrNull() ?: continue
            if (timeSec < 0.0) continue
            val mode = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 1
            val color = (parts.getOrNull(3)?.trim()?.toLongOrNull() ?: 0xFFFFFFL).toInt() and 0xFFFFFF
            val unwrapped = rawText.removePrefix("<![CDATA[").removeSuffix("]]>")
            val text = unescapeXml(unwrapped).replace('\n', ' ').trim()
            if (text.isEmpty() || text.length > 80) continue
            list.add(
                DanmakuItem(
                    timeMs = (timeSec * 1000.0).toLong(),
                    text = text,
                    mode = mode,
                    color = if (color == 0) 0xFFFFFF else color,
                )
            )
        }
        list.sortBy { it.timeMs }
        return list
    }

    private fun parseJson(jsonText: String): List<DanmakuItem> {
        val root = runCatching { lenientJson.parseToJsonElement(jsonText) }.getOrNull() ?: return emptyList()
        val arr: JsonArray = when (root) {
            is JsonArray -> root
            is JsonObject -> (root["danmuku"] as? JsonArray)
                ?: (root["danmaku"] as? JsonArray)
                ?: (root["data"] as? JsonArray)
                ?: (root["comments"] as? JsonArray)
                ?: return emptyList()
            else -> return emptyList()
        }
        val list = ArrayList<DanmakuItem>(minOf(arr.size, MAX_ITEMS))
        for (el in arr) {
            if (list.size >= MAX_ITEMS) break
            when (el) {
                is JsonArray -> {
                    // 常见格式: [timeSec, mode/pos, colorHexOrInt, author, text]
                    val timeSec = (el.getOrNull(0) as? JsonPrimitive)?.doubleOrNull ?: continue
                    val text = (el.lastOrNull() as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                    if (text.isEmpty() || text.length > 80) continue
                    val modeRaw = (el.getOrNull(1) as? JsonPrimitive)?.contentOrNull?.lowercase().orEmpty()
                    val mode = when {
                        modeRaw == "top" || modeRaw == "5" -> 5
                        modeRaw == "bottom" || modeRaw == "4" -> 4
                        else -> 1
                    }
                    val colorStr = (el.getOrNull(2) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                    val color = parseColor(colorStr)
                    list.add(DanmakuItem((timeSec * 1000.0).toLong(), text, mode, color))
                }
                is JsonObject -> {
                    val pAttr = (el["p"] as? JsonPrimitive)?.contentOrNull
                    val text = ((el["m"] ?: el["text"] ?: el["content"]) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                    if (text.isEmpty() || text.length > 80) continue
                    if (pAttr != null) {
                        val parts = pAttr.split(',')
                        val timeSec = parts.getOrNull(0)?.toDoubleOrNull() ?: continue
                        val mode = parts.getOrNull(1)?.toIntOrNull() ?: 1
                        val color = parseColor(parts.getOrNull(2).orEmpty())
                        list.add(DanmakuItem((timeSec * 1000.0).toLong(), text, mode, color))
                    } else {
                        val timeSec = ((el["time"] ?: el["t"]) as? JsonPrimitive)?.doubleOrNull ?: continue
                        val color = parseColor(((el["color"] ?: el["c"]) as? JsonPrimitive)?.contentOrNull.orEmpty())
                        list.add(DanmakuItem((timeSec * 1000.0).toLong(), text, 1, color))
                    }
                }
                else -> Unit
            }
        }
        list.sortBy { it.timeMs }
        return list
    }

    private fun parseColor(raw: String): Int {
        val s = raw.trim().removePrefix("#")
        if (s.isEmpty()) return 0xFFFFFF
        val hex = if (s.startsWith("0x", true)) s.substring(2).toLongOrNull(16) else null
        val parsed = hex ?: s.toLongOrNull(10) ?: s.toLongOrNull(16) ?: 0xFFFFFFL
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
}
