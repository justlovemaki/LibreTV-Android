import CommonCrypto
import Foundation

/// App 原生 5 平台免登弹幕引擎（完整对齐 Android `NativeDanmakuRepository.kt`）：
/// 通过 360kan 检索自动定位分集 ID，直连 **B站 / 腾讯 / 爱奇艺 / 优酷 / 芒果TV** 公开弹幕接口，
/// 优先并发拉取当前播放进度附近 5 分钟（秒出弹幕），随后后台静默补全整集。
final class NativeDanmakuEngine: @unchecked Sendable {
    static let shared = NativeDanmakuEngine()

    private let youkuAppKey = "24679788"
    private let youkuWebSalt = "MkmC9SoIw6xCkSKHhJ7b5D2r51kBiREr"
    private let youkuClientId = "53e6cc67237fc59a"
    private let maxTotalItems = 12_000
    private let maxPerMinute = 160
    private let platformOrder = ["bilibili1", "qq", "qiyi", "youku", "imgo"]

    private let session: URLSession
    private let cacheLock = NSLock()
    private var searchCache: [String: [KanRow]] = [:]
    private var detailCache: [String: [(Int, EpisodeTarget)]] = [:]

    struct Query: Sendable {
        let title: String
        var year: String? = nil
        var typeName: String? = nil
        var episodeName: String? = nil
        var episodeIndex: Int = 0
        var totalEpisodes: Int = 1
        var startPositionMs: Int64 = 0
    }

    struct MatchResult: Sendable {
        let platform: String
        let platformLabel: String
        let items: [DanmakuItem]
    }

    private struct KanRow: Sendable {
        let title: String
        let catId: Int
        let catName: String
        let enId: String
        let year: String
        let playlinks: [String: String]
    }

    private struct EpisodeTarget: Sendable {
        let site: String
        let url: String
        let apiId: String
        let apiVideoId: String
    }

    init() {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 10
        cfg.timeoutIntervalForResource = 18
        cfg.httpCookieAcceptPolicy = .never
        self.session = URLSession(configuration: cfg)
    }

    func platformDisplayName(_ site: String) -> String {
        switch site {
        case "bilibili1": return "B站"
        case "qq": return "腾讯"
        case "qiyi": return "爱奇艺"
        case "youku": return "优酷"
        case "imgo": return "芒果"
        default: return site
        }
    }

    func loadDanmaku(
        query: Query,
        onProgress: @escaping @Sendable (_ platformLabel: String, _ items: [DanmakuItem], _ isFinal: Bool) async -> Void
    ) async -> MatchResult? {
        let cleanTitle = Self.cleanSearchTitle(query.title)
        guard !cleanTitle.isEmpty else { return nil }

        let epNum = Self.extractEpisodeNumber(query.episodeName, episodeIndex: query.episodeIndex)
        let rows = await search360Kan(cleanTitle)
        guard !rows.isEmpty else { return nil }

        let ranked = rows.map { ($0, Self.scoreRow($0, cleanTitle: cleanTitle, query: query)) }
            .sorted { $0.1 > $1.1 }
            .prefix(3)

        for (row, score) in ranked where score >= 10 {
            let sites = platformOrder.filter { row.playlinks[$0] != nil }
            for site in sites {
                if Task.isCancelled { return nil }
                guard let target = await resolveEpisodeTarget(row: row, site: site, epNum: epNum) else { continue }
                let label = platformDisplayName(site)
                let items = await fetchPlatform(
                    site: site,
                    label: label,
                    target: target,
                    epNum: epNum,
                    startPositionMs: query.startPositionMs,
                    isMovie: row.catId == 1,
                    onProgress: onProgress
                )
                if !items.isEmpty {
                    return MatchResult(platform: site, platformLabel: label, items: items)
                }
            }
        }
        return nil
    }

    // MARK: - 360kan 检索与分集定位

    private func search360Kan(_ cleanTitle: String) async -> [KanRow] {
        cacheLock.lock()
        if let hit = searchCache[cleanTitle] {
            cacheLock.unlock()
            return hit
        }
        cacheLock.unlock()

        guard let encoded = cleanTitle.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
              let text = await httpGetText("https://api.so.360kan.com/index?force_v=1&kw=\(encoded)&from=&pageno=1&v_ap=1&tab=all"),
              let data = text.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let dataObj = root["data"] as? [String: Any],
              let longData = dataObj["longData"] as? [String: Any],
              let rowsArr = longData["rows"] as? [[String: Any]] else {
            return []
        }

        let rows: [KanRow] = rowsArr.compactMap { obj in
            guard let enId = Self.str(obj["en_id"]), !enId.isEmpty,
                  let catId = Self.int(obj["cat_id"]),
                  let title = Self.str(obj["titleTxt"])?.trimmingCharacters(in: .whitespacesAndNewlines), !title.isEmpty,
                  let plObj = obj["playlinks"] as? [String: Any] else { return nil }
            var links: [String: String] = [:]
            for (k, v) in plObj {
                if let u = Self.str(v)?.trimmingCharacters(in: .whitespaces), u.hasPrefix("http") {
                    links[k] = u
                }
            }
            guard !links.isEmpty else { return nil }
            return KanRow(
                title: title,
                catId: catId,
                catName: Self.str(obj["cat_name"]) ?? "",
                enId: enId,
                year: Self.str(obj["year"]) ?? "",
                playlinks: links
            )
        }

        if !rows.isEmpty {
            cacheLock.lock()
            if searchCache.count > 32 { searchCache.removeAll() }
            searchCache[cleanTitle] = rows
            cacheLock.unlock()
        }
        return rows
    }

