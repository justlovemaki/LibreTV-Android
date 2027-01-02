package com.fongmi.android.tv.libre.domain

import com.fongmi.android.tv.libre.data.model.SearchResultItem
import com.fongmi.android.tv.libre.data.model.VodFavoriteItem
import com.fongmi.android.tv.libre.data.model.VodOrderPreference
import com.fongmi.android.tv.libre.data.model.WatchHistoryItem
import kotlin.math.abs

/**
 * 影片级偏好与身份解析器：
 * - 选集正/倒序与连播方向：按精确 `(sourceKey::vodId)` 独立持久化（A 源正序、B 源倒序互不干扰）；
 * - 跳过片头 / 跳过片尾：优先匹配 `(sourceKey::vodId)` 与已校验同片变体（同片换源自动复用），
 *   彻底隔离同名不同片，并向后兼容旧版按标准化片名存储的记录；
 * - 追剧收藏与观看历史：按 `(sourceKey::vodId)` 与同片校验精确匹配，支持同时收藏同名不同片。
 */
object VodPreferenceResolver {

    private val YEAR_REGEX = Regex("""(19\d{2}|20\d{2})""")

    fun vodKey(sourceKey: String, vodId: String): String = "${sourceKey}::${vodId}"

    fun resolveOrderPref(
        map: Map<String, VodOrderPreference>,
        sourceKey: String?,
        vodId: String?,
    ): VodOrderPreference {
        if (sourceKey.isNullOrBlank() || vodId.isNullOrBlank()) return VodOrderPreference()
        return map[vodKey(sourceKey, vodId)] ?: VodOrderPreference()
    }

    fun updateOrderMap(
        current: Map<String, VodOrderPreference>,
        sourceKey: String,
        vodId: String,
        pref: VodOrderPreference,
    ): LinkedHashMap<String, VodOrderPreference> {
        val key = vodKey(sourceKey, vodId)
        val next = LinkedHashMap(current)
        next.remove(key)
        if (pref.episodeDescending || pref.playOrderReverse) {
            next[key] = pref
        }
        return next
    }

    fun resolveSkipSec(
        map: Map<String, Int>,
        sourceKey: String?,
        vodId: String?,
        variants: List<SearchResultItem> = emptyList(),
        title: String? = null,
    ): Int {
        if (!sourceKey.isNullOrBlank() && !vodId.isNullOrBlank()) {
            val exact = vodKey(sourceKey, vodId)
            if (map.containsKey(exact)) return (map[exact] ?: 0).coerceAtLeast(0)
        }
        for (v in variants) {
            val vKey = vodKey(v.sourceKey, v.vodId)
            if (map.containsKey(vKey)) return (map[vKey] ?: 0).coerceAtLeast(0)
        }
        if (!title.isNullOrBlank()) {
            val legacyKey = VodAggregator.normalizeTitle(title)
            if (legacyKey.isNotBlank() && map.containsKey(legacyKey)) {
                return (map[legacyKey] ?: 0).coerceAtLeast(0)
            }
        }
        return 0
    }

    fun updateSkipMap(
        current: Map<String, Int>,
        sourceKey: String,
        vodId: String,
        variants: List<SearchResultItem> = emptyList(),
        title: String? = null,
        sec: Int,
    ): LinkedHashMap<String, Int> {
        val safe = sec.coerceIn(0, 300)
        val exact = vodKey(sourceKey, vodId)
        val legacyKey = title?.takeIf { it.isNotBlank() }?.let { VodAggregator.normalizeTitle(it) }.orEmpty()
        val hasLegacyFallback = legacyKey.isNotBlank() && current.containsKey(legacyKey)
        val next = LinkedHashMap(current)

        // 同步更新已校验同片变体中已经保存过的旧键，避免换源后又读回旧秒数
        for (v in variants) {
            val vKey = vodKey(v.sourceKey, v.vodId)
            if (vKey != exact && next.containsKey(vKey)) {
                next.remove(vKey)
                if (safe > 0 || hasLegacyFallback) {
                    next[vKey] = safe
                }
            }
        }

        next.remove(exact)
        if (safe > 0 || hasLegacyFallback) {
            // 当存在旧版片名兜底键时，显式写入 0 以覆盖兜底而不影响同名另一部片
            next[exact] = safe
        }
        return next
    }

    fun matchesSameWorkFavorite(
        fav: VodFavoriteItem,
        sourceKey: String,
        vodId: String,
        variants: List<SearchResultItem> = emptyList(),
    ): Boolean {
        if (fav.sourceKey == sourceKey && fav.vodId == vodId) return true
        if (variants.isNotEmpty()) {
            if (variants.any { it.sourceKey == fav.sourceKey && it.vodId == fav.vodId }) return true
        }
        return false
    }

    fun matchHistoryForFavorite(
        fav: VodFavoriteItem,
        history: List<WatchHistoryItem>,
        allowCrossSourceTitleFallback: Boolean = true,
    ): WatchHistoryItem? {
        history.firstOrNull { it.sourceKey == fav.sourceKey && it.vodId == fav.vodId }?.let { return it }
        if (!allowCrossSourceTitleFallback) return null
        val norm = VodAggregator.normalizeTitle(fav.title)
        if (norm.isBlank()) return null
        val favYear = fav.year?.let { YEAR_REGEX.find(it)?.value?.toIntOrNull() }
        val favEpCount = fav.knownEpisodeCount
        return history.firstOrNull { h ->
            if (h.sourceKey == fav.sourceKey) return@firstOrNull false
            if (VodAggregator.normalizeTitle(h.title) != norm) return@firstOrNull false
            val hYear = h.year?.let { YEAR_REGEX.find(it)?.value?.toIntOrNull() }
            if (favYear != null && hYear != null && abs(favYear - hYear) > 1) return@firstOrNull false
            if (favEpCount > 0 && h.episodeCount > 0) {
                val oneSingleOneMulti =
                    (favEpCount == 1 && h.episodeCount >= 3) || (h.episodeCount == 1 && favEpCount >= 3)
                if (oneSingleOneMulti) return@firstOrNull false
            }
            true
        }
    }
}
