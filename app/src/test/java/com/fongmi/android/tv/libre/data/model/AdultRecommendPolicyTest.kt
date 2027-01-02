package com.fongmi.android.tv.libre.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdultRecommendPolicyTest {

    @Test
    fun hasEnabledAdultVodSource_requiresAtLeastOneEnabledAdultSource() {
        val normal = SourceConfig(key = "normal", name = "普通源", url = "https://a.example/vod", isAdult = false)
        val adultEnabled = SourceConfig(key = "adult_1", name = "18+源1", url = "https://b.example/vod", isAdult = true)
        val adultDisabled = SourceConfig(key = "adult_2", name = "18+源2", url = "https://c.example/vod", isAdult = true)

        assertFalse(AdultRecommendPolicy.hasEnabledAdultVodSource(listOf(normal), emptySet()))
        assertTrue(AdultRecommendPolicy.hasEnabledAdultVodSource(listOf(normal, adultEnabled), emptySet()))
        assertFalse(AdultRecommendPolicy.hasEnabledAdultVodSource(listOf(normal, adultDisabled), setOf("adult_2")))
        assertTrue(
            AdultRecommendPolicy.hasEnabledAdultVodSource(
                listOf(normal, adultEnabled, adultDisabled),
                setOf("adult_2"),
            )
        )
    }

    @Test
    fun canShowAdultBoards_requiresFilterOffAndAdultSourcePresent() {
        assertFalse(AdultRecommendPolicy.canShowAdultBoards(filterAdult = true, hasAdultVodSource = false))
        assertFalse(AdultRecommendPolicy.canShowAdultBoards(filterAdult = true, hasAdultVodSource = true))
        assertFalse(AdultRecommendPolicy.canShowAdultBoards(filterAdult = false, hasAdultVodSource = false))
        assertTrue(AdultRecommendPolicy.canShowAdultBoards(filterAdult = false, hasAdultVodSource = true))
    }

    @Test
    fun sanitizeRecommendSource_fallsBackToHotListWhenDisallowed() {
        val adultBoards = listOf("hg-rank", "javranking", "javbus", "dmm-rank")
        adultBoards.forEach { board ->
            assertEquals(
                "hot-list",
                AdultRecommendPolicy.sanitizeRecommendSource(board, filterAdult = true, hasAdultVodSource = true),
            )
            assertEquals(
                "hot-list",
                AdultRecommendPolicy.sanitizeRecommendSource(board, filterAdult = false, hasAdultVodSource = false),
            )
        }

        assertEquals(
            "hg-rank",
            AdultRecommendPolicy.sanitizeRecommendSource("hg-rank", filterAdult = false, hasAdultVodSource = true),
        )
        assertEquals(
            "javranking",
            AdultRecommendPolicy.sanitizeRecommendSource("dmm-rank", filterAdult = false, hasAdultVodSource = true),
        )
        assertEquals(
            "javbus",
            AdultRecommendPolicy.sanitizeRecommendSource("javbus", filterAdult = false, hasAdultVodSource = true),
        )
        assertEquals(
            "douban",
            AdultRecommendPolicy.sanitizeRecommendSource("douban", filterAdult = true, hasAdultVodSource = false),
        )
    }

    @Test
    fun buildSearchSourcePlan_targetsOnlyAdultSourcesWithoutFallback() {
        val normal1 = SourceConfig(key = "n1", name = "常规1", url = "https://n1.example/vod", isAdult = false)
        val normal2 = SourceConfig(key = "n2", name = "常规2", url = "https://n2.example/vod", isAdult = false)
        val adult1 = SourceConfig(key = "a1", name = "18+1", url = "https://a1.example/vod", isAdult = true)
        val adult2 = SourceConfig(key = "a2", name = "18+2", url = "https://a2.example/vod", isAdult = true)
        val all = listOf(normal1, adult1, normal2, adult2)

        val prioritized = AdultRecommendPolicy.buildSearchSourcePlan(
            targetSources = all,
            preferAdultSources = true,
            filterAdult = false,
        )
        assertTrue(prioritized.isAdultPriority)
        assertEquals(listOf(adult1, adult2), prioritized.primarySources)

        val normalSearch = AdultRecommendPolicy.buildSearchSourcePlan(
            targetSources = all,
            preferAdultSources = false,
            filterAdult = false,
        )
        assertFalse(normalSearch.isAdultPriority)
        assertEquals(all, normalSearch.primarySources)

        val filteredOut = AdultRecommendPolicy.buildSearchSourcePlan(
            targetSources = all,
            preferAdultSources = true,
            filterAdult = true,
        )
        assertFalse(filteredOut.isAdultPriority)
        assertEquals(all, filteredOut.primarySources)

        val noAdultSources = AdultRecommendPolicy.buildSearchSourcePlan(
            targetSources = listOf(normal1, normal2),
            preferAdultSources = true,
            filterAdult = false,
        )
        assertFalse(noAdultSources.isAdultPriority)
        assertEquals(listOf(normal1, normal2), noAdultSources.primarySources)
    }
}
