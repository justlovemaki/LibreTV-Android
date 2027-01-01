import XCTest
@testable import LibreTV

final class RecommendationAndEpgTests: XCTestCase {
    func testHongguoHtmlParserExtractsItems() {
        let html = """
        <article aria-labelledby="rank-title-10086">
          <h3 id="rank-title-10086">黑莲花上位手册 &amp; 番外</h3>
          <img src="https://img.example.com/10086.jpg" />
          <span>9.2分</span>
        </article>
        """
        let items = RecommendationApiClient.parseHongguoRankHtml(html)
        XCTAssertEqual(items.count, 1)
        XCTAssertEqual(items[0].id, "10086")
        XCTAssertEqual(items[0].title, "黑莲花上位手册 & 番外")
        XCTAssertEqual(items[0].rating, "9.2")
    }

    func testHgRankTagsAesCoverFragment() {
        let json = """
        {"data":{"items":[{"video_id":"v1","title":"示例短剧","cover":"/img/a.enc","score":8.7,"episode_count":60}]}}
        """
        let items = RecommendationApiClient.parseHgRankItems(json, origin: "https://example.com")
        XCTAssertEqual(items.count, 1)
        XCTAssertEqual(items[0].cover, "https://example.com/img/a.enc#\(AppEndpoints.HgRank.imgAesFragment)")
        XCTAssertEqual(items[0].isTv, true)
    }

    func testJavRankingIndexSplitsBuckets() {
        let json = """
        {"videos":[
          [101,"ABC-001","测试标题A",95,0,1,"2026-12-01",0,1,[[1,"演员甲"]]],
          [102,"FC2-999","测试标题B",88,2,"https://img/b.jpg","2024-01-01",0,2,[]]
        ]}
        """
        let buckets = RecommendationApiClient.parseJavRankingIndex(data: Data(json.utf8), recentCutoffOverride: "2026-01-01")
        XCTAssertEqual(buckets["all"]?.count, 2)
        XCTAssertEqual(buckets["recent"]?.count, 1)
        XCTAssertEqual(buckets["censored"]?.first?.searchKeyword, "ABC-001")
        XCTAssertEqual(buckets["fc2"]?.count, 1)
    }

    func testJavBusHtmlParserExtractsCodeAndCover() {
        let html = """
        <a class="movie-box" href="https://www.javbus.com/SSIS-001">
          <img src="/pics/thumb/ssis001.jpg" title="示例影片" />
          <date>SSIS-001</date><date>2026-11-20</date>
        </a>
        """
        let items = RecommendationApiClient.parseJavBusHtml(html)
        XCTAssertEqual(items.count, 1)
        XCTAssertEqual(items[0].searchKeyword, "SSIS-001")
        XCTAssertEqual(items[0].cover, "https://www.javbus.com/pics/thumb/ssis001.jpg")
    }

    func testXmltvNormalizationAndBilibiliDanmakuParse() {
        XCTAssertEqual(XmltvLocalParser.normalizeChannelKey("CCTV-5+ 体育赛事 HD"), "cctv5plus")
        XCTAssertEqual(XmltvLocalParser.normalizeChannelKey("湖南卫视超清"), "湖南卫视")

        let xml = """
        <i><d p="12.5,1,25,16777215,0,0,0,0">前方高能 &amp; 打卡</d></i>
        """
        let dm = NativeDanmakuEngine.parseBilibiliXml(xml)
        XCTAssertEqual(dm.count, 1)
        XCTAssertEqual(dm[0].timeMs, 12_500)
        XCTAssertEqual(dm[0].text, "前方高能 & 打卡")
    }

    func testConfigSyncRoundTripExportAndImport() throws {
        let exported = try ConfigSyncManager.exportSettingsJson(
            config: AppConfig(filterAdult: false, recommendSource: "hongguo"),
            customVodSources: [SourceConfig(key: "c1", name: "自定义源", url: "https://api.test/vod", isAdult: true)],
            selectedVodKeys: ["c1"],
            customLiveSources: [LiveSourceConfig(key: "l1", name: "自建台", url: "https://live.test/a.m3u")],
            liveFavorites: ["https://live.test/ch1.m3u8"],
            watchHistory: [WatchHistoryItem(sourceKey: "c1", sourceName: "自定义源", vodId: "99", title: "庆余年", episodeIndex: 3, episodeName: "第04集", positionMs: 42_000)],
            vodFavorites: [VodFavoriteItem(sourceKey: "c1", sourceName: "自定义源", vodId: "99", title: "庆余年", knownEpisodeCount: 46, pinned: true)]
        )
        let parsed = try CmsAndM3uParser.parseSubscriptionJson(exported)
        XCTAssertEqual(parsed.sources.count, 1)
        XCTAssertEqual(parsed.sources[0].isAdult, true)
        XCTAssertEqual(parsed.liveSources.count, 1)
        XCTAssertEqual(parsed.filterAdult, false)
        XCTAssertEqual(parsed.recommendSource, "hongguo")
        XCTAssertEqual(parsed.watchHistory.count, 1)
        XCTAssertEqual(parsed.vodFavorites.count, 1)
        XCTAssertEqual(parsed.vodFavorites[0].pinned, true)
    }
}
