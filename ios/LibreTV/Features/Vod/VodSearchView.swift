import SwiftUI

struct VodSearchView: View {
    @EnvironmentObject private var store: SettingsStore
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @StateObject private var vm = VodViewModel()
    @Binding var pendingKeyword: String?
    @Binding var pendingOpenGroup: VodGroup?
    @State private var navPath = NavigationPath()

    private var showTvBoxKeyboard: Bool {
        #if os(tvOS)
        return true
        #else
        return horizontalSizeClass == .regular
        #endif
    }

    private var gridColumns: [GridItem] {
        #if os(tvOS)
        return [GridItem(.adaptive(minimum: 210, maximum: 260), spacing: 24)]
        #else
        return [GridItem(.adaptive(minimum: 106, maximum: 148), spacing: 12)]
        #endif
    }

    var body: some View {
        NavigationStack(path: $navPath) {
            VStack(spacing: 10) {
                // 搜索栏
                HStack(spacing: 8) {
                    HStack(spacing: 8) {
                        Image(systemName: "magnifyingglass")
                            .foregroundStyle(GlassPalette.accent)
                        TextField("搜片名或拼音缩写（如 qyn）...", text: $vm.query)
                            .onSubmit { triggerSearch() }
                            .onChange(of: vm.query) { newValue in
                                if newValue.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                                    vm.clearSearch()
                                } else {
                                    vm.updateSuggestions(
                                        for: newValue,
                                        localHistory: store.searchHistory,
                                        localFavorites: store.vodFavorites.map(\.title)
                                    )
                                }
                            }
                        if !vm.query.isEmpty {
                            Button { vm.clearSearch() } label: {
                                Image(systemName: "xmark.circle.fill")
                                    .foregroundStyle(GlassPalette.textMuted)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 9)
                    .glassCard(cornerRadius: 12)

                    Button(vm.isSearching ? "搜索中" : "搜索") {
                        triggerSearch()
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(vm.isSearching)
                }
                .padding(.horizontal)

                // 状态行
                HStack {
                    Text(vm.statusText)
                        .font(.caption)
                        .foregroundStyle(GlassPalette.textMuted)
                        .lineLimit(1)
                    Spacer()
                    if vm.isSearching { ProgressView().scaleEffect(0.75) }
                }
                .padding(.horizontal)

                // 拼音智能解析切换提示条
                if let rawPy = vm.resolvedFromPinyin {
                    HStack(spacing: 8) {
                        Text("已按拼音「\(rawPy)」自动搜索「\(vm.query)」")
                            .font(.caption2)
                            .foregroundStyle(GlassPalette.textSecondary)
                        Spacer()
                        Button("改搜「\(rawPy)」") {
                            triggerSearch(keyword: rawPy, forceRaw: true)
                        }
                        .font(.caption2.bold())
                        .foregroundStyle(GlassPalette.accent)
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 6)
                    .glassCard(cornerRadius: 10)
                    .padding(.horizontal)
                }

                // 来源筛选胶囊（空闲态「全部源」不展示括号数字；有结果时按命中数排序）
                let enabledSources = store.enabledVodSources
                let hasResults = !vm.query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !vm.results.isEmpty
                let orderedSources: [SourceConfig] = {
                    guard hasResults && vm.searchedScopeKey == nil else { return enabledSources }
                    let hits = vm.hitCountsBySource
                    return enabledSources.filter { (hits[$0.key] ?? 0) > 0 } + enabledSources.filter { (hits[$0.key] ?? 0) == 0 }
                }()

                if enabledSources.count > 1 {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 7) {
                            let allLabel = (hasResults && vm.searchedScopeKey == nil) ? "全部 (\(vm.allGroupCount))" : "全部源"
                            GlassPillTab(title: allLabel, selected: vm.selectedSourceKey == nil) {
                                vm.selectedSourceKey = nil
                                if hasResults && vm.searchedScopeKey != nil {
                                    triggerSearch(forceRaw: true)
                                }
                            }
                            ForEach(orderedSources) { src in
                                let hits = vm.hitCountsBySource[src.key] ?? 0
                                let showHit = hasResults && (vm.searchedScopeKey == nil || vm.searchedScopeKey == src.key) && hits > 0
                                let label = showHit ? "\(src.name) (\(hits))" : src.name
                                GlassPillTab(title: label, selected: vm.selectedSourceKey == src.key) {
                                    vm.selectedSourceKey = src.key
                                    if hasResults && vm.searchedScopeKey != nil && vm.searchedScopeKey != src.key {
                                        triggerSearch(forceRaw: true)
                                    }
                                }
                            }
                        }
                        .padding(.horizontal)
                    }
                }

                // 主体：搜索建议 / 搜索历史 / 热门推荐 / (iPad&tvOS A-Z 拼音键盘) / 跨源聚合结果网格
                ScrollView {
                    if !hasResults && !vm.isSearching {
                        Group {
                            if showTvBoxKeyboard {
                                HStack(alignment: .top, spacing: 20) {
                                    tvBoxPinyinKeyboard
                                        .frame(width: 310)
                                    searchHubDiscoveryContent
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                }
                            } else {
                                searchHubDiscoveryContent
                                    .frame(maxWidth: .infinity, alignment: .leading)
                            }
                        }
                        .padding()
                    } else {
                        LazyVGrid(columns: gridColumns, spacing: 14) {
                            ForEach(vm.aggregatedGroups) { group in
                                NavigationLink(value: group) {
                                    let sub = [group.primary.year, group.primary.typeName]
                                        .compactMap { $0 }
                                        .filter { !$0.isEmpty }
                                        .joined(separator: " · ")
                                    PosterCardView(
                                        title: group.primary.name,
                                        coverURL: group.primary.pic,
                                        subtitle: sub.isEmpty ? nil : sub,
                                        topBadge: group.sourceCount > 1 ? "\(group.sourceCount) 源" : group.primary.sourceName,
                                        bottomBadge: group.primary.remarks
                                    )
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding()
                    }
                }
            }
            .background(GlassBackgroundView())
            .navigationTitle("点播搜索")
            .navigationDestination(for: VodGroup.self) { group in
                VodDetailView(group: group, vm: vm)
            }
        }
        .onChange(of: pendingKeyword) { kw in
            guard let kw, !kw.isEmpty else { return }
            pendingKeyword = nil
            navPath = NavigationPath()
            triggerSearch(keyword: kw, forceRaw: true)
        }
        .onChange(of: pendingOpenGroup) { group in
            guard let group else { return }
            pendingOpenGroup = nil
            navPath = NavigationPath()
            navPath.append(group)
        }
        .task {
            if store.hotSearchTitles.isEmpty {
                if let hot = try? await RecommendationApiClient().fetchDoubanRecommendations(type: "movie", tag: "热门", pageStart: 0, limit: 12) {
                    store.hotSearchTitles = hot.map(\.title)
                }
            }
        }
    }

    private var searchHubDiscoveryContent: some View {
        VStack(alignment: .leading, spacing: 18) {
            if !vm.suggestions.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    Text("智能联想")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(GlassPalette.textSecondary)
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 110), spacing: 8)], spacing: 8) {
                        ForEach(vm.suggestions, id: \.self) { sug in
                            Button {
                                triggerSearch(keyword: sug, forceRaw: true)
                            } label: {
                                Text(sug)
                                    .font(.caption)
                                    .foregroundStyle(GlassPalette.textPrimary)
                                    .lineLimit(1)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 8)
                                    .glassCard(cornerRadius: 10)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }

            if !store.searchHistory.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    HStack {
                        Text("搜索历史")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(GlassPalette.textSecondary)
                        Spacer()
                        Button("清空") { store.clearSearchHistory() }
                            .font(.caption)
                            .foregroundStyle(GlassPalette.textMuted)
                    }
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(store.searchHistory, id: \.self) { kw in
                                GlassPillTab(title: kw, selected: false) {
                                    triggerSearch(keyword: kw, forceRaw: true)
                                }
                                .contextMenu {
                                    Button(role: .destructive) {
                                        store.removeSearchKeyword(kw)
                                    } label: {
                                        Label("删除此条", systemImage: "trash")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if !store.hotSearchTitles.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    Label("热门影视热搜", systemImage: "flame.fill")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(GlassPalette.textSecondary)
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 116), spacing: 8)], spacing: 8) {
                        ForEach(store.hotSearchTitles, id: \.self) { title in
                            Button {
                                triggerSearch(keyword: title, forceRaw: true)
                            } label: {
                                Text(title)
                                    .font(.caption)
                                    .foregroundStyle(GlassPalette.textPrimary)
                                    .lineLimit(1)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 8)
                                    .glassCard(cornerRadius: 10)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }
        }
    }

