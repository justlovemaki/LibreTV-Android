import XCTest
@testable import LibreTV

final class VodAggregatorTests: XCTestCase {
    func testAggregateMergesSameNormalizedTitleAndRanksExactMatchFirst() {
        let items = [
            SearchResultItem(vodId: "1", name: "庆余年 第二季", pic: "https://a/1.jpg", sourceName: "量子", sourceKey: "lz"),
            SearchResultItem(vodId: "2", name: "庆余年", pic: nil, sourceName: "光速", sourceKey: "gs"),
            SearchResultItem(vodId: "3", name: "庆余年", pic: "https://a/3.jpg", remarks: "全46集", sourceName: "虎牙", sourceKey: "hy"),
        ]

        let groups = VodAggregator.aggregate(items, keyword: "庆余年")
        XCTAssertEqual(groups.count, 2)
        XCTAssertEqual(groups[0].primary.name, "庆余年")
        XCTAssertEqual(groups[0].sourceCount, 2)
        XCTAssertEqual(groups[0].primary.sourceKey, "hy")
    }

    func testPinyinMatcherMatchesInitials() {
        XCTAssertTrue(PinyinMatcher.matches(title: "庆余年", query: "qyn"))
        XCTAssertFalse(PinyinMatcher.matches(title: "庆余年", query: "xyz"))
    }

    func testEpisodeLabelFormatterDisambiguatesQualityAndSize() {
        let movieEps = [
            VodEpisode(name: "[18.43GB] 沙丘2 2024 4K HDR HEVC.mkv", url: "https://a/1.m3u8"),
            VodEpisode(name: "[4.2GB] 沙丘2 2024 4K HDR H265.mkv", url: "https://a/2.m3u8"),
        ]
        let labels = EpisodeLabelFormatter.formatLabels(movieEps, filmTitle: "沙丘2")
        XCTAssertEqual(labels, ["4K HDR·18G", "4K HDR·4.2G"])

        let seriesEps = [
            VodEpisode(name: "S01E01 1080P.mp4", url: "https://a/e1.m3u8"),
            VodEpisode(name: "第2集", url: "https://a/e2.m3u8"),
        ]
        XCTAssertEqual(EpisodeLabelFormatter.formatLabels(seriesEps), ["第01集", "第02集"])
    }

    func testFilterRelevantDropsCmsSpamAndMatchesSeasonAlias() {
        let raw = [
            SearchResultItem(vodId: "1", name: "庆余年 第二季", sourceName: "A", sourceKey: "a"),
            SearchResultItem(vodId: "2", name: "完全无关的随机电影", sourceName: "A", sourceKey: "a"),
        ]
        let filtered = VodAggregator.filterRelevant(raw, keyword: "庆余年2")
        XCTAssertEqual(filtered.count, 1)
        XCTAssertEqual(filtered[0].vodId, "1")
    }

    func testProxyTemplateSupportsPlaceholderAndSuffix() {
        XCTAssertEqual(
            HTTPClient.applyProxyTemplate("https://p.test/?url=", targetUrl: "https://a.com/x?a=1&b=2"),
            "https://p.test/?url=https%3A%2F%2Fa.com%2Fx%3Fa%3D1%26b%3D2"
        )
        XCTAssertEqual(
            HTTPClient.applyProxyTemplate("https://p.test/fetch?u={url}&k=1", targetUrl: "https://a.com/x.m3u8"),
            "https://p.test/fetch?u=https%3A%2F%2Fa.com%2Fx.m3u8&k=1"
        )
    }
}
