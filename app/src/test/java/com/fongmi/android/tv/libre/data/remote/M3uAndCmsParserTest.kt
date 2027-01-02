package com.fongmi.android.tv.libre.data.remote

import com.fongmi.android.tv.libre.data.model.SourceConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    @Test
    fun parseSubscriptionJson_importsType0XmlSourcesAndPreservesFormatParam() {
        val tvbox = """
            {
              "sites": [
                { "key": "xml1", "name": "XML源1", "type": 0, "api": "https://xml.example.com/api.php/provide/vod/at/xml/" },
                { "key": "xml2", "name": "XML源2", "type": 0, "api": "http://legacy.example.com/api.php?ac=list&at=xml" },
                { "key": "json1", "name": "JSON源", "type": 1, "api": "https://json.example.com/api.php/provide/vod/?ac=list&at=xml" }
              ]
            }
        """.trimIndent()
        val bundle = M3uAndCmsParser.parseSubscriptionJson(tvbox)
        assertEquals(3, bundle.sources.size)
        assertEquals(0, bundle.sources[0].type)
        assertEquals("https://xml.example.com/api.php/provide/vod/at/xml", bundle.sources[0].url)
        assertEquals(0, bundle.sources[1].type)
        assertEquals("http://legacy.example.com/api.php?at=xml", bundle.sources[1].url)
        assertEquals(1, bundle.sources[2].type)
        assertEquals("https://json.example.com/api.php/provide/vod", bundle.sources[2].url)
    }

    @Test
    fun parseCmsXml_extractsSearchListAndMultiRouteDetailAndRejectsHtml() {
        val htmlChallenge = "<html><head><title>Loading...</title></head><body><script>location.reload()</script></body></html>"
        assertFalse(M3uAndCmsParser.isCmsXmlResponse(htmlChallenge))

        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <rss version="5.1">
              <list page="1" pagecount="1" pagesize="30" recordcount="2">
                <video>
                  <id>38653</id>
                  <name><![CDATA[测试影片 &amp; 特别版]]></name>
                  <type>国产剧</type>
                  <pic>https://img.example.com/1.jpg?a=1&b=2</pic>
                  <year>0</year>
                  <area>大陆</area>
                  <note><![CDATA[更新至02集]]></note>
                  <actor><![CDATA[演员A,演员B]]></actor>
                  <director><![CDATA[导演C]]></director>
                  <dl>
                    <dd flag="mp4"><![CDATA[第01集${'$'}https://cdn.example.com/1.mp4]]></dd>
                    <dd flag="mahua_m3u8"><![CDATA[第01集${'$'}https://cdn.example.com/1.m3u8#第02集${'$'}https://cdn.example.com/2.m3u8]]></dd>
                  </dl>
                  <des><![CDATA[<p>精彩简介&nbsp;测试</p>]]></des>
                </video>
              </list>
            </rss>
        """.trimIndent()

        assertTrue(M3uAndCmsParser.isCmsXmlResponse(xml))
        val source = SourceConfig(key = "xml_src", name = "XML测试源", url = "https://xml.example.com/api", type = 0, isAdult = true)

        val list = M3uAndCmsParser.parseCmsSearchList(xml, source)
        assertEquals(1, list.size)
        assertEquals("38653", list[0].vodId)
        assertEquals("测试影片 & 特别版", list[0].name)
        assertEquals("https://img.example.com/1.jpg?a=1&b=2", list[0].pic)
        assertNull(list[0].year)
        assertEquals("更新至02集", list[0].remarks)
        assertEquals(true, list[0].isAdult)

        val detail = M3uAndCmsParser.parseCmsDetail(xml, source)
        assertNotNull(detail)
        detail!!
        assertEquals(2, detail.routes.size)
        assertEquals(1, detail.selectedRouteIndex) // 自动优先选中 m3u8 线路
        assertEquals(2, detail.episodeItems?.size)
        assertEquals("https://cdn.example.com/2.m3u8", detail.episodeItems?.get(1)?.url)
        assertEquals("精彩简介 测试", detail.videoInfo?.desc)
        assertEquals("演员A,演员B", detail.videoInfo?.actor)
        assertEquals("导演C", detail.videoInfo?.director)
    }

    @Test
    fun parseSubscriptionJson_importsType3PythonAndQuickJsSitesWithoutSpiderJar() {
        val tvbox = """
            {
              "sites": [
                { "key": "py1", "name": "Python源", "type": 3, "api": "https://example.com/spiders/demo.py", "ext": {} },
                { "key": "js1", "name": "DRPY源", "type": 3, "api": "https://example.com/libs/drpy2.min.js", "ext": "https://example.com/rules/site.js" },
                { "key": "drpy2", "name": "内置DRPY源", "type": 3, "api": "csp_DRPY", "ext": "https://example.com/rules/site2.js" },
                { "key": "xyq1", "name": "XYQ规则源", "type": 3, "api": "csp_XYQHiker", "jar": "https://example.com/spider.jar", "ext": "https://example.com/rule.json" },
                { "key": "skip_push", "name": "推送", "type": 3, "api": "csp_Push" }
              ]
            }
        """.trimIndent()

        val bundle = M3uAndCmsParser.parseSubscriptionJson(tvbox)
        assertEquals(4, bundle.sources.size)
        assertEquals(1, bundle.skippedSpiderCount)

        val pySrc = bundle.sources[0]
        assertTrue(pySrc.isSpider)
        assertTrue(pySrc.isPySpider)
        assertFalse(pySrc.isJsSpider)
        assertEquals("https://example.com/spiders/demo.py", pySrc.spiderApi)

        val jsSrc = bundle.sources[1]
        assertTrue(jsSrc.isSpider)
        assertTrue(jsSrc.isJsSpider)
        assertFalse(jsSrc.isPySpider)
        assertEquals("https://example.com/libs/drpy2.min.js", jsSrc.spiderApi)
        assertEquals("https://example.com/rules/site.js", jsSrc.ext)

        val drpySrc = bundle.sources[2]
        assertTrue(drpySrc.isSpider)
        assertTrue(drpySrc.isJsSpider)
    }

    @Test
    fun parseCmsDetailAndSearch_stripsTvBoxLinkMarkupAndEntities() {
        val source = SourceConfig(
            key = "tvbox_sp_MissAV",
            name = "MissAV[js]",
            url = "tvbox://csp_GM/1",
            type = 3,
            spider = "https://example.com/spider.jar",
            spiderApi = "csp_GM",
            isAdult = true,
        )
        val detailJson = """
            {
              "list": [
                {
                  "vod_id": "mngs-060",
                  "vod_name": "  MNGS-060\n  标题 &amp; 特别版  ",
                  "vod_actor": "[a=cr:{\"id\":\"actresses/a\",\"name\":\"美园和花\"}/]美园和花[/a] / [a=cr:{\"id\":\"actresses/b\",\"name\":\"测试演员\"}/]测试演员[/a]",
                  "vod_remarks": "[a=cr:{\"id\":\"genres/1\",\"name\":\"中文字幕\"}/]中文字幕[/a] [a=cr:{\"id\":\"genres/2\",\"name\":\"单人作品\"}/]单人作品[/a]",
                  "vod_content": "<p>简介&nbsp;&#39;引号&#39; &quot;双引号&quot;</p>",
                  "vod_play_from": "MissAV",
                  "vod_play_url": "多视轨${'$'}https://cdn.example.com/play.m3u8"
                }
              ]
            }
        """.trimIndent()

        val searchList = M3uAndCmsParser.parseCmsSearchList(detailJson, source)
        assertEquals(1, searchList.size)
        assertEquals("MNGS-060 标题 & 特别版", searchList[0].name)
        assertEquals("中文字幕 单人作品", searchList[0].remarks)

        val detail = M3uAndCmsParser.parseCmsDetail(detailJson, source, allowNonHttpEpisodes = true)
        assertNotNull(detail)
        val info = detail!!.videoInfo!!
        assertEquals("MNGS-060 标题 & 特别版", info.title)
        assertEquals("美园和花 / 测试演员", info.actor)
        assertEquals("中文字幕 单人作品", info.remarks)
        assertEquals("简介 '引号' \"双引号\"", info.desc)
    }

    @Test
    fun inferSubscriptionName_andParseBackupSubscriptions() {
        assertEquals(
            "tvbox-subscribe-adult",
            com.fongmi.android.tv.libre.domain.ConfigSyncManager.inferSubscriptionName(
                "https://cdn.jsdelivr.net/gh/pettryi/tvbox-subscribe-adult@gh-pages/adult.json"
            )
        )
        assertEquals(
            "饭太硬",
            com.fongmi.android.tv.libre.domain.ConfigSyncManager.inferSubscriptionName("http://www.饭太硬.com/tv")
        )
        assertEquals(
            "我的订阅",
            com.fongmi.android.tv.libre.domain.ConfigSyncManager.inferSubscriptionName(
                "https://example.com/config.json",
                bundleName = "我的订阅",
            )
        )

        val backupJson = """
            {
              "name": "LibreTV-Settings",
              "cfgVer": "2.0.0",
              "data": {
                "libretv-settings": "{\"state\":{\"customAPIs\":[],\"selectedKeys\":[]},\"version\":9}",
                "subscriptions": "[{\"id\":\"sub_1\",\"name\":\"测试订阅\",\"url\":\"https://example.com/sub.json\",\"vodUrls\":[\"https://a.com/vod\"],\"liveUrls\":[],\"vodCount\":1,\"liveCount\":0,\"createdAt\":1000,\"lastSyncedAt\":2000}]"
              }
            }
        """.trimIndent()
        val bundle = M3uAndCmsParser.parseSubscriptionJson(backupJson)
        assertEquals(1, bundle.subscriptions.size)
        assertEquals("测试订阅", bundle.subscriptions[0].name)
        assertEquals("https://example.com/sub.json", bundle.subscriptions[0].url)
        assertEquals(listOf("https://a.com/vod"), bundle.subscriptions[0].vodUrls)
    }

    @Test
    fun httpHeaderSanitizer_percentEncodesNonAsciiRefererAndStripsControlChars() {
        val rawReferer = "https://example.com/video/成人测试/123\r\n"
        val clean = HttpHeaderSanitizer.sanitizeValue(rawReferer)
        assertEquals("https://example.com/video/%E6%88%90%E4%BA%BA%E6%B5%8B%E8%AF%95/123", clean)

        // Ensure OkHttp accepts the sanitized header without throwing IllegalArgumentException
        val req = okhttp3.Request.Builder()
            .url("https://cdn.example.com/index.m3u8")
            .safeHeader("Referer", rawReferer)
            .safeHeader("X-Bad\nName", "ok")
            .build()
        assertEquals(clean, req.header("Referer"))
        assertEquals("ok", req.header("X-BadName"))
    }

    @Test
    fun parseTvBoxLives_filtersLocalhostProxyUrls() {
        val raw = """
            {
              "sites": [],
              "lives": [
                {"name": "有效直播", "url": "https://example.com/live.m3u"},
                {"name": "本地代理1", "url": "http://127.0.0.1:9978/proxy?do=live&url=https://x.com/a.m3u"},
                {"name": "本地代理2", "url": "http://localhost:35457/tv.m3u"}
              ]
            }
        """.trimIndent()
        val bundle = M3uAndCmsParser.parseSubscriptionJson(raw)
        assertEquals(1, bundle.liveSources.size)
        assertEquals("https://example.com/live.m3u", bundle.liveSources[0].url)
    }

    @Test
    fun parseTvBoxSites_chineseKeysHaveUniqueNonCollidingSiteIdentities() {
        val raw = """
            {
              "spider": "https://example.com/spider.jar",
              "sites": [
                {"key": "玩偶", "name": "玩偶哥哥", "type": 3, "api": "csp_WoGGGuard", "searchable": 1},
                {"key": "厂长", "name": "厂长资源", "type": 3, "api": "csp_NewCzGuard", "searchable": 1},
                {"key": "csp_少儿", "name": "少儿教育", "type": 3, "api": "csp_Bili", "searchable": 1},
                {"key": "csp_小学", "name": "小学课堂", "type": 3, "api": "csp_Bili", "searchable": 1}
              ]
            }
        """.trimIndent()
        val bundle = M3uAndCmsParser.parseSubscriptionJson(raw)
        assertEquals(4, bundle.sources.size)
        val siteIds = bundle.sources.mapNotNull {
            com.fongmi.android.tv.libre.domain.ConfigSyncManager.tvBoxSiteIdentity(it.url)
        }.toSet()
        assertEquals(4, siteIds.size)
    }

    @Test
    fun fullBackupExportAndParse_roundTripsTvBoxSpidersAndAllLocalData() {
        val cms = SourceConfig(
            key = "cms_1",
            name = "官采源",
            url = "https://cms.example.com/api.php/provide/vod",
            origin = "custom",
            userEdited = true,
        )
        val jarSpider = SourceConfig(
            key = "tvbox_wogg",
            name = "玩偶哥哥",
            url = "tvbox://csp_WoGGGuard/1234",
            origin = "tvbox",
            type = 3,
            spider = "https://example.com/fty.jar;md5;abcdef",
            spiderApi = "csp_WoGGGuard",
            ext = "https://example.com/token.txt",
            groupName = "饭太硬",
        )
        val pySpider = SourceConfig(
            key = "tvbox_py",
            name = "Py站",
            url = "tvbox-py://py_demo/5678",
            origin = "tvbox",
            type = 3,
            spiderApi = "https://example.com/demo.py",
            isAdult = true,
        )
        val jsSpider = SourceConfig(
            key = "tvbox_js",
            name = "JS站",
            url = "tvbox-js://drpy_demo/9999",
            origin = "tvbox",
            type = 3,
            spiderApi = "https://example.com/drpy2.min.js",
            ext = "https://example.com/rule.js",
        )
        val liveRemote = com.fongmi.android.tv.libre.data.model.LiveSourceConfig(
            key = "live_1",
            name = "我的直播",
            url = "https://example.com/live.m3u",
            epg = "https://example.com/epg.xml.gz",
            userEdited = true,
        )
        val liveLocal = com.fongmi.android.tv.libre.data.model.LiveSourceConfig(
            key = "local_1",
            name = "本地电台",
            url = "localfile://local_1.m3u",
        )
        val exported = com.fongmi.android.tv.libre.domain.ConfigSyncManager.buildSettingsJson(
            serverConfig = com.fongmi.android.tv.libre.data.model.ServerConnectionConfig(
                filterAdult = false,
                darkTheme = false,
                forceTvMode = true,
                customEpgUrl = "https://epg.example.com/all.xml.gz",
                fallbackProxyUrl = "https://proxy.example.com/?url=",
                autoResumeLastLive = false,
                enableMultiThreadBuffer = false,
            ),
            recommendSource = "douban",
            allVodSources = listOf(cms, jarSpider, pySpider, jsSpider),
            disabledVodKeys = setOf("cms_1"),
            allLiveSources = listOf(liveRemote, liveLocal),
            favoriteChannels = setOf("http://live.example.com/cctv1.m3u8"),
            watchHistory = listOf(
                com.fongmi.android.tv.libre.data.model.WatchHistoryItem(
                    sourceKey = "tvbox_wogg",
                    sourceName = "玩偶哥哥",
                    vodId = "vod_1",
                    title = "凡人修仙传",
                    year = "2020",
                    episodeCount = 219,
                    episodeIndex = 216,
                    episodeName = "[3.13GB] 177-4K慕兰之战 207 4K.mp4",
                    routeFlag = "夸克4K",
                    positionMs = 612_345L,
                    durationMs = 1_240_000L,
                    updatedAt = 9999L,
                )
            ),
            vodFavorites = listOf(
                com.fongmi.android.tv.libre.data.model.VodFavoriteItem(
                    sourceKey = "tvbox_wogg",
                    sourceName = "玩偶哥哥",
                    vodId = "vod_1",
                    title = "凡人修仙传",
                    year = "2020",
                    knownEpisodeCount = 219,
                    latestEpisodeNumber = 209,
                    latestEpisodeName = "209 4K.mp4",
                    lastWatchedEpisodeIndex = 216,
                    lastWatchedEpisodeNumber = 207,
                    lastWatchedEpisodeName = "207 4K.mp4",
                    hasUpdate = true,
                    newEpisodeCount = 2,
                    pinned = true,
                )
            ),
            savedSubscriptions = listOf(
                com.fongmi.android.tv.libre.data.model.SavedSubscription(
                    id = "sub_fty",
                    name = "饭太硬",
                    url = "http://www.饭太硬.net/tv",
                    vodUrls = listOf(jarSpider.url),
                    vodCount = 1,
                    syncLiveSources = false,
                )
            ),
            vodSourceOrder = listOf("tvbox://csp_woggguard/1234", "https://cms.example.com/api.php/provide/vod"),
            vodSkipIntros = mapOf("tvbox_wogg::vod_1" to 95),
            vodSkipOutros = mapOf("tvbox_wogg::vod_1" to 110),
            vodOrderPrefs = mapOf(
                "tvbox_wogg::vod_1" to com.fongmi.android.tv.libre.data.model.VodOrderPreference(
                    episodeDescending = true,
                    playOrderReverse = true,
                )
            ),
            searchHistory = listOf("凡人修仙传", "庆余年"),
            lastLivePlayback = com.fongmi.android.tv.libre.data.model.LastLivePlayback(
                sourceUrl = "https://example.com/live.m3u",
                channelUrl = "http://live.example.com/cctv1.m3u8",
            ),
            localM3uReader = { uri -> if (uri == "localfile://local_1.m3u") "#EXTM3U\n#EXTINF:-1,CCTV1\nhttp://a/1.m3u8" else null },
        )

        val bundle = M3uAndCmsParser.parseSubscriptionJson(exported)
        assertEquals(4, bundle.sources.size)
        val restoredJar = bundle.sources.find { it.key == "tvbox_wogg" }!!
        assertTrue(restoredJar.isSpider)
        assertEquals("https://example.com/fty.jar;md5;abcdef", restoredJar.spider)
        assertEquals("csp_WoGGGuard", restoredJar.spiderApi)
        assertEquals("https://example.com/token.txt", restoredJar.ext)
        assertEquals("饭太硬", restoredJar.groupName)

        val restoredPy = bundle.sources.find { it.key == "tvbox_py" }!!
        assertTrue(restoredPy.isPySpider)
        assertTrue(restoredPy.isAdult)

        val restoredJs = bundle.sources.find { it.key == "tvbox_js" }!!
        assertTrue(restoredJs.isJsSpider)
        assertEquals("https://example.com/rule.js", restoredJs.ext)

        assertEquals(setOf("cms_1"), bundle.disabledVodKeys)
        assertEquals(2, bundle.vodSourceOrder?.size)
        assertEquals(1, bundle.liveSources.size)
        assertEquals(1, bundle.localLiveFiles.size)
        assertTrue(bundle.localLiveFiles[0].content.contains("CCTV1"))
        assertEquals(1, bundle.subscriptions.size)
        assertFalse(bundle.subscriptions[0].syncLiveSources)

        val hist = bundle.watchHistory[0]
        assertEquals("2020", hist.year)
        assertEquals("夸克4K", hist.routeFlag)
        assertEquals(612_345L, hist.positionMs)
        assertEquals(1_240_000L, hist.durationMs)
        assertTrue(hist.episodeName.contains("207"))

        val fav = bundle.vodFavorites[0]
        assertEquals("2020", fav.year)
        assertEquals(209, fav.latestEpisodeNumber)
        assertEquals(207, fav.lastWatchedEpisodeNumber)
        assertTrue(fav.pinned)

        assertEquals(95, bundle.vodSkipIntros["tvbox_wogg::vod_1"])
        assertEquals(110, bundle.vodSkipOutros["tvbox_wogg::vod_1"])
        assertTrue(bundle.vodOrderPrefs["tvbox_wogg::vod_1"]?.episodeDescending == true)
        assertTrue(bundle.vodOrderPrefs["tvbox_wogg::vod_1"]?.playOrderReverse == true)
        assertEquals(listOf("凡人修仙传", "庆余年"), bundle.searchHistory)
        assertEquals("http://live.example.com/cctv1.m3u8", bundle.lastLivePlayback?.channelUrl)
        assertEquals(true, bundle.fullServerConfig?.forceTvMode)
        assertEquals(false, bundle.fullServerConfig?.darkTheme)
        assertEquals("https://proxy.example.com/?url=", bundle.fullServerConfig?.fallbackProxyUrl)
    }
}
