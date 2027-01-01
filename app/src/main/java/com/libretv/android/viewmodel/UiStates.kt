package com.libretv.android.viewmodel

import androidx.compose.runtime.Immutable
import com.libretv.android.data.model.BangumiCalendarDay
import com.libretv.android.data.model.LiveChannel
import com.libretv.android.data.model.LiveEpgResponse
import com.libretv.android.data.model.LiveProbeOutcome
import com.libretv.android.data.model.RecommendItem
import com.libretv.android.ui.MainDestination

/**
 * 顶层导航与外壳状态切片（隔离首页/点播/直播/Toast 的高频刷新，避免 MainRootScaffold 无效重组）。
 */
@Immutable
data class NavigationUiState(
    val currentTab: MainDestination = MainDestination.HOME,
    val hasTabBackStack: Boolean = false,
    val showCastDialog: Boolean = false,
    val darkTheme: Boolean = true,
    val forceTvMode: Boolean = false,
    val playback: ActivePlayback? = null,
    val hasSelectedVodItem: Boolean = false,
    val ambientCoverRaw: String? = null,
)

/**
 * 首页专属不可变状态切片（点播测速/IPTV 测活/Toast 均不会触发首页重组）。
 */
@Immutable
data class HomeUiState(
    val filterAdult: Boolean = true,
    val recommendSource: String = "hot-list",
    val doubanType: String = "movie",
    val doubanTag: String = "热门",
    val hotListId: String = "douban_movie_weekly",
    val hongguoRankId: String = "hot-drama",
    val hgRankId: String = "hot",
    val javRankingTabId: String = "all",
    val javBusTabId: String = "censored",
    val bangumiWeekday: Int = 1,
    val bangumiDays: List<BangumiCalendarDay> = emptyList(),
    val recommendItems: List<RecommendItem> = emptyList(),
    val recommendLoading: Boolean = false,
    val recommendLoadingMore: Boolean = false,
    val recommendCanLoadMore: Boolean = false,
    val recommendError: String? = null,
    val vodFavoritesChecking: Boolean = false,
    val vodFavoritesCheckProgress: String = "",
)

/**
 * IPTV 直播页专属不可变状态切片（首页切榜/点播搜索/Toast 均不会触发直播页重组）。
 */
@Immutable
data class IptvUiState(
    val selectedLiveSourceUrl: String = "",
    val selectedLiveSourceEpg: String = "",
    val channels: List<LiveChannel> = emptyList(),
    val channelGroups: List<String> = emptyList(),
    val selectedGroup: String = "__all__",
    val channelSearchQuery: String = "",
    val channelFilter: String = "all",
    val liveLoading: Boolean = false,
    val liveError: String? = null,
    val probeOutcomes: Map<String, LiveProbeOutcome> = emptyMap(),
    val isProbing: Boolean = false,
    val probeProgressText: String = "",
    val currentChannel: LiveChannel? = null,
    val currentEpg: LiveEpgResponse? = null,
    val playback: ActivePlayback? = null,
)
