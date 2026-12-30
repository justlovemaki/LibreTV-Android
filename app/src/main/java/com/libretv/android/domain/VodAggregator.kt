package com.libretv.android.domain

import com.libretv.android.data.model.SearchResultItem
import com.libretv.android.data.model.VodGroup
import java.util.Locale

/**
 * 点播搜索相关性过滤与跨源聚合领域服务（与 LibreTV 服务端 cms-parser.ts 对齐）：
 * 1. 过滤部分苹果 CMS 源无结果时强行返回最新目录（20 条无关片单）的脏数据；
 * 2. 支持去标点/大小写、多词命中与季数别名（「庆余年2」↔「庆余年 第二季」）；
 * 3. 将多源同名影片折叠为单个 [VodGroup]，并按匹配度（完全匹配 → 前缀匹配 → 包含 → 源数量）排序。
 */
object VodAggregator {

    private val bracketRegex = Regex("""[\[\(（【].*?[\]\)）】]""")
    private val qualityTagRegex = Regex("""(?i)\b(4k|2k|1080p|720p|hd|bd|tc|ts|hc|cam|uhd|hdr)\b""")
    private val punctRegex = Regex("""[\s\p{P}\p{S}]+""")

    private val explicitSeasonAllowAnnot = Regex("""^(.*?)\s*第\s*([1-9]\d?|[一二两三四五六七八九十]{1,3})\s*季.*$""")
    private val explicitSeasonStrict = Regex("""^(.*?)\s*第\s*([1-9]\d?|[一二两三四五六七八九十]{1,3})\s*季$""")
    private val bareSeasonWithSpace = Regex("""^(.*?)\s+([1-9]\d?)$""")
    private val bareSeasonNoSpace = Regex("""^(.*?)\s*([1-9]\d?)$""")

    private data class SeasonInfo(val base: String, val season: Int, val explicit: Boolean)
    private data class PreparedQuery(
        val normalized: String,
        val season: SeasonInfo?,
        val tokens: List<String>,
    )

    /** 严格标题归一化（去括号、画质标签、所有空白与标点，转小写） */
    fun normalizeTitle(rawTitle: String): String {
        var s = rawTitle.trim()
        s = bracketRegex.replace(s, "")
        s = qualityTagRegex.replace(s, "")
        s = punctRegex.replace(s, "")
        return s.lowercase(Locale.ROOT).ifBlank { normalizeRaw(rawTitle) }
    }

    /** 基础归一化（仅去空白与标点转小写，用于相关性关键词匹配） */
    private fun normalizeRaw(s: String): String {
        return punctRegex.replace(s.trim(), "").lowercase(Locale.ROOT)
    }

    private fun parseSeasonSuffix(
        title: String,
        allowAnnotations: Boolean = false,
        bareNeedsSpace: Boolean = true,
    ): SeasonInfo? {
        val trimmed = title.trim()
        val expMatch = (if (allowAnnotations) explicitSeasonAllowAnnot else explicitSeasonStrict).matchEntire(trimmed)
        val bareMatch = if (expMatch == null) {
            (if (bareNeedsSpace) bareSeasonWithSpace else bareSeasonNoSpace).matchEntire(trimmed)
        } else null
        val match = expMatch ?: bareMatch ?: return null
        val base = match.groupValues[1]
        if (normalizeRaw(base).isEmpty()) return null
        val rawNum = match.groupValues[2]
        val season = parseChineseOrArabicInt(rawNum) ?: return null
        return SeasonInfo(base = base, season = season, explicit = expMatch != null)
    }

    private fun parseChineseOrArabicInt(raw: String): Int? {
        raw.toIntOrNull()?.let { return it }
        val digits = "零一二三四五六七八九"
        val ch = raw.replace('两', '二')
        if (ch.length == 1) {
            val idx = digits.indexOf(ch[0])
            return if (idx > 0) idx else null
        }
        if (ch.contains('十')) {
            val parts = ch.split('十', limit = 2)
            val tens = if (parts[0].isEmpty()) 1 else digits.indexOf(parts[0][0])
            val units = if (parts[1].isEmpty()) 0 else digits.indexOf(parts[1][0])
            if (tens > 0 && units >= 0) return tens * 10 + units
        }
        return null
    }

