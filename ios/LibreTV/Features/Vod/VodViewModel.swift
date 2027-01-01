import Foundation

@MainActor
final class VodViewModel: ObservableObject {
    // 搜索状态
    @Published var query: String = ""
    @Published var selectedSourceKey: String? = nil
    @Published var searchedScopeKey: String? = nil
    @Published var resolvedFromPinyin: String? = nil
    @Published var suggestions: [String] = []
    @Published var results: [SearchResultItem] = []
    @Published var isSearching: Bool = false
    @Published var statusText: String = "支持中文或拼音首字母缩写搜索（如 qyn → 庆余年）"

    // 详情、多源测速与弹幕状态
    @Published var activeDetail: VodDetail?
    @Published var isLoadingDetail: Bool = false
    @Published var speedOutcomes: [String: VodSourceSpeedOutcome] = [:]
    @Published var isSpeedTesting: Bool = false
    @Published var speedProgressText: String = ""
    @Published var danmakuItems: [DanmakuItem] = []
    @Published var danmakuPlatformLabel: String? = nil

    private let api = VodApiClient()
    private let speedTester = VodSpeedTester()
    private var searchTask: Task<Void, Never>?
    private var suggestTask: Task<Void, Never>?
    private var speedTask: Task<Void, Never>?
    private var danmakuTask: Task<Void, Never>?
    private var detailCache: [String: VodDetail] = [:]

    var aggregatedGroups: [VodGroup] {
        let filtered: [SearchResultItem]
        if let selectedSourceKey {
            filtered = results.filter { $0.sourceKey == selectedSourceKey }
        } else {
            filtered = results
        }
        return VodAggregator.aggregate(filtered, keyword: query)
    }

    var allGroupCount: Int {
        VodAggregator.aggregate(results, keyword: query).count
    }

    var hitCountsBySource: [String: Int] {
        Dictionary(grouping: results, by: \.sourceKey).mapValues(\.count)
    }

    func updateSuggestions(for raw: String, localHistory: [String], localFavorites: [String]) {
        suggestTask?.cancel()
        let q = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else {
            suggestions = []
            return
        }
        let localHits = (localHistory + localFavorites).filter { PinyinMatcher.matches(title: $0, query: q) }
        suggestions = Array(NSOrderedSet(array: localHits).compactMap { $0 as? String }.prefix(6))

        suggestTask = Task {
            try? await Task.sleep(nanoseconds: 220_000_000)
            guard !Task.isCancelled else { return }
            let remote = await api.fetchSearchSuggestions(q)
            guard !Task.isCancelled else { return }
            var merged: [String] = []
            var seen = Set<String>()
            for s in (localHits + remote) where seen.insert(s).inserted {
                merged.append(s)
            }
            suggestions = Array(merged.prefix(10))
        }
    }

    func clearSearch() {
        searchTask?.cancel()
        suggestTask?.cancel()
        query = ""
        results = []
        suggestions = []
        resolvedFromPinyin = nil
        searchedScopeKey = nil
        isSearching = false
        statusText = "支持中文或拼音首字母缩写搜索（如 qyn → 庆余年）"
    }

    func isLikelyPinyinAbbreviation(_ text: String) -> Bool {
        text.count >= 2 && text.count <= 12 && text.allSatisfy { ($0 >= "a" && $0 <= "z") || ($0 >= "A" && $0 <= "Z") }
    }

    func search(keyword: String? = nil, forceRaw: Bool = false, sources: [SourceConfig]) {
        searchTask?.cancel()
        suggestTask?.cancel()

        let rawKw = (keyword ?? query).trimmingCharacters(in: .whitespacesAndNewlines)
        guard !rawKw.isEmpty else {
            clearSearch()
            return
        }

        let targetSources = selectedSourceKey.map { key in sources.filter { $0.key == key } } ?? sources
        guard !targetSources.isEmpty else {
            statusText = "暂无启用的点播源，请先在设置中启用或导入"
            return
        }

        let scopeKey = selectedSourceKey
        searchTask = Task {
            var kw = rawKw
            resolvedFromPinyin = nil
            isSearching = true
            results = []
            searchedScopeKey = scopeKey

            // TVBox 风格拼音缩写自动联想解析
            if !forceRaw && isLikelyPinyinAbbreviation(rawKw) {
                statusText = "正在按拼音缩写「\(rawKw)」联想影片..."
                let remote = await api.fetchSearchSuggestions(rawKw)
                if !remote.isEmpty { suggestions = remote }
                if let cjk = remote.first(where: { cand in
                    cand.unicodeScalars.contains(where: { $0.value >= 0x4E00 && $0.value <= 0x9FA5 }) &&
                        !cand.localizedCaseInsensitiveContains(rawKw)
                }) {
                    kw = cjk
                    resolvedFromPinyin = rawKw
                }
            }

            query = kw
            statusText = "正在并发搜索 \(targetSources.count) 个点播源..."

            var seenIds = Set<String>()
            var acc: [SearchResultItem] = []
            var responded = 0

            for await chunk in api.searchStream(keyword: kw, sources: targetSources) {
                if Task.isCancelled { return }
                responded += 1
                let relevant = VodAggregator.filterRelevant(chunk.items, keyword: kw)
                for item in relevant where seenIds.insert(item.id).inserted {
                    acc.append(item)
                }
                results = acc
                let groupCnt = VodAggregator.aggregate(acc, keyword: kw).count
                statusText = "已聚合 \(groupCnt) 部（\(acc.count) 个片源）· 进度 \(responded)/\(targetSources.count)"
            }

            isSearching = false
            let finalGroups = VodAggregator.aggregate(acc, keyword: kw).count
            statusText = acc.isEmpty ? "未找到与「\(kw)」相关的片源" : "共聚合 \(finalGroups) 部影片（\(acc.count) 个片源）"
        }
    }

