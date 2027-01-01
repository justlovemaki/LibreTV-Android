import Foundation

// MARK: - App Preferences & Server Connection

struct AppConfig: Codable, Equatable, Sendable {
    var baseUrl: String = ""
    var token: String = ""
    var fallbackProxyUrl: String = ""
    var filterAdult: Bool = true
    var customEpgUrl: String = ""
    var darkTheme: Bool = true
    var recommendSource: String = "hot-list" // "hot-list" | "douban" | "bangumi" | "hongguo" | "hg-rank" | "javranking" | "javbus"
    var episodeDescending: Bool = false
    var playOrderReverse: Bool = false
    var enableMultiThreadBuffer: Bool = true
    var autoResumeLastLive: Bool = true
    var skipIntroSec: Int = 0
}

// MARK: - Douban Categories

enum DoubanCategories {
    static let movieTags: [String] = [
        "热门", "最新", "豆瓣高分", "冷门佳片", "华语", "欧美", "日本", "韩国", "动画", "科幻", "悬疑", "动作", "喜剧", "爱情",
    ]
    static let tvTags: [String] = [
        "热门", "国产剧", "美剧", "英剧", "韩剧", "日剧", "港剧", "日本动画", "综艺", "纪录片",
    ]
    static let movieRankFirstTags: Set<String> = ["科幻", "悬疑", "动作", "喜剧", "爱情", "恐怖", "治愈"]

    static func tags(for type: String) -> [String] {
        type == "tv" ? tvTags : movieTags
    }

    static func normalizeTag(type: String, tag: String) -> String {
        let valid = tags(for: type)
        return valid.contains(tag) ? tag : (valid.first ?? "热门")
    }
}

// MARK: - Sources (LibreTV + TVBox 互通)

struct SourceConfig: Codable, Identifiable, Hashable, Sendable {
    var key: String
    var name: String
    var url: String
    var detail: String? = nil
    var isAdult: Bool = false
    var origin: String = "custom" // "default" | "subscription" | "tvbox" | "custom"
    var type: Int = 1             // 1 = Apple CMS V10 HTTP, 3 = TVBox spider
    var spider: String? = nil
    var spiderApi: String? = nil
    var ext: String? = nil
    var groupName: String? = nil

    var id: String { key }
    var isSpider: Bool { type == 3 && !(spider ?? "").isEmpty }
}

struct LiveSourceConfig: Codable, Identifiable, Hashable, Sendable {
    var key: String
    var name: String
    var url: String
    var epg: String? = nil
    var origin: String = "custom"

    var id: String { key }
}

// MARK: - Home Recommendations

struct RecommendItem: Codable, Identifiable, Hashable, Sendable {
    var id: String
    var title: String
    var cover: String
    var rating: String? = nil
    var isTv: Bool? = nil
    var searchKeyword: String? = nil
}

struct BangumiCalendarDay: Codable, Identifiable, Hashable, Sendable {
    var weekday: Int
    var items: [RecommendItem]
    var id: Int { weekday }
}

// MARK: - VOD Search, Aggregation, Routes & Speed Test

struct SearchResultItem: Codable, Identifiable, Hashable, Sendable {
    var vodId: String
    var name: String
    var pic: String? = nil
    var typeName: String? = nil
    var year: String? = nil
    var remarks: String? = nil
    var sourceName: String
    var sourceKey: String
    var sourceUrl: String? = nil

    var id: String { "\(sourceKey)_\(vodId)" }
}

struct VodGroup: Identifiable, Hashable, Sendable {
    var groupKey: String
    var primary: SearchResultItem
    var variants: [SearchResultItem]

    var id: String { groupKey }
    var sourceCount: Int { variants.count }
}

struct VodEpisode: Codable, Identifiable, Hashable, Sendable {
    var name: String
    var url: String
    var routeName: String? = nil

    var id: String { "\(routeName ?? "")_\(name)_\(url)" }
}

struct PlayRouteGroup: Codable, Identifiable, Hashable, Sendable {
    var flag: String
    var episodes: [VodEpisode]

    var id: String { flag }
}

struct VodDetail: Codable, Equatable, Sendable {
    var vodId: String
    var title: String
    var cover: String? = nil
    var description: String? = nil
    var year: String? = nil
    var area: String? = nil
    var typeName: String? = nil
    var director: String? = nil
    var actors: String? = nil
    var remarks: String? = nil
    var sourceKey: String
    var sourceName: String
    var routes: [PlayRouteGroup]
    var selectedRouteIndex: Int = 0

    var episodes: [VodEpisode] {
        guard !routes.isEmpty else { return [] }
        let idx = min(max(0, selectedRouteIndex), routes.count - 1)
        return routes[idx].episodes
    }
}

struct VodSourceSpeedOutcome: Sendable, Equatable {
    var variantKey: String
    var sourceName: String
    var ok: Bool
    var latencyMs: Int = 0
    var speedKBps: Int = 0
    var bestRouteIndex: Int = 0
    var detail: VodDetail? = nil
    var error: String? = nil

