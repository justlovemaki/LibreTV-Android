import SwiftUI

struct VodDetailView: View {
    @EnvironmentObject private var store: SettingsStore
    @EnvironmentObject private var downloadManager: OfflineDownloadManager
    let group: VodGroup
    @ObservedObject var vm: VodViewModel

    @State private var variants: [SearchResultItem]
    @State private var selectedVariant: SearchResultItem
    @State private var triedVariantIds: Set<String> = []
    @State private var selectedEpisodeIndex: Int = 0
    @State private var selectedRangeIndex: Int = 0
    @State private var resumePositionMs: Int64 = 0
    @State private var userManuallyPickedVariant = false
    @State private var showFullscreen = false
    @State private var showFullscreenDrawer = false
    @State private var showDanmakuSettings = false
    @State private var showSkipSettings = false
    @State private var showBatchDownload = false
    @State private var batchSelectedIds: Set<String> = []
    @State private var toastText: String?

    private let rangeSize = 30

    init(group: VodGroup, vm: VodViewModel) {
        self.group = group
        self.vm = vm
        _variants = State(initialValue: group.variants)
        _selectedVariant = State(initialValue: group.primary)
    }

    private var currentEpisodes: [VodEpisode] {
        vm.activeDetail?.episodes ?? []
    }

    private var activeEpisode: VodEpisode? {
        guard !currentEpisodes.isEmpty else { return nil }
        return currentEpisodes[min(max(0, selectedEpisodeIndex), currentEpisodes.count - 1)]
    }

