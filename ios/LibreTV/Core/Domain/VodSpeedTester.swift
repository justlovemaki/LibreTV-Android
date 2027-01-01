import Foundation

/// 点播多片源并发真实带宽测速器（对齐 Android `VodSpeedTester.kt`）：
/// - 对片源拉取分集并解析首个真实视频分片（若为 M3U8 则下钻至首个媒体段），采样最多 256KB / 2.2s 计算真实吞吐 KB/s + 首包延迟；
/// - 内置 5 分钟内存缓存并复用已拉取的 `VodDetail`，切源时零重复请求。
final class VodSpeedTester: @unchecked Sendable {
    private let apiClient: VodApiClient
    private let session: URLSession
    private let maxSampleBytes = 256 * 1024
    private let maxSampleTimeSec: TimeInterval = 2.2
    private let cacheTTL: TimeInterval = 5 * 60

    private struct CacheEntry {
        let savedAt: Date
        let outcome: VodSourceSpeedOutcome
    }

    private var cache: [String: CacheEntry] = [:]
    private let lock = NSLock()

    init(apiClient: VodApiClient = VodApiClient()) {
        self.apiClient = apiClient
        let cfg = URLSessionConfiguration.ephemeral
        cfg.timeoutIntervalForRequest = 5
        cfg.timeoutIntervalForResource = 7
        self.session = URLSession(configuration: cfg)
    }

    func variantKey(_ item: SearchResultItem) -> String {
        "\(item.sourceKey)_\(item.vodId)"
    }

    func clearCache() {
        lock.lock()
        cache.removeAll()
        lock.unlock()
    }

    func cachedOutcome(for variantKey: String, episodeIndex: Int) -> VodSourceSpeedOutcome? {
        let key = "\(variantKey)#ep\(episodeIndex)"
        lock.lock()
        defer { lock.unlock() }
        guard let entry = cache[key] else { return nil }
        if Date().timeIntervalSince(entry.savedAt) > cacheTTL {
            cache.removeValue(forKey: key)
            return nil
        }
        return entry.outcome
    }

    private func saveCached(_ outcome: VodSourceSpeedOutcome, episodeIndex: Int) {
        let key = "\(outcome.variantKey)#ep\(episodeIndex)"
        lock.lock()
        cache[key] = CacheEntry(savedAt: Date(), outcome: outcome)
        lock.unlock()
    }

    /// 流式并发测速（限制并发度为 4）
    func probeVariants(
        variants: [SearchResultItem],
        allSources: [SourceConfig],
        episodeIndex: Int,
        preloadedDetails: [String: VodDetail] = [:],
        forceRefresh: Bool = false
    ) -> AsyncStream<VodSourceSpeedOutcome> {
        AsyncStream { continuation in
            let task = Task {
                await withTaskGroup(of: VodSourceSpeedOutcome.self) { group in
                    var iterator = variants.makeIterator()
                    let maxConcurrency = 4

                    func enqueueNext() {
                        guard let variant = iterator.next() else { return }
                        group.addTask {
                            let vKey = self.variantKey(variant)
                            if !forceRefresh, let hit = self.cachedOutcome(for: vKey, episodeIndex: episodeIndex) {
                                return hit
                            }
                            let outcome = await self.probeSingle(
                                variant: variant,
                                allSources: allSources,
                                episodeIndex: episodeIndex,
                                preloaded: preloadedDetails[vKey]
                            )
                            self.saveCached(outcome, episodeIndex: episodeIndex)
                            return outcome
                        }
                    }

                    for _ in 0..<min(maxConcurrency, variants.count) { enqueueNext() }
                    for await outcome in group {
                        continuation.yield(outcome)
                        enqueueNext()
                    }
                }
                continuation.finish()
            }
            continuation.onTermination = { _ in task.cancel() }
        }
    }

