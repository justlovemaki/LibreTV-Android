import Foundation

/// 追剧收藏协调器（对齐 Android `VodFavoritesCoordinator.kt`）：
/// - 一键批量并发检查追剧更新，计算新增集数与更新红点；
/// - 断源自动修复（Source Auto-Heal）：当原收藏片源不可达时自动跨源匹配同名可用源并直达断点续播。
@MainActor
final class VodFavoritesCoordinator: ObservableObject {
    @Published var isCheckingUpdates: Bool = false
    @Published var checkStatusText: String?

    private let api = VodApiClient()

    func checkAllUpdates(store: SettingsStore) async {
        guard !isCheckingUpdates, !store.vodFavorites.isEmpty else { return }
        isCheckingUpdates = true
        checkStatusText = "正在检查 \(store.vodFavorites.count) 部追剧更新..."
        defer { isCheckingUpdates = false }

        let allSources = store.allVodSources
        let snapshot = store.vodFavorites
        var updatedCount = 0

        for fav in snapshot {
            guard let source = allSources.first(where: { $0.key == fav.sourceKey }) ?? fav.sourceUrl.map({
                SourceConfig(key: fav.sourceKey, name: fav.sourceName, url: $0)
            }), !source.isSpider else { continue }

            if let detail = try? await api.fetchDetail(vodId: fav.vodId, source: source),
               !detail.episodes.isEmpty {
                let count = detail.episodes.count
                let latestName = detail.episodes.last?.name
                let nowMs = Int64(Date().timeIntervalSince1970 * 1000)

                if let idx = store.vodFavorites.firstIndex(where: { $0.id == fav.id }) {
                    let prevKnown = store.vodFavorites[idx].knownEpisodeCount
                    if prevKnown > 0 && count > prevKnown {
                        store.vodFavorites[idx].hasUpdate = true
                        store.vodFavorites[idx].newEpisodeCount = count - prevKnown
                        store.vodFavorites[idx].updatedAt = nowMs
                        updatedCount += 1
                    }
                    store.vodFavorites[idx].knownEpisodeCount = count
                    store.vodFavorites[idx].latestEpisodeName = latestName
                    store.vodFavorites[idx].remarks = detail.remarks ?? store.vodFavorites[idx].remarks
                    store.vodFavorites[idx].lastCheckedAt = nowMs
                }
            }
        }

        store.sortVodFavorites()
        store.saveVodFavorites()
        checkStatusText = updatedCount > 0 ? "发现 \(updatedCount) 部剧集有新更新" : "全部追剧已是最新"
    }

    /// 断源自动修复：优先验证原源；失效时跨源并发搜索同名影片返回健康聚合组
    func resolvePlayableGroup(for fav: VodFavoriteItem, store: SettingsStore) async -> VodGroup? {
        let allSources = store.allVodSources
        if let src = allSources.first(where: { $0.key == fav.sourceKey }) ?? fav.sourceUrl.map({
            SourceConfig(key: fav.sourceKey, name: fav.sourceName, url: $0)
        }), !src.isSpider,
           let detail = try? await api.fetchDetail(vodId: fav.vodId, source: src),
           !detail.episodes.isEmpty {
            let item = SearchResultItem(
                vodId: fav.vodId,
                name: fav.title,
                pic: fav.cover ?? detail.cover,
                remarks: detail.remarks ?? fav.remarks,
                sourceName: src.name,
                sourceKey: src.key,
                sourceUrl: src.url
            )
            return VodGroup(groupKey: VodAggregator.normalizeTitle(fav.title), primary: item, variants: [item])
        }

        // 原源失效 → 自动跨源搜索修复
        let hits = await api.searchAcrossSources(keyword: fav.title, sources: store.enabledVodSources)
        let groups = VodAggregator.aggregate(hits, keyword: fav.title)
        guard let best = groups.first else { return nil }

        // 自动更新收藏绑定到健康新源
        let norm = VodAggregator.normalizeTitle(fav.title)
        if let idx = store.vodFavorites.firstIndex(where: { VodAggregator.normalizeTitle($0.title) == norm }) {
            store.vodFavorites[idx].sourceKey = best.primary.sourceKey
            store.vodFavorites[idx].sourceName = best.primary.sourceName
            store.vodFavorites[idx].sourceUrl = best.primary.sourceUrl
            store.vodFavorites[idx].vodId = best.primary.vodId
            store.saveVodFavorites()
        }
        return best
    }
}
