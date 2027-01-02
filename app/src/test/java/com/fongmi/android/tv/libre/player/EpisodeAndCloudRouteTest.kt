package com.fongmi.android.tv.libre.player

import com.fongmi.android.tv.libre.data.model.EpisodeItem
import com.fongmi.android.tv.libre.data.model.VodFavoriteItem
import com.fongmi.android.tv.libre.data.model.WatchHistoryItem
import com.fongmi.android.tv.libre.tvbox.TvBoxSpiderManager
import com.fongmi.android.tv.libre.viewmodel.VodFavoritesCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EpisodeAndCloudRouteTest {

    @Test
    fun extractEpisodeNumber_handlesCloudDriveFilenames() {
        assertEquals(124, NativeDanmakuRepository.extractEpisodeNumberOrNull("凡人修仙传  F.S01E124.mp4", "凡人修仙传"))
        assertEquals(125, NativeDanmakuRepository.extractEpisodeNumberOrNull("凡人修仙传  125 4K.mp4", "凡人修仙传"))
        assertEquals(143, NativeDanmakuRepository.extractEpisodeNumberOrNull("凡人修仙传  143 4K(v3).mp4", "凡人修仙传"))
        assertEquals(177, NativeDanmakuRepository.extractEpisodeNumberOrNull("凡人修仙传  177 4K（重置版）.mp4", "凡人修仙传"))
        assertEquals(185, NativeDanmakuRepository.extractEpisodeNumberOrNull("凡人修仙传  185 4K.mkv", "凡人修仙传"))
        assertEquals(207, NativeDanmakuRepository.extractEpisodeNumberOrNull("[3.13GB] 177-4K慕兰之战 207 4K.mp4", "凡人修仙传"))
        assertEquals(12, NativeDanmakuRepository.extractEpisodeNumberOrNull("第12集", "庆余年"))
        assertEquals(8, NativeDanmakuRepository.extractEpisodeNumberOrNull("EP08 1080P", "庆余年"))
        assertEquals(3, NativeDanmakuRepository.extractEpisodeNumberOrNull("03", "庆余年"))
        assertNull(NativeDanmakuRepository.extractEpisodeNumberOrNull("预告片 4K HDR", "庆余年"))
    }

    @Test
    fun favoriteDiff_usesRealEpisodeNumbersInsteadOfArrayIndices() {
        val eps = listOf(
            EpisodeItem(url = "u1", name = "凡人修仙传  177 4K.mp4"),
            EpisodeItem(url = "u2", name = "凡人修仙传  177 4K（重置版）.mp4"),
            EpisodeItem(url = "u3", name = "[3.13GB] 177-4K慕兰之战 207 4K.mp4"),
            EpisodeItem(url = "u4", name = "凡人修仙传  209 4K.mp4"),
        )
        val (latestNum, _) = VodFavoritesCoordinator.resolveLatestEpisodeInfo(eps, "更新至209集", "凡人修仙传")
        assertEquals(209, latestNum)

        val fav = VodFavoriteItem(
            sourceKey = "wogg",
            sourceName = "玩偶哥哥",
            vodId = "1",
            title = "凡人修仙传",
            knownEpisodeCount = 219,
            latestEpisodeNumber = 209,
            latestEpisodeName = "凡人修仙传  209 4K.mp4",
            lastWatchedEpisodeIndex = 216,
            lastWatchedEpisodeNumber = 207,
            lastWatchedEpisodeName = "[3.13GB] 177-4K慕兰之战 207 4K.mp4",
        )
        val hist = WatchHistoryItem(
            sourceKey = "wogg",
            sourceName = "玩偶哥哥",
            vodId = "1",
            title = "凡人修仙传",
            episodeIndex = 216,
            episodeName = "[3.13GB] 177-4K慕兰之战 207 4K.mp4",
            positionMs = 600_000L,
            durationMs = 1_200_000L,
        )
        val prog = VodFavoritesCoordinator.computeDisplayProgress(fav, hist)
        assertEquals(207, prog.watchedNum)
        assertEquals(209, prog.latestNum)
        assertEquals(2, prog.diffCount)
        assertTrue(prog.hasUnwatched)

        val caughtUpHist = hist.copy(episodeIndex = 218, episodeName = "凡人修仙传  209 4K.mp4")
        val caughtUpProg = VodFavoritesCoordinator.computeDisplayProgress(fav, caughtUpHist)
        assertEquals(209, caughtUpProg.watchedNum)
        assertEquals(0, caughtUpProg.diffCount)
        assertFalse(caughtUpProg.hasUnwatched)
    }

    @Test
    fun detectCloudDriveFamily_matchesAlphanumericRouteFlags() {
        assertEquals("uc", TvBoxSpiderManager.detectCloudDriveFamily("UC4K"))
        assertEquals("uc", TvBoxSpiderManager.detectCloudDriveFamily("UC1"))
        assertEquals("quark", TvBoxSpiderManager.detectCloudDriveFamily("KK4K"))
        assertEquals("quark", TvBoxSpiderManager.detectCloudDriveFamily("夸父原1"))
        assertEquals("baidu", TvBoxSpiderManager.detectCloudDriveFamily("BD4K"))
        assertEquals("ali", TvBoxSpiderManager.detectCloudDriveFamily("ALI4K"))
        assertEquals("tianyi", TvBoxSpiderManager.detectCloudDriveFamily("天翼4K"))
        assertEquals("pan115", TvBoxSpiderManager.detectCloudDriveFamily("115原画"))
        assertNull(TvBoxSpiderManager.detectCloudDriveFamily("线路1"))
        assertNull(TvBoxSpiderManager.detectCloudDriveFamily("focus_m3u8"))
    }
}
