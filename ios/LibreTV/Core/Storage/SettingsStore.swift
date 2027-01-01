import Foundation

/// 本地持久化存储（完整对齐 Android `SettingsStore.kt`：偏好、源排序、历史、追剧、跳过片头片尾、弹幕设置、直播收藏与上次频道）。
@MainActor
final class SettingsStore: ObservableObject {
    @Published var config: AppConfig = AppConfig()
    @Published var customVodSources: [SourceConfig] = []
    @Published var disabledVodKeys: Set<String> = []
    @Published var vodSourceOrder: [String] = []
    @Published var customLiveSources: [LiveSourceConfig] = []
    @Published var liveFavorites: Set<String> = []
    @Published var lastLiveChannelUrl: String = ""
    @Published var watchHistory: [WatchHistoryItem] = []
    @Published var vodFavorites: [VodFavoriteItem] = []
    @Published var searchHistory: [String] = []
    @Published var hotSearchTitles: [String] = []
    @Published var vodSkipIntros: [String: Int] = [:]
    @Published var vodSkipOutros: [String: Int] = [:]
    @Published var danmakuSettings: DanmakuSettings = DanmakuSettings()

    private let baseDirectory: URL
    private let localM3uDirectory: URL
    private let encoder = JSONEncoder()
    private let decoder = JSONDecoder()

    static let localM3uScheme = "local-m3u://"

    var allVodSources: [SourceConfig] {
        var seen = Set<String>()
        var combined: [SourceConfig] = []
        for src in (customVodSources + AppEndpoints.builtinVodSources) {
            let norm = src.url.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            if seen.insert(norm).inserted {
                combined.append(src)
            }
        }
        guard !vodSourceOrder.isEmpty else { return combined }
        let rankMap = Dictionary(uniqueKeysWithValues: vodSourceOrder.enumerated().map { ($1, $0) })
        return combined.sorted { a, b in
            (rankMap[a.key] ?? Int.max) < (rankMap[b.key] ?? Int.max)
        }
    }

    var enabledVodSources: [SourceConfig] {
        allVodSources.filter { !disabledVodKeys.contains($0.key) && (!config.filterAdult || !$0.isAdult) }
    }

    var allLiveSources: [LiveSourceConfig] {
        customLiveSources + AppEndpoints.builtinLiveSources
    }

    init() {
        let appSupport = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first!
        self.baseDirectory = appSupport.appendingPathComponent("LibreTV", isDirectory: true)
        self.localM3uDirectory = baseDirectory.appendingPathComponent("local_m3u", isDirectory: true)
        try? FileManager.default.createDirectory(at: baseDirectory, withIntermediateDirectories: true)
        try? FileManager.default.createDirectory(at: localM3uDirectory, withIntermediateDirectories: true)
        loadAll()
    }

    // MARK: - Persistence Triggers

    func saveConfig() { persist(config, file: "app_config.json") }
    func saveVodSources() { persist(customVodSources, file: "custom_vod_sources.json") }
    func saveDisabledVodKeys() { persist(Array(disabledVodKeys), file: "disabled_vod_keys.json") }
    func saveVodSourceOrder() { persist(vodSourceOrder, file: "vod_source_order.json") }
    func saveLiveSources() { persist(customLiveSources, file: "custom_live_sources.json") }
    func saveLiveFavorites() { persist(Array(liveFavorites), file: "live_favorites.json") }
    func saveLastLiveChannelUrl() { persist(lastLiveChannelUrl, file: "last_live_url.json") }
    func saveWatchHistory() { persist(watchHistory, file: "watch_history.json") }
    func saveVodFavorites() { persist(vodFavorites, file: "vod_favorites.json") }
    func saveSearchHistory() { persist(searchHistory, file: "search_history.json") }
    func saveSkipIntros() { persist(vodSkipIntros, file: "vod_skip_intros.json") }
    func saveSkipOutros() { persist(vodSkipOutros, file: "vod_skip_outros.json") }
    func saveDanmakuSettings() { persist(danmakuSettings, file: "danmaku_settings.json") }

