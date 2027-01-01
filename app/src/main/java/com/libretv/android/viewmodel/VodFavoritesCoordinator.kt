package com.libretv.android.viewmodel

import com.libretv.android.data.local.SettingsStore
import com.libretv.android.data.model.SearchResultItem
import com.libretv.android.data.model.SourceConfig
import com.libretv.android.data.model.VideoDetail
import com.libretv.android.data.model.VodFavoriteItem
import com.libretv.android.data.model.WatchHistoryItem
import com.libretv.android.data.remote.LibreTvApiClient
import com.libretv.android.domain.VodAggregator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

/**
 * 追剧收藏与追更检查协调器（从 MainViewModel 拆出）：
 * 管理追剧增删置顶、观看进度同步、失效自愈换源与后台并发追更检测。
 */
internal class VodFavoritesCoordinator(
    private val scope: CoroutineScope,
    private val apiClient: LibreTvApiClient,
    private val store: SettingsStore,
    private val uiState: MutableStateFlow<MainUiState>,
    private val allVodSources: StateFlow<List<SourceConfig>>,
    private val disabledVodKeys: StateFlow<Set<String>>,
    private val vodFavorites: StateFlow<List<VodFavoriteItem>>,
    private val watchHistory: StateFlow<List<WatchHistoryItem>>,
    private val showToast: (String) -> Unit,
    private val onSwitchToVodTab: () -> Unit,
    private val onOpenVodDetail: (
        item: SearchResultItem,
        resumeEpisode: Int,
        resumePositionMs: Long,
        variants: List<SearchResultItem>?,
        respectExistingSource: Boolean,
    ) -> Unit,
    private val onFallbackSearchTitle: (String) -> Unit,
    private val onSetPreferredRouteFlag: (String) -> Unit,
) {
    private var vodFavoritesCheckJob: Job? = null
    private var vodFavoriteHealJob: Job? = null
    private var hasAutoCheckedFavorites: Boolean = false

    fun resolveSourceForFavorite(fav: VodFavoriteItem): SourceConfig? {
        val all = allVodSources.value
        all.find { it.key == fav.sourceKey }?.let { return it }
        val normFavUrl = fav.sourceUrl?.let { SettingsStore.normalizeVodUrl(it) }.orEmpty()
        if (normFavUrl.isNotEmpty()) {
            all.find { SettingsStore.normalizeVodUrl(it.url) == normFavUrl }?.let { return it }
            if (fav.sourceUrl!!.startsWith("http", ignoreCase = true)) {
                return SourceConfig(
                    key = fav.sourceKey,
                    name = fav.sourceName,
                    url = fav.sourceUrl,
                )
            }
        }
        return null
    }

    fun findHistoryForTitle(sourceKey: String, vodId: String, title: String): WatchHistoryItem? {
        val history = watchHistory.value
        history.find { it.sourceKey == sourceKey && it.vodId == vodId }?.let { return it }
        val norm = VodAggregator.normalizeTitle(title)
        if (norm.isBlank()) return null
        return history.find { VodAggregator.normalizeTitle(it.title) == norm }
    }

    fun openVodFromFavorite(fav: VodFavoriteItem) {
        vodFavoriteHealJob?.cancel()

        if (fav.hasUpdate || fav.newEpisodeCount > 0) {
            val norm = VodAggregator.normalizeTitle(fav.title)
            scope.launch {
                val updated = vodFavorites.value.map { item ->
                    if (VodAggregator.normalizeTitle(item.title) == norm) {
                        item.copy(hasUpdate = false, newEpisodeCount = 0)
                    } else item
                }
                store.saveVodFavorites(updated)
            }
        }

        val matchedHistory = findHistoryForTitle(fav.sourceKey, fav.vodId, fav.title)
        matchedHistory?.routeFlag?.takeIf { it.isNotBlank() }?.let { onSetPreferredRouteFlag(it) }
        val resumeEp = matchedHistory?.episodeIndex ?: fav.lastWatchedEpisodeIndex.takeIf { it >= 0 } ?: -1
        val resumePos = if (matchedHistory != null && matchedHistory.positionMs > 3_000L) matchedHistory.positionMs else -1L

        val resolvedSource = resolveSourceForFavorite(fav)
        if (resolvedSource == null) {
            openVodFavoriteWithAutoHeal(fav, resumeEp, resumePos)
            return
        }

        onSwitchToVodTab()
        onOpenVodDetail(
            SearchResultItem(
                sourceKey = resolvedSource.key,
                sourceName = resolvedSource.name,
                sourceUrl = resolvedSource.url,
                vodId = fav.vodId,
                name = fav.title,
                pic = fav.cover,
                remarks = fav.remarks,
            ),
            resumeEp,
            resumePos,
            null,
            true,
        )
    }

    private fun openVodFavoriteWithAutoHeal(
        fav: VodFavoriteItem,
        resumeEpisode: Int,
        resumePositionMs: Long,
    ) {
        val disabled = disabledVodKeys.value
        val enabledSources = allVodSources.value.filterNot { disabled.contains(it.key) }
        if (enabledSources.isEmpty()) {
            showToast("原片源已移除且当前无可用点播源")
            return
        }
        showToast("原片源已失效，正在为《${fav.title}》自动匹配新片源...")
        val targetNorm = VodAggregator.normalizeTitle(fav.title)
        val spiderMgr = apiClient.tvBoxSpiderManager
        val sourceMap = enabledSources.associateBy { it.key }
        val cfg = uiState.value.serverConfig

        vodFavoriteHealJob?.cancel()
        vodFavoriteHealJob = scope.launch {
            val found = LinkedHashMap<String, SearchResultItem>()
            var opened = false
            apiClient.searchVodStream(fav.title, enabledSources, cfg, false)
                .catch { /* 忽略单源错误 */ }
                .collect { chunk ->
                    chunk.list.forEach { cand ->
                        if (VodAggregator.normalizeTitle(cand.name) == targetNorm) {
                            val k = "${cand.sourceKey}_${cand.vodId}"
                            if (!found.containsKey(k)) {
                                found[k] = cand
                            }
                        }
                    }
                    if (!opened && found.isNotEmpty()) {
                        val candidate = found.values.firstOrNull { cand ->
                            val src = sourceMap[cand.sourceKey]
                            src?.isSpider != true || spiderMgr?.canProbeSpiderSource(src) == true
                        }
                        if (candidate != null) {
                            opened = true
                            onSwitchToVodTab()
                            showToast("已自动切换至可用片源：${candidate.sourceName}")
                            onOpenVodDetail(
                                candidate,
                                resumeEpisode,
                                resumePositionMs,
                                VodAggregator.findAlternatives(candidate, found.values.toList()),
                                false,
                            )
                        }
                    }
                }

            if (!opened) {
                val fallback = found.values.firstOrNull()
                if (fallback != null) {
                    onSwitchToVodTab()
                    showToast("已自动切换至片源：${fallback.sourceName}")
                    onOpenVodDetail(
                        fallback,
                        resumeEpisode,
                        resumePositionMs,
                        VodAggregator.findAlternatives(fallback, found.values.toList()),
                        false,
                    )
                } else {
                    showToast("未自动匹配到可用片源，已转为全源搜索")
                    onFallbackSearchTitle(fav.title)
                }
            }
        }
    }

    fun toggleCurrentVodFavorite() {
        val item = uiState.value.selectedVodItem ?: return
        val detail = uiState.value.currentVodDetail
        val title = detail?.videoInfo?.title?.takeIf { it.isNotBlank() } ?: item.name
        val norm = VodAggregator.normalizeTitle(title)
        val eps = detail?.normalizedEpisodes().orEmpty()
        val curEp = uiState.value.currentEpisodeIndex
        val now = System.currentTimeMillis()
        scope.launch {
            val cur = vodFavorites.value
            val exists = cur.any { VodAggregator.normalizeTitle(it.title) == norm }
            if (exists) {
                store.saveVodFavorites(cur.filterNot { VodAggregator.normalizeTitle(it.title) == norm })
                showToast("已取消追剧收藏")
            } else {
                val added = VodFavoriteItem(
                    sourceKey = item.sourceKey,
                    sourceName = item.sourceName,
                    sourceUrl = item.sourceUrl ?: allVodSources.value.find { it.key == item.sourceKey }?.url,
                    vodId = item.vodId,
                    title = title,
                    cover = detail?.videoInfo?.cover ?: item.pic,
                    remarks = detail?.videoInfo?.remarks ?: item.remarks,
                    addedAt = now,
                    knownEpisodeCount = eps.size,
                    latestEpisodeName = eps.lastOrNull()?.name,
                    lastWatchedEpisodeIndex = curEp.coerceAtLeast(-1),
                    hasUpdate = false,
                    newEpisodeCount = 0,
                    pinned = false,
                    lastCheckedAt = if (eps.isNotEmpty()) now else 0L,
                    updatedAt = now,
                )
                store.saveVodFavorites(listOf(added) + cur)
                showToast("已加入追剧收藏")
            }
        }
    }

    fun removeVodFavorite(title: String) {
        val norm = VodAggregator.normalizeTitle(title)
        scope.launch {
            store.saveVodFavorites(vodFavorites.value.filterNot { VodAggregator.normalizeTitle(it.title) == norm })
            showToast("已移除追剧收藏")
        }
    }

    fun togglePinVodFavorite(title: String) {
        val norm = VodAggregator.normalizeTitle(title)
        scope.launch {
            var pinnedNow = false
            val updated = vodFavorites.value.map { item ->
                if (VodAggregator.normalizeTitle(item.title) == norm) {
                    pinnedNow = !item.pinned
                    item.copy(pinned = pinnedNow)
                } else item
            }
            store.saveVodFavorites(updated)
            showToast(if (pinnedNow) "已置顶《$title》" else "已取消置顶《$title》")
        }
    }

    fun clearVodFavorites() {
        scope.launch {
            store.saveVodFavorites(emptyList())
            showToast("已清空全部追剧收藏")
        }
    }

    fun syncFavoriteFromActiveVod(
        item: SearchResultItem,
        detail: VideoDetail,
        episodeIndex: Int = -1,
        clearUpdateFlag: Boolean = false,
    ) {
        val title = detail.videoInfo.title?.takeIf { it.isNotBlank() } ?: item.name
        val norm = VodAggregator.normalizeTitle(title)
        if (norm.isBlank()) return
        val cur = vodFavorites.value
        val target = cur.find { VodAggregator.normalizeTitle(it.title) == norm } ?: return

        val eps = detail.normalizedEpisodes()
        val now = System.currentTimeMillis()
        val resolvedUrl = item.sourceUrl ?: allVodSources.value.find { it.key == item.sourceKey }?.url ?: target.sourceUrl
        val newCover = detail.videoInfo.cover?.takeIf { it.isNotBlank() } ?: item.pic?.takeIf { it.isNotBlank() } ?: target.cover
        val newRemarks = detail.videoInfo.remarks?.takeIf { it.isNotBlank() } ?: item.remarks?.takeIf { it.isNotBlank() } ?: target.remarks
        val newCount = if (eps.isNotEmpty()) eps.size else target.knownEpisodeCount
        val newLatestName = eps.lastOrNull()?.name?.takeIf { it.isNotBlank() } ?: target.latestEpisodeName
        val newWatched = if (episodeIndex >= 0) episodeIndex else target.lastWatchedEpisodeIndex

        val updatedItem = target.copy(
            sourceKey = item.sourceKey,
            sourceName = item.sourceName,
            sourceUrl = resolvedUrl,
            vodId = item.vodId,
            cover = newCover,
            remarks = newRemarks,
            knownEpisodeCount = newCount,
            latestEpisodeName = newLatestName,
            lastWatchedEpisodeIndex = newWatched,
            hasUpdate = if (clearUpdateFlag) false else target.hasUpdate,
            newEpisodeCount = if (clearUpdateFlag) 0 else target.newEpisodeCount,
            lastCheckedAt = if (eps.isNotEmpty()) now else target.lastCheckedAt,
        )
        if (updatedItem == target) return
        scope.launch {
            val latest = vodFavorites.value
            store.saveVodFavorites(
                latest.map { if (VodAggregator.normalizeTitle(it.title) == norm) updatedItem else it }
            )
        }
    }

    fun syncFavoriteWatchedIndex(title: String, episodeIndex: Int) {
        if (episodeIndex < 0 || title.isBlank()) return
        val norm = VodAggregator.normalizeTitle(title)
        val cur = vodFavorites.value
        val target = cur.find { VodAggregator.normalizeTitle(it.title) == norm } ?: return
        val caughtUp = target.knownEpisodeCount > 0 && episodeIndex + 1 >= target.knownEpisodeCount
        val nextNewCount = if (caughtUp) 0 else if (target.hasUpdate && target.knownEpisodeCount > 0) {
            (target.knownEpisodeCount - (episodeIndex + 1)).coerceAtLeast(0)
        } else target.newEpisodeCount
        val nextHasUpdate = if (caughtUp || nextNewCount == 0) false else target.hasUpdate
        if (target.lastWatchedEpisodeIndex == episodeIndex &&
            target.hasUpdate == nextHasUpdate &&
            target.newEpisodeCount == nextNewCount
        ) return
        val updatedItem = target.copy(
            lastWatchedEpisodeIndex = episodeIndex,
            hasUpdate = nextHasUpdate,
            newEpisodeCount = nextNewCount,
        )
        scope.launch {
            val latest = vodFavorites.value
            store.saveVodFavorites(
                latest.map { if (VodAggregator.normalizeTitle(it.title) == norm) updatedItem else it }
            )
        }
    }

    fun maybeAutoCheckVodFavorites() {
        if (hasAutoCheckedFavorites) return
        if (vodFavorites.value.isEmpty()) return
        hasAutoCheckedFavorites = true
        scope.launch {
            delay(2_500L)
            if (vodFavorites.value.isNotEmpty() && !uiState.value.vodFavoritesChecking) {
                checkVodFavoritesUpdates(force = false)
            }
        }
    }

    fun checkVodFavoritesUpdates(force: Boolean = true, singleTitle: String? = null) {
        val currentFavs = vodFavorites.value
        if (currentFavs.isEmpty()) {
            if (force) showToast("暂无追剧收藏")
            return
        }
        if (uiState.value.vodFavoritesChecking) {
            if (force && singleTitle == null) {
                vodFavoritesCheckJob?.cancel()
                uiState.update { it.copy(vodFavoritesChecking = false, vodFavoritesCheckProgress = "") }
                showToast("已停止检查追更")
            }
            return
        }

        val now = System.currentTimeMillis()
        val cooldownMs = 3L * 60L * 60L * 1000L
        val targetNorm = singleTitle?.let { VodAggregator.normalizeTitle(it) }
        val spiderMgr = apiClient.tvBoxSpiderManager

        val candidates = currentFavs.filter { fav ->
            val matchTitle = targetNorm == null || VodAggregator.normalizeTitle(fav.title) == targetNorm
            if (!matchTitle) return@filter false
            if (!force && targetNorm == null && (now - fav.lastCheckedAt) < cooldownMs) return@filter false
            val src = resolveSourceForFavorite(fav) ?: return@filter false
            src.isSpider != true || spiderMgr?.canProbeSpiderSource(src) == true
        }

        if (candidates.isEmpty()) {
            if (force || targetNorm != null) {
                showToast(if (targetNorm != null) "当前片源暂不支持自动追更检查" else "暂无可检查的追剧源")
            }
            return
        }

        val total = candidates.size
        val cfg = uiState.value.serverConfig
        val completed = AtomicInteger(0)
        val updatedCount = AtomicInteger(0)

        uiState.update {
            it.copy(
                vodFavoritesChecking = true,
                vodFavoritesCheckProgress = if (targetNorm != null) "正在检查更新..." else "检查追更 0/$total",
            )
        }

        vodFavoritesCheckJob?.cancel()
        vodFavoritesCheckJob = scope.launch {
            try {
                val semaphore = Semaphore(3)
                val patchMap = LinkedHashMap<String, VodFavoriteItem>()
                val results = coroutineScope {
                    candidates.map { fav ->
                        async(Dispatchers.IO) {
                            semaphore.withPermit {
                                val src = resolveSourceForFavorite(fav)
                                val detail = if (src != null) {
                                    withTimeoutOrNull(12_000L) {
                                        apiClient.getVodDetail(fav.vodId, src, cfg, false).getOrNull()
                                    }
                                } else null
                                val done = completed.incrementAndGet()
                                uiState.update {
                                    it.copy(
                                        vodFavoritesCheckProgress = if (targetNorm != null) "正在检查更新..." else "检查追更 $done/$total"
                                    )
                                }
                                if (detail == null) return@withPermit null

                                val norm = VodAggregator.normalizeTitle(fav.title)
                                val eps = detail.normalizedEpisodes()
                                val newCount = eps.size
                                val latestName = eps.lastOrNull()?.name?.takeIf { it.isNotBlank() } ?: fav.latestEpisodeName
                                val newRemarks = detail.videoInfo.remarks?.takeIf { it.isNotBlank() } ?: fav.remarks
                                val newCover = detail.videoInfo.cover?.takeIf { it.isNotBlank() } ?: fav.cover
                                val hist = findHistoryForTitle(fav.sourceKey, fav.vodId, fav.title)
                                val watchedIdx = maxOf(fav.lastWatchedEpisodeIndex, hist?.episodeIndex ?: -1)
                                val checkTime = System.currentTimeMillis()

                                var hasUpd = fav.hasUpdate
                                var newEpCnt = fav.newEpisodeCount
                                var updAt = fav.updatedAt

                                if (fav.knownEpisodeCount > 0 && newCount > fav.knownEpisodeCount) {
                                    val delta = newCount - fav.knownEpisodeCount
                                    val unwatched = if (watchedIdx >= 0) {
                                        (newCount - (watchedIdx + 1)).coerceAtLeast(delta)
                                    } else {
                                        fav.newEpisodeCount + delta
                                    }
                                    hasUpd = true
                                    newEpCnt = unwatched
                                    updAt = checkTime
                                    updatedCount.incrementAndGet()
                                } else if (fav.knownEpisodeCount == 0 && newCount > 0) {
                                    val remarksChanged = !fav.remarks.isNullOrBlank() &&
                                        !newRemarks.isNullOrBlank() &&
                                        fav.remarks.trim() != newRemarks.trim()
                                    if (remarksChanged && watchedIdx >= 0 && newCount > watchedIdx + 1) {
                                        hasUpd = true
                                        newEpCnt = newCount - (watchedIdx + 1)
                                        updAt = checkTime
                                        updatedCount.incrementAndGet()
                                    }
                                } else if (hasUpd && watchedIdx >= 0 && newCount > 0 && watchedIdx + 1 >= newCount) {
                                    hasUpd = false
                                    newEpCnt = 0
                                }

                                norm to fav.copy(
                                    cover = newCover,
                                    remarks = newRemarks,
                                    knownEpisodeCount = if (newCount > 0) newCount else fav.knownEpisodeCount,
                                    latestEpisodeName = latestName,
                                    lastWatchedEpisodeIndex = watchedIdx,
                                    hasUpdate = hasUpd,
                                    newEpisodeCount = newEpCnt,
                                    lastCheckedAt = checkTime,
                                    updatedAt = updAt,
                                )
                            }
                        }
                    }.awaitAll()
                }
                results.filterNotNull().forEach { (norm, patched) ->
                    patchMap[norm] = patched
                }
                if (patchMap.isNotEmpty()) {
                    val latest = vodFavorites.value
                    val merged = latest.map { item ->
                        patchMap[VodAggregator.normalizeTitle(item.title)] ?: item
                    }
                    store.saveVodFavorites(merged)
                }
                val foundUpdates = updatedCount.get()
                if (force || targetNorm != null) {
                    showToast(
                        when {
                            targetNorm != null && foundUpdates > 0 -> "《$singleTitle》发现新集更新！"
                            targetNorm != null -> "《$singleTitle》已是最新剧集"
                            foundUpdates > 0 -> "追更检查完成：发现 $foundUpdates 部剧集更新！"
                            else -> "追更检查完成：全部追剧均已是最新"
                        }
                    )
                } else if (foundUpdates > 0) {
                    showToast("追剧提醒：有 $foundUpdates 部收藏剧集更新了新集")
                }
            } finally {
                uiState.update { it.copy(vodFavoritesChecking = false, vodFavoritesCheckProgress = "") }
            }
        }
    }
}