    private static func scoreRow(_ row: KanRow, cleanTitle: String, query: Query) -> Int {
        var score = 0
        let normRow = normalizeForMatch(row.title)
        let normQuery = normalizeForMatch(cleanTitle)
        if normRow == normQuery { score += 100 }
        else if normRow.hasPrefix(normQuery) || normQuery.hasPrefix(normRow) { score += 55 }
        else if normRow.contains(normQuery) || normQuery.contains(normRow) { score += 30 }
        else { score -= 40 }

        let noiseKeywords = ["助听版", "解说", "花絮", "幕后", "彩蛋", "特别版", "精编版", "纯享", "合集", "抢先看", "有声"]
        for kw in noiseKeywords where row.title.contains(kw) && !query.title.contains(kw) {
            score -= 65
        }

        let hint = "\(query.typeName ?? "") \(query.title)".lowercased()
        let wantsAnime = ["动漫", "动画", "番剧", "国漫", "日漫", "anime"].contains { hint.contains($0) }
        let wantsMovie = ["电影", "院线", "大片", "动作片", "喜剧片", "科幻片", "爱情片", "恐怖片"].contains { hint.contains($0) }
        let wantsVariety = ["综艺", "真人秀", "晚会"].contains { hint.contains($0) }
        let wantsDrama = ["剧", "连续剧", "国产剧", "港剧", "台剧", "韩剧", "美剧", "日剧", "短剧"].contains { hint.contains($0) }

        if wantsAnime && row.catId == 4 { score += 50 }
        if wantsMovie && row.catId == 1 { score += 50 }
        if wantsVariety && row.catId == 3 { score += 50 }
        if wantsDrama && row.catId == 2 { score += 50 }
        if !wantsAnime && !wantsMovie && !wantsVariety && !wantsDrama {
            if query.totalEpisodes <= 1 {
                score += (row.catId == 1) ? 35 : -10
            } else {
                score += ([2, 3, 4].contains(row.catId)) ? 30 : -25
            }
        }

        if let qYear = extractYear(query.year), let rYear = extractYear(row.year) {
            let diff = abs(qYear - rYear)
            score += diff == 0 ? 45 : (diff == 1 ? 15 : -25)
        }
        return score
    }

    private func resolveEpisodeTarget(row: KanRow, site: String, epNum: Int) async -> EpisodeTarget? {
        if row.catId == 1 {
            let detailUrl = "https://api.web.360kan.com/v1/detail?cat=\(row.catId)&id=\(row.enId)&site=\(site)"
            let text = await httpGetText(detailUrl)
            let pld: [String: Any]? = {
                guard let t = text, let d = t.data(using: .utf8),
                      let obj = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
                      let dataObj = obj["data"] as? [String: Any],
                      let dict = dataObj["playlinksdetail"] as? [String: Any] else { return nil }
                return dict[site] as? [String: Any]
            }()
            let url = (Self.str(pld?["default_url"]).flatMap { $0.hasPrefix("http") ? $0 : nil }) ?? row.playlinks[site] ?? ""
            let apiId = Self.str(pld?["api_id"]) ?? ""
            let apiVideoId = Self.str(pld?["api_video_id"]) ?? ""
            return (!url.isEmpty || !apiVideoId.isEmpty) ? EpisodeTarget(site: site, url: url, apiId: apiId, apiVideoId: apiVideoId) : nil
        }

        let pageBlock = epNum > 30 ? ((epNum - 1) / 50) * 50 + 1 : 0
        let cacheKey = "\(row.catId)_\(row.enId)_\(site)_\(pageBlock)"
        var eps: [(Int, EpisodeTarget)] = []

        cacheLock.lock()
        if let hit = detailCache[cacheKey] { eps = hit }
        cacheLock.unlock()

        if eps.isEmpty {
            let rangeQuery = pageBlock > 0 ? "&start=\(pageBlock)&end=\(pageBlock + 49)" : ""
            let detailText = await httpGetText("https://api.web.360kan.com/v1/detail?cat=\(row.catId)&id=\(row.enId)&site=\(site)\(rangeQuery)")
            eps = parse360KanEpisodes(detailText, site: site)
            if eps.isEmpty && pageBlock > 0 {
                let fallback = await httpGetText("https://api.web.360kan.com/v1/detail?cat=\(row.catId)&id=\(row.enId)&site=\(site)")
                eps = parse360KanEpisodes(fallback, site: site)
            }
            if !eps.isEmpty {
                cacheLock.lock()
                if detailCache.count > 64 { detailCache.removeAll() }
                detailCache[cacheKey] = eps
                cacheLock.unlock()
            }
        }

        if let exact = eps.first(where: { $0.0 == epNum })?.1 { return exact }
        if site == "bilibili1", let anyUrl = eps.first?.1.url ?? row.playlinks[site], !anyUrl.isEmpty {
            return EpisodeTarget(site: site, url: anyUrl, apiId: "", apiVideoId: "")
        }
        let idx = pageBlock > 0 ? epNum - pageBlock : epNum - 1
        if idx >= 0 && idx < eps.count { return eps[idx].1 }
        if let fb = row.playlinks[site], !fb.isEmpty, epNum == 1 {
            return EpisodeTarget(site: site, url: fb, apiId: "", apiVideoId: "")
        }
        return nil
    }

