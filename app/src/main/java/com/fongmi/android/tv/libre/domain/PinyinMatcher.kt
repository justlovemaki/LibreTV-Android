package com.fongmi.android.tv.libre.domain

import java.nio.charset.Charset
import java.util.Locale

/**
 * 零依赖轻量级中文拼音首字母提取器（基于 GB2312 一级汉字区位边界，API 21~35 离线 0ms 即时匹配）：
 * 用于本地秒级匹配首页热榜、观看历史与搜索历史中的片名（如输入 "qyn" 即刻命中 "庆余年"）。
 */
object PinyinMatcher {

    private val gbCharset: Charset? = runCatching { Charset.forName("GBK") }.getOrNull()

    private val secPosBoundaries = intArrayOf(
        1601, 1637, 1833, 2078, 2274, 2302, 2433, 2594, 2787,
        3106, 3212, 3472, 3635, 3722, 3730, 3858, 4027, 4086,
        4390, 4558, 4684, 4925, 5249, 5590,
    )

    private val firstLetters = charArrayOf(
        'a', 'b', 'c', 'd', 'e', 'f', 'g', 'h', 'j',
        'k', 'l', 'm', 'n', 'o', 'p', 'q', 'r', 's',
        't', 'w', 'x', 'y', 'z',
    )

    fun toInitials(text: String): String {
        if (text.isBlank()) return ""
        val sb = StringBuilder(text.length)
        for (ch in text) {
            when {
                ch in 'a'..'z' || ch in '0'..'9' -> sb.append(ch)
                ch in 'A'..'Z' -> sb.append(ch.lowercaseChar())
                ch.code >= 0x4E00 && ch.code <= 0x9FA5 -> {
                    val letter = chineseCharInitial(ch)
                    if (letter != null) sb.append(letter)
                }
            }
        }
        return sb.toString()
    }

    fun matches(title: String, query: String): Boolean {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return false
        if (title.lowercase(Locale.ROOT).contains(q)) return true
        if (q.all { it in 'a'..'z' || it in '0'..'9' }) {
            val initials = toInitials(title)
            if (initials.contains(q)) return true
        }
        return false
    }

    private fun chineseCharInitial(ch: Char): Char? {
        val cs = gbCharset ?: return null
        val bytes = ch.toString().toByteArray(cs)
        if (bytes.size < 2) return null
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        if (b0 < 161 || b1 < 161) return null
        val code = (b0 - 160) * 100 + (b1 - 160)
        if (code < 1601 || code >= 5590) return null
        for (i in 0 until firstLetters.size) {
            if (code >= secPosBoundaries[i] && code < secPosBoundaries[i + 1]) {
                return firstLetters[i]
            }
        }
        return null
    }
}
