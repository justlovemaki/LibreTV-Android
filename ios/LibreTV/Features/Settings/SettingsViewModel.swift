import Foundation

enum VodSourceFilterTab: String, CaseIterable, Identifiable {
    case all = "全部"
    case builtin = "内置"
    case enabled = "已启用"
    case disabled = "已停用"
    case dead = "失效"
    case adult = "18+"

    var id: String { rawValue }
}

@MainActor
final class SettingsViewModel: ObservableObject {
    @Published var sourceFilter: VodSourceFilterTab = .all
    @Published var sourceSearchQuery: String = ""
    @Published var subscriptionInput: String = ""
    @Published var statusBanner: String?
    @Published var isImporting: Bool = false

    @Published var healthResults: [String: SourceHealthResult] = [:]
    @Published var isBatchChecking: Bool = false
    @Published var batchProgressText: String = ""

    private let http = HTTPClient.shared
    private let vodApi = VodApiClient()
    private var batchTask: Task<Void, Never>?

    func importConfig(from input: String, into store: SettingsStore) async {
        let trimmed = input.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        isImporting = true
        statusBanner = nil
        defer { isImporting = false }

        do {
            let rawText: String
            if trimmed.hasPrefix("http://") || trimmed.hasPrefix("https://"), let url = URL(string: trimmed) {
                rawText = try await http.getString(url: url, userAgent: AppEndpoints.tvboxUserAgent)
            } else {
                rawText = trimmed
            }

            if rawText.uppercased().contains("#EXTM3U") || rawText.uppercased().contains("#EXTINF:") {
                let channels = CmsAndM3uParser.parseM3u(rawText)
                _ = store.saveLocalM3u(content: rawText, name: "导入 M3U (\(channels.count)台)")
                statusBanner = "已导入 M3U 直播源（共 \(channels.count) 个频道）"
                subscriptionInput = ""
                return
            }

            let bundle = try CmsAndM3uParser.parseSubscriptionJson(rawText)
            store.applyImportedBundle(bundle)
            var msg = "已导入 \(bundle.sources.count) 个点播源、\(bundle.liveSources.count) 个直播源"
            if bundle.skippedSpiderCount > 0 {
                msg += "（跳过 \(bundle.skippedSpiderCount) 个 TVBox JAR 爬虫源）"
            }
            statusBanner = msg
            subscriptionInput = ""
        } catch {
            statusBanner = "导入失败：\(error.localizedDescription)"
        }
    }

    func checkSingleSource(_ source: SourceConfig) {
        healthResults[source.key] = SourceHealthResult(status: .checking)
        Task {
            let res = await vodApi.probeSourceHealth(source)
            healthResults[source.key] = res
        }
    }

    func toggleBatchCheck(sources: [SourceConfig]) {
        if isBatchChecking {
            batchTask?.cancel()
            isBatchChecking = false
            batchProgressText = ""
            return
        }
        guard !sources.isEmpty else { return }
        isBatchChecking = true
        batchProgressText = "0/\(sources.count)"

        batchTask = Task {
            var done = 0
            for src in sources {
                if Task.isCancelled { break }
                healthResults[src.key] = SourceHealthResult(status: .checking)
                let res = await vodApi.probeSourceHealth(src)
                healthResults[src.key] = res
                done += 1
                batchProgressText = "\(done)/\(sources.count)"
            }
            isBatchChecking = false
            batchProgressText = ""
        }
    }

    func removeDeadCustomSources(from store: SettingsStore) -> Int {
        let deadKeys = Set(healthResults.filter { $0.value.status == .dead }.map(\.key))
        let removable = store.customVodSources.filter { deadKeys.contains($0.key) }
        for src in removable {
            store.deleteCustomVodSource(src.key)
            healthResults.removeValue(forKey: src.key)
        }
        return removable.count
    }

    func buildExportJson(store: SettingsStore) -> String {
        let selected = Set(store.allVodSources.map(\.key)).subtracting(store.disabledVodKeys)
        return (try? ConfigSyncManager.exportSettingsJson(
            config: store.config,
            customVodSources: store.customVodSources,
            selectedVodKeys: selected,
            customLiveSources: store.customLiveSources,
            liveFavorites: store.liveFavorites,
            watchHistory: store.watchHistory,
            vodFavorites: store.vodFavorites
        )) ?? "{}"
    }
}
