package com.libretv.android.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ServerConnectionConfig(
    val baseUrl: String = "",
    val token: String = "",
    val expiresAt: Long = 0L,
    val useServerProbe: Boolean = false,
    val useServerVodProxy: Boolean = false,  // 点播默认直连，播放报错时自动回退代理
    val fallbackProxyUrl: String = "",       // 可选：自定义回退代理前缀（如 https://your-proxy/?url=）
    val filterAdult: Boolean = true,
    val customEpgUrl: String = "",
    val darkTheme: Boolean = true,
    val recommendSource: String = "hot-list", // "douban" | "hot-list" | "bangumi"
    val episodeDescending: Boolean = false,   // 持久化选集展示顺序：false=正序, true=倒序
    val playOrderReverse: Boolean = false,    // 持久化连播方向：false=向右, true=向左
    val enableMultiThreadBuffer: Boolean = true, // 点播 HLS 多线程分片预缓冲加速
    val forceTvMode: Boolean = false,         // 手动开启 TV 大屏模式（适配非标准盒子）
    val autoResumeLastLive: Boolean = true,   // 进入直播页自动续播上次观看频道
    val skipIntroSec: Int = 0,                // 追剧自动跳过片头秒数（0=关闭）
)

@Serializable
data class SourceConfig(
    val key: String = "",
    val name: String = "",
    val url: String = "",
    val detail: String? = null,
    val isAdult: Boolean = false,
    val origin: String = "custom", // "server" | "subscription" | "custom"
)

@Serializable
data class LiveSourceConfig(
    val key: String = "",
    val name: String = "",
    val url: String = "",
    val epg: String? = null,
    val origin: String = "custom", // "server" | "subscription" | "default" | "custom"
)

@Serializable
data class SubscriptionRef(
    val url: String = "",
    val name: String? = null,
    val refreshDays: Int? = null,
)

@Serializable
data class AuthStatusResponse(
    val passwordRequired: Boolean = true,
    val verified: Boolean = false,
    val tokenAuthEnabled: Boolean = false,
    val version: String = "",
    val defaultSources: List<SourceConfig> = emptyList(),
    val defaultLiveSources: List<LiveSourceConfig> = emptyList(),
    val defaultSubscriptions: List<SubscriptionRef> = emptyList(),
    val defaultRecommendSource: String? = null,
)

@Serializable
data class AuthLoginResponse(
    val success: Boolean = false,
    val token: String? = null,
    val expiresAt: Long? = null,
    val error: String? = null,
)

// ==================== Home Recommendations ====================

/**
 * 豆瓣电影 / 剧集各自有效的分类标签体系（实测对应 movie.douban.com/j/search_tags）：
 * - 电影与剧集的标签集完全不同，切类型时需同步切换标签列表并校准当前 tag；
 * - 电影下题材类标签（科幻/悬疑/动作/喜剧/爱情等）在 sort=recommend 下返回空数组，需改用 sort=rank。
 */
object DoubanCategories {
    val MOVIE_TAGS: List<String> = listOf(
        "热门", "最新", "豆瓣高分", "冷门佳片", "华语", "欧美", "日本", "韩国", "动画", "科幻", "悬疑", "动作", "喜剧", "爱情"
    )
    val TV_TAGS: List<String> = listOf(
        "热门", "国产剧", "美剧", "英剧", "韩剧", "日剧", "港剧", "日本动画", "综艺", "纪录片"
    )
    val MOVIE_RANK_FIRST_TAGS: Set<String> = setOf("科幻", "悬疑", "动作", "喜剧", "爱情", "恐怖", "治愈")

    fun tagsFor(type: String): List<String> = if (type == "tv") TV_TAGS else MOVIE_TAGS

    fun normalizeTag(type: String, tag: String): String {
        val valid = tagsFor(type)
        return if (tag in valid) tag else valid.first()
    }
}

@Serializable
data class RecommendItem(
    val id: String = "",
    val title: String = "",
    val cover: String = "",
    val rating: String? = null,
    val isTv: Boolean? = null,
)

@Serializable
data class RecommendListResponse(
    val items: List<RecommendItem> = emptyList(),
)

@Serializable
data class BangumiCalendarDay(
    val weekday: Int = 1,
    val items: List<RecommendItem> = emptyList(),
)