    private func parse360KanEpisodes(_ detailText: String?, site: String) -> [(Int, EpisodeTarget)] {
        guard let detailText, let data = detailText.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let dataObj = root["data"] as? [String: Any],
              let allEp = dataObj["allepidetail"] as? [String: Any],
              let arr = allEp[site] as? [[String: Any]] else { return [] }

        return arr.enumerated().compactMap { idx, obj in
            let url = Self.str(obj["url"]) ?? ""
            let apiId = Self.str(obj["api_id"]) ?? ""
            let apiVideoId = Self.str(obj["api_video_id"]) ?? ""
            let num = Self.int(obj["playlink_num"]) ?? (idx + 1)
            guard !url.isEmpty || !apiVideoId.isEmpty else { return nil }
            return (num, EpisodeTarget(site: site, url: url, apiId: apiId, apiVideoId: apiVideoId))
        }
    }

    // MARK: - 5 平台分发

    private func fetchPlatform(
        site: String,
        label: String,
        target: EpisodeTarget,
        epNum: Int,
        startPositionMs: Int64,
        isMovie: Bool,
        onProgress: @escaping @Sendable (String, [DanmakuItem], Bool) async -> Void
    ) async -> [DanmakuItem] {
        switch site {
        case "bilibili1": return await fetchBilibili(label: label, target: target, epNum: epNum, onProgress: onProgress)
        case "qq": return await fetchTencent(label: label, target: target, startPositionMs: startPositionMs, onProgress: onProgress)
        case "qiyi": return await fetchIqiyi(label: label, target: target, startPositionMs: startPositionMs, isMovie: isMovie, onProgress: onProgress)
        case "youku": return await fetchYouku(label: label, target: target, startPositionMs: startPositionMs, isMovie: isMovie, onProgress: onProgress)
        case "imgo": return await fetchMangoTv(label: label, target: target, startPositionMs: startPositionMs, isMovie: isMovie, onProgress: onProgress)
        default: return []
        }
    }

    // MARK: 1. 哔哩哔哩

    private func fetchBilibili(
        label: String,
        target: EpisodeTarget,
        epNum: Int,
        onProgress: @escaping @Sendable (String, [DanmakuItem], Bool) async -> Void
    ) async -> [DanmakuItem] {
        let epId: String
        if !target.apiVideoId.isEmpty && target.apiVideoId.allSatisfy(\.isNumber) {
            epId = target.apiVideoId
        } else if let m = Self.firstMatch(#"/ep(\d+)"#, in: target.url) {
            epId = m
        } else {
            return []
        }

        guard let seasonText = await httpGetText("https://api.bilibili.com/pgc/view/web/season?ep_id=\(epId)", headers: ["Referer": "https://www.bilibili.com/"]),
              let data = seasonText.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let result = root["result"] as? [String: Any],
              let episodes = result["episodes"] as? [[String: Any]] else { return [] }

        var cid: Int64?
        for ep in episodes where Self.str(ep["id"]) == epId {
            cid = Self.int64(ep["cid"])
            break
        }
        if cid == nil {
            let mainEps = episodes.filter { (Self.int($0["section_type"]) ?? 0) == 0 }
            let matched = mainEps.first {
                let t = (Self.str($0["title"]) ?? "").trimmingCharacters(in: .whitespaces)
                return t == "\(epNum)" || Self.firstMatch(#"\d+"#, in: t) == "\(epNum)"
            } ?? (epNum - 1 < mainEps.count && epNum >= 1 ? mainEps[epNum - 1] : nil)
            cid = Self.int64(matched?["cid"])
        }
        guard let cid, cid > 0 else { return [] }

        guard let xmlBytes = await httpGetBytes("https://comment.bilibili.com/\(cid).xml", headers: ["Referer": "https://www.bilibili.com/"]) else { return [] }
        let xml = String(data: ZlibDecompressor.inflateAuto(xmlBytes), encoding: .utf8) ?? ""
        let parsed = downsampleAndSort(Self.parseBilibiliXml(xml))
        if !parsed.isEmpty { await onProgress(label, parsed, true) }
        return parsed
    }

    static func parseBilibiliXml(_ xml: String) -> [DanmakuItem] {
        let pattern = #"<d\s+p="([^"]+)"[^>]*>([\s\S]*?)</d>"#
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return [] }
        let ns = xml as NSString
        var out: [DanmakuItem] = []
        for m in regex.matches(in: xml, range: NSRange(location: 0, length: ns.length)) where m.numberOfRanges >= 3 {
            let pParts = ns.substring(with: m.range(at: 1)).components(separatedBy: ",")
            guard pParts.count >= 4, let sec = Double(pParts[0]) else { continue }
            let mode = Int(pParts[1]) ?? 1
            let color = UInt32(pParts[3]) ?? 0xFFFFFF
            let text = unescapeXml(ns.substring(with: m.range(at: 2))).replacingOccurrences(of: "\n", with: " ").trimmingCharacters(in: .whitespacesAndNewlines)
            guard !text.isEmpty, text.count <= 60 else { continue }
            out.append(DanmakuItem(timeMs: Int64(sec * 1000.0), text: text, mode: mode, color: color == 0 ? 0xFFFFFF : color))
        }
        return out
    }