    var displayLabel: String {
        guard ok else { return error ?? "不可用" }
        if speedKBps >= 1024 {
            return String(format: "%.1f MB/s", Double(speedKBps) / 1024.0)
        } else if speedKBps > 0 {
            return "\(speedKBps) KB/s"
        }
        return "\(latencyMs)ms"
    }
}

enum SourceHealthStatus: String, Codable, Sendable {
    case unknown
    case checking
    case alive
    case dead
}

struct SourceHealthResult: Equatable, Sendable {
    var status: SourceHealthStatus = .unknown
    var latencyMs: Int = 0
    var hitCount: Int = 0
    var message: String? = nil
}

// MARK: - History & Favorites (追剧收藏，字段与 Android / Web 对齐)

struct WatchHistoryItem: Codable, Identifiable, Hashable, Sendable {
    var sourceKey: String
    var sourceName: String
    var sourceUrl: String? = nil
    var vodId: String
    var title: String
    var cover: String? = nil
    var episodeIndex: Int = 0
    var episodeName: String = ""
    var positionMs: Int64 = 0
    var durationMs: Int64 = 0
    var updatedAt: Int64 = Int64(Date().timeIntervalSince1970 * 1000)

    var id: String { "\(sourceKey)_\(vodId)" }

    var progressFraction: Double {
        guard durationMs > 0 else { return 0 }
        return min(max(Double(positionMs) / Double(durationMs), 0), 1)
    }
}

struct VodFavoriteItem: Codable, Identifiable, Hashable, Sendable {
    var sourceKey: String
    var sourceName: String
    var sourceUrl: String? = nil
    var vodId: String
    var title: String
    var cover: String? = nil
    var remarks: String? = nil
    var addedAt: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    var knownEpisodeCount: Int = 0
    var latestEpisodeName: String? = nil
    var lastWatchedEpisodeIndex: Int = -1
    var hasUpdate: Bool = false
    var newEpisodeCount: Int = 0
    var pinned: Bool = false
    var lastCheckedAt: Int64 = 0
    var updatedAt: Int64 = 0

    var id: String { "\(sourceKey)_\(vodId)" }
}

// MARK: - IPTV Live & XMLTV EPG

struct LiveChannel: Codable, Identifiable, Hashable, Sendable {
    var id: String
    var name: String
    var url: String
    var logo: String? = nil
    var group: String? = nil
    var tvgId: String? = nil
    var rawName: String? = nil
}

struct EpgProgram: Codable, Identifiable, Hashable, Sendable {
    var channelId: String
    var start: Int64
    var stop: Int64
    var title: String
    var desc: String? = nil

    var id: String { "\(channelId)_\(start)" }

    func progress(at nowMs: Int64) -> Double {
        guard stop > start else { return 0 }
        return min(max(Double(nowMs - start) / Double(stop - start), 0), 1)
    }
}

struct LiveEpgResponse: Equatable, Sendable {
    var channelId: String
    var current: EpgProgram?
    var next: EpgProgram?
    var programs: [EpgProgram]
}

struct LiveProbeResult: Equatable, Sendable {
    var ok: Bool
    var latencyMs: Int
    var statusCode: Int
}

// MARK: - Danmaku

struct DanmakuItem: Identifiable, Hashable, Sendable {
    let id: String
    let timeMs: Int64
    let text: String
    let mode: Int      // 1 = 滚动, 5 = 顶部, 4 = 底部
    let color: UInt32  // 0xRRGGBB

    init(timeMs: Int64, text: String, mode: Int = 1, color: UInt32 = 0xFFFFFF) {
        self.id = "\(timeMs)_\(text.hashValue)_\(mode)"
        self.timeMs = timeMs
        self.text = text
        self.mode = mode
        self.color = color
    }
}

struct DanmakuSettings: Codable, Equatable, Sendable {
    var enabled: Bool = true
    var opacity: Double = 0.85
    var fontSize: Double = 16
    var speedFactor: Double = 1.0
    var maxTracks: Int = 6
    var hideTopBottom: Bool = false
}

// MARK: - Offline Downloads

enum DownloadStatus: String, Codable, Sendable {
    case queued
    case downloading
    case paused
    case completed
    case failed
}

struct DownloadTaskItem: Codable, Identifiable, Equatable, Sendable {
    var id: String
    var title: String
    var episodeName: String
    var cover: String?
    var streamUrl: String
    var localFileName: String?
    var status: DownloadStatus = .queued
    var progress: Double = 0
    var downloadedBytes: Int64 = 0
    var totalSegments: Int = 0
    var completedSegments: Int = 0
    var errorMessage: String? = nil
    var createdAt: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
}

// MARK: - Config Sync Bundle

struct ImportedConfigBundle: Sendable {
    var name: String?
    var sources: [SourceConfig]
    var liveSources: [LiveSourceConfig]
    var selectedVodKeys: Set<String>?
    var liveFavorites: Set<String>?
    var filterAdult: Bool?
    var recommendSource: String?
    var watchHistory: [WatchHistoryItem]
    var vodFavorites: [VodFavoriteItem]
    var skippedSpiderCount: Int = 0
}
