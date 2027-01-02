package com.fongmi.android.tv.libre.domain

import com.fongmi.android.tv.libre.data.model.EpisodeItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EpisodeLabelFormatterTest {

    @Test
    fun formatLabels_extractsStandardEpisodeNumbers() {
        val eps = listOf(
            EpisodeItem(url = "https://a/1.m3u8", name = "第01集"),
            EpisodeItem(url = "https://a/2.m3u8", name = "第02集"),
            EpisodeItem(url = "https://a/3.m3u8", name = "E03"),
        )
        val labels = EpisodeLabelFormatter.formatLabels(eps, "三体")
        assertEquals(3, labels.size)
        assertTrue(labels[0].contains("1"))
        assertTrue(labels[1].contains("2"))
        assertTrue(labels[2].contains("3"))
    }

    @Test
    fun extractQualityAndSizeTags_doesNotConfuseFileSizeWithEpisode() {
        val name = "流浪地球2.2023.4K.HDR.[18.43GB].H265.mkv"
        val quality = EpisodeLabelFormatter.extractQualityTag(name)
        val size = EpisodeLabelFormatter.extractSizeTag(name)
        assertEquals("4K HDR", quality)
        assertEquals("18G", size)
        assertEquals("4.5G", EpisodeLabelFormatter.extractSizeTag("Demo.1080P.4.5GB.mp4"))
    }
}