    // MARK: 2. 腾讯视频

    private func fetchTencent(
        label: String,
        target: EpisodeTarget,
        startPositionMs: Int64,
        onProgress: @escaping @Sendable (String, [DanmakuItem], Bool) async -> Void
    ) async -> [DanmakuItem] {
        let vid: String
        if !target.apiVideoId.isEmpty && !target.apiVideoId.contains("/") {
            vid = target.apiVideoId
        } else if let m = Self.firstMatch(#"/([a-zA-Z0-9]+)\.html"#, in: target.url) {
            vid = m
        } else {
            return []
        }

        guard let baseText = await httpGetText("https://dm.video.qq.com/barrage/base/\(vid)"),
              let data = baseText.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let segIdx = root["segment_index"] as? [String: Any], !segIdx.isEmpty else { return [] }

        struct QqSeg: Sendable { let startMs: Int64; let name: String }
        let segs: [QqSeg] = segIdx.compactMap { k, v in
            guard let obj = v as? [String: Any], let name = Self.str(obj["segment_name"]) else { return nil }
            return QqSeg(startMs: Int64(k) ?? 0, name: name)
        }.sorted { $0.startMs < $1.startMs }
        guard !segs.isEmpty else { return [] }

        let ordered = prioritize(segs, startPositionMs: startPositionMs) { $0.startMs }
        let priorityCount = min(10, ordered.count)
        var collected: [DanmakuItem] = []

        let firstBatch = await fetchConcurrent(Array(ordered.prefix(priorityCount)), limit: 6) { seg in
            guard let txt = await self.httpGetText("https://dm.video.qq.com/barrage/segment/\(vid)/\(seg.name)") else { return [] }
            return Self.parseTencentSegment(txt)
        }
        collected.append(contentsOf: firstBatch)
        let remaining = Array(ordered.dropFirst(priorityCount))
        if !collected.isEmpty {
            await onProgress(label, downsampleAndSort(collected), remaining.isEmpty)
        }

        for chunk in remaining.chunked(into: 18) {
            if Task.isCancelled { break }
            let items = await fetchConcurrent(chunk, limit: 6) { seg in
                guard let txt = await self.httpGetText("https://dm.video.qq.com/barrage/segment/\(vid)/\(seg.name)") else { return [] }
                return Self.parseTencentSegment(txt)
            }
            if !items.isEmpty {
                collected.append(contentsOf: items)
                await onProgress(label, downsampleAndSort(collected), false)
            }
        }
        let finalList = downsampleAndSort(collected)
        if !finalList.isEmpty { await onProgress(label, finalList, true) }
        return finalList
    }

    private static func parseTencentSegment(_ jsonText: String) -> [DanmakuItem] {
        guard let data = jsonText.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let arr = obj["barrage_list"] as? [[String: Any]] else { return [] }
        let step = arr.count > 100 ? arr.count / 100 : 1
        var out: [DanmakuItem] = []
        for (idx, item) in arr.enumerated() where idx % step == 0 {
            guard let content = Self.str(item["content"])?.replacingOccurrences(of: "\n", with: " ").trimmingCharacters(in: .whitespacesAndNewlines),
                  !content.isEmpty, content.count <= 60,
                  let timeMs = Self.int64(item["time_offset"]), timeMs >= 0 else { continue }
            var color: UInt32 = 0xFFFFFF
            if let styleStr = Self.str(item["content_style"]), styleStr.hasPrefix("{"),
               let sd = styleStr.data(using: .utf8),
               let sObj = try? JSONSerialization.jsonObject(with: sd) as? [String: Any],
               let rawColor = Self.str(sObj["color"]) ?? (sObj["gradient_colors"] as? [String])?.first {
                color = parseHexColor(rawColor)
            }
            out.append(DanmakuItem(timeMs: timeMs, text: content, mode: 1, color: color))
        }
        return out
    }

    // MARK: 3. 爱奇艺

    private func fetchIqiyi(
        label: String,
        target: EpisodeTarget,
        startPositionMs: Int64,
        isMovie: Bool,
        onProgress: @escaping @Sendable (String, [DanmakuItem], Bool) async -> Void
    ) async -> [DanmakuItem] {
        let tvid = target.apiVideoId
        guard tvid.count >= 6, tvid.allSatisfy(\.isNumber) else { return [] }
        let chars = Array(tvid)
        let sub1 = String(chars[(chars.count - 4)..<(chars.count - 2)])
        let sub2 = String(chars[(chars.count - 2)..<chars.count])
        let maxParts = isMovie ? 32 : 14
        let startPart = min(max(Int(startPositionMs / 300_000) + 1, 1), maxParts)

        func fetchPart(_ part: Int) async -> [DanmakuItem]? {
            guard let bytes = await httpGetBytes("https://cmts.iqiyi.com/bullet/\(sub1)/\(sub2)/\(tvid)_300_\(part).z"), !bytes.isEmpty else {
                return nil
            }
            let xml = String(data: ZlibDecompressor.inflateAuto(bytes), encoding: .utf8) ?? ""
            return Self.parseIqiyiXml(xml)
        }

        var collected: [DanmakuItem] = []
        var firstPart = await fetchPart(startPart)
        if firstPart == nil && startPart != 1 {
            firstPart = await fetchPart(1)
        }
        guard let p1 = firstPart else { return [] }
        collected.append(contentsOf: p1)
        if !collected.isEmpty { await onProgress(label, downsampleAndSort(collected), false) }

        var part = 1
        while part <= maxParts && !Task.isCancelled {
            let batch = (part..<min(part + 4, maxParts + 1)).filter { $0 != startPart }
            part += 4
            if batch.isEmpty { continue }
            var hitEnd = false
            var added = false
            for p in batch {
                if let items = await fetchPart(p) {
                    if !items.isEmpty { collected.append(contentsOf: items); added = true }
                } else {
                    hitEnd = true
                }
            }
            if added { await onProgress(label, downsampleAndSort(collected), false) }
            if hitEnd { break }
        }
        let finalList = downsampleAndSort(collected)
        if !finalList.isEmpty { await onProgress(label, finalList, true) }
        return finalList
    }

