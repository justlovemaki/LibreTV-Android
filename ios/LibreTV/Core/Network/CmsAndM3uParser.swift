import Foundation

/// 统一解析器：兼容 LibreTV-Settings v2.0.0 JSON（含观看历史与追剧收藏）、TVBox 订阅（含注释/Base64/`**` 图片隐写）、Apple CMS V10 多线路与 M3U 播放列表。
enum CmsAndM3uParser {

    // MARK: - M3U 解析

    static func parseM3u(_ raw: String) -> [LiveChannel] {
        let lines = raw.components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }

        var channels: [LiveChannel] = []
        var pendingName: String?
        var pendingGroup: String?
        var pendingLogo: String?
        var pendingTvgId: String?
        var pendingTvgName: String?

        for line in lines {
            if line.hasPrefix("#EXTINF") {
                pendingGroup = extractAttr("group-title", from: line)
                pendingLogo = extractAttr("tvg-logo", from: line)
                pendingTvgId = extractAttr("tvg-id", from: line)
                pendingTvgName = extractAttr("tvg-name", from: line)
                if let commaIdx = line.lastIndex(of: ",") {
                    pendingName = String(line[line.index(after: commaIdx)...]).trimmingCharacters(in: .whitespaces)
                }
            } else if !line.hasPrefix("#"), (line.hasPrefix("http://") || line.hasPrefix("https://") || line.hasPrefix("rtmp://") || line.hasPrefix("rtsp://")) {
                let name = (pendingName?.isEmpty == false ? pendingName! : "频道 \(channels.count + 1)")
                let channel = LiveChannel(
                    id: "\(name)_\(channels.count)",
                    name: name,
                    url: line,
                    logo: pendingLogo,
                    group: pendingGroup?.isEmpty == false ? pendingGroup : "默认分组",
                    tvgId: pendingTvgId,
                    rawName: pendingTvgName
                )
                channels.append(channel)
                pendingName = nil
                pendingGroup = nil
                pendingLogo = nil
                pendingTvgId = nil
                pendingTvgName = nil
            }
        }
        return channels
    }

    private static func extractAttr(_ key: String, from line: String) -> String? {
        let pattern = "\(key)=\"([^\"]*)\""
        guard let regex = try? NSRegularExpression(pattern: pattern, options: [.caseInsensitive]),
              let match = regex.firstMatch(in: line, range: NSRange(line.startIndex..., in: line)),
              match.numberOfRanges > 1,
              let range = Range(match.range(at: 1), in: line) else {
            return nil
        }
        return String(line[range]).trimmingCharacters(in: .whitespaces)
    }

    // MARK: - Apple CMS V10 全线路解析（返回全部线路组，自动优先将 m3u8 线路置顶）

    static func parseCmsPlayRoutes(playFrom: String?, playUrl: String?) -> [PlayRouteGroup] {
        guard let rawUrl = playUrl?.trimmingCharacters(in: .whitespacesAndNewlines), !rawUrl.isEmpty else {
            return []
        }
        let routes = (playFrom ?? "").components(separatedBy: "$$$").map { $0.trimmingCharacters(in: .whitespaces) }
        let urlGroups = rawUrl.components(separatedBy: "$$$")

        var groups: [PlayRouteGroup] = []
        for (idx, group) in urlGroups.enumerated() {
            let routeName = idx < routes.count && !routes[idx].isEmpty ? routes[idx] : "线路\(idx + 1)"
            let items = group.components(separatedBy: "#").compactMap { rawItem -> VodEpisode? in
                let trimmed = rawItem.trimmingCharacters(in: .whitespacesAndNewlines)
                guard !trimmed.isEmpty else { return nil }
                let parts = trimmed.components(separatedBy: "$")
                if parts.count >= 2 {
                    let epName = parts[0].trimmingCharacters(in: .whitespaces)
                    let epUrl = parts[1].trimmingCharacters(in: .whitespaces)
                    guard epUrl.hasPrefix("http") else { return nil }
                    return VodEpisode(name: epName.isEmpty ? "正片" : epName, url: epUrl, routeName: routeName)
                } else if trimmed.hasPrefix("http") {
                    return VodEpisode(name: "正片", url: trimmed, routeName: routeName)
                }
                return nil
            }
            if !items.isEmpty {
                groups.append(PlayRouteGroup(flag: routeName, episodes: items))
            }
        }

        // 将含 m3u8 的线路排到前面，其余保持集数多优先
        return groups.sorted { lhs, rhs in
            let lM3u8 = lhs.episodes.first?.url.lowercased().contains(".m3u8") == true || lhs.flag.lowercased().contains("m3u8")
            let rM3u8 = rhs.episodes.first?.url.lowercased().contains(".m3u8") == true || rhs.flag.lowercased().contains("m3u8")
            if lM3u8 != rM3u8 { return lM3u8 }
            return lhs.episodes.count > rhs.episodes.count
        }
    }

    static func parseCmsPlayEpisodes(playFrom: String?, playUrl: String?) -> [VodEpisode] {
        parseCmsPlayRoutes(playFrom: playFrom, playUrl: playUrl).first?.episodes ?? []
    }

    // MARK: - LibreTV-Settings v2.0.0 & TVBox 订阅 JSON 解析

    static func parseSubscriptionJson(_ rawText: String) throws -> ImportedConfigBundle {
        let decoded = decodeTvboxStringIfNeeded(rawText)
        let cleaned = stripJsonComments(decoded).trimmingCharacters(in: .whitespacesAndNewlines)
        guard let data = cleaned.data(using: .utf8),
              let root = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw NSError(domain: "CmsAndM3uParser", code: -1, userInfo: [NSLocalizedDescriptionKey: "无法解析为合法 JSON 对象"])
        }

        if (root["name"] as? String) == "LibreTV-Settings", let dataObj = root["data"] as? [String: Any] {
            return parseLibreTvSettings(dataObj)
        }

        var vodSources: [SourceConfig] = []
        var liveSources: [LiveSourceConfig] = []
        var skippedSpiders = 0

        if let sourcesArr = root["sources"] as? [[String: Any]] {
            for (idx, item) in sourcesArr.enumerated() {
                guard let url = (item["url"] as? String ?? item["api"] as? String), url.hasPrefix("http") else { continue }
                let name = (item["name"] as? String) ?? url
                let isAdult = (item["isAdult"] as? Bool) ?? false
                vodSources.append(SourceConfig(key: "sub_vod_\(idx)_\(abs(url.hashValue))", name: name, url: url, isAdult: isAdult, origin: "subscription"))
            }
        }

        if let liveArr = root["liveSources"] as? [[String: Any]] {
            for (idx, live) in liveArr.enumerated() {
                guard let url = live["url"] as? String, url.hasPrefix("http") else { continue }
                liveSources.append(LiveSourceConfig(key: "sub_live_\(idx)_\(abs(url.hashValue))", name: (live["name"] as? String) ?? url, url: url, epg: live["epg"] as? String, origin: "subscription"))
            }
        }

        if let sitesArr = root["sites"] as? [[String: Any]] {
            for (idx, site) in sitesArr.enumerated() {
                let typeNum = (site["type"] as? Int) ?? Int(site["type"] as? String ?? "")
                let api = (site["api"] as? String) ?? ""
                if (typeNum == 1 || typeNum == 0), api.hasPrefix("http") {
                    let name = (site["name"] as? String) ?? (site["key"] as? String) ?? api
                    vodSources.append(SourceConfig(key: "tvbox_vod_\(idx)_\(abs(api.hashValue))", name: name, url: api, origin: "tvbox", type: 1))
                } else if typeNum == 3 || api.lowercased().hasPrefix("csp_") {
                    skippedSpiders += 1
                }
            }
        }

        if let livesArr = root["lives"] as? [[String: Any]] {
            for (idx, live) in livesArr.enumerated() {
                if let url = live["url"] as? String, url.hasPrefix("http") {
                    let name = (live["name"] as? String) ?? "直播源 \(idx + 1)"
                    liveSources.append(LiveSourceConfig(key: "tvbox_live_\(idx)_\(abs(url.hashValue))", name: name, url: url, epg: live["epg"] as? String, origin: "tvbox"))
                }
            }
        }

        return ImportedConfigBundle(
            name: root["name"] as? String,
            sources: vodSources,
            liveSources: liveSources,
            selectedVodKeys: nil,
            liveFavorites: nil,
            filterAdult: nil,
            recommendSource: nil,
            watchHistory: [],
            vodFavorites: [],
            skippedSpiderCount: skippedSpiders
        )
    }

    private static func parseLibreTvSettings(_ dataObj: [String: Any]) -> ImportedConfigBundle {
        var vodSources: [SourceConfig] = []
        var liveSources: [LiveSourceConfig] = []
        var selectedVodKeys: Set<String>?
        var liveFavorites: Set<String>?
        var filterAdult: Bool?
        var recommendSource: String?
        var watchHistory: [WatchHistoryItem] = []
        var vodFavorites: [VodFavoriteItem] = []

        if let rawSettings = dataObj["libretv-settings"] as? String,
           let settingsData = rawSettings.data(using: .utf8),
           let settingsObj = try? JSONSerialization.jsonObject(with: settingsData) as? [String: Any] {
            let stateObj = (settingsObj["state"] as? [String: Any]) ?? settingsObj

            if let customAPIs = stateObj["customAPIs"] as? [[String: Any]] {
                for (idx, api) in customAPIs.enumerated() {
                    guard let url = (api["url"] as? String ?? api["api"] as? String), url.hasPrefix("http") else { continue }
                    let key = (api["key"] as? String) ?? "ltv_vod_\(idx)"
                    let name = (api["name"] as? String) ?? url
                    let isAdult = (api["isAdult"] as? Bool) ?? false
                    vodSources.append(SourceConfig(key: key, name: name, url: url, detail: api["detail"] as? String, isAdult: isAdult, origin: "custom"))
                }
            }
            if let keys = stateObj["selectedKeys"] as? [String] {
                selectedVodKeys = Set(keys)
            }
            if let liveArr = (stateObj["liveSubscriptions"] as? [[String: Any]]) ?? (stateObj["customLiveSources"] as? [[String: Any]]) {
                for (idx, live) in liveArr.enumerated() {
                    guard let url = live["url"] as? String, url.hasPrefix("http") else { continue }
                    let key = (live["key"] as? String) ?? "ltv_live_\(idx)"
                    let name = (live["name"] as? String) ?? url
                    liveSources.append(LiveSourceConfig(key: key, name: name, url: url, epg: live["epg"] as? String, origin: "custom"))
                }
            }
            if let favs = stateObj["liveFavorites"] as? [String] {
                liveFavorites = Set(favs)
            }
            filterAdult = stateObj["yellowFilter"] as? Bool
            recommendSource = stateObj["recommendSource"] as? String
        }

        if let rawHistory = dataObj["viewingHistory"] as? String,
           let histData = rawHistory.data(using: .utf8),
           let arr = try? JSONSerialization.jsonObject(with: histData) as? [[String: Any]] {
            for o in arr {
                guard let sKey = (o["sourceKey"] as? String) ?? (o["sourceCode"] as? String),
                      let vId = (o["vodId"] as? String) ?? (o["vod_id"] as? String),
                      let title = o["title"] as? String else { continue }
                let epIdx = (o["episodeIndex"] as? Int) ?? 0
                let posMs: Int64
                if let ms = o["positionMs"] as? Int64 { posMs = ms }
                else if let sec = o["playbackPosition"] as? Int { posMs = Int64(sec) * 1000 }
                else { posMs = 0 }
                let ts = (o["updatedAt"] as? Int64) ?? (o["timestamp"] as? Int64) ?? Int64(Date().timeIntervalSince1970 * 1000)
                watchHistory.append(WatchHistoryItem(
                    sourceKey: sKey,
                    sourceName: (o["sourceName"] as? String) ?? sKey,
                    sourceUrl: o["sourceUrl"] as? String,
                    vodId: vId,
                    title: title,
                    cover: (o["cover"] as? String) ?? (o["pic"] as? String),
                    episodeIndex: epIdx,
                    episodeName: (o["episodeName"] as? String) ?? "第\(epIdx + 1)集",
                    positionMs: max(0, posMs),
                    durationMs: (o["durationMs"] as? Int64) ?? 0,
                    updatedAt: ts
                ))
            }
        }

        if let rawFavs = dataObj["vodFavorites"] as? String,
           let favData = rawFavs.data(using: .utf8),
           let arr = try? JSONSerialization.jsonObject(with: favData) as? [[String: Any]] {
            for o in arr {
                guard let sKey = (o["sourceKey"] as? String) ?? (o["sourceCode"] as? String),
                      let vId = (o["vodId"] as? String) ?? (o["vod_id"] as? String),
                      let title = o["title"] as? String else { continue }
                vodFavorites.append(VodFavoriteItem(
                    sourceKey: sKey,
                    sourceName: (o["sourceName"] as? String) ?? sKey,
                    sourceUrl: o["sourceUrl"] as? String,
                    vodId: vId,
                    title: title,
                    cover: (o["cover"] as? String) ?? (o["pic"] as? String),
                    remarks: o["remarks"] as? String,
                    addedAt: (o["addedAt"] as? Int64) ?? Int64(Date().timeIntervalSince1970 * 1000),
                    knownEpisodeCount: (o["knownEpisodeCount"] as? Int) ?? 0,
                    latestEpisodeName: o["latestEpisodeName"] as? String,
                    lastWatchedEpisodeIndex: (o["lastWatchedEpisodeIndex"] as? Int) ?? -1,
                    hasUpdate: (o["hasUpdate"] as? Bool) ?? false,
                    newEpisodeCount: (o["newEpisodeCount"] as? Int) ?? 0,
                    pinned: (o["pinned"] as? Bool) ?? false,
                    lastCheckedAt: (o["lastCheckedAt"] as? Int64) ?? 0,
                    updatedAt: (o["updatedAt"] as? Int64) ?? 0
                ))
            }
        }

        return ImportedConfigBundle(
            name: "LibreTV 配置导入",
            sources: vodSources,
            liveSources: liveSources,
            selectedVodKeys: selectedVodKeys,
            liveFavorites: liveFavorites,
            filterAdult: filterAdult,
            recommendSource: recommendSource,
            watchHistory: watchHistory,
            vodFavorites: vodFavorites
        )
    }

    /// 兼容 TVBox `**` 图片隐写与纯 Base64 编码 JSON
    static func decodeTvboxStringIfNeeded(_ rawText: String) -> String {
        let trimmed = rawText.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.hasPrefix("{") || trimmed.hasPrefix("[") { return trimmed }
        if let starRange = trimmed.range(of: "**") {
            let tail = String(trimmed[starRange.upperBound...]).replacingOccurrences(of: "\\s+", with: "", options: .regularExpression)
            if let decoded = tryDecodeBase64Json(tail) { return decoded }
        }
        let compact = trimmed.replacingOccurrences(of: "\\s+", with: "", options: .regularExpression)
        if let decoded = tryDecodeBase64Json(compact) { return decoded }
        return trimmed
    }

    private static func tryDecodeBase64Json(_ b64: String) -> String? {
        guard b64.count >= 12,
              let data = Data(base64Encoded: b64, options: .ignoreUnknownCharacters),
              let text = String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines),
              (text.hasPrefix("{") || text.hasPrefix("[") || text.contains("\"sites\"")) else {
            return nil
        }
        return text
    }

    /// 剔除 JSON 字符串字面量外部的 `//` 单行注释与 `/* ... */` 块注释，保留 URL 中的 `http://`
    static func stripJsonComments(_ input: String) -> String {
        var out = ""
        out.reserveCapacity(input.count)
        let chars = Array(input)
        var i = 0
        var inString = false
        var escaped = false

        while i < chars.count {
            let c = chars[i]
            if inString {
                out.append(c)
                if escaped {
                    escaped = false
                } else if c == "\\" {
                    escaped = true
                } else if c == "\"" {
                    inString = false
                }
                i += 1
                continue
            }
            if c == "\"" {
                inString = true
                out.append(c)
                i += 1
            } else if c == "/", i + 1 < chars.count, chars[i + 1] == "/" {
                i += 2
                while i < chars.count && chars[i] != "\n" && chars[i] != "\r" { i += 1 }
            } else if c == "/", i + 1 < chars.count, chars[i + 1] == "*" {
                i += 2
                while i + 1 < chars.count && !(chars[i] == "*" && chars[i + 1] == "/") { i += 1 }
                i = min(i + 2, chars.count)
            } else {
                out.append(c)
                i += 1
            }
        }
        return out
    }
}
