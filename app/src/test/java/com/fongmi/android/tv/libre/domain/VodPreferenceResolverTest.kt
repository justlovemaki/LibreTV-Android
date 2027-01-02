package com.fongmi.android.tv.libre.domain

import com.fongmi.android.tv.libre.data.model.SearchResultItem
import com.fongmi.android.tv.libre.data.model.VodFavoriteItem
import com.fongmi.android.tv.libre.data.model.VodOrderPreference
import com.fongmi.android.tv.libre.data.model.WatchHistoryItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VodPreferenceResolverTest {

    @Test
    fun orderPref_isIsolatedPerSourceAndVodId() {
        var map = emptyMap<String, VodOrderPreference>()
        map = VodPreferenceResolver.updateOrderMap(
            map,
            sourceKey = "srcA",
            vodId = "101",
            pref = VodOrderPreference(episodeDescending = true, playOrderReverse = true),
        )

        val prefA = VodPreferenceResolver.resolveOrderPref(map, "srcA", "101")
        assertTrue(prefA.episodeDescending)
        assertTrue(prefA.playOrderReverse)

        // 同片源另一部片 & 另一片源同名片都互不影响，默认均为正序+向右连播
        val prefOtherFilm = VodPreferenceResolver.resolveOrderPref(map, "srcA", "102")
        assertFalse(prefOtherFilm.episodeDescending)
        assertFalse(prefOtherFilm.playOrderReverse)

        val prefOtherSource = VodPreferenceResolver.resolveOrderPref(map, "srcB", "101")
        assertFalse(prefOtherSource.episodeDescending)
        assertFalse(prefOtherSource.playOrderReverse)

        // 恢复默认后自动移除冗余键
        map = VodPreferenceResolver.updateOrderMap(
            map,
            sourceKey = "srcA",
            vodId = "101",
            pref = VodOrderPreference(episodeDescending = false, playOrderReverse = false),
        )
        assertTrue(map.isEmpty())
    }

    @Test
    fun skipSec_isolatesSameTitleWorksAndSupportsVariantsAndLegacyFallback() {
        val animeSrcA = SearchResultItem(sourceKey = "srcA", sourceName = "源A", vodId = "anime_1", name = "凡人修仙传")
        val animeSrcB = SearchResultItem(sourceKey = "srcB", sourceName = "源B", vodId = "anime_2", name = "凡人修仙传")
        val liveAction = SearchResultItem(sourceKey = "srcA", sourceName = "源A", vodId = "drama_9", name = "凡人修仙传")

        // 旧版按标准化片名存储的兜底值
        val legacyKey = VodAggregator.normalizeTitle("凡人修仙传")
        var map: Map<String, Int> = mapOf(legacyKey to 90)

        // 未设置精确键时兼容旧兜底
        assertEquals(90, VodPreferenceResolver.resolveSkipSec(map, "srcA", "anime_1", listOf(animeSrcA, animeSrcB), "凡人修仙传"))

        // 动漫版单独设为 120 秒 -> 同片换源(srcB)自动复用，但同名真人剧不受影响
        map = VodPreferenceResolver.updateSkipMap(map, "srcA", "anime_1", listOf(animeSrcA, animeSrcB), "凡人修仙传", 120)
        assertEquals(120, VodPreferenceResolver.resolveSkipSec(map, "srcA", "anime_1", listOf(animeSrcA, animeSrcB), "凡人修仙传"))
        assertEquals(120, VodPreferenceResolver.resolveSkipSec(map, "srcB", "anime_2", listOf(animeSrcA, animeSrcB), "凡人修仙传"))
        assertEquals(90, VodPreferenceResolver.resolveSkipSec(map, "srcA", "drama_9", listOf(liveAction), "凡人修仙传"))

        // 真人剧显式关闭跳过片头(0秒) -> 覆盖旧片名兜底，不影响动漫版 120 秒
        map = VodPreferenceResolver.updateSkipMap(map, "srcA", "drama_9", listOf(liveAction), "凡人修仙传", 0)
        assertEquals(0, VodPreferenceResolver.resolveSkipSec(map, "srcA", "drama_9", listOf(liveAction), "凡人修仙传"))
        assertEquals(120, VodPreferenceResolver.resolveSkipSec(map, "srcA", "anime_1", listOf(animeSrcA, animeSrcB), "凡人修仙传"))
    }

    @Test
    fun favoriteIdentity_allowsSameTitleDifferentWorksAndPreventsHistoryCollision() {
        val animeFav = VodFavoriteItem(
            sourceKey = "srcA",
            sourceName = "玩偶",
            vodId = "anime_1",
            title = "凡人修仙传",
            year = "2020",
            knownEpisodeCount = 209,
        )
        val dramaFav = VodFavoriteItem(
            sourceKey = "srcA",
            sourceName = "玩偶",
            vodId = "drama_9",
            title = "凡人修仙传",
            year = "2025",
            knownEpisodeCount = 30,
        )
        val animeVariantB = SearchResultItem(sourceKey = "srcB", sourceName = "源B", vodId = "anime_b", name = "凡人修仙传")

        assertTrue(VodPreferenceResolver.matchesSameWorkFavorite(animeFav, "srcA", "anime_1"))
        assertFalse(VodPreferenceResolver.matchesSameWorkFavorite(animeFav, "srcA", "drama_9"))
        assertTrue(VodPreferenceResolver.matchesSameWorkFavorite(animeFav, "srcB", "anime_b", listOf(
            SearchResultItem(sourceKey = "srcA", sourceName = "玩偶", vodId = "anime_1", name = "凡人修仙传"),
            animeVariantB,
        )))

        val animeHist = WatchHistoryItem(
            sourceKey = "srcA",
            sourceName = "玩偶",
            vodId = "anime_1",
            title = "凡人修仙传",
            year = "2020",
            episodeCount = 209,
            episodeIndex = 206,
            episodeName = "第207集",
        )
        val otherSourceDramaHist = WatchHistoryItem(
            sourceKey = "srcC",
            sourceName = "源C",
            vodId = "c_drama",
            title = "凡人修仙传",
            year = "2025",
            episodeCount = 30,
            episodeIndex = 5,
            episodeName = "第6集",
        )

        // 动漫收藏精确匹配动漫历史；真人收藏绝不误匹配同源动漫历史，跨源按年份匹配到 2025 真人历史
        assertEquals("anime_1", VodPreferenceResolver.matchHistoryForFavorite(animeFav, listOf(animeHist, otherSourceDramaHist))?.vodId)
        assertEquals("c_drama", VodPreferenceResolver.matchHistoryForFavorite(dramaFav, listOf(animeHist, otherSourceDramaHist))?.vodId)
        assertNull(VodPreferenceResolver.matchHistoryForFavorite(dramaFav, listOf(animeHist)))
    }
}
