package com.fongmi.android.tv.libre.viewmodel

import android.app.Application
import android.os.SystemClock
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fongmi.android.tv.libre.LibreTvApp
import com.fongmi.android.tv.libre.cast.CastDevice
import com.fongmi.android.tv.libre.cast.CastProtocol
import com.fongmi.android.tv.libre.cast.CastUiState
import com.fongmi.android.tv.libre.data.local.SettingsStore
import com.fongmi.android.tv.libre.data.model.AdultRecommendPolicy
import com.fongmi.android.tv.libre.data.model.BangumiCalendarDay
import com.fongmi.android.tv.libre.data.model.DoubanCategories
import com.fongmi.android.tv.libre.data.model.DownloadStatus
import com.fongmi.android.tv.libre.data.model.DownloadTask
import com.fongmi.android.tv.libre.data.model.LastLivePlayback
import com.fongmi.android.tv.libre.data.model.LiveChannel
import com.fongmi.android.tv.libre.data.model.LiveEpgResponse
import com.fongmi.android.tv.libre.data.model.LiveProbeOutcome
import com.fongmi.android.tv.libre.data.model.LiveSourceConfig
import com.fongmi.android.tv.libre.data.model.RecommendItem
import com.fongmi.android.tv.libre.data.model.SavedSubscription
import com.fongmi.android.tv.libre.data.model.SearchResultItem
import com.fongmi.android.tv.libre.data.model.SearchSourcePlan
import com.fongmi.android.tv.libre.data.model.ServerConnectionConfig
import com.fongmi.android.tv.libre.data.model.SourceConfig
import com.fongmi.android.tv.libre.data.model.VideoDetail
import com.fongmi.android.tv.libre.data.model.VodFavoriteItem
import com.fongmi.android.tv.libre.data.model.VodGroup
import com.fongmi.android.tv.libre.data.model.VodOrderPreference
import com.fongmi.android.tv.libre.data.model.VodSourceHealthOutcome
import com.fongmi.android.tv.libre.data.model.VodSourceSpeedOutcome
import com.fongmi.android.tv.libre.data.model.WatchHistoryItem
import com.fongmi.android.tv.libre.domain.PinyinMatcher
import com.fongmi.android.tv.libre.domain.VodAggregator
import com.fongmi.android.tv.libre.domain.VodPreferenceResolver
import com.fongmi.android.tv.libre.player.PlaybackEngine
import com.fongmi.android.tv.libre.server.LanConfigController
import com.fongmi.android.tv.libre.server.WebPushState
import com.fongmi.android.tv.libre.ui.MainDestination
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Calendar
import java.util.concurrent.atomic.AtomicInteger

@Immutable
data class ActivePlayback(
    val title: String,
    val subtitle: String = "",
    val rawUrl: String,
    val playableUrl: String,
    val isLive: Boolean,
    val routeBadge: String,
    val candidates: List<Pair<String, String>> = emptyList(),
    val candidateIndex: Int = 0,
    val isFullscreen: Boolean = false,
    val headers: Map<String, String> = emptyMap(),
)

