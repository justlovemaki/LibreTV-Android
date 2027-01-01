import SwiftUI

struct HomeView: View {
    @EnvironmentObject private var store: SettingsStore
    @EnvironmentObject private var favoritesCoordinator: VodFavoritesCoordinator
    @StateObject private var vm = HomeViewModel()
    @State private var showClearHistoryConfirm = false

    let onSelectTitle: (String) -> Void
    let onOpenFavorite: (VodFavoriteItem) -> Void
    let onOpenHistory: (WatchHistoryItem) -> Void

    private var gridColumns: [GridItem] {
        #if os(tvOS)
        return [GridItem(.adaptive(minimum: 210, maximum: 260), spacing: 24)]
        #else
        return [GridItem(.adaptive(minimum: 106, maximum: 148), spacing: 12)]
        #endif
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                // 1. 继续观看剧场条
                if !store.watchHistory.isEmpty {
                    continueWatchingSection
                }

                // 2. 追剧收藏工作台
                if !store.vodFavorites.isEmpty {
                    favoritesWorkbenchSection
                }

                // 3. 主榜单切换胶囊（受 filterAdult 同步控制）
                let visibleBoards = HomeSourceBoard.visibleBoards(filterAdult: store.config.filterAdult)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(visibleBoards) { board in
                            GlassPillTab(title: board.label, selected: vm.activeBoard == board) {
                                store.config.recommendSource = board.rawValue
                                store.saveConfig()
                                Task { await vm.selectBoard(board) }
                            }
                        }
                    }
                }

                // 4. 各榜单二级子标签
                subFilterBar

                // 5. 海报网格
                if vm.isLoading && vm.items.isEmpty {
                    ProgressView("正在加载「\(vm.activeBoard.label)」...")
                        .frame(maxWidth: .infinity, minHeight: 220)
                } else if let err = vm.errorMessage, vm.items.isEmpty {
                    VStack(spacing: 10) {
                        Text("加载失败：\(err)")
                            .font(.footnote)
                            .foregroundStyle(GlassPalette.textSecondary)
                        Button("重新加载") { Task { await vm.loadCurrentBoard() } }
                            .buttonStyle(.borderedProminent)
                    }
                    .frame(maxWidth: .infinity, minHeight: 200)
                } else {
                    LazyVGrid(columns: gridColumns, spacing: 14) {
                        ForEach(vm.items) { item in
                            Button {
                                onSelectTitle(item.searchKeyword ?? item.title)
                            } label: {
                                PosterCardView(
                                    title: item.title,
                                    coverURL: item.cover,
                                    topBadge: item.rating
                                )
                            }
                            .buttonStyle(.plain)
                        }
                    }

                    if vm.hasMore {
                        HStack {
                            Spacer()
                            Button(vm.isLoadingMore ? "加载中..." : "加载更多") {
                                Task { await vm.loadMoreIfAvailable(fallbackProxyUrl: store.config.fallbackProxyUrl) }
                            }
                            .buttonStyle(.bordered)
                            .disabled(vm.isLoadingMore)
                            Spacer()
                        }
                        .padding(.top, 8)
                    }
                }
            }
            .padding()
        }
        .refreshable {
            await vm.loadCurrentBoard(fallbackProxyUrl: store.config.fallbackProxyUrl)
        }
        .background(GlassBackgroundView())
        .navigationTitle("LibreTV")
        .alert("清空观看历史？", isPresented: $showClearHistoryConfirm) {
            Button("取消", role: .cancel) {}
            Button("清空", role: .destructive) { store.clearWatchHistory() }
        } message: {
            Text("将移除全部最近观看记录（不影响追剧收藏）。")
        }
        .onChange(of: store.config.filterAdult) { filter in
            vm.syncFilterAdult(filter)
        }
        .onChange(of: vm.items) { newItems in
            if !vm.activeBoard.isAdultOnly && !newItems.isEmpty {
                var seen = Set<String>()
                let titles = newItems.map(\.title).filter { !$0.isEmpty && seen.insert($0).inserted }
                store.hotSearchTitles = Array(titles.prefix(12))
            }
        }
        .task {
            if let saved = HomeSourceBoard(rawValue: store.config.recommendSource),
               (!store.config.filterAdult || !saved.isAdultOnly) {
                vm.activeBoard = saved
            }
            if vm.items.isEmpty {
                await vm.loadCurrentBoard(fallbackProxyUrl: store.config.fallbackProxyUrl)
            }
        }
    }

    // MARK: - 继续观看

    private var continueWatchingSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Label("继续观看", systemImage: "clock.arrow.circlepath")
                    .font(.headline)
                    .foregroundStyle(GlassPalette.textPrimary)
                Spacer()
                Button("清空") { showClearHistoryConfirm = true }
                    .font(.caption)
                    .foregroundStyle(GlassPalette.textMuted)
            }

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 12) {
                    ForEach(store.watchHistory.prefix(15)) { item in
                        Button { onOpenHistory(item) } label: {
                            PosterCardView(
                                title: item.title,
                                coverURL: item.cover,
                                subtitle: item.episodeName.isEmpty ? item.sourceName : "\(item.episodeName) · \(item.sourceName)",
                                bottomBadge: item.progressFraction > 0.02 ? "\(Int(item.progressFraction * 100))%" : nil,
                                progress: item.progressFraction
                            )
                            .frame(width: 112)
                        }
                        .buttonStyle(.plain)
                        .contextMenu {
                            Button(role: .destructive) {
                                store.removeWatchHistory(title: item.title)
                            } label: {
                                Label("删除记录", systemImage: "trash")
                            }
                        }
                    }
                }
            }
        }
    }

    // MARK: - 追剧收藏工作台

    private var favoritesWorkbenchSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Label("追剧收藏 (\(store.vodFavorites.count))", systemImage: "bookmark.fill")
                    .font(.headline)
                    .foregroundStyle(GlassPalette.textPrimary)
                Spacer()
                Button {
                    Task { await favoritesCoordinator.checkAllUpdates(store: store) }
                } label: {
                    HStack(spacing: 4) {
                        if favoritesCoordinator.isCheckingUpdates {
                            ProgressView().scaleEffect(0.7)
                        } else {
                            Image(systemName: "arrow.triangle.2.circlepath")
                        }
                        Text(favoritesCoordinator.isCheckingUpdates ? "检查中" : "检查更新")
                    }
                    .font(.caption.weight(.medium))
                    .foregroundStyle(GlassPalette.accent)
                }
                .buttonStyle(.plain)
                .disabled(favoritesCoordinator.isCheckingUpdates)
            }

            if let status = favoritesCoordinator.checkStatusText {
                Text(status)
                    .font(.caption2)
                    .foregroundStyle(GlassPalette.textMuted)
            }

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 12) {
                    ForEach(store.vodFavorites) { fav in
                        let updateBadge: String? = {
                            if fav.hasUpdate && fav.newEpisodeCount > 0 { return "+\(fav.newEpisodeCount)集" }
                            if fav.hasUpdate { return "有更新" }
                            if fav.pinned { return "置顶" }
                            return nil
                        }()
                        let subText: String = {
                            if fav.lastWatchedEpisodeIndex >= 0 {
                                let watched = fav.lastWatchedEpisodeIndex + 1
                                if fav.knownEpisodeCount > watched {
                                    return "看到第\(watched)集 · 余\(fav.knownEpisodeCount - watched)集"
                                }
                                return "看到第\(watched)集"
                            }
                            return fav.latestEpisodeName ?? fav.remarks ?? fav.sourceName
                        }()

                        Button { onOpenFavorite(fav) } label: {
                            PosterCardView(
                                title: fav.title,
                                coverURL: fav.cover,
                                subtitle: subText,
                                topBadge: updateBadge,
                                bottomBadge: fav.latestEpisodeName ?? fav.remarks
                            )
                            .frame(width: 112)
                        }
                        .buttonStyle(.plain)
                        .contextMenu {
                            Button {
                                store.togglePinVodFavorite(title: fav.title)
                            } label: {
                                Label(fav.pinned ? "取消置顶" : "置顶追剧", systemImage: fav.pinned ? "pin.slash" : "pin")
                            }
                            Button(role: .destructive) {
                                store.removeVodFavorite(title: fav.title)
                            } label: {
                                Label("移出追剧", systemImage: "bookmark.slash")
                            }
                        }
                    }
                }
            }
        }
    }

    // MARK: - 二级子标签

    @ViewBuilder
    private var subFilterBar: some View {
        switch vm.activeBoard {
        case .hotList:
            subPillRow(options: HomeViewModel.hotListOptions, selectedId: vm.hotListId) { id in
                vm.hotListId = id
                Task { await vm.loadCurrentBoard() }
            }
        case .douban:
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 8) {
                    GlassPillTab(title: "电影", selected: vm.doubanType == "movie") {
                        vm.doubanType = "movie"
                        vm.doubanTag = DoubanCategories.normalizeTag(type: "movie", tag: vm.doubanTag)
                        Task { await vm.loadCurrentBoard() }
                    }
                    GlassPillTab(title: "剧集", selected: vm.doubanType == "tv") {
                        vm.doubanType = "tv"
                        vm.doubanTag = DoubanCategories.normalizeTag(type: "tv", tag: vm.doubanTag)
                        Task { await vm.loadCurrentBoard() }
                    }
                }
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 7) {
                        ForEach(DoubanCategories.tags(for: vm.doubanType), id: \.self) { tag in
                            GlassPillTab(title: tag, selected: vm.doubanTag == tag) {
                                vm.doubanTag = tag
                                Task { await vm.loadCurrentBoard() }
                            }
                        }
                    }
                }
            }
        case .bangumi:
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 7) {
                    ForEach(1...7, id: \.self) { day in
                        GlassPillTab(title: HomeViewModel.weekdayLabels[day - 1], selected: vm.bangumiWeekday == day) {
                            vm.selectBangumiWeekday(day)
                        }
                    }
                }
            }
        case .hongguo:
            subPillRow(options: HomeViewModel.hongguoOptions, selectedId: vm.hongguoSlug) { id in
                vm.hongguoSlug = id
                Task { await vm.loadCurrentBoard() }
            }
        case .hgRank:
            subPillRow(options: HomeViewModel.hgOptions, selectedId: vm.hgRankId) { id in
                vm.hgRankId = id
                Task { await vm.loadCurrentBoard() }
            }
        case .javRanking:
            subPillRow(options: HomeViewModel.javRankOptions, selectedId: vm.javRankTab) { id in
                vm.javRankTab = id
                Task { await vm.loadCurrentBoard() }
            }
        case .javBus:
            subPillRow(options: HomeViewModel.javBusOptions, selectedId: vm.javBusTab) { id in
                vm.javBusTab = id
                Task { await vm.loadCurrentBoard() }
            }
        }
    }

    private func subPillRow(options: [HomeSubOption], selectedId: String, onSelect: @escaping (String) -> Void) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 7) {
                ForEach(options) { opt in
                    GlassPillTab(title: opt.label, selected: selectedId == opt.id) {
                        onSelect(opt.id)
                    }
                }
            }
        }
    }
}