    // MARK: - Local M3U Files

    func saveLocalM3u(content: String, name: String) -> LiveSourceConfig {
        let id = "local_\(Int(Date().timeIntervalSince1970))"
        let file = localM3uDirectory.appendingPathComponent("\(id).m3u")
        try? content.write(to: file, atomically: true, encoding: .utf8)
        let source = LiveSourceConfig(key: id, name: name, url: "\(Self.localM3uScheme)\(id).m3u", origin: "custom")
        customLiveSources.insert(source, at: 0)
        saveLiveSources()
        return source
    }

    func readLocalM3u(urlString: String) -> String? {
        guard urlString.hasPrefix(Self.localM3uScheme) else { return nil }
        let fileName = String(urlString.dropFirst(Self.localM3uScheme.count))
        let file = localM3uDirectory.appendingPathComponent(fileName)
        return try? String(contentsOf: file, encoding: .utf8)
    }

    func deleteLocalM3uIfNeeded(urlString: String) {
        guard urlString.hasPrefix(Self.localM3uScheme) else { return }
        let fileName = String(urlString.dropFirst(Self.localM3uScheme.count))
        try? FileManager.default.removeItem(at: localM3uDirectory.appendingPathComponent(fileName))
    }

    func addCustomLiveSource(name: String, url: String, epg: String? = nil) {
        let cleanUrl = url.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanUrl.isEmpty else { return }
        let cleanEpg = epg?.trimmingCharacters(in: .whitespacesAndNewlines)
        let source = LiveSourceConfig(
            key: "custom_live_\(Int(Date().timeIntervalSince1970))_\(abs(cleanUrl.hashValue))",
            name: name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? cleanUrl : name,
            url: cleanUrl,
            epg: (cleanEpg?.isEmpty == false) ? cleanEpg : nil,
            origin: "custom"
        )
        customLiveSources.insert(source, at: 0)
        saveLiveSources()
    }

    func deleteCustomLiveSource(_ key: String) {
        if let target = customLiveSources.first(where: { $0.key == key }) {
            deleteLocalM3uIfNeeded(urlString: target.url)
        }
        customLiveSources.removeAll { $0.key == key }
        saveLiveSources()
    }

    // MARK: - VOD Source Helpers

    func toggleVodSourceEnabled(_ key: String) {
        if disabledVodKeys.contains(key) { disabledVodKeys.remove(key) }
        else { disabledVodKeys.insert(key) }
        saveDisabledVodKeys()
    }

    func addCustomVodSource(name: String, url: String, isAdult: Bool) {
        let cleanUrl = url.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanUrl.isEmpty else { return }
        let item = SourceConfig(
            key: "custom_vod_\(Int(Date().timeIntervalSince1970))_\(abs(cleanUrl.hashValue))",
            name: name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? cleanUrl : name,
            url: cleanUrl,
            isAdult: isAdult,
            origin: "custom"
        )
        customVodSources.insert(item, at: 0)
        saveVodSources()
    }

    func deleteCustomVodSource(_ key: String) {
        customVodSources.removeAll { $0.key == key }
        disabledVodKeys.remove(key)
        vodSourceOrder.removeAll { $0 == key }
        saveVodSources()
        saveDisabledVodKeys()
        saveVodSourceOrder()
    }

    func updateCustomVodSource(key: String, name: String, url: String, isAdult: Bool) {
        guard let idx = customVodSources.firstIndex(where: { $0.key == key }) else { return }
        let cleanUrl = url.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanUrl.isEmpty else { return }
        let cleanName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        customVodSources[idx].name = cleanName.isEmpty ? cleanUrl : cleanName
        customVodSources[idx].url = cleanUrl
        customVodSources[idx].isAdult = isAdult
        saveVodSources()
    }

    func setVodSourcesEnabled(_ keys: [String], enabled: Bool) {
        if enabled {
            for k in keys { disabledVodKeys.remove(k) }
        } else {
            for k in keys { disabledVodKeys.insert(k) }
        }
        saveDisabledVodKeys()
    }

