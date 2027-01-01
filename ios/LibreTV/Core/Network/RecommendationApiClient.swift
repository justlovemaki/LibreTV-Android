import Foundation

/// 首页全 7 榜单独立推荐客户端（完整对齐 Android `RecommendationApiClient.kt`）：
/// - 影视热榜（60s API 双节点 + 豆瓣 Rexxar 兜底 + 豆瓣补齐）
/// - 豆瓣分类（电影 14 标签 / 剧集 10 标签，支持 rank 优先与分页）
/// - Bangumi 新番放送表（周一至周日）
/// - 红果短剧官方 4 大热播榜（SSR HTML 解析 + 分页 TOP 100）
/// - 黄果短剧榜单（dx150-edge-v1 多节点 + AES-128-CBC 封面标记）
/// - JavRanking 简体静态索引（12 小时缓存 + 6 分类 TOP 100）
/// - JavBus 公开有码 / 无码目录
final class RecommendationApiClient: @unchecked Sendable {
    private let http: HTTPClient
    private var activeHgOrigin: String?
    private var doubanEffectiveSortCache: [String: String] = [:]

    private struct JavRankingSnapshot {
        let revision: String
        let fetchedAt: Date
        let buckets: [String: [RecommendItem]]
    }

    private var javRankingCache: JavRankingSnapshot?
    private let lock = NSLock()

    init(http: HTTPClient = .shared) {
        self.http = http
    }

    // MARK: - 1. 影视热榜（60s + 豆瓣 Rexxar 兜底）

    func fetchHotList(listId: String, fallbackProxyUrl: String = "") async throws -> [RecommendItem] {
        let config = hotListMapping(listId)
        var baseList: [RecommendItem] = []

        for base in AppEndpoints.HotList.apiBases {
            if let url = URL(string: "\(base)\(config.endpoint)"),
               let (data, _) = try? await http.getData(url: url, userAgent: AppEndpoints.projectUserAgent),
               let text = String(data: data, encoding: .utf8) {
                let parsed = Self.parseHotListItems(text, isTv: config.isTv)
                if !parsed.isEmpty {
                    baseList = parsed
                    break
                }
            }
        }

        if baseList.isEmpty, let rexxarId = config.rexxarId {
            for base in AppEndpoints.Douban.rexxarBases {
                if let url = URL(string: "\(base)/rexxar/api/v2/subject_collection/\(rexxarId)/items?start=0&count=20"),
                   let (data, _) = try? await http.getData(url: url, userAgent: AppEndpoints.webUserAgent, referer: AppEndpoints.Douban.refererMobile),
                   let text = String(data: data, encoding: .utf8) {
                    let parsed = Self.parseDoubanRexxarItems(text, isTv: config.isTv)
                    if !parsed.isEmpty {
                        baseList = parsed
                        break
                    }
                }
            }
        }

        if baseList.count >= 24 { return baseList }

        let extra = (try? await fetchDoubanRecommendations(
            type: config.supplementType,
            tag: config.supplementTag,
            pageStart: 0,
            limit: 24,
            fallbackProxyUrl: fallbackProxyUrl
        )) ?? []

        var seen = Set<String>()
        var merged: [RecommendItem] = []
        for item in baseList + extra {
            if seen.insert(item.title.trimmingCharacters(in: .whitespaces).lowercased()).inserted {
                merged.append(item)
            }
        }
        if merged.isEmpty {
            throw NSError(domain: "RecommendationApiClient", code: -1, userInfo: [NSLocalizedDescriptionKey: "影视热榜获取失败"])
        }
        return merged
    }

