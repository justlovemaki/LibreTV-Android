package com.fongmi.android.tv.libre.data.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Immutable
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

@Immutable
@Serializable
data class SourceConfig(
    val key: String = "",
    val name: String = "",
    val url: String = "",
    val detail: String? = null,
    val isAdult: Boolean = false,
    val origin: String = "custom", // "server" | "subscription" | "default" | "tvbox" | "custom"
    val type: Int = 1,             // 0 = Apple CMS XML, 1 = Apple CMS V10 JSON, 3 = TVBox 爬虫 (JAR / Python / QuickJS)
    val spider: String? = null,    // TVBox spider.jar URL（可含 ;md5;xxx；py/js 源可为空）
    val spiderApi: String? = null, // TVBox 爬虫标识（如 csp_Czzy，或 .py / .js 脚本 URL）
    val ext: String? = null,       // TVBox 站点 ext 参数（纯文本或 JSON）
    val groupName: String? = null, // TVBox 所属订阅分组名（如「肥猫」「饭太硬」「王二小」）
    val userEdited: Boolean = false, // 用户手动编辑过（刷新订阅时跳过覆盖与自动清理）
) {
    val isPySpider: Boolean
        get() = type == 3 && (
            spiderApi?.substringBefore('?')?.endsWith(".py", ignoreCase = true) == true ||
                spiderApi?.startsWith("py_", ignoreCase = true) == true
            )

    val isJsSpider: Boolean
        get() = type == 3 && (
            spiderApi?.substringBefore('?')?.endsWith(".js", ignoreCase = true) == true ||
                spiderApi?.contains("drpy", ignoreCase = true) == true
            )

    val isSpider: Boolean
        get() = type == 3 && (!spider.isNullOrBlank() || isPySpider || isJsSpider)

    /** 兼容已有未记录 groupName 的历史 TVBox 源，按 spider 特征自动归组 */
    fun resolvedTvBoxGroup(): String {
        val explicit = groupName?.trim()?.takeIf { it.isNotEmpty() }
        if (explicit != null) return explicit
        val sp = (spider?.takeIf { it.isNotBlank() } ?: spiderApi).orEmpty().lowercase()
        return when {
            sp.contains("meitudata") || sp.contains("fty") || sp.contains("sss604efuw") -> "饭太硬"
            sp.contains("gelonghui") || sp.contains("feimao") -> "肥猫"
            sp.contains("moji.com") || sp.contains("wex") || sp.contains("wangerxiao") -> "王二小"
            sp.contains("lanzou") || sp.contains("qaiu") || sp.contains("hezimi") -> "盒子迷"
            else -> {
                val host = runCatching {
                    java.net.URI(sp.substringBefore(';')).host?.removePrefix("www.")
                }.getOrNull()
                host?.takeIf { it.isNotBlank() }?.take(14) ?: "TVBox"
            }
        }
    }
}

@Immutable
@Serializable
data class LiveSourceConfig(
    val key: String = "",
    val name: String = "",
    val url: String = "",
    val epg: String? = null,
    val origin: String = "custom", // "server" | "subscription" | "default" | "custom"
    val userEdited: Boolean = false, // 用户手动编辑过（刷新订阅时跳过覆盖与自动清理）
)

@Serializable
data class SubscriptionRef(
    val url: String = "",
    val name: String? = null,
    val refreshDays: Int? = null,
)