@Serializable
data class BangumiCalendarResponse(
    val days: List<BangumiCalendarDay> = emptyList(),
)

// ==================== IPTV Live ====================

@Serializable
data class LiveChannel(
    val id: String = "",
    val name: String = "",
    val url: String = "",
    val logo: String? = null,
    val group: String? = null,
    val tvgId: String? = null,
    val rawName: String? = null,
)

@Serializable
data class LivePlaylistResponse(
    val name: String? = null,
    val channels: List<LiveChannel> = emptyList(),
    val groups: List<String> = emptyList(),
)

@Serializable
data class LiveProbeOutcome(
    val url: String = "",
    val ok: Boolean = false,
    val status: Int? = null,
    val ms: Int? = null,
    val level: String? = null,
    val error: String? = null,
    val codec: String? = null,
    val timedOut: Boolean? = null,
    val kbps: Int? = null,
)

@Serializable
data class EpgProgram(
    val channelId: String = "",
    val start: Long = 0L,
    val stop: Long = 0L,
    val title: String = "",
    val desc: String? = null,
)

@Serializable
data class LiveEpgResponse(
    val channelId: String = "",
    val current: EpgProgram? = null,
    val next: EpgProgram? = null,
    val programs: List<EpgProgram> = emptyList(),
)

// ==================== VOD ====================

@Serializable
data class SearchResultItem(
    val sourceKey: String = "",
    val sourceName: String = "",
    val vodId: String = "",
    val name: String = "",
    val pic: String? = null,
    val typeName: String? = null,
    val year: String? = null,
    val area: String? = null,
    val remarks: String? = null,
    val sourceUrl: String? = null,
    val isAdult: Boolean? = null,
)

@Serializable
data class VideoInfo(
    val title: String? = null,
    val cover: String? = null,
    val desc: String? = null,
    val typeName: String? = null,
    val year: String? = null,
    val area: String? = null,
    val director: String? = null,
    val actor: String? = null,
    val remarks: String? = null,
    val sourceKey: String = "",
    val sourceName: String = "",
    val sourceUrl: String? = null,
)

@Serializable
data class EpisodeItem(
    val url: String = "",
    val name: String? = null,
)

@Serializable
data class VideoDetail(
    val episodes: List<String> = emptyList(),
    val episodeItems: List<EpisodeItem>? = null,
    val videoInfo: VideoInfo = VideoInfo(),
) {
    fun normalizedEpisodes(): List<EpisodeItem> {
        if (!episodeItems.isNullOrEmpty()) {
            return episodeItems.mapIndexed { idx, ep ->
                EpisodeItem(url = ep.url, name = ep.name?.takeIf { it.isNotBlank() } ?: "第${idx + 1}集")
            }
        }
        return episodes.mapIndexed { idx, url ->
            EpisodeItem(url = url, name = "第${idx + 1}集")
        }
    }
}

@Serializable
data class SourceListPayload(
    val name: String? = null,
    val sources: List<SourceConfig> = emptyList(),
    val liveSources: List<LiveSourceConfig> = emptyList(),
)

/**
 * 对称配置导入模型：完整还原 LibreTV-Settings v2.0.0（含启用状态、直播收藏、过滤偏好与观看历史）
 * 以及 LibreTV-SourceList / TVBOX 订阅。
 */
data class ImportedConfigBundle(
    val name: String? = null,
    val sources: List<SourceConfig> = emptyList(),
    val liveSources: List<LiveSourceConfig> = emptyList(),
    val selectedVodKeys: Set<String>? = null,
    val liveFavorites: Set<String>? = null,
    val filterAdult: Boolean? = null,
    val recommendSource: String? = null,
    val watchHistory: List<WatchHistoryItem> = emptyList(),
    val skippedSpiderCount: Int = 0,
)

/** 跨源聚合后的点播影片卡片（同名不同源折叠为一个条目，详情页可一键换源） */
data class VodGroup(
    val groupKey: String,
    val primary: SearchResultItem,
    val variants: List<SearchResultItem>,
) {
    val sourceCount: Int get() = variants.size
}

