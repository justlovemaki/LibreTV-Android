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
import java.util.Calendar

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
)

data class MainUiState(
    val currentTab: MainDestination = MainDestination.HOME,
    // App preferences
    val serverConfig: ServerConnectionConfig = ServerConnectionConfig(),

    // Home Recommendations
    val recommendSource: String = "hot-list", // "hot-list" | "douban" | "bangumi"
    val doubanType: String = "movie", // "movie" | "tv"
    val doubanTag: String = "热门",
    val hotListId: String = "douban_movie_weekly",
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

    // Active Player, Cast & Navigation
    val playback: ActivePlayback? = null,
    val showCastDialog: Boolean = false,
    val hasTabBackStack: Boolean = false,
    val settingsSectionKey: String = "VOD",
    val toastMessage: String? = null,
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

    private val _uiState = MutableStateFlow(MainUiState(bangumiWeekday = todayWeekday()))
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    val playbackEngine: PlaybackEngine = PlaybackEngine(
        context = application,
        baseOkHttpClient = apiClient.okHttpClient,
        scope = viewModelScope,
        onAutoFallback = { tryFallbackPlaybackRoute() },
        onAutoSwitchVodSource = { tryAutoSwitchNextVodSource() },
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

    /** 点播收藏 / 追剧清单（按标准化片名去重） */
    val vodFavorites: StateFlow<List<VodFavoriteItem>> = store.vodFavoritesFlow
        .map { list ->
            list.sortedByDescending { it.addedAt }
                .distinctBy { VodAggregator.normalizeTitle(it.title) }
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

    private var recommendJob: Job? = null
    private var recommendMoreJob: Job? = null
    private var recommendRequestSeq: Long = 0L
    private var recommendMoreSeq: Long = 0L
    private var probeJob: Job? = null
    private var vodSourceProbeJob: Job? = null
    private var vodSearchJob: Job? = null
    private var vodSuggestJob: Job? = null
    private var vodSpeedJob: Job? = null
    private var vodAltDiscoveryJob: Job? = null
    private var initialLoaded = false
    private val triedVodVariantIds = LinkedHashSet<String>()
    private val tabBackStack = ArrayDeque<MainDestination>()
    private var vodDetailReturnTab: MainDestination? = null

    init {
        viewModelScope.launch {
            store.serverConfigFlow.collect { cfg ->
                playbackEngine.setMultiThreadBufferingEnabled(cfg.enableMultiThreadBuffer)
                _uiState.update {
                    it.copy(
                        serverConfig = cfg,
                        recommendSource = if (!initialLoaded) cfg.recommendSource else it.recommendSource,
                        episodeDescending = cfg.episodeDescending,
                        playOrderReverse = cfg.playOrderReverse,
                    )
                }
                if (!initialLoaded) {
                    initialLoaded = true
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

    /** 从「我的追剧/收藏」直接打开播放：记住来源页便于返回 */
    fun openVodFromFavorite(fav: VodFavoriteItem) {
        val origin = _uiState.value.currentTab
        vodDetailReturnTab = if (origin != MainDestination.VOD) origin else null
        selectTab(MainDestination.VOD, recordHistory = false)
        openVodDetail(
            item = SearchResultItem(
                sourceKey = fav.sourceKey,
                sourceName = fav.sourceName,
                sourceUrl = fav.sourceUrl,
                vodId = fav.vodId,
                name = fav.title,
                pic = fav.cover,
                remarks = fav.remarks,
            ),
        )
    }

    fun toggleCurrentVodFavorite() {
        val item = _uiState.value.selectedVodItem ?: return
        val detail = _uiState.value.currentVodDetail
        val title = detail?.videoInfo?.title?.takeIf { it.isNotBlank() } ?: item.name
        val norm = VodAggregator.normalizeTitle(title)
        viewModelScope.launch {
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
                )
                store.saveVodFavorites(listOf(added) + cur)
                showToast("已加入追剧收藏")
            }
        }
    }

    fun removeVodFavorite(title: String) {
        val norm = VodAggregator.normalizeTitle(title)
        viewModelScope.launch {
            store.saveVodFavorites(vodFavorites.value.filterNot { VodAggregator.normalizeTitle(it.title) == norm })
            showToast("已移除收藏")
        }
    }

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
        )
    }

    fun clearToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    fun showToast(msg: String) {
        _uiState.update { it.copy(toastMessage = msg) }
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

    fun setRecommendSource(source: String) {
        _uiState.update { it.copy(recommendSource = source) }
        updateServerPreferences { it.copy(recommendSource = source) }
        loadRecommendations()
    }

    fun setDoubanFilter(type: String = _uiState.value.doubanType, tag: String = _uiState.value.doubanTag) {
        val normalizedTag = DoubanCategories.normalizeTag(type, tag)
        _uiState.update { it.copy(doubanType = type, doubanTag = normalizedTag) }
        loadRecommendations()
    }

    fun setHotListId(id: String) {
        _uiState.update { it.copy(hotListId = id) }
        loadRecommendations()
    }

    fun setBangumiWeekday(weekday: Int) {
        val dayItems = _uiState.value.bangumiDays.find { it.weekday == weekday }?.items.orEmpty()
        _uiState.update { it.copy(bangumiWeekday = weekday, recommendItems = dayItems) }
    }

    fun loadRecommendations() {
        recommendJob?.cancel()
        recommendMoreJob?.cancel()
        val requestSeq = ++recommendRequestSeq
        val st = _uiState.value
        val reqSource = st.recommendSource
        val reqDoubanType = st.doubanType
        val reqDoubanTag = DoubanCategories.normalizeTag(reqDoubanType, st.doubanTag)
        val reqHotListId = st.hotListId
        _uiState.update {
            it.copy(
                doubanTag = if (reqSource == "douban") reqDoubanTag else it.doubanTag,
                recommendLoading = true,
                recommendLoadingMore = false,
                recommendCanLoadMore = false,
                recommendError = null,
            )
        }
        recommendJob = viewModelScope.launch {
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
                        _uiState.update {
                            it.copy(
                                recommendLoading = false,
                                recommendItems = items,
                                recommendCanLoadMore = items.size >= 20,
                            )
                        }
                    }.onFailure { err ->
                        if (!isRequestStillCurrent()) return@onFailure
                        _uiState.update { it.copy(recommendLoading = false, recommendError = err.message) }
                    }
                }
                "bangumi" -> {
                    apiClient.getBangumiCalendar(st.serverConfig, false)
                        .onSuccess { days ->
                            if (!isRequestStillCurrent()) return@onSuccess
                            val curWeekday = _uiState.value.bangumiWeekday
                            val items = days.find { it.weekday == curWeekday }?.items
                                ?: days.firstOrNull()?.items.orEmpty()
                            _uiState.update {
                                it.copy(recommendLoading = false, bangumiDays = days, recommendItems = items)
                            }
                        }
                        .onFailure { err ->
                            if (!isRequestStillCurrent()) return@onFailure
                            _uiState.update { it.copy(recommendLoading = false, recommendError = err.message) }
                        }
                }
                else -> {
                    apiClient.getHotList(st.serverConfig, false, reqHotListId)
                        .onSuccess { items ->
                            if (!isRequestStillCurrent()) return@onSuccess
                            _uiState.update { it.copy(recommendLoading = false, recommendItems = items) }
                        }
                        .onFailure { err ->
                            if (!isRequestStillCurrent()) return@onFailure
                            _uiState.update { it.copy(recommendLoading = false, recommendError = err.message) }
                        }
                }
            }
        }
    }

    /** 豆瓣分类推荐分页加载更多 */
    fun loadMoreRecommendations() {
        val st = _uiState.value
        if (st.recommendSource != "douban" || st.recommendLoading || st.recommendLoadingMore || !st.recommendCanLoadMore) return
        val baseSeq = recommendRequestSeq
        val moreSeq = ++recommendMoreSeq
        val reqDoubanType = st.doubanType
        val reqDoubanTag = DoubanCategories.normalizeTag(reqDoubanType, st.doubanTag)
        val nextStart = st.recommendItems.size
        recommendMoreJob?.cancel()
        _uiState.update { it.copy(recommendLoadingMore = true) }
        recommendMoreJob = viewModelScope.launch {
            apiClient.getDoubanRecommend(
                config = st.serverConfig,
                serverVerified = false,
                type = reqDoubanType,
                tag = reqDoubanTag,
                pageStart = nextStart,
                pageSize = 30,
            ).onSuccess { more ->
                if (baseSeq != recommendRequestSeq || moreSeq != recommendMoreSeq) return@onSuccess
                val cur = _uiState.value
                val seen = cur.recommendItems.map { it.id }.toHashSet()
                val appended = more.filter { seen.add(it.id) }
                _uiState.update {
                    it.copy(
                        recommendLoadingMore = false,
                        recommendItems = it.recommendItems + appended,
                        recommendCanLoadMore = appended.isNotEmpty() && more.size >= 15,
                    )
                }
            }.onFailure { err ->
                if (baseSeq != recommendRequestSeq || moreSeq != recommendMoreSeq) return@onFailure
                _uiState.update { it.copy(recommendLoadingMore = false) }
                showToast("加载更多失败：${err.message}")
            }
        }
    }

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

    fun loadLiveSource(source: LiveSourceConfig, force: Boolean = false) {
        probeJob?.cancel()
        val st = _uiState.value
        _uiState.update {
            it.copy(
                selectedLiveSourceUrl = source.url,
                selectedLiveSourceEpg = source.epg.orEmpty(),
                liveLoading = true,
                liveError = null,
                selectedGroup = "__all__",
                probeOutcomes = emptyMap(),
                isProbing = false,
                probeProgressText = "",
            )
        }
        viewModelScope.launch {
            apiClient.loadLivePlaylist(
                url = source.url,
                config = st.serverConfig,
                serverVerified = false,
                force = force,
                localFileReader = { store.readLocalM3uFile(it) },
            ).onSuccess { playlist ->
                val groups = playlist.groups.ifEmpty {
                    playlist.channels.mapNotNull { it.group }.distinct().sorted()
                }
                _uiState.update {
                    it.copy(
                        liveLoading = false,
                        channels = playlist.channels,
                        channelGroups = groups,
                        liveError = if (playlist.channels.isEmpty()) "未解析到有效直播频道" else null,
                    )
                }
                // 开启「自动续播上次频道」且当前未在播时，自动切回上次观看的频道
                val saved = lastLivePlayback.value
                if (
                    _uiState.value.serverConfig.autoResumeLastLive &&
                    _uiState.value.playback == null &&
                    _uiState.value.currentTab == MainDestination.IPTV &&
                    saved != null &&
                    saved.channelUrl.isNotBlank()
                ) {
                    val matched = playlist.channels.find { it.url == saved.channelUrl }
                    if (matched != null) {
                        playLiveChannel(matched, fullscreen = false)
                    }
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(liveLoading = false, liveError = err.message ?: "加载直播源失败")
                }
            }
        }
    }

    fun setChannelGroup(group: String) {
        _uiState.update { it.copy(selectedGroup = group) }
    }

    fun setChannelSearchQuery(q: String) {
        _uiState.update { it.copy(channelSearchQuery = q) }
    }

    fun setChannelFilter(filter: String) {
        _uiState.update { it.copy(channelFilter = filter) }
    }

    fun toggleFavoriteChannel(url: String) {
        viewModelScope.launch {
            val next = favoriteChannels.value.toMutableSet()
            if (!next.add(url)) next.remove(url)
            store.saveFavoriteChannels(next)
        }
    }

    fun playLiveChannel(channel: LiveChannel, fullscreen: Boolean = false) {
        val st = _uiState.value
        // 再次点击/遥控器确认当前正在播的频道 → 零重载极速全屏
        if (!fullscreen && st.currentChannel?.url == channel.url && st.playback?.isLive == true && !st.playback.isFullscreen) {
            setPlayerFullscreen(true)
            return
        }
        val candidates = apiClient.buildLivePlayCandidates(channel.url, st.serverConfig, false)
        val first = candidates.firstOrNull() ?: (channel.url to "直连")
        _uiState.update {
            it.copy(
                currentChannel = channel,
                currentEpg = null,
                playback = ActivePlayback(
                    title = channel.name,
                    subtitle = channel.group ?: "直播",
                    rawUrl = channel.url,
                    playableUrl = first.first,
                    isLive = true,
                    routeBadge = first.second,
                    candidates = candidates,
                    candidateIndex = 0,
                    isFullscreen = fullscreen || (it.playback?.isFullscreen == true),
                ),
            )
        }
        playbackEngine.load(playableUrl = first.first, isLive = true, forceReload = true)
        loadEpgForChannel(channel)
        val srcUrl = _uiState.value.selectedLiveSourceUrl
        if (srcUrl.isNotBlank() && channel.url.isNotBlank()) {
            viewModelScope.launch {
                store.saveLastLivePlayback(LastLivePlayback(sourceUrl = srcUrl, channelUrl = channel.url))
            }
        }
    }

    /** TV 遥控器数字键直切频道（1-based 序号） */
    fun playLiveChannelByNumber(number: Int) {
        val list = filteredChannels.value
        val idx = number - 1
        if (idx in list.indices) {
            val target = list[idx]
            playLiveChannel(target, fullscreen = _uiState.value.playback?.isFullscreen == true)
            showToast("已切至 $number · ${target.name}")
        } else {
            showToast("无第 $number 频道（共 ${list.size} 个）")
        }
    }

    fun switchChannelRelative(delta: Int) {
        val list = filteredChannels.value
        val cur = _uiState.value.currentChannel ?: return
        val idx = list.indexOfFirst { it.url == cur.url }
        if (idx < 0 || list.isEmpty()) return
        val nextIdx = (idx + delta + list.size) % list.size
        playLiveChannel(list[nextIdx], fullscreen = _uiState.value.playback?.isFullscreen == true)
    }

    private fun loadEpgForChannel(channel: LiveChannel) {
        val st = _uiState.value
        val epgUrl = st.selectedLiveSourceEpg.ifBlank { st.serverConfig.customEpgUrl.trim() }
        if (epgUrl.isBlank()) return
        val primaryKey = channel.tvgId?.takeIf { it.isNotBlank() }
            ?: channel.rawName?.takeIf { it.isNotBlank() }
            ?: channel.name
        val aliases = listOfNotNull(channel.tvgId, channel.rawName, channel.name)
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != primaryKey }
            .distinct()
        viewModelScope.launch {
            apiClient.getLiveEpg(epgUrl, primaryKey, aliases, st.serverConfig, false)
                .onSuccess { epg ->
                    if (_uiState.value.currentChannel?.url == channel.url) {
                        _uiState.update { it.copy(currentEpg = epg) }
                    }
                }
        }
    }

    fun toggleLiveProbe() {
        if (_uiState.value.isProbing) {
            probeJob?.cancel()
            _uiState.update { it.copy(isProbing = false, probeProgressText = "测活已停止") }
            return
        }
        val list = filteredChannels.value
        if (list.isEmpty()) {
            showToast("当前列表为空，无法测活")
            return
        }
        val st = _uiState.value
        val urls = list.map { it.url }.distinct()
        _uiState.update { it.copy(isProbing = true, probeProgressText = "测活中 0/${urls.size}") }

        probeJob = viewModelScope.launch {
            var count = 0
            apiClient.probeLiveUrls(urls, st.serverConfig, false)
                .catch { err ->
                    _uiState.update { it.copy(isProbing = false, probeProgressText = "测活失败：${err.message}") }
                }
                .collect { outcome ->
                    count++
                    _uiState.update { cur ->
                        cur.copy(
                            probeOutcomes = cur.probeOutcomes + (outcome.url to outcome),
                            probeProgressText = "测活中 $count/${urls.size}",
                        )
                    }
                }
            val okTotal = _uiState.value.probeOutcomes.values.count { it.ok }
            _uiState.update {
                it.copy(isProbing = false, probeProgressText = "测活完成：$okTotal/${urls.size} 可用")
            }
        }
    }

    // ==================== VOD Search, Pinyin Suggest, History & Aggregation ====================

    fun setVodSearchQuery(q: String) {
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
            val next = cur.dropLast(1)
            setVodSearchQuery(next)
            if (next.isEmpty()) {
                _uiState.update {
                    it.copy(
                        vodResults = emptyList(),
                        vodSearchedScopeKey = null,
                        vodSearchStatus = defaultVodSearchHint(),
                    )
                }
            }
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
                        }
                    }
                }
            _uiState.update { it.copy(vodSearching = false) }
        }
    }

    fun openVodGroup(group: VodGroup) {
        triedVodVariantIds.clear()
        vodDetailReturnTab = null
        val allVariants = if (_uiState.value.vodSelectedSourceKey != null) {
            val others = VodAggregator.findAlternatives(group.primary, _uiState.value.vodResults)
                .filterNot { it.sourceKey == group.primary.sourceKey && it.vodId == group.primary.vodId }
            listOf(group.primary) + others
        } else {
            group.variants
        }
        openVodDetail(
            item = group.primary,
            variants = allVariants,
        )
    }

    fun openVodDetail(
        item: SearchResultItem,
        resumeEpisode: Int = -1,
        resumePositionMs: Long = -1L,
        variants: List<SearchResultItem>? = null,
        resetTriedVariants: Boolean = true,
        preserveSpeedResults: Boolean = false,
    ) {
        if (resetTriedVariants) {
            triedVodVariantIds.clear()
        }
        if (!preserveSpeedResults) {
            vodSpeedJob?.cancel()
            vodAltDiscoveryJob?.cancel()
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
        val cachedSummary = if (!preserveSpeedResults && cachedSpeedMap.isNotEmpty()) {
            formatSpeedSummary(cachedSpeedMap, resolvedVariants.size, fromCache = true)
        } else if (preserveSpeedResults) {
            st.vodSpeedProgress
        } else ""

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

        val onDetailReady: (VideoDetail) -> Unit = { detail ->
            _uiState.update {
                it.copy(vodDetailLoading = false, currentVodDetail = detail)
            }
            val eps = detail.normalizedEpisodes()
            if (eps.isNotEmpty()) {
                val saved = watchHistory.value.find {
                    it.sourceKey == item.sourceKey && it.vodId == item.vodId
                }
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
                playVodEpisode(targetEp, startPositionMs = startPos)
            }
            // 播放时默认关闭自动测速（需手动点「测速」或「选最速」）；仅在从「继续观看」直达且尚无其他源时后台补搜同名片源
            if (!preserveSpeedResults && resolvedVariants.size <= 1) {
                discoverAlternateSourcesInBackground(item)
            }
        }

        if (cachedDetail != null) {
            onDetailReady(cachedDetail)
            return
        }

        viewModelScope.launch {
            apiClient.getVodDetail(item.vodId, source, st.serverConfig, false)
                .onSuccess { detail ->
                    onDetailReady(detail)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(vodDetailLoading = false, vodDetailError = err.message ?: "加载详情失败")
                    }
                    // 详情本身就拉取失败时，若还有其他同名片源则自动切换；若暂无候选源则后台补搜其他源
                    if (!tryAutoSwitchNextVodSource() && !preserveSpeedResults && resolvedVariants.size <= 1) {
                        discoverAlternateSourcesInBackground(item)
                    }
                }
        }
    }

    /** 从「继续观看」直接续播时，后台静默跨源补搜同名影片的其他可用片源，方便随时换源与测速 */
    private fun discoverAlternateSourcesInBackground(anchor: SearchResultItem) {
        val disabled = disabledVodKeys.value
        val enabledSources = allVodSources.value.filterNot { disabled.contains(it.key) }
        if (enabledSources.size <= 1 || anchor.name.isBlank()) return

        vodAltDiscoveryJob?.cancel()
        val targetNorm = VodAggregator.normalizeTitle(anchor.name)
        val st = _uiState.value

        vodAltDiscoveryJob = viewModelScope.launch {
            val found = LinkedHashMap<String, SearchResultItem>()
            found["${anchor.sourceKey}_${anchor.vodId}"] = anchor

            apiClient.searchVodStream(anchor.name, enabledSources, st.serverConfig, false)
                .catch { /* 后台补源静默忽略错误 */ }
                .collect { chunk ->
                    var addedNew = false
                    chunk.list.forEach { cand ->
                        if (VodAggregator.normalizeTitle(cand.name) == targetNorm) {
                            val key = "${cand.sourceKey}_${cand.vodId}"
                            if (!found.containsKey(key)) {
                                found[key] = cand
                                addedNew = true
                            }
                        }
                    }
                    if (addedNew) {
                        val curItem = _uiState.value.selectedVodItem
                        if (curItem?.sourceKey == anchor.sourceKey && curItem.vodId == anchor.vodId) {
                            _uiState.update { it.copy(vodSourceVariants = found.values.toList()) }
                        }
                    }
                }

            val curItem = _uiState.value.selectedVodItem
            if (curItem?.sourceKey == anchor.sourceKey && curItem.vodId == anchor.vodId && found.size > 1) {
                val allVariants = found.values.toList()
                val epIdx = _uiState.value.currentEpisodeIndex.coerceAtLeast(0)
                val cachedMap = vodSpeedTester.getCachedOutcomes(allVariants, epIdx)
                _uiState.update {
                    it.copy(
                        vodSourceVariants = allVariants,
                        vodSpeedOutcomes = cachedMap.ifEmpty { it.vodSpeedOutcomes },
                        vodSpeedProgress = if (cachedMap.isNotEmpty()) formatSpeedSummary(cachedMap, allVariants.size, fromCache = true) else it.vodSpeedProgress,
                    )
                }
            }
        }
    }

    /** 手动并发测速当前影片的全部聚合片源（未命中 5 分钟缓存的自动实测；全部已缓存时再次点击则强制重测） */
    fun probeVodSources(autoSelectFastest: Boolean = false, silent: Boolean = false) {
        val st = _uiState.value
        val variants = st.vodSourceVariants
        if (variants.size <= 1) {
            if (!silent) showToast("当前影片仅 1 个片源")
            return
        }
        if (st.vodSpeedTesting && !autoSelectFastest) {
            vodSpeedJob?.cancel()
            _uiState.update { it.copy(vodSpeedTesting = false, vodSpeedProgress = "测速已停止") }
            return
        }

        vodSpeedJob?.cancel()
        val targetEpisode = st.currentEpisodeIndex.coerceAtLeast(0)
        val cachedNow = vodSpeedTester.getCachedOutcomes(variants, targetEpisode)
        val allCached = cachedNow.size == variants.size
        // 手动点「测速」且全部结果仍在 5 分钟缓存期内 → 强制重新测速；点「选最速」则直接复用缓存
        val forceRefresh = !autoSelectFastest && allCached

        val preloaded = buildMap<String, VideoDetail> {
            st.vodSpeedOutcomes.forEach { (k, v) -> v.detail?.let { put(k, it) } }
            cachedNow.forEach { (k, v) -> v.detail?.let { put(k, it) } }
            val activeItem = st.selectedVodItem
            val activeDetail = st.currentVodDetail
            if (activeItem != null && activeDetail != null) {
                put("${activeItem.sourceKey}_${activeItem.vodId}", activeDetail)
            }
        }

        _uiState.update {
            it.copy(
                vodSpeedTesting = true,
                vodSpeedOutcomes = if (forceRefresh) emptyMap() else cachedNow,
                vodSpeedProgress = if (forceRefresh) "重新测速 0/${variants.size}" else "测速 ${cachedNow.size}/${variants.size}",
            )
        }
        if (!silent) {
            showToast(
                when {
                    autoSelectFastest -> "正在测速并自动选择最速片源..."
                    forceRefresh -> "正在重新测速 ${variants.size} 个片源..."
                    cachedNow.isNotEmpty() -> "复用 ${cachedNow.size} 条缓存，测速其余 ${variants.size - cachedNow.size} 个片源..."
                    else -> "正在测速 ${variants.size} 个片源..."
                }
            )
        }

        vodSpeedJob = viewModelScope.launch {
            var doneCount = 0
            vodSpeedTester.probeVariants(
                variants = variants,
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
                    cur.copy(
                        vodSpeedOutcomes = cur.vodSpeedOutcomes + (outcome.variantKey to outcome),
                        vodSpeedProgress = "测速 $doneCount/${variants.size}",
                    )
                }
            }

            val finalOutcomes = _uiState.value.vodSpeedOutcomes
            val bestOutcome = finalOutcomes.values.filter { it.ok }.minByOrNull { it.rankScore() }
            _uiState.update {
                it.copy(
                    vodSpeedTesting = false,
                    vodSpeedProgress = formatSpeedSummary(finalOutcomes, variants.size, fromCache = false),
                )
            }

            if (autoSelectFastest) {
                if (bestOutcome != null) {
                    val bestVariant = variants.find { "${it.sourceKey}_${it.vodId}" == bestOutcome.variantKey }
                    if (bestVariant != null) {
                        val cur = _uiState.value.selectedVodItem
                        if (cur?.sourceKey == bestVariant.sourceKey && cur.vodId == bestVariant.vodId) {
                            showToast("当前已是最速片源：${bestVariant.sourceName} (${bestOutcome.formatBadge()})")
                        } else {
                            switchVodSource(bestVariant, isAutoSwitch = false, customToast = "已切换最速片源：${bestVariant.sourceName} (${bestOutcome.formatBadge()})")
                        }
                    }
                } else {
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
        )
    }

    /** 起播失败时优先切换到测速最快的未尝试同名片源（跳过已知失效源） */
    private fun tryAutoSwitchNextVodSource(): Boolean {
        val st = _uiState.value
        if (st.vodSourceVariants.size <= 1) return false
        val outcomes = st.vodSpeedOutcomes
        val untried = st.vodSourceVariants.filter { v ->
            !triedVodVariantIds.contains("${v.sourceKey}_${v.vodId}")
        }
        if (untried.isEmpty()) return false
        val next = untried
            .filter { outcomes["${it.sourceKey}_${it.vodId}"]?.ok != false }
            .minByOrNull { outcomes["${it.sourceKey}_${it.vodId}"]?.rankScore() ?: (Long.MAX_VALUE - 1) }
            ?: untried.first()
        switchVodSource(next, isAutoSwitch = true)
        return true
    }

    /** 手动循环切换下一个同名片源（优先按测速可用顺序切换） */
    fun cycleNextVodSource() {
        val st = _uiState.value
        val list = st.vodSourceVariants
        if (list.size <= 1) {
            showToast("暂无其他同名片源可切换")
            return
        }
        val outcomes = st.vodSpeedOutcomes
        val sorted = if (outcomes.isNotEmpty()) {
            list.sortedBy { outcomes["${it.sourceKey}_${it.vodId}"]?.rankScore() ?: (Long.MAX_VALUE - 1) }
        } else list
        val curIdx = sorted.indexOfFirst {
            it.sourceKey == st.selectedVodItem?.sourceKey && it.vodId == st.selectedVodItem?.vodId
        }
        val next = sorted[(curIdx + 1).coerceAtLeast(0) % sorted.size]
        switchVodSource(next, isAutoSwitch = false)
    }

    fun closeVodDetail() {
        vodSpeedJob?.cancel()
        vodAltDiscoveryJob?.cancel()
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
        val candidates = apiClient.buildVodPlayCandidates(ep.url, st.serverConfig, false)
        val first = candidates.firstOrNull() ?: (ep.url to "直连")

        val item = st.selectedVodItem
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

        _uiState.update {
            it.copy(
                currentEpisodeIndex = index,
                playback = ActivePlayback(
                    title = title,
                    subtitle = ep.name ?: "第${index + 1}集",
                    rawUrl = ep.url,
                    playableUrl = first.first,
                    isLive = false,
                    routeBadge = first.second,
                    candidates = candidates,
                    candidateIndex = 0,
                    isFullscreen = fullscreen || (it.playback?.isFullscreen == true),
                ),
            )
        }
        playbackEngine.load(
            playableUrl = first.first,
            isLive = false,
            startPositionMs = resolvedStart,
            forceReload = true,
        )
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
                positionMs = resolvedStart,
            )
        }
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
        saveWatchHistoryEntry(
            item = item,
            title = detail.videoInfo.title ?: item.name,
            cover = detail.videoInfo.cover ?: item.pic,
            episodeIndex = idx,
            episodeName = eps[idx].name ?: "第${idx + 1}集",
            positionMs = effectivePos,
        )
    }

    private fun saveWatchHistoryEntry(
        item: SearchResultItem,
        title: String,
        cover: String?,
        episodeIndex: Int,
        episodeName: String,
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
                positionMs = positionMs,
                updatedAt = System.currentTimeMillis(),
            )
            val normTitle = VodAggregator.normalizeTitle(entry.title)
            val updated = listOf(entry) + watchHistory.value.filterNot {
                (it.sourceKey == entry.sourceKey && it.vodId == entry.vodId) ||
                    VodAggregator.normalizeTitle(it.title) == normTitle
            }
            store.saveWatchHistory(updated)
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
        playbackEngine.load(playableUrl = nextUrl, isLive = pb.isLive, startPositionMs = keepPos, forceReload = true)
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
                toastMessage = "已手动切换为：$nextBadge",
            )
        }
        playbackEngine.load(playableUrl = nextUrl, isLive = pb.isLive, startPositionMs = keepPos, forceReload = true)
    }

    fun setPlayerFullscreen(fullscreen: Boolean) {
        _uiState.update { st ->
            st.copy(playback = st.playback?.copy(isFullscreen = fullscreen))
        }
    }

    fun stopPlayback() {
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

    /** 一键测活所有点播源并自动暂停（停用）失效源；再次点击可随时暂停测活 */
    fun toggleVodSourceHealthProbe(autoDisableFailed: Boolean = true) {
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

        val sources = allVodSources.value
        if (sources.isEmpty()) {
            showToast("暂无可测试的点播源")
            return
        }

        vodSourceProbeJob?.cancel()
        _uiState.update {
            it.copy(
                vodSourceHealth = emptyMap(),
                vodProbingSourceKeys = sources.map { s -> s.key }.toSet(),
                vodSourceProbing = true,
                vodSourceProbeProgress = "测活中 0/${sources.size}...",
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
                            vodSourceProbeProgress = "测活异常：${err.message}",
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
                            vodSourceProbeProgress = "测活中 $done/${sources.size} · $okCount 可用 · $failCount 失效",
                        )
                    }
                }

            val suffix = if (autoDisableFailed && failCount > 0) "（已自动停用 $failCount 个失效源）" else ""
            _uiState.update {
                it.copy(
                    vodSourceProbing = false,
                    vodProbingSourceKeys = emptySet(),
                    vodSourceProbeProgress = "测活完成：$okCount 可用 · $failCount 失效$suffix",
                )
            }
            showToast("点播源测活完成：$okCount 可用，$failCount 失效$suffix")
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
                    val summary = configSync.mergeBundle(bundle, _uiState.value.serverConfig, defaultOrigin = "custom")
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