    func moveVodSources(from offsets: IndexSet, to destination: Int) {
        var keys = allVodSources.map(\.key)
        keys.move(fromOffsets: offsets, toOffset: destination)
        vodSourceOrder = keys
        saveVodSourceOrder()
    }

    // MARK: - Watch History & Favorites (追剧收藏同步)

    func upsertWatchHistory(_ item: WatchHistoryItem) {
        let norm = VodAggregator.normalizeTitle(item.title)
        watchHistory.removeAll { VodAggregator.normalizeTitle($0.title) == norm }
        watchHistory.insert(item, at: 0)
        if watchHistory.count > 80 {
            watchHistory = Array(watchHistory.prefix(80))
        }
        saveWatchHistory()

        // 同步追剧收藏已看进度
        if let idx = vodFavorites.firstIndex(where: { VodAggregator.normalizeTitle($0.title) == norm }) {
            vodFavorites[idx].lastWatchedEpisodeIndex = item.episodeIndex
            if vodFavorites[idx].knownEpisodeCount > 0 && item.episodeIndex + 1 >= vodFavorites[idx].knownEpisodeCount {
                vodFavorites[idx].hasUpdate = false
                vodFavorites[idx].newEpisodeCount = 0
            }
            saveVodFavorites()
        }
    }

    func removeWatchHistory(title: String) {
        let norm = VodAggregator.normalizeTitle(title)
        watchHistory.removeAll { VodAggregator.normalizeTitle($0.title) == norm }
        saveWatchHistory()
    }

    func clearWatchHistory() {
        watchHistory.removeAll()
        saveWatchHistory()
    }

    func isVodFavorited(title: String) -> Bool {
        let norm = VodAggregator.normalizeTitle(title)
        return vodFavorites.contains { VodAggregator.normalizeTitle($0.title) == norm }
    }

    func toggleVodFavorite(_ item: VodFavoriteItem) {
        let norm = VodAggregator.normalizeTitle(item.title)
        if let idx = vodFavorites.firstIndex(where: { VodAggregator.normalizeTitle($0.title) == norm }) {
            vodFavorites.remove(at: idx)
        } else {
            vodFavorites.insert(item, at: 0)
        }
        sortVodFavorites()
        saveVodFavorites()
    }

    func togglePinVodFavorite(title: String) {
        let norm = VodAggregator.normalizeTitle(title)
        guard let idx = vodFavorites.firstIndex(where: { VodAggregator.normalizeTitle($0.title) == norm }) else { return }
        vodFavorites[idx].pinned.toggle()
        sortVodFavorites()
        saveVodFavorites()
    }

    func removeVodFavorite(title: String) {
        let norm = VodAggregator.normalizeTitle(title)
        vodFavorites.removeAll { VodAggregator.normalizeTitle($0.title) == norm }
        saveVodFavorites()
    }

    func clearVodFavorites() {
        vodFavorites.removeAll()
        saveVodFavorites()
    }

    func sortVodFavorites() {
        vodFavorites.sort { a, b in
            if a.hasUpdate != b.hasUpdate { return a.hasUpdate }
            if a.pinned != b.pinned { return a.pinned }
            return max(a.updatedAt, a.addedAt) > max(b.updatedAt, b.addedAt)
        }
    }

    // MARK: - Per-Title Skip Intro / Outro

    func skipIntroSeconds(for title: String) -> Int {
        let norm = VodAggregator.normalizeTitle(title)
        return vodSkipIntros[norm] ?? config.skipIntroSec
    }

    func skipOutroSeconds(for title: String) -> Int {
        let norm = VodAggregator.normalizeTitle(title)
        return vodSkipOutros[norm] ?? 0
    }

    func setSkipIntro(_ seconds: Int, for title: String) {
        let norm = VodAggregator.normalizeTitle(title)
        let clamped = max(0, min(seconds, 600))
        if clamped == 0 { vodSkipIntros.removeValue(forKey: norm) }
        else { vodSkipIntros[norm] = clamped }
        saveSkipIntros()
    }