/** 单个点播片源的实时测速结果（含首包延迟、实测速率与预缓存详情） */
data class VodSourceSpeedOutcome(
    val variantKey: String,
    val sourceName: String,
    val ok: Boolean,
    val latencyMs: Int = Int.MAX_VALUE,
    val kbps: Int? = null,
    val detail: VideoDetail? = null,
    val error: String? = null,
) {
    /**
     * 综合排序值（越小越快）：
     * 视频流以「实测下载带宽 kbps」为第一权重，首包延迟仅作温和加权折减，
     * 彻底避免低延迟但仅几十 KB/s 的龟速源排到高速源前面。
     */
    fun rankScore(): Long {
        if (!ok) return Long.MAX_VALUE
        val speed = kbps?.takeIf { it > 0 }
        if (speed != null) {
            val latencyFactor = 1.0 + (latencyMs.coerceIn(0, 8000) / 4000.0)
            val effectiveKbps = (speed / latencyFactor).toLong().coerceAtLeast(1L)
            return -effectiveKbps
        }
        return latencyMs.toLong().coerceAtLeast(1L)
    }

    fun formatBadge(): String {
        if (!ok) return "不可用"
        val speedStr = kbps?.takeIf { it > 0 }?.let { kb ->
            if (kb >= 1000) String.format("%.1fM/s", kb / 1024f) else "${kb}K/s"
        }
        val latStr = if (latencyMs >= 1000) String.format("%.1fs", latencyMs / 1000f) else "${latencyMs}ms"
        return if (speedStr != null) "$speedStr · $latStr" else latStr
    }
}

@Serializable
data class WatchHistoryItem(
    val sourceKey: String,
    val sourceName: String,
    val sourceUrl: String? = null,
    val vodId: String,
    val title: String,
    val cover: String? = null,
    val episodeIndex: Int = 0,
    val episodeName: String = "",
    val positionMs: Long = 0L,
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class VodFavoriteItem(
    val sourceKey: String,
    val sourceName: String,
    val sourceUrl: String? = null,
    val vodId: String,
    val title: String,
    val cover: String? = null,
    val remarks: String? = null,
    val addedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class LastLivePlayback(
    val sourceUrl: String = "",
    val channelUrl: String = "",
)

@Serializable
data class SearchStreamChunk(
    val type: String = "",
    val sourceKey: String? = null,
    val ok: Boolean? = null,
    val list: List<SearchResultItem> = emptyList(),
    val error: String? = null,
    val timedOut: Boolean? = null,
    val ms: Int? = null,
)

@Serializable
data class SearchRequestBody(
    val wd: String,
    val sources: List<SourcePayload>,
    val filterAdult: Boolean = true,
)

@Serializable
data class SourcePayload(
    val key: String,
    val name: String,
    val url: String,
    val detail: String? = null,
    val isAdult: Boolean = false,
)

@Serializable
data class ProbeRequestBody(
    val urls: List<String>,
)

@Serializable
data class LoginRequestBody(
    val password: String,
)

// ==================== Standalone Fallback DTOs ====================

@Serializable
data class BangumiRawDay(
    val weekday: BangumiWeekday? = null,
    val items: List<BangumiRawItem> = emptyList(),
)

@Serializable
data class BangumiWeekday(
    val id: Int = 1,
)

@Serializable
data class BangumiRawItem(
    val id: Long = 0,
    val name: String = "",
    @SerialName("name_cn") val nameCn: String = "",
    val images: BangumiRawImages? = null,
    val rating: BangumiRawRating? = null,
)

@Serializable
data class BangumiRawImages(
    val large: String? = null,
    val common: String? = null,
    val medium: String? = null,
)

@Serializable
data class BangumiRawRating(
    val score: Double? = null,
)

// ==================== Offline Download & Cache Models ====================

@Serializable
enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED,
}

@Serializable
data class DownloadTask(
    val id: String,
    val title: String,
    val episodeName: String,
    val cover: String = "",
    val sourceName: String = "",
    val rawUrl: String,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val progress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val completedSegments: Int = 0,
    val totalSegments: Int = 0,
    val speedBytesPerSec: Long = 0L,
    val isHls: Boolean = false,
    val localPlayPath: String = "",
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

/** 点播源测活结果（与 LibreTV /api/source/test 对齐：耗时、命中数与失败原因） */
data class VodSourceHealthOutcome(
    val key: String,
    val ok: Boolean,
    val ms: Int = 0,
    val count: Int? = null,
    val error: String? = null,
)
