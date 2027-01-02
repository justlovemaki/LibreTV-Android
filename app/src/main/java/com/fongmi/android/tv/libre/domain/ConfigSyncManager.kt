package com.fongmi.android.tv.libre.domain

import com.fongmi.android.tv.libre.data.local.SettingsStore
import com.fongmi.android.tv.libre.data.model.ImportedConfigBundle
import com.fongmi.android.tv.libre.data.model.LastLivePlayback
import com.fongmi.android.tv.libre.data.model.LivePlaylistResponse
import com.fongmi.android.tv.libre.data.model.LiveSourceConfig
import com.fongmi.android.tv.libre.data.model.SavedSubscription
import com.fongmi.android.tv.libre.data.model.ServerConnectionConfig
import com.fongmi.android.tv.libre.data.model.SourceConfig
import com.fongmi.android.tv.libre.data.model.VodFavoriteItem
import com.fongmi.android.tv.libre.data.model.VodOrderPreference
import com.fongmi.android.tv.libre.data.model.WatchHistoryItem
import com.fongmi.android.tv.libre.data.remote.M3uAndCmsParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement

/**
 * 配置导入/导出统一管理器（Facade + Single Source of Truth）：
 * - 统一收口远程订阅、JSON 粘贴/文件导入、本地 M3U 持久化导入的去重合并逻辑；
 * - 导出与导入 100% 对称兼容 LibreTV Web `LibreTV-Settings` v2.0.0 格式
 *   （含 customAPIs、selectedKeys、liveSubscriptions、liveFavorites、yellowFilter、recommendSource、viewingHistory）。
 */
