package com.libretv.android.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.libretv.android.LibreTvApp
import com.libretv.android.data.local.SettingsStore
import com.libretv.android.data.model.BangumiCalendarDay
import com.libretv.android.data.model.LiveChannel
import com.libretv.android.data.model.LiveEpgResponse
import com.libretv.android.data.model.LiveProbeOutcome
import com.libretv.android.data.model.LiveSourceConfig
import com.libretv.android.data.model.RecommendItem
import com.libretv.android.data.model.SearchResultItem
import com.libretv.android.data.model.ServerConnectionConfig
import com.libretv.android.data.model.SourceConfig
import com.libretv.android.data.model.SubscriptionRef
import com.libretv.android.data.model.VideoDetail
import com.libretv.android.data.model.WatchHistoryItem
import com.libretv.android.ui.MainDestination
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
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
    // Server status
    val serverConfig: ServerConnectionConfig = ServerConnectionConfig(),
    val serverVerified: Boolean = false,
    val serverTokenAuthEnabled: Boolean = false,
    val serverVersion: String = "",
    val serverDiagMessage: String = "未连接 LibreTV 服务端（可直接本地添加 IPTV / 点播源独立使用）",
    val serverBusy: Boolean = false,
    val serverDefaultVodSources: List<SourceConfig> = emptyList(),
    val serverDefaultLiveSources: List<LiveSourceConfig> = emptyList(),
    val serverDefaultSubscriptions: List<SubscriptionRef> = emptyList(),

    // Home Recommendations
    val recommendSource: String = "hot-list", // "hot-list" | "douban" | "bangumi"
    val doubanType: String = "movie", // "movie" | "tv"
    val doubanTag: String = "热门",
    val hotListId: String = "douban_movie_weekly",
    val bangumiWeekday: Int = 1,
    val bangumiDays: List<BangumiCalendarDay> = emptyList(),
    val recommendItems: List<RecommendItem> = emptyList(),
    val recommendLoading: Boolean = false,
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
    val vodSearchStatus: String = "输入片名跨源聚合搜索，或在「推荐」点击海报直达",
    val vodResults: List<SearchResultItem> = emptyList(),
    val selectedVodItem: SearchResultItem? = null,
    val vodDetailLoading: Boolean = false,
    val vodDetailError: String? = null,
    val currentVodDetail: VideoDetail? = null,
    val currentEpisodeIndex: Int = -1,

    // Active Player
    val playback: ActivePlayback? = null,
    val toastMessage: String? = null,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as LibreTvApp
    val apiClient = app.apiClient
    private val store = app.settingsStore

    private val _uiState = MutableStateFlow(MainUiState(bangumiWeekday = todayWeekday()))
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    val customVodSources: StateFlow<List<SourceConfig>> = store.customVodSourcesFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val disabledVodKeys: StateFlow<Set<String>> = store.disabledVodKeysFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    val customLiveSources: StateFlow<List<LiveSourceConfig>> = store.customLiveSourcesFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val favoriteChannels: StateFlow<Set<String>> = store.favoriteChannelsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    val watchHistory: StateFlow<List<WatchHistoryItem>> = store.watchHistoryFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val allVodSources: StateFlow<List<SourceConfig>> = combine(
        _uiState,
        customVodSources,
    ) { state, custom ->
        val seen = LinkedHashSet<String>()
        buildList {
            state.serverDefaultVodSources.forEach { s ->
                val norm = s.url.trimEnd('/')
                if (norm.isNotEmpty() && seen.add(norm)) add(s.copy(origin = "server"))
            }
            custom.forEach { s ->
                val norm = s.url.trimEnd('/')
                if (norm.isNotEmpty() && seen.add(norm)) add(s)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val allLiveSources: StateFlow<List<LiveSourceConfig>> = combine(
        _uiState,
        customLiveSources,
    ) { state, custom ->
        val seen = LinkedHashSet<String>()
        buildList {
            state.serverDefaultLiveSources.forEach { s ->
                val norm = s.url.trim()
                if (norm.isNotEmpty() && seen.add(norm)) add(s.copy(origin = "server"))
            }
            custom.forEach { s ->
                val norm = s.url.trim()
                if (norm.isNotEmpty() && seen.add(norm)) add(s)
            }
            SettingsStore.BUILTIN_DEFAULT_LIVE_SOURCES.forEach { s ->
                val norm = s.url.trim()
                if (norm.isNotEmpty() && seen.add(norm)) add(s)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, SettingsStore.BUILTIN_DEFAULT_LIVE_SOURCES)

    private var probeJob: Job? = null
    private var vodSearchJob: Job? = null
    private var initialLoaded = false

    init {
        viewModelScope.launch {
            store.serverConfigFlow.collect { cfg ->
                _uiState.update {
                    it.copy(
                        serverConfig = cfg,
                        recommendSource = if (!initialLoaded) cfg.recommendSource else it.recommendSource,
                    )
                }
                if (!initialLoaded) {
                    initialLoaded = true
                    if (cfg.baseUrl.isNotBlank()) {
                        checkServerStatus(silent = true)
                    }
                    loadRecommendations()
                }
            }
        }
    }

    private fun todayWeekday(): Int {
        val dow = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
        return if (dow == Calendar.SUNDAY) 7 else dow - 1
    }

    fun selectTab(tab: MainDestination) {
        _uiState.update { it.copy(currentTab = tab) }
        if (tab == MainDestination.IPTV && _uiState.value.channels.isEmpty() && !_uiState.value.liveLoading) {
            val first = allLiveSources.value.firstOrNull()
            if (first != null) {
                loadLiveSource(first)
            }
        }
    }

    fun clearToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    fun showToast(msg: String) {
        _uiState.update { it.copy(toastMessage = msg) }
    }

    fun resolveImageCandidates(pic: String?): List<String> {
        val st = _uiState.value
        return apiClient.buildImageCandidates(pic, st.serverConfig, st.serverVerified)
    }

    fun resolveImageUrl(pic: String?): String {
        return resolveImageCandidates(pic).firstOrNull().orEmpty()
    }

    // ==================== Server Connection ====================

    fun updateServerPreferences(transform: (ServerConnectionConfig) -> ServerConnectionConfig) {
        val next = transform(_uiState.value.serverConfig)
        _uiState.update { it.copy(serverConfig = next) }
        viewModelScope.launch { store.saveServerConfig(next) }
    }

    fun checkServerStatus(baseUrlOverride: String? = null, silent: Boolean = false) {
        val base = (baseUrlOverride ?: _uiState.value.serverConfig.baseUrl).trim().trimEnd('/')
        if (base.isBlank()) {
            _uiState.update {
                it.copy(
                    serverVerified = false,
                    serverDiagMessage = "请先填写 LibreTV 服务端地址",
                )
            }
            return
        }
        val nextCfg = _uiState.value.serverConfig.copy(baseUrl = base)
        viewModelScope.launch {
            store.saveServerConfig(nextCfg)
            _uiState.update { it.copy(serverConfig = nextCfg, serverBusy = !silent) }
            val result = apiClient.getStatus(nextCfg)
            result.onSuccess { status ->
                val diag = when {
                    !status.passwordRequired -> "服务端已连通，但未设置 PASSWORD 环境变量"
                    !status.tokenAuthEnabled -> "已连通 LibreTV v${status.version}，但未开启跨端 Token 鉴权（请在 LibreTV 网页设置中开启 CORS / Token）"
                    status.verified -> "已连接 LibreTV v${status.version}（同步 ${status.defaultLiveSources.size} 个直播源，${status.defaultSources.size} 个点播源）"
                    else -> "已连通 LibreTV v${status.version}，请输入密码点击登录"
                }
                _uiState.update {
                    it.copy(
                        serverBusy = false,
                        serverVerified = status.verified,
                        serverTokenAuthEnabled = status.tokenAuthEnabled,
                        serverVersion = status.version,
                        serverDefaultVodSources = status.defaultSources.mapIndexed { idx, s ->
                            s.copy(key = s.key.ifBlank { "srv_vod_$idx" }, origin = "server")
                        },
                        serverDefaultLiveSources = status.defaultLiveSources.mapIndexed { idx, s ->
                            s.copy(key = s.key.ifBlank { "srv_live_$idx" }, origin = "server")
                        },
                        serverDefaultSubscriptions = status.defaultSubscriptions,
                        serverDiagMessage = diag,
                    )
                }
                if (status.verified && !silent) {
                    loadRecommendations()
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        serverBusy = false,
                        serverVerified = false,
                        serverDiagMessage = "连接失败：${err.message ?: "请检查地址与网络"}",
                    )
                }
            }
        }
    }

    fun loginServer(baseUrl: String, password: String) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (cleanBase.isBlank() || password.isBlank()) {
            _uiState.update { it.copy(serverDiagMessage = "请填写服务端地址和访问密码") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(serverBusy = true, serverDiagMessage = "正在登录 LibreTV...") }
            val loginRes = apiClient.login(cleanBase, password)
            loginRes.onSuccess { resp ->
                if (!resp.success || resp.token.isNullOrBlank()) {
                    _uiState.update {
                        it.copy(
                            serverBusy = false,
                            serverDiagMessage = resp.error ?: "服务端未返回 Token，请先在 LibreTV 网页端「设置 → 偏好设置 → 服务端与跨端」开启跨端鉴权",
                        )
                    }
                    return@onSuccess
                }
                val updated = _uiState.value.serverConfig.copy(
                    baseUrl = cleanBase,
                    token = resp.token,
                    expiresAt = resp.expiresAt ?: 0L,
                )
                store.saveServerConfig(updated)
                _uiState.update { it.copy(serverConfig = updated) }
                checkServerStatus(baseUrlOverride = cleanBase, silent = false)
                showToast("LibreTV 登录并同步成功")
            }.onFailure { err ->
                _uiState.update {
                    it.copy(serverBusy = false, serverDiagMessage = "登录失败：${err.message}")
                }
            }
        }
    }

    fun logoutServer() {
        viewModelScope.launch {
            val cleared = _uiState.value.serverConfig.copy(token = "", expiresAt = 0L)
            store.saveServerConfig(cleared)
            _uiState.update {
                it.copy(
                    serverConfig = cleared,
                    serverVerified = false,
                    serverVersion = "",
                    serverDefaultVodSources = emptyList(),
                    serverDefaultLiveSources = emptyList(),
                    serverDefaultSubscriptions = emptyList(),
                    serverDiagMessage = "已断开服务端登录，当前为客户端独立模式",
                )
            }
            showToast("已断开服务端连接")
        }
    }

    // ==================== Home Recommendations ====================

    fun setRecommendSource(source: String) {
        _uiState.update { it.copy(recommendSource = source) }
        updateServerPreferences { it.copy(recommendSource = source) }
        loadRecommendations()
    }

    fun setDoubanFilter(type: String = _uiState.value.doubanType, tag: String = _uiState.value.doubanTag) {
        _uiState.update { it.copy(doubanType = type, doubanTag = tag) }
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
        val st = _uiState.value
        viewModelScope.launch {
            _uiState.update { it.copy(recommendLoading = true, recommendError = null) }
            when (st.recommendSource) {
                "douban" -> {
                    apiClient.getDoubanRecommend(st.serverConfig, st.serverVerified, st.doubanType, st.doubanTag)
                        .onSuccess { items ->
                            _uiState.update { it.copy(recommendLoading = false, recommendItems = items) }
                        }
                        .onFailure { err ->
                            _uiState.update { it.copy(recommendLoading = false, recommendError = err.message) }
                        }
                }
                "bangumi" -> {
                    apiClient.getBangumiCalendar(st.serverConfig, st.serverVerified)
                        .onSuccess { days ->
                            val targetDay = st.bangumiWeekday
                            val items = days.find { it.weekday == targetDay }?.items
                                ?: days.firstOrNull()?.items.orEmpty()
                            _uiState.update {
                                it.copy(
                                    recommendLoading = false,
                                    bangumiDays = days,
                                    recommendItems = items,
                                )
                            }
                        }
                        .onFailure { err ->
                            _uiState.update { it.copy(recommendLoading = false, recommendError = err.message) }
                        }
                }
                else -> {
                    apiClient.getHotList(st.serverConfig, st.serverVerified, st.hotListId)
                        .onSuccess { items ->
                            _uiState.update { it.copy(recommendLoading = false, recommendItems = items) }
                        }
                        .onFailure { err ->
                            _uiState.update { it.copy(recommendLoading = false, recommendError = err.message) }
                        }
                }
            }
        }
    }

    fun searchFromRecommendation(title: String) {
        _uiState.update {
            it.copy(
                currentTab = MainDestination.VOD,
                vodSearchQuery = title,
                selectedVodItem = null,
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
            apiClient.loadLivePlaylist(source.url, st.serverConfig, st.serverVerified, force)
                .onSuccess { playlist ->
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
                }
                .onFailure { err ->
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

    fun getFilteredChannels(): List<LiveChannel> {
        val st = _uiState.value
        val favs = favoriteChannels.value
        return st.channels.filter { ch ->
            val groupMatch = st.selectedGroup == "__all__" || (ch.group ?: "未分组") == st.selectedGroup
            val queryMatch = st.channelSearchQuery.isBlank() ||
                ch.name.contains(st.channelSearchQuery, ignoreCase = true) ||
                (ch.group ?: "").contains(st.channelSearchQuery, ignoreCase = true)
            val filterMatch = when (st.channelFilter) {
                "available" -> st.probeOutcomes[ch.url]?.ok == true
                "favorites" -> favs.contains(ch.url)
                else -> true
            }
            groupMatch && queryMatch && filterMatch
        }
    }

    fun playLiveChannel(channel: LiveChannel, fullscreen: Boolean = false) {
        val st = _uiState.value
        // 直播默认直连，报错自动回退代理，且支持播放器顶栏一键手动切换线路
        val candidates = apiClient.buildLivePlayCandidates(channel.url, st.serverConfig, st.serverVerified)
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
        loadEpgForChannel(channel)
    }

    fun switchChannelRelative(delta: Int) {
        val list = getFilteredChannels()
        val cur = _uiState.value.currentChannel ?: return
        val idx = list.indexOfFirst { it.url == cur.url }
        if (idx < 0 || list.isEmpty()) return
        val nextIdx = (idx + delta + list.size) % list.size
        playLiveChannel(list[nextIdx], fullscreen = _uiState.value.playback?.isFullscreen == true)
    }

    private fun loadEpgForChannel(channel: LiveChannel) {
        val st = _uiState.value
        val epgUrl = st.selectedLiveSourceEpg.ifBlank { st.serverConfig.customEpgUrl.trim() }
        val key = channel.tvgId?.takeIf { it.isNotBlank() } ?: channel.rawName?.takeIf { it.isNotBlank() } ?: channel.name
        if (epgUrl.isBlank()) return
        viewModelScope.launch {
            apiClient.getLiveEpg(epgUrl, key, st.serverConfig, st.serverVerified)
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
        val list = getFilteredChannels()
        if (list.isEmpty()) {
            showToast("当前列表为空，无法测活")
            return
        }
        val st = _uiState.value
        val urls = list.map { it.url }.distinct()
        _uiState.update { it.copy(isProbing = true, probeProgressText = "测活中 0/${urls.size}") }

        probeJob = viewModelScope.launch {
            var count = 0
            apiClient.probeLiveUrls(urls, st.serverConfig, st.serverVerified)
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

    // ==================== VOD Search & Play ====================

    fun setVodSearchQuery(q: String) {
        _uiState.update { it.copy(vodSearchQuery = q) }
    }

    fun searchVod(keywordOverride: String? = null) {
        val kw = (keywordOverride ?: _uiState.value.vodSearchQuery).trim()
        if (kw.isBlank()) {
            showToast("请输入影片关键词")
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

        vodSearchJob?.cancel()
        val st = _uiState.value
        _uiState.update {
            it.copy(
                vodSearchQuery = kw,
                vodSearching = true,
                vodResults = emptyList(),
                selectedVodItem = null,
                currentVodDetail = null,
                vodSearchStatus = "正在并行搜索 ${enabledSources.size} 个点播源...",
            )
        }

        vodSearchJob = viewModelScope.launch {
            val seen = LinkedHashSet<String>()
            val acc = mutableListOf<SearchResultItem>()
            var responded = 0

            apiClient.searchVodStream(kw, enabledSources, st.serverConfig, st.serverVerified)
                .catch { err ->
                    _uiState.update {
                        it.copy(vodSearching = false, vodSearchStatus = "搜索失败：${err.message}")
                    }
                }
                .collect { chunk ->
                    when (chunk.type) {
                        "source" -> {
                            responded++
                            chunk.list.forEach { item ->
                                if (seen.add("${item.sourceKey}_${item.vodId}")) acc.add(item)
                            }
                            _uiState.update {
                                it.copy(
                                    vodResults = acc.toList(),
                                    vodSearchStatus = "已找到 ${acc.size} 条 · 源进度 $responded/${enabledSources.size}",
                                )
                            }
                        }
                        "done" -> {
                            val finalList = chunk.list.ifEmpty { acc.toList() }
                            _uiState.update {
                                it.copy(
                                    vodSearching = false,
                                    vodResults = finalList,
                                    vodSearchStatus = "共找到 ${finalList.size} 条结果",
                                )
                            }
                        }
                    }
                }
            _uiState.update { it.copy(vodSearching = false) }
        }
    }

    fun openVodDetail(item: SearchResultItem, resumeEpisode: Int = -1) {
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
        _uiState.update {
            it.copy(
                selectedVodItem = item,
                vodDetailLoading = true,
                vodDetailError = null,
                currentVodDetail = null,
                currentEpisodeIndex = -1,
            )
        }
        viewModelScope.launch {
            apiClient.getVodDetail(item.vodId, source, st.serverConfig, st.serverVerified)
                .onSuccess { detail ->
                    _uiState.update {
                        it.copy(vodDetailLoading = false, currentVodDetail = detail)
                    }
                    val eps = detail.normalizedEpisodes()
                    if (eps.isNotEmpty()) {
                        val target = if (resumeEpisode in eps.indices) resumeEpisode else 0
                        playVodEpisode(target)
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(vodDetailLoading = false, vodDetailError = err.message ?: "加载详情失败")
                    }
                }
        }
    }

    fun closeVodDetail() {
        _uiState.update {
            it.copy(selectedVodItem = null, currentVodDetail = null, vodDetailError = null)
        }
    }

    fun playVodEpisode(index: Int, fullscreen: Boolean = false) {
        val st = _uiState.value
        val detail = st.currentVodDetail ?: return
        val eps = detail.normalizedEpisodes()
        if (index !in eps.indices) return
        val ep = eps[index]
        val title = detail.videoInfo.title ?: st.selectedVodItem?.name ?: "影视点播"
        val candidates = apiClient.buildVodPlayCandidates(ep.url, st.serverConfig, st.serverVerified)
        val first = candidates.firstOrNull() ?: (ep.url to "直连")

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

        // 记录观看历史
        val item = st.selectedVodItem
        if (item != null) {
            viewModelScope.launch {
                val entry = WatchHistoryItem(
                    sourceKey = item.sourceKey,
                    sourceName = item.sourceName,
                    sourceUrl = item.sourceUrl ?: allVodSources.value.find { it.key == item.sourceKey }?.url,
                    vodId = item.vodId,
                    title = title,
                    cover = detail.videoInfo.cover ?: item.pic,
                    episodeIndex = index,
                    episodeName = ep.name ?: "第${index + 1}集",
                )
                val updated = listOf(entry) + watchHistory.value.filterNot {
                    it.sourceKey == entry.sourceKey && it.vodId == entry.vodId
                }
                store.saveWatchHistory(updated)
            }
        }
    }

    fun playNextEpisodeIfAvailable(): Boolean {
        val detail = _uiState.value.currentVodDetail ?: return false
        val next = _uiState.value.currentEpisodeIndex + 1
        if (next < detail.normalizedEpisodes().size) {
            playVodEpisode(next, fullscreen = _uiState.value.playback?.isFullscreen == true)
            return true
        }
        return false
    }

    fun tryFallbackPlaybackRoute(): Boolean {
        val pb = _uiState.value.playback ?: return false
        val nextIdx = pb.candidateIndex + 1
        if (nextIdx >= pb.candidates.size) return false
        val (nextUrl, nextBadge) = pb.candidates[nextIdx]
        _uiState.update { st ->
            st.copy(
                playback = pb.copy(
                    playableUrl = nextUrl,
                    routeBadge = nextBadge,
                    candidateIndex = nextIdx,
                ),
                toastMessage = "当前线路异常，已自动回退：$nextBadge",
            )
        }
        return true
    }

    /** 手动循环切换播放线路（直连 ⇄ 回退代理 ⇄ 服务端代理） */
    fun cyclePlaybackRoute() {
        val pb = _uiState.value.playback ?: return
        if (pb.candidates.size <= 1) {
            showToast("暂无其他可用代理线路（可在设置中连接服务端或配置回退代理）")
            return
        }
        val nextIdx = (pb.candidateIndex + 1) % pb.candidates.size
        val (nextUrl, nextBadge) = pb.candidates[nextIdx]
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
    }

    fun setPlayerFullscreen(fullscreen: Boolean) {
        _uiState.update { st ->
            st.copy(playback = st.playback?.copy(isFullscreen = fullscreen))
        }
    }

    fun stopPlayback() {
        _uiState.update { it.copy(playback = null) }
    }

    // ==================== Local Source & Subscription Management ====================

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

    fun removeLocalLiveSource(url: String) {
        viewModelScope.launch {
            store.saveCustomLiveSources(customLiveSources.value.filterNot { it.url == url })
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
            showToast("已添加本地点播源：$n")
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
        }
    }

    fun toggleVodSourceEnabled(key: String) {
        viewModelScope.launch {
            val next = disabledVodKeys.value.toMutableSet()
            if (!next.add(key)) next.remove(key)
            store.saveDisabledVodKeys(next)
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
            apiClient.importSubscription(u, st.serverConfig, st.serverVerified)
                .onSuccess { payload ->
                    val existingVod = customVodSources.value.toMutableList()
                    val vodUrls = existingVod.map { it.url.trimEnd('/') }.toMutableSet()
                    var addedVod = 0
                    payload.sources.forEachIndexed { idx, s ->
                        val norm = s.url.trimEnd('/')
                        if (norm.isNotEmpty() && vodUrls.add(norm)) {
                            existingVod.add(
                                s.copy(
                                    key = s.key.ifBlank { "sub_vod_${System.currentTimeMillis()}_$idx" },
                                    origin = "subscription",
                                )
                            )
                            addedVod++
                        }
                    }
                    store.saveCustomVodSources(existingVod)

                    val existingLive = customLiveSources.value.toMutableList()
                    val liveUrls = existingLive.map { it.url.trim() }.toMutableSet()
                    var addedLive = 0
                    payload.liveSources.forEachIndexed { idx, s ->
                        val norm = s.url.trim()
                        if (norm.isNotEmpty() && liveUrls.add(norm)) {
                            existingLive.add(
                                s.copy(
                                    key = s.key.ifBlank { "sub_live_${System.currentTimeMillis()}_$idx" },
                                    origin = "subscription",
                                )
                            )
                            addedLive++
                        }
                    }
                    store.saveCustomLiveSources(existingLive)
                    showToast("订阅导入成功：新增 $addedVod 个点播源，$addedLive 个直播源")
                }
                .onFailure { err ->
                    showToast("导入失败：${err.message}")
                }
        }
    }

    fun importConfigJsonText(rawJson: String, fileName: String? = null) {
        val trimmed = rawJson.trim()
        if (trimmed.isBlank()) {
            showToast("文件内容为空")
            return
        }
        // 自动识别本地 M3U/M3U8 直播文件：直接加载频道并跳转到直播页
        if (trimmed.startsWith("#EXTM3U", ignoreCase = true) || trimmed.contains("#EXTINF:", ignoreCase = true)) {
            val playlist = com.libretv.android.data.remote.M3uAndCmsParser.parseM3u(trimmed, null)
            if (playlist.channels.isEmpty()) {
                showToast("M3U 文件中未解析到有效频道")
                return
            }
            val groups = playlist.groups.ifEmpty {
                playlist.channels.mapNotNull { it.group }.distinct().sorted()
            }
            _uiState.update {
                it.copy(
                    currentTab = MainDestination.IPTV,
                    selectedLiveSourceUrl = "local://${fileName ?: "local.m3u"}",
                    channels = playlist.channels,
                    channelGroups = groups,
                    selectedGroup = "__all__",
                    liveLoading = false,
                    liveError = null,
                    probeOutcomes = emptyMap(),
                )
            }
            showToast("已导入本地 M3U：${playlist.channels.size} 个频道")
            return
        }
        viewModelScope.launch {
            runCatching {
                com.libretv.android.data.remote.M3uAndCmsParser.parseSubscriptionJson(trimmed)
            }.onSuccess { payload ->
                mergeImportedPayload(payload)
            }.onFailure { err ->
                showToast("配置解析失败：${err.message}")
            }
        }
    }

    private val prettyJson = kotlinx.serialization.json.Json {
        prettyPrint = true
        encodeDefaults = true
    }

    /**
     * 导出与 LibreTV 服务端/网页端完全一致的 LibreTV-Settings (cfgVer: 2.0.0) JSON 格式，
     * 可直接导入 LibreTV 网页版「设置 → 数据 → 导入配置」，也可在多台手机/TV 间互通。
     */
    fun exportConfigJsonText(): String {
        val st = _uiState.value
        val disabled = disabledVodKeys.value
        val vodSources = allVodSources.value
        val liveSources = allLiveSources.value.filter { it.origin != "default" }
        val favs = favoriteChannels.value
        val history = watchHistory.value

        val customApisArr = kotlinx.serialization.json.buildJsonArray {
            vodSources.forEach { s ->
                add(kotlinx.serialization.json.buildJsonObject {
                    put("key", kotlinx.serialization.json.JsonPrimitive(s.key))
                    put("name", kotlinx.serialization.json.JsonPrimitive(s.name))
                    put("url", kotlinx.serialization.json.JsonPrimitive(s.url))
                    if (!s.detail.isNullOrBlank()) put("detail", kotlinx.serialization.json.JsonPrimitive(s.detail))
                    if (s.isAdult) put("isAdult", kotlinx.serialization.json.JsonPrimitive(true))
                })
            }
        }
        val selectedKeysArr = kotlinx.serialization.json.buildJsonArray {
            vodSources.filterNot { disabled.contains(it.key) }.forEach { s ->
                add(kotlinx.serialization.json.JsonPrimitive(s.key))
            }
        }
        val liveSubsArr = kotlinx.serialization.json.buildJsonArray {
            liveSources.forEach { s ->
                add(kotlinx.serialization.json.buildJsonObject {
                    put("url", kotlinx.serialization.json.JsonPrimitive(s.url))
                    put("name", kotlinx.serialization.json.JsonPrimitive(s.name))
                    if (!s.epg.isNullOrBlank()) put("epg", kotlinx.serialization.json.JsonPrimitive(s.epg))
                    put("fromSubscriptions", kotlinx.serialization.json.buildJsonArray {})
                })
            }
        }
        val liveSelectedArr = kotlinx.serialization.json.buildJsonArray {
            liveSources.forEach { s -> add(kotlinx.serialization.json.JsonPrimitive(s.url)) }
        }
        val liveFavsArr = kotlinx.serialization.json.buildJsonArray {
            favs.forEach { u -> add(kotlinx.serialization.json.JsonPrimitive(u)) }
        }

        val zustandSnapshot = kotlinx.serialization.json.buildJsonObject {
            put("state", kotlinx.serialization.json.buildJsonObject {
                put("customAPIs", customApisArr)
                put("selectedKeys", selectedKeysArr)
                put("liveSubscriptions", liveSubsArr)
                put("liveSelectedUrls", liveSelectedArr)
                put("liveFavorites", liveFavsArr)
                put("yellowFilter", kotlinx.serialization.json.JsonPrimitive(st.serverConfig.filterAdult))
                put("recommendSource", kotlinx.serialization.json.JsonPrimitive(st.recommendSource))
            })
            put("version", kotlinx.serialization.json.JsonPrimitive(9))
        }

        val historyArr = kotlinx.serialization.json.buildJsonArray {
            history.forEach { h ->
                add(kotlinx.serialization.json.buildJsonObject {
                    put("id", kotlinx.serialization.json.JsonPrimitive("${h.sourceKey}_${h.vodId}"))
                    put("sourceKey", kotlinx.serialization.json.JsonPrimitive(h.sourceKey))
                    put("sourceCode", kotlinx.serialization.json.JsonPrimitive(h.sourceKey))
                    put("sourceName", kotlinx.serialization.json.JsonPrimitive(h.sourceName))
                    if (!h.sourceUrl.isNullOrBlank()) put("sourceUrl", kotlinx.serialization.json.JsonPrimitive(h.sourceUrl))
                    put("vodId", kotlinx.serialization.json.JsonPrimitive(h.vodId))
                    put("vod_id", kotlinx.serialization.json.JsonPrimitive(h.vodId))
                    put("title", kotlinx.serialization.json.JsonPrimitive(h.title))
                    if (!h.cover.isNullOrBlank()) put("pic", kotlinx.serialization.json.JsonPrimitive(h.cover))
                    put("episodeIndex", kotlinx.serialization.json.JsonPrimitive(h.episodeIndex))
                    put("playbackPosition", kotlinx.serialization.json.JsonPrimitive(h.positionMs / 1000))
                    put("timestamp", kotlinx.serialization.json.JsonPrimitive(h.updatedAt))
                })
            }
        }

        val root = kotlinx.serialization.json.buildJsonObject {
            put("name", kotlinx.serialization.json.JsonPrimitive("LibreTV-Settings"))
            put("time", kotlinx.serialization.json.JsonPrimitive(System.currentTimeMillis().toString()))
            put("cfgVer", kotlinx.serialization.json.JsonPrimitive("2.0.0"))
            put("data", kotlinx.serialization.json.buildJsonObject {
                put("libretv-settings", kotlinx.serialization.json.JsonPrimitive(zustandSnapshot.toString()))
                put("viewingHistory", kotlinx.serialization.json.JsonPrimitive(historyArr.toString()))
            })
        }
        return prettyJson.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), root)
    }

    private suspend fun mergeImportedPayload(payload: com.libretv.android.data.model.SourceListPayload) {
        val existingVod = customVodSources.value.toMutableList()
        val vodUrls = existingVod.map { it.url.trimEnd('/') }.toMutableSet()
        var addedVod = 0
        payload.sources.forEachIndexed { idx, s ->
            val norm = s.url.trimEnd('/')
            if (norm.isNotEmpty() && vodUrls.add(norm)) {
                existingVod.add(
                    s.copy(
                        key = s.key.ifBlank { "sub_vod_${System.currentTimeMillis()}_$idx" },
                        origin = if (s.origin == "custom") "custom" else "subscription",
                    )
                )
                addedVod++
            }
        }
        store.saveCustomVodSources(existingVod)

        val existingLive = customLiveSources.value.toMutableList()
        val liveUrls = existingLive.map { it.url.trim() }.toMutableSet()
        var addedLive = 0
        payload.liveSources.forEachIndexed { idx, s ->
            val norm = s.url.trim()
            if (norm.isNotEmpty() && liveUrls.add(norm)) {
                existingLive.add(
                    s.copy(
                        key = s.key.ifBlank { "sub_live_${System.currentTimeMillis()}_$idx" },
                        origin = if (s.origin == "custom") "custom" else "subscription",
                    )
                )
                addedLive++
            }
        }
        store.saveCustomLiveSources(existingLive)
        showToast("导入成功：新增 $addedVod 个点播源，$addedLive 个直播源")
    }

    fun clearWatchHistory() {
        viewModelScope.launch {
            store.saveWatchHistory(emptyList())
            showToast("已清空观看历史")
        }
    }
}
