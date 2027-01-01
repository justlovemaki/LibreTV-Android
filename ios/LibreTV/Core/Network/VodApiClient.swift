import Foundation

/// 并发 Apple CMS V10 点播搜索（流式返回）、拼音联想、源可用性测活与全线路详情抓取客户端。
final class VodApiClient: Sendable {
    private let http: HTTPClient

    init(http: HTTPClient = .shared) {
        self.http = http
    }

    struct SearchStreamChunk: Sendable {
        let sourceKey: String
        let items: [SearchResultItem]
    }

    /// 流式并发跨源搜索：每个源返回后立刻产出，无需等待慢源
    func searchStream(keyword: String, sources: [SourceConfig]) -> AsyncStream<SearchStreamChunk> {
        let trimmed = keyword.trimmingCharacters(in: .whitespacesAndNewlines)
        let activeSources = sources.filter { !$0.isSpider }
        return AsyncStream { continuation in
            let task = Task {
                guard !trimmed.isEmpty, !activeSources.isEmpty else {
                    continuation.finish()
                    return
                }
                await withTaskGroup(of: SearchStreamChunk.self) { group in
                    for source in activeSources {
                        group.addTask {
                            let list = (try? await self.searchSingleSource(keyword: trimmed, source: source)) ?? []
                            return SearchStreamChunk(sourceKey: source.key, items: list)
                        }
                    }
                    for await chunk in group {
                        continuation.yield(chunk)
                    }
                }
                continuation.finish()
            }
            continuation.onTermination = { _ in task.cancel() }
        }
    }

    func searchAcrossSources(keyword: String, sources: [SourceConfig]) async -> [SearchResultItem] {
        var combined: [SearchResultItem] = []
        for await chunk in searchStream(keyword: keyword, sources: sources) {
            combined.append(contentsOf: chunk.items)
        }
        return combined
    }

    func searchSingleSource(keyword: String, source: SourceConfig) async throws -> [SearchResultItem] {
        guard var components = URLComponents(string: source.url) else {
            throw HTTPError.invalidURL(source.url)
        }
        var items = components.queryItems ?? []
        items.append(URLQueryItem(name: "ac", value: "videolist"))
        items.append(URLQueryItem(name: "wd", value: keyword))
        components.queryItems = items
        guard let url = components.url else { throw HTTPError.invalidURL(source.url) }

        let (data, _) = try await http.getData(url: url, userAgent: AppEndpoints.tvboxUserAgent)
        guard let json = try JSONSerialization.jsonObject(with: data) as? [String: Any],
              let list = json["list"] as? [[String: Any]] else {
            return []
        }

        return list.compactMap { row in
            let rawId = row["vod_id"]
            let vodId = (rawId as? String) ?? (rawId as? Int).map(String.init) ?? ""
            let name = (row["vod_name"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            guard !vodId.isEmpty, !name.isEmpty else { return nil }
            return SearchResultItem(
                vodId: vodId,
                name: name,
                pic: row["vod_pic"] as? String,
                typeName: row["type_name"] as? String,
                year: row["vod_year"] as? String,
                remarks: row["vod_remarks"] as? String,
                sourceName: source.name,
                sourceKey: source.key,
                sourceUrl: source.url
            )
        }
    }

    /// 点播源可用性测活（与 LibreTV Web / Android 一致：校验 `ac=videolist&wd=test`）
    func probeSourceHealth(_ source: SourceConfig) async -> SourceHealthResult {
        if source.isSpider {
            return SourceHealthResult(status: .dead, message: "iOS 暂不支持直跑 JAR 爬虫")
        }
        let start = Date()
        do {
            let items = try await searchSingleSource(keyword: "test", source: source)
            let ms = max(1, Int(Date().timeIntervalSince(start) * 1000))
            return SourceHealthResult(status: .alive, latencyMs: ms, hitCount: items.count, message: "\(ms)ms")
        } catch {
            let ms = max(1, Int(Date().timeIntervalSince(start) * 1000))
            return SourceHealthResult(status: .dead, latencyMs: ms, hitCount: 0, message: error.localizedDescription)
        }
    }

    func fetchDetail(vodId: String, source: SourceConfig) async throws -> VodDetail {
        guard var components = URLComponents(string: source.url) else {
            throw HTTPError.invalidURL(source.url)
        }
        var items = components.queryItems ?? []
        items.append(URLQueryItem(name: "ac", value: "detail"))
        items.append(URLQueryItem(name: "ids", value: vodId))
        components.queryItems = items
        guard let url = components.url else { throw HTTPError.invalidURL(source.url) }

        let (data, _) = try await http.getData(url: url, userAgent: AppEndpoints.tvboxUserAgent)
        guard let json = try JSONSerialization.jsonObject(with: data) as? [String: Any],
              let list = json["list"] as? [[String: Any]],
              let row = list.first else {
            throw NSError(domain: "VodApiClient", code: -2, userInfo: [NSLocalizedDescriptionKey: "未获取到影片详情"])
        }

        let routes = CmsAndM3uParser.parseCmsPlayRoutes(
            playFrom: row["vod_play_from"] as? String,
            playUrl: row["vod_play_url"] as? String
        )

        return VodDetail(
            vodId: vodId,
            title: (row["vod_name"] as? String) ?? "",
            cover: row["vod_pic"] as? String,
            description: (row["vod_content"] as? String) ?? (row["vod_blurb"] as? String),
            year: row["vod_year"] as? String,
            area: row["vod_area"] as? String,
            typeName: row["type_name"] as? String,
            director: row["vod_director"] as? String,
            actors: row["vod_actor"] as? String,
            remarks: row["vod_remarks"] as? String,
            sourceKey: source.key,
            sourceName: source.name,
            routes: routes,
            selectedRouteIndex: 0
        )
    }

    /// 拼音/关键词在线搜索联想（并发请求爱奇艺 + B站）
    func fetchSearchSuggestions(_ keyword: String) async -> [String] {
        let q = keyword.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty, let encoded = q.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) else {
            return []
        }

        async let iqiyi: [String] = {
            guard let url = URL(string: "\(AppEndpoints.SearchSuggest.iqiyiPrefix)\(encoded)"),
                  let (data, _) = try? await self.http.getData(url: url, userAgent: AppEndpoints.webUserAgent),
                  let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let arr = obj["data"] as? [[String: Any]] else { return [] }
            return arr.compactMap { ($0["name"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) }
        }()

        async let bili: [String] = {
            guard let url = URL(string: "\(AppEndpoints.SearchSuggest.bilibiliPrefix)\(encoded)"),
                  let (data, _) = try? await self.http.getData(url: url, userAgent: AppEndpoints.webUserAgent),
                  let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let result = obj["result"] as? [String: Any],
                  let tags = result["tag"] as? [[String: Any]] else { return [] }
            return tags.compactMap { ($0["value"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) }
        }()

        let merged = await iqiyi + bili
        var seen = Set<String>()
        return merged.filter { !$0.isEmpty && seen.insert($0).inserted }.prefix(10).map { $0 }
    }
}
