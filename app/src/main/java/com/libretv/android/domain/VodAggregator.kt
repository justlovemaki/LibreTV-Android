package com.libretv.android.domain

import com.libretv.android.data.model.SearchResultItem
import com.libretv.android.data.model.VodGroup
import java.util.Locale

/**
 * 点播跨源聚合器（纯函数领域服务）：
 * 将来自多个 Apple CMS 采集站的同名影片合并为单个 `VodGroup`，
 * 避免搜索列表刷屏重复卡片，并支持在详情页一键无缝「换源」。
 */
object VodAggregator {

    private val bracketRegex = Regex("""[\[\(（【].*?[\]\)）】]""")
    private val qualityTagRegex = Regex("""(?i)\b(4k|2k|1080p|720p|hd|bd|tc|ts|hc|cam|uhd|hdr)\b""")
    private val punctRegex = Regex("""[\s·•:：\-_—~～!！?？,，.。/\\|]+""")

    fun normalizeTitle(rawTitle: String): String {
        var s = rawTitle.trim()
        s = bracketRegex.replace(s, "")
        s = qualityTagRegex.replace(s, "")
        s = punctRegex.replace(s, "")
        return s.lowercase(Locale.ROOT).ifBlank { rawTitle.trim().lowercase(Locale.ROOT) }
    }

    /** 将搜索结果按标准化片名分组，保留出现顺序并择优选择主展示条目（优先有清晰海报+年份） */
    fun aggregate(items: List<SearchResultItem>): List<VodGroup> {
        if (items.isEmpty()) return emptyList()
        val buckets = LinkedHashMap<String, MutableList<SearchResultItem>>()
        for (item in items) {
            val key = normalizeTitle(item.name)
            val list = buckets.getOrPut(key) { mutableListOf() }
            if (list.none { it.sourceKey == item.sourceKey && it.vodId == item.vodId }) {
                list.add(item)
            }
        }
        return buckets.entries.map { (key, variants) ->
            val primary = variants.maxByOrNull { scoreItem(it) } ?: variants.first()
            VodGroup(
                groupKey = key,
                primary = primary,
                variants = variants,
            )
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
        if (!item.typeName.isNullOrBlank()) score += 1
        return score
    }
}
