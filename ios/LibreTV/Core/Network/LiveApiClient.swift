import Foundation

/// IPTV 直播独立客户端（M3U 拉取含 GitHub/jsDelivr 镜像回退、XMLTV EPG 解析与并发流式测活）。
final class LiveApiClient: Sendable {
    private let http: HTTPClient
    private let probeSession: URLSession

    init(http: HTTPClient = .shared) {
        self.http = http
        let cfg = URLSessionConfiguration.ephemeral
        cfg.timeoutIntervalForRequest = 4.5
        cfg.timeoutIntervalForResource = 6.0
        self.probeSession = URLSession(configuration: cfg)
    }

    /// 拉取远程 M3U（自动处理 jsDelivr / raw.githubusercontent.com 镜像回退），同时提取 `#EXTM3U x-tvg-url` EPG 地址
    func fetchM3uPlaylist(urlString: String) async throws -> (channels: [LiveChannel], epgUrl: String?) {
        let candidates = buildMirrorCandidates(urlString)
        var lastError: Error?
        for cand in candidates {
            guard let url = URL(string: cand) else { continue }
            do {
                let raw = try await http.getString(url: url, userAgent: AppEndpoints.webUserAgent)
                let channels = CmsAndM3uParser.parseM3u(raw)
                if !channels.isEmpty {
                    let epg = extractHeaderEpgUrl(from: raw)
                    return (channels, epg)
                }
            } catch {
                lastError = error
            }
        }
        throw lastError ?? URLError(.cannotLoadFromNetwork)
    }

    /// 拉取并解析 XMLTV 节目单（3 小时内存缓存）
    func fetchEpgIndex(epgUrl: String) async -> XmltvLocalParser.XmltvIndex? {
        if let cached = XmltvLocalParser.shared.getCached(epgUrl) {
            return cached
        }
        for cand in buildMirrorCandidates(epgUrl) {
            guard let url = URL(string: cand),
                  let (data, _) = try? await http.getData(url: url, userAgent: AppEndpoints.projectUserAgent),
                  !data.isEmpty else { continue }
            let index = XmltvLocalParser.shared.parseAndCache(epgUrl: epgUrl, data: data)
            if !index.byExactId.isEmpty { return index }
        }
        return nil
    }

    /// 流式并发测活直播频道（限制并发 6 路，返回每个频道 URL 对应的延迟与可用状态）
    func probeChannels(_ channels: [LiveChannel]) -> AsyncStream<(url: String, result: LiveProbeResult)> {
        AsyncStream { continuation in
            let task = Task {
                await withTaskGroup(of: (String, LiveProbeResult).self) { group in
                    var iter = channels.makeIterator()
                    func enqueueNext() {
                        guard let ch = iter.next() else { return }
                        group.addTask {
                            let res = await self.probeSingleChannel(urlString: ch.url)
                            return (ch.url, res)
                        }
                    }
                    for _ in 0..<min(6, channels.count) { enqueueNext() }
                    for await pair in group {
                        continuation.yield(pair)
                        enqueueNext()
                    }
                }
                continuation.finish()
            }
            continuation.onTermination = { _ in task.cancel() }
        }
    }

    private func probeSingleChannel(urlString: String) async -> LiveProbeResult {
        guard let url = URL(string: urlString) else {
            return LiveProbeResult(ok: false, latencyMs: 0, statusCode: 0)
        }
        let start = Date()
        var req = URLRequest(url: url)
        req.httpMethod = "GET"
        req.setValue(AppEndpoints.webUserAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("bytes=0-1023", forHTTPHeaderField: "Range")

        do {
            let (bytes, response) = try await probeSession.bytes(for: req)
            let code = (response as? HTTPURLResponse)?.statusCode ?? 0
            let latency = max(1, Int(Date().timeIntervalSince(start) * 1000))
            guard (200..<400).contains(code) else {
                return LiveProbeResult(ok: false, latencyMs: latency, statusCode: code)
            }
            // 读取首字节确认流确实可达
            var gotByte = false
            for try await _ in bytes {
                gotByte = true
                break
            }
            return LiveProbeResult(ok: gotByte || code == 200 || code == 206, latencyMs: latency, statusCode: code)
        } catch {
            let latency = max(1, Int(Date().timeIntervalSince(start) * 1000))
            return LiveProbeResult(ok: false, latencyMs: latency, statusCode: 0)
        }
    }

    private func buildMirrorCandidates(_ rawUrl: String) -> [String] {
        var list = [rawUrl]
        guard let url = URL(string: rawUrl), let host = url.host?.lowercased() else { return list }
        if host == "raw.githubusercontent.com" {
            list.insert("\(AppEndpoints.GitHubMirror.rawProxyPrefix)\(rawUrl)", at: 0)
        } else if host == AppEndpoints.GitHubMirror.jsdelivrPrimaryHost || host.contains("jsdelivr.net") {
            for fb in AppEndpoints.GitHubMirror.jsdelivrFallbackHosts {
                var comp = URLComponents(url: url, resolvingAgainstBaseURL: false)
                comp?.host = fb
                if let u = comp?.string, !list.contains(u) { list.append(u) }
            }
        }
        return list
    }

    private func extractHeaderEpgUrl(from raw: String) -> String? {
        guard let firstLine = raw.components(separatedBy: .newlines).first(where: { $0.contains("#EXTM3U") }) else {
            return nil
        }
        let pattern = #"(?:x-tvg-url|url-tvg)="([^"]+)""#
        guard let regex = try? NSRegularExpression(pattern: pattern, options: [.caseInsensitive]),
              let m = regex.firstMatch(in: firstLine, range: NSRange(location: 0, length: (firstLine as NSString).length)),
              m.numberOfRanges >= 2 else { return nil }
        return (firstLine as NSString).substring(with: m.range(at: 1)).components(separatedBy: ",").first?.trimmingCharacters(in: .whitespaces)
    }
}
