import SwiftUI

enum MainTab: String, CaseIterable, Identifiable {
    case home = "发现"
    case vod = "点播"
    case iptv = "直播"
    case settings = "设置"

    var id: String { rawValue }

    var systemImage: String {
        switch self {
        case .home: return "sparkles"
        case .vod: return "magnifyingglass"
        case .iptv: return "tv"
        case .settings: return "slider.horizontal.3"
        }
    }
}

struct DirectPlayRequest: Identifiable {
    let id = UUID()
    let url: URL
    let title: String
}

struct RootTabView: View {
    @EnvironmentObject private var store: SettingsStore
    @EnvironmentObject private var downloadManager: OfflineDownloadManager
    @EnvironmentObject private var lanServer: LanConfigServer
    @EnvironmentObject private var favoritesCoordinator: VodFavoritesCoordinator
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    @State private var selectedTab: MainTab = .home
    @State private var pendingSearchKeyword: String?
    @State private var pendingOpenGroup: VodGroup?
    @State private var directPlayRequest: DirectPlayRequest?
    @State private var globalToast: String?

    var body: some View {
        ZStack {
            GlassBackgroundView()

            #if os(iOS)
            if horizontalSizeClass == .regular {
                // iPad 横屏侧边栏模式
                NavigationSplitView {
                    List(MainTab.allCases, selection: Binding(
                        get: { selectedTab as MainTab? },
                        set: { if let v = $0 { selectedTab = v } }
                    )) { tab in
                        Label(tab.rawValue, systemImage: tab.systemImage)
                            .tag(tab)
                    }
                    .navigationTitle("LibreTV")
                    .scrollContentBackground(.hidden)
                    .background(GlassBackgroundView())
                } detail: {
                    tabContent(for: selectedTab)
                }
                .tint(GlassPalette.accent)
            } else {
                compactTabShell
            }
            #else
            compactTabShell
            #endif

            if let toast = globalToast {
                VStack {
                    Spacer()
                    Text(toast)
                        .font(.footnote.weight(.medium))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)
                        .glassCard(cornerRadius: 999)
                        .padding(.bottom, 76)
                }
                .transition(.opacity.combined(with: .move(edge: .bottom)))
            }
        }
        .sheet(item: $directPlayRequest) { req in
            NavigationStack {
                GlassPlayerView(streamURL: req.url, title: req.title)
                    .ignoresSafeArea(edges: .bottom)
                    .navigationTitle(req.title)
                    #if os(iOS)
                    .navigationBarTitleDisplayMode(.inline)
                    #endif
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("关闭") { directPlayRequest = nil }
                        }
                    }
            }
        }
        .onAppear {
            lanServer.onPushSearch = { kw in
                pendingSearchKeyword = kw
                selectedTab = .vod
                showToast("网页推送搜索：「\(kw)」")
            }
            lanServer.onPushDirectPlay = { urlStr, title in
                if let url = URL(string: urlStr) {
                    directPlayRequest = DirectPlayRequest(url: url, title: title)
                }
            }
            lanServer.onPushFavoritePlay = { fav in
                Task { await openFavoriteWithAutoHeal(fav) }
            }
        }
    }

    private var compactTabShell: some View {
        TabView(selection: $selectedTab) {
            ForEach(MainTab.allCases) { tab in
                tabContent(for: tab)
                    .tabItem {
                        Label(tab.rawValue, systemImage: tab.systemImage)
                    }
                    .tag(tab)
            }
        }
        .tint(GlassPalette.accent)
    }

    @ViewBuilder
    private func tabContent(for tab: MainTab) -> some View {
        switch tab {
        case .home:
            NavigationStack {
                HomeView(
                    onSelectTitle: { kw in
                        pendingSearchKeyword = kw
                        selectedTab = .vod
                    },
                    onOpenFavorite: { fav in
                        Task { await openFavoriteWithAutoHeal(fav) }
                    },
                    onOpenHistory: { hist in
                        let item = SearchResultItem(
                            vodId: hist.vodId,
                            name: hist.title,
                            pic: hist.cover,
                            sourceName: hist.sourceName,
                            sourceKey: hist.sourceKey,
                            sourceUrl: hist.sourceUrl
                        )
                        pendingOpenGroup = VodGroup(groupKey: VodAggregator.normalizeTitle(hist.title), primary: item, variants: [item])
                        selectedTab = .vod
                    }
                )
            }
        case .vod:
            VodSearchView(
                pendingKeyword: $pendingSearchKeyword,
                pendingOpenGroup: $pendingOpenGroup
            )
        case .iptv:
            NavigationStack {
                IptvView()
            }
        case .settings:
            NavigationStack {
                SettingsView(onPlayLocalFile: { url, title in
                    directPlayRequest = DirectPlayRequest(url: url, title: title)
                })
            }
        }
    }

    private func openFavoriteWithAutoHeal(_ fav: VodFavoriteItem) async {
        showToast("正在定位《\(fav.title)》可用片源...")
        if let group = await favoritesCoordinator.resolvePlayableGroup(for: fav, store: store) {
            pendingOpenGroup = group
            selectedTab = .vod
        } else {
            pendingSearchKeyword = fav.title
            selectedTab = .vod
            showToast("原源不可用，已转为全源搜索")
        }
    }

    private func showToast(_ message: String) {
        withAnimation { globalToast = message }
        Task {
            try? await Task.sleep(nanoseconds: 2_600_000_000)
            if globalToast == message {
                withAnimation { globalToast = nil }
            }
        }
    }
}
