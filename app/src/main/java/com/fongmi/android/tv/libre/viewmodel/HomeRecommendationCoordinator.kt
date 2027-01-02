package com.fongmi.android.tv.libre.viewmodel

import com.fongmi.android.tv.libre.data.model.AdultRecommendPolicy
import com.fongmi.android.tv.libre.data.model.DoubanCategories
import com.fongmi.android.tv.libre.data.model.ServerConnectionConfig
import com.fongmi.android.tv.libre.data.remote.LibreTvApiClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 首页多平台推荐与榜单协调器（从 MainViewModel 拆出）：
 * 管理热榜、豆瓣、Bangumi 新番、红果、黄果、JavRank、JavBus 的并发防乱序加载与分页。
 */
internal class HomeRecommendationCoordinator(
    private val scope: CoroutineScope,
    private val apiClient: LibreTvApiClient,
    private val uiState: MutableStateFlow<MainUiState>,
    private val updateServerPreferences: ((ServerConnectionConfig) -> ServerConnectionConfig) -> Unit,
    private val showToast: (String) -> Unit,
) {
    private var recommendJob: Job? = null
    private var recommendMoreJob: Job? = null
    private var recommendRequestSeq: Long = 0L
    private var recommendMoreSeq: Long = 0L

    fun setRecommendSource(source: String) {
        val st = uiState.value
        if (AdultRecommendPolicy.isAdultRecommendSource(source) &&
            !AdultRecommendPolicy.canShowAdultBoards(st.serverConfig.filterAdult, st.hasAdultVodSource)
        ) return
        uiState.update { it.copy(recommendSource = source) }
        updateServerPreferences { it.copy(recommendSource = source) }
        loadRecommendations()
    }

    fun setDoubanFilter(
        type: String = uiState.value.doubanType,
        tag: String = uiState.value.doubanTag,
    ) {
        val normalizedTag = DoubanCategories.normalizeTag(type, tag)
        uiState.update { it.copy(doubanType = type, doubanTag = normalizedTag) }
        loadRecommendations()
    }

    fun setHotListId(id: String) {
        uiState.update { it.copy(hotListId = id) }
        loadRecommendations()
    }

    fun setHongguoRankId(id: String) {
        uiState.update { it.copy(hongguoRankId = id) }
        loadRecommendations()
    }

    fun setHgRankId(id: String) {
        uiState.update { it.copy(hgRankId = id) }
        loadRecommendations()
    }

    fun setJavRankingTabId(id: String) {
        uiState.update { it.copy(javRankingTabId = id) }
        loadRecommendations()
    }

    fun setJavBusTabId(id: String) {
        uiState.update { it.copy(javBusTabId = id) }
        loadRecommendations()
    }

    fun setBangumiWeekday(weekday: Int) {
        val dayItems = uiState.value.bangumiDays.find { it.weekday == weekday }?.items.orEmpty()
        uiState.update { it.copy(bangumiWeekday = weekday, recommendItems = dayItems) }
    }

    fun loadRecommendations() {
        recommendJob?.cancel()
        recommendMoreJob?.cancel()
        val requestSeq = ++recommendRequestSeq
        val st = uiState.value
        val reqSource = st.recommendSource
        val reqDoubanType = st.doubanType
        val reqDoubanTag = DoubanCategories.normalizeTag(reqDoubanType, st.doubanTag)
        val reqHotListId = st.hotListId
        val reqHongguoRankId = st.hongguoRankId
        val reqHgRankId = st.hgRankId
        val reqJavRankingTabId = st.javRankingTabId
        val reqJavBusTabId = st.javBusTabId
        uiState.update {
            it.copy(
                doubanTag = if (reqSource == "douban") reqDoubanTag else it.doubanTag,
                recommendLoading = true,
                recommendLoadingMore = false,
                recommendCanLoadMore = false,
                recommendError = null,
            )
        }
        recommendJob = scope.launch {
            fun isRequestStillCurrent(): Boolean = requestSeq == recommendRequestSeq
            when (reqSource) {
                "douban" -> {
                    apiClient.getDoubanRecommend(
                        config = st.serverConfig,
                        serverVerified = false,
                        type = reqDoubanType,
                        tag = reqDoubanTag,
                        pageStart = 0,
                        pageSize = 30,
                    ).onSuccess { items ->
                        if (!isRequestStillCurrent()) return@onSuccess
                        uiState.update {
                            it.copy(
                                recommendLoading = false,
                                recommendItems = items,
                                recommendCanLoadMore = items.size >= 20,
                            )
                        }
                    }.onFailure { err ->
                        if (!isRequestStillCurrent()) return@onFailure
                        uiState.update { it.copy(recommendLoading = false, recommendError = err.message) }
                    }
                }
                "bangumi" -> {
                    apiClient.getBangumiCalendar(st.serverConfig, false)
                        .onSuccess { days ->
                            if (!isRequestStillCurrent()) return@onSuccess
                            val curWeekday = uiState.value.bangumiWeekday
                            val items = days.find { it.weekday == curWeekday }?.items
                                ?: days.firstOrNull()?.items.orEmpty()
                            uiState.update {
                                it.copy(recommendLoading = false, bangumiDays = days, recommendItems = items)
                            }
                        }
                        .onFailure { err ->
                            if (!isRequestStillCurrent()) return@onFailure
                            uiState.update { it.copy(recommendLoading = false, recommendError = err.message) }
                        }
                }
                "hongguo" -> {
                    apiClient.getHongguoRankList(rankSlug = reqHongguoRankId, page = 1)
                        .onSuccess { items ->
                            if (!isRequestStillCurrent()) return@onSuccess
                            uiState.update {
                                it.copy(
                                    recommendLoading = false,
                                    recommendItems = items,
                                    recommendCanLoadMore = items.size >= 15,
                                )
                            }
                        }
                        .onFailure { err ->
                            if (!isRequestStillCurrent()) return@onFailure
                            uiState.update { it.copy(recommendLoading = false, recommendError = err.message) }
                        }
                }
                "hg-rank" -> {
                    val supportsPaging = reqHgRankId == "videos_hot" || reqHgRankId == "videos_new"
                    apiClient.getHgRankList(rankId = reqHgRankId, page = 1, pageSize = 20)
                        .onSuccess { items ->
                            if (!isRequestStillCurrent()) return@onSuccess
                            uiState.update {
                                it.copy(
                                    recommendLoading = false,
                                    recommendItems = items,
                                    recommendCanLoadMore = supportsPaging && items.size >= 15,
                                )
                            }
                        }
                        .onFailure { err ->
                            if (!isRequestStillCurrent()) return@onFailure
                            uiState.update { it.copy(recommendLoading = false, recommendError = err.message) }
                        }
                }
                "javranking" -> {
                    apiClient.getJavRankingList(tabId = reqJavRankingTabId, offset = 0, limit = 24)
                        .onSuccess { items ->
                            if (!isRequestStillCurrent()) return@onSuccess
                            uiState.update {
                                it.copy(
                                    recommendLoading = false,
                                    recommendItems = items,
                                    recommendCanLoadMore = items.size >= 24,
                                )
                            }
                        }
                        .onFailure { err ->
                            if (!isRequestStillCurrent()) return@onFailure
                            uiState.update { it.copy(recommendLoading = false, recommendError = err.message) }
                        }
                }
                "javbus" -> {
                    apiClient.getJavBusList(tabId = reqJavBusTabId)
                        .onSuccess { items ->
                            if (!isRequestStillCurrent()) return@onSuccess
                            uiState.update {
                                it.copy(
                                    recommendLoading = false,
                                    recommendItems = items,
                                    recommendCanLoadMore = false,
                                )
                            }
                        }
                        .onFailure { err ->
                            if (!isRequestStillCurrent()) return@onFailure
                            uiState.update { it.copy(recommendLoading = false, recommendError = err.message) }
                        }
                }
                else -> {
                    apiClient.getHotList(st.serverConfig, false, reqHotListId)
                        .onSuccess { items ->
                            if (!isRequestStillCurrent()) return@onSuccess
                            uiState.update { it.copy(recommendLoading = false, recommendItems = items) }
                        }
                        .onFailure { err ->
                            if (!isRequestStillCurrent()) return@onFailure
                            uiState.update { it.copy(recommendLoading = false, recommendError = err.message) }
                        }
                }
            }
        }
    }

    fun loadMoreRecommendations() {
        val st = uiState.value
        val isDouban = st.recommendSource == "douban"
        val isHongguo = st.recommendSource == "hongguo"
        val isHgPaged = st.recommendSource == "hg-rank" && (st.hgRankId == "videos_hot" || st.hgRankId == "videos_new")
        val isJavRanking = st.recommendSource == "javranking"
        if ((!isDouban && !isHongguo && !isHgPaged && !isJavRanking) || st.recommendLoading || st.recommendLoadingMore || !st.recommendCanLoadMore) return
        val baseSeq = recommendRequestSeq
        val moreSeq = ++recommendMoreSeq
        val reqDoubanType = st.doubanType
        val reqDoubanTag = DoubanCategories.normalizeTag(reqDoubanType, st.doubanTag)
        val reqHongguoRankId = st.hongguoRankId
        val reqHgRankId = st.hgRankId
        val reqJavRankingTabId = st.javRankingTabId
        val nextStart = st.recommendItems.size
        val nextPage20 = (st.recommendItems.size / 20) + 1
        if (isHongguo && nextPage20 > 5) {
            uiState.update { it.copy(recommendCanLoadMore = false) }
            return
        }
        recommendMoreJob?.cancel()
        uiState.update { it.copy(recommendLoadingMore = true) }
        recommendMoreJob = scope.launch {
            val result = when {
                isDouban -> apiClient.getDoubanRecommend(
                    config = st.serverConfig,
                    serverVerified = false,
                    type = reqDoubanType,
                    tag = reqDoubanTag,
                    pageStart = nextStart,
                    pageSize = 30,
                )
                isHongguo -> apiClient.getHongguoRankList(
                    rankSlug = reqHongguoRankId,
                    page = nextPage20,
                )
                isJavRanking -> apiClient.getJavRankingList(
                    tabId = reqJavRankingTabId,
                    offset = nextStart,
                    limit = 24,
                )
                else -> apiClient.getHgRankList(rankId = reqHgRankId, page = nextPage20, pageSize = 20)
            }
            result.onSuccess { more ->
                if (baseSeq != recommendRequestSeq || moreSeq != recommendMoreSeq) return@onSuccess
                val cur = uiState.value
                val seen = cur.recommendItems.map { it.id }.toHashSet()
                val appended = more.filter { seen.add(it.id) }
                val hasNext = when {
                    isJavRanking -> appended.isNotEmpty() && more.size >= 24 && (cur.recommendItems.size + appended.size) < 100
                    isHongguo -> appended.isNotEmpty() && more.size >= 15 && nextPage20 < 5
                    else -> appended.isNotEmpty() && more.size >= 15
                }
                uiState.update {
                    it.copy(
                        recommendLoadingMore = false,
                        recommendItems = it.recommendItems + appended,
                        recommendCanLoadMore = hasNext,
                    )
                }
            }.onFailure { err ->
                if (baseSeq != recommendRequestSeq || moreSeq != recommendMoreSeq) return@onFailure
                uiState.update { it.copy(recommendLoadingMore = false) }
                showToast("加载更多失败：${err.message}")
            }
        }
    }
}
