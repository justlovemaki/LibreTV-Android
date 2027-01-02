package com.fongmi.android.tv.libre.domain

import com.fongmi.android.tv.libre.data.model.SearchResultItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VodAggregatorTest {

    @Test
    fun normalizeTitle_stripsPunctuationAndWhitespace() {
        assertEquals("庆余年第二季", VodAggregator.normalizeTitle("  庆余年·第二季！ "))
        assertEquals("mida574", VodAggregator.normalizeTitle("MIDA-574"))
    }

    @Test
    fun aggregate_mergesSameWorkAcrossSources() {
        val a = SearchResultItem(
            sourceKey = "s1",
            sourceName = "源1",
            vodId = "100",
            name = "庆余年",
            year = "2019",
            typeName = "国产剧",
        )
        val b = SearchResultItem(
            sourceKey = "s2",
            sourceName = "源2",
            vodId = "200",
            name = "庆余年",
            year = "2019",
            typeName = "大陆剧",
        )
        val groups = VodAggregator.aggregate(listOf(a, b), "庆余年")
        assertEquals(1, groups.size)
        assertEquals(2, groups.first().sourceCount)
    }

    @Test
    fun isSameWork_distinguishesDifferentYearsOrMediaTypes() {
        val movie1995 = SearchResultItem(
            sourceKey = "s1",
            sourceName = "源1",
            vodId = "1",
            name = "大话西游",
            year = "1995",
            typeName = "喜剧片",
        )
        val tv2017 = SearchResultItem(
            sourceKey = "s2",
            sourceName = "源2",
            vodId = "2",
            name = "大话西游",
            year = "2017",
            typeName = "国产剧",
        )
        assertFalse(VodAggregator.isSameWork(movie1995, tv2017))
    }

    @Test
    fun filterRelevant_keepsMatchingTitle() {
        val items = listOf(
            SearchResultItem(sourceKey = "s1", vodId = "1", name = "流浪地球2"),
            SearchResultItem(sourceKey = "s1", vodId = "2", name = "完全无关影片"),
        )
        val filtered = VodAggregator.filterRelevant(items, "流浪地球")
        assertTrue(filtered.any { it.name == "流浪地球2" })
        assertFalse(filtered.any { it.name == "完全无关影片" })
    }

    @Test
    fun filterRelevant_matchesSimplifiedAndTraditionalAndDropsUnrelatedFallback() {
        val tradItems = listOf(
            SearchResultItem(sourceKey = "py1", vodId = "1", name = "我的姐姐摘下眼鏡時是絕世美女"),
            SearchResultItem(sourceKey = "py1", vodId = "2", name = "國產經典劇情"),
            SearchResultItem(sourceKey = "py1", vodId = "3", name = "完全無關推薦"),
        )
        val byGlasses = VodAggregator.filterRelevant(tradItems, "眼镜")
        assertEquals(1, byGlasses.size)
        assertEquals("1", byGlasses[0].vodId)

        val byCode = VodAggregator.filterRelevant(
            listOf(
                SearchResultItem(sourceKey = "sp1", vodId = "10", name = "[中字] EBWH-090 标题"),
                SearchResultItem(sourceKey = "sp2", vodId = "11", name = "随机推荐短剧"),
            ),
            "EBWH-090",
        )
        assertEquals(1, byCode.size)
        assertEquals("10", byCode[0].vodId)
    }
}
