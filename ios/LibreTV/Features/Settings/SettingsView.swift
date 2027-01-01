import SwiftUI
import UniformTypeIdentifiers

struct SettingsView: View {
    @EnvironmentObject private var store: SettingsStore
    @EnvironmentObject private var downloadManager: OfflineDownloadManager
    @EnvironmentObject private var lanServer: LanConfigServer
    @StateObject private var vm = SettingsViewModel()

    var onPlayLocalFile: ((URL, String) -> Void)? = nil

    @State private var showAddVodSheet = false
    @State private var editingVodKey: String? = nil
    @State private var newVodName = ""
    @State private var newVodUrl = ""
    @State private var newVodIsAdult = false
    @State private var showAddLiveSheet = false
    @State private var newLiveName = ""
    @State private var newLiveUrl = ""
    @State private var newLiveEpg = ""
    @State private var showFileImporter = false

    private var filteredVodSources: [SourceConfig] {
        let q = vm.sourceSearchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return store.allVodSources.filter { src in
            let matchQuery = q.isEmpty || src.name.lowercased().contains(q) || src.url.lowercased().contains(q)
            guard matchQuery else { return false }
            switch vm.sourceFilter {
            case .all: return true
            case .builtin: return src.origin == "default"
            case .enabled: return !store.disabledVodKeys.contains(src.key)
            case .disabled: return store.disabledVodKeys.contains(src.key)
            case .dead: return vm.healthResults[src.key]?.status == .dead
            case .adult: return src.isAdult
            }
        }
    }

    var body: some View {
        List {
            // 1. 局域网扫码配置推送（与 Android web_config.html 完全互通）
            Section("局域网网页推送控制台") {
                Toggle("开启网页配置服务", isOn: Binding(
                    get: { lanServer.isRunning },
                    set: { $0 ? lanServer.start() : lanServer.stop() }
                ))

                if lanServer.isRunning {
                    Toggle("需要 4 位访问码鉴权", isOn: Binding(
                        get: { lanServer.requirePin },
                        set: { lanServer.setRequirePin($0) }
                    ))

                    HStack(spacing: 14) {
                        #if canImport(UIKit)
                        if let qrImg = LanConfigServer.generateQRCodeImage(from: lanServer.qrUrl) {
                            Image(uiImage: qrImg)
                                .interpolation(.none)
                                .resizable()
                                .frame(width: 112, height: 112)
                                .padding(6)
                                .background(Color.white, in: RoundedRectangle(cornerRadius: 10))
                        }
                        #endif
                        VStack(alignment: .leading, spacing: 6) {
                            Text(lanServer.primaryUrl.isEmpty ? "正在检测局域网 IP..." : lanServer.primaryUrl)
                                .font(.caption.monospaced())
                                .foregroundStyle(GlassPalette.accentGlow)
                            if lanServer.requirePin {
                                Text("访问码：\(lanServer.pin)")
                                    .font(.headline.monospacedDigit())
                                    .foregroundStyle(GlassPalette.textPrimary)
                            }
                            Button("刷新网络 / 更换访问码") {
                                lanServer.refreshNetworkAndPin(regenerate: true)
                            }
                            .font(.caption)
                            .buttonStyle(.bordered)
                        }
                    }

                    if let err = lanServer.errorMessage {
                        Text(err).font(.caption2).foregroundStyle(.orange)
                    }

                    if !lanServer.recentLogs.isEmpty {
                        ForEach(lanServer.recentLogs.prefix(4)) { entry in
                            Text("[\(entry.time)] \(entry.message)")
                                .font(.caption2)
                                .foregroundStyle(GlassPalette.textMuted)
                        }
                    }
                }
            }
            .listRowBackground(Color.white.opacity(0.06))

            // 2. 配置同步（LibreTV-Settings v2.0.0 + TVBox 订阅 + 文件导入导出）
            Section("配置同步（LibreTV + TVBox 双生态）") {
                TextField("粘贴订阅 URL 或 JSON（支持 LibreTV / TVBox / M3U）", text: $vm.subscriptionInput)
                HStack(spacing: 10) {
                    Button(vm.isImporting ? "导入中..." : "导入") {
                        Task { await vm.importConfig(from: vm.subscriptionInput, into: store) }
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(vm.isImporting || vm.subscriptionInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)

                    #if os(iOS)
                    Button("从文件导入") { showFileImporter = true }
                        .buttonStyle(.bordered)

                    ShareLink(item: vm.buildExportJson(store: store)) {
                        Label("导出 JSON", systemImage: "square.and.arrow.up")
                    }
                    .buttonStyle(.bordered)
                    #endif
                }
                if let banner = vm.statusBanner {
                    Text(banner).font(.caption).foregroundStyle(GlassPalette.accentGlow)
                }
            }
            .listRowBackground(Color.white.opacity(0.06))

            // 3. 点播源管理（含 6 维筛选：全部 / 内置 / 已启用 / 已停用 / 失效 / 18+）
            Section {
                HStack(spacing: 8) {
                    TextField("搜索点播源名称或域名...", text: $vm.sourceSearchQuery)
                    Button {
                        editingVodKey = nil
                        newVodName = ""
                        newVodUrl = ""
                        newVodIsAdult = false
                        showAddVodSheet = true
                    } label: {
                        Image(systemName: "plus.circle.fill").foregroundStyle(GlassPalette.accent)
                    }
                    .buttonStyle(.plain)
                }

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 7) {
                        ForEach(VodSourceFilterTab.allCases) { tab in
                            GlassPillTab(title: "\(tab.rawValue) (\(countForTab(tab)))", selected: vm.sourceFilter == tab) {
                                vm.sourceFilter = tab
                            }
                        }
                    }
                    .padding(.vertical, 3)
                }

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        Button(vm.isBatchChecking ? "停止测活 (\(vm.batchProgressText))" : "批量测活") {
                            vm.toggleBatchCheck(sources: filteredVodSources)
                        }
                        .buttonStyle(.bordered)

                        Button("全启用") {
                            store.setVodSourcesEnabled(filteredVodSources.map(\.key), enabled: true)
                        }
                        .buttonStyle(.bordered)

                        Button("全停用") {
                            store.setVodSourcesEnabled(filteredVodSources.map(\.key), enabled: false)
                        }
                        .buttonStyle(.bordered)

                        if countForTab(.dead) > 0 {
                            Button("清理失效源") {
                                let removed = vm.removeDeadCustomSources(from: store)
                                vm.statusBanner = "已清理 \(removed) 个失效自定义点播源"
                            }
                            .buttonStyle(.bordered)
                            .tint(.red)
                        }
                    }
                }

