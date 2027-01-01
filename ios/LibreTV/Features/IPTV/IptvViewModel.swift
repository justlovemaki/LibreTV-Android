import Foundation

@MainActor
final class IptvViewModel: ObservableObject {
    @Published var channels: [LiveChannel] = []
    @Published var selectedSourceKey: String?
    @Published var selectedGroup: String = "全部"
    @Published var searchQuery: String = ""
    @Published var activeChannel: LiveChannel?
    @Published var activeEpg: LiveEpgResponse?
    @Published var probeResults: [String: LiveProbeResult] = [:]
    @Published var isProbing: Bool = false
    @Published var onlyAliveFilter: Bool = false
    @Published var isLoading: Bool = false
    @Published var errorMessage: String?

    private let api = LiveApiClient()
    private var epgIndex: XmltvLocalParser.XmltvIndex?
    private var probeTask: Task<Void, Never>?

    func groups(favorites: Set<String>) -> [String] {
        var seen = Set<String>()
        var result = ["全部"]
        if channels.contains(where: { favorites.contains($0.url) }) {
            result.append("★ 收藏")
        }
        for ch in channels {
            let g = ch.group ?? "默认分组"
            if seen.insert(g).inserted { result.append(g) }
        }
        return result
    }

    func filteredChannels(favorites: Set<String>) -> [LiveChannel] {
        let q = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return channels.filter { ch in
            let groupOk: Bool
            if selectedGroup == "全部" { groupOk = true }
            else if selectedGroup == "★ 收藏" { groupOk = favorites.contains(ch.url) }
            else { groupOk = (ch.group ?? "默认分组") == selectedGroup }

            let queryOk = q.isEmpty || ch.name.lowercased().contains(q) || (ch.group?.lowercased().contains(q) == true)
            let aliveOk = !onlyAliveFilter || (probeResults[ch.url]?.ok == true)
            return groupOk && queryOk && aliveOk
        }
    }

    func loadSource(_ source: LiveSourceConfig, store: SettingsStore) async {
        selectedSourceKey = source.key
        isLoading = true
        errorMessage = nil
        probeTask?.cancel()
        probeResults = [:]
        defer { isLoading = false }

        do {
            var resolvedEpgUrl: String? = store.config.customEpgUrl.isEmpty ? source.epg : store.config.customEpgUrl
            if source.url.hasPrefix(SettingsStore.localM3uScheme) {
                let raw = store.readLocalM3u(urlString: source.url) ?? ""
                channels = CmsAndM3uParser.parseM3u(raw)
            } else {
                let (parsed, headerEpg) = try await api.fetchM3uPlaylist(urlString: source.url)
                channels = parsed
                if resolvedEpgUrl == nil || resolvedEpgUrl?.isEmpty == true {
                    resolvedEpgUrl = headerEpg
                }
            }

            // 自动续播上次观看频道
            if store.config.autoResumeLastLive, !store.lastLiveChannelUrl.isEmpty,
               let prev = channels.first(where: { $0.url == store.lastLiveChannelUrl }) {
                selectChannel(prev, store: store)
            } else if activeChannel == nil, let first = channels.first {
                selectChannel(first, store: store)
            }

            // 后台加载 XMLTV 节目单
            if let epgUrl = resolvedEpgUrl, !epgUrl.isEmpty {
                Task {
                    if let idx = await api.fetchEpgIndex(epgUrl: epgUrl) {
                        self.epgIndex = idx
                        self.refreshActiveChannelEpg()
                    }
                }
            }
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func selectChannel(_ channel: LiveChannel, store: SettingsStore) {
        activeChannel = channel
        store.lastLiveChannelUrl = channel.url
        store.saveLastLiveChannelUrl()
        refreshActiveChannelEpg()
    }

    func switchRelative(delta: Int, favorites: Set<String>, store: SettingsStore) {
        let list = filteredChannels(favorites: favorites)
        guard !list.isEmpty else { return }
        if let cur = activeChannel, let idx = list.firstIndex(where: { $0.id == cur.id }) {
            let nextIdx = (idx + delta + list.count) % list.count
            selectChannel(list[nextIdx], store: store)
        } else {
            selectChannel(list[0], store: store)
        }
    }

    func toggleProbe(favorites: Set<String>) {
        if isProbing {
            probeTask?.cancel()
            isProbing = false
            return
        }
        let targets = Array(filteredChannels(favorites: favorites).prefix(120))
        guard !targets.isEmpty else { return }
        isProbing = true
        probeTask = Task {
            for await (url, result) in api.probeChannels(targets) {
                if Task.isCancelled { break }
                probeResults[url] = result
            }
            isProbing = false
        }
    }

    private func refreshActiveChannelEpg() {
        guard let ch = activeChannel, let idx = epgIndex else {
            activeEpg = nil
            return
        }
        let primary = (ch.tvgId?.isEmpty == false ? ch.tvgId! : ch.name)
        let aliases = [ch.name, ch.rawName].compactMap { $0 }
        activeEpg = XmltvLocalParser.shared.queryChannel(index: idx, primaryKey: primary, aliases: aliases)
    }
}