class ConfigSyncManager(
    private val store: SettingsStore,
) {
    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    data class MergeSummary(
        val addedVod: Int,
        val addedLive: Int,
        val addedFavs: Int,
        val addedVodFavs: Int = 0,
        val addedHistory: Int,
        val addedSubs: Int = 0,
        val restoredPrefs: Boolean,
        val skippedSpiders: Int = 0,
    ) {
        fun toUserMessage(): String = buildString {
            if (addedVod == 0 && addedLive == 0 && addedFavs == 0 && addedVodFavs == 0 && addedHistory == 0 && addedSubs == 0 && !restoredPrefs && skippedSpiders > 0) {
                append("未导入可用源：该 TVBox 配置含 $skippedSpiders 个不兼容爬虫源")
                return@buildString
            }
            append("导入成功：新增 $addedVod 个点播源，$addedLive 个直播源")
            if (addedSubs > 0) append("，$addedSubs 条订阅")
            if (addedVodFavs > 0) append("，$addedVodFavs 部追剧收藏")
            if (addedFavs > 0) append("，$addedFavs 个频道收藏")
            if (addedHistory > 0) append("，$addedHistory 条历史")
            if (restoredPrefs) append("，已还原全部设置与影片记忆")
            if (skippedSpiders > 0) append("（已跳过 $skippedSpiders 个不兼容爬虫源）")
        }
    }

    data class SubscriptionSyncSummary(
        val subscription: SavedSubscription,
        val isNew: Boolean,
        val addedVod: Int,
        val updatedVod: Int,
        val removedVod: Int,
        val addedLive: Int,
        val updatedLive: Int,
        val removedLive: Int,
        val skippedEdited: Int = 0,
        val skippedSpiders: Int = 0,
    ) {
        fun toUserMessage(): String = buildString {
            if (isNew) {
                append("订阅「${subscription.name}」导入成功：")
                val parts = mutableListOf<String>()
                if (addedVod > 0) parts.add("新增 $addedVod 个点播源")
                if (updatedVod > 0) parts.add("更新 $updatedVod 个点播源")
                if (addedLive > 0) parts.add("新增 $addedLive 个直播源")
                if (updatedLive > 0) parts.add("更新 $updatedLive 个直播源")
                if (parts.isEmpty()) {
                    append("共 ${subscription.vodCount} 个点播源，${subscription.liveCount} 个直播源（均已存在）")
                } else {
                    append(parts.joinToString("，"))
                }
            } else {
                append("已刷新「${subscription.name}」：")
                val parts = mutableListOf<String>()
                if (addedVod > 0) parts.add("新增 $addedVod 个点播")
                if (updatedVod > 0) parts.add("更新 $updatedVod 个点播")
                if (removedVod > 0) parts.add("移除 $removedVod 个下架点播")
                if (addedLive > 0) parts.add("新增 $addedLive 个直播")
                if (updatedLive > 0) parts.add("更新 $updatedLive 个直播")
                if (removedLive > 0) parts.add("移除 $removedLive 个下架直播")
                if (parts.isEmpty()) {
                    append("已是最新（点播 ${subscription.vodCount} / 直播 ${subscription.liveCount}）")
                } else {
                    append(parts.joinToString("，"))
                }
            }
            if (skippedEdited > 0) append("（已保留 $skippedEdited 个手动编辑源）")
            if (skippedSpiders > 0) append("（已跳过 $skippedSpiders 个暂不支持的爬虫源）")
        }
    }

    companion object {
        private val backupPrettyJson = Json {
            prettyPrint = true
            encodeDefaults = true
        }

        fun buildSettingsJson(
            serverConfig: ServerConnectionConfig,
            recommendSource: String,
            allVodSources: List<SourceConfig>,
            disabledVodKeys: Set<String>,
            allLiveSources: List<LiveSourceConfig>,
            favoriteChannels: Set<String>,
            watchHistory: List<WatchHistoryItem>,
            vodFavorites: List<VodFavoriteItem> = emptyList(),
            savedSubscriptions: List<SavedSubscription> = emptyList(),
            vodSourceOrder: List<String> = emptyList(),
            vodSkipIntros: Map<String, Int> = emptyMap(),
            vodSkipOutros: Map<String, Int> = emptyMap(),
            vodOrderPrefs: Map<String, VodOrderPreference> = emptyMap(),
            searchHistory: List<String> = emptyList(),
            lastLivePlayback: LastLivePlayback? = null,
            localM3uReader: (String) -> String? = { null },
        ): String {
            val exportableLive = allLiveSources.filter {
                it.origin != "default" && !it.url.startsWith(SettingsStore.LOCAL_M3U_SCHEME)
            }
            val localLiveSources = allLiveSources.filter {
                it.url.startsWith(SettingsStore.LOCAL_M3U_SCHEME)
            }

            val customApisArr = buildJsonArray {
                allVodSources.forEach { s ->
                    add(buildJsonObject {
                        put("key", JsonPrimitive(s.key))
                        put("name", JsonPrimitive(s.name))
                        put("url", JsonPrimitive(s.url))
                        if (!s.detail.isNullOrBlank()) put("detail", JsonPrimitive(s.detail))
                        if (s.isAdult) put("isAdult", JsonPrimitive(true))
                        put("origin", JsonPrimitive(s.origin))
                        if (s.type != 1) put("type", JsonPrimitive(s.type))
                        if (!s.spider.isNullOrBlank()) put("spider", JsonPrimitive(s.spider))
                        if (!s.spiderApi.isNullOrBlank()) put("spiderApi", JsonPrimitive(s.spiderApi))
                        if (!s.ext.isNullOrBlank()) put("ext", JsonPrimitive(s.ext))
                        if (!s.groupName.isNullOrBlank()) put("groupName", JsonPrimitive(s.groupName))
                        if (s.userEdited) put("userEdited", JsonPrimitive(true))
                    })
                }
            }
            val selectedKeysArr = buildJsonArray {
                allVodSources.filterNot { disabledVodKeys.contains(it.key) }.forEach { s ->
                    add(JsonPrimitive(s.key))
                }
            }
            val liveSubsArr = buildJsonArray {
                exportableLive.forEach { s ->
                    add(buildJsonObject {
                        put("url", JsonPrimitive(s.url))
                        put("name", JsonPrimitive(s.name))
                        if (!s.epg.isNullOrBlank()) put("epg", JsonPrimitive(s.epg))
                        if (s.userEdited) put("userEdited", JsonPrimitive(true))
                        put("fromSubscriptions", buildJsonArray {})
                    })
                }
            }
            val liveSelectedArr = buildJsonArray {
                exportableLive.forEach { s -> add(JsonPrimitive(s.url)) }
            }
            val liveFavsArr = buildJsonArray {
                favoriteChannels.forEach { u -> add(JsonPrimitive(u)) }
            }

            val zustandSnapshot = buildJsonObject {
                put("state", buildJsonObject {
                    put("customAPIs", customApisArr)
                    put("selectedKeys", selectedKeysArr)
                    put("liveSubscriptions", liveSubsArr)
                    put("liveSelectedUrls", liveSelectedArr)
                    put("liveFavorites", liveFavsArr)
                    put("yellowFilter", JsonPrimitive(serverConfig.filterAdult))
                    put("recommendSource", JsonPrimitive(recommendSource))
                })
                put("version", JsonPrimitive(9))
            }

            val historyArr = buildJsonArray {
                watchHistory.forEach { h ->
                    add(buildJsonObject {
                        put("id", JsonPrimitive("${h.sourceKey}_${h.vodId}"))
                        put("sourceKey", JsonPrimitive(h.sourceKey))
                        put("sourceCode", JsonPrimitive(h.sourceKey))
                        put("sourceName", JsonPrimitive(h.sourceName))
                        if (!h.sourceUrl.isNullOrBlank()) put("sourceUrl", JsonPrimitive(h.sourceUrl))
                        put("vodId", JsonPrimitive(h.vodId))
                        put("vod_id", JsonPrimitive(h.vodId))
                        put("title", JsonPrimitive(h.title))
                        if (!h.cover.isNullOrBlank()) put("pic", JsonPrimitive(h.cover))
                        if (!h.year.isNullOrBlank()) put("year", JsonPrimitive(h.year))
                        if (!h.typeName.isNullOrBlank()) put("typeName", JsonPrimitive(h.typeName))
                        if (h.episodeCount > 0) put("episodeCount", JsonPrimitive(h.episodeCount))
                        put("episodeIndex", JsonPrimitive(h.episodeIndex))
                        if (h.episodeName.isNotBlank()) put("episodeName", JsonPrimitive(h.episodeName))
                        if (!h.routeFlag.isNullOrBlank()) put("routeFlag", JsonPrimitive(h.routeFlag))
                        put("playbackPosition", JsonPrimitive(h.positionMs / 1000))
                        put("positionMs", JsonPrimitive(h.positionMs))
                        if (h.durationMs > 0L) put("durationMs", JsonPrimitive(h.durationMs))
                        put("timestamp", JsonPrimitive(h.updatedAt))
                    })
                }
            }

            val vodFavoritesArr = buildJsonArray {
                vodFavorites.forEach { f ->
                    add(buildJsonObject {
                        put("sourceKey", JsonPrimitive(f.sourceKey))
                        put("sourceName", JsonPrimitive(f.sourceName))
                        if (!f.sourceUrl.isNullOrBlank()) put("sourceUrl", JsonPrimitive(f.sourceUrl))
                        put("vodId", JsonPrimitive(f.vodId))
                        put("title", JsonPrimitive(f.title))
                        if (!f.cover.isNullOrBlank()) put("cover", JsonPrimitive(f.cover))
                        if (!f.year.isNullOrBlank()) put("year", JsonPrimitive(f.year))
                        if (!f.remarks.isNullOrBlank()) put("remarks", JsonPrimitive(f.remarks))
                        put("addedAt", JsonPrimitive(f.addedAt))
                        put("knownEpisodeCount", JsonPrimitive(f.knownEpisodeCount))
                        if (f.latestEpisodeNumber > 0) put("latestEpisodeNumber", JsonPrimitive(f.latestEpisodeNumber))
                        if (!f.latestEpisodeName.isNullOrBlank()) put("latestEpisodeName", JsonPrimitive(f.latestEpisodeName))
                        put("lastWatchedEpisodeIndex", JsonPrimitive(f.lastWatchedEpisodeIndex))
                        if (f.lastWatchedEpisodeNumber > 0) put("lastWatchedEpisodeNumber", JsonPrimitive(f.lastWatchedEpisodeNumber))
                        if (!f.lastWatchedEpisodeName.isNullOrBlank()) put("lastWatchedEpisodeName", JsonPrimitive(f.lastWatchedEpisodeName))
                        put("hasUpdate", JsonPrimitive(f.hasUpdate))
                        put("newEpisodeCount", JsonPrimitive(f.newEpisodeCount))
                        put("pinned", JsonPrimitive(f.pinned))
                        put("lastCheckedAt", JsonPrimitive(f.lastCheckedAt))
                        put("updatedAt", JsonPrimitive(f.updatedAt))
                    })
                }
            }

            val subscriptionsArr = buildJsonArray {
                savedSubscriptions.forEach { sub ->
                    add(buildJsonObject {
                        put("id", JsonPrimitive(sub.id))
                        put("name", JsonPrimitive(sub.name))
                        put("url", JsonPrimitive(sub.url))
                        put("vodUrls", buildJsonArray { sub.vodUrls.forEach { add(JsonPrimitive(it)) } })
                        put("liveUrls", buildJsonArray { sub.liveUrls.forEach { add(JsonPrimitive(it)) } })
                        put("vodCount", JsonPrimitive(sub.vodCount))
                        put("liveCount", JsonPrimitive(sub.liveCount))
                        put("syncLiveSources", JsonPrimitive(sub.syncLiveSources))
                        if (sub.ignoredVodUrls.isNotEmpty()) {
                            put("ignoredVodUrls", buildJsonArray { sub.ignoredVodUrls.forEach { add(JsonPrimitive(it)) } })
                        }
                        if (sub.ignoredLiveUrls.isNotEmpty()) {
                            put("ignoredLiveUrls", buildJsonArray { sub.ignoredLiveUrls.forEach { add(JsonPrimitive(it)) } })
                        }
                        put("createdAt", JsonPrimitive(sub.createdAt))
                        put("lastSyncedAt", JsonPrimitive(sub.lastSyncedAt))
                    })
                }
            }

            val localLiveFilesArr = buildJsonArray {
                localLiveSources.forEach { src ->
                    val rawM3u = localM3uReader(src.url)
                    if (!rawM3u.isNullOrBlank()) {
                        add(buildJsonObject {
                            put("name", JsonPrimitive(src.name))
                            if (!src.epg.isNullOrBlank()) put("epg", JsonPrimitive(src.epg))
                            if (src.userEdited) put("userEdited", JsonPrimitive(true))
                            put("content", JsonPrimitive(rawM3u))
                        })
                    }
                }
            }

            val androidFullState = buildJsonObject {
                put("disabledVodKeys", buildJsonArray { disabledVodKeys.forEach { add(JsonPrimitive(it)) } })
                if (vodSourceOrder.isNotEmpty()) {
                    put("vodSourceOrder", buildJsonArray { vodSourceOrder.forEach { add(JsonPrimitive(it)) } })
                }
                if (localLiveFilesArr.isNotEmpty()) {
                    put("localLiveFiles", localLiveFilesArr)
                }
                put("serverConfig", backupPrettyJson.encodeToJsonElement(serverConfig.copy(recommendSource = recommendSource)))
                if (vodSkipIntros.isNotEmpty()) {
                    put("vodSkipIntros", buildJsonObject { vodSkipIntros.forEach { (k, v) -> put(k, JsonPrimitive(v)) } })
                }
                if (vodSkipOutros.isNotEmpty()) {
                    put("vodSkipOutros", buildJsonObject { vodSkipOutros.forEach { (k, v) -> put(k, JsonPrimitive(v)) } })
                }
                if (vodOrderPrefs.isNotEmpty()) {
                    put("vodOrderPrefs", buildJsonObject {
                        vodOrderPrefs.forEach { (k, pref) ->
                            put(k, buildJsonObject {
                                put("episodeDescending", JsonPrimitive(pref.episodeDescending))
                                put("playOrderReverse", JsonPrimitive(pref.playOrderReverse))
                            })
                        }
                    })
                }
                if (searchHistory.isNotEmpty()) {
                    put("searchHistory", buildJsonArray { searchHistory.forEach { add(JsonPrimitive(it)) } })
                }
                if (lastLivePlayback != null && (lastLivePlayback.sourceUrl.isNotBlank() || lastLivePlayback.channelUrl.isNotBlank())) {
                    put("lastLivePlayback", buildJsonObject {
                        put("sourceUrl", JsonPrimitive(lastLivePlayback.sourceUrl))
                        put("channelUrl", JsonPrimitive(lastLivePlayback.channelUrl))
                    })
                }
            }

            val root = buildJsonObject {
                put("name", JsonPrimitive("LibreTV-Settings"))
                put("time", JsonPrimitive(System.currentTimeMillis().toString()))
                put("cfgVer", JsonPrimitive("2.0.0"))
                put("data", buildJsonObject {
                    put("libretv-settings", JsonPrimitive(zustandSnapshot.toString()))
                    put("viewingHistory", JsonPrimitive(historyArr.toString()))
                    if (vodFavorites.isNotEmpty()) {
                        put("vodFavorites", JsonPrimitive(vodFavoritesArr.toString()))
                    }
                    if (savedSubscriptions.isNotEmpty()) {
                        put("subscriptions", JsonPrimitive(subscriptionsArr.toString()))
                    }
                    put("androidFullState", JsonPrimitive(androidFullState.toString()))
                })
            }
            return backupPrettyJson.encodeToString(JsonObject.serializer(), root)
        }

        fun normalizeSubscriptionUrl(url: String): String = url.trim().trimEnd('/').lowercase()

        /** 提取 TVBox 爬虫源的稳定站点标识（如 tvbox-py://py_porn），避免 spider/ext 哈希变动导致误判为新源 */
        fun tvBoxSiteIdentity(url: String): String? {
            val norm = SettingsStore.normalizeVodUrl(url)
            val prefix = when {
                norm.startsWith("tvbox://") -> "tvbox://"
                norm.startsWith("tvbox-py://") -> "tvbox-py://"
                norm.startsWith("tvbox-js://") -> "tvbox-js://"
                else -> return null
            }
            val rest = norm.removePrefix(prefix)
            val siteKey = rest.substringBefore('/').trim()
            return if (siteKey.any { it.isLetterOrDigit() }) "$prefix$siteKey" else null
        }

        fun inferSubscriptionName(rawUrl: String, bundleName: String? = null): String {
            val cleanBundle = bundleName?.trim()?.takeIf {
                it.isNotEmpty() && it != "LibreTV 网页配置导入"
            }
            if (cleanBundle != null) return cleanBundle.take(24)

            val trimmed = rawUrl.trim()
            val lower = trimmed.lowercase()
            when {
                trimmed.contains("饭太硬") || lower.contains("fty") || lower.contains("sss604efuw") -> return "饭太硬"
                trimmed.contains("肥猫") || lower.contains("feimao") -> return "肥猫"
                trimmed.contains("王二小") || lower.contains("wangerxiao") || lower.contains("wex") -> return "王二小"
                trimmed.contains("盒子迷") || lower.contains("hezimi") -> return "盒子迷"
                trimmed.contains("摸鱼") || lower.contains("moyu") -> return "摸鱼儿"
                lower.contains("xhztv") -> return "小盒子"
                lower.contains("liucn") -> return "liucn"
            }

            val uri = runCatching { java.net.URI(trimmed) }.getOrNull()
            val host = uri?.host?.removePrefix("www.")?.removePrefix("new.")?.removePrefix("tvbox.").orEmpty()
            val segments = uri?.path?.split('/')?.filter { it.isNotBlank() }.orEmpty()
            val fileStem = segments.lastOrNull()
                ?.substringBeforeLast('.')
                ?.trim()
                ?.takeIf {
                    it.isNotEmpty() && it.lowercase() !in setOf(
                        "index", "config", "api", "tv", "raw", "main", "master", "json", "sources", "vod", "live",
                    )
                }

            // jsDelivr / GitHub 链接优先提取 仓库名/文件名 或有意义文件名
            if (host.contains("jsdelivr.net") || host.contains("githubusercontent.com") || host.contains("github.com")) {
                val repoSeg = when {
                    host.contains("jsdelivr.net") && segments.size >= 3 && segments[0].equals("gh", true) ->
                        segments[2].substringBefore('@')
                    (host.contains("githubusercontent.com") || host.contains("github.com")) && segments.size >= 2 ->
                        segments[1]
                    else -> null
                }?.trim()?.takeIf { it.isNotEmpty() }
                if (repoSeg != null && fileStem != null &&
                    !repoSeg.equals(fileStem, true) &&
                    !repoSeg.contains(fileStem, true)
                ) {
                    return "$repoSeg/$fileStem".take(24)
                }
                if (repoSeg != null) return repoSeg.take(24)
                if (fileStem != null) return fileStem.take(24)
            }

            if (fileStem != null) return fileStem.take(24)
            val shortHost = host.substringBeforeLast('.').takeIf { it.isNotBlank() } ?: host
            return shortHost.take(20).ifBlank { "远程订阅" }
        }
    }

    /**
     * 远程订阅导入 / 刷新：
     * - 首次导入自动登记到已保存订阅列表；
     * - 刷新时原地更新已有源的 spider/ext/name 等配置（保留 key 与启用状态），新增新源，并自动清理该订阅已下架且不被其他订阅引用的旧源。
     */
    suspend fun syncSubscription(
        subUrl: String,
        bundle: ImportedConfigBundle,
        currentServerConfig: ServerConnectionConfig,
        existingId: String? = null,
        customName: String? = null,
    ): SubscriptionSyncSummary {
        val trimmedUrl = subUrl.trim()
        val normSubUrl = normalizeSubscriptionUrl(trimmedUrl)
        val now = System.currentTimeMillis()

        val savedSubs = store.savedSubscriptionsFlow.first().toMutableList()
        val existingIdx = savedSubs.indexOfFirst { sub ->
            (existingId != null && sub.id == existingId) ||
                normalizeSubscriptionUrl(sub.url) == normSubUrl
        }
        val existingSub = savedSubs.getOrNull(existingIdx)
        val isNew = existingSub == null
        val syncLiveEnabled = existingSub?.syncLiveSources ?: true
        val ignoredVodSet = existingSub?.ignoredVodUrls
            ?.map { SettingsStore.normalizeVodUrl(it) }
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            .orEmpty()
        val ignoredTvBoxSiteIds = ignoredVodSet.mapNotNull { tvBoxSiteIdentity(it) }.toSet()
        val ignoredLiveSet = existingSub?.ignoredLiveUrls
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            .orEmpty()

        val prevVodUrls = existingSub?.vodUrls
            ?.map { SettingsStore.normalizeVodUrl(it) }
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            .orEmpty()
        val prevLiveUrls = existingSub?.liveUrls
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            .orEmpty()

        val otherVodUrls = savedSubs.filterIndexed { idx, _ -> idx != existingIdx }
            .flatMap { it.vodUrls }
            .map { SettingsStore.normalizeVodUrl(it) }
            .toSet()
        val otherLiveUrls = savedSubs.filterIndexed { idx, _ -> idx != existingIdx }
            .flatMap { it.liveUrls }
            .map { it.trim() }
            .toSet()

        // 1. 同步点播源（更新已有 + 新增 + 清理该订阅下架源；跳过用户已手动编辑的源）
        val existingVod = store.customVodSourcesFlow.first().toMutableList()
        val newVodUrlOrder = LinkedHashSet<String>()
        var addedVod = 0
        var updatedVod = 0
        var skippedEdited = 0

        bundle.sources.forEachIndexed { idx, incoming ->
            val norm = SettingsStore.normalizeVodUrl(incoming.url)
            if (norm.isEmpty() || !newVodUrlOrder.add(norm)) return@forEachIndexed
            val incomingSiteId = tvBoxSiteIdentity(norm)
            if (norm in ignoredVodSet || (incomingSiteId != null && incomingSiteId in ignoredTvBoxSiteIds)) {
                return@forEachIndexed
            }
            val matchIdx = existingVod.indexOfFirst { old ->
                val oldNorm = SettingsStore.normalizeVodUrl(old.url)
                oldNorm == norm ||
                    (
                        incomingSiteId != null &&
                            tvBoxSiteIdentity(oldNorm) == incomingSiteId &&
                            (oldNorm in prevVodUrls || (old.spiderApi == incoming.spiderApi && old.groupName == incoming.groupName))
                        ) ||
                    (old.userEdited && incoming.key.isNotBlank() && old.key == incoming.key)
            }
            if (matchIdx >= 0) {
                val old = existingVod[matchIdx]
                if (old.userEdited) {
                    skippedEdited++
                    return@forEachIndexed
                }
                // 即使旧数据尚未带 userEdited 标记，也不覆盖用户已有的名称或把 18+ 降级回常规
                val merged = old.copy(
                    name = old.name.ifBlank { incoming.name },
                    url = incoming.url,
                    detail = incoming.detail ?: old.detail,
                    isAdult = old.isAdult || incoming.isAdult,
                    origin = if (old.origin == "custom" || old.origin == "tvbox") old.origin else if (incoming.origin == "tvbox") "tvbox" else "subscription",
                    type = incoming.type,
                    spider = incoming.spider,
                    spiderApi = incoming.spiderApi,
                    ext = incoming.ext,
                    groupName = incoming.groupName ?: old.groupName,
                )
                if (merged != old) {
                    existingVod[matchIdx] = merged
                    updatedVod++
                }
            } else {
                existingVod.add(
                    incoming.copy(
                        key = incoming.key.ifBlank { "sub_vod_${now}_$idx" },
                        origin = if (incoming.origin == "tvbox") "tvbox" else "subscription",
                    )
                )
                addedVod++
            }
        }

        val staleVodUrls = prevVodUrls - newVodUrlOrder - otherVodUrls
        var removedVod = 0
        val removedVodKeys = mutableSetOf<String>()
        if (staleVodUrls.isNotEmpty()) {
            val iter = existingVod.iterator()
            while (iter.hasNext()) {
                val item = iter.next()
                if (!item.userEdited && SettingsStore.normalizeVodUrl(item.url) in staleVodUrls) {
                    removedVodKeys.add(item.key)
                    iter.remove()
                    removedVod++
                }
            }
        }
        store.saveCustomVodSources(existingVod)

        if (removedVodKeys.isNotEmpty() || (isNew && bundle.selectedVodKeys != null && bundle.sources.isNotEmpty())) {
            val disabled = store.disabledVodKeysFlow.first().toMutableSet()
            disabled.removeAll(removedVodKeys)
            if (isNew && bundle.selectedVodKeys != null && bundle.sources.isNotEmpty()) {
                bundle.sources.forEach { s ->
                    if (s.key.isNotBlank()) {
                        if (bundle.selectedVodKeys.contains(s.key)) disabled.remove(s.key)
                        else disabled.add(s.key)
                    }
                }
            }
            store.saveDisabledVodKeys(disabled)
        }

        // 2. 同步直播源（若订阅关闭了直播源同步则直接跳过；跳过用户手动删除或编辑过的源）
        val newLiveUrlOrder = LinkedHashSet<String>()
        var addedLive = 0
        var updatedLive = 0
        var removedLive = 0

        if (syncLiveEnabled) {
            val existingLive = store.customLiveSourcesFlow.first().toMutableList()
            bundle.liveSources.forEachIndexed { idx, incoming ->
                val norm = incoming.url.trim()
                if (norm.isEmpty() || !newLiveUrlOrder.add(norm)) return@forEachIndexed
                if (norm in ignoredLiveSet) return@forEachIndexed
                val matchIdx = existingLive.indexOfFirst {
                    it.url.trim() == norm ||
                        (it.userEdited && incoming.key.isNotBlank() && it.key == incoming.key)
                }
                if (matchIdx >= 0) {
                    val old = existingLive[matchIdx]
                    if (old.userEdited) {
                        skippedEdited++
                        return@forEachIndexed
                    }
                    val merged = old.copy(
                        name = old.name.ifBlank { incoming.name },
                        epg = old.epg ?: incoming.epg,
                    )
                    if (merged != old) {
                        existingLive[matchIdx] = merged
                        updatedLive++
                    }
                } else {
                    existingLive.add(
                        incoming.copy(
                            key = incoming.key.ifBlank { "sub_live_${now}_$idx" },
                            origin = "subscription",
                        )
                    )
                    addedLive++
                }
            }

            val staleLiveUrls = prevLiveUrls - newLiveUrlOrder - otherLiveUrls
            if (staleLiveUrls.isNotEmpty()) {
                val iter = existingLive.iterator()
                while (iter.hasNext()) {
                    val item = iter.next()
                    if (!item.userEdited && item.url.trim() in staleLiveUrls && !item.url.startsWith(SettingsStore.LOCAL_M3U_SCHEME)) {
                        iter.remove()
                        removedLive++
                    }
                }
            }
            store.saveCustomLiveSources(existingLive)
        }

        // 3. 若订阅本身是 LibreTV-Settings 完整配置，顺带合并收藏/历史/偏好
        if (!bundle.liveFavorites.isNullOrEmpty()) {
            val favs = store.favoriteChannelsFlow.first().toMutableSet()
            favs.addAll(bundle.liveFavorites)
            store.saveFavoriteChannels(favs)
        }
        if (bundle.filterAdult != null || bundle.recommendSource != null) {
            store.saveServerConfig(
                currentServerConfig.copy(
                    filterAdult = bundle.filterAdult ?: currentServerConfig.filterAdult,
                    recommendSource = bundle.recommendSource ?: currentServerConfig.recommendSource,
                )
            )
        }

        // 4. 更新或新增订阅记录
        val resolvedName = customName?.trim()?.takeIf { it.isNotEmpty() }
            ?: existingSub?.name?.trim()?.takeIf { it.isNotEmpty() }
            ?: inferSubscriptionName(trimmedUrl, bundle.name)
        val effectiveLiveUrls = if (syncLiveEnabled) {
            newLiveUrlOrder.filterNot { it in ignoredLiveSet }
        } else {
            emptyList()
        }
        val activeVodUrls = newVodUrlOrder.filterNot { it in ignoredVodSet }
        val record = SavedSubscription(
            id = existingSub?.id?.takeIf { it.isNotBlank() } ?: "sub_${now}_${kotlin.math.abs(normSubUrl.hashCode())}",
            name = resolvedName,
            url = trimmedUrl,
            vodUrls = newVodUrlOrder.toList(),
            liveUrls = if (syncLiveEnabled) newLiveUrlOrder.toList() else existingSub?.liveUrls.orEmpty(),
            vodCount = activeVodUrls.size,
            liveCount = effectiveLiveUrls.size,
            syncLiveSources = syncLiveEnabled,
            ignoredVodUrls = existingSub?.ignoredVodUrls.orEmpty(),
            ignoredLiveUrls = existingSub?.ignoredLiveUrls.orEmpty(),
            createdAt = existingSub?.createdAt ?: now,
            lastSyncedAt = now,
            lastError = null,
        )
        if (existingIdx >= 0) {
            savedSubs[existingIdx] = record
        } else {
            savedSubs.add(0, record)
        }
        store.saveSubscriptions(savedSubs)

        return SubscriptionSyncSummary(
            subscription = record,
            isNew = isNew,
            addedVod = addedVod,
            updatedVod = updatedVod,
            removedVod = removedVod,
            addedLive = addedLive,
            updatedLive = updatedLive,
            removedLive = removedLive,
            skippedEdited = skippedEdited,
            skippedSpiders = bundle.skippedSpiderCount,
        )
    }

    suspend fun markSubscriptionError(id: String, errorMsg: String) {
        val cur = store.savedSubscriptionsFlow.first()
        val next = cur.map { sub ->
            if (sub.id == id) sub.copy(lastError = errorMsg.take(120)) else sub
        }
        store.saveSubscriptions(next)
    }

    /** 记录用户手动删除的点播/直播源，避免后续刷新订阅时被重新拉回 */
    suspend fun markSourcesIgnoredInSubscriptions(
        deletedVodUrls: Collection<String> = emptyList(),
        deletedLiveUrls: Collection<String> = emptyList(),
    ) {
        val normVods = deletedVodUrls.map { SettingsStore.normalizeVodUrl(it) }.filter { it.isNotEmpty() }.toSet()
        val normLives = deletedLiveUrls.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        if (normVods.isEmpty() && normLives.isEmpty()) return

        val cur = store.savedSubscriptionsFlow.first()
        if (cur.isEmpty()) return
        var changed = false
        val next = cur.map { sub ->
            val subVodSet = sub.vodUrls.map { SettingsStore.normalizeVodUrl(it) }.toSet()
            val subTvBoxIds = subVodSet.mapNotNull { tvBoxSiteIdentity(it) }.toSet()
            val subLiveSet = sub.liveUrls.map { it.trim() }.toSet()
            val addVods = normVods.filter {
                it in subVodSet || (tvBoxSiteIdentity(it)?.let { id -> id in subTvBoxIds } == true)
            }
            val addLives = normLives.filter { it in subLiveSet }
            if (addVods.isEmpty() && addLives.isEmpty()) {
                sub
            } else {
                changed = true
                val mergedIgnoredVod = (sub.ignoredVodUrls.map { SettingsStore.normalizeVodUrl(it) } + addVods).distinct()
                val mergedIgnoredLive = (sub.ignoredLiveUrls.map { it.trim() } + addLives).distinct()
                sub.copy(
                    ignoredVodUrls = mergedIgnoredVod,
                    ignoredLiveUrls = mergedIgnoredLive,
                    vodCount = (subVodSet - mergedIgnoredVod.toSet()).size,
                    liveCount = if (sub.syncLiveSources) (subLiveSet - mergedIgnoredLive.toSet()).size else 0,
                )
            }
        }
        if (changed) {
            store.saveSubscriptions(next)
        }
    }

    /** 清理指定订阅独占导入的直播源，并自动关闭该订阅的「同步直播源」开关 */
    suspend fun clearSubscriptionLiveSources(id: String): Int {
        val curSubs = store.savedSubscriptionsFlow.first()
        val target = curSubs.find { it.id == id } ?: return 0
        val otherLiveUrls = curSubs.filterNot { it.id == id }
            .filter { it.syncLiveSources }
            .flatMap { it.liveUrls }
            .map { it.trim() }
            .toSet()
        val toRemove = target.liveUrls.map { it.trim() }.toSet() - otherLiveUrls
        var removed = 0
        if (toRemove.isNotEmpty()) {
            val lives = store.customLiveSourcesFlow.first()
            val kept = lives.filter { item ->
                val drop = !item.userEdited && item.url.trim() in toRemove && !item.url.startsWith(SettingsStore.LOCAL_M3U_SCHEME)
                if (drop) removed++
                !drop
            }
            if (removed > 0) {
                store.saveCustomLiveSources(kept)
            }
        }
        val nextSubs = curSubs.map { sub ->
            if (sub.id == id) sub.copy(syncLiveSources = false, liveUrls = emptyList(), liveCount = 0) else sub
        }
        store.saveSubscriptions(nextSubs)
        return removed
    }

    /** 一键清理全部由订阅导入（且未被用户手动编辑）的直播源，并关闭已有订阅的直播源同步避免刷新拉回 */
    suspend fun clearAllSubscriptionLiveSources(): Int {
        val lives = store.customLiveSourcesFlow.first()
        var removed = 0
        val kept = lives.filter { item ->
            val drop = item.origin == "subscription" && !item.userEdited && !item.url.startsWith(SettingsStore.LOCAL_M3U_SCHEME)
            if (drop) removed++
            !drop
        }
        if (removed > 0) {
            store.saveCustomLiveSources(kept)
        }
        val curSubs = store.savedSubscriptionsFlow.first()
        if (curSubs.isNotEmpty()) {
            store.saveSubscriptions(
                curSubs.map { it.copy(syncLiveSources = false, liveUrls = emptyList(), liveCount = 0) }
            )
        }
        return removed
    }

    /** 更新已保存订阅的名称、链接与同步选项，返回 (更新后的记录, 是否需要自动刷新) */
    suspend fun updateSubscriptionMeta(
        id: String,
        name: String,
        url: String,
        syncLiveSources: Boolean? = null,
        resetIgnored: Boolean = false,
    ): Pair<SavedSubscription, Boolean> {
        val trimmedUrl = url.trim()
        require(trimmedUrl.startsWith("http", ignoreCase = true)) { "请输入有效的 http(s) 订阅链接" }
        val cur = store.savedSubscriptionsFlow.first()
        val target = cur.find { it.id == id } ?: error("未找到该订阅记录")
        val normNext = normalizeSubscriptionUrl(trimmedUrl)
        if (cur.any { it.id != id && normalizeSubscriptionUrl(it.url) == normNext }) {
            error("已存在相同链接的订阅")
        }
        val urlChanged = normalizeSubscriptionUrl(target.url) != normNext
        val nextSyncLive = syncLiveSources ?: target.syncLiveSources
        val reEnabledLive = !target.syncLiveSources && nextSyncLive
        val resolvedName = name.trim().ifBlank { inferSubscriptionName(trimmedUrl) }
        val updated = target.copy(
            name = resolvedName,
            url = trimmedUrl,
            syncLiveSources = nextSyncLive,
            ignoredVodUrls = if (resetIgnored) emptyList() else target.ignoredVodUrls,
            ignoredLiveUrls = if (resetIgnored) emptyList() else target.ignoredLiveUrls,
            liveCount = if (nextSyncLive) target.liveCount else 0,
            lastError = if (urlChanged) null else target.lastError,
        )
        store.saveSubscriptions(cur.map { if (it.id == id) updated else it })
        return updated to (urlChanged || resetIgnored || reEnabledLive)
    }

    /** 删除已保存订阅，可选同步清理该订阅独占导入的点播/直播源，返回 (删除点播数, 删除直播数) */
    suspend fun removeSubscription(id: String, deleteOwnedSources: Boolean): Pair<Int, Int> {
        val cur = store.savedSubscriptionsFlow.first()
        val target = cur.find { it.id == id } ?: return 0 to 0
        val remaining = cur.filterNot { it.id == id }
        store.saveSubscriptions(remaining)

        if (!deleteOwnedSources) return 0 to 0

        val keptVodUrls = remaining.flatMap { it.vodUrls }.map { SettingsStore.normalizeVodUrl(it) }.toSet()
        val keptLiveUrls = remaining.flatMap { it.liveUrls }.map { it.trim() }.toSet()
        val removeVodUrls = target.vodUrls.map { SettingsStore.normalizeVodUrl(it) }.toSet() - keptVodUrls
        val removeLiveUrls = target.liveUrls.map { it.trim() }.toSet() - keptLiveUrls

        var removedVod = 0
        if (removeVodUrls.isNotEmpty()) {
            val vods = store.customVodSourcesFlow.first()
            val removedKeys = mutableSetOf<String>()
            val keptVods = vods.filter { item ->
                val drop = SettingsStore.normalizeVodUrl(item.url) in removeVodUrls
                if (drop) {
                    removedKeys.add(item.key)
                    removedVod++
                }
                !drop
            }
            if (removedVod > 0) {
                store.saveCustomVodSources(keptVods)
                if (removedKeys.isNotEmpty()) {
                    val disabled = store.disabledVodKeysFlow.first() - removedKeys
                    store.saveDisabledVodKeys(disabled)
                }
            }
        }

        var removedLive = 0
        if (removeLiveUrls.isNotEmpty()) {
            val lives = store.customLiveSourcesFlow.first()
            val keptLives = lives.filter { item ->
                val drop = item.url.trim() in removeLiveUrls && !item.url.startsWith(SettingsStore.LOCAL_M3U_SCHEME)
                if (drop) removedLive++
                !drop
            }
            if (removedLive > 0) {
                store.saveCustomLiveSources(keptLives)
            }
        }

        return removedVod to removedLive
    }

    data class LocalM3uImportResult(
        val source: LiveSourceConfig,
        val playlist: LivePlaylistResponse,
    )

    /** 后台线程解析并持久化本地 M3U/M3U8 文件，重进 App 仍可刷新和播放 */
    suspend fun importLocalM3u(rawContent: String, fileName: String?): Result<LocalM3uImportResult> =
        withContext(Dispatchers.Default) {
            runCatching {
                val playlist = M3uAndCmsParser.parseM3u(rawContent, null)
                if (playlist.channels.isEmpty()) error("M3U 文件中未解析到有效频道")
                val displayName = fileName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
                    ?: playlist.name
                    ?: "本地直播列表"
                val localUri = store.saveLocalM3uFile(displayName, rawContent)
                val source = LiveSourceConfig(
                    key = "local_m3u_${System.currentTimeMillis()}",
                    name = "$displayName（本地）",
                    url = localUri,
                    origin = "custom",
                )
                val cur = store.customLiveSourcesFlow.first()
                store.saveCustomLiveSources(listOf(source) + cur)
                LocalM3uImportResult(source = source, playlist = playlist)
            }
        }

    /** 后台线程解析配置 JSON（LibreTV-Settings / SourceList / TVBOX） */
    suspend fun parseConfigJson(rawJson: String): Result<ImportedConfigBundle> =
        withContext(Dispatchers.Default) {
            runCatching { M3uAndCmsParser.parseSubscriptionJson(rawJson) }
        }

    /**
     * 统一合并导入配置包：
     * - 去重合并点播源与直播源
     * - 若包含 `selectedVodKeys`，同步还原点播源的禁用/启用状态
     * - 合并直播收藏、观看历史、成人过滤与推荐源偏好
     */
    suspend fun mergeBundle(
        bundle: ImportedConfigBundle,
        currentServerConfig: ServerConnectionConfig,
        defaultOrigin: String = "subscription",
    ): MergeSummary {
        // 1. 合并点播源（完整保留 CMS 与 TVBox JAR/Py/JS 爬虫源；跳过内置源避免重复写入自定义列表）
        val existingVod = store.customVodSourcesFlow.first().toMutableList()
        val vodUrls = existingVod.map { SettingsStore.normalizeVodUrl(it.url) }.toMutableSet()
        var addedVod = 0
        bundle.sources.forEachIndexed { idx, s ->
            if (s.origin == "default" || SettingsStore.isBuiltinVodUrl(s.url)) return@forEachIndexed
            val norm = SettingsStore.normalizeVodUrl(s.url)
            if (norm.isNotEmpty() && vodUrls.add(norm)) {
                val resolvedOrigin = when (s.origin) {
                    "custom", "tvbox", "subscription" -> s.origin
                    else -> if (s.isSpider) "tvbox" else defaultOrigin
                }
                existingVod.add(
                    s.copy(
                        key = s.key.ifBlank { "imp_vod_${System.currentTimeMillis()}_$idx" },
                        origin = resolvedOrigin,
                    )
                )
                addedVod++
            }
        }
        store.saveCustomVodSources(existingVod)

        // 2. 还原点播源禁用状态与自定义排序
        if (bundle.disabledVodKeys != null) {
            store.saveDisabledVodKeys(bundle.disabledVodKeys)
        } else if (bundle.selectedVodKeys != null && bundle.sources.isNotEmpty()) {
            val disabled = store.disabledVodKeysFlow.first().toMutableSet()
            bundle.sources.forEach { s ->
                if (s.key.isNotBlank()) {
                    if (bundle.selectedVodKeys.contains(s.key)) disabled.remove(s.key)
                    else disabled.add(s.key)
                }
            }
            store.saveDisabledVodKeys(disabled)
        }
        if (!bundle.vodSourceOrder.isNullOrEmpty()) {
            store.saveVodSourceOrder(bundle.vodSourceOrder)
        }

        // 3. 合并直播源（含远程 M3U 与备份中携带的本地 M3U 文件内容）
        val existingLive = store.customLiveSourcesFlow.first().toMutableList()
        val liveUrls = existingLive.map { it.url.trim() }.toMutableSet()
        val existingLocalNames = existingLive
            .filter { it.url.startsWith(SettingsStore.LOCAL_M3U_SCHEME) }
            .map { it.name.trim() }
            .toMutableSet()
        var addedLive = 0
        bundle.liveSources.forEachIndexed { idx, s ->
            val norm = s.url.trim()
            if (norm.isNotEmpty() && liveUrls.add(norm)) {
                existingLive.add(
                    s.copy(
                        key = s.key.ifBlank { "imp_live_${System.currentTimeMillis()}_$idx" },
                        origin = if (s.origin == "custom") "custom" else defaultOrigin,
                    )
                )
                addedLive++
            }
        }
        bundle.localLiveFiles.forEachIndexed { idx, localItem ->
            val label = localItem.name.trim().ifBlank { "本地直播列表" }
            if (localItem.content.isNotBlank() && existingLocalNames.add(label)) {
                val localUri = store.saveLocalM3uFile(label, localItem.content)
                existingLive.add(
                    LiveSourceConfig(
                        key = "local_m3u_${System.currentTimeMillis()}_$idx",
                        name = label,
                        url = localUri,
                        epg = localItem.epg,
                        origin = "custom",
                        userEdited = localItem.userEdited,
                    )
                )
                addedLive++
            }
        }
        store.saveCustomLiveSources(existingLive)

        // 4. 合并直播收藏
        var addedFavs = 0
        if (!bundle.liveFavorites.isNullOrEmpty()) {
            val favs = store.favoriteChannelsFlow.first().toMutableSet()
            bundle.liveFavorites.forEach { url ->
                if (favs.add(url)) addedFavs++
            }
            store.saveFavoriteChannels(favs)
        }

        // 5. 合并观看历史（按 `(sourceKey, vodId)` 精确去重，避免同名不同片互相覆盖）
        var addedHistory = 0
        if (bundle.watchHistory.isNotEmpty()) {
            val existingHist = store.watchHistoryFlow.first()
            val byId = LinkedHashMap<String, WatchHistoryItem>()
            existingHist.forEach { byId["${it.sourceKey}::${it.vodId}"] = it }
            bundle.watchHistory.forEach { item ->
                val itemKey = "${item.sourceKey}::${item.vodId}"
                val prev = byId[itemKey]
                if (prev == null || item.updatedAt > prev.updatedAt) {
                    if (prev == null) addedHistory++
                    byId[itemKey] = item
                }
            }
            store.saveWatchHistory(byId.values.sortedByDescending { it.updatedAt })
        }

        // 5b. 合并追剧收藏（按精确 `(sourceKey::vodId)` 去重，支持同时保留同名不同片；保留较新记录并合并置顶与已知集数）
        var addedVodFavs = 0
        if (bundle.vodFavorites.isNotEmpty()) {
            val existingVodFavs = store.vodFavoritesFlow.first()
            val byFilm = LinkedHashMap<String, VodFavoriteItem>()
            fun favMergeKey(item: VodFavoriteItem): String =
                if (item.sourceKey.isNotBlank() && item.vodId.isNotBlank()) item.identityKey()
                else VodAggregator.normalizeTitle(item.title)
            existingVodFavs.forEach { byFilm[favMergeKey(it)] = it }
            bundle.vodFavorites.forEach { item ->
                val filmKey = favMergeKey(item)
                val prev = byFilm[filmKey]
                if (prev == null) {
                    byFilm[filmKey] = item
                    addedVodFavs++
                } else {
                    val itemTs = maxOf(item.updatedAt, item.addedAt)
                    val prevTs = maxOf(prev.updatedAt, prev.addedAt)
                    val base = if (itemTs > prevTs) item else prev
                    byFilm[filmKey] = base.copy(
                        pinned = prev.pinned || item.pinned,
                        knownEpisodeCount = maxOf(prev.knownEpisodeCount, item.knownEpisodeCount),
                        latestEpisodeNumber = maxOf(prev.latestEpisodeNumber, item.latestEpisodeNumber),
                        lastWatchedEpisodeIndex = maxOf(prev.lastWatchedEpisodeIndex, item.lastWatchedEpisodeIndex),
                        lastWatchedEpisodeNumber = maxOf(prev.lastWatchedEpisodeNumber, item.lastWatchedEpisodeNumber),
                    )
                }
            }
            store.saveVodFavorites(
                byFilm.values.sortedWith(
                    compareByDescending<VodFavoriteItem> { it.hasUpdate }
                        .thenByDescending { it.pinned }
                        .thenByDescending { maxOf(it.updatedAt, it.addedAt) }
                )
            )
        }

        // 6b. 合并已保存的远程订阅列表（按标准化 URL 去重）
        var addedSubs = 0
        if (bundle.subscriptions.isNotEmpty()) {
            val existingSubs = store.savedSubscriptionsFlow.first().toMutableList()
            val seenSubUrls = existingSubs.map { normalizeSubscriptionUrl(it.url) }.toMutableSet()
            bundle.subscriptions.forEach { sub ->
                val norm = normalizeSubscriptionUrl(sub.url)
                if (norm.isNotEmpty() && seenSubUrls.add(norm)) {
                    existingSubs.add(sub)
                    addedSubs++
                }
            }
            store.saveSubscriptions(existingSubs)
        }

        // 6c. 合并影片级独立记忆（跳过片头、跳过片尾、选集正倒序/连播方向）、搜索历史与上次直播频道
        var restoredFilmPrefs = false
        if (bundle.vodSkipIntros.isNotEmpty()) {
            val merged = LinkedHashMap(store.vodSkipIntrosFlow.first())
            merged.putAll(bundle.vodSkipIntros)
            store.saveVodSkipIntros(merged)
            restoredFilmPrefs = true
        }
        if (bundle.vodSkipOutros.isNotEmpty()) {
            val merged = LinkedHashMap(store.vodSkipOutrosFlow.first())
            merged.putAll(bundle.vodSkipOutros)
            store.saveVodSkipOutros(merged)
            restoredFilmPrefs = true
        }
        if (bundle.vodOrderPrefs.isNotEmpty()) {
            val merged = LinkedHashMap(store.vodOrderPrefsFlow.first())
            merged.putAll(bundle.vodOrderPrefs)
            store.saveVodOrderPrefs(merged)
            restoredFilmPrefs = true
        }
        if (bundle.searchHistory.isNotEmpty()) {
            val merged = (bundle.searchHistory + store.searchHistoryFlow.first())
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(SettingsStore.MAX_SEARCH_HISTORY)
            store.saveSearchHistory(merged)
            restoredFilmPrefs = true
        }
        if (bundle.lastLivePlayback != null) {
            store.saveLastLivePlayback(bundle.lastLivePlayback)
            restoredFilmPrefs = true
        }

        // 6. 还原应用偏好（全量 Android 配置优先，兼容 Web 版 filterAdult / recommendSource）
        var restoredPrefs = restoredFilmPrefs || bundle.disabledVodKeys != null || !bundle.vodSourceOrder.isNullOrEmpty()
        if (bundle.fullServerConfig != null) {
            val sc = bundle.fullServerConfig
            val updatedCfg = currentServerConfig.copy(
                fallbackProxyUrl = sc.fallbackProxyUrl,
                filterAdult = sc.filterAdult,
                customEpgUrl = sc.customEpgUrl,
                darkTheme = sc.darkTheme,
                recommendSource = bundle.recommendSource ?: sc.recommendSource,
                enableMultiThreadBuffer = sc.enableMultiThreadBuffer,
                forceTvMode = sc.forceTvMode,
                autoResumeLastLive = sc.autoResumeLastLive,
                skipIntroSec = sc.skipIntroSec,
            )
            store.saveServerConfig(updatedCfg)
            restoredPrefs = true
        } else if (bundle.filterAdult != null || bundle.recommendSource != null) {
            val updatedCfg = currentServerConfig.copy(
                filterAdult = bundle.filterAdult ?: currentServerConfig.filterAdult,
                recommendSource = bundle.recommendSource ?: currentServerConfig.recommendSource,
            )
            store.saveServerConfig(updatedCfg)
            restoredPrefs = true
        }

        return MergeSummary(
            addedVod = addedVod,
            addedLive = addedLive,
            addedFavs = addedFavs,
            addedVodFavs = addedVodFavs,
            addedHistory = addedHistory,
            addedSubs = addedSubs,
            restoredPrefs = restoredPrefs,
            skippedSpiders = bundle.skippedSpiderCount,
        )
    }

    /** 导出全量配置备份 JSON（100% 兼容 LibreTV Web v2.0.0，并完整保存 TVBox 爬虫源、排序、本地 M3U、全部设置及影片级记忆） */
    fun exportSettingsJson(
        serverConfig: ServerConnectionConfig,
        recommendSource: String,
        allVodSources: List<SourceConfig>,
        disabledVodKeys: Set<String>,
        allLiveSources: List<LiveSourceConfig>,
        favoriteChannels: Set<String>,
        watchHistory: List<WatchHistoryItem>,
        vodFavorites: List<VodFavoriteItem> = emptyList(),
        savedSubscriptions: List<SavedSubscription> = emptyList(),
        vodSourceOrder: List<String> = emptyList(),
        vodSkipIntros: Map<String, Int> = emptyMap(),
        vodSkipOutros: Map<String, Int> = emptyMap(),
        vodOrderPrefs: Map<String, VodOrderPreference> = emptyMap(),
        searchHistory: List<String> = emptyList(),
        lastLivePlayback: LastLivePlayback? = null,
    ): String = buildSettingsJson(
        serverConfig = serverConfig,
        recommendSource = recommendSource,
        allVodSources = allVodSources,
        disabledVodKeys = disabledVodKeys,
        allLiveSources = allLiveSources,
        favoriteChannels = favoriteChannels,
        watchHistory = watchHistory,
        vodFavorites = vodFavorites,
        savedSubscriptions = savedSubscriptions,
        vodSourceOrder = vodSourceOrder,
        vodSkipIntros = vodSkipIntros,
        vodSkipOutros = vodSkipOutros,
        vodOrderPrefs = vodOrderPrefs,
        searchHistory = searchHistory,
        lastLivePlayback = lastLivePlayback,
        localM3uReader = { uri -> runCatching { store.readLocalM3uFile(uri) }.getOrNull() },
    )
}