    private func probeSingle(
        variant: SearchResultItem,
        allSources: [SourceConfig],
        episodeIndex: Int,
        preloaded: VodDetail?
    ) async -> VodSourceSpeedOutcome {
        let vKey = variantKey(variant)
        let source = allSources.first(where: { $0.key == variant.sourceKey })
            ?? SourceConfig(key: variant.sourceKey, name: variant.sourceName, url: variant.sourceUrl ?? "")

        guard !source.url.isEmpty else {
            return VodSourceSpeedOutcome(variantKey: vKey, sourceName: variant.sourceName, ok: false, error: "缺少源地址")
        }
        if source.isSpider {
            return VodSourceSpeedOutcome(variantKey: vKey, sourceName: variant.sourceName, ok: false, error: "需桥接源")
        }

        let detail: VodDetail
        if let preloaded {
            detail = preloaded
        } else {
            do {
                detail = try await apiClient.fetchDetail(vodId: variant.vodId, source: source)
            } catch {
                return VodSourceSpeedOutcome(variantKey: vKey, sourceName: variant.sourceName, ok: false, error: "详情不可达")
            }
        }

        guard !detail.routes.isEmpty else {
            return VodSourceSpeedOutcome(variantKey: vKey, sourceName: variant.sourceName, ok: false, detail: detail, error: "无分集")
        }

        var bestOutcome: VodSourceSpeedOutcome?
        for (rIdx, route) in detail.routes.prefix(3).enumerated() {
            guard !route.episodes.isEmpty else { continue }
            let ep = route.episodes[min(max(0, episodeIndex), route.episodes.count - 1)]
            guard let url = URL(string: ep.url) else { continue }

            if let (latencyMs, speedKBps) = await sampleStreamSpeed(url: url) {
                var updatedDetail = detail
                updatedDetail.selectedRouteIndex = rIdx
                let cand = VodSourceSpeedOutcome(
                    variantKey: vKey,
                    sourceName: variant.sourceName,
                    ok: true,
                    latencyMs: latencyMs,
                    speedKBps: speedKBps,
                    bestRouteIndex: rIdx,
                    detail: updatedDetail
                )
                if bestOutcome == nil || cand.speedKBps > (bestOutcome?.speedKBps ?? -1) {
                    bestOutcome = cand
                }
            }
        }

        return bestOutcome ?? VodSourceSpeedOutcome(
            variantKey: vKey,
            sourceName: variant.sourceName,
            ok: false,
            detail: detail,
            error: "拉流超时"
        )
    }

    private func sampleStreamSpeed(url: URL) async -> (latencyMs: Int, speedKBps: Int)? {
        let start = Date()
        guard let targetURL = await resolveFirstMediaSegmentIfM3u8(url: url) else { return nil }
        let ttfbStart = Date()

        var req = URLRequest(url: targetURL)
        req.setValue(AppEndpoints.webUserAgent, forHTTPHeaderField: "User-Agent")
        if let scheme = targetURL.scheme, let host = targetURL.host {
            req.setValue("\(scheme)://\(host)/", forHTTPHeaderField: "Referer")
        }
        req.setValue("bytes=0-\(maxSampleBytes - 1)", forHTTPHeaderField: "Range")

        do {
            let (asyncBytes, response) = try await session.bytes(for: req)
            guard let http = response as? HTTPURLResponse, (200..<400).contains(http.statusCode) else { return nil }
            let latencyMs = max(1, Int(Date().timeIntervalSince(start) * 1000))
            var received = 0
            let downloadStart = Date()

            for try await _ in asyncBytes {
                received += 1
                if received >= maxSampleBytes || Date().timeIntervalSince(downloadStart) >= maxSampleTimeSec {
                    break
                }
            }
            guard received >= 1024 else { return (latencyMs, 0) }
            let elapsed = max(0.05, Date().timeIntervalSince(ttfbStart))
            let kbps = Int((Double(received) / 1024.0) / elapsed)
            return (latencyMs, kbps)
        } catch {
            return nil
        }
    }

    /// 若地址为 M3U8，最多下钻两层拿到首个真实媒体分片 URL（避免仅测文本清单造成虚高/误判）
    private func resolveFirstMediaSegmentIfM3u8(url: URL, depth: Int = 0) async -> URL? {
        guard depth < 2 else { return url }
        let lower = url.absoluteString.lowercased()
        guard lower.contains(".m3u8") || lower.contains("m3u8") else { return url }

        var req = URLRequest(url: url)
        req.setValue(AppEndpoints.webUserAgent, forHTTPHeaderField: "User-Agent")
        guard let (data, resp) = try? await session.data(for: req),
              let http = resp as? HTTPURLResponse,
              (200..<300).contains(http.statusCode),
              let text = String(data: data, encoding: .utf8),
              text.contains("#EXTM3U") else {
            return nil
        }

        let lines = text.components(separatedBy: .newlines).map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
        for line in lines where !line.isEmpty && !line.hasPrefix("#") {
            if let resolved = URL(string: line, relativeTo: url)?.absoluteURL {
                if resolved.absoluteString.lowercased().contains(".m3u8") {
                    return await resolveFirstMediaSegmentIfM3u8(url: resolved, depth: depth + 1)
                }
                return resolved
            }
        }
        return nil
    }
}