                ForEach(filteredVodSources) { src in
                    let isEnabled = !store.disabledVodKeys.contains(src.key)
                    let health = vm.healthResults[src.key]
                    HStack(spacing: 10) {
                        VStack(alignment: .leading, spacing: 3) {
                            HStack(spacing: 6) {
                                Text(src.name).foregroundStyle(GlassPalette.textPrimary)
                                if src.isAdult {
                                    Text("18+")
                                        .font(.caption2.bold())
                                        .padding(.horizontal, 5)
                                        .padding(.vertical, 1)
                                        .background(Color.red.opacity(0.32), in: Capsule())
                                }
                                if let health {
                                    healthBadge(health)
                                }
                            }
                            Text(src.url)
                                .font(.caption2)
                                .foregroundStyle(GlassPalette.textMuted)
                                .lineLimit(1)
                        }
                        Spacer()
                        Button { vm.checkSingleSource(src) } label: {
                            Image(systemName: "bolt.horizontal.circle").foregroundStyle(GlassPalette.textSecondary)
                        }
                        .buttonStyle(.plain)

                        Button(isEnabled ? "启用" : "停用") {
                            store.toggleVodSourceEnabled(src.key)
                        }
                        .buttonStyle(.bordered)
                        .tint(isEnabled ? GlassPalette.accent : .gray)
                    }
                    .contextMenu {
                        if src.origin != "default" {
                            Button {
                                editingVodKey = src.key
                                newVodName = src.name
                                newVodUrl = src.url
                                newVodIsAdult = src.isAdult
                                showAddVodSheet = true
                            } label: {
                                Label("编辑此源", systemImage: "pencil")
                            }
                            Button(role: .destructive) {
                                store.deleteCustomVodSource(src.key)
                            } label: {
                                Label("删除此源", systemImage: "trash")
                            }
                        }
                    }
                }
                .onMove { offsets, dest in
                    store.moveVodSources(from: offsets, to: dest)
                }
            } header: {
                Text("点播源管理 (\(filteredVodSources.count))")
            }
            .listRowBackground(Color.white.opacity(0.06))

            // 3b. 直播源管理（内置 / 远程 M3U / 本地 M3U 增删与 EPG 配置）
            Section {
                HStack(spacing: 10) {
                    Button {
                        showAddLiveSheet = true
                    } label: {
                        Label("添加远程 M3U", systemImage: "plus.circle.fill")
                    }
                    .buttonStyle(.borderedProminent)

                    #if os(iOS)
                    Button("导入本地 M3U") {
                        showFileImporter = true
                    }
                    .buttonStyle(.bordered)
                    #endif
                }

                ForEach(store.allLiveSources) { live in
                    let isLocal = live.url.hasPrefix(SettingsStore.localM3uScheme)
                    let isBuiltin = live.origin == "default"
                    HStack(spacing: 10) {
                        VStack(alignment: .leading, spacing: 3) {
                            HStack(spacing: 6) {
                                Text(live.name).foregroundStyle(GlassPalette.textPrimary)
                                Text(isBuiltin ? "内置" : (isLocal ? "本地 M3U" : "远程"))
                                    .font(.caption2.bold())
                                    .foregroundStyle(isBuiltin ? GlassPalette.accentGlow : GlassPalette.textSecondary)
                                    .padding(.horizontal, 5)
                                    .padding(.vertical, 1)
                                    .background(Color.white.opacity(0.1), in: Capsule())
                                if let epg = live.epg, !epg.isEmpty {
                                    Text("EPG")
                                        .font(.caption2.bold())
                                        .foregroundStyle(.green)
                                }
                            }
                            Text(isLocal ? "已持久化存储在本地沙盒" : live.url)
                                .font(.caption2)
                                .foregroundStyle(GlassPalette.textMuted)
                                .lineLimit(1)
                        }
                        Spacer()
                        if !isBuiltin {
                            Button(role: .destructive) {
                                store.deleteCustomLiveSource(live.key)
                            } label: {
                                Image(systemName: "trash")
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            } header: {
                Text("直播源管理 (\(store.allLiveSources.count))")
            }
            .listRowBackground(Color.white.opacity(0.06))

            // 4. 离线缓存管理
            Section("离线缓存下载 (\(downloadManager.tasks.count))") {
                if downloadManager.tasks.isEmpty {
                    Text("暂无离线缓存任务，可在影片详情页点击「缓存本集」或「批量缓存」")
                        .font(.caption)
                        .foregroundStyle(GlassPalette.textMuted)
                } else {
                    ForEach(downloadManager.tasks) { task in
                        HStack(spacing: 10) {
                            VStack(alignment: .leading, spacing: 4) {
                                Text("\(task.title) · \(task.episodeName)")
                                    .font(.subheadline)
                                    .foregroundStyle(GlassPalette.textPrimary)
                                    .lineLimit(1)
                                ProgressView(value: task.progress)
                                    .tint(task.status == .completed ? .green : GlassPalette.accent)
                                Text(downloadStatusText(task))
                                    .font(.caption2)
                                    .foregroundStyle(GlassPalette.textMuted)
                            }
                            Spacer()
                            if task.status == .completed, let url = downloadManager.localPlaybackURL(for: task) {
                                Button("播放") {
                                    onPlayLocalFile?(url, "\(task.title) · \(task.episodeName)")
                                }
                                .buttonStyle(.borderedProminent)
                            } else if task.status == .downloading {
                                Button("暂停") { downloadManager.pause(taskId: task.id) }
                                    .buttonStyle(.bordered)
                            } else {
                                Button("继续") { downloadManager.resume(taskId: task.id) }
                                    .buttonStyle(.bordered)
                            }
                            Button(role: .destructive) {
                                downloadManager.remove(taskId: task.id)
                            } label: {
                                Image(systemName: "trash")
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }
            .listRowBackground(Color.white.opacity(0.06))

            // 5. 偏好与高级设置
            Section("偏好与高级设置") {
                Toggle("过滤成人内容（同步控制首页扩展榜单与 18+ 源）", isOn: $store.config.filterAdult)
                    .onChange(of: store.config.filterAdult) { _ in store.saveConfig() }
                Toggle("深色液态玻璃主题", isOn: $store.config.darkTheme)
                    .onChange(of: store.config.darkTheme) { _ in store.saveConfig() }
                Toggle("进入直播自动续播上次频道", isOn: $store.config.autoResumeLastLive)
                    .onChange(of: store.config.autoResumeLastLive) { _ in store.saveConfig() }
                #if os(iOS)
                Stepper("默认跳过片头：\(store.config.skipIntroSec) 秒", value: $store.config.skipIntroSec, in: 0...180, step: 5)
                    .onChange(of: store.config.skipIntroSec) { _ in store.saveConfig() }
                #else
                HStack {
                    Text("默认跳过片头：\(store.config.skipIntroSec) 秒")
                    Spacer()
                    Button("-10s") { store.config.skipIntroSec = max(0, store.config.skipIntroSec - 10); store.saveConfig() }
                    Button("+10s") { store.config.skipIntroSec = min(180, store.config.skipIntroSec + 10); store.saveConfig() }
                }
                #endif

                TextField("自定义 XMLTV EPG 地址（支持 .xml / .xml.gz）", text: $store.config.customEpgUrl)
                    .onSubmit { store.saveConfig() }
                TextField("自定义回退代理模板（可选，如 https://proxy/?url=）", text: $store.config.fallbackProxyUrl)
                    .onSubmit { store.saveConfig() }

                Button("清除封面图片缓存") {
                    GlassImageLoader.shared.clearCache()
                    vm.statusBanner = "已清理图片磁盘与内存缓存"
                }
            }
            .listRowBackground(Color.white.opacity(0.06))
        }
        #if os(iOS)
        .scrollContentBackground(.hidden)
        .fileImporter(
            isPresented: $showFileImporter,
            allowedContentTypes: [.json, .plainText, .data]
        ) { result in
            if case let .success(url) = result {
                let accessed = url.startAccessingSecurityScopedResource()
                defer { if accessed { url.stopAccessingSecurityScopedResource() } }
                if let text = try? String(contentsOf: url, encoding: .utf8) {
                    Task { await vm.importConfig(from: text, into: store) }
                }
            }
        }
        #endif
        .background(GlassBackgroundView())
        .navigationTitle("设置")
        .sheet(isPresented: $showAddVodSheet) {
            NavigationStack {
                Form {
                    TextField("源名称（如：量子资源）", text: $newVodName)
                    TextField("Apple CMS V10 接口 URL", text: $newVodUrl)
                    Toggle("标记为 18+ 成人源", isOn: $newVodIsAdult)
                }
                .navigationTitle(editingVodKey == nil ? "添加点播源" : "编辑点播源")
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("取消") { showAddVodSheet = false }
                    }
                    ToolbarItem(placement: .confirmationAction) {
                        Button("保存") {
                            if let editKey = editingVodKey {
                                store.updateCustomVodSource(key: editKey, name: newVodName, url: newVodUrl, isAdult: newVodIsAdult)
                            } else {
                                store.addCustomVodSource(name: newVodName, url: newVodUrl, isAdult: newVodIsAdult)
                            }
                            editingVodKey = nil
                            newVodName = ""
                            newVodUrl = ""
                            newVodIsAdult = false
                            showAddVodSheet = false
                        }
                        .disabled(newVodUrl.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                }
            }
            #if os(iOS)
            .presentationDetents([.medium])
            #endif
        }
        .sheet(isPresented: $showAddLiveSheet) {
            NavigationStack {
                Form {
                    TextField("直播源名称（如：自家宽带 IPTV）", text: $newLiveName)
                    TextField("M3U 订阅链接（http/https）", text: $newLiveUrl)
                    TextField("可选：XMLTV EPG 节目单链接（.xml / .xml.gz）", text: $newLiveEpg)
                }
                .navigationTitle("添加远程直播源")
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("取消") { showAddLiveSheet = false }
                    }
                    ToolbarItem(placement: .confirmationAction) {
                        Button("保存") {
                            store.addCustomLiveSource(name: newLiveName, url: newLiveUrl, epg: newLiveEpg)
                            newLiveName = ""
                            newLiveUrl = ""
                            newLiveEpg = ""
                            showAddLiveSheet = false
                        }
                        .disabled(newLiveUrl.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                }
            }
            #if os(iOS)
            .presentationDetents([.medium])
            #endif
        }
    }

    private func countForTab(_ tab: VodSourceFilterTab) -> Int {
        store.allVodSources.filter { src in
            switch tab {
            case .all: return true
            case .builtin: return src.origin == "default"
            case .enabled: return !store.disabledVodKeys.contains(src.key)
            case .disabled: return store.disabledVodKeys.contains(src.key)
            case .dead: return vm.healthResults[src.key]?.status == .dead
            case .adult: return src.isAdult
            }
        }.count
    }

    @ViewBuilder
    private func healthBadge(_ health: SourceHealthResult) -> some View {
        switch health.status {
        case .checking:
            ProgressView().scaleEffect(0.6)
        case .alive:
            Text("\(health.latencyMs)ms")
                .font(.caption2.bold())
                .foregroundStyle(.green)
        case .dead:
            Text("失效")
                .font(.caption2.bold())
                .foregroundStyle(.red)
        case .unknown:
            EmptyView()
        }
    }

    private func downloadStatusText(_ task: DownloadTaskItem) -> String {
        switch task.status {
        case .queued: return "排队中"
        case .downloading: return "下载中 \(Int(task.progress * 100))%"
        case .paused: return "已暂停 \(Int(task.progress * 100))%"
        case .completed: return "已完成（可离线播放）"
        case .failed: return "失败：\(task.errorMessage ?? "未知错误")"
        }
    }
}