    func setSkipOutro(_ seconds: Int, for title: String) {
        let norm = VodAggregator.normalizeTitle(title)
        let clamped = max(0, min(seconds, 600))
        if clamped == 0 { vodSkipOutros.removeValue(forKey: norm) }
        else { vodSkipOutros[norm] = clamped }
        saveSkipOutros()
    }

    // MARK: - Live Favorites & Search History

    func toggleLiveFavorite(_ channelUrl: String) {
        if liveFavorites.contains(channelUrl) { liveFavorites.remove(channelUrl) }
        else { liveFavorites.insert(channelUrl) }
        saveLiveFavorites()
    }

    func recordSearchKeyword(_ keyword: String) {
        let trimmed = keyword.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        searchHistory.removeAll { $0 == trimmed }
        searchHistory.insert(trimmed, at: 0)
        if searchHistory.count > 10 {
            searchHistory = Array(searchHistory.prefix(10))
        }
        saveSearchHistory()
    }

    func removeSearchKeyword(_ keyword: String) {
        searchHistory.removeAll { $0 == keyword }
        saveSearchHistory()
    }

    func clearSearchHistory() {
        searchHistory.removeAll()
        saveSearchHistory()
    }

    // MARK: - Bundle Import Merge

    func applyImportedBundle(_ bundle: ImportedConfigBundle) {
        var existingUrls = Set(customVodSources.map { $0.url.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() })
        for src in bundle.sources {
            let norm = src.url.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            if existingUrls.insert(norm).inserted {
                customVodSources.append(src)
            }
        }
        var existingLiveUrls = Set(customLiveSources.map { $0.url.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() })
        for live in bundle.liveSources {
            let norm = live.url.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            if existingLiveUrls.insert(norm).inserted {
                customLiveSources.append(live)
            }
        }
        if let selected = bundle.selectedVodKeys, !selected.isEmpty {
            let allKeys = Set(allVodSources.map(\.key))
            disabledVodKeys = allKeys.subtracting(selected)
            saveDisabledVodKeys()
        }
        if let favs = bundle.liveFavorites {
            liveFavorites.formUnion(favs)
            saveLiveFavorites()
        }
        if let filterAdult = bundle.filterAdult {
            config.filterAdult = filterAdult
        }
        if let rec = bundle.recommendSource {
            config.recommendSource = rec
        }
        for hist in bundle.watchHistory {
            upsertWatchHistory(hist)
        }
        for fav in bundle.vodFavorites {
            if !isVodFavorited(title: fav.title) {
                vodFavorites.append(fav)
            }
        }
        sortVodFavorites()
        saveVodSources()
        saveLiveSources()
        saveVodFavorites()
        saveConfig()
    }

    // MARK: - Disk IO

    private func loadAll() {
        config = load("app_config.json") ?? AppConfig()
        customVodSources = load("custom_vod_sources.json") ?? []
        disabledVodKeys = Set(load("disabled_vod_keys.json") ?? [String]())
        vodSourceOrder = load("vod_source_order.json") ?? []
        customLiveSources = load("custom_live_sources.json") ?? []
        liveFavorites = Set(load("live_favorites.json") ?? [String]())
        lastLiveChannelUrl = load("last_live_url.json") ?? ""
        watchHistory = load("watch_history.json") ?? []
        vodFavorites = load("vod_favorites.json") ?? []
        searchHistory = load("search_history.json") ?? []
        vodSkipIntros = load("vod_skip_intros.json") ?? [:]
        vodSkipOutros = load("vod_skip_outros.json") ?? [:]
        danmakuSettings = load("danmaku_settings.json") ?? DanmakuSettings()
        sortVodFavorites()
    }

    private func persist<T: Encodable>(_ value: T, file: String) {
        let url = baseDirectory.appendingPathComponent(file)
        if let data = try? encoder.encode(value) {
            try? data.write(to: url, options: .atomic)
        }
    }

    private func load<T: Decodable>(_ file: String) -> T? {
        let url = baseDirectory.appendingPathComponent(file)
        guard let data = try? Data(contentsOf: url) else { return nil }
        return try? decoder.decode(T.self, from: data)
    }
}