    private func hotListMapping(_ listId: String) -> (endpoint: String, isTv: Bool, rexxarId: String?, supplementType: String, supplementTag: String) {
        switch listId {
        case "douban_tv_chinese": return ("/v2/douban/weekly/tv_chinese", true, "tv_chinese_best_weekly", "tv", "国产剧")
        case "douban_tv_global": return ("/v2/douban/weekly/tv_global", true, "tv_global_best_weekly", "tv", "美剧")
        case "douban_show_chinese": return ("/v2/douban/weekly/show_chinese", true, "show_chinese_best_weekly", "tv", "综艺")
        case "douban_show_global": return ("/v2/douban/weekly/show_global", true, "show_global_best_weekly", "tv", "热门")
        case "baidu_teleplay": return ("/v2/baidu/teleplay", true, nil, "tv", "国产剧")
        default: return ("/v2/douban/weekly/movie", false, "movie_weekly_best", "movie", "热门")
        }
    }

    static func parseHotListItems(_ rawJson: String, isTv: Bool) -> [RecommendItem] {
        guard let data = rawJson.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let arr = root["data"] as? [[String: Any]] else { return [] }
        return arr.enumerated().compactMap { idx, obj in
            guard let title = (obj["title"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines), !title.isEmpty,
                  let cover = ((obj["cover"] as? String) ?? (obj["cover_proxy"] as? String))?.trimmingCharacters(in: .whitespacesAndNewlines), !cover.isEmpty else {
                return nil
            }
            let rawRating = (obj["rating"] as? String) ?? (obj["rating"] as? Double).map { String(format: "%.1f", $0) }
            let rating = (rawRating == "0" || rawRating == "0.0") ? nil : rawRating
            let id = (obj["id"] as? String) ?? (obj["id"] as? Int).map(String.init) ?? "hot_\(idx)"
            return RecommendItem(id: id, title: title, cover: cover, rating: rating, isTv: isTv)
        }
    }

    static func parseDoubanRexxarItems(_ rawJson: String, isTv: Bool) -> [RecommendItem] {
        guard let data = rawJson.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let arr = root["subject_collection_items"] as? [[String: Any]] else { return [] }
        return arr.enumerated().compactMap { idx, obj in
            guard let title = (obj["title"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines), !title.isEmpty else { return nil }
            let picObj = obj["pic"] as? [String: Any]
            let coverObj = obj["cover"] as? [String: Any]
            let cover = (picObj?["large"] as? String)
                ?? (picObj?["normal"] as? String)
                ?? (coverObj?["url"] as? String)
                ?? (obj["cover"] as? String)
                ?? ""
            guard !cover.isEmpty else { return nil }
            let ratingVal = (obj["rating"] as? [String: Any])?["value"] as? Double
            let rating = (ratingVal ?? 0) > 0 ? String(format: "%.1f", ratingVal!) : nil
            let id = (obj["id"] as? String) ?? "rexxar_\(idx)"
            return RecommendItem(id: id, title: title, cover: cover, rating: rating, isTv: isTv)
        }
    }

    // MARK: - 2. 豆瓣分类推荐（自动 rank 回退 + 镜像轮询 + 分页）

    func fetchDoubanRecommendations(
        type: String = "movie",
        tag: String = "热门",
        pageStart: Int = 0,
        limit: Int = 30,
        fallbackProxyUrl: String = ""
    ) async throws -> [RecommendItem] {
        let cacheKey = "\(type)|\(tag)"
        let defaultSort = (type == "movie" && DoubanCategories.movieRankFirstTags.contains(tag)) ? "rank" : "recommend"
        lock.lock()
        let preferredSort = doubanEffectiveSortCache[cacheKey] ?? defaultSort
        lock.unlock()

        let sortCandidates: [String]
        if pageStart == 0 {
            var ordered: [String] = []
            for s in [preferredSort, defaultSort, "rank", "time", "recommend"] where !ordered.contains(s) {
                ordered.append(s)
            }
            sortCandidates = ordered
        } else {
            sortCandidates = [preferredSort]
        }

        var lastError: Error?
        var confirmedEmpty = false

        for base in AppEndpoints.Douban.recommendBases {
            var baseGotEmpty = false
            for sort in sortCandidates {
                guard var comp = URLComponents(string: "\(base)/j/search_subjects") else { continue }
                comp.queryItems = [
                    URLQueryItem(name: "type", value: type),
                    URLQueryItem(name: "tag", value: tag),
                    URLQueryItem(name: "sort", value: sort),
                    URLQueryItem(name: "page_limit", value: String(limit)),
                    URLQueryItem(name: "page_start", value: String(pageStart)),
                ]
                guard let url = comp.url else { continue }
                do {
                    let (data, _) = try await http.getData(url: url, userAgent: AppEndpoints.desktopWebUserAgent, referer: AppEndpoints.Douban.refererWeb)
                    let text = String(data: data, encoding: .utf8) ?? ""
                    let parsed = Self.parseDoubanSubjects(text, isTv: type == "tv")
                    if !parsed.isEmpty {
                        if pageStart == 0 {
                            lock.lock()
                            doubanEffectiveSortCache[cacheKey] = sort
                            lock.unlock()
                        }
                        return parsed
                    }
                    baseGotEmpty = true
                } catch {
                    lastError = error
                    baseGotEmpty = false
                    break
                }
            }
            if baseGotEmpty {
                confirmedEmpty = true
                break
            }
        }

        if pageStart > 0 && confirmedEmpty { return [] }

        if !confirmedEmpty && !fallbackProxyUrl.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            for sort in sortCandidates {
                guard var comp = URLComponents(string: "\(AppEndpoints.Douban.webBase)/j/search_subjects") else { continue }
                comp.queryItems = [
                    URLQueryItem(name: "type", value: type),
                    URLQueryItem(name: "tag", value: tag),
                    URLQueryItem(name: "sort", value: sort),
                    URLQueryItem(name: "page_limit", value: String(limit)),
                    URLQueryItem(name: "page_start", value: String(pageStart)),
                ]
                guard let targetStr = comp.string,
                      let proxyUrl = URL(string: HTTPClient.applyProxyTemplate(fallbackProxyUrl, targetUrl: targetStr)) else { continue }
                if let (data, _) = try? await http.getData(url: proxyUrl, userAgent: AppEndpoints.desktopWebUserAgent),
                   let text = String(data: data, encoding: .utf8) {
                    let parsed = Self.parseDoubanSubjects(text, isTv: type == "tv")
                    if !parsed.isEmpty { return parsed }
                }
            }
        }

        throw lastError ?? URLError(.cannotLoadFromNetwork)
    }

    static func parseDoubanSubjects(_ rawJson: String, isTv: Bool) -> [RecommendItem] {
        guard let data = rawJson.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let arr = root["subjects"] as? [[String: Any]] else { return [] }
        return arr.compactMap { s in
            guard let title = (s["title"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines), !title.isEmpty,
                  let cover = (s["cover"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines), !cover.isEmpty else {
                return nil
            }
            let id = (s["id"] as? String) ?? title
            let rawRate = s["rate"] as? String
            let rate = (rawRate?.isEmpty == false && rawRate != "0") ? rawRate : nil
            return RecommendItem(id: id, title: title, cover: cover, rating: rate, isTv: isTv)
        }
    }

    // MARK: - 3. Bangumi 新番放送表

    func fetchBangumiCalendar(fallbackProxyUrl: String = "") async throws -> [BangumiCalendarDay] {
        var candidates = AppEndpoints.Bangumi.calendarURLs
        if !fallbackProxyUrl.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            candidates.append(contentsOf: AppEndpoints.Bangumi.calendarURLs.map { HTTPClient.applyProxyTemplate(fallbackProxyUrl, targetUrl: $0) })
        }
        var lastError: Error?
        for cand in candidates {
            guard let url = URL(string: cand) else { continue }
            do {
                let (data, _) = try await http.getData(url: url, userAgent: AppEndpoints.projectUserAgent)
                guard let arr = try JSONSerialization.jsonObject(with: data) as? [[String: Any]] else { continue }
                let days: [BangumiCalendarDay] = arr.compactMap { dayObj in
                    guard let weekdayObj = dayObj["weekday"] as? [String: Any],
                          let weekdayId = weekdayObj["id"] as? Int,
                          let itemsArr = dayObj["items"] as? [[String: Any]] else { return nil }
                    let items: [RecommendItem] = itemsArr.compactMap { item in
                        let cn = (item["name_cn"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
                        let raw = (item["name"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
                        let title = (cn?.isEmpty == false ? cn! : (raw ?? ""))
                        guard !title.isEmpty else { return nil }
                        let id = (item["id"] as? Int).map(String.init) ?? title
                        let images = item["images"] as? [String: Any]
                        let cover = ((images?["large"] as? String) ?? (images?["common"] as? String) ?? (images?["medium"] as? String) ?? "")
                            .replacingOccurrences(of: "http://", with: "https://")
                        guard !cover.isEmpty else { return nil }
                        let score = ((item["rating"] as? [String: Any])?["score"] as? Double)
                        let rating = (score ?? 0) > 0 ? String(format: "%.1f", score!) : nil
                        return RecommendItem(id: id, title: title, cover: cover, rating: rating, isTv: true)
                    }
                    return BangumiCalendarDay(weekday: weekdayId, items: items)
                }
                if !days.isEmpty { return days }
            } catch {
                lastError = error
            }
        }
        throw lastError ?? URLError(.cannotLoadFromNetwork)
    }

    // MARK: - 4. 红果短剧 4 大官方热播榜（SSR HTML 解析 + 分页 TOP 100）

    func fetchHongguoRankList(rankSlug: String = "hot-drama", page: Int = 1) async throws -> [RecommendItem] {
        let validSlugs: Set<String> = ["hot-drama", "hot-real-drama", "hot-comic-drama", "hot-ai-drama"]
        let safeSlug = validSlugs.contains(rankSlug) ? rankSlug : "hot-drama"
        let safePage = min(max(page, 1), 5)
        let urlStr = safePage <= 1
            ? "\(AppEndpoints.HongguoRank.baseURL)/rank/\(safeSlug)"
            : "\(AppEndpoints.HongguoRank.baseURL)/rank/\(safeSlug)?page=\(safePage)"
        guard let url = URL(string: urlStr) else { throw HTTPError.invalidURL(urlStr) }
        let html = try await http.getString(
            url: url,
            userAgent: AppEndpoints.desktopWebUserAgent,
            referer: AppEndpoints.HongguoRank.referer,
            headers: ["Accept-Language": "zh-CN,zh;q=0.9"]
        )
        return Self.parseHongguoRankHtml(html)
    }

    static func parseHongguoRankHtml(_ html: String) -> [RecommendItem] {
        let articlePattern = #"<article[^>]*aria-labelledby="rank-title-(\d+)"[^>]*>([\s\S]*?)</article>"#
        guard let articleRegex = try? NSRegularExpression(pattern: articlePattern) else { return [] }
        let imgRegex = try? NSRegularExpression(pattern: #"<img[^>]+src="([^"]+)""#)
        let srcSetRegex = try? NSRegularExpression(pattern: #"<source[^>]+srcSet="([^"]+)""#)
        let scoreRegex = try? NSRegularExpression(pattern: #"(\d+(?:\.\d+)?)分"#)

        let nsHtml = html as NSString
        let matches = articleRegex.matches(in: html, range: NSRange(location: 0, length: nsHtml.length))
        var seen = Set<String>()
        var result: [RecommendItem] = []

        for m in matches where m.numberOfRanges >= 3 {
            let seriesId = nsHtml.substring(with: m.range(at: 1)).trimmingCharacters(in: .whitespaces)
            guard !seriesId.isEmpty, seen.insert(seriesId).inserted else { continue }
            let body = nsHtml.substring(with: m.range(at: 2))
            let nsBody = body as NSString
            let bodyRange = NSRange(location: 0, length: nsBody.length)

            let titlePattern = "id=\"rank-title-\(NSRegularExpression.escapedPattern(for: seriesId))\"[^>]*>([^<]+)<"
            guard let titleRegex = try? NSRegularExpression(pattern: titlePattern),
                  let titleMatch = titleRegex.firstMatch(in: body, range: bodyRange),
                  titleMatch.numberOfRanges >= 2 else { continue }
            let title = decodeHtmlEntities(nsBody.substring(with: titleMatch.range(at: 1)).trimmingCharacters(in: .whitespacesAndNewlines))
            guard !title.isEmpty else { continue }

            let rawCover: String
            if let im = imgRegex?.firstMatch(in: body, range: bodyRange), im.numberOfRanges >= 2 {
                rawCover = nsBody.substring(with: im.range(at: 1))
            } else if let sm = srcSetRegex?.firstMatch(in: body, range: bodyRange), sm.numberOfRanges >= 2 {
                rawCover = nsBody.substring(with: sm.range(at: 1))
            } else {
                rawCover = ""
            }
            let cover = decodeHtmlEntities(rawCover).trimmingCharacters(in: .whitespacesAndNewlines)

            var rating: String? = nil
            if let rm = scoreRegex?.firstMatch(in: body, range: bodyRange), rm.numberOfRanges >= 2,
               let val = Double(nsBody.substring(with: rm.range(at: 1))), val >= 0.1, val <= 10.0 {
                rating = String(format: "%.1f", val)
            }
            result.append(RecommendItem(id: seriesId, title: title, cover: cover, rating: rating, isTv: true))
        }
        return result
    }

    // MARK: - 5. 黄果短剧榜单（dx150-edge-v1 + AES 封面标记）

    func fetchHgRankList(rankId: String = "hot", page: Int = 1, pageSize: Int = 20) async throws -> [RecommendItem] {
        let safePage = max(1, page)
        let safeSize = min(max(pageSize, 10), 40)
        let path: String
        switch rankId {
        case "recommend": path = "/api/ranks/recommend"
        case "potential": path = "/api/ranks/potential"
        case "videos_hot": path = "/api/videos?page=\(safePage)&size=\(safeSize)&sort=hot"
        case "videos_new": path = "/api/videos?page=\(safePage)&size=\(safeSize)&sort=new"
        default: path = "/api/ranks/hot"
        }

        let payload: [String: String] = ["method": "GET", "path": path, "body": "", "content_type": ""]
        let payloadData = try JSONSerialization.data(withJSONObject: payload)

        lock.lock()
        let active = activeHgOrigin
        lock.unlock()

        var origins = AppEndpoints.HgRank.origins
        if let active, origins.contains(active) {
            origins = [active] + origins.filter { $0 != active }
        }

        var lastErr: Error?
        for origin in origins {
            for endpointPath in ["/api/public/request", "/api/edge/request"] {
                guard let url = URL(string: "\(origin)\(endpointPath)") else { continue }
                var req = URLRequest(url: url)
                req.httpMethod = "POST"
                req.httpBody = payloadData
                req.setValue("application/json", forHTTPHeaderField: "Content-Type")
                req.setValue("application/json", forHTTPHeaderField: "Accept")
                req.setValue(AppEndpoints.desktopWebUserAgent, forHTTPHeaderField: "User-Agent")
                req.setValue("\(origin)/", forHTTPHeaderField: "Referer")
                req.setValue("1", forHTTPHeaderField: "X-HG-Public-JSON")
                do {
                    let (data, resp) = try await URLSession.shared.data(for: req)
                    guard let httpResp = resp as? HTTPURLResponse, (200..<300).contains(httpResp.statusCode) else { continue }
                    let text = String(data: data, encoding: .utf8) ?? ""
                    let items = Self.parseHgRankItems(text, origin: origin)
                    if !items.isEmpty || safePage > 1 {
                        lock.lock()
                        activeHgOrigin = origin
                        lock.unlock()
                        return items
                    }
                } catch {
                    lastErr = error
                }
            }
        }
        throw lastErr ?? NSError(domain: "RecommendationApiClient", code: -2, userInfo: [NSLocalizedDescriptionKey: "黄果榜单加载失败"])
    }

    static func parseHgRankItems(_ rawJson: String, origin: String) -> [RecommendItem] {
        guard let data = rawJson.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return [] }
        let dataObj = (root["data"] as? [String: Any]) ?? root
        guard let arr = dataObj["items"] as? [[String: Any]] else { return [] }
        let frag = AppEndpoints.HgRank.imgAesFragment

        return arr.compactMap { obj in
            guard let title = (obj["title"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines), !title.isEmpty else { return nil }
            let rawId = obj["video_id"] ?? obj["id"]
            let id = (rawId as? String) ?? (rawId as? Int).map(String.init) ?? title
            let rawCover = (obj["cover"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            let fullCover: String
            if rawCover.isEmpty { fullCover = "" }
            else if rawCover.hasPrefix("//") { fullCover = "https:\(rawCover)" }
            else if rawCover.hasPrefix("/") { fullCover = "\(origin)\(rawCover)" }
            else { fullCover = rawCover }
            let taggedCover = (fullCover.lowercased().hasPrefix("http") && !fullCover.contains("#\(frag)"))
                ? "\(fullCover)#\(frag)"
                : fullCover
            let score = (obj["score"] as? Double).flatMap { $0 > 0 ? String(format: "%.1f", $0) : nil }
            let epCount = (obj["episode_count"] as? Int) ?? 0
            return RecommendItem(id: id, title: title, cover: taggedCover, rating: score, isTv: epCount > 1)
        }
    }

    // MARK: - 6. JavRanking 简体榜单（12 小时缓存）

    func fetchJavRankingList(tabId: String = "all", offset: Int = 0, limit: Int = 24) async throws -> [RecommendItem] {
        let buckets = try await loadOrRefreshJavRankingBuckets()
        let full = buckets[tabId] ?? buckets["all"] ?? []
        let start = max(0, offset)
        guard start < full.count else { return [] }
        let end = min(full.count, start + min(max(limit, 10), 50))
        return Array(full[start..<end])
    }

    private func loadOrRefreshJavRankingBuckets() async throws -> [String: [RecommendItem]] {
        let ttl: TimeInterval = 12 * 3600
        lock.lock()
        let cached = javRankingCache
        lock.unlock()

        if let cached, Date().timeIntervalSince(cached.fetchedAt) < ttl {
            return cached.buckets
        }

        let remoteRevision = await fetchJavRankingRevision()
        if let cached, let rev = remoteRevision, !rev.isEmpty, rev == cached.revision {
            lock.lock()
            javRankingCache = JavRankingSnapshot(revision: rev, fetchedAt: Date(), buckets: cached.buckets)
            lock.unlock()
            return cached.buckets
        }

        guard let url = URL(string: AppEndpoints.JavRanking.indexURL) else {
            throw HTTPError.invalidURL(AppEndpoints.JavRanking.indexURL)
        }
        let (data, _) = try await http.getData(url: url, userAgent: AppEndpoints.desktopWebUserAgent)
        let buckets = Self.parseJavRankingIndex(data: data)
        lock.lock()
        javRankingCache = JavRankingSnapshot(revision: remoteRevision ?? "", fetchedAt: Date(), buckets: buckets)
        lock.unlock()
        return buckets
    }

    private func fetchJavRankingRevision() async -> String? {
        guard let url = URL(string: AppEndpoints.JavRanking.manifestURL),
              let (data, _) = try? await http.getData(url: url, userAgent: AppEndpoints.desktopWebUserAgent),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return nil
        }
        return (obj["revision"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    static func parseJavRankingIndex(data: Data, recentCutoffOverride: String? = nil) -> [String: [RecommendItem]] {
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let videos = root["videos"] as? [[Any]] else {
            return [:]
        }

        let cutoff: String
        if let override = recentCutoffOverride {
            cutoff = override
        } else {
            let cal = Calendar.current
            let past = cal.date(byAdding: .month, value: -12, to: Date()) ?? Date()
            let fmt = DateFormatter()
            fmt.dateFormat = "yyyy-MM-dd"
            cutoff = fmt.string(from: past)
        }

        struct Candidate {
            let id: Int64
            let code: String
            let title: String
            let score: Int
            let scope: Int
            let cover: String
            let date: String
            let rank: Int
            let firstActor: String
        }

        var all: [Candidate] = []
        var recent: [Candidate] = []
        var censored: [Candidate] = []
        var uncensored: [Candidate] = []
        var fc2: [Candidate] = []
        var western: [Candidate] = []

        for tuple in videos where tuple.count >= 9 {
            let id = (tuple[0] as? Int64) ?? Int64((tuple[0] as? Int) ?? 0)
            let code = ((tuple[1] as? String) ?? "").trimmingCharacters(in: .whitespaces)
            let title = ((tuple[2] as? String) ?? "").trimmingCharacters(in: .whitespaces)
            let score = (tuple[3] as? Int) ?? 0
            let scope = (tuple[4] as? Int) ?? -1
            let rank = (tuple[8] as? Int) ?? 0
            guard id > 0, rank > 0, (!code.isEmpty || !title.isEmpty) else { continue }

            let cover: String
            if let s = tuple[5] as? String, s.lowercased().hasPrefix("http") {
                cover = s
            } else if (tuple[5] as? Int) == 1 {
                cover = "\(AppEndpoints.JavRanking.coverWebpPrefix)\(id).webp"
            } else {
                continue
            }

            let date = ((tuple[6] as? String) ?? "").trimmingCharacters(in: .whitespaces)
            var firstActor = ""
            if tuple.count >= 10, let actors = tuple[9] as? [[Any]] {
                for a in actors where a.count >= 2 {
                    if let name = a[1] as? String, !name.isEmpty, name != "其他" {
                        firstActor = name
                        break
                    }
                }
            }

            let cand = Candidate(id: id, code: code, title: title, score: score, scope: scope, cover: cover, date: date, rank: rank, firstActor: firstActor)
            all.append(cand)
            if date.count >= 10, date >= cutoff { recent.append(cand) }
            switch scope {
            case 0: censored.append(cand)
            case 1: uncensored.append(cand)
            case 2: fc2.append(cand)
            case 3: western.append(cand)
            default: break
            }
        }

        func toItems(_ list: [Candidate]) -> [RecommendItem] {
            list.sorted { a, b in a.rank != b.rank ? a.rank < b.rank : a.score > b.score }
                .prefix(100)
                .map { c in
                    let label: String
                    if !c.code.isEmpty && !c.firstActor.isEmpty { label = "\(c.code) \(c.firstActor)" }
                    else if !c.code.isEmpty && !c.title.isEmpty { label = "\(c.code) \(c.title)" }
                    else if !c.code.isEmpty { label = c.code }
                    else { label = c.title }
                    return RecommendItem(
                        id: "jr_\(c.id)",
                        title: label,
                        cover: c.cover,
                        rating: c.score > 0 ? "\(c.score)" : nil,
                        isTv: false,
                        searchKeyword: c.code.isEmpty ? c.title : c.code
                    )
                }
        }

        return [
            "all": toItems(all),
            "recent": toItems(recent),
            "censored": toItems(censored),
            "uncensored": toItems(uncensored),
            "fc2": toItems(fc2),
            "western": toItems(western),
        ]
    }

    // MARK: - 7. JavBus 公开目录

    func fetchJavBusList(tabId: String = "censored") async throws -> [RecommendItem] {
        let urlStr = tabId == "uncensored" ? "\(AppEndpoints.JavBus.baseURL)/uncensored" : "\(AppEndpoints.JavBus.baseURL)/"
        guard let url = URL(string: urlStr) else { throw HTTPError.invalidURL(urlStr) }
        let html = try await http.getString(
            url: url,
            userAgent: AppEndpoints.desktopWebUserAgent,
            referer: AppEndpoints.JavBus.referer,
            headers: ["Accept-Language": "zh-CN,zh;q=0.9", "Cookie": "existmag=all"]
        )
        return Self.parseJavBusHtml(html)
    }

    static func parseJavBusHtml(_ html: String) -> [RecommendItem] {
        let boxPattern = #"<a\s+class="movie-box"[^>]*href="([^"]+)"[^>]*>([\s\S]*?)</a>"#
        guard let boxRegex = try? NSRegularExpression(pattern: boxPattern) else { return [] }
        let imgRegex = try? NSRegularExpression(pattern: #"<img[^>]+src="([^"]+)"[^>]*title="([^"]*)""#)
        let imgFallbackRegex = try? NSRegularExpression(pattern: #"<img[^>]+src="([^"]+)""#)
        let dateRegex = try? NSRegularExpression(pattern: #"<date>([^<]+)</date>"#)

        let nsHtml = html as NSString
        var seen = Set<String>()
        var result: [RecommendItem] = []

        for m in boxRegex.matches(in: html, range: NSRange(location: 0, length: nsHtml.length)) where m.numberOfRanges >= 3 {
            let href = nsHtml.substring(with: m.range(at: 1)).trimmingCharacters(in: .whitespaces)
            let body = nsHtml.substring(with: m.range(at: 2))
            let nsBody = body as NSString
            let bodyRange = NSRange(location: 0, length: nsBody.length)

            let dates = (dateRegex?.matches(in: body, range: bodyRange) ?? []).compactMap { dm -> String? in
                guard dm.numberOfRanges >= 2 else { return nil }
                return nsBody.substring(with: dm.range(at: 1)).trimmingCharacters(in: .whitespaces)
            }
            let fallbackCode = href.trimmingCharacters(in: CharacterSet(charactersIn: "/")).components(separatedBy: "/").last ?? ""
            let code = (dates.first?.isEmpty == false ? dates.first! : fallbackCode)
            guard !code.isEmpty, seen.insert(code).inserted else { continue }

            var rawSrc = ""
            var rawTitle = ""
            if let im = imgRegex?.firstMatch(in: body, range: bodyRange), im.numberOfRanges >= 3 {
                rawSrc = nsBody.substring(with: im.range(at: 1)).trimmingCharacters(in: .whitespaces)
                rawTitle = decodeHtmlEntities(nsBody.substring(with: im.range(at: 2)).trimmingCharacters(in: .whitespaces))
            } else if let fm = imgFallbackRegex?.firstMatch(in: body, range: bodyRange), fm.numberOfRanges >= 2 {
                rawSrc = nsBody.substring(with: fm.range(at: 1)).trimmingCharacters(in: .whitespaces)
            }

            let cover: String
            if rawSrc.isEmpty { cover = "" }
            else if rawSrc.lowercased().hasPrefix("http") { cover = rawSrc }
            else if rawSrc.hasPrefix("//") { cover = "https:\(rawSrc)" }
            else if rawSrc.hasPrefix("/") { cover = "\(AppEndpoints.JavBus.baseURL)\(rawSrc)" }
            else { cover = "\(AppEndpoints.JavBus.baseURL)/\(rawSrc)" }

            let dateBadge = dates.count > 1 && dates[1].count >= 7 ? String(dates[1].prefix(10)) : nil
            let displayTitle = rawTitle.isEmpty ? code : "\(code) \(rawTitle)"
            result.append(RecommendItem(id: "jb_\(code)", title: displayTitle, cover: cover, rating: dateBadge, isTv: false, searchKeyword: code))
        }
        return result
    }

    static func decodeHtmlEntities(_ input: String) -> String {
        guard input.contains("&") else { return input }
        return input
            .replacingOccurrences(of: "&amp;", with: "&")
            .replacingOccurrences(of: "&quot;", with: "\"")
            .replacingOccurrences(of: "&#39;", with: "'")
            .replacingOccurrences(of: "&#x27;", with: "'")
            .replacingOccurrences(of: "&lt;", with: "<")
            .replacingOccurrences(of: "&gt;", with: ">")
            .replacingOccurrences(of: "&nbsp;", with: " ")
    }
}