    private var isFavorited: Bool {
        store.isVodFavorited(title: group.primary.name)
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                // 1. 顶部 16:9 播放器
                playerSection
                    .aspectRatio(16 / 9, contentMode: .fit)
                    .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))

                // 2. 标题与快捷操作栏（追剧收藏 / 测速 / 跳过片头片尾 / 弹幕设置 / 离线下载）
                VStack(alignment: .leading, spacing: 10) {
                    HStack(alignment: .top) {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(vm.activeDetail?.title ?? group.primary.name)
                                .font(.title3.bold())
                                .foregroundStyle(GlassPalette.textPrimary)
                            let meta = [vm.activeDetail?.year, vm.activeDetail?.area, vm.activeDetail?.remarks]
                                .compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " · ")
                            if !meta.isEmpty {
                                Text(meta)
                                    .font(.caption)
                                    .foregroundStyle(GlassPalette.textMuted)
                            }
                        }
                        Spacer()
                        Button {
                            toggleFavorite()
                        } label: {
                            Label(isFavorited ? "已追剧" : "追剧", systemImage: isFavorited ? "bookmark.fill" : "bookmark")
                                .font(.caption.bold())
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(isFavorited ? .orange : GlassPalette.accent)
                    }

                    // 功能胶囊条
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            if variants.count > 1 {
                                actionChip(
                                    icon: "speedometer",
                                    label: vm.isSpeedTesting ? vm.speedProgressText : "全部测速"
                                ) {
                                    vm.runSpeedTest(variants: variants, allSources: store.allVodSources, episodeIndex: selectedEpisodeIndex, autoMode: false)
                                }
                                if let (fastest, detail) = vm.fastestVariant(in: variants), fastest.id != selectedVariant.id {
                                    actionChip(icon: "bolt.fill", label: "选最速(\(fastest.sourceName))", highlighted: true) {
                                        userManuallyPickedVariant = true
                                        selectedVariant = fastest
                                        vm.activeDetail = detail
                                        triggerDanmakuForCurrentEpisode()
                                    }
                                }
                            }

                            let skipIntro = store.skipIntroSeconds(for: group.primary.name)
                            let skipOutro = store.skipOutroSeconds(for: group.primary.name)
                            let skipLabel = (skipIntro > 0 || skipOutro > 0) ? "跳过 \(skipIntro)s/\(skipOutro)s" : "跳过片头尾"
                            actionChip(icon: "forward.frame", label: skipLabel, highlighted: skipIntro > 0 || skipOutro > 0) {
                                showSkipSettings = true
                            }

                            actionChip(icon: "captions.bubble", label: store.danmakuSettings.enabled ? "弹幕开" : "弹幕关", highlighted: store.danmakuSettings.enabled) {
                                showDanmakuSettings = true
                            }

                            if let ep = activeEpisode {
                                actionChip(icon: "arrow.down.circle", label: "缓存本集") {
                                    downloadManager.enqueue(title: group.primary.name, episodeName: ep.name, cover: group.primary.pic, streamUrl: ep.url)
                                    showToast("已加入离线缓存：\(ep.name)")
                                }
                            }
                            if currentEpisodes.count > 1 {
                                actionChip(icon: "square.and.arrow.down.on.square", label: "批量缓存") {
                                    batchSelectedIds = Set(currentEpisodes.prefix(10).map(\.id))
                                    showBatchDownload = true
                                }
                            }
                        }
                    }

                    if let desc = vm.activeDetail?.description, !desc.isEmpty {
                        Text(desc.replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression).trimmingCharacters(in: .whitespacesAndNewlines))
                            .font(.caption)
                            .foregroundStyle(GlassPalette.textSecondary)
                            .lineLimit(3)
                    }
                }

                // 3. 片源切换（显示实测带宽/延迟）
                if variants.count > 1 {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("聚合片源 (\(variants.count))")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(GlassPalette.textSecondary)
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(variants) { variant in
                                    let outcome = vm.speedOutcomes["\(variant.sourceKey)_\(variant.vodId)"]
                                    GlassPillTab(
                                        title: variant.sourceName,
                                        selected: variant.id == selectedVariant.id,
                                        badge: outcome?.displayLabel
                                    ) {
                                        userManuallyPickedVariant = true
                                        selectedVariant = variant
                                        Task { await loadCurrentVariant() }
                                    }
                                }
                            }
                        }
                    }
                }

                // 4. 同源多播放线路切换
                if let routes = vm.activeDetail?.routes, routes.count > 1 {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("播放线路")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(GlassPalette.textSecondary)
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(Array(routes.enumerated()), id: \.offset) { idx, route in
                                    GlassPillTab(title: "\(route.flag) (\(route.episodes.count))", selected: vm.activeDetail?.selectedRouteIndex == idx) {
                                        vm.selectRoute(index: idx, for: selectedVariant)
                                        selectedEpisodeIndex = min(selectedEpisodeIndex, max(0, currentEpisodes.count - 1))
                                        triggerDanmakuForCurrentEpisode()
                                    }
                                }
                            }
                        }
                    }
                }

                // 5. 智能选集（超 30 集自动分段 + 正/倒序切换 + EpisodeLabelFormatter）
                if !currentEpisodes.isEmpty {
                    episodesSection
                }
            }
            .padding()
        }
        .overlay(alignment: .bottom) {
            if let toastText {
                Text(toastText)
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .glassCard(cornerRadius: 999)
                    .padding(.bottom, 16)
            }
        }
        .background(GlassBackgroundView())
        .navigationTitle(group.primary.name)
        #if os(iOS)
        .navigationBarTitleDisplayMode(.inline)
        #endif
        .fullScreenCover(isPresented: $showFullscreen) {
            fullscreenPlayerModal
        }
        .sheet(isPresented: $showDanmakuSettings) {
            danmakuSettingsSheet
        }
        .sheet(isPresented: $showSkipSettings) {
            skipIntroOutroSheet
        }
        .sheet(isPresented: $showBatchDownload) {
            batchDownloadSheet
        }
        .task {
            restoreHistoryProgress()
            await loadCurrentVariant()
            // 从历史记录或追剧进入单源详情时，后台自动发现其余同名片源
            if variants.count <= 1 {
                let discovered = await vm.discoverAltVariants(for: group.primary.name, existing: variants, sources: store.enabledVodSources)
                if discovered.count > variants.count {
                    variants = discovered
                }
            }
            // 自动并发测速前 5 个片源并择优（历史记录已指定或用户手动选源则不覆盖）
            if variants.count > 1 {
                let hasHistory = resumePositionMs > 0
                vm.runSpeedTest(
                    variants: variants,
                    allSources: store.allVodSources,
                    episodeIndex: selectedEpisodeIndex,
                    autoMode: true
                ) { bestVariant, bestDetail in
                    if !userManuallyPickedVariant && !hasHistory && bestVariant.id != selectedVariant.id {
                        selectedVariant = bestVariant
                        vm.activeDetail = bestDetail
                        showToast("已自动切换最速源：\(bestVariant.sourceName)")
                        triggerDanmakuForCurrentEpisode()
                    }
                }
            }
        }
        .onDisappear {
            vm.cancelDetailTasks()
        }
    }

    // MARK: - Subviews

    @ViewBuilder
    private var playerSection: some View {
        if showFullscreen {
            ZStack {
                Color.black
                Label("全屏播放中...", systemImage: "rectangle.expand.vertical")
                    .font(.caption)
                    .foregroundStyle(GlassPalette.textMuted)
            }
        } else {
            playerSurface(isFullscreen: false)
        }
    }

    @ViewBuilder
    private func playerSurface(isFullscreen: Bool) -> some View {
        if let ep = activeEpisode, let url = URL(string: ep.url) {
            GlassPlayerView(
                streamURL: url,
                title: "\(group.primary.name) · \(EpisodeLabelFormatter.formatSingle(ep.name, index: selectedEpisodeIndex, filmTitle: group.primary.name, totalCount: currentEpisodes.count))",
                isFullscreen: isFullscreen,
                fallbackProxyUrl: store.config.fallbackProxyUrl,
                resumePositionMs: resumePositionMs,
                skipIntroSec: store.skipIntroSeconds(for: group.primary.name),
                skipOutroSec: store.skipOutroSeconds(for: group.primary.name),
                danmakuItems: vm.danmakuItems,
                danmakuLabel: vm.danmakuPlatformLabel,
                danmakuSettings: store.danmakuSettings,
                onToggleDanmaku: {
                    store.danmakuSettings.enabled.toggle()
                    store.saveDanmakuSettings()
                },
                onProgressReport: { posMs, durMs in
                    reportWatchHistory(posMs: posMs, durMs: durMs)
                },
                onRequestNextEpisode: {
                    playNextEpisode()
                },
                onPlaybackFailed: {
                    autoFailoverToNextVariant()
                },
                onRequestFullscreen: isFullscreen ? nil : {
                    showFullscreen = true
                },
                onMarkSkipIntro: { sec in
                    store.setSkipIntro(sec, for: group.primary.name)
                    showToast("已设片头跳过：\(sec) 秒")
                },
                onMarkSkipOutro: { sec in
                    store.setSkipOutro(sec, for: group.primary.name)
                    showToast("已设片尾跳过：剩余 \(sec) 秒")
                }
            )
        } else {
            ZStack {
                Color.white.opacity(0.06)
                if vm.isLoadingDetail {
                    ProgressView("正在解析播放线路...")
                } else {
                    Text("请选择下方剧集或切换片源")
                        .font(.subheadline)
                        .foregroundStyle(GlassPalette.textMuted)
                }
            }
        }
    }

    private var episodesSection: some View {
        let total = currentEpisodes.count
        let formattedLabels = EpisodeLabelFormatter.formatLabels(currentEpisodes, filmTitle: group.primary.name)
        let descending = store.config.episodeDescending
        let allIndices = descending ? Array((0..<total).reversed()) : Array(0..<total)
        let rangeCount = max(1, (total + rangeSize - 1) / rangeSize)
        let safeRange = min(max(0, selectedRangeIndex), rangeCount - 1)
        let visibleIndices: [Int] = {
            if total <= rangeSize { return allIndices }
            let start = safeRange * rangeSize
            let end = min(total, start + rangeSize)
            return Array(allIndices[start..<end])
        }()

        return VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 12) {
                Text("选集 (\(total))")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(GlassPalette.textSecondary)
                Spacer()
                Button {
                    store.config.playOrderReverse.toggle()
                    store.saveConfig()
                    showToast(store.config.playOrderReverse ? "连播方向：向前（倒序连播）" : "连播方向：向后（正序连播）")
                } label: {
                    Label(store.config.playOrderReverse ? "连播↑" : "连播↓", systemImage: store.config.playOrderReverse ? "arrow.up.circle" : "arrow.down.circle")
                        .font(.caption)
                        .foregroundStyle(store.config.playOrderReverse ? .orange : GlassPalette.textSecondary)
                }
                .buttonStyle(.plain)

                Button {
                    store.config.episodeDescending.toggle()
                    store.saveConfig()
                    selectedRangeIndex = 0
                } label: {
                    Label(descending ? "倒序" : "正序", systemImage: "arrow.up.arrow.down")
                        .font(.caption)
                        .foregroundStyle(GlassPalette.accent)
                }
                .buttonStyle(.plain)
            }

            if total > rangeSize {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        ForEach(0..<rangeCount, id: \.self) { r in
                            let lo = r * rangeSize + 1
                            let hi = min(total, (r + 1) * rangeSize)
                            GlassPillTab(title: "\(lo)-\(hi)", selected: safeRange == r) {
                                selectedRangeIndex = r
                            }
                        }
                    }
                }
            }

            LazyVGrid(columns: [GridItem(.adaptive(minimum: 84), spacing: 8)], spacing: 8) {
                ForEach(visibleIndices, id: \.self) { idx in
                    let isSelected = idx == selectedEpisodeIndex
                    Button {
                        resumePositionMs = 0
                        selectedEpisodeIndex = idx
                        triggerDanmakuForCurrentEpisode()
                    } label: {
                        Text(formattedLabels[idx])
                            .font(.caption.weight(isSelected ? .bold : .medium))
                            .foregroundStyle(isSelected ? GlassPalette.accentGlow : GlassPalette.textPrimary)
                            .lineLimit(1)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 9)
                            .padding(.horizontal, 6)
                            .glassCard(cornerRadius: 10, selected: isSelected)
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }

    private var fullscreenPlayerModal: some View {
        ZStack(alignment: .trailing) {
            playerSurface(isFullscreen: true)
                .ignoresSafeArea()

            VStack {
                HStack {
                    Button {
                        showFullscreen = false
                    } label: {
                        Image(systemName: "xmark")
                            .font(.headline)
                            .foregroundStyle(.white)
                            .padding(10)
                            .background(.ultraThinMaterial, in: Circle())
                    }
                    .padding()
                    Spacer()
                    Button {
                        withAnimation { showFullscreenDrawer.toggle() }
                    } label: {
                        Label("选集/换源", systemImage: "list.bullet")
                            .font(.caption.bold())
                            .foregroundStyle(.white)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 8)
                            .background(.ultraThinMaterial, in: Capsule())
                    }
                    .padding()
                }
                Spacer()
            }

            if showFullscreenDrawer {
                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        HStack {
                            Text("选集与换源").font(.headline).foregroundStyle(.white)
                            Spacer()
                            Button { withAnimation { showFullscreenDrawer = false } } label: {
                                Image(systemName: "xmark.circle.fill").foregroundStyle(.white.opacity(0.7))
                            }
                        }
                        if variants.count > 1 {
                            ForEach(variants) { variant in
                                GlassPillTab(title: variant.sourceName, selected: variant.id == selectedVariant.id) {
                                    userManuallyPickedVariant = true
                                    selectedVariant = variant
                                    Task { await loadCurrentVariant() }
                                }
                            }
                        }
                        episodesSection
                    }
                    .padding()
                }
                .frame(width: 300)
                .background(.ultraThinMaterial)
                .transition(.move(edge: .trailing))
            }
        }
    }

    private var danmakuSettingsSheet: some View {
        NavigationStack {
            Form {
                Toggle("开启原生弹幕", isOn: $store.danmakuSettings.enabled)
                Toggle("屏蔽顶部/底部固定弹幕", isOn: $store.danmakuSettings.hideTopBottom)
                #if os(iOS)
                VStack(alignment: .leading) {
                    Text("透明度：\(Int(store.danmakuSettings.opacity * 100))%")
                    Slider(value: $store.danmakuSettings.opacity, in: 0.2...1.0)
                }
                VStack(alignment: .leading) {
                    Text("字号：\(Int(store.danmakuSettings.fontSize))pt")
                    Slider(value: $store.danmakuSettings.fontSize, in: 12...24, step: 1)
                }
                VStack(alignment: .leading) {
                    Text("速度倍率：\(String(format: "%.1fx", store.danmakuSettings.speedFactor))")
                    Slider(value: $store.danmakuSettings.speedFactor, in: 0.6...1.8, step: 0.1)
                }
                #endif
            }
            .navigationTitle("弹幕设置")
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") {
                        store.saveDanmakuSettings()
                        showDanmakuSettings = false
                    }
                }
            }
        }
        #if os(iOS)
        .presentationDetents([.medium])
        #endif
    }

    private var skipIntroOutroSheet: some View {
        NavigationStack {
            Form {
                Section("本片独立设置（换源同样生效）") {
                    #if os(iOS)
                    Stepper("跳过片头：\(store.skipIntroSeconds(for: group.primary.name)) 秒", value: Binding(
                        get: { store.skipIntroSeconds(for: group.primary.name) },
                        set: { store.setSkipIntro($0, for: group.primary.name) }
                    ), in: 0...300, step: 5)

                    Stepper("跳过片尾：剩余 \(store.skipOutroSeconds(for: group.primary.name)) 秒", value: Binding(
                        get: { store.skipOutroSeconds(for: group.primary.name) },
                        set: { store.setSkipOutro($0, for: group.primary.name) }
                    ), in: 0...300, step: 5)
                    #else
                    HStack {
                        Text("跳过片头：\(store.skipIntroSeconds(for: group.primary.name)) 秒")
                        Spacer()
                        Button("-10s") { store.setSkipIntro(store.skipIntroSeconds(for: group.primary.name) - 10, for: group.primary.name) }
                        Button("+10s") { store.setSkipIntro(store.skipIntroSeconds(for: group.primary.name) + 10, for: group.primary.name) }
                    }
                    HStack {
                        Text("跳过片尾：剩余 \(store.skipOutroSeconds(for: group.primary.name)) 秒")
                        Spacer()
                        Button("-10s") { store.setSkipOutro(store.skipOutroSeconds(for: group.primary.name) - 10, for: group.primary.name) }
                        Button("+10s") { store.setSkipOutro(store.skipOutroSeconds(for: group.primary.name) + 10, for: group.primary.name) }
                    }
                    #endif
                }
            }
            .navigationTitle("跳过片头 / 片尾")
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { showSkipSettings = false }
                }
            }
        }
        #if os(iOS)
        .presentationDetents([.medium])
        #endif
    }

    private var batchDownloadSheet: some View {
        NavigationStack {
            List(currentEpisodes) { ep in
                let checked = batchSelectedIds.contains(ep.id)
                Button {
                    if checked { batchSelectedIds.remove(ep.id) } else { batchSelectedIds.insert(ep.id) }
                } label: {
                    HStack {
                        Image(systemName: checked ? "checkmark.circle.fill" : "circle")
                            .foregroundStyle(checked ? GlassPalette.accent : .secondary)
                        Text(ep.name)
                    }
                }
            }
            .navigationTitle("批量离线缓存 (\(batchSelectedIds.count))")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { showBatchDownload = false }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("开始缓存") {
                        let picked = currentEpisodes.filter { batchSelectedIds.contains($0.id) }
                        downloadManager.enqueueBatch(title: group.primary.name, cover: group.primary.pic, episodes: picked)
                        showBatchDownload = false
                        showToast("已将 \(picked.count) 集加入离线缓存")
                    }
                    .disabled(batchSelectedIds.isEmpty)
                }
            }
        }
    }

    // MARK: - Helpers

    private func actionChip(icon: String, label: String, highlighted: Bool = false, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 5) {
                Image(systemName: icon)
                Text(label)
            }
            .font(.caption.weight(.medium))
            .foregroundStyle(highlighted ? GlassPalette.accentGlow : GlassPalette.textPrimary)
            .padding(.horizontal, 11)
            .padding(.vertical, 7)
            .glassCard(cornerRadius: 999, selected: highlighted)
        }
        .buttonStyle(.plain)
    }

    private func restoreHistoryProgress() {
        let norm = VodAggregator.normalizeTitle(group.primary.name)
        if let hist = store.watchHistory.first(where: { VodAggregator.normalizeTitle($0.title) == norm }) {
            selectedEpisodeIndex = max(0, hist.episodeIndex)
            resumePositionMs = hist.positionMs
            if let matched = group.variants.first(where: { $0.sourceKey == hist.sourceKey }) {
                selectedVariant = matched
            }
        }
    }

    private func loadCurrentVariant() async {
        _ = await vm.loadDetail(item: selectedVariant, sources: store.allVodSources)
        if selectedEpisodeIndex >= currentEpisodes.count {
            selectedEpisodeIndex = max(0, currentEpisodes.count - 1)
        }
        triggerDanmakuForCurrentEpisode()
    }

    private func triggerDanmakuForCurrentEpisode() {
        guard let ep = activeEpisode else { return }
        vm.loadDanmaku(
            title: vm.activeDetail?.title ?? group.primary.name,
            year: vm.activeDetail?.year ?? group.primary.year,
            typeName: vm.activeDetail?.typeName ?? group.primary.typeName,
            episodeName: ep.name,
            episodeIndex: selectedEpisodeIndex,
            totalEpisodes: max(1, currentEpisodes.count),
            startPositionMs: resumePositionMs
        )
    }

    private func playNextEpisode() {
        let nextIdx = store.config.playOrderReverse ? selectedEpisodeIndex - 1 : selectedEpisodeIndex + 1
        guard nextIdx >= 0 && nextIdx < currentEpisodes.count else { return }
        resumePositionMs = 0
        selectedEpisodeIndex = nextIdx
        triggerDanmakuForCurrentEpisode()
        showToast("自动连播：\(currentEpisodes[nextIdx].name)")
    }

    private func autoFailoverToNextVariant() {
        triedVariantIds.insert(selectedVariant.id)
        let remaining = variants.filter { !triedVariantIds.contains($0.id) }
        guard !remaining.isEmpty else { return }
        // 优先选测速最快的备用源，否则顺延下一个
        let next = remaining.max { a, b in
            let sa = vm.speedOutcomes["\(a.sourceKey)_\(a.vodId)"]
            let sb = vm.speedOutcomes["\(b.sourceKey)_\(b.vodId)"]
            let scoreA = (sa?.ok == true) ? (sa?.speedKBps ?? 1) : (sa == nil ? 0 : -1)
            let scoreB = (sb?.ok == true) ? (sb?.speedKBps ?? 1) : (sb == nil ? 0 : -1)
            return scoreA < scoreB
        } ?? remaining[0]

        selectedVariant = next
        showToast("当前源播放失败，自动切换：\(next.sourceName)")
        Task { await loadCurrentVariant() }
    }

    private func reportWatchHistory(posMs: Int64, durMs: Int64) {
        if posMs > 0 { resumePositionMs = posMs }
        let epName = activeEpisode?.name ?? "第\(selectedEpisodeIndex + 1)集"
        store.upsertWatchHistory(WatchHistoryItem(
            sourceKey: selectedVariant.sourceKey,
            sourceName: selectedVariant.sourceName,
            sourceUrl: selectedVariant.sourceUrl,
            vodId: selectedVariant.vodId,
            title: group.primary.name,
            cover: group.primary.pic ?? vm.activeDetail?.cover,
            episodeIndex: selectedEpisodeIndex,
            episodeName: epName,
            positionMs: posMs,
            durationMs: durMs,
            updatedAt: Int64(Date().timeIntervalSince1970 * 1000)
        ))
    }

    private func toggleFavorite() {
        let fav = VodFavoriteItem(
            sourceKey: selectedVariant.sourceKey,
            sourceName: selectedVariant.sourceName,
            sourceUrl: selectedVariant.sourceUrl,
            vodId: selectedVariant.vodId,
            title: group.primary.name,
            cover: group.primary.pic ?? vm.activeDetail?.cover,
            remarks: vm.activeDetail?.remarks ?? group.primary.remarks,
            knownEpisodeCount: currentEpisodes.count,
            latestEpisodeName: currentEpisodes.last?.name,
            lastWatchedEpisodeIndex: selectedEpisodeIndex
        )
        store.toggleVodFavorite(fav)
        showToast(isFavorited ? "已加入追剧收藏" : "已取消追剧收藏")
    }

    private func showToast(_ msg: String) {
        withAnimation { toastText = msg }
        Task {
            try? await Task.sleep(nanoseconds: 2_200_000_000)
            if toastText == msg { withAnimation { toastText = nil } }
        }
    }
}
