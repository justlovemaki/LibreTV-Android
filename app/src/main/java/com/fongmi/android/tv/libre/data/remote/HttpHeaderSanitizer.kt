package com.fongmi.android.tv.libre.data.remote

import okhttp3.Request

/**
 * OkHttp 请求头安全清洗工具：
 * - OkHttp `Headers.checkName` / `checkValue` 严格禁止非 ASCII 字符（如含中文路径的 Referer）和控制字符，
 *   一旦在 OkHttp 拦截器线程直接传入会抛出 `IllegalArgumentException` 导致进程闪退。
 * - 此工具将非 ASCII 字符按 UTF-8 百分号编码（如中文路径 Referer 保持 RFC 兼容可用），剔除控制字符并做兜底捕获。
 */
object HttpHeaderSanitizer {

    fun sanitizeName(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val sb = StringBuilder(trimmed.length)
        for (ch in trimmed) {
            val code = ch.code
            if (code in 0x21..0x7E && ch != ':') {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun sanitizeValue(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        var needsEncode = false
        for (ch in trimmed) {
            val code = ch.code
            if ((code < 0x20 && ch != '\t') || code >= 0x7F) {
                needsEncode = true
                break
            }
        }
        if (!needsEncode) return trimmed

        val sb = StringBuilder(trimmed.length + 16)
        var i = 0
        while (i < trimmed.length) {
            val cp = Character.codePointAt(trimmed, i)
            val charCount = Character.charCount(cp)
            when {
                cp == '\t'.code || cp in 0x20..0x7E -> sb.append(cp.toChar())
                cp < 0x20 || cp == 0x7F -> { /* drop CR/LF/control chars */ }
                else -> {
                    val bytes = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8)
                    for (b in bytes) {
                        val v = b.toInt() and 0xFF
                        sb.append('%')
                        sb.append(HEX_CHARS[v ushr 4])
                        sb.append(HEX_CHARS[v and 0x0F])
                    }
                }
            }
            i += charCount
        }
        return sb.toString().trim()
    }

    fun sanitizeHeaders(raw: Map<String, String>): Map<String, String> {
        if (raw.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>(raw.size)
        raw.forEach { (k, v) ->
            val cleanK = sanitizeName(k)
            val cleanV = sanitizeValue(v)
            if (cleanK.isNotEmpty() && cleanV.isNotEmpty()) {
                out[cleanK] = cleanV
            }
        }
        return out
    }

    private val HEX_CHARS = charArrayOf(
        '0', '1', '2', '3', '4', '5', '6', '7',
        '8', '9', 'A', 'B', 'C', 'D', 'E', 'F',
    )
}

fun Request.Builder.safeHeader(name: String, value: String): Request.Builder {
    val cleanName = HttpHeaderSanitizer.sanitizeName(name)
    val cleanValue = HttpHeaderSanitizer.sanitizeValue(value)
    if (cleanName.isNotEmpty() && cleanValue.isNotEmpty()) {
        runCatching { header(cleanName, cleanValue) }
    }
    return this
}