/** 已导入的远程订阅记录（支持随时刷新、改名、修改链接与连带清理片源） */
@Immutable
@Serializable
data class SavedSubscription(
    val id: String = "",
    val name: String = "",
    val url: String = "",
    val vodUrls: List<String> = emptyList(),
    val liveUrls: List<String> = emptyList(),
    val vodCount: Int = 0,
    val liveCount: Int = 0,
    val syncLiveSources: Boolean = true,
    val ignoredVodUrls: List<String> = emptyList(),
    val ignoredLiveUrls: List<String> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val lastSyncedAt: Long = System.currentTimeMillis(),
    val lastError: String? = null,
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

data class SearchSourcePlan(
    val primarySources: List<SourceConfig>,
    val isAdultPriority: Boolean = false,
)

/**
 * 首页成人扩展榜单（黄果 / JavRank / JavBus）显示与回退判定：
 * 必须同时满足「关闭过滤成人分类」且「存在至少一个已启用的 18+ 点播源」；
 * 从这些榜单点击资源时，仅搜索已启用的 18+ 点播源，未命中也不再回退搜常规源。
 */
object AdultRecommendPolicy {
    const val ADULT_ONLY_SEARCH_SCOPE = "__adult_only__"
    val ADULT_RECOMMEND_SOURCES: Set<String> = setOf("hg-rank", "javranking", "javbus")

    fun isAdultRecommendSource(source: String): Boolean = source in ADULT_RECOMMEND_SOURCES

    fun hasEnabledAdultVodSource(
        sources: List<SourceConfig>,
        disabledVodKeys: Set<String>,
    ): Boolean = sources.any { it.isAdult && !disabledVodKeys.contains(it.key) }

    fun canShowAdultBoards(
        filterAdult: Boolean,
        hasAdultVodSource: Boolean,
    ): Boolean = !filterAdult && hasAdultVodSource

    fun sanitizeRecommendSource(
        rawSource: String,
        filterAdult: Boolean,
        hasAdultVodSource: Boolean,
    ): String {
        val migrated = if (rawSource == "dmm-rank") "javranking" else rawSource
        return if (!canShowAdultBoards(filterAdult, hasAdultVodSource) && isAdultRecommendSource(migrated)) {
            "hot-list"
        } else {
            migrated
        }
    }

    fun buildSearchSourcePlan(
        targetSources: List<SourceConfig>,
        preferAdultSources: Boolean,
        filterAdult: Boolean,
    ): SearchSourcePlan {
        if (!preferAdultSources || filterAdult) {
            return SearchSourcePlan(primarySources = targetSources)
        }
        val adultSources = targetSources.filter { it.isAdult }
        return if (adultSources.isNotEmpty()) {
            SearchSourcePlan(
                primarySources = adultSources,
                isAdultPriority = true,
            )
        } else {
            SearchSourcePlan(primarySources = targetSources)
        }
    }
}

@Immutable
@Serializable
data class RecommendItem(
    val id: String = "",
    val title: String = "",
    val cover: String = "",
    val rating: String? = null,
    val isTv: Boolean? = null,
    val searchKeyword: String? = null,
)

@Serializable
data class RecommendListResponse(
    val items: List<RecommendItem> = emptyList(),
)

@Immutable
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

@Immutable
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

@Immutable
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

@Immutable
@Serializable
data class EpgProgram(
    val channelId: String = "",
    val start: Long = 0L,
    val stop: Long = 0L,
    val title: String = "",
    val desc: String? = null,
)

@Immutable
@Serializable
data class LiveEpgResponse(
    val channelId: String = "",
    val current: EpgProgram? = null,
    val next: EpgProgram? = null,
    val programs: List<EpgProgram> = emptyList(),
)

// ==================== VOD ====================

@Immutable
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

@Immutable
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

@Immutable
@Serializable
data class PlayRouteTarget(
    val flag: String = "",
    val url: String = "",
)

@Immutable
@Serializable
data class EpisodeItem(
    val url: String = "",
    val name: String? = null,
    val flag: String? = null,      // TVBox 主播放线路名（供 playerContent(flag, id) 使用）
    val altTargets: List<PlayRouteTarget> = emptyList(), // 同一集在其它线路下的备用 (flag, id)
)

@Immutable
@Serializable
data class PlayRouteGroup(
    val flag: String = "",
    val episodes: List<EpisodeItem> = emptyList(),
)

@Immutable
@Serializable
data class VideoDetail(
    val episodes: List<String> = emptyList(),
    val episodeItems: List<EpisodeItem>? = null,
    val videoInfo: VideoInfo = VideoInfo(),
    val routes: List<PlayRouteGroup> = emptyList(),
    val selectedRouteIndex: Int = 0,
) {
    fun normalizedEpisodes(): List<EpisodeItem> {
        val routeEps = routes.getOrNull(selectedRouteIndex)?.episodes
        if (!routeEps.isNullOrEmpty()) {
            return routeEps.mapIndexed { idx, ep ->
                EpisodeItem(
                    url = ep.url,
                    name = ep.name?.takeIf { it.isNotBlank() } ?: "第${idx + 1}集",
                    flag = ep.flag ?: routes.getOrNull(selectedRouteIndex)?.flag,
                    altTargets = ep.altTargets,
                )
            }
        }
        if (!episodeItems.isNullOrEmpty()) {
            return episodeItems.mapIndexed { idx, ep ->
                EpisodeItem(
                    url = ep.url,
                    name = ep.name?.takeIf { it.isNotBlank() } ?: "第${idx + 1}集",
                    flag = ep.flag,
                    altTargets = ep.altTargets,
                )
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

@Serializable
data class LocalLiveBackupItem(
    val name: String = "",
    val epg: String? = null,
    val userEdited: Boolean = false,
    val content: String = "",
)

/**
 * 对称配置导入模型：完整还原 LibreTV-Settings v2.0.0（含 TVBox 爬虫源、排序、启用状态、本地 M3U、
 * 直播收藏、全部偏好设置、观看历史、追剧收藏、影片级跳过片头尾与选集顺序偏好、搜索历史及订阅列表）
 * 以及 LibreTV-SourceList / TVBOX 订阅。
 */
data class ImportedConfigBundle(
    val name: String? = null,
    val sources: List<SourceConfig> = emptyList(),
    val liveSources: List<LiveSourceConfig> = emptyList(),
    val selectedVodKeys: Set<String>? = null,
    val disabledVodKeys: Set<String>? = null,
    val vodSourceOrder: List<String>? = null,
    val localLiveFiles: List<LocalLiveBackupItem> = emptyList(),
    val liveFavorites: Set<String>? = null,
    val filterAdult: Boolean? = null,
    val recommendSource: String? = null,
    val fullServerConfig: ServerConnectionConfig? = null,
    val watchHistory: List<WatchHistoryItem> = emptyList(),
    val vodFavorites: List<VodFavoriteItem> = emptyList(),
    val subscriptions: List<SavedSubscription> = emptyList(),
    val vodSkipIntros: Map<String, Int> = emptyMap(),
    val vodSkipOutros: Map<String, Int> = emptyMap(),
    val vodOrderPrefs: Map<String, VodOrderPreference> = emptyMap(),
    val searchHistory: List<String> = emptyList(),
    val lastLivePlayback: LastLivePlayback? = null,
    val skippedSpiderCount: Int = 0,
)

/** 跨源聚合后的点播影片卡片（同名不同源折叠为一个条目，详情页可一键换源） */
@Immutable
data class VodGroup(
    val groupKey: String,
    val primary: SearchResultItem,
    val variants: List<SearchResultItem>,
) {
    val sourceCount: Int get() = variants.size
}

/** 单个点播片源的实时测速结果（含首包延迟、实测速率与预缓存详情） */
@Immutable
data class VodSourceSpeedOutcome(
    val variantKey: String,
    val sourceName: String,
    val ok: Boolean,
    val latencyMs: Int = Int.MAX_VALUE,
    val kbps: Int? = null,
    val detail: VideoDetail? = null,
    val error: String? = null,
    val authRequired: Boolean = false,
) {
    /**
     * 综合排序值（越小越快）：
     * 视频流以「实测下载带宽 kbps」为第一权重，首包延迟仅作温和加权折减，
     * 彻底避免低延迟但仅几十 KB/s 的龟速源排到高速源前面。
     */
    fun rankScore(): Long {
        if (!ok) return if (authRequired) Long.MAX_VALUE - 1 else Long.MAX_VALUE
        val speed = kbps?.takeIf { it > 0 }
        if (speed != null) {
            val latencyFactor = 1.0 + (latencyMs.coerceIn(0, 8000) / 4000.0)
            val effectiveKbps = (speed / latencyFactor).toLong().coerceAtLeast(1L)
            return -effectiveKbps
        }
        return latencyMs.toLong().coerceAtLeast(1L)
    }

    fun formatBadge(): String {
        if (!ok) {
            if (authRequired) return error?.takeIf { it.isNotBlank() } ?: "需扫码"
            return "不可用"
        }
        val speedStr = kbps?.takeIf { it > 0 }?.let { kb ->
            if (kb >= 1000) String.format("%.1fM/s", kb / 1024f) else "${kb}K/s"
        }
        val latStr = if (latencyMs >= 1000) String.format("%.1fs", latencyMs / 1000f) else "${latencyMs}ms"
        return if (speedStr != null) "$speedStr · $latStr" else latStr
    }
}

@Immutable
@Serializable
data class WatchHistoryItem(
    val sourceKey: String,
    val sourceName: String,
    val sourceUrl: String? = null,
    val vodId: String,
    val title: String,
    val cover: String? = null,
    val year: String? = null,
    val typeName: String? = null,
    val episodeCount: Int = 0,
    val episodeIndex: Int = 0,
    val episodeName: String = "",
    val routeFlag: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAt: Long = System.currentTimeMillis(),
)

@Immutable
@Serializable
data class VodOrderPreference(
    val episodeDescending: Boolean = false,
    val playOrderReverse: Boolean = false,
)

@Immutable
@Serializable
data class VodFavoriteItem(
    val sourceKey: String,
    val sourceName: String,
    val sourceUrl: String? = null,
    val vodId: String,
    val title: String,
    val cover: String? = null,
    val year: String? = null,
    val remarks: String? = null,
    val addedAt: Long = System.currentTimeMillis(),
    val knownEpisodeCount: Int = 0,
    val latestEpisodeNumber: Int = 0,
    val latestEpisodeName: String? = null,
    val lastWatchedEpisodeIndex: Int = -1,
    val lastWatchedEpisodeNumber: Int = 0,
    val lastWatchedEpisodeName: String? = null,
    val hasUpdate: Boolean = false,
    val newEpisodeCount: Int = 0,
    val pinned: Boolean = false,
    val lastCheckedAt: Long = 0L,
    val updatedAt: Long = 0L,
) {
    fun identityKey(): String = "${sourceKey}::${vodId}"
}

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

@Immutable
@Serializable
data class DownloadTask(
    val id: String,
    val title: String,
    val episodeName: String,
    val cover: String = "",
    val sourceName: String = "",
    val sourceKey: String = "",
    val vodId: String = "",
    val episodeIndex: Int = -1,
    val episodeUrl: String = "",
    val episodeFlag: String? = null,
    val rawUrl: String,
    val headers: Map<String, String> = emptyMap(),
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
@Immutable
data class VodSourceHealthOutcome(
    val key: String,
    val ok: Boolean,
    val ms: Int = 0,
    val count: Int? = null,
    val error: String? = null,
)