    private fun includesKeyword(title: String, keyword: String): Boolean {
        if (title.isEmpty() || keyword.isEmpty()) return false
        val kwStartsDigit = keyword.first().isDigit()
        val kwEndsDigit = keyword.last().isDigit()
        var idx = title.indexOf(keyword)
        while (idx >= 0) {
            val beforeDigit = idx > 0 && title[idx - 1].isDigit()
            val afterPos = idx + keyword.length
            val afterDigit = afterPos < title.length && title[afterPos].isDigit()
            if ((!kwStartsDigit || !beforeDigit) && (!kwEndsDigit || !afterDigit)) {
                return true
            }
            idx = title.indexOf(keyword, idx + 1)
        }
        return false
    }

    private fun prepareQuery(wd: String): PreparedQuery? {
        val norm = normalizeRaw(wd)
        if (norm.isEmpty()) return null
        val tokens = wd.trim().split(Regex("\\s+")).map { normalizeRaw(it) }.filter { it.isNotEmpty() }
        return PreparedQuery(
            normalized = norm,
            season = parseSeasonSuffix(wd, allowAnnotations = false, bareNeedsSpace = false),
            tokens = tokens,
        )
    }

    private fun matchesPrepared(nName: String, query: PreparedQuery): Boolean {
        if (includesKeyword(nName, query.normalized)) return true
        return query.tokens.size > 1 && query.tokens.all { token -> includesKeyword(nName, token) }
    }

    private fun isRelevantPrepared(name: String, query: PreparedQuery): Boolean {
        val nName = normalizeRaw(name)
        if (nName.isEmpty()) return false
        val titleSeason = parseSeasonSuffix(name, allowAnnotations = true, bareNeedsSpace = true)
        if (query.season != null && titleSeason != null) {
            if (query.season.season != titleSeason.season) return false
            if (query.season.explicit || titleSeason.explicit) {
                val baseQuery = prepareQuery(query.season.base)
                if (baseQuery != null) return matchesPrepared(normalizeRaw(titleSeason.base), baseQuery)
            }
        }
        return matchesPrepared(nName, query)
    }

    /** 过滤与关键词不相关的脏结果（苹果 CMS 无结果时返回最新目录的常见坑） */
    fun filterRelevant(items: List<SearchResultItem>, keyword: String): List<SearchResultItem> {
        val query = prepareQuery(keyword) ?: return items
        return items.filter { isRelevantPrepared(it.name, query) }
    }

    /** 将搜索结果按标准化片名分组，并按关键词相关度 + 源数量排序 */
    fun aggregate(items: List<SearchResultItem>, keyword: String = ""): List<VodGroup> {
        if (items.isEmpty()) return emptyList()
        val buckets = LinkedHashMap<String, MutableList<SearchResultItem>>()
        for (item in items) {
            val key = normalizeTitle(item.name)
            val list = buckets.getOrPut(key) { mutableListOf() }
            if (list.none { it.sourceKey == item.sourceKey && it.vodId == item.vodId }) {
                list.add(item)
            }
        }
        val groups = buckets.entries.map { (key, variants) ->
            val primary = variants.maxByOrNull { scoreItem(it) } ?: variants.first()
            VodGroup(
                groupKey = key,
                primary = primary,
                variants = variants,
            )
        }
        val normKw = normalizeTitle(keyword)
        if (normKw.isEmpty()) return groups
        return groups.sortedWith(
            compareBy<VodGroup>(
                { relevanceRank(it.groupKey, it.primary.name, normKw) },
                { -it.sourceCount },
            )
        )
    }

    private fun relevanceRank(groupKey: String, rawName: String, normKw: String): Int {
        val rawNorm = normalizeRaw(rawName)
        return when {
            rawNorm == normKw || groupKey == normKw -> 0 // 完全精准匹配
            rawNorm.startsWith(normKw) || groupKey.startsWith(normKw) -> 1 // 前缀匹配
            else -> 2 // 子串匹配
        }
    }

    /** 为指定影片找到全部同名不同源候选列表（供详情页换源使用） */
    fun findAlternatives(
        target: SearchResultItem,
        allResults: List<SearchResultItem>,
    ): List<SearchResultItem> {
        val norm = normalizeTitle(target.name)
        val matched = allResults.filter { normalizeTitle(it.name) == norm }
        val list = if (matched.any { it.sourceKey == target.sourceKey && it.vodId == target.vodId }) {
            matched
        } else {
            listOf(target) + matched
        }
        return list.distinctBy { "${it.sourceKey}_${it.vodId}" }
    }

    private fun scoreItem(item: SearchResultItem): Int {
        var score = 0
        if (!item.pic.isNullOrBlank()) score += 4
        if (!item.remarks.isNullOrBlank()) score += 2
        if (!item.year.isNullOrBlank()) score += 1
        if (!item.name.contains("解说")) score += 3
        return score
    }
}