data class MainUiState(
    val currentTab: MainDestination = MainDestination.HOME,
    // App preferences
    val serverConfig: ServerConnectionConfig = ServerConnectionConfig(),
    val hasAdultVodSource: Boolean = false,

    // Home Recommendations
    val recommendSource: String = "hot-list", // "hot-list" | "douban" | "bangumi" | "hongguo" | "hg-rank" | "javranking" | "javbus"
    val doubanType: String = "movie", // "movie" | "tv"
    val doubanTag: String = "热门",
    val hotListId: String = "douban_movie_weekly",
    val hongguoRankId: String = "hot-drama", // "hot-drama" | "hot-real-drama" | "hot-comic-drama" | "hot-ai-drama"
    val hgRankId: String = "hot", // "hot" | "recommend" | "potential" | "videos_hot" | "videos_new"
    val javRankingTabId: String = "all", // "all" | "recent" | "censored" | "uncensored" | "fc2" | "western"
    val javBusTabId: String = "censored", // "censored" | "uncensored"
    val bangumiWeekday: Int = 1,
    val bangumiDays: List<BangumiCalendarDay> = emptyList(),
    val recommendItems: List<RecommendItem> = emptyList(),
    val recommendLoading: Boolean = false,
    val recommendLoadingMore: Boolean = false,
    val recommendCanLoadMore: Boolean = false,
    val recommendError: String? = null,

    // IPTV
    val selectedLiveSourceUrl: String = "",
    val selectedLiveSourceEpg: String = "",
    val channels: List<LiveChannel> = emptyList(),
    val channelGroups: List<String> = emptyList(),
    val selectedGroup: String = "__all__",
    val channelSearchQuery: String = "",
    val channelFilter: String = "all", // "all" | "available" | "favorites"
    val liveLoading: Boolean = false,
    val liveError: String? = null,
    val probeOutcomes: Map<String, LiveProbeOutcome> = emptyMap(),
    val isProbing: Boolean = false,
    val probeProgressText: String = "",
    val currentChannel: LiveChannel? = null,
    val currentEpg: LiveEpgResponse? = null,

    // VOD
    val vodSearchQuery: String = "",
    val vodSearching: Boolean = false,
    val vodSearchStatus: String = "支持中文或拼音首字母缩写搜索（如 qyn → 庆余年）",
    val vodResults: List<SearchResultItem> = emptyList(),
    val vodSelectedSourceKey: String? = null,
    val vodSearchedScopeKey: String? = null,
    val vodSuggestions: List<String> = emptyList(),
    val vodSuggestLoading: Boolean = false,
    val vodResolvedFromPinyin: String? = null,
    val selectedVodItem: SearchResultItem? = null,
    val vodSourceVariants: List<SearchResultItem> = emptyList(),
    val vodSpeedOutcomes: Map<String, VodSourceSpeedOutcome> = emptyMap(),
    val vodSpeedTesting: Boolean = false,
    val vodSpeedProgress: String = "",
    val vodSourceHealth: Map<String, VodSourceHealthOutcome> = emptyMap(),
    val vodProbingSourceKeys: Set<String> = emptySet(),
    val vodSourceProbing: Boolean = false,
    val vodSourceProbeProgress: String = "",
    val vodDetailLoading: Boolean = false,
    val vodDetailError: String? = null,
    val currentVodDetail: VideoDetail? = null,
    val currentEpisodeIndex: Int = -1,
    val episodeDescending: Boolean = false,   // 选集列表展示顺序：false=正序, true=倒序
    val playOrderReverse: Boolean = false,    // 连播方向：false=向右(+1), true=向左(-1)
    val vodFavoritesChecking: Boolean = false,
    val vodFavoritesCheckProgress: String = "",

    // Active Player, Cast & Navigation
    val playback: ActivePlayback? = null,
    val danmakuEnabled: Boolean = true,
    val danmakuLoading: Boolean = false,
    val danmakuSourceLabel: String? = null,
    val showCastDialog: Boolean = false,
    val hasTabBackStack: Boolean = false,
    val settingsSectionKey: String = "VOD",
    val refreshingSubscriptionIds: Set<String> = emptySet(),
    val refreshingAllSubscriptions: Boolean = false,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as LibreTvApp
    val apiClient = app.apiClient
    private val store = app.settingsStore
    private val configSync = app.configSyncManager
    private val vodSpeedTester = app.vodSpeedTester
    private val castManager = app.castManager
    private val downloadManager = app.downloadManager

    val castState: StateFlow<CastUiState> = castManager.state
    val downloadTasks: StateFlow<List<DownloadTask>> = downloadManager.tasks

    private val _danmakuItems = MutableStateFlow<List<com.fongmi.android.tv.libre.player.DanmakuItem>>(emptyList())
    val danmakuItems: StateFlow<List<com.fongmi.android.tv.libre.player.DanmakuItem>> = _danmakuItems.asStateFlow()
    private var danmakuLoadJob: Job? = null

    private val _uiState = MutableStateFlow(MainUiState(bangumiWeekday = todayWeekday()))
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    /** 独立 Toast 状态流：弹出/消失 Toast 零触发主界面、首页、点播页和直播页重组 */
    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    /** 顶层导航与外壳状态切片（屏蔽各子页高频进度刷新引发的全局重组） */
    val navigationState: StateFlow<NavigationUiState> = _uiState
        .map {
            NavigationUiState(
                currentTab = it.currentTab,
                hasTabBackStack = it.hasTabBackStack,
                showCastDialog = it.showCastDialog,
                darkTheme = it.serverConfig.darkTheme,
                forceTvMode = it.serverConfig.forceTvMode,
                playback = it.playback,
                hasSelectedVodItem = it.selectedVodItem != null,
                ambientCoverRaw = if (it.currentTab == MainDestination.HOME) it.recommendItems.firstOrNull()?.cover else null,
            )
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, NavigationUiState())

    /** 首页专属状态切片（点播测速、IPTV 测活、Toast 均不触发首页重组） */
    val homeUiState: StateFlow<HomeUiState> = _uiState
        .map {
            HomeUiState(
                filterAdult = it.serverConfig.filterAdult,
                hasAdultVodSource = it.hasAdultVodSource,
                recommendSource = it.recommendSource,
                doubanType = it.doubanType,
                doubanTag = it.doubanTag,
                hotListId = it.hotListId,
                hongguoRankId = it.hongguoRankId,
                hgRankId = it.hgRankId,
                javRankingTabId = it.javRankingTabId,
                javBusTabId = it.javBusTabId,
                bangumiWeekday = it.bangumiWeekday,
                bangumiDays = it.bangumiDays,
                recommendItems = it.recommendItems,
                recommendLoading = it.recommendLoading,
                recommendLoadingMore = it.recommendLoadingMore,
                recommendCanLoadMore = it.recommendCanLoadMore,
                recommendError = it.recommendError,
                vodFavoritesChecking = it.vodFavoritesChecking,
                vodFavoritesCheckProgress = it.vodFavoritesCheckProgress,
            )
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState(bangumiWeekday = todayWeekday()))

    /** IPTV 直播页专属状态切片 */
    val iptvUiState: StateFlow<IptvUiState> = _uiState
        .map {
            IptvUiState(
                selectedLiveSourceUrl = it.selectedLiveSourceUrl,
                selectedLiveSourceEpg = it.selectedLiveSourceEpg,
                channels = it.channels,
                channelGroups = it.channelGroups,
                selectedGroup = it.selectedGroup,
                channelSearchQuery = it.channelSearchQuery,
                channelFilter = it.channelFilter,
                liveLoading = it.liveLoading,
                liveError = it.liveError,
                probeOutcomes = it.probeOutcomes,
                isProbing = it.isProbing,
                probeProgressText = it.probeProgressText,
                currentChannel = it.currentChannel,
                currentEpg = it.currentEpg,
                playback = it.playback,
            )
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), IptvUiState())

    /** 设置页专属不可变状态切片（屏蔽首页/点播/直播播放状态变更引发的设置列表重组） */
    val settingsUiState: StateFlow<SettingsUiState> = _uiState
        .map {
            SettingsUiState(
                settingsSectionKey = it.settingsSectionKey,
                serverConfig = it.serverConfig,
                vodSourceHealth = it.vodSourceHealth,
                vodProbingSourceKeys = it.vodProbingSourceKeys,
                vodSourceProbing = it.vodSourceProbing,
                vodSourceProbeProgress = it.vodSourceProbeProgress,
                refreshingSubscriptionIds = it.refreshingSubscriptionIds,
                refreshingAllSubscriptions = it.refreshingAllSubscriptions,
            )
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    /** 点播搜索与详情页专属不可变状态切片 */
    val vodUiState: StateFlow<VodUiState> = _uiState
        .map {
            VodUiState(
                vodSearchQuery = it.vodSearchQuery,
                vodSearching = it.vodSearching,
                vodSearchStatus = it.vodSearchStatus,
                vodResults = it.vodResults,
                vodSelectedSourceKey = it.vodSelectedSourceKey,
                vodSearchedScopeKey = it.vodSearchedScopeKey,
                vodSuggestions = it.vodSuggestions,
                vodSuggestLoading = it.vodSuggestLoading,
                vodResolvedFromPinyin = it.vodResolvedFromPinyin,
                selectedVodItem = it.selectedVodItem,
                vodSourceVariants = it.vodSourceVariants,
                vodSpeedOutcomes = it.vodSpeedOutcomes,
                vodSpeedTesting = it.vodSpeedTesting,
                vodSpeedProgress = it.vodSpeedProgress,
                vodDetailLoading = it.vodDetailLoading,
                vodDetailError = it.vodDetailError,
                currentVodDetail = it.currentVodDetail,
                currentEpisodeIndex = it.currentEpisodeIndex,
                episodeDescending = it.episodeDescending,
                playOrderReverse = it.playOrderReverse,
                recommendItems = it.recommendItems,
                playback = it.playback,
                danmakuEnabled = it.danmakuEnabled,
                danmakuLoading = it.danmakuLoading,
                danmakuSourceLabel = it.danmakuSourceLabel,
            )
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), VodUiState())

    val playbackEngine: PlaybackEngine = PlaybackEngine(
        context = application,
        baseOkHttpClient = apiClient.okHttpClient,
        scope = viewModelScope,
        onAutoFallback = { tryFallbackPlaybackRoute() },
        onAutoSwitchVodSource = { tryAutoFallbackRouteThenSource("播放失败") },
        onVodPlaybackReady = { markCurrentVodSourceReady() },
        onVodEnded = { playNextEpisodeIfAvailable() },
        onVodOutroSkip = { handleVodOutroSkip() },
        onVodProgressPersist = { posMs, durMs -> persistCurrentVodProgress(posMs, durMs) },
    )

    private val lanConfigController: LanConfigController = LanConfigController(
        context = application,
        store = store,
        configSync = configSync,
        apiClient = apiClient,
        hooks = object : LanConfigController.Hooks {
            override fun getRecommendSource(): String = _uiState.value.recommendSource
            override fun getAllVodSources(): List<SourceConfig> = allVodSources.value
            override fun getAllLiveSources(): List<LiveSourceConfig> = allLiveSources.value
            override fun onRecommendSourceUpdated(newSource: String) {
                viewModelScope.launch {
                    val st = _uiState.value
                    val sanitized = AdultRecommendPolicy.sanitizeRecommendSource(
                        rawSource = newSource,
                        filterAdult = st.serverConfig.filterAdult,
                        hasAdultVodSource = st.hasAdultVodSource,
                    )
                    _uiState.update { it.copy(recommendSource = sanitized) }
                    loadRecommendations()
                }
            }
            override fun onLocalM3uImported(source: LiveSourceConfig, rawContent: String) {
                viewModelScope.launch {
                    loadLiveSource(source, force = true)
                }
            }
            override fun onPushDirectPlay(url: String, title: String) {
                viewModelScope.launch { playPushedDirectUrl(url, title) }
            }
            override fun onPushSearch(keyword: String) {
                viewModelScope.launch { searchFromRecommendation(keyword) }
            }
            override fun onPushFavoritePlay(fav: VodFavoriteItem) {
                viewModelScope.launch { openVodFromFavorite(fav) }
            }
            override suspend fun invalidateSpiderCache() {
                app.tvBoxSpiderManager.invalidateSpiderCache()
            }
            override fun showToast(message: String) {
                this@MainViewModel.showToast(message)
            }
        },
    )

    val webPushState: StateFlow<WebPushState> = lanConfigController.state

    fun toggleWebPushServer(enable: Boolean) = lanConfigController.toggleServer(enable)

    fun refreshWebPushNetwork(regeneratePin: Boolean = false) = lanConfigController.refreshNetworkAndPin(regeneratePin)

    fun setWebPushRequirePin(require: Boolean) = lanConfigController.setRequirePin(require)

    val customVodSources: StateFlow<List<SourceConfig>> = store.customVodSourcesFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val vodSourceOrder: StateFlow<List<String>> = store.vodSourceOrderFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val disabledVodKeys: StateFlow<Set<String>> = store.disabledVodKeysFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    val customLiveSources: StateFlow<List<LiveSourceConfig>> = store.customLiveSourcesFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val savedSubscriptions: StateFlow<List<SavedSubscription>> = store.savedSubscriptionsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val favoriteChannels: StateFlow<Set<String>> = store.favoriteChannelsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    /** 点播收藏 / 追剧清单（按精确 `(sourceKey::vodId)` 去重，支持同时收藏同名不同片；按有更新 > 置顶 > 最近更新/收藏排序） */
    val vodFavorites: StateFlow<List<VodFavoriteItem>> = store.vodFavoritesFlow
        .map { list ->
            list.distinctBy { it.identityKey() }
                .sortedWith(
                    compareByDescending<VodFavoriteItem> { it.hasUpdate }
                        .thenByDescending { it.pinned }
                        .thenByDescending { maxOf(it.updatedAt, it.addedAt) }
                )
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** 每部影片独立的「跳过片头秒数」（按精确 `(sourceKey::vodId)` 持久化，兼容旧片名键） */
    val vodSkipIntros: StateFlow<Map<String, Int>> = store.vodSkipIntrosFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** 每部影片独立的「跳过片尾剩余秒数」（按精确 `(sourceKey::vodId)` 持久化，兼容旧片名键） */
    val vodSkipOutros: StateFlow<Map<String, Int>> = store.vodSkipOutrosFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** 每部影片（精确到片源+影片ID）独立的「选集正/倒序 + 连播方向」偏好 */
    private val vodOrderPrefs: StateFlow<Map<String, VodOrderPreference>> = store.vodOrderPrefsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    private val lastLivePlayback: StateFlow<LastLivePlayback?> = store.lastLivePlaybackFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** 观看历史按 `(sourceKey, vodId)` 精确去重（同片跨源换源在写入时按已校验变体合并，彻底避免同名不同片互相覆盖） */
    val watchHistory: StateFlow<List<WatchHistoryItem>> = store.watchHistoryFlow
        .map { list ->
            list.sortedByDescending { it.updatedAt }
                .distinctBy { "${it.sourceKey}::${it.vodId}" }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** 最近 10 条点播搜索记录（持久化保存，按最新搜索置顶去重） */
    val searchHistory: StateFlow<List<String>> = store.searchHistoryFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private fun mergeVodSources(
        custom: List<SourceConfig>,
        order: List<String> = emptyList(),
    ): List<SourceConfig> {
        val seenUrls = LinkedHashSet<String>()
        val seenKeys = HashSet<String>()
        fun ensureUniqueKey(s: SourceConfig, normUrl: String): SourceConfig {
            val baseKey = s.key.trim().ifEmpty { "vod_${normUrl.hashCode().toUInt().toString(16)}" }
            if (seenKeys.add(baseKey)) {
                return if (baseKey == s.key) s else s.copy(key = baseKey)
            }
            var candidate = "${baseKey}_${normUrl.hashCode().toUInt().toString(16)}"
            var suffix = 2
            while (!seenKeys.add(candidate)) {
                candidate = "${baseKey}_${suffix++}"
            }
            return s.copy(key = candidate)
        }
        val merged = buildList {
            custom.forEach { s ->
                val norm = SettingsStore.normalizeVodUrl(s.url)
                if (norm.isNotEmpty() && seenUrls.add(norm)) add(ensureUniqueKey(s, norm))
            }
            SettingsStore.BUILTIN_DEFAULT_VOD_SOURCES.forEach { s ->
                val norm = SettingsStore.normalizeVodUrl(s.url)
                if (norm.isNotEmpty() && seenUrls.add(norm)) add(ensureUniqueKey(s, norm))
            }
        }
        return if (order.isEmpty()) {
            merged
        } else {
            val rankMap = order.withIndex().associate { it.value to it.index }
            merged.sortedBy { rankMap[SettingsStore.normalizeVodUrl(it.url)] ?: Int.MAX_VALUE }
        }
    }

    val allVodSources: StateFlow<List<SourceConfig>> = combine(
        customVodSources,
        vodSourceOrder,
    ) { custom, order ->
        mergeVodSources(custom, order)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, SettingsStore.BUILTIN_DEFAULT_VOD_SOURCES)

    val allLiveSources: StateFlow<List<LiveSourceConfig>> = customLiveSources
        .map { custom ->
            val seen = LinkedHashSet<String>()
            buildList {
                custom.forEach { s ->
                    val norm = s.url.trim()
                    if (norm.isNotEmpty() && seen.add(norm)) add(s)
                }
                SettingsStore.BUILTIN_DEFAULT_LIVE_SOURCES.forEach { s ->
                    val norm = s.url.trim()
                    if (norm.isNotEmpty() && seen.add(norm)) add(s)
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, SettingsStore.BUILTIN_DEFAULT_LIVE_SOURCES)

    /** 后台线程过滤 IPTV 频道，避免万级频道列表在按键搜索时阻塞主线程 */
    val filteredChannels: StateFlow<List<LiveChannel>> = combine(
        _uiState.map {
            ChannelFilterCriteria(
                channels = it.channels,
                selectedGroup = it.selectedGroup,
                query = it.channelSearchQuery,
                filter = it.channelFilter,
                probeOutcomes = it.probeOutcomes,
            )
        }.distinctUntilChanged(),
        favoriteChannels,
    ) { c, favs ->
        c.channels.filter { ch ->
            val groupMatch = c.selectedGroup == "__all__" || (ch.group ?: "未分组") == c.selectedGroup
            val queryMatch = c.query.isBlank() ||
                ch.name.contains(c.query, ignoreCase = true) ||
                (ch.group ?: "").contains(c.query, ignoreCase = true)
            val filterMatch = when (c.filter) {
                "available" -> c.probeOutcomes[ch.url]?.ok == true
                "favorites" -> favs.contains(ch.url)
                else -> true
            }
            groupMatch && queryMatch && filterMatch
        }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 全部源聚合结果共享上游（后台单次计算，避免 vodGroups 与 vodAllGroupCount 重复做 O(N²) 聚类） */
    private val allVodGroups: StateFlow<List<VodGroup>> = _uiState
        .map { it.vodResults to it.vodSearchQuery }
        .distinctUntilChanged()
        .map { (results, kw) -> VodAggregator.aggregate(results, kw) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 后台线程跨源聚合点播结果（全部模式直接 O(1) 复用 allVodGroups；单源筛选仅过滤单源小列表） */
    val vodGroups: StateFlow<List<VodGroup>> = combine(
        allVodGroups,
        _uiState.map {
            VodGroupCriteria(
                results = it.vodResults,
                query = it.vodSearchQuery,
                selectedSourceKey = it.vodSelectedSourceKey,
            )
        }.distinctUntilChanged(),
        allVodSources,
        disabledVodKeys,
    ) { allGroups, c, all, disabled ->
        val activeKey = c.selectedSourceKey?.takeIf { key ->
            all.any { it.key == key && !disabled.contains(it.key) } || c.results.any { it.sourceKey == key }
        }
        if (activeKey == null) {
            allGroups
        } else {
            VodAggregator.aggregate(c.results.filter { it.sourceKey == activeKey }, c.query)
        }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 当前搜索结果中各点播源命中的影片数量（用于来源筛选胶囊徽标与排序） */
    val vodSourceHitCounts: StateFlow<Map<String, Int>> = _uiState
        .map { it.vodResults }
        .distinctUntilChanged()
        .map { results -> results.groupingBy { it.sourceKey }.eachCount() }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** 全部源聚合后的影片总数（直接 O(1) 读取共享上游，不再重复聚类） */
    val vodAllGroupCount: StateFlow<Int> = allVodGroups
        .map { it.size }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    private var vodSourceProbeJob: Job? = null
    private var vodSearchJob: Job? = null
    private var vodSuggestJob: Job? = null
    private var vodSpeedJob: Job? = null
    private var vodAltDiscoveryJob: Job? = null
    private var vodPlayResolveJob: Job? = null
    private var pendingAuthRetryJob: Job? = null
    private var pendingAuthRetryVariantKey: String? = null
    private var pendingAuthRetryEpisodeIndex: Int = -1
    private var vodLoadStartMs: Long = 0L
    // 记忆用户偏好的网盘/线路关键词（如「夸克」），多线路网盘源优先命中已授权线路，避免反复弹其他网盘二维码
    private var initialLoaded = false
    private val triedVodVariantIds = LinkedHashSet<String>()
    private val tabBackStack = ArrayDeque<MainDestination>()
    private var vodDetailReturnTab: MainDestination? = null

    private val homeCoordinator: HomeRecommendationCoordinator by lazy {
        HomeRecommendationCoordinator(
            scope = viewModelScope,
            apiClient = apiClient,
            uiState = _uiState,
            updateServerPreferences = ::updateServerPreferences,
            showToast = ::showToast,
        )
    }

    private val iptvCoordinator: IptvCoordinator by lazy {
        IptvCoordinator(
            scope = viewModelScope,
            apiClient = apiClient,
            store = store,
            playbackEngine = playbackEngine,
            uiState = _uiState,
            filteredChannels = filteredChannels,
            favoriteChannels = favoriteChannels,
            lastLivePlayback = lastLivePlayback,
            setPlayerFullscreen = ::setPlayerFullscreen,
            showToast = ::showToast,
        )
    }

    private val favoritesCoordinator: VodFavoritesCoordinator by lazy {
        VodFavoritesCoordinator(
            scope = viewModelScope,
            apiClient = apiClient,
            store = store,
            uiState = _uiState,
            allVodSources = allVodSources,
            disabledVodKeys = disabledVodKeys,
            vodFavorites = vodFavorites,
            watchHistory = watchHistory,
            showToast = ::showToast,
            onSwitchToVodTab = { selectTab(MainDestination.VOD, recordHistory = false) },
            onOpenVodDetail = { item, ep, pos, variants, respect ->
                openVodDetail(
                    item = item,
                    resumeEpisode = ep,
                    resumePositionMs = pos,
                    variants = variants,
                    respectExistingSource = respect,
                )
            },
            onFallbackSearchTitle = ::searchFromRecommendation,
            onSetPreferredRouteFlag = { preferredRouteFlag = it },
        )
    }

    init {
        viewModelScope.launch {
            combine(
                store.serverConfigFlow,
                store.customVodSourcesFlow,
                store.disabledVodKeysFlow,
            ) { cfg, customSources, disabledKeys ->
                Triple(cfg, customSources, disabledKeys)
            }.distinctUntilChanged().collect { (cfg, customSources, disabledKeys) ->
                playbackEngine.setMultiThreadBufferingEnabled(cfg.enableMultiThreadBuffer)
                val resolvedSources = mergeVodSources(customSources)
                val hasAdultVod = AdultRecommendPolicy.hasEnabledAdultVodSource(resolvedSources, disabledKeys)
                val prevSource = _uiState.value.recommendSource
                val rawTarget = if (!initialLoaded) cfg.recommendSource else prevSource
                val sanitizedSource = AdultRecommendPolicy.sanitizeRecommendSource(
                    rawSource = rawTarget,
                    filterAdult = cfg.filterAdult,
                    hasAdultVodSource = hasAdultVod,
                )
                val fellBackFromAdult = initialLoaded &&
                    AdultRecommendPolicy.isAdultRecommendSource(prevSource) &&
                    sanitizedSource != prevSource
                _uiState.update {
                    it.copy(
                        serverConfig = cfg,
                        hasAdultVodSource = hasAdultVod,
                        recommendSource = sanitizedSource,
                    )
                }
                if (!initialLoaded) {
                    initialLoaded = true
                    loadRecommendations()
                } else if (fellBackFromAdult) {
                    if (AdultRecommendPolicy.isAdultRecommendSource(cfg.recommendSource) || cfg.recommendSource == "dmm-rank") {
                        store.saveServerConfig(cfg.copy(recommendSource = "hot-list"))
                    }
                    loadRecommendations()
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        lanConfigController.stopServer()
        playbackEngine.release()
    }

    private fun todayWeekday(): Int {
        val dow = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
        return if (dow == Calendar.SUNDAY) 7 else dow - 1
    }

    fun selectTab(tab: MainDestination, recordHistory: Boolean = true) {
        val currentTab = _uiState.value.currentTab
        // 再次点击当前「点播」Tab 时自动从详情页回到搜索列表
        if (tab == MainDestination.VOD && currentTab == MainDestination.VOD && _uiState.value.selectedVodItem != null) {
            vodDetailReturnTab = null
            closeVodDetail()
            return
        }
        if (recordHistory && tab != currentTab) {
            if (tab == MainDestination.HOME) {
                tabBackStack.clear()
            } else {
                if (tabBackStack.lastOrNull() != currentTab) {
                    tabBackStack.addLast(currentTab)
                    while (tabBackStack.size > 12) tabBackStack.removeFirst()
                }
            }
        }
        val currentPb = _uiState.value.playback
        // 离开正在播放的模块时主动停止播放，防止切回后幽灵续播或后台漏音
        if (currentPb != null) {
            val leavesLive = currentPb.isLive && tab != MainDestination.IPTV
            val leavesVod = !currentPb.isLive && tab != MainDestination.VOD
            if (leavesLive || leavesVod) {
                stopPlayback()
            }
        }
        _uiState.update {
            it.copy(
                currentTab = tab,
                hasTabBackStack = tabBackStack.isNotEmpty(),
            )
        }
        if (tab == MainDestination.IPTV && _uiState.value.channels.isEmpty() && !_uiState.value.liveLoading) {
            val saved = lastLivePlayback.value
            val preferred = saved?.sourceUrl?.takeIf { it.isNotBlank() }?.let { url ->
                allLiveSources.value.find { it.url == url }
            } ?: allLiveSources.value.firstOrNull()
            if (preferred != null) {
                loadLiveSource(preferred)
            }
        }
    }

    fun setSettingsSection(sectionKey: String) {
        _uiState.update { it.copy(settingsSectionKey = sectionKey) }
    }

    fun openSettingsSection(sectionKey: String) {
        _uiState.update { it.copy(settingsSectionKey = sectionKey) }
        selectTab(MainDestination.SETTINGS)
    }

    /** 按系统返回键回到上一个来源页（从哪来回哪去） */
    fun navigateBackTab(): Boolean {
        val prev = if (tabBackStack.isNotEmpty()) tabBackStack.removeLast() else null
        if (prev != null) {
            selectTab(prev, recordHistory = false)
            return true
        }
        if (_uiState.value.currentTab != MainDestination.HOME) {
            selectTab(MainDestination.HOME, recordHistory = false)
            return true
        }
        return false
    }

    /** 从首页/其他入口点击「搜索」按钮：始终进入点播搜索页（关闭残留的影片详情页，保留来源页便于返回） */
    fun openVodSearch() {
        val origin = _uiState.value.currentTab
        vodDetailReturnTab = null
        closeVodDetail()
        if (origin != MainDestination.VOD) {
            selectTab(MainDestination.VOD, recordHistory = true)
        }
    }

    /** 按精确 `(sourceKey, vodId)` 及同片变体查找观看进度，避免同名不同片串进度 */
    private fun findHistoryForVod(
        sourceKey: String,
        vodId: String,
        title: String,
        variants: List<SearchResultItem> = emptyList(),
        year: String? = null,
        episodeCount: Int = 0,
        allowCrossSourceTitleFallback: Boolean = false,
    ): WatchHistoryItem? =
        favoritesCoordinator.findHistoryForVod(
            sourceKey = sourceKey,
            vodId = vodId,
            title = title,
            variants = variants,
            year = year,
            episodeCount = episodeCount,
            allowCrossSourceTitleFallback = allowCrossSourceTitleFallback,
        )

    fun openVodFromFavorite(fav: VodFavoriteItem) {
        val origin = _uiState.value.currentTab
        vodDetailReturnTab = if (origin != MainDestination.VOD) origin else null
        favoritesCoordinator.openVodFromFavorite(fav)
    }

    fun toggleCurrentVodFavorite() = favoritesCoordinator.toggleCurrentVodFavorite()

    fun removeVodFavorite(fav: VodFavoriteItem) = favoritesCoordinator.removeVodFavorite(fav.identityKey(), fav.title)

    fun togglePinVodFavorite(fav: VodFavoriteItem) = favoritesCoordinator.togglePinVodFavorite(fav.identityKey(), fav.title)

    fun clearVodFavorites() = favoritesCoordinator.clearVodFavorites()

    private fun syncFavoriteFromActiveVod(
        item: SearchResultItem,
        detail: VideoDetail,
        episodeIndex: Int = -1,
        clearUpdateFlag: Boolean = false,
    ) = favoritesCoordinator.syncFavoriteFromActiveVod(item, detail, episodeIndex, clearUpdateFlag)

    private fun syncFavoriteWatchedIndex(
        sourceKey: String,
        vodId: String,
        variantKeys: Set<String>,
        episodeIndex: Int,
        episodeName: String? = null,
    ) = favoritesCoordinator.syncFavoriteWatchedIndex(sourceKey, vodId, variantKeys, episodeIndex, episodeName)

    fun maybeAutoCheckVodFavorites() = favoritesCoordinator.maybeAutoCheckVodFavorites()

    fun checkVodFavoritesUpdates(force: Boolean = true, singleFavoriteKey: String? = null) =
        favoritesCoordinator.checkVodFavoritesUpdates(force, singleFavoriteKey)

    fun skipIntroSecForCurrentVod(title: String? = currentVodTitle()): Int {
        val st = _uiState.value
        val item = st.selectedVodItem
        return VodPreferenceResolver.resolveSkipSec(
            map = vodSkipIntros.value,
            sourceKey = item?.sourceKey,
            vodId = item?.vodId,
            variants = st.vodSourceVariants,
            title = title,
        )
    }

    fun skipOutroSecForCurrentVod(title: String? = currentVodTitle()): Int {
        val st = _uiState.value
        val item = st.selectedVodItem
        return VodPreferenceResolver.resolveSkipSec(
            map = vodSkipOutros.value,
            sourceKey = item?.sourceKey,
            vodId = item?.vodId,
            variants = st.vodSourceVariants,
            title = title,
        )
    }

    fun currentVodTitle(): String {
        val st = _uiState.value
        return st.currentVodDetail?.videoInfo?.title?.takeIf { it.isNotBlank() }
            ?: st.selectedVodItem?.name.orEmpty()
    }

    fun setCurrentVodSkipIntroSec(sec: Int) {
        val st = _uiState.value
        val item = st.selectedVodItem ?: return
        val title = currentVodTitle().ifBlank { item.name }
        val safe = sec.coerceIn(0, 300)
        viewModelScope.launch {
            val next = VodPreferenceResolver.updateSkipMap(
                current = vodSkipIntros.value,
                sourceKey = item.sourceKey,
                vodId = item.vodId,
                variants = st.vodSourceVariants,
                title = title,
                sec = safe,
            )
            store.saveVodSkipIntros(next)
            showToast(if (safe > 0) "《$title》跳过片头：${safe}秒" else "《$title》已关闭跳过片头")
        }
    }

    fun setCurrentVodSkipOutroSec(sec: Int) {
        val st = _uiState.value
        val item = st.selectedVodItem ?: return
        val title = currentVodTitle().ifBlank { item.name }
        val safe = sec.coerceIn(0, 300)
        playbackEngine.setSkipOutroMs(safe * 1000L)
        viewModelScope.launch {
            val next = VodPreferenceResolver.updateSkipMap(
                current = vodSkipOutros.value,
                sourceKey = item.sourceKey,
                vodId = item.vodId,
                variants = st.vodSourceVariants,
                title = title,
                sec = safe,
            )
            store.saveVodSkipOutros(next)
            showToast(if (safe > 0) "《$title》跳过片尾：剩余${safe}秒切下集" else "《$title》已关闭跳过片尾")
        }
    }

    private fun handleVodOutroSkip(): Boolean {
        if (!hasAdjacentEpisode(forward = true)) return false
        val st = _uiState.value
        val item = st.selectedVodItem
        val detail = st.currentVodDetail
        val idx = st.currentEpisodeIndex
        val eps = detail?.normalizedEpisodes().orEmpty()
        if (item != null && idx in eps.indices) {
            saveWatchHistoryEntry(
                item = item,
                title = detail?.videoInfo?.title ?: item.name,
                cover = detail?.videoInfo?.cover ?: item.pic,
                episodeIndex = idx,
                episodeName = eps[idx].name ?: "第${idx + 1}集",
                positionMs = 0L,
            )
        }
        val switched = playNextEpisodeIfAvailable()
        if (switched) {
            showToast("已跳过片尾，自动播放下一集")
        }
        return switched
    }

    /** 从「继续观看」直接续播：记住来源页（如首页），点返回或手势返回时直接回到原页面 */
    fun openVodFromHistory(item: WatchHistoryItem) {
        val origin = _uiState.value.currentTab
        vodDetailReturnTab = if (origin != MainDestination.VOD) origin else null
        selectTab(MainDestination.VOD, recordHistory = false)
        if (!item.routeFlag.isNullOrBlank()) {
            preferredRouteFlag = item.routeFlag
        }
        openVodDetail(
            item = SearchResultItem(
                sourceKey = item.sourceKey,
                sourceName = item.sourceName,
                sourceUrl = item.sourceUrl,
                vodId = item.vodId,
                name = item.title,
                pic = item.cover,
            ),
            resumeEpisode = item.episodeIndex,
            resumePositionMs = item.positionMs,
            respectExistingSource = true,
        )
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    fun showToast(msg: String) {
        _toastMessage.value = msg
    }

    fun resolveImageCandidates(pic: String?): List<String> {
        val st = _uiState.value
        return apiClient.buildImageCandidates(pic, st.serverConfig, false)
    }

    fun resolveImageUrl(pic: String?): String {
        return resolveImageCandidates(pic).firstOrNull().orEmpty()
    }

    // ==================== App Preferences & Direct Push ====================

    fun updateServerPreferences(transform: (ServerConnectionConfig) -> ServerConnectionConfig) {
        val next = transform(_uiState.value.serverConfig)
        playbackEngine.setMultiThreadBufferingEnabled(next.enableMultiThreadBuffer)
        _uiState.update { it.copy(serverConfig = next) }
        viewModelScope.launch { store.saveServerConfig(next) }
    }

    /** 网页端推送直链到设备立即播放（支持 HLS / MP4 / RTSP / RTMP） */
    fun playPushedDirectUrl(rawUrl: String, title: String) {
        val st = _uiState.value
        val candidates = apiClient.buildLivePlayCandidates(rawUrl, st.serverConfig, false)
        val first = candidates.firstOrNull() ?: (rawUrl to "直连")
        val pushedChannel = LiveChannel(
            id = "web_push_${System.currentTimeMillis()}",
            name = title,
            url = rawUrl,
            group = "网页推送",
        )
        selectTab(MainDestination.IPTV)
        _uiState.update {
            it.copy(
                currentChannel = pushedChannel,
                currentEpg = null,
                playback = ActivePlayback(
                    title = title,
                    subtitle = "网页推送直链",
                    rawUrl = rawUrl,
                    playableUrl = first.first,
                    isLive = true,
                    routeBadge = first.second,
                    candidates = candidates,
                    candidateIndex = 0,
                    isFullscreen = true,
                ),
            )
        }
        playbackEngine.load(playableUrl = first.first, isLive = true, startPositionMs = 0L, forceReload = true)
    }

    // ==================== Home Recommendations ====================

    fun setRecommendSource(source: String) = homeCoordinator.setRecommendSource(source)

    fun setDoubanFilter(type: String = _uiState.value.doubanType, tag: String = _uiState.value.doubanTag) =
        homeCoordinator.setDoubanFilter(type, tag)

    fun setHotListId(id: String) = homeCoordinator.setHotListId(id)

    fun setHongguoRankId(id: String) = homeCoordinator.setHongguoRankId(id)

    fun setHgRankId(id: String) = homeCoordinator.setHgRankId(id)

    fun setJavRankingTabId(id: String) = homeCoordinator.setJavRankingTabId(id)

    fun setJavBusTabId(id: String) = homeCoordinator.setJavBusTabId(id)

    fun setBangumiWeekday(weekday: Int) = homeCoordinator.setBangumiWeekday(weekday)

    fun loadRecommendations() = homeCoordinator.loadRecommendations()

    fun loadMoreRecommendations() = homeCoordinator.loadMoreRecommendations()

    fun searchFromRecommendation(title: String, preferAdultSources: Boolean = false) {
        val origin = _uiState.value.currentTab
        vodDetailReturnTab = null
        stopPlayback()
        if (origin != MainDestination.VOD && tabBackStack.lastOrNull() != origin) {
            tabBackStack.addLast(origin)
            while (tabBackStack.size > 12) tabBackStack.removeFirst()
        }
        _uiState.update {
            it.copy(
                currentTab = MainDestination.VOD,
                hasTabBackStack = tabBackStack.isNotEmpty(),
                vodSearchQuery = title,
                vodSelectedSourceKey = null,
                vodSearchedScopeKey = null,
                selectedVodItem = null,
                vodSourceVariants = emptyList(),
                currentVodDetail = null,
            )
        }
        searchVod(
            keywordOverride = title,
            forceRaw = preferAdultSources,
            preferAdultSources = preferAdultSources,
        )
    }

    // ==================== IPTV Live ====================

    fun loadLiveSource(source: LiveSourceConfig, force: Boolean = false) = iptvCoordinator.loadLiveSource(source, force)

    fun setChannelGroup(group: String) = iptvCoordinator.setChannelGroup(group)

    fun setChannelSearchQuery(q: String) = iptvCoordinator.setChannelSearchQuery(q)

    fun setChannelFilter(filter: String) = iptvCoordinator.setChannelFilter(filter)

    fun toggleFavoriteChannel(url: String) = iptvCoordinator.toggleFavoriteChannel(url)

    fun playLiveChannel(channel: LiveChannel, fullscreen: Boolean = false) = iptvCoordinator.playLiveChannel(channel, fullscreen)

    fun playLiveChannelByNumber(number: Int) = iptvCoordinator.playLiveChannelByNumber(number)

    fun switchChannelRelative(delta: Int) = iptvCoordinator.switchChannelRelative(delta)

    fun toggleLiveProbe() = iptvCoordinator.toggleLiveProbe()


    fun setVodSearchQuery(q: String) {
        if (q.isBlank()) {
            vodSuggestJob?.cancel()
            vodSearchJob?.cancel()
            _uiState.update {
                it.copy(
                    vodSearchQuery = q,
                    vodSearching = false,
                    vodResults = emptyList(),
                    vodSearchedScopeKey = null,
                    vodSuggestions = emptyList(),
                    vodSuggestLoading = false,
                    vodResolvedFromPinyin = null,
                    vodSearchStatus = defaultVodSearchHint(),
                )
            }
            return
        }
        _uiState.update {
            it.copy(
                vodSearchQuery = q,
                vodResolvedFromPinyin = null,
            )
        }
        triggerVodSuggestions(q)
    }

    fun appendVodSearchChar(ch: String) {
        setVodSearchQuery(_uiState.value.vodSearchQuery + ch)
    }

    private fun defaultVodSearchHint(selectedSourceKey: String? = _uiState.value.vodSelectedSourceKey): String {
        val srcName = selectedSourceKey?.let { key ->
            allVodSources.value.find { it.key == key && !disabledVodKeys.value.contains(it.key) }?.name
        }
        return if (!srcName.isNullOrBlank()) {
            "已选来源「$srcName」· 支持中文或拼音首字母缩写搜索"
        } else {
            "支持中文或拼音首字母缩写搜索（如 qyn → 庆余年）"
        }
    }

    fun selectVodSourceFilter(sourceKey: String?) {
        val targetKey = sourceKey?.takeIf { it.isNotBlank() }
        val st = _uiState.value
        if (st.vodSelectedSourceKey == targetKey) return

        val hasActiveSearch = st.vodSearchQuery.isNotBlank() &&
            (st.vodResults.isNotEmpty() || st.vodSearching || st.vodSearchedScopeKey != null)

        if (!hasActiveSearch) {
            _uiState.update {
                it.copy(
                    vodSelectedSourceKey = targetKey,
                    vodSearchStatus = defaultVodSearchHint(targetKey),
                )
            }
            return
        }

        // 若上次仅搜了 18+ 片源，点击尚未搜索的常规源时自动对该源发起搜索；点击 18+ 源或返回「18+」则零请求瞬间筛选
        if (st.vodSearchedScopeKey == AdultRecommendPolicy.ADULT_ONLY_SEARCH_SCOPE) {
            val targetSrc = targetKey?.let { key -> allVodSources.value.find { it.key == key } }
            if (targetKey != null && targetSrc?.isAdult != true) {
                _uiState.update { it.copy(vodSelectedSourceKey = targetKey) }
                searchVod(keywordOverride = st.vodSearchQuery, forceRaw = true)
                return
            }
        } else if (st.vodSearchedScopeKey != null && st.vodSearchedScopeKey != targetKey) {
            // 若上次仅搜了单个源，现在切到「全部源」或另一个源，自动按新范围重新搜索
            _uiState.update { it.copy(vodSelectedSourceKey = targetKey) }
            searchVod(keywordOverride = st.vodSearchQuery, forceRaw = true)
            return
        }

        // 上次已覆盖目标源 → 零请求本地瞬间筛选
        val srcName = targetKey?.let { key -> allVodSources.value.find { it.key == key }?.name }
        val isAdultScope = st.vodSearchedScopeKey == AdultRecommendPolicy.ADULT_ONLY_SEARCH_SCOPE
        val nextStatus = if (st.vodSearching) {
            st.vodSearchStatus
        } else if (targetKey != null && !srcName.isNullOrBlank()) {
            val count = st.vodResults.count { it.sourceKey == targetKey }
            val scopeText = if (isAdultScope) "18+ 优先共" else "全部源共"
            "已筛选「$srcName」· 共 $count 部影片（$scopeText ${st.vodResults.size} 个片源）"
        } else {
            val groupedCount = VodAggregator.aggregate(st.vodResults, st.vodSearchQuery).size
            if (isAdultScope) {
                "优先搜索 18+ 片源 · 共聚合 $groupedCount 部影片（${st.vodResults.size} 个片源）"
            } else {
                "共聚合 $groupedCount 部影片（${st.vodResults.size} 个片源）"
            }
        }
        _uiState.update {
            it.copy(
                vodSelectedSourceKey = targetKey,
                vodSearchStatus = nextStatus,
            )
        }
    }

    fun backspaceVodSearchQuery() {
        val cur = _uiState.value.vodSearchQuery
        if (cur.isNotEmpty()) {
            setVodSearchQuery(cur.dropLast(1))
        }
    }

    fun clearVodSearchQuery() {
        vodSuggestJob?.cancel()
        vodSearchJob?.cancel()
        _uiState.update {
            it.copy(
                vodSearchQuery = "",
                vodSearching = false,
                vodResults = emptyList(),
                vodSearchedScopeKey = null,
                vodSuggestions = emptyList(),
                vodSuggestLoading = false,
                vodResolvedFromPinyin = null,
                vodSearchStatus = defaultVodSearchHint(),
            )
        }
    }

    fun returnToVodSearchHub() {
        vodSearchJob?.cancel()
        _uiState.update {
            it.copy(
                vodSearching = false,
                vodResults = emptyList(),
                vodSearchedScopeKey = null,
                vodSearchStatus = defaultVodSearchHint(),
            )
        }
        val curQ = _uiState.value.vodSearchQuery
        if (curQ.isNotBlank()) triggerVodSuggestions(curQ)
    }

    private fun localPinyinMatches(query: String): List<String> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val pool = LinkedHashSet<String>()
        searchHistory.value.forEach { pool.add(it) }
        watchHistory.value.forEach { pool.add(it.title) }
        _uiState.value.recommendItems.forEach { pool.add(it.title) }
        return pool.filter { PinyinMatcher.matches(it, q) }.take(6)
    }

    private fun triggerVodSuggestions(rawQuery: String) {
        vodSuggestJob?.cancel()
        val q = rawQuery.trim()
        if (q.isEmpty()) {
            _uiState.update { it.copy(vodSuggestions = emptyList(), vodSuggestLoading = false) }
            return
        }
        val localHits = localPinyinMatches(q)
        _uiState.update { it.copy(vodSuggestions = localHits, vodSuggestLoading = true) }

        vodSuggestJob = viewModelScope.launch {
            kotlinx.coroutines.delay(180)
            val remoteHits = apiClient.getSearchSuggestions(q)
            val merged = LinkedHashSet<String>().apply {
                addAll(remoteHits)
                addAll(localHits)
            }.take(12)
            if (_uiState.value.vodSearchQuery.trim() == q) {
                _uiState.update { it.copy(vodSuggestions = merged, vodSuggestLoading = false) }
            }
        }
    }

    private fun recordSearchHistory(keyword: String) {
        val kw = keyword.trim()
        if (kw.isEmpty()) return
        viewModelScope.launch {
            val cur = searchHistory.value.filterNot { it.equals(kw, ignoreCase = true) }
            store.saveSearchHistory(listOf(kw) + cur)
        }
    }

    fun removeSearchHistoryItem(keyword: String) {
        viewModelScope.launch {
            store.saveSearchHistory(searchHistory.value.filterNot { it == keyword })
        }
    }

    fun clearSearchHistory() {
        viewModelScope.launch {
            store.saveSearchHistory(emptyList())
            showToast("已清空搜索记录")
        }
    }

    private fun isLikelyPinyinAbbreviation(text: String): Boolean =
        text.length in 2..12 && text.all { it in 'a'..'z' || it in 'A'..'Z' }

    fun searchVod(
        keywordOverride: String? = null,
        forceRaw: Boolean = false,
        preferAdultSources: Boolean = false,
    ) {
        val rawKw = (keywordOverride ?: _uiState.value.vodSearchQuery).trim()
        if (rawKw.isBlank()) {
            showToast("请输入片名或拼音首字母（如 qyn）")
            return
        }
        val disabled = disabledVodKeys.value
        val enabledSources = allVodSources.value.filterNot { disabled.contains(it.key) }
        if (enabledSources.isEmpty()) {
            _uiState.update {
                it.copy(
                    vodSearchStatus = "暂无启用的点播源，请先在「设置」连接 LibreTV 服务端、导入订阅或手动添加点播源",
                    vodResults = emptyList(),
                )
            }
            return
        }

        val activeSourceKey = _uiState.value.vodSelectedSourceKey?.takeIf { key ->
            enabledSources.any { it.key == key }
        }
        val targetSources = if (activeSourceKey != null) {
            enabledSources.filter { it.key == activeSourceKey }
        } else {
            enabledSources
        }
        val singleSourceName = if (activeSourceKey != null) targetSources.firstOrNull()?.name else null
        val sourcePlan = if (activeSourceKey != null) {
            SearchSourcePlan(primarySources = targetSources)
        } else {
            AdultRecommendPolicy.buildSearchSourcePlan(
                targetSources = targetSources,
                preferAdultSources = preferAdultSources,
                filterAdult = _uiState.value.serverConfig.filterAdult,
            )
        }
        val initialScopeKey = if (sourcePlan.isAdultPriority) {
            AdultRecommendPolicy.ADULT_ONLY_SEARCH_SCOPE
        } else {
            activeSourceKey
        }

        vodSearchJob?.cancel()
        vodSuggestJob?.cancel()
        vodSpeedJob?.cancel()
        vodAltDiscoveryJob?.cancel()

        vodSearchJob = viewModelScope.launch {
            var kw = rawKw
            var resolvedFrom: String? = null
            var keptSuggestions = _uiState.value.vodSuggestions

            // TVBox 风格拼音缩写智能解析：直接搜纯字母缩写（如 qyn / lldq）时自动联想为中文影视名
            if (!forceRaw && isLikelyPinyinAbbreviation(rawKw)) {
                _uiState.update {
                    it.copy(
                        vodSearchQuery = rawKw,
                        vodSearching = true,
                        vodResults = emptyList(),
                        vodSelectedSourceKey = activeSourceKey,
                        vodSearchedScopeKey = initialScopeKey,
                        vodSearchStatus = "正在按拼音缩写「$rawKw」联想影片...",
                    )
                }
                val remote = apiClient.getSearchSuggestions(rawKw)
                val local = localPinyinMatches(rawKw)
                val merged = LinkedHashSet<String>().apply {
                    addAll(remote)
                    addAll(local)
                }.take(12)
                keptSuggestions = merged
                val cjkMatch = merged.firstOrNull { cand ->
                    cand.any { it.code in 0x4E00..0x9FA5 } && !cand.contains(rawKw, ignoreCase = true)
                }
                if (cjkMatch != null) {
                    kw = cjkMatch
                    resolvedFrom = rawKw
                }
            }

            recordSearchHistory(kw)
            val st = _uiState.value
            val scopeLabel = if (!singleSourceName.isNullOrBlank()) "「$singleSourceName」" else "${sourcePlan.primarySources.size} 个点播源"
            _uiState.update {
                it.copy(
                    vodSearchQuery = kw,
                    vodResolvedFromPinyin = resolvedFrom,
                    vodSuggestions = keptSuggestions,
                    vodSuggestLoading = false,
                    vodSearching = true,
                    vodResults = emptyList(),
                    vodSelectedSourceKey = activeSourceKey,
                    vodSearchedScopeKey = initialScopeKey,
                    selectedVodItem = null,
                    vodSourceVariants = emptyList(),
                    vodSpeedOutcomes = emptyMap(),
                    vodSpeedTesting = false,
                    vodSpeedProgress = "",
                    currentVodDetail = null,
                    vodSearchStatus = when {
                        resolvedFrom != null -> "已按拼音「$resolvedFrom」联想搜索「$kw」($scopeLabel)..."
                        !singleSourceName.isNullOrBlank() -> "正在搜索「$singleSourceName」..."
                        sourcePlan.isAdultPriority -> "正在优先搜索 ${sourcePlan.primarySources.size} 个 18+ 片源..."
                        else -> "正在并行搜索 ${sourcePlan.primarySources.size} 个点播源..."
                    },
                )
            }

            val seen = LinkedHashSet<String>()
            val acc = mutableListOf<SearchResultItem>()
            var searchFailed = false
            var responded = 0
            var lastUiFlushMs = 0L
            var hasFlushedFirstBatch = false
            var resultsDirty = false
            val totalTargets = sourcePlan.primarySources.size

            fun buildProgressStatus(): String = when {
                !singleSourceName.isNullOrBlank() -> "「$singleSourceName」已找到 ${acc.size} 部影片..."
                sourcePlan.isAdultPriority -> "18+ 片源已命中 ${acc.size} 条 · 进度 $responded/$totalTargets"
                else -> "已命中 ${acc.size} 条片源 · 进度 $responded/$totalTargets"
            }

            apiClient.searchVodStream(kw, sourcePlan.primarySources, st.serverConfig, false)
                .catch { err ->
                    searchFailed = true
                    _uiState.update {
                        it.copy(vodSearching = false, vodSearchStatus = "搜索失败：${err.message}")
                    }
                }
                .collect { chunk ->
                    when (chunk.type) {
                        "source" -> {
                            responded++
                            var addedNow = 0
                            // searchVodStream 已在 IO 线程做过 filterRelevant，避免主线程重复过滤
                            chunk.list.forEach { item ->
                                if (seen.add("${item.sourceKey}_${item.vodId}")) {
                                    acc.add(item)
                                    addedNow++
                                }
                            }
                            if (addedNow > 0) resultsDirty = true

                            val now = System.currentTimeMillis()
                            val firstHitFlush = !hasFlushedFirstBatch && addedNow > 0
                            val shouldFlushUi = firstHitFlush || (now - lastUiFlushMs >= 260L) || responded >= totalTargets
                            if (shouldFlushUi) {
                                lastUiFlushMs = now
                                if (acc.isNotEmpty()) hasFlushedFirstBatch = true
                                val snapshot = if (resultsDirty) acc.toList() else null
                                resultsDirty = false
                                val progressStatus = buildProgressStatus()
                                _uiState.update { cur ->
                                    cur.copy(
                                        vodResults = snapshot ?: cur.vodResults,
                                        vodSearchStatus = progressStatus,
                                    )
                                }
                                if (snapshot != null) {
                                    syncLiveVariantsForActiveDetail(snapshot, isFinal = false)
                                }
                            }
                        }
                        "done" -> {
                            chunk.list.forEach { item ->
                                if (seen.add("${item.sourceKey}_${item.vodId}")) acc.add(item)
                            }
                        }
                    }
                }
            if (searchFailed) return@launch

            val finalList = acc.toList()
            val groupedCount = kotlinx.coroutines.withContext(Dispatchers.Default) {
                VodAggregator.aggregate(finalList, kw).size
            }
            val curFilterKey = _uiState.value.vodSelectedSourceKey
            val finalScopeKey = if (sourcePlan.isAdultPriority) {
                AdultRecommendPolicy.ADULT_ONLY_SEARCH_SCOPE
            } else {
                activeSourceKey
            }
            val finalStatus = when {
                !singleSourceName.isNullOrBlank() -> "「$singleSourceName」共找到 ${finalList.size} 部影片"
                curFilterKey != null -> {
                    val filterName = allVodSources.value.find { it.key == curFilterKey }?.name ?: curFilterKey
                    val filteredCnt = finalList.count { it.sourceKey == curFilterKey }
                    val scopeText = if (finalScopeKey == AdultRecommendPolicy.ADULT_ONLY_SEARCH_SCOPE) "18+ 片源共" else "全部源共"
                    "已筛选「$filterName」· 共 $filteredCnt 部影片（$scopeText ${finalList.size} 个片源）"
                }
                sourcePlan.isAdultPriority && finalList.isEmpty() ->
                    "已搜索 ${sourcePlan.primarySources.size} 个 18+ 片源，未找到相关影片"
                sourcePlan.isAdultPriority ->
                    "18+ 片源 · 共聚合 $groupedCount 部影片（${finalList.size} 个片源）"
                else -> "共聚合 $groupedCount 部影片（${finalList.size} 个片源）"
            }
            _uiState.update {
                it.copy(
                    vodSearching = false,
                    vodResults = finalList,
                    vodSearchedScopeKey = finalScopeKey,
                    vodSearchStatus = finalStatus,
                )
            }
            syncLiveVariantsForActiveDetail(finalList, isFinal = true)
        }
    }

    fun openVodGroup(group: VodGroup) {
        triedVodVariantIds.clear()
        vodDetailReturnTab = null
        val st = _uiState.value
        val selectedSourceFilter = st.vodSelectedSourceKey
        val orderedGroupVariants = (listOf(group.primary) + group.variants)
            .distinctBy { "${it.sourceKey}_${it.vodId}" }
        val deferCrossSourceExpand = selectedSourceFilter != null && !VodAggregator.hasWorkIdentity(group.primary)
        val allVariants = if (selectedSourceFilter != null && !deferCrossSourceExpand) {
            val others = VodAggregator.findAlternatives(group.primary, st.vodResults)
                .filterNot { cand ->
                    orderedGroupVariants.any { it.sourceKey == cand.sourceKey && it.vodId == cand.vodId }
                }
            orderedGroupVariants + others
        } else {
            orderedGroupVariants
        }

        // 保留历史选择逻辑：仅当历史记录精确匹配当前同片变体集合中的 `(sourceKey, vodId)` 时才恢复进度，绝不串到同名不同片
        if (selectedSourceFilter == null) {
            val resolvedHistory = watchHistory.value.firstNotNullOfOrNull { h ->
                val matched = allVariants.firstOrNull { it.sourceKey == h.sourceKey && it.vodId == h.vodId }
                matched?.let { h to it }
            }
            if (resolvedHistory != null) {
                val (historyMatch, historyVariant) = resolvedHistory
                if (!historyMatch.routeFlag.isNullOrBlank()) {
                    preferredRouteFlag = historyMatch.routeFlag
                }
                val ordered = listOf(historyVariant) + allVariants.filterNot {
                    it.sourceKey == historyVariant.sourceKey && it.vodId == historyVariant.vodId
                }
                openVodDetail(
                    item = historyVariant,
                    resumeEpisode = historyMatch.episodeIndex,
                    resumePositionMs = historyMatch.positionMs,
                    variants = ordered,
                    respectExistingSource = true,
                )
                return
            }
        }

        openVodDetail(
            item = group.primary,
            variants = allVariants,
            respectExistingSource = selectedSourceFilter != null,
            expandFromSearchResultsOnDetail = deferCrossSourceExpand,
        )
    }

    fun openVodDetail(
        item: SearchResultItem,
        resumeEpisode: Int = -1,
        resumePositionMs: Long = -1L,
        variants: List<SearchResultItem>? = null,
        resetTriedVariants: Boolean = true,
        preserveSpeedResults: Boolean = false,
        respectExistingSource: Boolean = false,
        expandFromSearchResultsOnDetail: Boolean = false,
    ) {
        if (resetTriedVariants) {
            triedVodVariantIds.clear()
        }
        if (!preserveSpeedResults) {
            vodSpeedJob?.cancel()
            vodAltDiscoveryJob?.cancel()
            vodManualSourceLocked = respectExistingSource
            anchorEpisodeIndex = -1
            anchorEpisodeName = null
            anchorEpisodeNumber = null
        }
        val variantKey = "${item.sourceKey}_${item.vodId}"
        triedVodVariantIds.add(variantKey)
        val st = _uiState.value
        val source = allVodSources.value.find { it.key == item.sourceKey }
            ?: SourceConfig(
                key = item.sourceKey,
                name = item.sourceName,
                url = item.sourceUrl.orEmpty(),
            )
        if (source.url.isBlank()) {
            showToast("缺少点播源地址，无法加载详情")
            return
        }
        // 进入新影片详情前先停止旧点播，防止加载期间残留上一部影片声音
        if (st.playback?.isLive == false) {
            stopPlayback()
        }
        val resolvedVariants = variants ?: VodAggregator.findAlternatives(item, st.vodResults)
        val initialEpisode = resumeEpisode.coerceAtLeast(0)
        val cachedSpeedMap = if (preserveSpeedResults) {
            st.vodSpeedOutcomes
        } else {
            vodSpeedTester.getCachedOutcomes(resolvedVariants, initialEpisode)
        }
        val cachedDetail = cachedSpeedMap[variantKey]?.detail
        val cachedDetailHasFastRoute = cachedSpeedMap[variantKey]?.ok == true
        val cachedSummary = if (!preserveSpeedResults && cachedSpeedMap.isNotEmpty()) {
            formatSpeedSummary(cachedSpeedMap, resolvedVariants.size, fromCache = true)
        } else if (preserveSpeedResults) {
            st.vodSpeedProgress
        } else ""

        triedPlayRouteIndices.clear()
        activePlayingRouteIndex = -1
        val orderPref = VodPreferenceResolver.resolveOrderPref(vodOrderPrefs.value, item.sourceKey, item.vodId)
        _uiState.update {
            it.copy(
                selectedVodItem = item,
                vodSourceVariants = resolvedVariants,
                vodSpeedOutcomes = cachedSpeedMap,
                vodSpeedTesting = if (preserveSpeedResults) it.vodSpeedTesting else false,
                vodSpeedProgress = cachedSummary,
                vodDetailLoading = cachedDetail == null,
                vodDetailError = null,
                currentVodDetail = cachedDetail,
                currentEpisodeIndex = -1,
                episodeDescending = orderPref.episodeDescending,
                playOrderReverse = orderPref.playOrderReverse,
            )
        }

        val onDetailReady: (VideoDetail, Boolean) -> Unit = { rawDetail, fromSpeedBest ->
            val curSelected = _uiState.value.selectedVodItem
            if (curSelected?.sourceKey == item.sourceKey && curSelected.vodId == item.vodId) {
                val detail = if (fromSpeedBest) rawDetail else applyPreferredPlayRoute(rawDetail, item.sourceKey)
                val enrichedAnchor = VodAggregator.enrichWithDetail(item, detail)
                val curState = _uiState.value
                val baseVariants = curState.vodSourceVariants.ifEmpty { resolvedVariants }
                val expandedVariants = if (expandFromSearchResultsOnDetail && VodAggregator.hasWorkIdentity(enrichedAnchor)) {
                    val extra = VodAggregator.findAlternatives(enrichedAnchor, curState.vodResults)
                        .filterNot { cand ->
                            baseVariants.any { it.sourceKey == cand.sourceKey && it.vodId == cand.vodId }
                        }
                    baseVariants + extra
                } else {
                    baseVariants
                }
                val finalVariants = VodAggregator.filterCompatibleVariants(enrichedAnchor, expandedVariants)
                    .distinctBy { "${it.sourceKey}_${it.vodId}" }
                val finalKeys = finalVariants.mapTo(HashSet()) { "${it.sourceKey}_${it.vodId}" }
                _uiState.update {
                    it.copy(
                        vodDetailLoading = false,
                        currentVodDetail = detail,
                        vodSourceVariants = finalVariants,
                        vodSpeedOutcomes = it.vodSpeedOutcomes.filterKeys { k -> k in finalKeys },
                    )
                }
                val eps = detail.normalizedEpisodes()
                var resolvedEpForSync = -1
                if (eps.isNotEmpty()) {
                    val saved = findHistoryForVod(
                        sourceKey = item.sourceKey,
                        vodId = item.vodId,
                        title = detail.videoInfo.title?.takeIf { it.isNotBlank() } ?: item.name,
                        variants = finalVariants,
                        year = enrichedAnchor.year,
                        episodeCount = eps.size,
                        allowCrossSourceTitleFallback = false,
                    )
                    val targetEp = when {
                        preserveSpeedResults && (anchorEpisodeNumber != null || !anchorEpisodeName.isNullOrBlank()) -> {
                            matchEpisodeIndexForRoute(eps, detail.videoInfo.title ?: item.name)
                        }
                        resumeEpisode in eps.indices -> resumeEpisode
                        saved != null && saved.episodeIndex in eps.indices -> saved.episodeIndex
                        else -> 0
                    }
                    val startPos = when {
                        resumePositionMs >= 0L -> resumePositionMs
                        saved != null && saved.episodeIndex == targetEp && saved.positionMs > 3_000L -> saved.positionMs
                        else -> 0L
                    }
                    resolvedEpForSync = targetEp
                    playVodEpisode(
                        index = targetEp,
                        startPositionMs = startPos,
                        updateAnchorEpisode = !preserveSpeedResults,
                    )
                }
                // 详情加载成功：若当前影片已在追剧收藏中，同步最新集数、备注与当前可用源，并清除未读更新红点
                syncFavoriteFromActiveVod(
                    item = item,
                    detail = detail,
                    episodeIndex = resolvedEpForSync,
                    clearUpdateFlag = true,
                )
                // 播放即自动测速前 5 个片源：
                // - 首次进入无历史/手动指定源时自动切至前 5 源中的最优片源；
                // - 原源失败自动切源过来时（preserveSpeedResults=true 但尚无任何可用测速结果）同样必须启动自动测速，绝不跳过！
                val needAutoProbe = !preserveSpeedResults ||
                    (!curState.vodSpeedTesting && curState.vodSpeedOutcomes.values.none { it.ok })
                if (needAutoProbe) {
                    if (finalVariants.size > 1) {
                        probeVodSources(
                            autoSelectFastest = !respectExistingSource && !vodManualSourceLocked,
                            silent = true,
                            maxVariants = 5,
                        )
                    } else {
                        val alreadySearchedAllForTitle = (curState.vodSearchedScopeKey == null ||
                            (curState.vodSearchedScopeKey == AdultRecommendPolicy.ADULT_ONLY_SEARCH_SCOPE && item.isAdult == true)) &&
                            !curState.vodSearching &&
                            curState.vodResults.any { it.sourceKey == item.sourceKey && it.vodId == item.vodId }
                        if (!alreadySearchedAllForTitle) {
                            discoverAlternateSourcesInBackground(enrichedAnchor)
                        }
                    }
                }
            }
        }

        if (cachedDetail != null) {
            onDetailReady(cachedDetail, cachedDetailHasFastRoute)
            return
        }

        viewModelScope.launch {
            apiClient.getVodDetail(item.vodId, source, st.serverConfig, false)
                .onSuccess { detail ->
                    onDetailReady(detail, false)
                }
                .onFailure { err ->
                    val isAuthPending = err is com.fongmi.android.tv.libre.tvbox.TvBoxAuthPendingException ||
                        (!app.isMainWindowFocused && com.fongmi.android.tv.libre.tvbox.TvBoxSpiderManager.mayTriggerCloudAuthDialog(source))
                    if (isAuthPending) {
                        apiClient.tvBoxSpiderManager?.markSourceAuthRequired(source.key)
                        _uiState.update {
                            it.copy(vodDetailLoading = false, vodDetailError = "请先完成网盘扫码授权")
                        }
                        showToast("请完成网盘扫码授权，返回后可继续播放")
                        return@onFailure
                    }
                    val curSelected = _uiState.value.selectedVodItem
                    if (curSelected?.sourceKey != item.sourceKey || curSelected.vodId != item.vodId) {
                        return@onFailure
                    }
                    _uiState.update {
                        it.copy(vodDetailLoading = false, vodDetailError = err.message ?: "加载详情失败")
                    }
                    // 手动锁定的片源拉取详情失败时绝不擅自踢回别的源；仅非手动锁定时才自动切换其他同名源
                    if (vodManualSourceLocked) {
                        showToast("「${item.sourceName}」详情加载失败：${err.message ?: "请重试或切换其他片源"}")
                        return@onFailure
                    }
                    val curAfterFail = _uiState.value
                    val alreadySearchedAllForTitle = (curAfterFail.vodSearchedScopeKey == null ||
                        (curAfterFail.vodSearchedScopeKey == AdultRecommendPolicy.ADULT_ONLY_SEARCH_SCOPE && item.isAdult == true)) &&
                        !curAfterFail.vodSearching &&
                        curAfterFail.vodResults.any { it.sourceKey == item.sourceKey && it.vodId == item.vodId }
                    if (!tryAutoSwitchNextVodSource() && !preserveSpeedResults && resolvedVariants.size <= 1 && !alreadySearchedAllForTitle) {
                        discoverAlternateSourcesInBackground(item)
                    }
                }
        }
    }

    /** 搜索流未结束时用户已提前进入详情页：实时将后续返回的同名片源并入详情页并自动触发测速 */
    private fun syncLiveVariantsForActiveDetail(latestResults: List<SearchResultItem>, isFinal: Boolean) {
        val st = _uiState.value
        val activeItem = st.selectedVodItem ?: return
        val anchor = st.currentVodDetail?.let { VodAggregator.enrichWithDetail(activeItem, it) } ?: activeItem
        val found = VodAggregator.findAlternatives(anchor, latestResults)
        val merged = VodAggregator.filterCompatibleVariants(
            anchor,
            (st.vodSourceVariants + found).distinctBy { "${it.sourceKey}_${it.vodId}" },
        )
        val addedCount = merged.size - st.vodSourceVariants.size
        if (addedCount > 0) {
            _uiState.update { it.copy(vodSourceVariants = merged) }
        }
        val cur = _uiState.value
        if (cur.vodSourceVariants.size > 1 &&
            cur.currentVodDetail != null &&
            !cur.vodSpeedTesting &&
            (cur.vodSpeedOutcomes.size < minOf(5, cur.vodSourceVariants.size) && (isFinal || addedCount > 0 && cur.vodSpeedOutcomes.size <= 1))
        ) {
            probeVodSources(
                autoSelectFastest = !vodManualSourceLocked,
                silent = true,
                maxVariants = 5,
            )
        }
    }

    /** 详情页自动测速兜底入口：不点开片源标签时，若已有多个片源且尚无测速结果，自动静默测前 5 源 */
    fun ensureVodSourcesAutoProbed() {
        val st = _uiState.value
        if (st.selectedVodItem == null || st.vodSourceVariants.size <= 1 || st.vodSpeedTesting) return
        val spiderMgr = apiClient.tvBoxSpiderManager
        val allSourcesMap = allVodSources.value.associateBy { it.key }
        val eligible = st.vodSourceVariants.filter { v ->
            val src = allSourcesMap[v.sourceKey]
            src?.isSpider != true || spiderMgr?.canProbeSpiderSource(src) == true
        }
        if (eligible.size <= 1) return

        val epIdx = st.currentEpisodeIndex.coerceAtLeast(0)
        val cached = vodSpeedTester.getCachedOutcomes(eligible, epIdx)
        val knownKeys = st.vodSpeedOutcomes.keys + cached.keys
        val targetTop = eligible.take(5)
        val missingTop = targetTop.count { "${it.sourceKey}_${it.vodId}" !in knownKeys }
        if (missingTop > 0 && st.vodSpeedOutcomes.isEmpty()) {
            probeVodSources(
                autoSelectFastest = !vodManualSourceLocked,
                silent = true,
                maxVariants = 5,
            )
        }
    }

    /** 从「继续观看」直接续播时，后台静默跨源补搜同名同片的其他可用片源，方便随时换源与测速 */
    private fun discoverAlternateSourcesInBackground(anchor: SearchResultItem) {
        val disabled = disabledVodKeys.value
        val allEnabled = allVodSources.value.filterNot { disabled.contains(it.key) }
        val enabledSources = if (anchor.isAdult == true) {
            allEnabled.filter { it.isAdult }.ifEmpty { allEnabled }
        } else {
            allEnabled
        }
        if (enabledSources.size <= 1 || anchor.name.isBlank()) return

        vodAltDiscoveryJob?.cancel()
        val targetNorm = VodAggregator.normalizeTitle(anchor.name)
        val st = _uiState.value

        vodAltDiscoveryJob = viewModelScope.launch {
            val rawSameTitle = LinkedHashMap<String, SearchResultItem>()
            rawSameTitle["${anchor.sourceKey}_${anchor.vodId}"] = anchor
            var earlyProbeTriggered = false
            var earlyProbeTimerJob: Job? = null

            apiClient.searchVodStream(anchor.name, enabledSources, st.serverConfig, false)
                .catch { /* 后台补源静默忽略错误 */ }
                .collect { chunk ->
                    var addedNew = false
                    chunk.list.forEach { cand ->
                        if (VodAggregator.normalizeTitle(cand.name) == targetNorm) {
                            val key = "${cand.sourceKey}_${cand.vodId}"
                            if (!rawSameTitle.containsKey(key)) {
                                rawSameTitle[key] = cand
                                addedNew = true
                            }
                        }
                    }
                    if (addedNew) {
                        val curStateNow = _uiState.value
                        val curItem = curStateNow.selectedVodItem
                        if (curItem?.sourceKey == anchor.sourceKey && curItem.vodId == anchor.vodId) {
                            val matched = VodAggregator.findAlternatives(anchor, rawSameTitle.values.toList())
                            _uiState.update { it.copy(vodSourceVariants = matched) }
                            // 若当前源本身拉取详情失败（vodDetailError != null），一旦后台补搜到新的可用片源立即自动切源实现自愈！
                            if (curStateNow.vodDetailError != null && curStateNow.currentVodDetail == null) {
                                val spiderMgr = apiClient.tvBoxSpiderManager
                                val allMap = allVodSources.value.associateBy { it.key }
                                val autoAlt = matched.firstOrNull { cand ->
                                    val k = "${cand.sourceKey}_${cand.vodId}"
                                    val src = allMap[cand.sourceKey]
                                    k !in triedVodVariantIds &&
                                        (src?.isSpider != true || spiderMgr?.canProbeSpiderSource(src) == true)
                                }
                                if (autoAlt != null) {
                                    switchVodSource(
                                        variant = autoAlt,
                                        isAutoSwitch = true,
                                        customToast = "原片源失效，已自动切换至：${autoAlt.sourceName}",
                                    )
                                }
                            } else if (!earlyProbeTriggered && matched.size >= 2 && curStateNow.currentVodDetail != null && !curStateNow.vodSpeedTesting) {
                                // 不再死等最慢采集源超时：攒够 5 源立刻开测，或 1.5s 后先测已找到的首批片源
                                if (matched.size >= 5) {
                                    earlyProbeTriggered = true
                                    earlyProbeTimerJob?.cancel()
                                    probeVodSources(autoSelectFastest = false, silent = true, maxVariants = 5)
                                } else if (earlyProbeTimerJob == null) {
                                    earlyProbeTimerJob = launch {
                                        delay(1_500L)
                                        val latestState = _uiState.value
                                        val latestCur = latestState.selectedVodItem
                                        if (!earlyProbeTriggered &&
                                            latestCur?.sourceKey == anchor.sourceKey &&
                                            latestCur.vodId == anchor.vodId &&
                                            latestState.vodSourceVariants.size >= 2 &&
                                            !latestState.vodSpeedTesting
                                        ) {
                                            earlyProbeTriggered = true
                                            probeVodSources(autoSelectFastest = false, silent = true, maxVariants = 5)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            earlyProbeTimerJob?.cancel()

            val curItem = _uiState.value.selectedVodItem
            val allVariants = VodAggregator.findAlternatives(anchor, rawSameTitle.values.toList())
            if (curItem?.sourceKey == anchor.sourceKey && curItem.vodId == anchor.vodId && allVariants.size > 1) {
                val epIdx = _uiState.value.currentEpisodeIndex.coerceAtLeast(0)
                val cachedMap = vodSpeedTester.getCachedOutcomes(allVariants, epIdx)
                _uiState.update {
                    it.copy(
                        vodSourceVariants = allVariants,
                        vodSpeedOutcomes = cachedMap.ifEmpty { it.vodSpeedOutcomes },
                        vodSpeedProgress = if (cachedMap.isNotEmpty()) formatSpeedSummary(cachedMap, allVariants.size, fromCache = true) else it.vodSpeedProgress,
                    )
                }
                if (!_uiState.value.vodSpeedTesting) {
                    probeVodSources(
                        autoSelectFastest = false,
                        silent = true,
                        maxVariants = 5,
                    )
                }
            }
        }
    }

    /** 并发测速片源：自动起播默认仅测前 5 个源并择优（不覆盖历史/手动选择）；手动点击「测速」测全部源与全部非扫码线路 */
    fun probeVodSources(
        autoSelectFastest: Boolean = false,
        silent: Boolean = false,
        maxVariants: Int = Int.MAX_VALUE,
    ) {
        val st = _uiState.value
        val variants = st.vodSourceVariants
        if (variants.size <= 1) {
            if (!silent) showToast("当前影片仅 1 个片源")
            return
        }
        if (st.vodSpeedTesting && !autoSelectFastest && !silent) {
            vodSpeedJob?.cancel()
            _uiState.update { it.copy(vodSpeedTesting = false, vodSpeedProgress = "测速已停止") }
            return
        }

        vodSpeedJob?.cancel()
        val curItem = st.selectedVodItem
        val allSourcesMap = allVodSources.value.associateBy { it.key }
        val sourceOrderIndex = allVodSources.value.withIndex().associate { it.value.key to it.index }
        val orderedByConfig = variants.sortedBy { sourceOrderIndex[it.sourceKey] ?: Int.MAX_VALUE }
        // 自动静默测速（进播放时）：放行 MacCMS 直链源 + 免登直采 TVBox 爬虫 + 已持久化授权的网盘爬虫；
        // 当前正在前台解析/起播的爬虫源跳过后台并发重复探测（避免与前台 playerContent 争抢爬虫或干扰扫码，起播后由 markCurrentVodSourceReady 自动回填耗时）
        val spiderMgr = apiClient.tvBoxSpiderManager
        val curIsSpider = curItem != null && allSourcesMap[curItem.sourceKey]?.isSpider == true
        val eligiblePool = if (silent) {
            orderedByConfig.filter { v ->
                val isCurrent = curItem != null && v.sourceKey == curItem.sourceKey && v.vodId == curItem.vodId
                val src = allSourcesMap[v.sourceKey]
                if (isCurrent && src?.isSpider == true) {
                    false
                } else {
                    isCurrent || src?.isSpider != true || spiderMgr?.canProbeSpiderSource(src) == true
                }
            }
        } else {
            orderedByConfig.filter { v ->
                val isCurrent = curItem != null && v.sourceKey == curItem.sourceKey && v.vodId == curItem.vodId
                !(isCurrent && curIsSpider && vodPlayResolveJob?.isActive == true)
            }
        }
        if (eligiblePool.isEmpty()) return
        val targetVariants = if (maxVariants < eligiblePool.size) {
            val top = eligiblePool.take(maxVariants).toMutableList()
            if (curItem != null && !curIsSpider && top.none { it.sourceKey == curItem.sourceKey && it.vodId == curItem.vodId }) {
                if (top.isNotEmpty()) top[top.lastIndex] = curItem else top.add(curItem)
            }
            top
        } else {
            eligiblePool
        }
        val isSubset = targetVariants.size < variants.size

        val targetEpisode = st.currentEpisodeIndex.coerceAtLeast(0)
        val cachedNow = vodSpeedTester.getCachedOutcomes(targetVariants, targetEpisode)
        val allCached = cachedNow.size == targetVariants.size
        // 手动点「测速」且全部结果仍在 5 分钟缓存期内 → 强制重新测速；自动前5源测速或点「选最速」直接复用缓存
        val forceRefresh = !silent && !autoSelectFastest && allCached

        val preloaded = buildMap<String, VideoDetail> {
            st.vodSpeedOutcomes.forEach { (k, v) -> v.detail?.let { put(k, it) } }
            cachedNow.forEach { (k, v) -> v.detail?.let { put(k, it) } }
            val activeItem = st.selectedVodItem
            val activeDetail = st.currentVodDetail
            if (activeItem != null && activeDetail != null) {
                put("${activeItem.sourceKey}_${activeItem.vodId}", activeDetail)
            }
        }

        val scopePrefix = if (isSubset) "前${targetVariants.size}源测速" else "测速"
        _uiState.update {
            it.copy(
                vodSpeedTesting = true,
                vodSpeedOutcomes = if (forceRefresh) emptyMap() else (it.vodSpeedOutcomes + cachedNow),
                vodSpeedProgress = if (forceRefresh) "重新测速 0/${targetVariants.size}" else "$scopePrefix ${cachedNow.size}/${targetVariants.size}",
            )
        }
        if (!silent) {
            showToast(
                when {
                    autoSelectFastest -> "正在测速全部 ${targetVariants.size} 个片源并自动选最速..."
                    forceRefresh -> "正在重新测速全部 ${targetVariants.size} 个片源..."
                    cachedNow.isNotEmpty() -> "复用 ${cachedNow.size} 条缓存，测速其余 ${targetVariants.size - cachedNow.size} 个片源..."
                    else -> "正在测速全部 ${targetVariants.size} 个片源..."
                }
            )
        }

        val targetKeys = targetVariants.map { "${it.sourceKey}_${it.vodId}" }.toSet()
        vodSpeedJob = viewModelScope.launch {
            var doneCount = 0
            vodSpeedTester.probeVariants(
                variants = targetVariants,
                allVodSources = allVodSources.value,
                episodeIndex = targetEpisode,
                config = st.serverConfig,
                serverVerified = false,
                preloadedDetails = preloaded,
                forceRefresh = forceRefresh,
            ).catch { err ->
                _uiState.update {
                    it.copy(vodSpeedTesting = false, vodSpeedProgress = "测速异常：${err.message}")
                }
            }.collect { outcome ->
                doneCount++
                _uiState.update { cur ->
                    // 若当前片源已经成功起播且正在流畅播放，绝不用后台测速的失败结果把已可用的片源覆盖成「不可用」
                    val curPlayingKey = cur.selectedVodItem?.let { "${it.sourceKey}_${it.vodId}" }
                    val existing = cur.vodSpeedOutcomes[outcome.variantKey]
                    val keepExistingOk = !outcome.ok &&
                        outcome.variantKey == curPlayingKey &&
                        (existing?.ok == true || playbackEngine.state.value.isPlaying)
                    val mergedOutcome = if (keepExistingOk) {
                        existing ?: outcome.copy(ok = true, error = null)
                    } else {
                        outcome
                    }
                    cur.copy(
                        vodSpeedOutcomes = cur.vodSpeedOutcomes + (outcome.variantKey to mergedOutcome),
                        vodSpeedProgress = "$scopePrefix $doneCount/${targetVariants.size}",
                    )
                }
            }

            val allOutcomes = _uiState.value.vodSpeedOutcomes
            val scopedOutcomes = if (isSubset) allOutcomes.filterKeys { it in targetKeys } else allOutcomes
            val bestOutcome = scopedOutcomes.values.filter { it.ok }.minByOrNull { it.rankScore() }
            val summaryText = if (isSubset) {
                "前${targetVariants.size}源 · " + formatSpeedSummary(scopedOutcomes, targetVariants.size, fromCache = false)
            } else {
                formatSpeedSummary(allOutcomes, variants.size, fromCache = false)
            }
            _uiState.update {
                it.copy(
                    vodSpeedTesting = false,
                    vodSpeedProgress = summaryText,
                )
            }

            if (autoSelectFastest && (!silent || (!vodManualSourceLocked && app.isMainWindowFocused))) {
                if (bestOutcome != null) {
                    val bestVariant = variants.find { "${it.sourceKey}_${it.vodId}" == bestOutcome.variantKey }
                    if (bestVariant != null) {
                        val cur = _uiState.value.selectedVodItem
                        if (cur?.sourceKey == bestVariant.sourceKey && cur.vodId == bestVariant.vodId) {
                            // 同源下若测出更快的线路：手动选最速或当前尚未流畅起播时顺滑切至该最快线路，使用明确测速优选提示（绝不误报「当前线路异常」）
                            val bestRouteIdx = bestOutcome.detail?.selectedRouteIndex ?: -1
                            val curDetail = _uiState.value.currentVodDetail
                            val canSwitchRoute = curDetail != null &&
                                bestRouteIdx in curDetail.routes.indices &&
                                bestRouteIdx != curDetail.selectedRouteIndex &&
                                (!silent || !playbackEngine.state.value.isPlaying)
                            if (canSwitchRoute && curDetail != null) {
                                val routeFlag = curDetail.routes[bestRouteIdx].flag.ifBlank { "线路${bestRouteIdx + 1}" }
                                switchVodPlayRoute(
                                    routeIndex = bestRouteIdx,
                                    isAutoFallback = silent,
                                    customToast = "已切换最速线路：$routeFlag (${bestOutcome.formatBadge()})",
                                )
                            } else if (!silent) {
                                showToast("当前已是最速片源：${bestVariant.sourceName} (${bestOutcome.formatBadge()})")
                            }
                        } else {
                            val toastText = if (silent) {
                                "前${targetVariants.size}源测速优选：${bestVariant.sourceName} (${bestOutcome.formatBadge()})"
                            } else {
                                "已切换最速片源：${bestVariant.sourceName} (${bestOutcome.formatBadge()})"
                            }
                            switchVodSource(bestVariant, isAutoSwitch = silent, customToast = toastText)
                        }
                    }
                } else if (!silent) {
                    showToast("所有片源测速均不可用，建议检查网络或开启代理")
                }
            }
        }
    }

    private fun formatSpeedSummary(
        outcomes: Map<String, VodSourceSpeedOutcome>,
        total: Int,
        fromCache: Boolean,
    ): String {
        val okCount = outcomes.values.count { it.ok }
        val best = outcomes.values.filter { it.ok }.minByOrNull { it.rankScore() }
        val prefix = if (fromCache) "缓存 " else ""
        return if (best != null) {
            "${prefix}可用 $okCount/$total · 最速 ${best.sourceName} (${best.formatBadge()})"
        } else {
            "${prefix}暂无可用片源 ($okCount/$total)"
        }
    }

    /** 一键切换到最速片源：已有测速结果立即切换，否则自动测速后切换 */
    fun selectFastestVodSource() {
        val st = _uiState.value
        val variants = st.vodSourceVariants
        if (variants.size <= 1) {
            showToast("当前仅 1 个片源")
            return
        }
        val bestOutcome = st.vodSpeedOutcomes.values.filter { it.ok }.minByOrNull { it.rankScore() }
        if (bestOutcome == null) {
            probeVodSources(autoSelectFastest = true, silent = false)
            return
        }
        val bestVariant = variants.find { "${it.sourceKey}_${it.vodId}" == bestOutcome.variantKey } ?: return
        val cur = st.selectedVodItem
        if (cur?.sourceKey == bestVariant.sourceKey && cur.vodId == bestVariant.vodId) {
            val bestRouteIdx = bestOutcome.detail?.selectedRouteIndex ?: -1
            val curDetail = st.currentVodDetail
            if (curDetail != null && bestRouteIdx in curDetail.routes.indices && bestRouteIdx != curDetail.selectedRouteIndex) {
                val routeFlag = curDetail.routes[bestRouteIdx].flag.ifBlank { "线路${bestRouteIdx + 1}" }
                switchVodPlayRoute(
                    routeIndex = bestRouteIdx,
                    isAutoFallback = false,
                    customToast = "已切换最速线路：$routeFlag (${bestOutcome.formatBadge()})",
                )
            } else {
                showToast("当前已是最速片源：${bestVariant.sourceName} (${bestOutcome.formatBadge()})")
            }
        } else {
            switchVodSource(
                variant = bestVariant,
                isAutoSwitch = false,
                customToast = "已切换最速片源：${bestVariant.sourceName} (${bestOutcome.formatBadge()})",
            )
        }
    }

    /** 详情页一键换源：保留当前集数与播放进度；手动点选永不被旧失败标记阻拦 */
    fun switchVodSource(
        variant: SearchResultItem,
        isAutoSwitch: Boolean = false,
        customToast: String? = null,
    ) {
        val st = _uiState.value
        val isSameVariant = st.selectedVodItem?.sourceKey == variant.sourceKey && st.selectedVodItem.vodId == variant.vodId
        if (isSameVariant && (isAutoSwitch || (playbackEngine.state.value.isPlaying && st.vodDetailError == null))) return
        if (!isAutoSwitch) {
            vodManualSourceLocked = true
            triedPlayRouteIndices.clear()
        activePlayingRouteIndex = -1
            clearPendingAuthRetry()
            val vKey = "${variant.sourceKey}_${variant.vodId}"
            if (st.vodSpeedOutcomes[vKey]?.ok == false) {
                _uiState.update { it.copy(vodSpeedOutcomes = it.vodSpeedOutcomes - vKey) }
            }
        }
        val keepEpisode = st.currentEpisodeIndex.coerceAtLeast(0)
        val keepPos = playbackEngine.currentPositionMs()
        showToast(
            customToast ?: if (isAutoSwitch) "当前片源连接异常，已自动切换：${variant.sourceName}"
            else if (isSameVariant) "正在重新加载：${variant.sourceName}"
            else "正在切换片源：${variant.sourceName}"
        )
        openVodDetail(
            item = variant,
            resumeEpisode = keepEpisode,
            resumePositionMs = keepPos,
            variants = st.vodSourceVariants,
            resetTriedVariants = !isAutoSwitch,
            preserveSpeedResults = true,
            respectExistingSource = true,
        )
    }

    private var preferredRouteFlag: String? = null
    private var vodManualSourceLocked: Boolean = false
    private val triedPlayRouteIndices = mutableSetOf<Int>()
    private var vodPlayResolveSeq: Long = 0L
    // 记录当前真正在播的线路下标，避免切去未扫码新线路时被旧线路的 isPlaying/playback 状态误拦重复点击与扫码后自动起播
    private var activePlayingRouteIndex: Int = -1
    // 锚定用户当前真正观看的目标集数（跨线路/跨源切换时按集名与集号精准对齐，绝不被短线路截断或临时 -1 重置成第 1 集）
    private var anchorEpisodeIndex: Int = -1
    private var anchorEpisodeName: String? = null
    private var anchorEpisodeNumber: Int? = null

    private fun updateEpisodeAnchor(index: Int, episodeName: String?, filmTitle: String?) {
        if (index < 0) return
        anchorEpisodeIndex = index
        anchorEpisodeName = episodeName?.trim()?.takeIf { it.isNotEmpty() }
        anchorEpisodeNumber = com.fongmi.android.tv.libre.player.NativeDanmakuRepository
            .extractEpisodeNumberOrNull(episodeName, filmTitle)
    }

    private fun matchEpisodeIndexForRoute(
        targetEpisodes: List<com.fongmi.android.tv.libre.data.model.EpisodeItem>,
        filmTitle: String?,
        fallbackIndex: Int = anchorEpisodeIndex,
    ): Int {
        if (targetEpisodes.isEmpty()) return 0
        val desiredName = anchorEpisodeName?.trim().orEmpty()
        if (desiredName.isNotEmpty()) {
            val exactNameIdx = targetEpisodes.indexOfFirst { it.name?.trim().equals(desiredName, ignoreCase = true) }
            if (exactNameIdx >= 0) return exactNameIdx
        }
        val desiredNum = anchorEpisodeNumber
        if (desiredNum != null) {
            val exactNumIdx = targetEpisodes.indexOfFirst { ep ->
                com.fongmi.android.tv.libre.player.NativeDanmakuRepository
                    .extractEpisodeNumberOrNull(ep.name, filmTitle) == desiredNum
            }
            if (exactNumIdx >= 0) return exactNumIdx
        }
        val safeBase = if (fallbackIndex >= 0) fallbackIndex else 0
        return safeBase.coerceIn(0, targetEpisodes.lastIndex)
    }

    /**
     * 通用线路偏好匹配（无硬编码网盘词表）：
     * 1. 精确同名（如 `夸父原1` → `夸父原1`）；
     * 2. 去尾部数字序号后的前缀一致（如 `夸父原1` → `夸父原`，命中 `夸父原2`）；
     * 3. 前 2 字符词干一致（如 `夸父原1` → `夸父`，命中 `夸父智1`）；
     * 同时跳过已知需要扫码授权的线路。
     */
    private fun applyPreferredPlayRoute(detail: VideoDetail, sourceKey: String): VideoDetail {
        if (detail.routes.size <= 1) return detail
        val spiderMgr = apiClient.tvBoxSpiderManager
        val source = allVodSources.value.find { it.key == sourceKey }
        fun isAllowed(idx: Int): Boolean {
            val r = detail.routes.getOrNull(idx) ?: return false
            return r.episodes.isNotEmpty() &&
                (if (source != null) spiderMgr?.canProbeSpiderRoute(source, r.flag) else spiderMgr?.canProbeSpiderRoute(sourceKey, r.flag)) != false
        }

        val pref = preferredRouteFlag?.trim().orEmpty()
        var matchedIdx = -1
        if (pref.isNotEmpty()) {
            val prefPrefix = normalizeRoutePrefix(pref)
            val prefStem = prefPrefix.take(2)
            matchedIdx = detail.routes.indices.firstOrNull { i ->
                isAllowed(i) && detail.routes[i].flag.equals(pref, ignoreCase = true)
            } ?: detail.routes.indices.firstOrNull { i ->
                isAllowed(i) && prefPrefix.length >= 2 &&
                    normalizeRoutePrefix(detail.routes[i].flag).equals(prefPrefix, ignoreCase = true)
            } ?: detail.routes.indices.firstOrNull { i ->
                isAllowed(i) && prefStem.length >= 2 &&
                    normalizeRoutePrefix(detail.routes[i].flag).startsWith(prefStem, ignoreCase = true)
            } ?: -1
        }
        // 若默认选中的线路已知要扫码，优先挑一条不需要扫码的线路
        if (matchedIdx < 0 && !isAllowed(detail.selectedRouteIndex)) {
            matchedIdx = detail.routes.indices.firstOrNull { isAllowed(it) } ?: -1
        }
        if (matchedIdx < 0 || matchedIdx == detail.selectedRouteIndex) return detail
        val chosen = detail.routes[matchedIdx]
        return detail.copy(
            selectedRouteIndex = matchedIdx,
            episodes = chosen.episodes.map { it.url },
            episodeItems = chosen.episodes,
        )
    }

    private fun normalizeRoutePrefix(flag: String): String =
        flag.trim().replace(Regex("[0-9\\s._\\-()（）]+$"), "")

    /** 清理 TVBox 网盘爬虫保存的 Cookie / 授权记录并重置偏好线路与测速缓存 */
    fun clearCloudDriveCookies() {
        viewModelScope.launch {
            preferredRouteFlag = null
            vodSpeedTester.clearCache()
            val cleared = apiClient.tvBoxSpiderManager?.clearCloudDriveCookies() ?: 0
            if (cleared > 0) {
                showToast("已清理 $cleared 项网盘 Cookie 与授权记录，下次播放需重新扫码")
            } else {
                showToast("当前没有可清理的网盘 Cookie 记录")
            }
        }
    }

    /** 详情页切换同一片源下的播放线路（支持用户手动切换、取消扫码后重选同一线路、测速优选及失败自动回退） */
    fun switchVodPlayRoute(
        routeIndex: Int,
        isAutoFallback: Boolean = false,
        customToast: String? = null,
    ) {
        val st = _uiState.value
        val detail = st.currentVodDetail ?: return
        if (routeIndex !in detail.routes.indices) return
        val isSameRoute = routeIndex == detail.selectedRouteIndex
        val isSameRoutePlaying = isSameRoute && activePlayingRouteIndex == routeIndex && playbackEngine.state.value.isPlaying
        if (isSameRoute && (isAutoFallback || isSameRoutePlaying)) return
        val chosen = detail.routes[routeIndex]
        val filmTitle = detail.videoInfo.title?.takeIf { it.isNotBlank() } ?: st.selectedVodItem?.name
        // 首次切线路前，如果尚未建立集数锚点，则先记住当前实际在看的分集名与集号
        if (anchorEpisodeIndex < 0 && st.currentEpisodeIndex >= 0) {
            val curEps = detail.normalizedEpisodes()
            val curEp = curEps.getOrNull(st.currentEpisodeIndex)
            updateEpisodeAnchor(st.currentEpisodeIndex, curEp?.name, filmTitle)
        }
        if (!isAutoFallback) {
            vodManualSourceLocked = true
            triedPlayRouteIndices.clear()
        activePlayingRouteIndex = -1
            clearPendingAuthRetry()
            if (chosen.flag.isNotBlank()) preferredRouteFlag = chosen.flag
            val curItem = st.selectedVodItem
            if (curItem != null) {
                val vKey = "${curItem.sourceKey}_${curItem.vodId}"
                if (st.vodSpeedOutcomes[vKey]?.ok == false) {
                    _uiState.update { it.copy(vodSpeedOutcomes = it.vodSpeedOutcomes - vKey) }
                }
            }
        }
        val updatedDetail = detail.copy(
            selectedRouteIndex = routeIndex,
            episodes = chosen.episodes.map { it.url },
            episodeItems = chosen.episodes,
        )
        val fallbackIdx = if (anchorEpisodeIndex >= 0) anchorEpisodeIndex else st.currentEpisodeIndex.coerceAtLeast(0)
        val keepEp = matchEpisodeIndexForRoute(chosen.episodes, filmTitle, fallbackIndex = fallbackIdx)
        val keepPos = playbackEngine.currentPositionMs()
        // 切到新线路或重试当前未播线路前，先停掉旧线路的播放器引擎（保留全屏态），
        // 既避免扫码时旧线路仍在后台发声，也确保新线路可随时再次点击弹出二维码且扫码后能自动起播
        if (st.playback?.isLive == false) {
            playbackEngine.stop()
        }
        activePlayingRouteIndex = -1
        _uiState.update {
            it.copy(
                currentVodDetail = updatedDetail,
                currentEpisodeIndex = if (chosen.episodes.isNotEmpty()) keepEp else it.currentEpisodeIndex,
            )
        }
        showToast(
            customToast ?: when {
                isAutoFallback -> "当前线路异常，已自动切换线路：${chosen.flag}"
                isSameRoute -> "正在重试线路：${chosen.flag}"
                else -> "已切换线路：${chosen.flag}"
            }
        )
        if (chosen.episodes.isNotEmpty()) {
            playVodEpisode(
                index = keepEp,
                startPositionMs = keepPos,
                manualRouteSelection = !isAutoFallback,
                updateAnchorEpisode = false,
                forceReplaySameEpisode = true,
            )
        }
    }

    /** 当前点播片源成功起播时：纠正可用状态、清除该线路扫码受阻标记并记住偏好线路 */
    private fun markCurrentVodSourceReady() {
        clearPendingAuthRetry()
        val st = _uiState.value
        val item = st.selectedVodItem ?: return
        st.currentVodDetail?.let { d ->
            val curFlag = d.routes.getOrNull(d.selectedRouteIndex)?.flag.orEmpty()
            if (curFlag.isNotBlank()) {
                preferredRouteFlag = curFlag
                apiClient.tvBoxSpiderManager?.clearRouteAuthRequired(item.sourceKey, curFlag)
            }
        }
        val vKey = "${item.sourceKey}_${item.vodId}"
        val existing = st.vodSpeedOutcomes[vKey]
        if (existing == null || !existing.ok) {
            val elapsed = if (vodLoadStartMs > 0L) (System.currentTimeMillis() - vodLoadStartMs).toInt().coerceIn(50, 30_000) else 500
            val recovered = VodSourceSpeedOutcome(
                variantKey = vKey,
                sourceName = item.sourceName,
                ok = true,
                latencyMs = elapsed,
                detail = existing?.detail ?: st.currentVodDetail,
            )
            _uiState.update { it.copy(vodSpeedOutcomes = it.vodSpeedOutcomes + (vKey to recovered)) }
        }
    }

    private fun clearPendingAuthRetry() {
        pendingAuthRetryJob?.cancel()
        pendingAuthRetryJob = null
        pendingAuthRetryVariantKey = null
        pendingAuthRetryEpisodeIndex = -1
    }

    /** 用户扫完网盘二维码关掉弹窗或从网盘 App 返回 LibreTV 时，自动重试播放刚才等待授权的集数 */
    fun onMainWindowFocused() {
        val retryKey = pendingAuthRetryVariantKey ?: return
        val retryEp = pendingAuthRetryEpisodeIndex
        val st = _uiState.value
        val curItem = st.selectedVodItem ?: return
        if ("${curItem.sourceKey}_${curItem.vodId}" != retryKey || retryEp < 0) {
            clearPendingAuthRetry()
            return
        }
        val curRouteIdx = st.currentVodDetail?.selectedRouteIndex ?: -1
        if (activePlayingRouteIndex == curRouteIdx && st.playback != null && !st.playback.isLive && playbackEngine.state.value.isPlaying) {
            clearPendingAuthRetry()
            return
        }
        pendingAuthRetryJob?.cancel()
        pendingAuthRetryJob = viewModelScope.launch {
            kotlinx.coroutines.delay(650L)
            if (!app.isMainWindowFocused) return@launch
            val latest = _uiState.value.selectedVodItem ?: return@launch
            if ("${latest.sourceKey}_${latest.vodId}" != retryKey) return@launch
            clearPendingAuthRetry()
            playVodEpisode(retryEp, isAuthAutoRetry = true)
        }
    }

    private fun isBlockedByCloudAuthPopup(): Boolean {
        if (app.isMainWindowFocused) return false
        val st = _uiState.value
        val curItem = st.selectedVodItem ?: return false
        val source = allVodSources.value.find { it.key == curItem.sourceKey }
        val curFlag = st.currentVodDetail?.let { d ->
            d.routes.getOrNull(d.selectedRouteIndex)?.flag
        }
        return com.fongmi.android.tv.libre.tvbox.TvBoxSpiderManager.mayTriggerCloudAuthDialog(source, curFlag)
    }

    /** 播放/解析失败时的标准二级回退：先尝试同源下的其他可用线路，非手动锁定源时才自动切源；弹出二维码时绝不回退 */
    private fun tryAutoFallbackRouteThenSource(
        failureReason: String = "连接异常",
        allowAutoSwitchSource: Boolean = !vodManualSourceLocked,
    ): Boolean {
        if (isBlockedByCloudAuthPopup()) return false
        if (tryAutoSwitchNextPlayRoute()) return true
        if (!allowAutoSwitchSource) return false
        return tryAutoSwitchNextVodSource(failureReason)
    }

    /** 同源内切换到下一条尚未尝试且未触发扫码的线路（UI 线路高亮同步更新） */
    private fun tryAutoSwitchNextPlayRoute(): Boolean {
        if (isBlockedByCloudAuthPopup()) return false
        val st = _uiState.value
        val detail = st.currentVodDetail ?: return false
        val item = st.selectedVodItem ?: return false
        if (detail.routes.size <= 1) return false

        triedPlayRouteIndices.add(detail.selectedRouteIndex)
        val spiderMgr = apiClient.tvBoxSpiderManager
        val source = allVodSources.value.find { it.key == item.sourceKey }
        val nextIdx = detail.routes.indices.firstOrNull { idx ->
            idx !in triedPlayRouteIndices &&
                detail.routes[idx].episodes.isNotEmpty() &&
                (if (source != null) spiderMgr?.canProbeSpiderRoute(source, detail.routes[idx].flag) else spiderMgr?.canProbeSpiderRoute(item.sourceKey, detail.routes[idx].flag)) != false
        } ?: return false

        switchVodPlayRoute(nextIdx, isAutoFallback = true)
        return true
    }

    /** 起播/解析失败时：若正在弹网盘扫码二维码则绝不判失效/切源；否则标记异常并严格跳过所有已尝试与已知异常片源 */
    private fun tryAutoSwitchNextVodSource(failureReason: String = "连接异常"): Boolean {
        if (isBlockedByCloudAuthPopup()) return false
        val st = _uiState.value
        val curItem = st.selectedVodItem
        var outcomes = st.vodSpeedOutcomes
        if (curItem != null) {
            val curKey = "${curItem.sourceKey}_${curItem.vodId}"
            triedVodVariantIds.add(curKey)
            if (outcomes[curKey]?.ok != false) {
                val failedOutcome = VodSourceSpeedOutcome(
                    variantKey = curKey,
                    sourceName = curItem.sourceName,
                    ok = false,
                    error = failureReason,
                )
                outcomes = outcomes + (curKey to failedOutcome)
                _uiState.update { it.copy(vodSpeedOutcomes = it.vodSpeedOutcomes + (curKey to failedOutcome)) }
            }
        }
        if (st.vodSourceVariants.size <= 1) return false
        val allSourcesMap = allVodSources.value.associateBy { it.key }
        val spiderMgr = apiClient.tvBoxSpiderManager
        val candidates = st.vodSourceVariants.filter { v ->
            val vKey = "${v.sourceKey}_${v.vodId}"
            val src = allSourcesMap[v.sourceKey]
            val canAutoUse = src?.isSpider != true || spiderMgr?.canProbeSpiderSource(src) == true
            canAutoUse && !triedVodVariantIds.contains(vKey) && outcomes[vKey]?.ok != false
        }
        val next = candidates
            .minByOrNull { outcomes["${it.sourceKey}_${it.vodId}"]?.rankScore() ?: (Long.MAX_VALUE - 1) }
            ?: return false
        switchVodSource(next, isAutoSwitch = true)
        return true
    }

    /** 手动循环切换下一个同名片源（自动跳过已知异常片源，按测速可用顺序切换） */
    fun cycleNextVodSource() {
        val st = _uiState.value
        val list = st.vodSourceVariants
        if (list.size <= 1) {
            showToast("暂无其他同名片源可切换")
            return
        }
        val outcomes = st.vodSpeedOutcomes
        val curKey = st.selectedVodItem?.let { "${it.sourceKey}_${it.vodId}" }
        val healthyOthers = list.filter { v ->
            val k = "${v.sourceKey}_${v.vodId}"
            k == curKey || outcomes[k]?.ok != false
        }
        if (healthyOthers.size <= 1 && list.any { "${it.sourceKey}_${it.vodId}" != curKey }) {
            showToast("其余同名片源均已检测异常")
            return
        }
        val pool = if (healthyOthers.size > 1) healthyOthers else list
        val sorted = if (outcomes.isNotEmpty()) {
            pool.sortedBy { outcomes["${it.sourceKey}_${it.vodId}"]?.rankScore() ?: (Long.MAX_VALUE - 1) }
        } else pool
        val curIdx = sorted.indexOfFirst {
            it.sourceKey == st.selectedVodItem?.sourceKey && it.vodId == st.selectedVodItem?.vodId
        }
        val next = sorted[(curIdx + 1).coerceAtLeast(0) % sorted.size]
        switchVodSource(next, isAutoSwitch = false)
    }

    fun closeVodDetail() {
        vodSpeedJob?.cancel()
        vodAltDiscoveryJob?.cancel()
        vodPlayResolveJob?.cancel()
        danmakuLoadJob?.cancel()
        _danmakuItems.value = emptyList()
        _uiState.update { it.copy(danmakuLoading = false, danmakuSourceLabel = null) }
        clearPendingAuthRetry()
        triedPlayRouteIndices.clear()
        activePlayingRouteIndex = -1
        vodPlayResolveSeq += 1L
        activePlayingRouteIndex = -1
        anchorEpisodeIndex = -1
        anchorEpisodeName = null
        anchorEpisodeNumber = null
        if (_uiState.value.playback?.isLive == false) {
            stopPlayback()
        }
        val returnTab = vodDetailReturnTab
        vodDetailReturnTab = null
        _uiState.update {
            it.copy(
                currentTab = returnTab ?: it.currentTab,
                hasTabBackStack = tabBackStack.isNotEmpty(),
                selectedVodItem = null,
                vodSourceVariants = emptyList(),
                vodSpeedOutcomes = emptyMap(),
                vodSpeedTesting = false,
                vodSpeedProgress = "",
                currentVodDetail = null,
                vodDetailError = null,
            )
        }
    }

    fun playVodEpisode(
        index: Int,
        fullscreen: Boolean = false,
        startPositionMs: Long = -1L,
        isAuthAutoRetry: Boolean = false,
        manualRouteSelection: Boolean = false,
        updateAnchorEpisode: Boolean = true,
        forceReplaySameEpisode: Boolean = false,
    ) {
        val st = _uiState.value
        val detail = st.currentVodDetail ?: return
        // 再次点击/遥控器确认当前正在播的集数且属于当前线路 → 零重载极速全屏（切换线路/重选未播线路时不走全屏短路）
        if (!forceReplaySameEpisode &&
            !fullscreen &&
            startPositionMs < 0L &&
            st.currentEpisodeIndex == index &&
            activePlayingRouteIndex == detail.selectedRouteIndex &&
            st.playback != null &&
            !st.playback.isLive &&
            !st.playback.isFullscreen
        ) {
            setPlayerFullscreen(true)
            return
        }
        val eps = detail.normalizedEpisodes()
        if (index !in eps.indices) return
        val ep = eps[index]
        val title = detail.videoInfo.title ?: st.selectedVodItem?.name ?: "影视点播"
        if (updateAnchorEpisode || anchorEpisodeIndex < 0) {
            updateEpisodeAnchor(index, ep.name, title)
        }
        val item = st.selectedVodItem
        val source = item?.let { itItem -> allVodSources.value.find { it.key == itItem.sourceKey } }
        val skipIntroSecForFilm = skipIntroSecForCurrentVod(title)
        val skipOutroSecForFilm = skipOutroSecForCurrentVod(title)
        playbackEngine.setSkipOutroMs(skipOutroSecForFilm * 1000L)
        val skipIntroMs = skipIntroSecForFilm.coerceAtLeast(0) * 1000L
        val resolvedStart = if (startPositionMs >= 0L) {
            if (startPositionMs == 0L && skipIntroMs > 0L) skipIntroMs else startPositionMs
        } else {
            val saved = if (item != null) {
                watchHistory.value.find {
                    it.sourceKey == item.sourceKey && it.vodId == item.vodId && it.episodeIndex == index
                }
            } else null
            saved?.positionMs?.takeIf { it > 3_000L } ?: skipIntroMs
        }
        val usedSkipIntro = skipIntroMs > 0L && resolvedStart == skipIntroMs && (startPositionMs <= 0L)

        fun startResolvedPlayback(
            rawPlayUrl: String,
            playHeaders: Map<String, String>,
        ) {
            vodLoadStartMs = System.currentTimeMillis()
            activePlayingRouteIndex = detail.selectedRouteIndex
            val curState = _uiState.value
            val candidates = apiClient.buildVodPlayCandidates(rawPlayUrl, curState.serverConfig, false)
            val first = candidates.firstOrNull() ?: (rawPlayUrl to "直连")
            val curRouteFlag = detail.routes.getOrNull(detail.selectedRouteIndex)?.flag.orEmpty()
            android.util.Log.i(
                "LibreTV-Play",
                "play source=${item?.sourceName ?: source?.name}(${item?.sourceKey}) route=$curRouteFlag ep=${index + 1}:${ep.name} badge=${first.second} url=${first.first.take(140)}",
            )
            _uiState.update {
                it.copy(
                    currentEpisodeIndex = index,
                    playback = ActivePlayback(
                        title = title,
                        subtitle = ep.name ?: "第${index + 1}集",
                        rawUrl = rawPlayUrl,
                        playableUrl = first.first,
                        isLive = false,
                        routeBadge = first.second,
                        candidates = candidates,
                        candidateIndex = 0,
                        isFullscreen = fullscreen || (it.playback?.isFullscreen == true),
                        headers = playHeaders,
                    ),
                )
            }
            playbackEngine.load(
                playableUrl = first.first,
                isLive = false,
                startPositionMs = resolvedStart,
                forceReload = true,
                headers = playHeaders,
            )
            if (_uiState.value.danmakuEnabled) {
                startDanmakuForCurrentVod(startPositionMs = resolvedStart)
            }
            if (usedSkipIntro) {
                showToast("已为本剧跳过片头 ${skipIntroSecForFilm} 秒")
            } else if (resolvedStart > 3_000L) {
                showToast("已续播至 ${formatBriefTime(resolvedStart)}")
            }
            if (item != null) {
                val prevDur = watchHistory.value
                    .find { it.sourceKey == item.sourceKey && it.vodId == item.vodId && it.episodeIndex == index }
                    ?.durationMs ?: 0L
                saveWatchHistoryEntry(
                    item = item,
                    title = title,
                    cover = detail.videoInfo.cover ?: item.pic,
                    episodeIndex = index,
                    episodeName = ep.name ?: "第${index + 1}集",
                    routeFlag = curRouteFlag.takeIf { it.isNotBlank() },
                    positionMs = resolvedStart,
                    durationMs = prevDur,
                )
            }
        }

        vodPlayResolveJob?.cancel()
        val requestToken = ++vodPlayResolveSeq
        danmakuLoadJob?.cancel()
        _danmakuItems.value = emptyList()
        _uiState.update { it.copy(danmakuLoading = false, danmakuSourceLabel = null) }
        clearPendingAuthRetry()
        if (source != null && source.isSpider) {
            vodLoadStartMs = System.currentTimeMillis()
            _uiState.update { it.copy(currentEpisodeIndex = index) }
            vodPlayResolveJob = viewModelScope.launch {
                apiClient.resolveVodEpisodePlay(source, ep, allowTriggerAuth = true)
                    .onSuccess { media ->
                        if (requestToken != vodPlayResolveSeq) return@onSuccess
                        val cur = _uiState.value.selectedVodItem
                        if (cur?.sourceKey != item?.sourceKey || cur?.vodId != item?.vodId) return@onSuccess
                        startResolvedPlayback(media.url, media.headers)
                    }
                    .onFailure { err ->
                        if (requestToken != vodPlayResolveSeq) return@onFailure
                        val cur = _uiState.value.selectedVodItem
                        if (cur?.sourceKey != item?.sourceKey || cur?.vodId != item?.vodId) return@onFailure
                        val isAuthPending = err is com.fongmi.android.tv.libre.tvbox.TvBoxAuthPendingException ||
                            (!app.isMainWindowFocused && com.fongmi.android.tv.libre.tvbox.TvBoxSpiderManager.mayTriggerCloudAuthDialog(source, ep.flag))
                        if (isAuthPending) {
                            apiClient.tvBoxSpiderManager?.markRouteAuthRequired(source.key, ep.flag.orEmpty())
                            val vKey = "${item.sourceKey}_${item.vodId}"
                            val curOut = _uiState.value.vodSpeedOutcomes[vKey]
                            if (curOut == null || !curOut.ok) {
                                val driveLabel = com.fongmi.android.tv.libre.tvbox.TvBoxSpiderManager
                                    .detectCloudDriveFamily(ep.flag)
                                    ?.let { fam -> "需扫码(${com.fongmi.android.tv.libre.tvbox.TvBoxSpiderManager.cloudDriveDisplayName(fam)})" }
                                    ?: "需扫码"
                                val authOutcome = VodSourceSpeedOutcome(
                                    variantKey = vKey,
                                    sourceName = item.sourceName,
                                    ok = false,
                                    detail = curOut?.detail ?: _uiState.value.currentVodDetail,
                                    error = driveLabel,
                                    authRequired = true,
                                )
                                _uiState.update { it.copy(vodSpeedOutcomes = it.vodSpeedOutcomes + (vKey to authOutcome)) }
                            }
                            // 仅在扫码框仍处于展示状态且非自动重试时登记返回自动起播；
                            // 若用户已按返回键关掉扫码框想切其他线路，绝不二次弹窗或判测速失败切走片源！
                            if (!isAuthAutoRetry && !app.isMainWindowFocused) {
                                pendingAuthRetryVariantKey = vKey
                                pendingAuthRetryEpisodeIndex = index
                                showToast("请完成网盘扫码授权，返回后将自动起播")
                            } else {
                                showToast("已取消扫码，可切换其他线路或再次点击重试")
                            }
                            return@onFailure
                        }
                        if (isAuthAutoRetry) {
                            showToast("尚未完成扫码授权，可切换其他线路或点击重试")
                            return@onFailure
                        }
                        // 用户手动点选某条线路（例如专门切去未扫码网盘线路准备扫码）时，绝不擅自跳走其他线路或改动集数！
                        if (manualRouteSelection) {
                            val routeName = ep.flag?.takeIf { it.isNotBlank() } ?: "当前线路"
                            showToast("线路「$routeName」暂未返回地址：${err.message ?: "请重试或切换其他线路"}")
                            return@onFailure
                        }
                        if (!tryAutoFallbackRouteThenSource(failureReason = err.message ?: "解析失败")) {
                            showToast("当前线路解析失败：${err.message}，可切换其他线路或片源")
                        }
                    }
            }
            return
        }

        startResolvedPlayback(ep.url, emptyMap())
    }

    private fun persistCurrentVodProgress(positionMs: Long, durationMs: Long) {
        val st = _uiState.value
        val item = st.selectedVodItem ?: return
        val detail = st.currentVodDetail ?: return
        val idx = st.currentEpisodeIndex
        val eps = detail.normalizedEpisodes()
        if (idx !in eps.indices) return
        // 如果已播完（>95%），进度归零以便下次重看
        val effectivePos = if (durationMs > 0L && positionMs >= (durationMs * 0.95).toLong()) 0L else positionMs
        val curRouteFlag = detail.routes.getOrNull(detail.selectedRouteIndex)?.flag?.takeIf { it.isNotBlank() }
        saveWatchHistoryEntry(
            item = item,
            title = detail.videoInfo.title ?: item.name,
            cover = detail.videoInfo.cover ?: item.pic,
            episodeIndex = idx,
            episodeName = eps[idx].name ?: "第${idx + 1}集",
            routeFlag = curRouteFlag,
            positionMs = effectivePos,
            durationMs = durationMs,
        )
    }

    private fun saveWatchHistoryEntry(
        item: SearchResultItem,
        title: String,
        cover: String?,
        episodeIndex: Int,
        episodeName: String,
        routeFlag: String? = null,
        positionMs: Long,
        durationMs: Long = 0L,
    ) {
        val stSnapshot = _uiState.value
        val curDetail = stSnapshot.currentVodDetail
        val sameWorkVariantKeys = stSnapshot.vodSourceVariants
            .mapTo(HashSet()) { "${it.sourceKey}::${it.vodId}" }
            .apply { add("${item.sourceKey}::${item.vodId}") }
        val resolvedYear = curDetail?.videoInfo?.year?.takeIf { it.isNotBlank() } ?: item.year
        val resolvedType = curDetail?.videoInfo?.typeName?.takeIf { it.isNotBlank() } ?: item.typeName
        val resolvedEpCount = curDetail?.normalizedEpisodes()?.size ?: 0
        viewModelScope.launch {
            val prevSameEpDuration = watchHistory.value
                .firstOrNull { "${it.sourceKey}::${it.vodId}" in sameWorkVariantKeys && it.episodeIndex == episodeIndex }
                ?.durationMs ?: 0L
            val resolvedDurationMs = if (durationMs > 0L) durationMs else prevSameEpDuration
            val entry = WatchHistoryItem(
                sourceKey = item.sourceKey,
                sourceName = item.sourceName,
                sourceUrl = item.sourceUrl ?: allVodSources.value.find { it.key == item.sourceKey }?.url,
                vodId = item.vodId,
                title = title,
                cover = cover,
                year = resolvedYear,
                typeName = resolvedType,
                episodeCount = resolvedEpCount,
                episodeIndex = episodeIndex,
                episodeName = episodeName,
                routeFlag = routeFlag,
                positionMs = positionMs,
                durationMs = resolvedDurationMs,
                updatedAt = System.currentTimeMillis(),
            )
            // 仅替换自身 `(sourceKey, vodId)` 及当前已校验为同一部片的跨源变体记录，绝不误删同名不同片的历史
            val updated = listOf(entry) + watchHistory.value.filterNot {
                "${it.sourceKey}::${it.vodId}" in sameWorkVariantKeys
            }
            store.saveWatchHistory(updated)
            syncFavoriteWatchedIndex(item.sourceKey, item.vodId, sameWorkVariantKeys, episodeIndex, entry.episodeName)
        }
    }

    fun toggleEpisodeDescending() {
        val st = _uiState.value
        val next = !st.episodeDescending
        val curReverse = st.playOrderReverse
        _uiState.update { it.copy(episodeDescending = next) }
        val item = st.selectedVodItem ?: return
        viewModelScope.launch {
            val updated = VodPreferenceResolver.updateOrderMap(
                current = vodOrderPrefs.value,
                sourceKey = item.sourceKey,
                vodId = item.vodId,
                pref = VodOrderPreference(episodeDescending = next, playOrderReverse = curReverse),
            )
            store.saveVodOrderPrefs(updated)
        }
    }

    fun togglePlayOrderReverse() {
        val st = _uiState.value
        val next = !st.playOrderReverse
        val curDesc = st.episodeDescending
        _uiState.update { it.copy(playOrderReverse = next) }
        val item = st.selectedVodItem
        if (item != null) {
            viewModelScope.launch {
                val updated = VodPreferenceResolver.updateOrderMap(
                    current = vodOrderPrefs.value,
                    sourceKey = item.sourceKey,
                    vodId = item.vodId,
                    pref = VodOrderPreference(episodeDescending = curDesc, playOrderReverse = next),
                )
                store.saveVodOrderPrefs(updated)
            }
        }
        showToast(if (next) "本片连播方向：向左播放 (←)" else "本片连播方向：向右播放 (→)")
    }

    /** 根据当前展示排序（正序/倒序）与视觉连播方向（向左/向右）计算真实分集索引步长 */
    private fun resolvedEpisodeStep(st: MainUiState, forward: Boolean): Int {
        val visualDir = if (st.playOrderReverse) -1 else 1 // 向左=-1, 向右=+1
        val baseDelta = if (st.episodeDescending) -visualDir else visualDir
        return if (forward) baseDelta else -baseDelta
    }

    fun hasAdjacentEpisode(forward: Boolean): Boolean {
        val st = _uiState.value
        val total = st.currentVodDetail?.normalizedEpisodes()?.size ?: return false
        val step = resolvedEpisodeStep(st, forward)
        return (st.currentEpisodeIndex + step) in 0 until total
    }

    fun playAdjacentEpisode(forward: Boolean, fullscreen: Boolean = _uiState.value.playback?.isFullscreen == true): Boolean {
        val st = _uiState.value
        val total = st.currentVodDetail?.normalizedEpisodes()?.size ?: return false
        val step = resolvedEpisodeStep(st, forward)
        val target = st.currentEpisodeIndex + step
        if (target in 0 until total) {
            playVodEpisode(target, fullscreen = fullscreen, startPositionMs = 0L)
            return true
        }
        return false
    }

    fun playNextEpisodeIfAvailable(): Boolean {
        return playAdjacentEpisode(forward = true, fullscreen = _uiState.value.playback?.isFullscreen == true)
    }

    fun tryFallbackPlaybackRoute(): Boolean {
        val pb = _uiState.value.playback ?: return false
        val nextIdx = pb.candidateIndex + 1
        if (nextIdx >= pb.candidates.size) return false
        val (nextUrl, nextBadge) = pb.candidates[nextIdx]
        val keepPos = if (pb.isLive) 0L else playbackEngine.currentPositionMs()
        _uiState.update { st ->
            st.copy(
                playback = pb.copy(
                    playableUrl = nextUrl,
                    routeBadge = nextBadge,
                    candidateIndex = nextIdx,
                ),
            )
        }
        playbackEngine.load(playableUrl = nextUrl, isLive = pb.isLive, startPositionMs = keepPos, forceReload = true, headers = pb.headers)
        return true
    }

    /** 手动循环切换播放线路（直连 ⇄ 回退代理 ⇄ 服务端代理），点播自动保留当前进度 */
    fun cyclePlaybackRoute() {
        val pb = _uiState.value.playback ?: return
        if (pb.candidates.size <= 1) {
            showToast("未配置自定义代理线路")
            return
        }
        val nextIdx = (pb.candidateIndex + 1) % pb.candidates.size
        val (nextUrl, nextBadge) = pb.candidates[nextIdx]
        val keepPos = if (pb.isLive) 0L else playbackEngine.currentPositionMs()
        _uiState.update { st ->
            st.copy(
                playback = pb.copy(
                    playableUrl = nextUrl,
                    routeBadge = nextBadge,
                    candidateIndex = nextIdx,
                ),
            )
        }
        showToast("已手动切换为：$nextBadge")
        playbackEngine.load(playableUrl = nextUrl, isLive = pb.isLive, startPositionMs = keepPos, forceReload = true, headers = pb.headers)
    }

    fun setPlayerFullscreen(fullscreen: Boolean) {
        _uiState.update { st ->
            st.copy(playback = st.playback?.copy(isFullscreen = fullscreen))
        }
    }

    fun toggleDanmaku() {
        val next = !_uiState.value.danmakuEnabled
        _uiState.update { it.copy(danmakuEnabled = next) }
        if (next) {
            showToast("弹幕已开启")
            val pb = _uiState.value.playback
            if (pb != null && !pb.isLive && _danmakuItems.value.isEmpty() && !_uiState.value.danmakuLoading) {
                startDanmakuForCurrentVod(startPositionMs = playbackEngine.currentPositionMs())
            }
        } else {
            danmakuLoadJob?.cancel()
            _uiState.update { it.copy(danmakuLoading = false) }
            showToast("弹幕已关闭")
        }
    }

    /**
     * App 内置原生弹幕总入口（仅使用 App 自研多平台直连弹幕，不依赖任何 TVBox/外部弹幕）：
     * - 自动匹配 B站 / 腾讯 / 爱奇艺 / 优酷 / 芒果TV 正版弹幕；
     * - 采用渐进式分批回调：约 1 秒内秒出当前进度附近弹幕，随后后台补全整集。
     */
    private fun startDanmakuForCurrentVod(startPositionMs: Long = 0L) {
        val st = _uiState.value
        val anchorItem = st.selectedVodItem ?: return
        val detail = st.currentVodDetail ?: return
        val anchorEp = st.currentEpisodeIndex
        val eps = detail.normalizedEpisodes()
        if (anchorEp !in eps.indices) return
        val ep = eps[anchorEp]
        val title = detail.videoInfo.title?.takeIf { it.isNotBlank() } ?: anchorItem.name
        val year = detail.videoInfo.year?.takeIf { it.isNotBlank() } ?: anchorItem.year
        val typeName = detail.videoInfo.typeName?.takeIf { it.isNotBlank() } ?: anchorItem.typeName

        danmakuLoadJob?.cancel()
        _danmakuItems.value = emptyList()
        _uiState.update { it.copy(danmakuLoading = true, danmakuSourceLabel = null) }

        danmakuLoadJob = viewModelScope.launch {
            fun isStillSameEpisode(): Boolean {
                val cur = _uiState.value
                val curItem = cur.selectedVodItem
                return cur.danmakuEnabled &&
                    curItem?.sourceKey == anchorItem.sourceKey &&
                    curItem.vodId == anchorItem.vodId &&
                    cur.currentEpisodeIndex == anchorEp
            }

            try {
                var toastedFirstBatch = false
                val query = com.fongmi.android.tv.libre.player.NativeDanmakuRepository.Query(
                    title = title,
                    year = year,
                    typeName = typeName,
                    episodeName = ep.name,
                    episodeIndex = anchorEp,
                    totalEpisodes = eps.size,
                    startPositionMs = startPositionMs,
                )
                val matched = com.fongmi.android.tv.libre.player.NativeDanmakuRepository.loadDanmaku(
                    query = query,
                    baseClient = apiClient.okHttpClient,
                ) { platformLabel, items, isFinal ->
                    if (!isStillSameEpisode()) return@loadDanmaku
                    _danmakuItems.value = items
                    _uiState.update {
                        it.copy(
                            danmakuLoading = !isFinal,
                            danmakuSourceLabel = platformLabel,
                        )
                    }
                    if (!toastedFirstBatch && items.isNotEmpty()) {
                        toastedFirstBatch = true
                        showToast("已接入${platformLabel}弹幕 (${items.size}条)")
                    }
                }
                if (isStillSameEpisode()) {
                    if (matched != null && matched.items.isNotEmpty()) {
                        _danmakuItems.value = matched.items
                        _uiState.update { it.copy(danmakuLoading = false, danmakuSourceLabel = matched.platformLabel) }
                    } else {
                        _uiState.update { it.copy(danmakuLoading = false) }
                    }
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                android.util.Log.w("LibreTV-Danmaku", "native danmaku failed: ${t.message}")
                if (isStillSameEpisode()) {
                    _uiState.update { it.copy(danmakuLoading = false) }
                }
            }
        }
    }

    fun stopPlayback() {
        danmakuLoadJob?.cancel()
        _danmakuItems.value = emptyList()
        _uiState.update { it.copy(danmakuLoading = false, danmakuSourceLabel = null) }
        activePlayingRouteIndex = -1
        playbackEngine.stop()
        _uiState.update { it.copy(playback = null) }
    }

    // ==================== Local Source CRUD & Config Sync ====================

    fun addLocalLiveSource(name: String, url: String, epg: String = "") {
        val u = url.trim()
        val n = name.trim().ifEmpty { u }
        if (!u.startsWith("http", true)) {
            showToast("请输入有效的 http(s) M3U 直播源地址")
            return
        }
        viewModelScope.launch {
            val cur = customLiveSources.value
            if (cur.any { it.url == u }) {
                showToast("该直播源已存在")
                return@launch
            }
            val added = LiveSourceConfig(
                key = "local_live_${System.currentTimeMillis()}",
                name = n,
                url = u,
                epg = epg.trim().takeIf { it.isNotEmpty() },
                origin = "custom",
            )
            store.saveCustomLiveSources(listOf(added) + cur)
            showToast("已添加本地直播源：$n")
        }
    }

    fun editLocalLiveSource(originalUrl: String, name: String, url: String, epg: String) {
        val u = url.trim()
        val n = name.trim().ifEmpty { u }
        val isLocalFile = originalUrl.startsWith(SettingsStore.LOCAL_M3U_SCHEME)
        if (!isLocalFile && !u.startsWith("http", true)) {
            showToast("请输入有效的 http(s) M3U 直播源地址")
            return
        }
        viewModelScope.launch {
            val updated = customLiveSources.value.map { src ->
                if (src.url == originalUrl) {
                    src.copy(
                        name = n,
                        url = if (isLocalFile) originalUrl else u,
                        epg = epg.trim().takeIf { it.isNotEmpty() },
                        userEdited = true,
                    )
                } else src
            }
            store.saveCustomLiveSources(updated)
            showToast("已更新直播源：$n")
        }
    }

    fun removeLocalLiveSource(url: String) {
        viewModelScope.launch {
            store.deleteLocalM3uFile(url)
            store.saveCustomLiveSources(customLiveSources.value.filterNot { it.url == url })
            configSync.markSourcesIgnoredInSubscriptions(deletedLiveUrls = listOf(url))
            showToast("已删除直播源")
        }
    }

    fun addLocalVodSource(name: String, url: String, isAdult: Boolean = false) {
        val u = url.trim()
        val n = name.trim().ifEmpty { u }
        if (!u.startsWith("http", true)) {
            showToast("请输入有效的 http(s) 点播源 API 地址")
            return
        }
        viewModelScope.launch {
            val cur = customVodSources.value
            if (cur.any { it.url.trimEnd('/') == u.trimEnd('/') }) {
                showToast("该点播源已存在")
                return@launch
            }
            val added = SourceConfig(
                key = "local_vod_${System.currentTimeMillis()}",
                name = n,
                url = u,
                isAdult = isAdult,
                origin = "custom",
            )
            store.saveCustomVodSources(listOf(added) + cur)
            val existingOrder = vodSourceOrder.value
            if (existingOrder.isNotEmpty()) {
                val norm = SettingsStore.normalizeVodUrl(u)
                store.saveVodSourceOrder(listOf(norm) + existingOrder.filterNot { it == norm })
            }
            showToast("已添加本地点播源：$n")
        }
    }

    fun editLocalVodSource(originalUrl: String, name: String, url: String, isAdult: Boolean) {
        val u = url.trim()
        val n = name.trim().ifEmpty { u }
        val isTvBoxSpider = originalUrl.startsWith("tvbox://", ignoreCase = true) ||
            originalUrl.startsWith("tvbox-py://", ignoreCase = true) ||
            originalUrl.startsWith("tvbox-js://", ignoreCase = true)
        if (!isTvBoxSpider && !u.startsWith("http", true)) {
            showToast("请输入有效的 http(s) 点播源 API 地址")
            return
        }
        val finalUrl = if (isTvBoxSpider) originalUrl else u
        viewModelScope.launch {
            val updated = customVodSources.value.map { src ->
                if (src.url == originalUrl) {
                    src.copy(name = n, url = finalUrl, isAdult = isAdult, userEdited = true)
                } else src
            }
            store.saveCustomVodSources(updated)
            val oldNorm = SettingsStore.normalizeVodUrl(originalUrl)
            val newNorm = SettingsStore.normalizeVodUrl(finalUrl)
            val existingOrder = vodSourceOrder.value
            if (oldNorm != newNorm && existingOrder.isNotEmpty()) {
                store.saveVodSourceOrder(existingOrder.map { if (it == oldNorm) newNorm else it })
            }
            showToast("已更新点播源：$n")
        }
    }

    /** 调整点播源顺序（delta = -1 上移，+1 下移），同时支持内置源与自定义源混排并持久化 */
    fun moveVodSource(url: String, delta: Int) {
        val snapshotUrls = allVodSources.value.map { it.url }
        viewModelScope.launch {
            store.reorderVodSource(snapshotUrls, url) { list, idx ->
                val target = idx + delta
                if (target in list.indices) {
                    val item = list.removeAt(idx)
                    list.add(target, item)
                }
            }
        }
    }

    /** 将指定点播源置顶 */
    fun moveVodSourceToTop(url: String, name: String) {
        val snapshotUrls = allVodSources.value.map { it.url }
        viewModelScope.launch {
            val moved = store.reorderVodSource(snapshotUrls, url) { list, idx ->
                if (idx > 0) {
                    val item = list.removeAt(idx)
                    list.add(0, item)
                }
            }
            if (moved) showToast("已置顶「$name」")
        }
    }

    fun toggleVodSourceAdult(url: String) {
        viewModelScope.launch {
            val updated = customVodSources.value.map { src ->
                if (src.url == url) src.copy(isAdult = !src.isAdult, userEdited = true) else src
            }
            store.saveCustomVodSources(updated)
        }
    }

    fun removeLocalVodSource(url: String) {
        viewModelScope.launch {
            store.saveCustomVodSources(customVodSources.value.filterNot { it.url == url })
            configSync.markSourcesIgnoredInSubscriptions(deletedVodUrls = listOf(url))
            showToast("已删除点播源")
        }
    }

    fun toggleVodSourceEnabled(key: String) {
        viewModelScope.launch {
            val next = disabledVodKeys.value.toMutableSet()
            if (!next.add(key)) next.remove(key)
            store.saveDisabledVodKeys(next)
        }
    }

    /** 单个点播源测活（与 LibreTV Web 对齐：搜索 `wd=test` 校验搜索可用性与耗时，不静默修改启用勾选） */
    fun probeSingleVodSource(source: SourceConfig) {
        if (_uiState.value.vodProbingSourceKeys.contains(source.key)) return
        _uiState.update { cur ->
            cur.copy(vodProbingSourceKeys = cur.vodProbingSourceKeys + source.key)
        }
        viewModelScope.launch {
            val outcome = apiClient.probeSingleVodSource(source, _uiState.value.serverConfig)
            _uiState.update { cur ->
                cur.copy(
                    vodProbingSourceKeys = cur.vodProbingSourceKeys - source.key,
                    vodSourceHealth = cur.vodSourceHealth + (source.key to outcome),
                )
            }
            val msg = if (outcome.ok) {
                "「${source.name}」可用（${outcome.ms}ms）"
            } else {
                "「${source.name}」不可用：${outcome.error ?: "测活失败"}"
            }
            showToast(msg)
        }
    }

    /** 一键测活所有或指定分组点播源并自动停用失效源；再次点击可随时暂停测活 */
    fun toggleVodSourceHealthProbe(
        autoDisableFailed: Boolean = true,
        targetSources: List<SourceConfig>? = null,
        groupLabel: String? = null,
    ) {
        if (_uiState.value.vodSourceProbing) {
            vodSourceProbeJob?.cancel()
            vodSourceProbeJob = null
            val tested = _uiState.value.vodSourceHealth
            val okCount = tested.values.count { it.ok }
            val failCount = tested.values.count { !it.ok }
            _uiState.update {
                it.copy(
                    vodSourceProbing = false,
                    vodProbingSourceKeys = emptySet(),
                    vodSourceProbeProgress = "已暂停测活：已测 ${tested.size} 个（$okCount 可用 · $failCount 失效）",
                )
            }
            showToast("已暂停点播源测活")
            return
        }

        val sources = targetSources ?: allVodSources.value
        if (sources.isEmpty()) {
            showToast("暂无可测试的点播源")
            return
        }

        val labelPrefix = if (!groupLabel.isNullOrBlank()) "[$groupLabel] " else ""
        vodSourceProbeJob?.cancel()
        _uiState.update {
            it.copy(
                vodSourceHealth = if (targetSources == null) emptyMap() else it.vodSourceHealth - sources.map { s -> s.key }.toSet(),
                vodProbingSourceKeys = sources.map { s -> s.key }.toSet(),
                vodSourceProbing = true,
                vodSourceProbeProgress = "${labelPrefix}测活中 0/${sources.size}...",
            )
        }

        vodSourceProbeJob = viewModelScope.launch {
            val disabledSet = disabledVodKeys.value.toMutableSet()
            var disabledDirty = false
            var done = 0
            var okCount = 0
            var failCount = 0
            val pendingHealth = LinkedHashMap<String, VodSourceHealthOutcome>()
            val pendingFinishedKeys = HashSet<String>()
            var lastUiFlushMs = 0L
            var lastStoreFlushMs = 0L

            suspend fun flushBatchedUpdates(force: Boolean) {
                val now = SystemClock.elapsedRealtime()
                if (pendingHealth.isNotEmpty() && (force || now - lastUiFlushMs >= 260L)) {
                    val healthBatch = pendingHealth.toMap()
                    val finishedBatch = pendingFinishedKeys.toSet()
                    pendingHealth.clear()
                    pendingFinishedKeys.clear()
                    lastUiFlushMs = now
                    _uiState.update { cur ->
                        cur.copy(
                            vodProbingSourceKeys = cur.vodProbingSourceKeys - finishedBatch,
                            vodSourceHealth = cur.vodSourceHealth + healthBatch,
                            vodSourceProbeProgress = "${labelPrefix}测活中 $done/${sources.size} · $okCount 可用 · $failCount 失效",
                        )
                    }
                }
                if (autoDisableFailed && disabledDirty && (force || now - lastStoreFlushMs >= 700L)) {
                    disabledDirty = false
                    lastStoreFlushMs = now
                    store.saveDisabledVodKeys(disabledSet.toSet())
                }
            }

            try {
                apiClient.probeVodSources(sources, _uiState.value.serverConfig)
                    .catch { err ->
                        flushBatchedUpdates(force = true)
                        _uiState.update {
                            it.copy(
                                vodSourceProbing = false,
                                vodProbingSourceKeys = emptySet(),
                                vodSourceProbeProgress = "${labelPrefix}测活异常：${err.message}",
                            )
                        }
                    }
                    .collect { outcome ->
                        done++
                        if (outcome.ok) {
                            okCount++
                            if (autoDisableFailed && disabledSet.remove(outcome.key)) {
                                disabledDirty = true
                            }
                        } else {
                            failCount++
                            if (autoDisableFailed && disabledSet.add(outcome.key)) {
                                disabledDirty = true
                            }
                        }
                        pendingHealth[outcome.key] = outcome
                        pendingFinishedKeys.add(outcome.key)
                        flushBatchedUpdates(force = done == sources.size)
                    }
            } finally {
                if (pendingHealth.isNotEmpty()) {
                    val healthBatch = pendingHealth.toMap()
                    val finishedBatch = pendingFinishedKeys.toSet()
                    pendingHealth.clear()
                    pendingFinishedKeys.clear()
                    _uiState.update { cur ->
                        cur.copy(
                            vodProbingSourceKeys = cur.vodProbingSourceKeys - finishedBatch,
                            vodSourceHealth = cur.vodSourceHealth + healthBatch,
                        )
                    }
                }
                if (autoDisableFailed && disabledDirty) {
                    disabledDirty = false
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                        store.saveDisabledVodKeys(disabledSet.toSet())
                    }
                }
            }

            val suffix = if (autoDisableFailed && failCount > 0) "（已自动停用 $failCount 个失效源）" else ""
            _uiState.update {
                it.copy(
                    vodSourceProbing = false,
                    vodProbingSourceKeys = emptySet(),
                    vodSourceProbeProgress = "${labelPrefix}测活完成：$okCount 可用 · $failCount 失效$suffix",
                )
            }
            showToast("${labelPrefix}测活完成：$okCount 可用，$failCount 失效$suffix")
        }
    }

    /** 批量启用或停用指定分组的点播源（如「TVBox」「肥猫」「饭太硬」） */
    fun setVodSourceGroupEnabled(sources: List<SourceConfig>, enable: Boolean, groupLabel: String) {
        if (sources.isEmpty()) return
        val keys = sources.map { it.key }.toSet()
        viewModelScope.launch {
            val next = disabledVodKeys.value.toMutableSet()
            if (enable) next.removeAll(keys) else next.addAll(keys)
            store.saveDisabledVodKeys(next)
            showToast(if (enable) "已全部启用「$groupLabel」(${sources.size} 个源)" else "已全部停用「$groupLabel」(${sources.size} 个源)")
        }
    }

    /** 批量删除指定分组的本地/TVBox 点播源 */
    fun removeVodSourceGroup(sources: List<SourceConfig>, groupLabel: String) {
        if (sources.isEmpty()) return
        val urlSet = sources.map { SettingsStore.normalizeVodUrl(it.url) }.toSet()
        val keySet = sources.map { it.key }.toSet()
        viewModelScope.launch {
            val cur = customVodSources.value
            val remaining = cur.filterNot { urlSet.contains(SettingsStore.normalizeVodUrl(it.url)) }
            val removed = cur.size - remaining.size
            if (removed <= 0) {
                showToast("没有可删除的「$groupLabel」点播源")
                return@launch
            }
            store.saveCustomVodSources(remaining)
            store.saveDisabledVodKeys(disabledVodKeys.value - keySet)
            configSync.markSourcesIgnoredInSubscriptions(deletedVodUrls = urlSet)
            _uiState.update { st ->
                st.copy(
                    vodSourceHealth = st.vodSourceHealth.filterKeys { !keySet.contains(it) },
                )
            }
            showToast("已删除「$groupLabel」共 $removed 个点播源")
        }
    }

    fun disableFailedVodSources() {
        val failedKeys = _uiState.value.vodSourceHealth.values.filterNot { it.ok }.map { it.key }.toSet()
        if (failedKeys.isEmpty()) {
            showToast("当前没有检测到的失效源")
            return
        }
        viewModelScope.launch {
            store.saveDisabledVodKeys(disabledVodKeys.value + failedKeys)
            showToast("已停用 ${failedKeys.size} 个失效点播源")
        }
    }

    fun enableAllVodSources() {
        viewModelScope.launch {
            store.saveDisabledVodKeys(emptySet())
            showToast("已全部启用所有点播源")
        }
    }

    /** 一键清理所有测活判定失效的本地/订阅点播源 */
    fun removeFailedVodSources() {
        val failedKeys = _uiState.value.vodSourceHealth.values.filterNot { it.ok }.map { it.key }.toSet()
        if (failedKeys.isEmpty()) {
            showToast("当前没有检测到失效点播源")
            return
        }
        viewModelScope.launch {
            val cur = customVodSources.value
            val remaining = cur.filterNot { failedKeys.contains(it.key) }
            val removed = cur.size - remaining.size
            if (removed <= 0) {
                showToast("没有可删除的本地/订阅失效源")
                return@launch
            }
            val deletedUrls = cur.filter { failedKeys.contains(it.key) }.map { it.url }
            store.saveCustomVodSources(remaining)
            store.saveDisabledVodKeys(disabledVodKeys.value - failedKeys)
            configSync.markSourcesIgnoredInSubscriptions(deletedVodUrls = deletedUrls)
            _uiState.update { st ->
                st.copy(
                    vodSourceHealth = st.vodSourceHealth.filterKeys { !failedKeys.contains(it) },
                    vodSourceProbeProgress = "已清理 $removed 个失效点播源",
                )
            }
            showToast("已删除 $removed 个失效点播源")
        }
    }

    fun importSubscription(subUrl: String, customName: String? = null, onSuccess: (() -> Unit)? = null) {
        val u = subUrl.trim()
        if (!u.startsWith("http", true)) {
            showToast("请输入有效的订阅地址")
            return
        }
        val st = _uiState.value
        val norm = com.fongmi.android.tv.libre.domain.ConfigSyncManager.normalizeSubscriptionUrl(u)
        val existing = savedSubscriptions.value.find {
            com.fongmi.android.tv.libre.domain.ConfigSyncManager.normalizeSubscriptionUrl(it.url) == norm
        }
        val trackKey = existing?.id ?: "__new__"
        if (trackKey in st.refreshingSubscriptionIds) return

        viewModelScope.launch {
            _uiState.update { it.copy(refreshingSubscriptionIds = it.refreshingSubscriptionIds + trackKey) }
            showToast(if (existing != null) "正在刷新订阅「${existing.name}」..." else "正在导入订阅...")
            try {
                if (existing != null) {
                    app.tvBoxSpiderManager.invalidateSpiderCache()
                }
                apiClient.importSubscription(u, st.serverConfig, false)
                    .onSuccess { bundle ->
                        val summary = configSync.syncSubscription(
                            subUrl = u,
                            bundle = bundle,
                            currentServerConfig = _uiState.value.serverConfig,
                            existingId = existing?.id,
                            customName = customName ?: existing?.name,
                        )
                        showToast(summary.toUserMessage())
                        onSuccess?.invoke()
                    }
                    .onFailure { err ->
                        if (existing != null) {
                            configSync.markSubscriptionError(existing.id, err.message ?: "刷新失败")
                        }
                        showToast("导入失败：${err.message}")
                    }
            } finally {
                _uiState.update { it.copy(refreshingSubscriptionIds = it.refreshingSubscriptionIds - trackKey) }
            }
        }
    }

    fun refreshSubscription(id: String) {
        val target = savedSubscriptions.value.find { it.id == id } ?: return
        if (id in _uiState.value.refreshingSubscriptionIds) return
        viewModelScope.launch {
            _uiState.update { it.copy(refreshingSubscriptionIds = it.refreshingSubscriptionIds + id) }
            try {
                app.tvBoxSpiderManager.invalidateSpiderCache()
                apiClient.importSubscription(target.url, _uiState.value.serverConfig, false)
                    .onSuccess { bundle ->
                        val summary = configSync.syncSubscription(
                            subUrl = target.url,
                            bundle = bundle,
                            currentServerConfig = _uiState.value.serverConfig,
                            existingId = target.id,
                            customName = target.name,
                        )
                        showToast(summary.toUserMessage())
                    }
                    .onFailure { err ->
                        configSync.markSubscriptionError(target.id, err.message ?: "刷新失败")
                        showToast("刷新「${target.name}」失败：${err.message}")
                    }
            } finally {
                _uiState.update { it.copy(refreshingSubscriptionIds = it.refreshingSubscriptionIds - id) }
            }
        }
    }

    fun refreshAllSubscriptions() {
        val subs = savedSubscriptions.value
        if (subs.isEmpty()) {
            showToast("暂无已导入的订阅")
            return
        }
        if (_uiState.value.refreshingAllSubscriptions) return
        viewModelScope.launch {
            _uiState.update { it.copy(refreshingAllSubscriptions = true) }
            showToast("正在刷新全部 ${subs.size} 个订阅...")
            var okCount = 0
            var failCount = 0
            var totalAddedVod = 0
            var totalUpdatedVod = 0
            var totalRemovedVod = 0
            try {
                app.tvBoxSpiderManager.invalidateSpiderCache()
                for (sub in subs) {
                    _uiState.update { it.copy(refreshingSubscriptionIds = it.refreshingSubscriptionIds + sub.id) }
                    try {
                        val res = apiClient.importSubscription(sub.url, _uiState.value.serverConfig, false)
                        res.onSuccess { bundle ->
                            val summary = configSync.syncSubscription(
                                subUrl = sub.url,
                                bundle = bundle,
                                currentServerConfig = _uiState.value.serverConfig,
                                existingId = sub.id,
                                customName = sub.name,
                            )
                            okCount++
                            totalAddedVod += summary.addedVod
                            totalUpdatedVod += summary.updatedVod
                            totalRemovedVod += summary.removedVod
                        }.onFailure { err ->
                            failCount++
                            configSync.markSubscriptionError(sub.id, err.message ?: "刷新失败")
                        }
                    } finally {
                        _uiState.update { it.copy(refreshingSubscriptionIds = it.refreshingSubscriptionIds - sub.id) }
                    }
                }
                val summaryMsg = buildString {
                    append("全部刷新完成：成功 $okCount 个")
                    if (failCount > 0) append("，失败 $failCount 个")
                    if (totalAddedVod > 0) append("，新增 $totalAddedVod 源")
                    if (totalUpdatedVod > 0) append("，更新 $totalUpdatedVod 源")
                    if (totalRemovedVod > 0) append("，清理 $totalRemovedVod 源")
                }
                showToast(summaryMsg)
            } finally {
                _uiState.update { it.copy(refreshingAllSubscriptions = false) }
            }
        }
    }

    fun updateSubscription(
        id: String,
        name: String,
        url: String,
        syncLiveSources: Boolean? = null,
        resetIgnored: Boolean = false,
        refreshIfNeeded: Boolean = true,
    ) {
        viewModelScope.launch {
            runCatching {
                configSync.updateSubscriptionMeta(
                    id = id,
                    name = name,
                    url = url,
                    syncLiveSources = syncLiveSources,
                    resetIgnored = resetIgnored,
                )
            }.onSuccess { (updated, shouldRefresh) ->
                if (shouldRefresh && refreshIfNeeded) {
                    showToast("已保存「${updated.name}」，正在重新拉取订阅...")
                    refreshSubscription(updated.id)
                } else {
                    showToast("已更新订阅「${updated.name}」")
                }
            }.onFailure { err ->
                showToast(err.message ?: "保存订阅失败")
            }
        }
    }

    fun clearSubscriptionLiveSources(id: String) {
        val target = savedSubscriptions.value.find { it.id == id } ?: return
        viewModelScope.launch {
            val removed = configSync.clearSubscriptionLiveSources(id)
            showToast(
                if (removed > 0) "已清理「${target.name}」的 $removed 个直播源，并关闭直播源同步"
                else "已关闭「${target.name}」的直播源同步"
            )
        }
    }

    fun clearAllSubscriptionLiveSources() {
        viewModelScope.launch {
            val removed = configSync.clearAllSubscriptionLiveSources()
            showToast(
                if (removed > 0) "已清理 $removed 个订阅直播源，并关闭订阅直播源同步"
                else "没有可清理的订阅直播源"
            )
        }
    }

    fun removeSubscription(id: String, deleteOwnedSources: Boolean) {
        val target = savedSubscriptions.value.find { it.id == id } ?: return
        viewModelScope.launch {
            val (removedVod, removedLive) = configSync.removeSubscription(id, deleteOwnedSources)
            val msg = buildString {
                append("已删除订阅「${target.name}」")
                if (deleteOwnedSources && (removedVod > 0 || removedLive > 0)) {
                    append("，并同步清理 ")
                    val parts = mutableListOf<String>()
                    if (removedVod > 0) parts.add("$removedVod 个点播源")
                    if (removedLive > 0) parts.add("$removedLive 个直播源")
                    append(parts.joinToString("、"))
                }
            }
            showToast(msg)
        }
    }

    fun importConfigJsonText(rawText: String, fileName: String? = null) {
        val trimmed = rawText.trim()
        if (trimmed.isBlank()) {
            showToast("文件内容为空")
            return
        }
        // 自动识别本地 M3U/M3U8 文件：后台解析并持久化到应用私有目录，重启不丢失
        if (trimmed.startsWith("#EXTM3U", ignoreCase = true) || trimmed.contains("#EXTINF:", ignoreCase = true)) {
            viewModelScope.launch {
                showToast("正在解析并保存本地 M3U...")
                configSync.importLocalM3u(trimmed, fileName)
                    .onSuccess { res ->
                        val groups = res.playlist.groups.ifEmpty {
                            res.playlist.channels.mapNotNull { it.group }.distinct().sorted()
                        }
                        _uiState.update {
                            it.copy(
                                currentTab = MainDestination.IPTV,
                                selectedLiveSourceUrl = res.source.url,
                                selectedLiveSourceEpg = res.source.epg.orEmpty(),
                                channels = res.playlist.channels,
                                channelGroups = groups,
                                selectedGroup = "__all__",
                                liveLoading = false,
                                liveError = null,
                                probeOutcomes = emptyMap(),
                            )
                        }
                        showToast("已持久导入「${res.source.name}」：${res.playlist.channels.size} 个频道")
                    }
                    .onFailure { err ->
                        showToast("M3U 导入失败：${err.message}")
                    }
            }
            return
        }
        viewModelScope.launch {
            configSync.parseConfigJson(trimmed)
                .onSuccess { bundle ->
                    val fallbackGroup = fileName?.substringBeforeLast('.')?.trim()?.take(12)?.takeIf { it.isNotEmpty() }
                    val taggedBundle = if (fallbackGroup != null && bundle.sources.any { it.isSpider && it.groupName.isNullOrBlank() }) {
                        bundle.copy(
                            sources = bundle.sources.map { s ->
                                if (s.isSpider && s.groupName.isNullOrBlank()) s.copy(groupName = fallbackGroup) else s
                            }
                        )
                    } else bundle
                    val summary = configSync.mergeBundle(taggedBundle, _uiState.value.serverConfig, defaultOrigin = "custom")
                    showToast(summary.toUserMessage())
                }
                .onFailure { err ->
                    showToast("配置解析失败：${err.message}")
                }
        }
    }

    fun exportConfigJsonText(): String {
        val st = _uiState.value
        return configSync.exportSettingsJson(
            serverConfig = st.serverConfig,
            recommendSource = st.recommendSource,
            allVodSources = allVodSources.value,
            disabledVodKeys = disabledVodKeys.value,
            allLiveSources = allLiveSources.value,
            favoriteChannels = favoriteChannels.value,
            watchHistory = watchHistory.value,
            vodFavorites = vodFavorites.value,
            savedSubscriptions = savedSubscriptions.value,
            vodSourceOrder = vodSourceOrder.value,
            vodSkipIntros = vodSkipIntros.value,
            vodSkipOutros = vodSkipOutros.value,
            vodOrderPrefs = vodOrderPrefs.value,
            searchHistory = searchHistory.value,
            lastLivePlayback = lastLivePlayback.value,
        )
    }

    fun removeWatchHistoryItem(sourceKey: String, vodId: String, title: String = "") {
        viewModelScope.launch {
            val remaining = watchHistory.value.filterNot {
                it.sourceKey == sourceKey && it.vodId == vodId
            }
            store.saveWatchHistory(remaining)
        }
    }

    fun clearWatchHistory() {
        viewModelScope.launch {
            store.saveWatchHistory(emptyList())
            showToast("已清空观看历史")
        }
    }

    // ==================== DLNA Cast ====================

    fun openCastDialog() {
        _uiState.update { it.copy(showCastDialog = true) }
        if (castState.value.devices.isEmpty() && !castState.value.scanning) {
            castManager.startDiscovery()
        }
    }

    fun closeCastDialog() {
        _uiState.update { it.copy(showCastDialog = false) }
    }

    fun refreshCastDevices() {
        castManager.startDiscovery()
    }

    fun addManualCastDevice(
        protocol: CastProtocol,
        host: String,
        port: String,
        name: String,
        pin: String = "",
    ): String = castManager.addManualDevice(protocol, host, port, name, pin)

    fun castActivePlaybackTo(device: CastDevice) {
        val pb = _uiState.value.playback
        if (pb == null) {
            showToast("当前没有正在播放的视频")
            return
        }
        val mediaUrl = pb.rawUrl.takeIf { it.startsWith("http", true) } ?: pb.playableUrl
        if (!mediaUrl.startsWith("http", true)) {
            showToast("本地离线文件暂不支持直接局域网投屏，请使用系统投屏")
            return
        }
        val title = listOf(pb.title, pb.subtitle).filter { it.isNotBlank() }.joinToString(" · ")
        if (device.protocol != CastProtocol.CHROMECAST) {
            playbackEngine.pauseForBackground()
        }
        castManager.castMedia(device = device, mediaUrl = mediaUrl, title = title, isLive = pb.isLive)
    }

    fun toggleCastPlayPause() = castManager.togglePlayPause()
    fun seekCastRelative(deltaSec: Int) = castManager.seekRelative(deltaSec)
    fun adjustCastVolume(delta: Int) = castManager.adjustVolume(delta)
    fun stopCasting() = castManager.stopCasting()

    // ==================== Offline Download & Cache ====================

    /**
     * 解析离线缓存用的真实媒体流地址与请求头：
     * 1. 若当前正在播放这一集且已解析出 http(s) 地址，零耗时直接复用其 URL 与 Referer/Cookie/UA；
     * 2. 若属于 TVBox 爬虫源（JAR / Python / QuickJS / 嗅探），调用 `resolveVodEpisodePlay` 获取真实流与请求头；
     * 3. 常规采集站直连使用 `ep.url`。
     */
    private suspend fun resolveEpisodeMediaForDownload(
        item: SearchResultItem,
        ep: com.fongmi.android.tv.libre.data.model.EpisodeItem,
        idx: Int,
    ): Result<Pair<String, Map<String, String>>> {
        val st = _uiState.value
        val curPb = st.playback
        if (
            idx == st.currentEpisodeIndex &&
            curPb != null &&
            !curPb.isLive &&
            st.selectedVodItem?.sourceKey == item.sourceKey &&
            st.selectedVodItem?.vodId == item.vodId &&
            (curPb.playableUrl.startsWith("http://", true) || curPb.playableUrl.startsWith("https://", true))
        ) {
            return Result.success(curPb.playableUrl to curPb.headers)
        }

        val source = allVodSources.value.find { it.key == item.sourceKey }
        if (source != null && source.isSpider) {
            return apiClient.resolveVodEpisodePlay(source, ep).map { media ->
                media.url to media.headers
            }
        }
        return Result.success(ep.url to emptyMap())
    }

    fun downloadCurrentVodEpisode() {
        val st = _uiState.value
        val item = st.selectedVodItem
        val detail = st.currentVodDetail
        val eps = detail?.normalizedEpisodes().orEmpty()
        val idx = st.currentEpisodeIndex
        val ep = eps.getOrNull(idx)
        if (item == null || ep == null) {
            showToast("请先选择一集可播放的视频")
            return
        }
        val title = detail?.videoInfo?.title?.takeIf { it.isNotBlank() } ?: item.name
        val epName = ep.name?.takeIf { it.isNotBlank() } ?: "第${idx + 1}集"
        val cover = detail?.videoInfo?.cover?.takeIf { it.isNotBlank() } ?: item.pic.orEmpty()
        val source = allVodSources.value.find { it.key == item.sourceKey }
        val needsResolve = source?.isSpider == true && !(
            st.playback != null &&
                !st.playback.isLive &&
                (st.playback.playableUrl.startsWith("http://", true) || st.playback.playableUrl.startsWith("https://", true))
            )

        viewModelScope.launch {
            if (needsResolve) showToast("正在解析下载地址：$epName...")
            resolveEpisodeMediaForDownload(item, ep, idx)
                .onSuccess { (resolvedUrl, resolvedHeaders) ->
                    val msg = downloadManager.enqueue(
                        title = title,
                        episodeName = epName,
                        rawUrl = resolvedUrl,
                        cover = cover,
                        sourceName = item.sourceName,
                        headers = resolvedHeaders,
                        sourceKey = item.sourceKey,
                        vodId = item.vodId,
                        episodeIndex = idx,
                        episodeUrl = ep.url,
                        episodeFlag = ep.flag,
                    )
                    showToast(msg)
                }
                .onFailure { err ->
                    showToast("解析下载地址失败：${err.message ?: "请先起播后再缓存"}")
                }
        }
    }

    fun downloadVodEpisodes(indices: Collection<Int>) {
        val st = _uiState.value
        val item = st.selectedVodItem ?: return
        val detail = st.currentVodDetail ?: return
        val eps = detail.normalizedEpisodes()
        val title = detail.videoInfo.title?.takeIf { it.isNotBlank() } ?: item.name
        val cover = detail.videoInfo.cover?.takeIf { it.isNotBlank() } ?: item.pic.orEmpty()
        val sortedIndices = indices.sorted()
        if (sortedIndices.isEmpty()) return
        val source = allVodSources.value.find { it.key == item.sourceKey }

        viewModelScope.launch {
            if (source?.isSpider == true) {
                showToast("正在解析 ${sortedIndices.size} 集下载地址...")
            }
            var queued = 0
            var failed = 0
            for (idx in sortedIndices) {
                val ep = eps.getOrNull(idx) ?: continue
                val epName = ep.name?.takeIf { it.isNotBlank() } ?: "第${idx + 1}集"
                val res = resolveEpisodeMediaForDownload(item, ep, idx)
                res.onSuccess { (resolvedUrl, resolvedHeaders) ->
                    val msg = downloadManager.enqueue(
                        title = title,
                        episodeName = epName,
                        rawUrl = resolvedUrl,
                        cover = cover,
                        sourceName = item.sourceName,
                        headers = resolvedHeaders,
                        sourceKey = item.sourceKey,
                        vodId = item.vodId,
                        episodeIndex = idx,
                        episodeUrl = ep.url,
                        episodeFlag = ep.flag,
                    )
                    if (!msg.startsWith("仅支持")) queued++ else failed++
                }.onFailure {
                    failed++
                }
            }
            when {
                queued > 0 && failed > 0 -> showToast("已将 $queued 集加入离线缓存（$failed 集解析失败）")
                queued > 0 -> showToast("已将 $queued 集加入离线缓存队列")
                failed > 0 -> showToast("未能解析到可缓存的视频地址")
            }
        }
    }

    fun pauseDownload(taskId: String) = downloadManager.pause(taskId)
    fun pauseAllDownloads() {
        downloadManager.pauseAll()
        showToast("已暂停全部下载任务")
    }
    fun resumeDownload(taskId: String) = downloadManager.resume(taskId)
    fun deleteDownload(taskId: String) {
        downloadManager.delete(taskId)
        showToast("已删除缓存任务与本地文件")
    }
    fun clearCompletedDownloads() {
        downloadManager.clearCompleted()
        showToast("已清空已完成缓存")
    }

    fun playDownloadedTask(task: DownloadTask) {
        if (task.status != DownloadStatus.COMPLETED || task.localPlayPath.isBlank()) {
            showToast("该任务尚未缓存完成")
            return
        }
        _uiState.update {
            it.copy(
                playback = ActivePlayback(
                    title = task.title,
                    subtitle = "${task.episodeName} · 离线缓存",
                    rawUrl = task.localPlayPath,
                    playableUrl = task.localPlayPath,
                    isLive = false,
                    routeBadge = "本地离线",
                    candidates = listOf(task.localPlayPath to "本地离线"),
                    candidateIndex = 0,
                    isFullscreen = true,
                ),
            )
        }
        playbackEngine.load(
            playableUrl = task.localPlayPath,
            isLive = false,
            startPositionMs = 0L,
            forceReload = true,
        )
    }

    private fun formatBriefTime(ms: Long): String {
        val sec = (ms / 1000L).coerceAtLeast(0L)
        val m = sec / 60
        val s = sec % 60
        return String.format("%02d:%02d", m, s)
    }
}

private data class ChannelFilterCriteria(
    val channels: List<LiveChannel>,
    val selectedGroup: String,
    val query: String,
    val filter: String,
    val probeOutcomes: Map<String, LiveProbeOutcome>,
)

private data class VodGroupCriteria(
    val results: List<SearchResultItem>,
    val query: String,
    val selectedSourceKey: String?,
)