    private var tvBoxPinyinKeyboard: some View {
        let keys = Array("ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789").map(String.init)
        return VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("拼音首字母快输")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(GlassPalette.textSecondary)
                Spacer()
                Button("退格") {
                    if !vm.query.isEmpty { vm.query.removeLast() }
                }
                .font(.caption)
                .buttonStyle(.bordered)
                Button("清空") { vm.clearSearch() }
                    .font(.caption)
                    .buttonStyle(.bordered)
            }

            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 6), count: 6), spacing: 6) {
                ForEach(keys, id: \.self) { ch in
                    Button {
                        vm.query += ch
                    } label: {
                        Text(ch)
                            .font(.subheadline.bold())
                            .foregroundStyle(GlassPalette.textPrimary)
                            .frame(maxWidth: .infinity)
                            .frame(height: 36)
                            .glassCard(cornerRadius: 8)
                    }
                    .buttonStyle(.plain)
                }
            }

            Button {
                triggerSearch()
            } label: {
                Label("立即搜索", systemImage: "magnifyingglass")
                    .font(.subheadline.bold())
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent)
            .disabled(vm.query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        }
        .padding(12)
        .glassCard(cornerRadius: 14)
    }

    private func triggerSearch(keyword: String? = nil, forceRaw: Bool = false) {
        let kw = (keyword ?? vm.query).trimmingCharacters(in: .whitespacesAndNewlines)
        guard !kw.isEmpty else { return }
        store.recordSearchKeyword(kw)
        vm.search(keyword: kw, forceRaw: forceRaw, sources: store.enabledVodSources)
    }
}
