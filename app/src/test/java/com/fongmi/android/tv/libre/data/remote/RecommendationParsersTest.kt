package com.fongmi.android.tv.libre.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class RecommendationParsersTest {

    private val client = LibreTvApiClient().recommendationApi

    @Test
    fun parseHongguoRankHtml_extractsTitleCoverAndScore() {
        val html = """
            <ol>
              <li>
                <article aria-labelledby="rank-title-7723621462992489497">
                  <picture>
                    <img src="https://p3-novel.byteimg.com/novel-pic/abc~tplv-shrink:640:0.image" />
                  </picture>
                  <h2 id="rank-title-7723621462992489497">测试短剧&amp;第一季</h2>
                  <ul><li>9.3分</li></ul>
                </article>
              </li>
            </ol>
        """.trimIndent()

        val items = client.parseHongguoRankHtml(html)
        assertEquals(1, items.size)
        assertEquals("7723621462992489497", items[0].id)
        assertEquals("测试短剧&第一季", items[0].title)
        assertEquals("9.3", items[0].rating)
        assertTrue(items[0].cover.startsWith("https://p3-novel.byteimg.com/"))
    }

    @Test
    fun parseJavBusHtml_extractsCodeCoverAndSearchKeyword() {
        val html = """
            <a class="movie-box" href="https://www.javbus.com/CAWB-092">
              <div class="photo-frame">
                <img src="/pics/thumb/csao.jpg" title="测试标题">
              </div>
              <div class="photo-info">
                <span>测试标题<br /><date>CAWB-092</date> / <date>2026-12-30</date></span>
              </div>
            </a>
        """.trimIndent()

        val items = client.parseJavBusHtml(html)
        assertEquals(1, items.size)
        assertEquals("CAWB-092", items[0].searchKeyword)
        assertEquals("https://www.javbus.com/pics/thumb/csao.jpg", items[0].cover)
        assertEquals("2026-12-30", items[0].rating)
    }

    @Test
    fun streamParseJavRankingFromStream_sortsByRankAndDecodesCompactCovers() {
        val json = """
            {
              "schemaVersion": 3,
              "cols": ["id","code","title","score","scope","cover","date","sub","rank","actors"],
              "videos": [
                [80, "LAFBD-41", "无码测试", 1009, 1, "https://static.javranking.cc/video/cover/80.jpg", "2020-02-10", 0, 15, [["a1","演员B",1]]],
                [3464, "SNOS-334", "有码第一", 3292, 0, 1, "2026-08-12", 1, 1, [["a2","演员A",1]]],
                [900, "FC2-12345", "FC2测试", 500, 2, 1, "2026-06-01", 0, 206, []]
              ]
            }
        """.trimIndent()

        val buckets = client.streamParseJavRankingFromStream(
            bodyStream = ByteArrayInputStream(json.toByteArray(Charsets.UTF_8)),
            recentCutoffOverride = "2026-01-01",
        )
        val all = buckets["all"].orEmpty()
        assertEquals(3, all.size)
        assertEquals("SNOS-334", all[0].searchKeyword)
        assertEquals("https://static.javranking.cc/video/cover/3464.webp", all[0].cover)
        assertEquals(2, buckets["recent"]?.size)
        assertEquals(1, buckets["censored"]?.size)
        assertEquals(1, buckets["uncensored"]?.size)
        assertEquals(1, buckets["fc2"]?.size)
    }
}