    private static func parseIqiyiXml(_ xml: String) -> [DanmakuItem] {
        guard let bulletRegex = try? NSRegularExpression(pattern: #"<bulletInfo>([\s\S]*?)</bulletInfo>"#) else { return [] }
        let ns = xml as NSString
        var out: [DanmakuItem] = []
        for m in bulletRegex.matches(in: xml, range: NSRange(location: 0, length: ns.length)) where m.numberOfRanges >= 2 {
            let block = ns.substring(with: m.range(at: 1))
            guard let rawContent = firstMatch(#"<content>([\s\S]*?)</content>"#, in: block),
                  let secStr = firstMatch(#"<showTime>([\d.]+)</showTime>"#, in: block),
                  let sec = Double(secStr) else { continue }
            var text = rawContent.trimmingCharacters(in: .whitespacesAndNewlines)
            if text.hasPrefix("<![CDATA[") { text = String(text.dropFirst(9)) }
            if text.hasSuffix("]]>") { text = String(text.dropLast(3)) }
            text = unescapeXml(text).replacingOccurrences(of: "\n", with: " ").trimmingCharacters(in: .whitespacesAndNewlines)
            guard !text.isEmpty, text.count <= 60 else { continue }
            let color = parseHexColor(firstMatch(#"<color>([0-9a-fA-F]+)</color>"#, in: block) ?? "")
            let pos = Int(firstMatch(#"<position>(\d+)</position>"#, in: block) ?? "0") ?? 0
            let mode = pos == 1 ? 5 : (pos == 2 ? 4 : 1)
            out.append(DanmakuItem(timeMs: Int64(sec * 1000.0), text: text, mode: mode, color: color))
        }
        return out
    }

    // MARK: 4. 优酷

    private func fetchYouku(
        label: String,
        target: EpisodeTarget,
        startPositionMs: Int64,
        isMovie: Bool,
        onProgress: @escaping @Sendable (String, [DanmakuItem], Bool) async -> Void
    ) async -> [DanmakuItem] {
        let vid: String
        if target.apiVideoId.hasPrefix("X") {
            vid = target.apiVideoId
        } else if let m = Self.firstMatch(#"(?:vid=|id_)(X[A-Za-z0-9=]+)"#, in: target.url) {
            vid = m
        } else {
            return []
        }

        let durationSec: Int = await {
            guard let enc = vid.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
                  let txt = await httpGetText("https://openapi.youku.com/v2/videos/show_basic.json?client_id=\(youkuClientId)&video_id=\(enc)"),
                  let d = txt.data(using: .utf8),
                  let obj = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
                  let dur = Double(Self.str(obj["duration"]) ?? ""), dur >= 30, dur <= 20_000 else {
                return isMovie ? 7200 : 3000
            }
            return Int(dur)
        }()

        let totalMats = min(max((durationSec / 60) + 1, 1), 180)
        let cna = "LibreTv\(Int(Date().timeIntervalSince1970))"
        guard let (token, cookieHeader) = await fetchYoukuMtopToken(cna: cna) else { return [] }

        let allMats = Array(0..<totalMats)
        let ordered = prioritize(allMats, startPositionMs: startPositionMs) { Int64($0) * 60_000 }
        let priorityCount = min(5, ordered.count)
        var collected: [DanmakuItem] = []

        let firstBatch = await fetchConcurrent(Array(ordered.prefix(priorityCount)), limit: 4) { mat in
            await self.fetchYoukuMat(vid: vid, mat: mat, cna: cna, token: token, cookieHeader: cookieHeader)
        }
        collected.append(contentsOf: firstBatch)
        let remaining = Array(ordered.dropFirst(priorityCount))
        if !collected.isEmpty { await onProgress(label, downsampleAndSort(collected), remaining.isEmpty) }

        for chunk in remaining.chunked(into: 10) {
            if Task.isCancelled { break }
            let items = await fetchConcurrent(chunk, limit: 4) { mat in
                await self.fetchYoukuMat(vid: vid, mat: mat, cna: cna, token: token, cookieHeader: cookieHeader)
            }
            if !items.isEmpty {
                collected.append(contentsOf: items)
                await onProgress(label, downsampleAndSort(collected), false)
            }
        }
        let finalList = downsampleAndSort(collected)
        if !finalList.isEmpty { await onProgress(label, finalList, true) }
        return finalList
    }

    private func fetchYoukuMtopToken(cna: String) async -> (String, String)? {
        let t = Int64(Date().timeIntervalSince1970 * 1000)
        let api = "mopen.youku.danmu.list"
        guard let url = URL(string: "https://acs.youku.com/h5/\(api)/1.0/?jsv=2.5.6&appKey=\(youkuAppKey)&t=\(t)&sign=0&api=\(api)&v=1.0&type=originaljson&dataType=jsonp&data=%7B%7D") else { return nil }
        var req = URLRequest(url: url)
        req.setValue(AppEndpoints.desktopWebUserAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("https://v.youku.com/", forHTTPHeaderField: "Referer")
        req.setValue("cna=\(cna)", forHTTPHeaderField: "Cookie")

        guard let (_, resp) = try? await session.data(for: req),
              let http = resp as? HTTPURLResponse,
              let headerFields = http.allHeaderFields as? [String: String] else { return nil }

        let cookies = HTTPCookie.cookies(withResponseHeaderFields: headerFields, for: url)
        var pairs: [String: String] = ["cna": cna]
        var tk = ""
        for cookie in cookies {
            pairs[cookie.name] = cookie.value
            if cookie.name == "_m_h5_tk" {
                tk = cookie.value.components(separatedBy: "_").first ?? ""
            }
        }
        guard !tk.isEmpty else { return nil }
        let cookieHeader = pairs.map { "\($0.key)=\($0.value)" }.joined(separator: "; ")
        return (tk, cookieHeader)
    }

    private func fetchYoukuMat(vid: String, mat: Int, cna: String, token: String, cookieHeader: String) async -> [DanmakuItem] {
        let t = Int64(Date().timeIntervalSince1970 * 1000)
        let msgJson = "{\"pid\":0,\"ctype\":10004,\"sver\":\"3.1.0\",\"cver\":\"v1.0\",\"ctime\":\(t),\"guid\":\"\(cna)\",\"vid\":\"\(vid)\",\"mat\":\(mat),\"mcount\":1,\"type\":1}"
        let msgB64 = Data(msgJson.utf8).base64EncodedString()
        let msgSign = Self.md5Hex(msgB64 + youkuWebSalt)
        let dataJson = "{\"pid\":0,\"ctype\":10004,\"sver\":\"3.1.0\",\"cver\":\"v1.0\",\"ctime\":\(t),\"guid\":\"\(cna)\",\"vid\":\"\(vid)\",\"mat\":\(mat),\"mcount\":1,\"type\":1,\"msg\":\"\(msgB64)\",\"sign\":\"\(msgSign)\"}"
        let mtopSign = Self.md5Hex("\(token)&\(t)&\(youkuAppKey)&\(dataJson)")
        let api = "mopen.youku.danmu.list"
        guard let url = URL(string: "https://acs.youku.com/h5/\(api)/1.0/?jsv=2.5.6&appKey=\(youkuAppKey)&t=\(t)&sign=\(mtopSign)&api=\(api)&v=1.0&type=originaljson&dataType=jsonp") else { return [] }

        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        req.setValue(AppEndpoints.desktopWebUserAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("https://v.youku.com/", forHTTPHeaderField: "Referer")
        req.setValue(cookieHeader, forHTTPHeaderField: "Cookie")
        let encodedBody = dataJson.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? ""
        req.httpBody = "data=\(encodedBody)".data(using: .utf8)

        guard let (data, resp) = try? await session.data(for: req),
              let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode),
              let outer = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let innerStr = (outer["data"] as? [String: Any])?["result"] as? String,
              let innerData = innerStr.data(using: .utf8),
              let innerObj = try? JSONSerialization.jsonObject(with: innerData) as? [String: Any],
              let arr = (innerObj["data"] as? [String: Any])?["result"] as? [[String: Any]] else { return [] }

        let step = arr.count > maxPerMinute ? arr.count / maxPerMinute : 1
        var out: [DanmakuItem] = []
        for (idx, obj) in arr.enumerated() where idx % step == 0 {
            guard let content = Self.str(obj["content"])?.replacingOccurrences(of: "\n", with: " ").trimmingCharacters(in: .whitespacesAndNewlines),
                  !content.isEmpty, content.count <= 60,
                  let playat = Self.int64(obj["playat"]), playat >= 0 else { continue }
            var color: UInt32 = 0xFFFFFF
            var mode = 1
            if let propStr = Self.str(obj["propertis"]), propStr.hasPrefix("{"),
               let pd = propStr.data(using: .utf8),
               let pObj = try? JSONSerialization.jsonObject(with: pd) as? [String: Any] {
                if let c = Self.int64(pObj["color"]) {
                    let rgb = UInt32(c & 0xFFFFFF)
                    if rgb != 0 { color = rgb }
                }
                if let pos = Self.int(pObj["pos"]), pos == 4 || pos == 5 { mode = pos }
            }
            out.append(DanmakuItem(timeMs: playat, text: content, mode: mode, color: color))
        }
        return out
    }

    // MARK: 5. 芒果 TV

    private func fetchMangoTv(
        label: String,
        target: EpisodeTarget,
        startPositionMs: Int64,
        isMovie: Bool,
        onProgress: @escaping @Sendable (String, [DanmakuItem], Bool) async -> Void
    ) async -> [DanmakuItem] {
        var cid = target.apiId
        var vid = target.apiVideoId
        if let regex = try? NSRegularExpression(pattern: #"/b/(\d+)/(\d+)\.html"#),
           let m = regex.firstMatch(in: target.url, range: NSRange(location: 0, length: (target.url as NSString).length)),
           m.numberOfRanges >= 3 {
            let ns = target.url as NSString
            cid = ns.substring(with: m.range(at: 1))
            vid = ns.substring(with: m.range(at: 2))
        }
        guard !cid.isEmpty, !vid.isEmpty, cid.allSatisfy(\.isNumber), vid.allSatisfy(\.isNumber) else { return [] }

        let ctlUrl = "https://galaxy.bz.mgtv.com/getctlbarrage?version=8.1.39&abroad=0&uuid=&os=10.3.1&mac=&platform=0&vid=\(vid)&cid=\(cid)"
        guard let ctlText = await httpGetText(ctlUrl, headers: ["Referer": "https://www.mgtv.com/"]),
              let d = ctlText.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
              let ctlData = root["data"] as? [String: Any],
              let cdnVer = Self.str(ctlData["cdn_version"])?.trimmingCharacters(in: CharacterSet(charactersIn: "/ ")), !cdnVer.isEmpty else { return [] }

        let host = (Self.str(ctlData["cdn_list"])?.components(separatedBy: ",").first { !$0.isEmpty }?.trimmingCharacters(in: .whitespaces)) ?? "bullet-ws.hitv.com"
        let maxMinutes = isMovie ? 150 : 65
        let startMin = min(max(Int(startPositionMs / 60_000), 0), maxMinutes - 1)

        func fetchMin(_ minute: Int) async -> [DanmakuItem]? {
            guard let txt = await httpGetText("https://\(host)/\(cdnVer)/\(minute).json"),
                  let md = txt.data(using: .utf8),
                  let mObj = try? JSONSerialization.jsonObject(with: md) as? [String: Any],
                  let dataObj = mObj["data"] as? [String: Any],
                  let items = dataObj["items"] as? [[String: Any]] else { return nil }
            return items.prefix(maxPerMinute).compactMap { obj in
                guard let content = Self.str(obj["content"])?.replacingOccurrences(of: "\n", with: " ").trimmingCharacters(in: .whitespacesAndNewlines),
                      !content.isEmpty, content.count <= 60,
                      let timeMs = Self.int64(obj["time"]), timeMs >= 0 else { return nil }
                return DanmakuItem(timeMs: timeMs, text: content, mode: 1, color: 0xFFFFFF)
            }
        }

        var collected: [DanmakuItem] = []
        let priorityMins = Array(startMin..<min(startMin + 5, maxMinutes))
        for minIdx in priorityMins {
            if let items = await fetchMin(minIdx) { collected.append(contentsOf: items) }
        }
        if !collected.isEmpty { await onProgress(label, downsampleAndSort(collected), false) }

        let prioritySet = Set(priorityMins)
        var mIdx = 0
        while mIdx < maxMinutes && !Task.isCancelled {
            let batch = (mIdx..<min(mIdx + 8, maxMinutes)).filter { !prioritySet.contains($0) }
            mIdx += 8
            if batch.isEmpty { continue }
            var misses = 0
            var added = false
            for minute in batch {
                if let items = await fetchMin(minute) {
                    if !items.isEmpty { collected.append(contentsOf: items); added = true }
                } else {
                    misses += 1
                }
            }
            if added { await onProgress(label, downsampleAndSort(collected), false) }
            if misses >= batch.count && mIdx > startMin + 5 { break }
        }

        let finalList = downsampleAndSort(collected)
        if !finalList.isEmpty { await onProgress(label, finalList, true) }
        return finalList
    }

    // MARK: - Helpers

    private func fetchConcurrent<T: Sendable>(_ items: [T], limit: Int, work: @escaping @Sendable (T) async -> [DanmakuItem]) async -> [DanmakuItem] {
        await withTaskGroup(of: [DanmakuItem].self) { group in
            var iter = items.makeIterator()
            func next() {
                guard let elem = iter.next() else { return }
                group.addTask { await work(elem) }
            }
            for _ in 0..<min(limit, items.count) { next() }
            var all: [DanmakuItem] = []
            for await batch in group {
                all.append(contentsOf: batch)
                next()
            }
            return all
        }
    }

    private func prioritize<T>(_ items: [T], startPositionMs: Int64, timeOf: (T) -> Int64) -> [T] {
        guard items.count > 1 else { return items }
        let target = max(0, startPositionMs - 30_000)
        let idx = items.firstIndex { timeOf($0) >= target } ?? 0
        return Array(items[idx...]) + Array(items[..<idx])
    }

    private func downsampleAndSort(_ raw: [DanmakuItem]) -> [DanmakuItem] {
        let sorted = raw.sorted { $0.timeMs < $1.timeMs }
        guard sorted.count > maxTotalItems else { return sorted }
        var out: [DanmakuItem] = []
        out.reserveCapacity(maxTotalItems)
        let stride = Double(sorted.count) / Double(maxTotalItems)
        var pos = 0.0
        while out.count < maxTotalItems && Int(pos) < sorted.count {
            out.append(sorted[Int(pos)])
            pos += stride
        }
        return out
    }

    private func httpGetText(_ urlStr: String, headers: [String: String] = [:]) async -> String? {
        guard let bytes = await httpGetBytes(urlStr, headers: headers) else { return nil }
        return String(data: ZlibDecompressor.inflateAuto(bytes), encoding: .utf8)
    }

    private func httpGetBytes(_ urlStr: String, headers: [String: String] = [:]) async -> Data? {
        guard let url = URL(string: urlStr) else { return nil }
        var req = URLRequest(url: url)
        req.setValue(AppEndpoints.desktopWebUserAgent, forHTTPHeaderField: "User-Agent")
        for (k, v) in headers { req.setValue(v, forHTTPHeaderField: k) }
        guard let (data, resp) = try? await session.data(for: req),
              let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode) else { return nil }
        return data
    }

    private static func cleanSearchTitle(_ raw: String) -> String {
        var s = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        s = s.replacingOccurrences(of: #"[\[\(（【][^\]\)）】]*(?:4K|2K|1080P|720P|HDR|蓝光|国语|粤语|双语|中字|未删减|修复|高码|杜比|更新|全\d+集)[^\]\)）】]*[\]\)）】]"#, with: "", options: [.regularExpression, .caseInsensitive])
        s = s.replacingOccurrences(of: #"\b(?:4K|2K|1080P|720P|2160P|HDR|HD|BD|WEB-?DL|BluRay|HEVC|H265|AAC|DV)\b"#, with: "", options: [.regularExpression, .caseInsensitive])
        return s.replacingOccurrences(of: #"\s+"#, with: " ", options: .regularExpression).trimmingCharacters(in: .whitespaces)
    }

    private static func normalizeForMatch(_ s: String) -> String {
        s.lowercased().replacingOccurrences(of: #"[\s·•:：\-—_《》〈〉「」『』\[\]()（）【】,.，。!！?？'"]"#, with: "", options: .regularExpression)
    }

    private static func extractEpisodeNumber(_ name: String?, episodeIndex: Int) -> Int {
        let trimmed = name?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if !trimmed.isEmpty {
            if let n = firstMatch(#"(?i)(?:S\d+)?E(?:P)?\s*0*(\d{1,4})"#, in: trimmed).flatMap(Int.init), n > 0 { return n }
            if let n = firstMatch(#"第\s*0*(\d{1,4})\s*[集话話期回]"#, in: trimmed).flatMap(Int.init), n > 0 { return n }
            if let n = firstMatch(#"^0*(\d{1,4})$"#, in: trimmed).flatMap(Int.init), n >= 1, n <= 2000 { return n }
        }
        return max(1, episodeIndex + 1)
    }

    private static func extractYear(_ raw: String?) -> Int? {
        guard let raw, let y = firstMatch(#"(19|20)\d{2}"#, in: raw) else { return nil }
        return Int(y)
    }

    private static func firstMatch(_ pattern: String, in text: String) -> String? {
        guard let regex = try? NSRegularExpression(pattern: pattern),
              let m = regex.firstMatch(in: text, range: NSRange(location: 0, length: (text as NSString).length)) else { return nil }
        let idx = m.numberOfRanges >= 2 ? 1 : 0
        guard m.range(at: idx).location != NSNotFound else { return nil }
        return (text as NSString).substring(with: m.range(at: idx))
    }

    private static func parseHexColor(_ raw: String) -> UInt32 {
        let cleaned = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "#", with: "")
            .replacingOccurrences(of: "0x", with: "")
            .replacingOccurrences(of: "0X", with: "")
        guard !cleaned.isEmpty else { return 0xFFFFFF }
        let val = UInt32(cleaned, radix: 16) ?? UInt32(cleaned, radix: 10) ?? 0xFFFFFF
        return (val & 0xFFFFFF) == 0 ? 0xFFFFFF : (val & 0xFFFFFF)
    }

    private static func unescapeXml(_ s: String) -> String {
        guard s.contains("&") else { return s }
        return s
            .replacingOccurrences(of: "&amp;", with: "&")
            .replacingOccurrences(of: "&lt;", with: "<")
            .replacingOccurrences(of: "&gt;", with: ">")
            .replacingOccurrences(of: "&quot;", with: "\"")
            .replacingOccurrences(of: "&#39;", with: "'")
            .replacingOccurrences(of: "&apos;", with: "'")
    }

    private static func md5Hex(_ input: String) -> String {
        let data = Data(input.utf8)
        var digest = [UInt8](repeating: 0, count: Int(CC_MD5_DIGEST_LENGTH))
        data.withUnsafeBytes { _ = CC_MD5($0.baseAddress, CC_LONG(data.count), &digest) }
        return digest.map { String(format: "%02x", $0) }.joined()
    }

    private static func str(_ any: Any?) -> String? {
        if let s = any as? String { return s }
        if let n = any as? NSNumber { return n.stringValue }
        return nil
    }

    private static func int(_ any: Any?) -> Int? {
        if let i = any as? Int { return i }
        if let s = any as? String { return Int(s) }
        if let n = any as? NSNumber { return n.intValue }
        return nil
    }

    private static func int64(_ any: Any?) -> Int64? {
        if let i = any as? Int64 { return i }
        if let i = any as? Int { return Int64(i) }
        if let s = any as? String { return Int64(s) }
        if let n = any as? NSNumber { return n.int64Value }
        return nil
    }
}

private extension Array {
    func chunked(into size: Int) -> [[Element]] {
        guard size > 0 else { return [self] }
        return stride(from: 0, to: count, by: size).map {
            Array(self[$0..<Swift.min($0 + size, count)])
        }
    }
}
