package com.libretv.android.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class M3uAndCmsParserTest {

    @Test
    fun parseM3u_extractsChannelsAndGroups() {
        val m3u = """
            #EXTM3U x-tvg-url="https://example.com/epg.xml"
            #EXTINF:-1 tvg-id="cctv1" tvg-logo="https://img/c1.png" group-title="央视",CCTV-1 综合
            https://live.example.com/cctv1.m3u8
            #EXTINF:-1 group-title="卫视",湖南卫视
            https://live.example.com/hunan.m3u8
        """.trimIndent()

        val resp = M3uAndCmsParser.parseM3u(m3u, "https://example.com/list.m3u")
        assertEquals(2, resp.channels.size)
        assertEquals("CCTV-1 综合", resp.channels[0].name)
        assertEquals("央视", resp.channels[0].group)
        assertTrue(resp.groups.contains("央视"))
        assertTrue(resp.groups.contains("卫视"))
    }

    @Test
    fun parseSubscriptionJson_restoresLibreTvSettingsAndVodFavorites() {
        val json = """
            {
              "name": "LibreTV-Settings",
              "cfgVer": "2.0.0",
              "data": {
                "libretv-settings": "{\"state\":{\"customAPIs\":[{\"key\":\"k1\",\"name\":\"测试源\",\"url\":\"https://api.example.com/vod\"}],\"selectedKeys\":[\"k1\"],\"liveFavorites\":[\"https://live.example.com/1.m3u8\"],\"yellowFilter\":false,\"recommendSource\":\"hongguo\"}}",
                "viewingHistory": "[{\"sourceKey\":\"k1\",\"sourceName\":\"测试源\",\"vodId\":\"42\",\"title\":\"三体\",\"episodeIndex\":2,\"playbackPosition\":120,\"timestamp\":1700000000000}]",
                "vodFavorites": "[{\"sourceKey\":\"k1\",\"sourceName\":\"测试源\",\"vodId\":\"42\",\"title\":\"三体\",\"knownEpisodeCount\":30,\"pinned\":true,\"hasUpdate\":true,\"newEpisodeCount\":2}]"
              }
            }
        """.trimIndent()

        val bundle = M3uAndCmsParser.parseSubscriptionJson(json)
        assertEquals(1, bundle.sources.size)
        assertEquals("测试源", bundle.sources[0].name)
        assertEquals(false, bundle.filterAdult)
        assertEquals("hongguo", bundle.recommendSource)
        assertEquals(1, bundle.watchHistory.size)
        assertEquals(2, bundle.watchHistory[0].episodeIndex)
        assertEquals(1, bundle.vodFavorites.size)
        assertEquals("三体", bundle.vodFavorites[0].title)
        assertTrue(bundle.vodFavorites[0].pinned)
        assertEquals(30, bundle.vodFavorites[0].knownEpisodeCount)
    }

    @Test
    fun parseSubscriptionJson_handlesJsonCommentsInTvBoxConfig() {
        val tvbox = """
            {
              // 顶部注释不影响 https:// URL 解析
              "sites": [
                { "key": "cms1", "name": "苹果CMS源", "type": 1, "api": "https://cms.example.com/api.php/provide/vod" }
              ]
            }
        """.trimIndent()
        val bundle = M3uAndCmsParser.parseSubscriptionJson(tvbox)
        assertEquals(1, bundle.sources.size)
        assertEquals("https://cms.example.com/api.php/provide/vod", bundle.sources[0].url)
    }
}