    // MARK: - Detail & Speed Test

    func loadDetail(item: SearchResultItem, sources: [SourceConfig]) async -> VodDetail? {
        let vKey = speedTester.variantKey(item)
        if let cached = detailCache[vKey] {
            activeDetail = cached
            return cached
        }
        guard let source = sources.first(where: { $0.key == item.sourceKey }) ?? item.sourceUrl.map({
            SourceConfig(key: item.sourceKey, name: item.sourceName, url: $0)
        }) else { return nil }

        isLoadingDetail = true
        defer { isLoadingDetail = false }

        if let detail = try? await api.fetchDetail(vodId: item.vodId, source: source) {
            detailCache[vKey] = detail
            activeDetail = detail
            return detail
        }
        return nil
    }

    func selectRoute(index: Int, for item: SearchResultItem) {
        guard var detail = activeDetail, index >= 0 && index < detail.routes.count else { return }
        detail.selectedRouteIndex = index
        activeDetail = detail
        detailCache[speedTester.variantKey(item)] = detail
    }

    /// 并发测速片源：autoMode 默认仅测前 5 源（与 Android 一致），手动测速测全部源
    func runSpeedTest(
        variants: [SearchResultItem],
        allSources: [SourceConfig],
        episodeIndex: Int,
        autoMode: Bool,
        onAutoPickBest: ((SearchResultItem, VodDetail) -> Void)? = nil
    ) {
        speedTask?.cancel()
        let targets = autoMode ? Array(variants.prefix(5)) : variants
        guard targets.count > 1 else { return }

        isSpeedTesting = true
        speedProgressText = "测速中 0/\(targets.count)"

        speedTask = Task {
            var completed = 0
            var bestOutcome: VodSourceSpeedOutcome?
            for await outcome in speedTester.probeVariants(
                variants: targets,
                allSources: allSources,
                episodeIndex: episodeIndex,
                preloadedDetails: detailCache,
                forceRefresh: !autoMode
            ) {
                if Task.isCancelled { return }
                completed += 1
                speedOutcomes[outcome.variantKey] = outcome
                if let d = outcome.detail { detailCache[outcome.variantKey] = d }
                if outcome.ok {
                    if bestOutcome == nil || outcome.speedKBps > (bestOutcome?.speedKBps ?? -1) {
                        bestOutcome = outcome
                    }
                }
                speedProgressText = "测速中 \(completed)/\(targets.count)"
            }
            isSpeedTesting = false
            speedProgressText = ""

            if autoMode, let best = bestOutcome, let bestDetail = best.detail,
               let matchedVariant = targets.first(where: { speedTester.variantKey($0) == best.variantKey }) {
                onAutoPickBest?(matchedVariant, bestDetail)
            }
        }
    }

    func fastestVariant(in variants: [SearchResultItem]) -> (SearchResultItem, VodDetail)? {
        let okOutcomes = variants.compactMap { v -> (SearchResultItem, VodSourceSpeedOutcome)? in
            guard let o = speedOutcomes[speedTester.variantKey(v)], o.ok else { return nil }
            return (v, o)
        }
        guard let best = okOutcomes.max(by: { $0.1.speedKBps < $1.1.speedKBps }),
              let detail = best.1.detail ?? detailCache[best.1.variantKey] else { return nil }
        return (best.0, detail)
    }

    /// 后台自动发现同名影片的其余可用片源（从历史记录或追剧收藏进入单源详情时自动补全）
    func discoverAltVariants(for title: String, existing: [SearchResultItem], sources: [SourceConfig]) async -> [SearchResultItem] {
        let normTitle = VodAggregator.normalizeTitle(title)
        guard !normTitle.isEmpty else { return existing }
        let existingKeys = Set(existing.map(\.sourceKey))
        let candidates = sources.filter { !existingKeys.contains($0.key) && !$0.isSpider }
        guard !candidates.isEmpty else { return existing }

        let found = await api.searchAcrossSources(keyword: title, sources: candidates)
        let matched = found.filter { VodAggregator.normalizeTitle($0.name) == normTitle }
        var seen = Set(existing.map(\.id))
        var merged = existing
        for item in matched where seen.insert(item.id).inserted {
            merged.append(item)
        }
        return merged
    }

    func cancelDetailTasks() {
        speedTask?.cancel()
        danmakuTask?.cancel()
    }

    // MARK: - 5 平台原生弹幕加载

    func loadDanmaku(
        title: String,
        year: String?,
        typeName: String?,
        episodeName: String?,
        episodeIndex: Int,
        totalEpisodes: Int,
        startPositionMs: Int64
    ) {
        danmakuTask?.cancel()
        danmakuItems = []
        danmakuPlatformLabel = nil

        let q = NativeDanmakuEngine.Query(
            title: title,
            year: year,
            typeName: typeName,
            episodeName: episodeName,
            episodeIndex: episodeIndex,
            totalEpisodes: totalEpisodes,
            startPositionMs: startPositionMs
        )

        danmakuTask = Task {
            _ = await NativeDanmakuEngine.shared.loadDanmaku(query: q) { [weak self] label, items, _ in
                await MainActor.run {
                    guard let self, !Task.isCancelled else { return }
                    self.danmakuPlatformLabel = "\(label) · \(items.count)条"
                    self.danmakuItems = items
                }
            }
        }
    }
}
