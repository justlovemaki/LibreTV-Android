import SwiftUI

struct IptvView: View {
    @EnvironmentObject private var store: SettingsStore
    @StateObject private var vm = IptvViewModel()

    @State private var showFullscreenLive = false
    @State private var showChannelDrawer = false

    var body: some View {
        VStack(spacing: 10) {
            // 1. 播放器 + 切台与全屏控制
            if let active = vm.activeChannel, let url = URL(string: active.url) {
                Group {
                    if showFullscreenLive {
                        ZStack {
                            Color.black
                            Label("全屏直播中...", systemImage: "tv")
                                .font(.caption)
                                .foregroundStyle(GlassPalette.textMuted)
                        }
                    } else {
                        GlassPlayerView(
                            streamURL: url,
                            title: active.name,
                            isLive: true,
                            onRequestFullscreen: { showFullscreenLive = true }
                        )
                    }
                }
                .aspectRatio(16 / 9, contentMode: .fit)
                .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                .padding(.horizontal)

                // 当前频道 + XMLTV 节目单卡片
                HStack(spacing: 10) {
                    VStack(alignment: .leading, spacing: 3) {
                        HStack(spacing: 6) {
                            Text(active.name)
                                .font(.subheadline.bold())
                                .foregroundStyle(GlassPalette.textPrimary)
                            if let cur = vm.activeEpg?.current {
                                Text("正在播：\(cur.title)")
                                    .font(.caption)
                                    .foregroundStyle(GlassPalette.accentGlow)
                                    .lineLimit(1)
                            }
                        }
                        if let next = vm.activeEpg?.next {
                            Text("稍后：\(next.title)")
                                .font(.caption2)
                                .foregroundStyle(GlassPalette.textMuted)
                                .lineLimit(1)
                        }
                    }
                    Spacer()
                    Button { vm.switchRelative(delta: -1, favorites: store.liveFavorites, store: store) } label: {
                        Image(systemName: "chevron.up.circle.fill").font(.title3)
                    }
                    Button { vm.switchRelative(delta: 1, favorites: store.liveFavorites, store: store) } label: {
                        Image(systemName: "chevron.down.circle.fill").font(.title3)
                    }
                    Button { store.toggleLiveFavorite(active.url) } label: {
                        Image(systemName: store.liveFavorites.contains(active.url) ? "star.fill" : "star")
                            .foregroundStyle(store.liveFavorites.contains(active.url) ? .yellow : GlassPalette.textSecondary)
                    }
                    Button { showFullscreenLive = true } label: {
                        Image(systemName: "arrow.up.left.and.arrow.down.right")
                            .foregroundStyle(GlassPalette.accent)
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .glassCard(cornerRadius: 12)
                .padding(.horizontal)
            }

            // 2. 直播源切换 + 测活工具栏
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 7) {
                    ForEach(store.allLiveSources) { src in
                        GlassPillTab(title: src.name, selected: vm.selectedSourceKey == src.key) {
                            Task { await vm.loadSource(src, store: store) }
                        }
                    }
                    GlassPillTab(title: vm.isProbing ? "停止测活" : "频道测活", selected: vm.isProbing) {
                        vm.toggleProbe(favorites: store.liveFavorites)
                    }
                    if !vm.probeResults.isEmpty {
                        GlassPillTab(title: "仅看可用", selected: vm.onlyAliveFilter) {
                            vm.onlyAliveFilter.toggle()
                        }
                    }
                }
                .padding(.horizontal)
            }

            // 3. 搜索 + 频道分组
            HStack(spacing: 8) {
                Image(systemName: "magnifyingglass").foregroundStyle(GlassPalette.textMuted)
                TextField("搜索频道名...", text: $vm.searchQuery)
                if !vm.searchQuery.isEmpty {
                    Button { vm.searchQuery = "" } label: {
                        Image(systemName: "xmark.circle.fill").foregroundStyle(GlassPalette.textMuted)
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 7)
            .glassCard(cornerRadius: 10)
            .padding(.horizontal)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 7) {
                    ForEach(vm.groups(favorites: store.liveFavorites), id: \.self) { group in
                        GlassPillTab(title: group, selected: vm.selectedGroup == group) {
                            vm.selectedGroup = group
                        }
                    }
                }
                .padding(.horizontal)
            }

            // 4. 频道列表
            let list = vm.filteredChannels(favorites: store.liveFavorites)
            if vm.isLoading && vm.channels.isEmpty {
                ProgressView("正在加载 M3U 直播频道...")
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if let err = vm.errorMessage, vm.channels.isEmpty {
                VStack(spacing: 8) {
                    Text("加载失败：\(err)").font(.caption).foregroundStyle(GlassPalette.textSecondary)
                    if let first = store.allLiveSources.first {
                        Button("重试") { Task { await vm.loadSource(first, store: store) } }
                            .buttonStyle(.borderedProminent)
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                List(list) { ch in
                    channelRow(ch)
                        .listRowBackground(Color.white.opacity(0.05))
                }
                #if os(iOS)
                .scrollContentBackground(.hidden)
                #endif
            }
        }
        .background(GlassBackgroundView())
        .navigationTitle("IPTV 直播")
        .fullScreenCover(isPresented: $showFullscreenLive) {
            fullscreenLiveModal
        }
        .task {
            if vm.channels.isEmpty, let first = store.allLiveSources.first {
                await vm.loadSource(first, store: store)
            }
        }
    }

    // MARK: - 全屏沉浸直播 + 侧边选台抽屉 + tvOS 遥控器切台

    private var fullscreenLiveModal: some View {
        ZStack(alignment: .leading) {
            if let active = vm.activeChannel, let url = URL(string: active.url) {
                GlassPlayerView(
                    streamURL: url,
                    title: active.name,
                    isLive: true,
                    isFullscreen: true
                )
                .ignoresSafeArea()
            } else {
                Color.black.ignoresSafeArea()
            }

            // 顶部退出 & 选台抽屉按钮 + 右侧上下切台按钮
            VStack {
                HStack {
                    Button {
                        showChannelDrawer = false
                        showFullscreenLive = false
                    } label: {
                        Image(systemName: "xmark")
                            .font(.headline)
                            .foregroundStyle(.white)
                            .padding(10)
                            .background(.ultraThinMaterial, in: Circle())
                    }
                    .padding()

                    Button {
                        withAnimation(.easeInOut(duration: 0.22)) { showChannelDrawer.toggle() }
                    } label: {
                        Label("选台抽屉", systemImage: "list.bullet.rectangle")
                            .font(.caption.bold())
                            .foregroundStyle(.white)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 8)
                            .background(.ultraThinMaterial, in: Capsule())
                    }

                    Spacer()

                    HStack(spacing: 8) {
                        Button { vm.switchRelative(delta: -1, favorites: store.liveFavorites, store: store) } label: {
                            Image(systemName: "chevron.up")
                                .font(.subheadline.bold())
                                .foregroundStyle(.white)
                                .frame(width: 34, height: 34)
                                .background(.ultraThinMaterial, in: Circle())
                        }
                        Button { vm.switchRelative(delta: 1, favorites: store.liveFavorites, store: store) } label: {
                            Image(systemName: "chevron.down")
                                .font(.subheadline.bold())
                                .foregroundStyle(.white)
                                .frame(width: 34, height: 34)
                                .background(.ultraThinMaterial, in: Circle())
                        }
                    }
                    .padding()
                }
                Spacer()
            }

            // 左侧选台抽屉（分组 + 收藏 + EPG + 频道列表）
            if showChannelDrawer {
                VStack(alignment: .leading, spacing: 10) {
                    HStack {
                        Text("电视频道 (\(vm.filteredChannels(favorites: store.liveFavorites).count))")
                            .font(.headline)
                            .foregroundStyle(.white)
                        Spacer()
                        Button {
                            withAnimation { showChannelDrawer = false }
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .foregroundStyle(.white.opacity(0.7))
                        }
                    }

                    if let cur = vm.activeEpg?.current {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("当前节目：\(cur.title)")
                                .font(.caption.bold())
                                .foregroundStyle(GlassPalette.accentGlow)
                                .lineLimit(1)
                            if let next = vm.activeEpg?.next {
                                Text("下档节目：\(next.title)")
                                    .font(.caption2)
                                    .foregroundStyle(.white.opacity(0.7))
                                    .lineLimit(1)
                            }
                        }
                        .padding(8)
                        .glassCard(cornerRadius: 10)
                    }

                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 6) {
                            ForEach(vm.groups(favorites: store.liveFavorites), id: \.self) { group in
                                GlassPillTab(title: group, selected: vm.selectedGroup == group) {
                                    vm.selectedGroup = group
                                }
                            }
                        }
                    }

                    ScrollView {
                        LazyVStack(spacing: 6) {
                            ForEach(vm.filteredChannels(favorites: store.liveFavorites)) { ch in
                                channelRow(ch, closeDrawerOnSelect: true)
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 8)
                                    .glassCard(cornerRadius: 10, selected: vm.activeChannel?.id == ch.id)
                            }
                        }
                    }
                }
                .padding()
                .frame(width: 310)
                .background(.ultraThinMaterial)
                .transition(.move(edge: .leading))
            }
        }
        #if os(tvOS)
        .onMoveCommand { direction in
            switch direction {
            case .up:
                if !showChannelDrawer {
                    vm.switchRelative(delta: -1, favorites: store.liveFavorites, store: store)
                }
            case .down:
                if !showChannelDrawer {
                    vm.switchRelative(delta: 1, favorites: store.liveFavorites, store: store)
                }
            case .left:
                withAnimation { showChannelDrawer = true }
            case .right:
                withAnimation { showChannelDrawer = false }
            @unknown default:
                break
            }
        }
        #endif
    }

    private func channelRow(_ ch: LiveChannel, closeDrawerOnSelect: Bool = false) -> some View {
        let isFav = store.liveFavorites.contains(ch.url)
        let probe = vm.probeResults[ch.url]
        return Button {
            vm.selectChannel(ch, store: store)
            if closeDrawerOnSelect {
                withAnimation { showChannelDrawer = false }
            }
        } label: {
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(ch.name)
                        .font(.body.weight(vm.activeChannel?.id == ch.id ? .semibold : .regular))
                        .foregroundStyle(GlassPalette.textPrimary)
                        .lineLimit(1)
                    if let group = ch.group {
                        Text(group)
                            .font(.caption2)
                            .foregroundStyle(GlassPalette.textMuted)
                            .lineLimit(1)
                    }
                }
                Spacer()
                if let probe {
                    Text(probe.ok ? "\(probe.latencyMs)ms" : "失效")
                        .font(.caption2.bold())
                        .foregroundStyle(probe.ok ? (probe.latencyMs < 900 ? .green : .orange) : .red)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(Color.white.opacity(0.08), in: Capsule())
                }
                if isFav {
                    Image(systemName: "star.fill").font(.caption).foregroundStyle(.yellow)
                }
                if vm.activeChannel?.id == ch.id {
                    Image(systemName: "waveform").foregroundStyle(GlassPalette.accent)
                }
            }
        }
        .buttonStyle(.plain)
    }
}
