package com.fongmi.android.tv.libre.viewmodel

import androidx.compose.runtime.Immutable
import com.fongmi.android.tv.libre.data.model.AdultRecommendPolicy
import com.fongmi.android.tv.libre.data.model.BangumiCalendarDay
import com.fongmi.android.tv.libre.data.model.LiveChannel
import com.fongmi.android.tv.libre.data.model.LiveEpgResponse
import com.fongmi.android.tv.libre.data.model.LiveProbeOutcome
import com.fongmi.android.tv.libre.data.model.RecommendItem
import com.fongmi.android.tv.libre.data.model.SearchResultItem
import com.fongmi.android.tv.libre.data.model.ServerConnectionConfig
import com.fongmi.android.tv.libre.data.model.VideoDetail
import com.fongmi.android.tv.libre.data.model.VodSourceHealthOutcome
import com.fongmi.android.tv.libre.data.model.VodSourceSpeedOutcome
import com.fongmi.android.tv.libre.ui.MainDestination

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
    val hasAdultVodSource: Boolean = false,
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
) {
    val showAdultRecommendSources: Boolean
        get() = AdultRecommendPolicy.canShowAdultBoards(
            filterAdult = filterAdult,
            hasAdultVodSource = hasAdultVodSource,
        )
}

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

/**
 * 设置页专属不可变状态切片（屏蔽首页/点播/直播播放状态变更导致的设置列表整体重组）。
 */
@Immutable
data class SettingsUiState(
    val settingsSectionKey: String = "VOD",
    val serverConfig: ServerConnectionConfig = ServerConnectionConfig(),
    val vodSourceHealth: Map<String, VodSourceHealthOutcome> = emptyMap(),
    val vodProbingSourceKeys: Set<String> = emptySet(),
    val vodSourceProbing: Boolean = false,
    val vodSourceProbeProgress: String = "",
    val refreshingSubscriptionIds: Set<String> = emptySet(),
    val refreshingAllSubscriptions: Boolean = false,
)

/**
 * 点播搜索与详情页专属不可变状态切片（屏蔽设置测活/IPTV/Toast 等无关状态变化引发的重组）。
 */
@Immutable
data class VodUiState(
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
    val vodDetailLoading: Boolean = false,
    val vodDetailError: String? = null,
    val currentVodDetail: VideoDetail? = null,
    val currentEpisodeIndex: Int = -1,
    val episodeDescending: Boolean = false,
    val playOrderReverse: Boolean = false,
    val recommendItems: List<RecommendItem> = emptyList(),
    val playback: ActivePlayback? = null,
    val danmakuEnabled: Boolean = true,
    val danmakuLoading: Boolean = false,
    val danmakuSourceLabel: String? = null,
)
