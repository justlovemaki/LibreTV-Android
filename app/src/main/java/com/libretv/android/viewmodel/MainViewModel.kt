package com.libretv.android.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.libretv.android.LibreTvApp
import com.libretv.android.cast.CastDevice
import com.libretv.android.cast.CastProtocol
import com.libretv.android.cast.CastUiState
import com.libretv.android.data.local.SettingsStore
import com.libretv.android.data.model.BangumiCalendarDay
import com.libretv.android.data.model.DoubanCategories
import com.libretv.android.data.model.DownloadStatus
import com.libretv.android.data.model.DownloadTask
import com.libretv.android.data.model.LastLivePlayback
import com.libretv.android.data.model.LiveChannel
import com.libretv.android.data.model.LiveEpgResponse
import com.libretv.android.data.model.LiveProbeOutcome
import com.libretv.android.data.model.LiveSourceConfig
import com.libretv.android.data.model.RecommendItem
import com.libretv.android.data.model.SearchResultItem
import com.libretv.android.data.model.ServerConnectionConfig
import com.libretv.android.data.model.SourceConfig
import com.libretv.android.data.model.VideoDetail
import com.libretv.android.data.model.VodFavoriteItem
import com.libretv.android.data.model.VodGroup
import com.libretv.android.data.model.VodSourceHealthOutcome
import com.libretv.android.data.model.VodSourceSpeedOutcome
import com.libretv.android.data.model.WatchHistoryItem
import com.libretv.android.domain.PinyinMatcher
import com.libretv.android.domain.VodAggregator
import com.libretv.android.player.PlaybackEngine
import com.libretv.android.server.LanConfigController
import com.libretv.android.server.WebPushState
import com.libretv.android.ui.MainDestination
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

    private val _danmakuItems = MutableStateFlow<List<com.libretv.android.player.DanmakuItem>>(emptyList())
    val danmakuItems: StateFlow<List<com.libretv.android.player.DanmakuItem>> = _danmakuItems.asStateFlow()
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
                    _uiState.update { it.copy(recommendSource = newSource) }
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

    val favoriteChannels: StateFlow<Set<String>> = store.favoriteChannelsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    /** 点播收藏 / 追剧清单（按标准化片名去重，按有更新 > 置顶 > 最近更新/收藏排序） */
    val vodFavorites: StateFlow<List<VodFavoriteItem>> = store.vodFavoritesFlow
        .map { list ->
            list.distinctBy { VodAggregator.normalizeTitle(it.title) }
                .sortedWith(
                    compareByDescending<VodFavoriteItem> { it.hasUpdate }
                        .thenByDescending { it.pinned }
                        .thenByDescending { maxOf(it.updatedAt, it.addedAt) }
                )
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** 每部影片独立的「跳过片头秒数」（按标准化片名持久化） */
    val vodSkipIntros: StateFlow<Map<String, Int>> = store.vodSkipIntrosFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** 每部影片独立的「跳过片尾剩余秒数」（按标准化片名持久化） */
    val vodSkipOutros: StateFlow<Map<String, Int>> = store.vodSkipOutrosFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    private val lastLivePlayback: StateFlow<LastLivePlayback?> = store.lastLivePlaybackFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** 观看历史按标准化片名去重（同名不同源自动合并，保留最后观看的源与断点进度） */
    val watchHistory: StateFlow<List<WatchHistoryItem>> = store.watchHistoryFlow
        .map { list ->
            list.sortedByDescending { it.updatedAt }
                .distinctBy { VodAggregator.normalizeTitle(it.title) }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** 最近 10 条点播搜索记录（持久化保存，按最新搜索置顶去重） */
    val searchHistory: StateFlow<List<String>> = store.searchHistoryFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val allVodSources: StateFlow<List<SourceConfig>> = combine(
        customVodSources,
        vodSourceOrder,
    ) { custom, order ->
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
        if (order.isEmpty()) {
            merged
        } else {
            val rankMap = order.withIndex().associate { it.value to it.index }
            merged.sortedBy { rankMap[SettingsStore.normalizeVodUrl(it.url)] ?: Int.MAX_VALUE }
        }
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

    /** 后台线程跨源聚合点播结果（支持按所选点播源实时过滤），同名不同源折叠为单卡片并按关键词精准度排序 */
    val vodGroups: StateFlow<List<VodGroup>> = combine(
        _uiState.map {
            VodGroupCriteria(
                results = it.vodResults,
                query = it.vodSearchQuery,
                selectedSourceKey = it.vodSelectedSourceKey,
            )
        }.distinctUntilChanged(),
        allVodSources,
        disabledVodKeys,
    ) { c, all, disabled ->
        val activeKey = c.selectedSourceKey?.takeIf { key ->
            all.any { it.key == key && !disabled.contains(it.key) } || c.results.any { it.sourceKey == key }
        }
        val filtered = if (activeKey != null) c.results.filter { it.sourceKey == activeKey } else c.results
        VodAggregator.aggregate(filtered, c.query)
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 当前搜索结果中各点播源命中的影片数量（用于来源筛选胶囊徽标与排序） */
    val vodSourceHitCounts: StateFlow<Map<String, Int>> = _uiState
        .map { it.vodResults }
        .distinctUntilChanged()
        .map { results -> results.groupingBy { it.sourceKey }.eachCount() }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** 全部源聚合后的影片总数（用于在单源筛选状态下仍显示「全部 (N)」） */
    val vodAllGroupCount: StateFlow<Int> = _uiState
        .map { it.vodResults to it.vodSearchQuery }
        .distinctUntilChanged()
        .map { (results, kw) -> VodAggregator.aggregate(results, kw).size }
        .flowOn(Dispatchers.Default)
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
            store.serverConfigFlow.collect { cfg ->
                playbackEngine.setMultiThreadBufferingEnabled(cfg.enableMultiThreadBuffer)
                val prevSource = _uiState.value.recommendSource
                val rawTarget = if (!initialLoaded) cfg.recommendSource else prevSource
                val migratedTarget = if (rawTarget == "dmm-rank") "javranking" else rawTarget
                val adultSources = setOf("hg-rank", "javranking", "javbus")
                val sanitizedSource = if (cfg.filterAdult && migratedTarget in adultSources) "hot-list" else migratedTarget
                val fellBackFromAdult = initialLoaded && prevSource in adultSources && sanitizedSource != prevSource
                _uiState.update {
                    it.copy(
                        serverConfig = cfg,
                        recommendSource = sanitizedSource,
                        episodeDescending = cfg.episodeDescending,
                        playOrderReverse = cfg.playOrderReverse,
                    )
                }
                if (!initialLoaded) {
                    initialLoaded = true
                    loadRecommendations()
                } else if (fellBackFromAdult) {
                    if (cfg.recommendSource in adultSources || cfg.recommendSource == "dmm-rank") {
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

    /** 根据收藏记录匹配可用的点播源（优先精确 key，再按标准化 URL 兜底，支持直连源回退） */
    private fun findHistoryForTitle(sourceKey: String, vodId: String, title: String): WatchHistoryItem? =
        favoritesCoordinator.findHistoryForTitle(sourceKey, vodId, title)

    fun openVodFromFavorite(fav: VodFavoriteItem) {
        val origin = _uiState.value.currentTab
        vodDetailReturnTab = if (origin != MainDestination.VOD) origin else null
        favoritesCoordinator.openVodFromFavorite(fav)
    }

    fun toggleCurrentVodFavorite() = favoritesCoordinator.toggleCurrentVodFavorite()

    fun removeVodFavorite(title: String) = favoritesCoordinator.removeVodFavorite(title)

    fun togglePinVodFavorite(title: String) = favoritesCoordinator.togglePinVodFavorite(title)

    fun clearVodFavorites() = favoritesCoordinator.clearVodFavorites()

    private fun syncFavoriteFromActiveVod(
        item: SearchResultItem,
        detail: VideoDetail,
        episodeIndex: Int = -1,
        clearUpdateFlag: Boolean = false,
    ) = favoritesCoordinator.syncFavoriteFromActiveVod(item, detail, episodeIndex, clearUpdateFlag)

    private fun syncFavoriteWatchedIndex(title: String, episodeIndex: Int) =
        favoritesCoordinator.syncFavoriteWatchedIndex(title, episodeIndex)

    fun maybeAutoCheckVodFavorites() = favoritesCoordinator.maybeAutoCheckVodFavorites()

    fun checkVodFavoritesUpdates(force: Boolean = true, singleTitle: String? = null) =
        favoritesCoordinator.checkVodFavoritesUpdates(force, singleTitle)

    fun skipIntroSecForTitle(title: String?): Int {
        if (title.isNullOrBlank()) return 0
        val key = VodAggregator.normalizeTitle(title)
        return vodSkipIntros.value[key] ?: 0
    }

    fun skipOutroSecForTitle(title: String?): Int {
        if (title.isNullOrBlank()) return 0
        val key = VodAggregator.normalizeTitle(title)
        return vodSkipOutros.value[key] ?: 0
    }

    fun currentVodTitle(): String {
        val st = _uiState.value
        return st.currentVodDetail?.videoInfo?.title?.takeIf { it.isNotBlank() }
            ?: st.selectedVodItem?.name.orEmpty()
    }

    fun setCurrentVodSkipIntroSec(sec: Int) {
        val title = currentVodTitle()
        if (title.isBlank()) return
        val key = VodAggregator.normalizeTitle(title)
        val safe = sec.coerceIn(0, 300)
        viewModelScope.launch {
            val next = LinkedHashMap(vodSkipIntros.value)
            next.remove(key)
            if (safe > 0) next[key] = safe
            store.saveVodSkipIntros(next)
            showToast(if (safe > 0) "《$title》跳过片头：${safe}秒" else "《$title》已关闭跳过片头")
        }
    }

    fun setCurrentVodSkipOutroSec(sec: Int) {
        val title = currentVodTitle()
        if (title.isBlank()) return
        val key = VodAggregator.normalizeTitle(title)
        val safe = sec.coerceIn(0, 300)
        playbackEngine.setSkipOutroMs(safe * 1000L)
        viewModelScope.launch {
            val next = LinkedHashMap(vodSkipOutros.value)
            next.remove(key)
            if (safe > 0) next[key] = safe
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

    fun searchFromRecommendation(title: String) {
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
        searchVod(title)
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

        // 若上次仅搜了单个源，现在切到「全部源」或另一个源，自动按新范围重新搜索
        if (st.vodSearchedScopeKey != null && st.vodSearchedScopeKey != targetKey) {
            _uiState.update { it.copy(vodSelectedSourceKey = targetKey) }
            searchVod(keywordOverride = st.vodSearchQuery, forceRaw = true)
            return
        }

        // 上次已搜全部源 → 零请求本地瞬间筛选
        val srcName = targetKey?.let { key -> allVodSources.value.find { it.key == key }?.name }
        val nextStatus = if (st.vodSearching) {
            st.vodSearchStatus
        } else if (targetKey != null && !srcName.isNullOrBlank()) {
            val count = st.vodResults.count { it.sourceKey == targetKey }
            "已筛选「$srcName」· 共 $count 部影片（全部源共 ${st.vodResults.size} 个片源）"
        } else {
            val groupedCount = VodAggregator.aggregate(st.vodResults, st.vodSearchQuery).size
            "共聚合 $groupedCount 部影片（${st.vodResults.size} 个片源）"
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

    fun searchVod(keywordOverride: String? = null, forceRaw: Boolean = false) {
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
                        vodSearchedScopeKey = activeSourceKey,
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
            val scopeLabel = if (!singleSourceName.isNullOrBlank()) "「$singleSourceName」" else "${targetSources.size} 个点播源"
            _uiState.update {
                it.copy(
                    vodSearchQuery = kw,
                    vodResolvedFromPinyin = resolvedFrom,
                    vodSuggestions = keptSuggestions,
                    vodSuggestLoading = false,
                    vodSearching = true,
                    vodResults = emptyList(),
                    vodSelectedSourceKey = activeSourceKey,
                    vodSearchedScopeKey = activeSourceKey,
                    selectedVodItem = null,
                    vodSourceVariants = emptyList(),
                    vodSpeedOutcomes = emptyMap(),
                    vodSpeedTesting = false,
                    vodSpeedProgress = "",
                    currentVodDetail = null,
                    vodSearchStatus = if (resolvedFrom != null) {
                        "已按拼音「$resolvedFrom」联想搜索「$kw」($scopeLabel)..."
                    } else if (!singleSourceName.isNullOrBlank()) {
                        "正在搜索「$singleSourceName」..."
                    } else {
                        "正在并行搜索 ${targetSources.size} 个点播源..."
                    },
                )
            }

            val seen = LinkedHashSet<String>()
            val acc = mutableListOf<SearchResultItem>()
            var responded = 0

            apiClient.searchVodStream(kw, targetSources, st.serverConfig, false)
                .catch { err ->
                    _uiState.update {
                        it.copy(vodSearching = false, vodSearchStatus = "搜索失败：${err.message}")
                    }
                }
                .collect { chunk ->
                    when (chunk.type) {
                        "source" -> {
                            responded++
                            VodAggregator.filterRelevant(chunk.list, kw).forEach { item ->
                                if (seen.add("${item.sourceKey}_${item.vodId}")) acc.add(item)
                            }
                            val groupedCount = VodAggregator.aggregate(acc, kw).size
                            _uiState.update {
                                it.copy(
                                    vodResults = acc.toList(),
                                    vodSearchStatus = if (!singleSourceName.isNullOrBlank()) {
                                        "「$singleSourceName」已找到 ${acc.size} 部影片..."
                                    } else {
                                        "已聚合 $groupedCount 部（${acc.size} 个片源）· 进度 $responded/${targetSources.size}"
                                    },
                                )
                            }
                            syncLiveVariantsForActiveDetail(acc.toList(), isFinal = false)
                        }
                        "done" -> {
                            val rawFinal = chunk.list.ifEmpty { acc.toList() }
                            val finalList = VodAggregator.filterRelevant(rawFinal, kw)
                            val groupedCount = VodAggregator.aggregate(finalList, kw).size
                            val curFilterKey = _uiState.value.vodSelectedSourceKey
                            val finalStatus = when {
                                !singleSourceName.isNullOrBlank() -> "「$singleSourceName」共找到 ${finalList.size} 部影片"
                                curFilterKey != null -> {
                                    val filterName = allVodSources.value.find { it.key == curFilterKey }?.name ?: curFilterKey
                                    val filteredCnt = finalList.count { it.sourceKey == curFilterKey }
                                    "已筛选「$filterName」· 共 $filteredCnt 部影片（全部源共 ${finalList.size} 个片源）"
                                }
                                else -> "共聚合 $groupedCount 部影片（${finalList.size} 个片源）"
                            }
                            _uiState.update {
                                it.copy(
                                    vodSearching = false,
                                    vodResults = finalList,
                                    vodSearchStatus = finalStatus,
                                )
                            }
                            syncLiveVariantsForActiveDetail(finalList, isFinal = true)
                        }
                    }
                }
            _uiState.update { it.copy(vodSearching = false) }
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

        // 保留历史选择逻辑：若未单独筛选指定源，且该影片存在观看历史，优先恢复历史选择的片源、线路与进度
        if (selectedSourceFilter == null) {
            val normTitle = VodAggregator.normalizeTitle(group.primary.name)
            val hasHomonymousPeers = VodAggregator.aggregate(
                st.vodResults.filter { VodAggregator.normalizeTitle(it.name) == normTitle },
            ).size > 1
            val exactHistoryPair = watchHistory.value
                .filter { VodAggregator.normalizeTitle(it.title) == normTitle }
                .firstNotNullOfOrNull { h ->
                    val matched = allVariants.firstOrNull { it.sourceKey == h.sourceKey && it.vodId == h.vodId }
                    matched?.let { h to it }
                }
            val fallbackHistoryPair = if (exactHistoryPair == null && !hasHomonymousPeers) {
                watchHistory.value
                    .firstOrNull { VodAggregator.normalizeTitle(it.title) == normTitle }
                    ?.let { h ->
                        allVariants.firstOrNull { it.sourceKey == h.sourceKey }?.let { h to it }
                    }
            } else null
            val resolvedHistory = exactHistoryPair ?: fallbackHistoryPair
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
                    val saved = findHistoryForTitle(
                        sourceKey = item.sourceKey,
                        vodId = item.vodId,
                        title = detail.videoInfo.title?.takeIf { it.isNotBlank() } ?: item.name,
                    )
                    val targetEp = when {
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
                    playVodEpisode(targetEp, startPositionMs = startPos)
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
                        val alreadySearchedAllForTitle = curState.vodSearchedScopeKey == null &&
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
                    val isAuthPending = err is com.libretv.android.tvbox.TvBoxAuthPendingException || !app.isMainWindowFocused
                    if (isAuthPending) {
                        apiClient.tvBoxSpiderManager?.markSourceAuthRequired(source.key)
                        _uiState.update {
                            it.copy(vodDetailLoading = false, vodDetailError = "请先完成网盘扫码授权")
                        }
                        showToast("请完成网盘扫码授权，返回后可继续播放")
                        return@onFailure
                    }
                    _uiState.update {
                        it.copy(vodDetailLoading = false, vodDetailError = err.message ?: "加载详情失败")
                    }
                    // 详情本身就拉取失败时，若还有其他同名片源则自动切换；若暂无候选源则后台补搜其他源
                    val curAfterFail = _uiState.value
                    val alreadySearchedAllForTitle = curAfterFail.vodSearchedScopeKey == null &&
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
        val enabledSources = allVodSources.value.filterNot { disabled.contains(it.key) }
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
        // 自动静默测速（进播放时）：放行 MacCMS 直链源 + 免登直采 TVBox 爬虫 + 已持久化授权的网盘爬虫（仅测已授权网盘线路）+ 当前已选源；
        // 仅跳过未授权的网盘爬虫，既能把免登爬虫和已登录夸克等纳入测速，又绝不乱弹二维码！
        val spiderMgr = apiClient.tvBoxSpiderManager
        val eligiblePool = if (silent) {
            orderedByConfig.filter { v ->
                val isCurrent = curItem != null && v.sourceKey == curItem.sourceKey && v.vodId == curItem.vodId
                val src = allSourcesMap[v.sourceKey]
                isCurrent || src?.isSpider != true || spiderMgr?.canProbeSpiderSource(src) == true
            }
        } else {
            orderedByConfig
        }
        if (eligiblePool.isEmpty()) return
        val targetVariants = if (maxVariants < eligiblePool.size) {
            val top = eligiblePool.take(maxVariants).toMutableList()
            if (curItem != null && top.none { it.sourceKey == curItem.sourceKey && it.vodId == curItem.vodId }) {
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
                            // 同源下若测出更快的线路，顺滑切至该最快线路
                            val bestRouteIdx = bestOutcome.detail?.selectedRouteIndex ?: -1
                            val curDetail = _uiState.value.currentVodDetail
                            if (curDetail != null && bestRouteIdx in curDetail.routes.indices && bestRouteIdx != curDetail.selectedRouteIndex) {
                                switchVodPlayRoute(bestRouteIdx, isAutoFallback = true)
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
            showToast("当前已是最速片源：${bestVariant.sourceName} (${bestOutcome.formatBadge()})")
        } else {
            switchVodSource(
                variant = bestVariant,
                isAutoSwitch = false,
                customToast = "已切换最速片源：${bestVariant.sourceName} (${bestOutcome.formatBadge()})",
            )
        }
    }

    /** 详情页一键换源：保留当前集数与播放进度 */
    fun switchVodSource(
        variant: SearchResultItem,
        isAutoSwitch: Boolean = false,
        customToast: String? = null,
    ) {
        val st = _uiState.value
        if (st.selectedVodItem?.sourceKey == variant.sourceKey && st.selectedVodItem.vodId == variant.vodId) return
        if (!isAutoSwitch) {
            vodManualSourceLocked = true
        }
        val keepEpisode = st.currentEpisodeIndex.coerceAtLeast(0)
        val keepPos = playbackEngine.currentPositionMs()
        showToast(
            customToast ?: if (isAutoSwitch) "当前片源连接异常，已自动切换：${variant.sourceName}"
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

    /** 详情页切换同一片源下的播放线路（支持用户手动切换与失败自动回退） */
    fun switchVodPlayRoute(routeIndex: Int, isAutoFallback: Boolean = false) {
        val st = _uiState.value
        val detail = st.currentVodDetail ?: return
        if (routeIndex !in detail.routes.indices || routeIndex == detail.selectedRouteIndex) return
        val chosen = detail.routes[routeIndex]
        if (!isAutoFallback) {
            vodManualSourceLocked = true
            triedPlayRouteIndices.clear()
            if (chosen.flag.isNotBlank()) preferredRouteFlag = chosen.flag
        }
        val updatedDetail = detail.copy(
            selectedRouteIndex = routeIndex,
            episodes = chosen.episodes.map { it.url },
            episodeItems = chosen.episodes,
        )
        val keepEp = st.currentEpisodeIndex.coerceIn(0, (chosen.episodes.size - 1).coerceAtLeast(0))
        val keepPos = playbackEngine.currentPositionMs()
        _uiState.update {
            it.copy(
                currentVodDetail = updatedDetail,
                currentEpisodeIndex = -1,
            )
        }
        showToast(
            if (isAutoFallback) "当前线路异常，已自动切换线路：${chosen.flag}"
            else "已切换线路：${chosen.flag}"
        )
        if (chosen.episodes.isNotEmpty()) {
            playVodEpisode(keepEp, startPositionMs = keepPos)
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
        if (st.playback != null && !st.playback.isLive && playbackEngine.state.value.isPlaying) {
            clearPendingAuthRetry()
            return
        }
        pendingAuthRetryJob?.cancel()
        pendingAuthRetryJob = viewModelScope.launch {
            kotlinx.coroutines.delay(600L)
            if (!app.isMainWindowFocused) return@launch
            val latest = _uiState.value.selectedVodItem ?: return@launch
            if ("${latest.sourceKey}_${latest.vodId}" != retryKey) return@launch
            clearPendingAuthRetry()
            playVodEpisode(retryEp)
        }
    }

    /** 播放/解析失败时的标准二级回退：先尝试同源下的其他可用线路，全部线路都不行才自动切换其他片源；弹出二维码时绝不回退 */
    private fun tryAutoFallbackRouteThenSource(failureReason: String = "连接异常"): Boolean {
        if (!app.isMainWindowFocused) return false
        if (tryAutoSwitchNextPlayRoute()) return true
        return tryAutoSwitchNextVodSource(failureReason)
    }

    /** 同源内切换到下一条尚未尝试且未触发扫码的线路（UI 线路高亮同步更新） */
    private fun tryAutoSwitchNextPlayRoute(): Boolean {
        if (!app.isMainWindowFocused) return false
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
        if (!app.isMainWindowFocused) return false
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
    ) {
        val st = _uiState.value
        // 再次点击/遥控器确认当前正在播的集数 → 零重载极速全屏
        if (!fullscreen && startPositionMs < 0L && st.currentEpisodeIndex == index && st.playback != null && !st.playback.isLive && !st.playback.isFullscreen) {
            setPlayerFullscreen(true)
            return
        }
        val detail = st.currentVodDetail ?: return
        val eps = detail.normalizedEpisodes()
        if (index !in eps.indices) return
        val ep = eps[index]
        val title = detail.videoInfo.title ?: st.selectedVodItem?.name ?: "影视点播"
        val item = st.selectedVodItem
        val source = item?.let { itItem -> allVodSources.value.find { it.key == itItem.sourceKey } }
        val skipIntroSecForFilm = skipIntroSecForTitle(title)
        val skipOutroSecForFilm = skipOutroSecForTitle(title)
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
                saveWatchHistoryEntry(
                    item = item,
                    title = title,
                    cover = detail.videoInfo.cover ?: item.pic,
                    episodeIndex = index,
                    episodeName = ep.name ?: "第${index + 1}集",
                    routeFlag = curRouteFlag.takeIf { it.isNotBlank() },
                    positionMs = resolvedStart,
                )
            }
        }

        vodPlayResolveJob?.cancel()
        danmakuLoadJob?.cancel()
        _danmakuItems.value = emptyList()
        _uiState.update { it.copy(danmakuLoading = false, danmakuSourceLabel = null) }
        clearPendingAuthRetry()
        if (source != null && source.isSpider) {
            vodLoadStartMs = System.currentTimeMillis()
            _uiState.update { it.copy(currentEpisodeIndex = index) }
            vodPlayResolveJob = viewModelScope.launch {
                apiClient.resolveVodEpisodePlay(source, ep)
                    .onSuccess { media ->
                        val cur = _uiState.value.selectedVodItem
                        if (cur?.sourceKey != item?.sourceKey || cur?.vodId != item?.vodId) return@onSuccess
                        startResolvedPlayback(media.url, media.headers)
                    }
                    .onFailure { err ->
                        val cur = _uiState.value.selectedVodItem
                        if (cur?.sourceKey != item?.sourceKey || cur?.vodId != item?.vodId) return@onFailure
                        val isAuthPending = err is com.libretv.android.tvbox.TvBoxAuthPendingException || !app.isMainWindowFocused
                        if (isAuthPending) {
                            apiClient.tvBoxSpiderManager?.markRouteAuthRequired(source.key, ep.flag.orEmpty())
                            pendingAuthRetryVariantKey = "${item.sourceKey}_${item.vodId}"
                            pendingAuthRetryEpisodeIndex = index
                            showToast("请完成网盘扫码授权，返回后将自动起播")
                            return@onFailure
                        }
                        if (!tryAutoFallbackRouteThenSource(failureReason = err.message ?: "解析失败")) {
                            showToast("当前片源所有线路均解析失败：${err.message}")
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
    ) {
        viewModelScope.launch {
            val entry = WatchHistoryItem(
                sourceKey = item.sourceKey,
                sourceName = item.sourceName,
                sourceUrl = item.sourceUrl ?: allVodSources.value.find { it.key == item.sourceKey }?.url,
                vodId = item.vodId,
                title = title,
                cover = cover,
                episodeIndex = episodeIndex,
                episodeName = episodeName,
                routeFlag = routeFlag,
                positionMs = positionMs,
                updatedAt = System.currentTimeMillis(),
            )
            val normTitle = VodAggregator.normalizeTitle(entry.title)
            val updated = listOf(entry) + watchHistory.value.filterNot {
                (it.sourceKey == entry.sourceKey && it.vodId == entry.vodId) ||
                    VodAggregator.normalizeTitle(it.title) == normTitle
            }
            store.saveWatchHistory(updated)
            syncFavoriteWatchedIndex(entry.title, episodeIndex)
        }
    }

    fun toggleEpisodeDescending() {
        val next = !_uiState.value.episodeDescending
        _uiState.update { it.copy(episodeDescending = next) }
        updateServerPreferences { it.copy(episodeDescending = next) }
    }

    fun togglePlayOrderReverse() {
        val next = !_uiState.value.playOrderReverse
        _uiState.update { it.copy(playOrderReverse = next) }
        updateServerPreferences { it.copy(playOrderReverse = next) }
        showToast(if (next) "连播方向：向左播放 (←)" else "连播方向：向右播放 (→)")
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
                val query = com.libretv.android.player.NativeDanmakuRepository.Query(
                    title = title,
                    year = year,
                    typeName = typeName,
                    episodeName = ep.name,
                    episodeIndex = anchorEp,
                    totalEpisodes = eps.size,
                    startPositionMs = startPositionMs,
                )
                val matched = com.libretv.android.player.NativeDanmakuRepository.loadDanmaku(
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
        if (!u.startsWith("http", true)) {
            showToast("请输入有效的 http(s) 点播源 API 地址")
            return
        }
        viewModelScope.launch {
            val updated = customVodSources.value.map { src ->
                if (src.url == originalUrl) {
                    src.copy(name = n, url = u, isAdult = isAdult)
                } else src
            }
            store.saveCustomVodSources(updated)
            val oldNorm = SettingsStore.normalizeVodUrl(originalUrl)
            val newNorm = SettingsStore.normalizeVodUrl(u)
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
                if (src.url == url) src.copy(isAdult = !src.isAdult) else src
            }
            store.saveCustomVodSources(updated)
        }
    }

    fun removeLocalVodSource(url: String) {
        viewModelScope.launch {
            store.saveCustomVodSources(customVodSources.value.filterNot { it.url == url })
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
            var done = 0
            var okCount = 0
            var failCount = 0

            apiClient.probeVodSources(sources, _uiState.value.serverConfig)
                .catch { err ->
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
                        if (autoDisableFailed) disabledSet.remove(outcome.key)
                    } else {
                        failCount++
                        if (autoDisableFailed) disabledSet.add(outcome.key)
                    }
                    if (autoDisableFailed) {
                        store.saveDisabledVodKeys(disabledSet.toSet())
                    }
                    _uiState.update { cur ->
                        cur.copy(
                            vodProbingSourceKeys = cur.vodProbingSourceKeys - outcome.key,
                            vodSourceHealth = cur.vodSourceHealth + (outcome.key to outcome),
                            vodSourceProbeProgress = "${labelPrefix}测活中 $done/${sources.size} · $okCount 可用 · $failCount 失效",
                        )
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
            store.saveCustomVodSources(remaining)
            store.saveDisabledVodKeys(disabledVodKeys.value - failedKeys)
            _uiState.update { st ->
                st.copy(
                    vodSourceHealth = st.vodSourceHealth.filterKeys { !failedKeys.contains(it) },
                    vodSourceProbeProgress = "已清理 $removed 个失效点播源",
                )
            }
            showToast("已删除 $removed 个失效点播源")
        }
    }

    fun importSubscription(subUrl: String) {
        val u = subUrl.trim()
        if (!u.startsWith("http", true)) {
            showToast("请输入有效的订阅地址")
            return
        }
        val st = _uiState.value
        viewModelScope.launch {
            showToast("正在导入订阅...")
            apiClient.importSubscription(u, st.serverConfig, false)
                .onSuccess { bundle ->
                    val summary = configSync.mergeBundle(bundle, st.serverConfig, defaultOrigin = "subscription")
                    showToast(summary.toUserMessage())
                }
                .onFailure { err ->
                    showToast("导入失败：${err.message}")
                }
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
        )
    }

    fun removeWatchHistoryItem(sourceKey: String, vodId: String, title: String = "") {
        viewModelScope.launch {
            val normTitle = title.takeIf { it.isNotBlank() }?.let { VodAggregator.normalizeTitle(it) }
            val remaining = watchHistory.value.filterNot {
                (it.sourceKey == sourceKey && it.vodId == vodId) ||
                    (normTitle != null && VodAggregator.normalizeTitle(it.title) == normTitle)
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
        val msg = downloadManager.enqueue(
            title = title,
            episodeName = epName,
            rawUrl = ep.url,
            cover = cover,
            sourceName = item.sourceName,
        )
        showToast(msg)
    }

    fun downloadVodEpisodes(indices: Collection<Int>) {
        val st = _uiState.value
        val item = st.selectedVodItem ?: return
        val detail = st.currentVodDetail ?: return
        val eps = detail.normalizedEpisodes()
        val title = detail.videoInfo.title?.takeIf { it.isNotBlank() } ?: item.name
        val cover = detail.videoInfo.cover?.takeIf { it.isNotBlank() } ?: item.pic.orEmpty()
        var queued = 0
        indices.sorted().forEach { idx ->
            val ep = eps.getOrNull(idx) ?: return@forEach
            val epName = ep.name?.takeIf { it.isNotBlank() } ?: "第${idx + 1}集"
            downloadManager.enqueue(
                title = title,
                episodeName = epName,
                rawUrl = ep.url,
                cover = cover,
                sourceName = item.sourceName,
            )
            queued++
        }
        if (queued > 0) showToast("已将 $queued 集加入离线缓存队列")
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
