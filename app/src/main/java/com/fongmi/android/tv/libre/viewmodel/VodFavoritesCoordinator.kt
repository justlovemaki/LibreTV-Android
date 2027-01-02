package com.fongmi.android.tv.libre.viewmodel

import com.fongmi.android.tv.libre.data.local.SettingsStore
import com.fongmi.android.tv.libre.data.model.EpisodeItem
import com.fongmi.android.tv.libre.data.model.SearchResultItem
import com.fongmi.android.tv.libre.data.model.SourceConfig
import com.fongmi.android.tv.libre.data.model.VideoDetail
import com.fongmi.android.tv.libre.data.model.VodFavoriteItem
import com.fongmi.android.tv.libre.data.model.WatchHistoryItem
import com.fongmi.android.tv.libre.data.remote.LibreTvApiClient
import com.fongmi.android.tv.libre.domain.VodAggregator
import com.fongmi.android.tv.libre.domain.VodPreferenceResolver
import com.fongmi.android.tv.libre.player.NativeDanmakuRepository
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

    companion object {
        data class FavoriteDisplayProgress(
            val watchedNum: Int,
            val latestNum: Int,
            val diffCount: Int,
            val hasUnwatched: Boolean,
        )

        fun extractLatestFromRemarks(remarks: String?): Int? {
            val s = remarks?.trim().orEmpty()
            if (s.isEmpty()) return null
            Regex("""(?:更新至|更至|连载至|全)\s*第?\s*0*(\d{1,4})\s*[集话話期回]?""").find(s)
                ?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..2000 }?.let { return it }
            Regex("""0*(\d{1,4})\s*[集话話期回]\s*全""").find(s)
                ?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..2000 }?.let { return it }
            Regex("""(?i)(?:更新至|更至)\s*EP?\s*0*(\d{1,4})""").find(s)
                ?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..2000 }?.let { return it }
            return null
        }

        /**
         * 从分集列表中识别真实最新集号与对应分集名：
         * 兼容倒序列表、缺集、夹杂重置版/特别篇/花絮的网盘线路，绝不盲目拿数组长度或最后一项当集号。
         */
        fun resolveLatestEpisodeInfo(
            episodes: List<EpisodeItem>,
            remarks: String?,
            filmTitle: String?,
        ): Pair<Int, String?> {
            var maxNum = 0
            var maxName: String? = null
            for (ep in episodes) {
                val n = NativeDanmakuRepository.extractEpisodeNumberOrNull(ep.name, filmTitle)
                if (n != null && n > maxNum) {
                    maxNum = n
                    maxName = ep.name?.takeIf { it.isNotBlank() }
                }
            }
            if (maxNum > 0) {
                return maxNum to maxName
            }
            val fromRemarks = extractLatestFromRemarks(remarks)
            if (fromRemarks != null && fromRemarks > 0) {
                return fromRemarks to episodes.lastOrNull()?.name?.takeIf { it.isNotBlank() }
            }
            return episodes.size to episodes.lastOrNull()?.name?.takeIf { it.isNotBlank() }
        }

        /**
         * 多线路源统一挑选包含最大真实集号的线路（兼容倒序、缺集与网盘重置版/特别篇混合列表），
         * 确保收藏、同步与追更检查三处拿到完全一致的最新集号。
         */
        fun resolveBestRouteLatestInfo(
            detail: VideoDetail?,
            remarks: String?,
            filmTitle: String?,
        ): Triple<List<EpisodeItem>, Int, String?> {
            if (detail == null) {
                val fromRemarks = extractLatestFromRemarks(remarks) ?: 0
                return Triple(emptyList(), fromRemarks, null)
            }
            val allRouteLists = detail.routes.map { it.episodes }.filter { it.isNotEmpty() }
                .ifEmpty { listOf(detail.normalizedEpisodes()) }
            var bestEps = allRouteLists.firstOrNull().orEmpty()
            var latestNum = 0
            var latestName: String? = null
            for (routeEps in allRouteLists) {
                val (rNum, rName) = resolveLatestEpisodeInfo(routeEps, remarks, filmTitle)
                if (rNum > latestNum || (rNum == latestNum && routeEps.size > bestEps.size)) {
                    latestNum = rNum
                    latestName = rName
                    bestEps = routeEps
                }
            }
            return Triple(bestEps, latestNum, latestName)
        }

        fun resolveWatchedEpisodeNumber(
            episodeName: String?,
            episodeIndex: Int,
            filmTitle: String?,
        ): Int {
            val extracted = NativeDanmakuRepository.extractEpisodeNumberOrNull(episodeName, filmTitle)
            if (extracted != null && extracted > 0) return extracted
            return if (episodeIndex >= 0) episodeIndex + 1 else 0
        }

        /**
         * 统一计算追剧卡片的「看到第几集 / 最新第几集 / 差集」：
         * 直接用真实观看集号对比真实最新集号算差集，首页卡片、弹窗与追更检查三处口径完全一致。
         */
        fun computeDisplayProgress(
            fav: VodFavoriteItem,
            matchedHistory: WatchHistoryItem?,
        ): FavoriteDisplayProgress {
            val histWatchedNum = if (matchedHistory != null) {
                resolveWatchedEpisodeNumber(matchedHistory.episodeName, matchedHistory.episodeIndex, fav.title)
            } else 0
            val favWatchedNum = when {
                fav.lastWatchedEpisodeNumber > 0 -> fav.lastWatchedEpisodeNumber
                !fav.lastWatchedEpisodeName.isNullOrBlank() ->
                    resolveWatchedEpisodeNumber(fav.lastWatchedEpisodeName, fav.lastWatchedEpisodeIndex, fav.title)
                fav.lastWatchedEpisodeIndex >= 0 -> fav.lastWatchedEpisodeIndex + 1
                else -> 0
            }
            val watchedNum = if (histWatchedNum > 0) histWatchedNum else favWatchedNum

            val latestNum = when {
                fav.latestEpisodeNumber > 0 -> fav.latestEpisodeNumber
                !fav.latestEpisodeName.isNullOrBlank() ->
                    NativeDanmakuRepository.extractEpisodeNumberOrNull(fav.latestEpisodeName, fav.title)
                        ?: extractLatestFromRemarks(fav.remarks)
                        ?: fav.knownEpisodeCount
                else -> extractLatestFromRemarks(fav.remarks) ?: fav.knownEpisodeCount
            }.coerceAtLeast(0)

            val diffCount = when {
                latestNum > 0 && watchedNum > 0 -> (latestNum - watchedNum).coerceAtLeast(0)
                watchedNum == 0 && fav.hasUpdate -> fav.newEpisodeCount.coerceAtLeast(0)
                else -> 0
            }
            val hasUnwatched = diffCount > 0 || (watchedNum == 0 && fav.hasUpdate)
            return FavoriteDisplayProgress(
                watchedNum = watchedNum,
                latestNum = latestNum,
                diffCount = diffCount,
                hasUnwatched = hasUnwatched,
            )
        }
    }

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

    /**
     * 按精确身份与已校验同片变体查找观看进度，严格避免「同名不同片」串进度：
     * 1. 优先精确匹配 `(sourceKey, vodId)`；
     * 2. 若提供了经 `VodAggregator` 同片校验的 `variants`，在其内部匹配（支持同片跨源续播）；
     * 3. 仅在明确允许跨源兜底（如追剧收藏原源失效自愈）时，才在「不同 sourceKey 且年份/集数规模不冲突」的前提下兜底。
     */
    fun findHistoryForVod(
        sourceKey: String,
        vodId: String,
        title: String,
        variants: List<SearchResultItem> = emptyList(),
        year: String? = null,
        episodeCount: Int = 0,
        allowCrossSourceTitleFallback: Boolean = false,
    ): WatchHistoryItem? {
        val history = watchHistory.value
        history.find { it.sourceKey == sourceKey && it.vodId == vodId }?.let { return it }

        if (variants.isNotEmpty()) {
            val variantKeys = variants.mapTo(HashSet()) { "${it.sourceKey}::${it.vodId}" }
            history.find { "${it.sourceKey}::${it.vodId}" in variantKeys }?.let { return it }
        }

        if (!allowCrossSourceTitleFallback) return null
        val norm = VodAggregator.normalizeTitle(title)
        if (norm.isBlank()) return null
        val yearRegex = Regex("""(19\d{2}|20\d{2})""")
        val targetYear = year?.let { yearRegex.find(it)?.value?.toIntOrNull() }
        return history.find { h ->
            if (h.sourceKey == sourceKey) return@find false
            if (VodAggregator.normalizeTitle(h.title) != norm) return@find false
            val hYear = h.year?.let { yearRegex.find(it)?.value?.toIntOrNull() }
            if (targetYear != null && hYear != null && kotlin.math.abs(targetYear - hYear) > 1) return@find false
            if (episodeCount > 0 && h.episodeCount > 0) {
                val oneSingleOneMulti = (episodeCount == 1 && h.episodeCount >= 3) || (h.episodeCount == 1 && episodeCount >= 3)
                if (oneSingleOneMulti) return@find false
            }
            true
        }
    }

    fun openVodFromFavorite(fav: VodFavoriteItem) {
        vodFavoriteHealJob?.cancel()

        val matchedHistory = findHistoryForVod(
            sourceKey = fav.sourceKey,
            vodId = fav.vodId,
            title = fav.title,
            year = fav.year,
            episodeCount = fav.knownEpisodeCount,
            allowCrossSourceTitleFallback = true,
        )
        matchedHistory?.routeFlag?.takeIf { it.isNotBlank() }?.let { onSetPreferredRouteFlag(it) }
        val resumeEp = matchedHistory?.episodeIndex ?: fav.lastWatchedEpisodeIndex.takeIf { it >= 0 } ?: -1
        val resumePos = if (matchedHistory != null && matchedHistory.positionMs > 3_000L) matchedHistory.positionMs else -1L

        // 仅当真实观看集号已追平或超过真实最新集号时才清除更新标记；仍有差集则保留
        val prog = computeDisplayProgress(fav, matchedHistory)
        val caughtUpAlready = prog.latestNum > 0 && prog.watchedNum > 0 && prog.diffCount == 0
        if (caughtUpAlready && (fav.hasUpdate || fav.newEpisodeCount > 0)) {
            val targetIdKey = fav.identityKey()
            scope.launch {
                val updated = vodFavorites.value.map { item ->
                    if (item.identityKey() == targetIdKey) {
                        item.copy(hasUpdate = false, newEpisodeCount = 0)
                    } else item
                }
                store.saveVodFavorites(updated)
            }
        }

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
        val st = uiState.value
        val item = st.selectedVodItem ?: return
        val detail = st.currentVodDetail
        val variants = st.vodSourceVariants
        val title = detail?.videoInfo?.title?.takeIf { it.isNotBlank() } ?: item.name
        val year = detail?.videoInfo?.year?.takeIf { it.isNotBlank() } ?: item.year
        val activeEps = detail?.normalizedEpisodes().orEmpty()
        val curEp = st.currentEpisodeIndex
        val curEpName = activeEps.getOrNull(curEp)?.name
        val remarks = detail?.videoInfo?.remarks ?: item.remarks
        val (bestEps, latestNum, latestName) = resolveBestRouteLatestInfo(detail, remarks, title)
        val watchedNum = resolveWatchedEpisodeNumber(curEpName, curEp, title)
        val diff = if (latestNum > 0 && watchedNum > 0) (latestNum - watchedNum).coerceAtLeast(0) else 0
        val now = System.currentTimeMillis()
        scope.launch {
            val cur = vodFavorites.value
            val exists = cur.any {
                VodPreferenceResolver.matchesSameWorkFavorite(it, item.sourceKey, item.vodId, variants)
            }
            if (exists) {
                store.saveVodFavorites(
                    cur.filterNot {
                        VodPreferenceResolver.matchesSameWorkFavorite(it, item.sourceKey, item.vodId, variants)
                    }
                )
                showToast("已取消追剧收藏")
            } else {
                val added = VodFavoriteItem(
                    sourceKey = item.sourceKey,
                    sourceName = item.sourceName,
                    sourceUrl = item.sourceUrl ?: allVodSources.value.find { it.key == item.sourceKey }?.url,
                    vodId = item.vodId,
                    title = title,
                    cover = detail?.videoInfo?.cover ?: item.pic,
                    year = year,
                    remarks = remarks,
                    addedAt = now,
                    knownEpisodeCount = bestEps.size,
                    latestEpisodeNumber = latestNum,
                    latestEpisodeName = latestName,
                    lastWatchedEpisodeIndex = curEp.coerceAtLeast(-1),
                    lastWatchedEpisodeNumber = watchedNum,
                    lastWatchedEpisodeName = curEpName,
                    hasUpdate = diff > 0,
                    newEpisodeCount = diff,
                    pinned = false,
                    lastCheckedAt = if (bestEps.isNotEmpty()) now else 0L,
                    updatedAt = now,
                )
                store.saveVodFavorites(listOf(added) + cur)
                showToast("已加入追剧收藏")
            }
        }
    }

    fun removeVodFavorite(favoriteKey: String, displayTitle: String = "") {
        scope.launch {
            val cur = vodFavorites.value
            val next = cur.filterNot { it.identityKey() == favoriteKey }
            val finalList = if (next.size != cur.size || displayTitle.isBlank()) {
                next
            } else {
                val norm = VodAggregator.normalizeTitle(displayTitle)
                cur.filterNot { VodAggregator.normalizeTitle(it.title) == norm }
            }
            store.saveVodFavorites(finalList)
            showToast("已移除追剧收藏")
        }
    }

    fun togglePinVodFavorite(favoriteKey: String, displayTitle: String = "") {
        scope.launch {
            var pinnedNow = false
            var matched = false
            val updated = vodFavorites.value.map { item ->
                if (item.identityKey() == favoriteKey) {
                    matched = true
                    pinnedNow = !item.pinned
                    item.copy(pinned = pinnedNow)
                } else item
            }
            if (!matched) return@launch
            store.saveVodFavorites(updated)
            val label = displayTitle.ifBlank { favoriteKey }
            showToast(if (pinnedNow) "已置顶《$label》" else "已取消置顶《$label》")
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
        val variants = uiState.value.vodSourceVariants
        val cur = vodFavorites.value
        val target = cur.find {
            VodPreferenceResolver.matchesSameWorkFavorite(it, item.sourceKey, item.vodId, variants)
        } ?: return
        val targetKey = target.identityKey()

        val activeEps = detail.normalizedEpisodes()
        val now = System.currentTimeMillis()
        val resolvedUrl = item.sourceUrl ?: allVodSources.value.find { it.key == item.sourceKey }?.url ?: target.sourceUrl
        val newCover = detail.videoInfo.cover?.takeIf { it.isNotBlank() } ?: item.pic?.takeIf { it.isNotBlank() } ?: target.cover
        val newYear = detail.videoInfo.year?.takeIf { it.isNotBlank() } ?: item.year?.takeIf { it.isNotBlank() } ?: target.year
        val newRemarks = detail.videoInfo.remarks?.takeIf { it.isNotBlank() } ?: item.remarks?.takeIf { it.isNotBlank() } ?: target.remarks
        val (bestEps, resolvedLatestNum, resolvedLatestName) = resolveBestRouteLatestInfo(detail, newRemarks, title)
        val newCount = if (bestEps.isNotEmpty()) bestEps.size else target.knownEpisodeCount
        val finalLatestNum = if (resolvedLatestNum > 0) resolvedLatestNum else target.latestEpisodeNumber
        val finalLatestName = resolvedLatestName ?: target.latestEpisodeName

        val newWatchedIdx = if (episodeIndex >= 0) episodeIndex else target.lastWatchedEpisodeIndex
        val newWatchedName = activeEps.getOrNull(episodeIndex)?.name?.takeIf { it.isNotBlank() } ?: target.lastWatchedEpisodeName
        val newWatchedNum = if (episodeIndex >= 0) {
            resolveWatchedEpisodeNumber(newWatchedName, episodeIndex, title)
        } else {
            target.lastWatchedEpisodeNumber
        }
        val prevLatestNum = target.latestEpisodeNumber.takeIf { it > 0 } ?: target.knownEpisodeCount
        val discoveredMore = prevLatestNum > 0 && finalLatestNum > prevLatestNum
        val diff = if (finalLatestNum > 0 && newWatchedNum > 0) (finalLatestNum - newWatchedNum).coerceAtLeast(0) else 0
        val nextHasUpdate = when {
            finalLatestNum > 0 && newWatchedNum > 0 -> diff > 0
            discoveredMore -> true
            clearUpdateFlag && finalLatestNum <= 0 -> false
            else -> target.hasUpdate
        }
        val nextNewCount = when {
            !nextHasUpdate -> 0
            finalLatestNum > 0 && newWatchedNum > 0 -> diff
            discoveredMore -> (finalLatestNum - prevLatestNum).coerceAtLeast(1)
            else -> target.newEpisodeCount
        }

        val updatedItem = target.copy(
            sourceKey = item.sourceKey,
            sourceName = item.sourceName,
            sourceUrl = resolvedUrl,
            vodId = item.vodId,
            cover = newCover,
            year = newYear,
            remarks = newRemarks,
            knownEpisodeCount = newCount,
            latestEpisodeNumber = finalLatestNum,
            latestEpisodeName = finalLatestName,
            lastWatchedEpisodeIndex = newWatchedIdx,
            lastWatchedEpisodeNumber = newWatchedNum,
            lastWatchedEpisodeName = newWatchedName,
            hasUpdate = nextHasUpdate,
            newEpisodeCount = nextNewCount,
            lastCheckedAt = if (bestEps.isNotEmpty()) now else target.lastCheckedAt,
            updatedAt = if (discoveredMore) now else target.updatedAt,
        )
        if (updatedItem == target) return
        scope.launch {
            val latest = vodFavorites.value
            store.saveVodFavorites(
                latest.map { if (it.identityKey() == targetKey) updatedItem else it }
            )
        }
    }

    fun syncFavoriteWatchedIndex(
        sourceKey: String,
        vodId: String,
        variantKeys: Set<String>,
        episodeIndex: Int,
        episodeName: String? = null,
    ) {
        if (episodeIndex < 0 || sourceKey.isBlank() || vodId.isBlank()) return
        val exactKey = VodPreferenceResolver.vodKey(sourceKey, vodId)
        val cur = vodFavorites.value
        val target = cur.find { it.identityKey() == exactKey || it.identityKey() in variantKeys } ?: return
        val targetKey = target.identityKey()
        val watchedNum = resolveWatchedEpisodeNumber(episodeName, episodeIndex, target.title)
        val latestNum = target.latestEpisodeNumber.takeIf { it > 0 }
            ?: NativeDanmakuRepository.extractEpisodeNumberOrNull(target.latestEpisodeName, target.title)
            ?: extractLatestFromRemarks(target.remarks)
            ?: target.knownEpisodeCount
        val diff = if (latestNum > 0 && watchedNum > 0) (latestNum - watchedNum).coerceAtLeast(0) else 0
        val nextHasUpdate = diff > 0
        val nextNewCount = diff
        val cleanEpName = episodeName?.takeIf { it.isNotBlank() } ?: target.lastWatchedEpisodeName
        if (target.lastWatchedEpisodeIndex == episodeIndex &&
            target.lastWatchedEpisodeNumber == watchedNum &&
            target.lastWatchedEpisodeName == cleanEpName &&
            target.hasUpdate == nextHasUpdate &&
            target.newEpisodeCount == nextNewCount
        ) return
        val updatedItem = target.copy(
            lastWatchedEpisodeIndex = episodeIndex,
            lastWatchedEpisodeNumber = watchedNum,
            lastWatchedEpisodeName = cleanEpName,
            hasUpdate = nextHasUpdate,
            newEpisodeCount = nextNewCount,
        )
        scope.launch {
            val latest = vodFavorites.value
            store.saveVodFavorites(
                latest.map { if (it.identityKey() == targetKey) updatedItem else it }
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

    fun checkVodFavoritesUpdates(force: Boolean = true, singleFavoriteKey: String? = null) {
        val currentFavs = vodFavorites.value
        if (currentFavs.isEmpty()) {
            if (force) showToast("暂无追剧收藏")
            return
        }
        if (uiState.value.vodFavoritesChecking) {
            if (force && singleFavoriteKey == null) {
                vodFavoritesCheckJob?.cancel()
                uiState.update { it.copy(vodFavoritesChecking = false, vodFavoritesCheckProgress = "") }
                showToast("已停止检查追更")
            }
            return
        }

        val now = System.currentTimeMillis()
        val cooldownMs = 30L * 60L * 1000L
        val targetFavTitle = singleFavoriteKey?.let { key ->
            currentFavs.find { it.identityKey() == key }?.title
        }
        val spiderMgr = apiClient.tvBoxSpiderManager

        val candidates = currentFavs.filter { fav ->
            val matchTarget = singleFavoriteKey == null || fav.identityKey() == singleFavoriteKey
            if (!matchTarget) return@filter false
            // 尚未记录真实最新集号的旧收藏记录跳过冷却期，启动即补齐最新集数
            val needsLatestMigration = fav.latestEpisodeNumber <= 0
            if (!force && singleFavoriteKey == null && !needsLatestMigration && (now - fav.lastCheckedAt) < cooldownMs) return@filter false
            val src = resolveSourceForFavorite(fav) ?: return@filter false
            // detailContent 查集数无需播放扫码，仅跳过已明确触发扫码阻塞的源（支持玩偶哥哥等网盘站正常追更！）
            !src.isSpider || spiderMgr?.isSourceAuthRequired(src.key) != true
        }

        if (candidates.isEmpty()) {
            if (force || singleFavoriteKey != null) {
                showToast(if (singleFavoriteKey != null) "当前片源暂不支持自动追更检查" else "暂无可检查的追剧源")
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
                vodFavoritesCheckProgress = if (singleFavoriteKey != null) "正在检查更新..." else "检查追更 0/$total",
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
                                        vodFavoritesCheckProgress = if (singleFavoriteKey != null) "正在检查更新..." else "检查追更 $done/$total"
                                    )
                                }
                                if (detail == null) return@withPermit null

                                val favIdKey = fav.identityKey()
                                val newRemarks = detail.videoInfo.remarks?.takeIf { it.isNotBlank() } ?: fav.remarks
                                val newCover = detail.videoInfo.cover?.takeIf { it.isNotBlank() } ?: fav.cover
                                val newYear = detail.videoInfo.year?.takeIf { it.isNotBlank() } ?: fav.year
                                val (bestEps, latestNum, latestName) = resolveBestRouteLatestInfo(detail, newRemarks, fav.title)
                                val newCount = bestEps.size
                                val finalLatestNum = if (latestNum > 0) latestNum else fav.latestEpisodeNumber
                                val finalLatestName = latestName ?: fav.latestEpisodeName
                                val hist = findHistoryForVod(
                                    sourceKey = fav.sourceKey,
                                    vodId = fav.vodId,
                                    title = fav.title,
                                    year = newYear,
                                    episodeCount = newCount,
                                    allowCrossSourceTitleFallback = true,
                                )
                                val watchedIdx = hist?.episodeIndex ?: fav.lastWatchedEpisodeIndex
                                val watchedName = hist?.episodeName?.takeIf { it.isNotBlank() } ?: fav.lastWatchedEpisodeName
                                val watchedNum = when {
                                    hist != null -> resolveWatchedEpisodeNumber(hist.episodeName, hist.episodeIndex, fav.title)
                                    fav.lastWatchedEpisodeNumber > 0 -> fav.lastWatchedEpisodeNumber
                                    !fav.lastWatchedEpisodeName.isNullOrBlank() ->
                                        resolveWatchedEpisodeNumber(fav.lastWatchedEpisodeName, fav.lastWatchedEpisodeIndex, fav.title)
                                    fav.lastWatchedEpisodeIndex >= 0 -> fav.lastWatchedEpisodeIndex + 1
                                    else -> 0
                                }
                                val checkTime = System.currentTimeMillis()
                                val prevLatestNum = fav.latestEpisodeNumber.takeIf { it > 0 } ?: fav.knownEpisodeCount

                                val diff = if (finalLatestNum > 0 && watchedNum > 0) {
                                    (finalLatestNum - watchedNum).coerceAtLeast(0)
                                } else 0

                                val hasUpd: Boolean
                                val newEpCnt: Int
                                var updAt = fav.updatedAt
                                if (finalLatestNum > 0 && watchedNum > 0) {
                                    // 精准按「最新集号 - 已看集号」计算差集
                                    hasUpd = diff > 0
                                    newEpCnt = diff
                                    if (hasUpd) {
                                        if (finalLatestNum > prevLatestNum) updAt = checkTime
                                        updatedCount.incrementAndGet()
                                    }
                                } else if (prevLatestNum > 0 && finalLatestNum > prevLatestNum) {
                                    hasUpd = true
                                    newEpCnt = finalLatestNum - prevLatestNum
                                    updAt = checkTime
                                    updatedCount.incrementAndGet()
                                } else {
                                    hasUpd = fav.hasUpdate
                                    newEpCnt = fav.newEpisodeCount
                                }

                                favIdKey to fav.copy(
                                    cover = newCover,
                                    year = newYear,
                                    remarks = newRemarks,
                                    knownEpisodeCount = if (newCount > 0) newCount else fav.knownEpisodeCount,
                                    latestEpisodeNumber = finalLatestNum,
                                    latestEpisodeName = finalLatestName,
                                    lastWatchedEpisodeIndex = watchedIdx,
                                    lastWatchedEpisodeNumber = watchedNum,
                                    lastWatchedEpisodeName = watchedName,
                                    hasUpdate = hasUpd,
                                    newEpisodeCount = newEpCnt,
                                    lastCheckedAt = checkTime,
                                    updatedAt = updAt,
                                )
                            }
                        }
                    }.awaitAll()
                }
                results.filterNotNull().forEach { (idKey, patched) ->
                    patchMap[idKey] = patched
                }
                if (patchMap.isNotEmpty()) {
                    val latest = vodFavorites.value
                    val merged = latest.map { item ->
                        patchMap[item.identityKey()] ?: item
                    }
                    store.saveVodFavorites(merged)
                }
                val foundUpdates = updatedCount.get()
                if (force || singleFavoriteKey != null) {
                    showToast(
                        when {
                            singleFavoriteKey != null && foundUpdates > 0 -> "《${targetFavTitle.orEmpty()}》发现新集更新！"
                            singleFavoriteKey != null -> "《${targetFavTitle.orEmpty()}》已是最新剧集"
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
