import XCTest
@testable import LibreTV

final class CmsAndM3uParserTests: XCTestCase {
    func testParseM3uExtractsGroupAndLogo() {
        let sample = """
        #EXTM3U
        #EXTINF:-1 tvg-id="cctv1" tvg-logo="https://img/cctv1.png" group-title="央视",CCTV-1 综合
        https://stream.example.com/cctv1.m3u8
        """
        let channels = CmsAndM3uParser.parseM3u(sample)
        XCTAssertEqual(channels.count, 1)
        XCTAssertEqual(channels[0].name, "CCTV-1 综合")
        XCTAssertEqual(channels[0].group, "央视")
        XCTAssertEqual(channels[0].logo, "https://img/cctv1.png")
    }

    func testParseCmsPlayEpisodesPrefersM3u8Route() {
        let episodes = CmsAndM3uParser.parseCmsPlayEpisodes(
            playFrom: "web$$$lzm3u8",
            playUrl: "第1集$https://a/1.html$$$第1集$https://a/1.m3u8#第2集$https://a/2.m3u8"
        )
        XCTAssertEqual(episodes.count, 2)
        XCTAssertEqual(episodes[0].routeName, "lzm3u8")
        XCTAssertTrue(episodes[0].url.hasSuffix(".m3u8"))
    }

    func testParseTvboxJsonWithCommentsAndStegoBase64() throws {
        let tvboxJson = """
        {
          // TVBox 注释测试
          "sites": [
            { "key": "s1", "name": "测试官采", "type": 1, "api": "https://api.example.com/provide/vod" },
            { "key": "sp1", "name": "爬虫源", "type": 3, "api": "csp_Demo" }
          ],
          "lives": [
            { "name": "直播", "url": "https://live.example.com/list.m3u" }
          ]
        }
        """
        let b64 = Data(tvboxJson.utf8).base64EncodedString()
        let stego = "PNGHEADER**\(b64)"

        let bundle = try CmsAndM3uParser.parseSubscriptionJson(stego)
        XCTAssertEqual(bundle.sources.count, 1)
        XCTAssertEqual(bundle.sources[0].name, "测试官采")
        XCTAssertEqual(bundle.liveSources.count, 1)
        XCTAssertEqual(bundle.skippedSpiderCount, 1)
    }
}
