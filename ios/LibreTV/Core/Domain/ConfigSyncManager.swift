import Foundation

/// LibreTV-Settings v2.0.0 对称导入导出 & TVBox 配置合并管理器。
enum ConfigSyncManager {
    static func exportSettingsJson(
        config: AppConfig,
        customVodSources: [SourceConfig],
        selectedVodKeys: Set<String>,
        customLiveSources: [LiveSourceConfig],
        liveFavorites: Set<String>,
        watchHistory: [WatchHistoryItem],
        vodFavorites: [VodFavoriteItem]
    ) throws -> String {
        let customApis: [[String: Any]] = customVodSources.map { src in
            var dict: [String: Any] = [
                "key": src.key,
                "name": src.name,
                "url": src.url,
                "isAdult": src.isAdult,
            ]
            if let detail = src.detail { dict["detail"] = detail }
            return dict
        }

        let liveSubs: [[String: Any]] = customLiveSources.map { live in
            var dict: [String: Any] = [
                "key": live.key,
                "name": live.name,
                "url": live.url,
            ]
            if let epg = live.epg { dict["epg"] = epg }
            return dict
        }

        let innerSettings: [String: Any] = [
            "state": [
                "customAPIs": customApis,
                "selectedKeys": Array(selectedVodKeys),
                "liveSubscriptions": liveSubs,
                "liveFavorites": Array(liveFavorites),
                "yellowFilter": config.filterAdult,
                "recommendSource": config.recommendSource,
            ],
            "version": 0,
        ]

        let innerJsonData = try JSONSerialization.data(withJSONObject: innerSettings)
        let innerJsonString = String(data: innerJsonData, encoding: .utf8) ?? "{}"

        let encoder = JSONEncoder()
        let historyString = (try? String(data: encoder.encode(watchHistory), encoding: .utf8)) ?? "[]"
        let favString = (try? String(data: encoder.encode(vodFavorites), encoding: .utf8)) ?? "[]"

        let root: [String: Any] = [
            "name": "LibreTV-Settings",
            "version": "2.0.0",
            "exportedAt": ISO8601DateFormatter().string(from: Date()),
            "data": [
                "libretv-settings": innerJsonString,
                "viewingHistory": historyString,
                "vodFavorites": favString,
            ],
        ]

        let outData = try JSONSerialization.data(withJSONObject: root, options: [.prettyPrinted, .sortedKeys])
        return String(data: outData, encoding: .utf8) ?? "{}"
    }
}
