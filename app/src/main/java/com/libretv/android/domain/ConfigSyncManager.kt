package com.libretv.android.domain

import com.libretv.android.data.local.SettingsStore
import com.libretv.android.data.model.ImportedConfigBundle
import com.libretv.android.data.model.LivePlaylistResponse
import com.libretv.android.data.model.LiveSourceConfig
import com.libretv.android.data.model.ServerConnectionConfig
import com.libretv.android.data.model.SourceConfig
import com.libretv.android.data.model.VodFavoriteItem
import com.libretv.android.data.model.WatchHistoryItem
import com.libretv.android.data.remote.M3uAndCmsParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject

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
        val restoredPrefs: Boolean,
        val skippedSpiders: Int = 0,
    ) {
        fun toUserMessage(): String = buildString {
            if (addedVod == 0 && addedLive == 0 && addedFavs == 0 && addedVodFavs == 0 && addedHistory == 0 && !restoredPrefs && skippedSpiders > 0) {
                append("未导入可用源：该 TVBox 配置含 $skippedSpiders 个 JAR 爬虫源（type=3），暂不支持执行 spider.jar")
                return@buildString
            }
            append("导入成功：新增 $addedVod 个点播源，$addedLive 个直播源")
            if (addedVodFavs > 0) append("，$addedVodFavs 部追剧收藏")
            if (addedFavs > 0) append("，$addedFavs 个频道收藏")
            if (addedHistory > 0) append("，$addedHistory 条历史")
            if (restoredPrefs) append("，已同步偏好设置")
            if (skippedSpiders > 0) append("（已跳过 $skippedSpiders 个 TVBox JAR 爬虫源）")
        }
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
        // 1. 合并点播源
        val existingVod = store.customVodSourcesFlow.first().toMutableList()
        val vodUrls = existingVod.map { it.url.trimEnd('/') }.toMutableSet()
        var addedVod = 0
        bundle.sources.forEachIndexed { idx, s ->
            val norm = s.url.trimEnd('/')
            if (norm.isNotEmpty() && vodUrls.add(norm)) {
                existingVod.add(
                    s.copy(
                        key = s.key.ifBlank { "imp_vod_${System.currentTimeMillis()}_$idx" },
                        origin = if (s.origin == "custom" || s.origin == "tvbox") s.origin else defaultOrigin,
                    )
                )
                addedVod++
            }
        }
        store.saveCustomVodSources(existingVod)

        // 2. 若配置显式携带 selectedKeys，则对称同步禁用列表
        if (bundle.selectedVodKeys != null && bundle.sources.isNotEmpty()) {
            val disabled = store.disabledVodKeysFlow.first().toMutableSet()
            bundle.sources.forEach { s ->
                if (s.key.isNotBlank()) {
                    if (bundle.selectedVodKeys.contains(s.key)) disabled.remove(s.key)
                    else disabled.add(s.key)
                }
            }
            store.saveDisabledVodKeys(disabled)
        }

        // 3. 合并直播源
        val existingLive = store.customLiveSourcesFlow.first().toMutableList()
        val liveUrls = existingLive.map { it.url.trim() }.toMutableSet()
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

        // 5. 合并观看历史（按标准化片名去重，同名不同源合并保留最新一次观看的源与断点）
        var addedHistory = 0
        if (bundle.watchHistory.isNotEmpty()) {
            val existingHist = store.watchHistoryFlow.first()
            val byFilm = LinkedHashMap<String, WatchHistoryItem>()
            existingHist.forEach { byFilm[VodAggregator.normalizeTitle(it.title)] = it }
            bundle.watchHistory.forEach { item ->
                val filmKey = VodAggregator.normalizeTitle(item.title)
                val prev = byFilm[filmKey]
                if (prev == null || item.updatedAt > prev.updatedAt) {
                    if (prev == null) addedHistory++
                    byFilm[filmKey] = item
                }
            }
            store.saveWatchHistory(byFilm.values.sortedByDescending { it.updatedAt })
        }

        // 5b. 合并追剧收藏（按标准化片名去重，保留较新记录并合并置顶与已知集数）
        var addedVodFavs = 0
        if (bundle.vodFavorites.isNotEmpty()) {
            val existingVodFavs = store.vodFavoritesFlow.first()
            val byFilm = LinkedHashMap<String, VodFavoriteItem>()
            existingVodFavs.forEach { byFilm[VodAggregator.normalizeTitle(it.title)] = it }
            bundle.vodFavorites.forEach { item ->
                val filmKey = VodAggregator.normalizeTitle(item.title)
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
                        lastWatchedEpisodeIndex = maxOf(prev.lastWatchedEpisodeIndex, item.lastWatchedEpisodeIndex),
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

        // 6. 还原偏好（filterAdult / recommendSource）
        var restoredPrefs = false
        if (bundle.filterAdult != null || bundle.recommendSource != null) {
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
            restoredPrefs = restoredPrefs,
            skippedSpiders = bundle.skippedSpiderCount,
        )
    }

    /** 导出与 LibreTV Web 完全一致的 LibreTV-Settings v2.0.0 JSON（附带向后兼容的 vodFavorites 追剧清单） */
    fun exportSettingsJson(
        serverConfig: ServerConnectionConfig,
        recommendSource: String,
        allVodSources: List<SourceConfig>,
        disabledVodKeys: Set<String>,
        allLiveSources: List<LiveSourceConfig>,
        favoriteChannels: Set<String>,
        watchHistory: List<WatchHistoryItem>,
        vodFavorites: List<VodFavoriteItem> = emptyList(),
    ): String {
        val exportableLive = allLiveSources.filter {
            it.origin != "default" && !it.url.startsWith(SettingsStore.LOCAL_M3U_SCHEME)
        }

        val customApisArr = buildJsonArray {
            allVodSources.forEach { s ->
                add(buildJsonObject {
                    put("key", JsonPrimitive(s.key))
                    put("name", JsonPrimitive(s.name))
                    put("url", JsonPrimitive(s.url))
                    if (!s.detail.isNullOrBlank()) put("detail", JsonPrimitive(s.detail))
                    if (s.isAdult) put("isAdult", JsonPrimitive(true))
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
                    put("episodeIndex", JsonPrimitive(h.episodeIndex))
                    put("playbackPosition", JsonPrimitive(h.positionMs / 1000))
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
                    if (!f.remarks.isNullOrBlank()) put("remarks", JsonPrimitive(f.remarks))
                    put("addedAt", JsonPrimitive(f.addedAt))
                    put("knownEpisodeCount", JsonPrimitive(f.knownEpisodeCount))
                    if (!f.latestEpisodeName.isNullOrBlank()) put("latestEpisodeName", JsonPrimitive(f.latestEpisodeName))
                    put("lastWatchedEpisodeIndex", JsonPrimitive(f.lastWatchedEpisodeIndex))
                    put("hasUpdate", JsonPrimitive(f.hasUpdate))
                    put("newEpisodeCount", JsonPrimitive(f.newEpisodeCount))
                    put("pinned", JsonPrimitive(f.pinned))
                    put("lastCheckedAt", JsonPrimitive(f.lastCheckedAt))
                    put("updatedAt", JsonPrimitive(f.updatedAt))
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
            })
        }
        return prettyJson.encodeToString(JsonObject.serializer(), root)
    }
}
