package com.fongmi.android.tv.libre.viewmodel

import android.os.SystemClock
import com.fongmi.android.tv.libre.data.local.SettingsStore
import com.fongmi.android.tv.libre.data.model.LastLivePlayback
import com.fongmi.android.tv.libre.data.model.LiveChannel
import com.fongmi.android.tv.libre.data.model.LiveProbeOutcome
import com.fongmi.android.tv.libre.data.model.LiveSourceConfig
import com.fongmi.android.tv.libre.data.remote.LibreTvApiClient
import com.fongmi.android.tv.libre.player.PlaybackEngine
import com.fongmi.android.tv.libre.ui.MainDestination
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * IPTV 电视直播协调器（从 MainViewModel 拆出）：
 * 管理直播源拉取、频道过滤/收藏、EPG 节目单、并发测活与遥控器切台。
 */
internal class IptvCoordinator(
    private val scope: CoroutineScope,
    private val apiClient: LibreTvApiClient,
    private val store: SettingsStore,
    private val playbackEngine: PlaybackEngine,
    private val uiState: MutableStateFlow<MainUiState>,
    private val filteredChannels: StateFlow<List<LiveChannel>>,
    private val favoriteChannels: StateFlow<Set<String>>,
    private val lastLivePlayback: StateFlow<LastLivePlayback?>,
    private val setPlayerFullscreen: (Boolean) -> Unit,
    private val showToast: (String) -> Unit,
) {
    private var probeJob: Job? = null

    fun loadLiveSource(source: LiveSourceConfig, force: Boolean = false) {
        probeJob?.cancel()
        val st = uiState.value
        uiState.update {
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
        scope.launch {
            apiClient.loadLivePlaylist(
                url = source.url,
                config = st.serverConfig,
                serverVerified = false,
                force = force,
                localFileReader = { store.readLocalM3uFile(it) },
                cachedM3uReader = { store.readCachedLiveM3u(it) },
                cachedM3uWriter = { u, text -> store.writeCachedLiveM3u(u, text) },
            ).onSuccess { playlist ->
                val groups = playlist.groups.ifEmpty {
                    playlist.channels.mapNotNull { it.group }.distinct().sorted()
                }
                uiState.update {
                    it.copy(
                        liveLoading = false,
                        channels = playlist.channels,
                        channelGroups = groups,
                        liveError = if (playlist.channels.isEmpty()) "未解析到有效直播频道" else null,
                    )
                }
                val saved = lastLivePlayback.value
                if (
                    uiState.value.serverConfig.autoResumeLastLive &&
                    uiState.value.playback == null &&
                    uiState.value.currentTab == MainDestination.IPTV &&
                    saved != null &&
                    saved.channelUrl.isNotBlank()
                ) {
                    val matched = playlist.channels.find { it.url == saved.channelUrl }
                    if (matched != null) {
                        playLiveChannel(matched, fullscreen = false)
                    }
                }
            }.onFailure { err ->
                val msg = err.message ?: "加载直播源失败"
                uiState.update {
                    it.copy(liveLoading = false, liveError = msg)
                }
                if (uiState.value.channels.isNotEmpty()) {
                    showToast(msg)
                }
            }
        }
    }

    fun setChannelGroup(group: String) {
        uiState.update { it.copy(selectedGroup = group) }
    }

    fun setChannelSearchQuery(q: String) {
        uiState.update { it.copy(channelSearchQuery = q) }
    }

    fun setChannelFilter(filter: String) {
        uiState.update { it.copy(channelFilter = filter) }
    }

    fun toggleFavoriteChannel(url: String) {
        scope.launch {
            val next = favoriteChannels.value.toMutableSet()
            if (!next.add(url)) next.remove(url)
            store.saveFavoriteChannels(next)
        }
    }

    fun playLiveChannel(channel: LiveChannel, fullscreen: Boolean = false) {
        val st = uiState.value
        if (!fullscreen && st.currentChannel?.url == channel.url && st.playback?.isLive == true && !st.playback.isFullscreen) {
            setPlayerFullscreen(true)
            return
        }
        val candidates = apiClient.buildLivePlayCandidates(channel.url, st.serverConfig, false)
        val first = candidates.firstOrNull() ?: (channel.url to "直连")
        uiState.update {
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
        val srcUrl = uiState.value.selectedLiveSourceUrl
        if (srcUrl.isNotBlank() && channel.url.isNotBlank()) {
            scope.launch {
                store.saveLastLivePlayback(LastLivePlayback(sourceUrl = srcUrl, channelUrl = channel.url))
            }
        }
    }

    fun playLiveChannelByNumber(number: Int) {
        val list = filteredChannels.value
        val idx = number - 1
        if (idx in list.indices) {
            val target = list[idx]
            playLiveChannel(target, fullscreen = uiState.value.playback?.isFullscreen == true)
            showToast("已切至 $number · ${target.name}")
        } else {
            showToast("无第 $number 频道（共 ${list.size} 个）")
        }
    }

    fun switchChannelRelative(delta: Int) {
        val list = filteredChannels.value
        val cur = uiState.value.currentChannel ?: return
        val idx = list.indexOfFirst { it.url == cur.url }
        if (idx < 0 || list.isEmpty()) return
        val nextIdx = (idx + delta + list.size) % list.size
        playLiveChannel(list[nextIdx], fullscreen = uiState.value.playback?.isFullscreen == true)
    }

    private fun loadEpgForChannel(channel: LiveChannel) {
        val st = uiState.value
        val epgUrl = st.selectedLiveSourceEpg.ifBlank { st.serverConfig.customEpgUrl.trim() }
        if (epgUrl.isBlank()) return
        val primaryKey = channel.tvgId?.takeIf { it.isNotBlank() }
            ?: channel.rawName?.takeIf { it.isNotBlank() }
            ?: channel.name
        val aliases = listOfNotNull(channel.tvgId, channel.rawName, channel.name)
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != primaryKey }
            .distinct()
        scope.launch {
            apiClient.getLiveEpg(epgUrl, primaryKey, aliases, st.serverConfig, false)
                .onSuccess { epg ->
                    if (uiState.value.currentChannel?.url == channel.url) {
                        uiState.update { it.copy(currentEpg = epg) }
                    }
                }
        }
    }

    fun toggleLiveProbe() {
        if (uiState.value.isProbing) {
            probeJob?.cancel()
            uiState.update { it.copy(isProbing = false, probeProgressText = "测活已停止") }
            return
        }
        val list = filteredChannels.value
        if (list.isEmpty()) {
            showToast("当前列表为空，无法测活")
            return
        }
        val st = uiState.value
        val urls = list.map { it.url }.distinct()
        uiState.update { it.copy(isProbing = true, probeProgressText = "测活中 0/${urls.size}") }

        probeJob = scope.launch {
            var count = 0
            val pendingBatch = LinkedHashMap<String, LiveProbeOutcome>()
            var lastFlushMs = 0L

            fun flushBatch(force: Boolean) {
                val now = SystemClock.elapsedRealtime()
                if (pendingBatch.isNotEmpty() && (force || now - lastFlushMs >= 260L)) {
                    val snapshot = pendingBatch.toMap()
                    pendingBatch.clear()
                    lastFlushMs = now
                    uiState.update { cur ->
                        cur.copy(
                            probeOutcomes = cur.probeOutcomes + snapshot,
                            probeProgressText = "测活中 $count/${urls.size}",
                        )
                    }
                }
            }

            try {
                apiClient.probeLiveUrls(urls, st.serverConfig, false)
                    .catch { err ->
                        flushBatch(force = true)
                        uiState.update { it.copy(isProbing = false, probeProgressText = "测活失败：${err.message}") }
                    }
                    .collect { outcome ->
                        count++
                        pendingBatch[outcome.url] = outcome
                        flushBatch(force = count == urls.size)
                    }
            } finally {
                flushBatch(force = true)
            }
            val okTotal = uiState.value.probeOutcomes.values.count { it.ok }
            uiState.update {
                it.copy(isProbing = false, probeProgressText = "测活完成：$okTotal/${urls.size} 可用")
            }
        }
    }
}
