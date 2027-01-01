import CoreImage
import CoreImage.CIFilterBuiltins
import Darwin
import Foundation
import Network
#if canImport(UIKit)
import UIKit
#endif

struct WebPushLogEntry: Identifiable, Sendable {
    let id = UUID()
    let time: String
    let message: String
}

/// 基于 Apple `Network.framework` (`NWListener`) 的零依赖局域网网页配置推送服务器：
/// - 直接复用与 Android 完全一致的 `web_config.html` 控制台与全套 `/api/*` 协议；
/// - 内置 4 位随机访问码鉴权、`CoreImage` 二维码生成与 Wi-Fi IPv4 探测。
@MainActor
final class LanConfigServer: ObservableObject {
    @Published var isRunning: Bool = false
    @Published var port: UInt16 = 0
    @Published var lanIps: [String] = []
    @Published var primaryUrl: String = ""
    @Published var qrUrl: String = ""
    @Published var pin: String = String(Int.random(in: 1000...9999))
    @Published var requirePin: Bool = true
    @Published var errorMessage: String?
    @Published var recentLogs: [WebPushLogEntry] = []

    var onPushDirectPlay: ((_ url: String, _ title: String) -> Void)?
    var onPushSearch: ((_ keyword: String) -> Void)?
    var onPushFavoritePlay: ((_ fav: VodFavoriteItem) -> Void)?

    private weak var store: SettingsStore?
    private var listener: NWListener?
    private let queue = DispatchQueue(label: "com.libretv.ios.lanserver", qos: .userInitiated)
    private lazy var htmlContent: String = {
        if let url = Bundle.main.url(forResource: "web_config", withExtension: "html"),
           let text = try? String(contentsOf: url, encoding: .utf8) {
            return text
        }
        return "<html><body style='font-family:sans-serif;padding:24px'><h2>LibreTV LAN Console</h2><p>web_config.html not found in bundle.</p></body></html>"
    }()

    func attach(store: SettingsStore) {
        self.store = store
    }

    func start() {
        stop()
        errorMessage = nil
        do {
            let params = NWParameters.tcp
            let nwListener = try NWListener(using: params, on: .any)
            #if canImport(UIKit)
            let serviceName = String("LibreTV-\(UIDevice.current.name)".prefix(32))
            #else
            let serviceName = "LibreTV-Apple"
            #endif
            nwListener.service = NWListener.Service(name: serviceName, type: "_libretv._tcp")
            nwListener.stateUpdateHandler = { [weak self] state in
                Task { @MainActor [weak self] in
                    guard let self else { return }
                    switch state {
                    case .ready:
                        if let boundPort = nwListener.port?.rawValue {
                            self.port = boundPort
                            self.isRunning = true
                            self.refreshNetworkAndPin(regenerate: false)
                        }
                    case let .failed(err):
                        self.errorMessage = err.localizedDescription
                        self.isRunning = false
                    default:
                        break
                    }
                }
            }
            nwListener.newConnectionHandler = { [weak self] conn in
                self?.handleConnection(conn)
            }
            nwListener.start(queue: queue)
            self.listener = nwListener
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func stop() {
        listener?.cancel()
        listener = nil
        isRunning = false
        port = 0
        primaryUrl = ""
        qrUrl = ""
    }

    func refreshNetworkAndPin(regenerate: Bool) {
        if regenerate { pin = String(Int.random(in: 1000...9999)) }
        let ips = Self.detectLanIPv4Addresses()
        lanIps = ips
        let mainIp = ips.first ?? "127.0.0.1"
        if isRunning && port > 0 {
            primaryUrl = "http://\(mainIp):\(port)"
            qrUrl = requirePin ? "\(primaryUrl)/?pin=\(pin)" : "\(primaryUrl)/"
            errorMessage = ips.isEmpty ? "未检测到局域网 Wi-Fi IP，请确认已连接同一路由器" : nil
        }
    }

    func setRequirePin(_ required: Bool) {
        requirePin = required
        if isRunning && !primaryUrl.isEmpty {
            qrUrl = required ? "\(primaryUrl)/?pin=\(pin)" : "\(primaryUrl)/"
        }
    }

    #if canImport(UIKit)
    static func generateQRCodeImage(from text: String) -> UIImage? {
        guard !text.isEmpty else { return nil }
        let context = CIContext()
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(text.utf8)
        filter.correctionLevel = "M"
        guard let output = filter.outputImage else { return nil }
        let scaled = output.transformed(by: CGAffineTransform(scaleX: 8, y: 8))
        guard let cgImg = context.createCGImage(scaled, from: scaled.extent) else { return nil }
        return UIImage(cgImage: cgImg)
    }
    #endif

    // MARK: - HTTP Connection Handling

    nonisolated private func handleConnection(_ conn: NWConnection) {
        conn.start(queue: queue)
        receiveFullRequest(conn: conn, buffer: Data())
    }

    nonisolated private func receiveFullRequest(conn: NWConnection, buffer: Data) {
        conn.receive(minimumIncompleteLength: 1, maximumLength: 65536) { [weak self] data, _, isComplete, error in
            guard let self else { conn.cancel(); return }
            var acc = buffer
            if let data { acc.append(data) }

            if let parsed = Self.tryParseHttpRequest(acc) {
                Task {
                    let responseData = await self.routeRequest(parsed)
                    conn.send(content: responseData, completion: .contentProcessed { _ in
                        conn.cancel()
                    })
                }
                return
            }

            if isComplete || error != nil || acc.count > 4 * 1024 * 1024 {
                conn.cancel()
                return
            }
            self.receiveFullRequest(conn: conn, buffer: acc)
        }
    }

    private struct RawHttpRequest: Sendable {
        let method: String
        let path: String
        let queryParams: [String: String]
        let headers: [String: String]
        let body: String
    }

    nonisolated private static func tryParseHttpRequest(_ data: Data) -> RawHttpRequest? {
        guard let sepRange = data.range(of: Data("\r\n\r\n".utf8)) else { return nil }
        let headerData = data[..<sepRange.lowerBound]
        let bodyData = data[sepRange.upperBound...]
        guard let headerText = String(data: headerData, encoding: .utf8) else { return nil }

        let lines = headerText.components(separatedBy: "\r\n")
        guard let requestLine = lines.first else { return nil }
        let parts = requestLine.components(separatedBy: " ")
        guard parts.count >= 2 else { return nil }

        let method = parts[0].uppercased()
        let rawTarget = parts[1]
        var headers: [String: String] = [:]
        for line in lines.dropFirst() {
            if let colon = line.firstIndex(of: ":") {
                let k = String(line[..<colon]).trimmingCharacters(in: .whitespaces).lowercased()
                let v = String(line[line.index(after: colon)...]).trimmingCharacters(in: .whitespaces)
                headers[k] = v
            }
        }

        let contentLength = Int(headers["content-length"] ?? "0") ?? 0
        if bodyData.count < contentLength { return nil }

        let comp = URLComponents(string: "http://localhost\(rawTarget)")
        let path = comp?.path ?? rawTarget
        var query: [String: String] = [:]
        for item in comp?.queryItems ?? [] {
            if let v = item.value { query[item.name] = v }
        }

        let exactBody = bodyData.prefix(contentLength)
        let bodyStr = String(data: exactBody, encoding: .utf8) ?? ""
        return RawHttpRequest(method: method, path: path, queryParams: query, headers: headers, body: bodyStr)
    }

    private func routeRequest(_ req: RawHttpRequest) async -> Data {
        if req.method == "OPTIONS" {
            return buildResponse(status: "204 No Content", contentType: "text/plain", body: Data())
        }
        if req.method == "GET" && (req.path == "/" || req.path == "/index.html") {
            return buildResponse(status: "200 OK", contentType: "text/html; charset=utf-8", body: Data(htmlContent.utf8))
        }
        if req.method == "GET" && req.path == "/api/ping" {
            let modelName: String
            #if canImport(UIKit)
            modelName = UIDevice.current.name
            #else
            modelName = "Apple Device"
            #endif
            let payload: [String: Any] = [
                "ok": true,
                "requirePin": requirePin,
                "device": modelName,
                "appVersion": Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "1.2.0",
            ]
            return jsonResponse(payload)
        }

        if requirePin {
            let provided = (req.headers["x-config-pin"]?.trimmingCharacters(in: .whitespaces)).flatMap { $0.isEmpty ? nil : $0 }
                ?? req.queryParams["pin"]?.trimmingCharacters(in: .whitespaces)
                ?? ""
            if provided != pin {
                return jsonResponse(["ok": false, "code": "UNAUTHORIZED", "error": "访问码错误，请查看 App 上的 4 位访问码"], status: "401 Unauthorized")
            }
        }

        guard let store else {
            return jsonResponse(["ok": false, "error": "Store 未就绪"], status: "500 Internal Server Error")
        }

        switch (req.method, req.path) {
        case ("GET", "/api/config"):
            return handleGetConfig(store: store)
        case ("GET", "/api/export"):
            let exported = (try? ConfigSyncManager.exportSettingsJson(
                config: store.config,
                customVodSources: store.customVodSources,
                selectedVodKeys: Set(store.allVodSources.map(\.key)).subtracting(store.disabledVodKeys),
                customLiveSources: store.customLiveSources,
                liveFavorites: store.liveFavorites,
                watchHistory: store.watchHistory,
                vodFavorites: store.vodFavorites
            )) ?? "{}"
            log("导出配置 JSON 到浏览器")
            return buildResponse(
                status: "200 OK",
                contentType: "application/json; charset=utf-8",
                extraHeaders: ["Content-Disposition": "attachment; filename=\"libretv-settings.json\""],
                body: Data(exported.utf8)
            )
        case ("POST", "/api/prefs"):
            return handleUpdatePrefs(body: req.body, store: store)
        case ("POST", "/api/vod/save"):
            return handleSaveVodSources(body: req.body, store: store)
        case ("POST", "/api/live/save"):
            return handleSaveLiveSources(body: req.body, store: store)
        case ("POST", "/api/import/subscription"):
            return await handleImportSubscription(body: req.body, store: store)
        case ("POST", "/api/import/raw"):
            return handleImportRaw(body: req.body, store: store)
        case ("POST", "/api/history/remove"):
            if let obj = parseObj(req.body), let title = obj["title"] as? String {
                store.removeWatchHistory(title: title)
                log("删除历史：\(title)")
            }
            return jsonResponse(["ok": true, "message": "已删除观看历史"])
        case ("POST", "/api/history/clear"):
            store.clearWatchHistory()
            log("清空全部观看历史")
            return jsonResponse(["ok": true, "message": "已清空观看历史"])
        case ("POST", "/api/favorites/remove"):
            if let obj = parseObj(req.body), let url = obj["url"] as? String {
                store.liveFavorites.remove(url)
                store.saveLiveFavorites()
            }
            return jsonResponse(["ok": true, "message": "已移除频道收藏"])
        case ("POST", "/api/favorites/clear"):
            store.liveFavorites.removeAll()
            store.saveLiveFavorites()
            log("清空直播收藏")
            return jsonResponse(["ok": true, "message": "已清空直播收藏"])
        case ("POST", "/api/vod-favorites/pin"):
            if let obj = parseObj(req.body), let title = obj["title"] as? String {
                store.togglePinVodFavorite(title: title)
                log("切换置顶：\(title)")
            }
            return jsonResponse(["ok": true, "message": "已更新置顶状态"])
        case ("POST", "/api/vod-favorites/remove"):
            if let obj = parseObj(req.body), let title = obj["title"] as? String {
                store.removeVodFavorite(title: title)
                log("移除追剧：\(title)")
            }
            return jsonResponse(["ok": true, "message": "已移除追剧收藏"])
        case ("POST", "/api/vod-favorites/clear"):
            store.clearVodFavorites()
            log("清空全部追剧收藏")
            return jsonResponse(["ok": true, "message": "已清空追剧收藏"])
        case ("POST", "/api/vod-favorites/play"):
            if let obj = parseObj(req.body), let title = obj["title"] as? String {
                let norm = VodAggregator.normalizeTitle(title)
                if let fav = store.vodFavorites.first(where: { VodAggregator.normalizeTitle($0.title) == norm }) {
                    onPushFavoritePlay?(fav)
                    log("推送追剧播放：\(fav.title)")
                    return jsonResponse(["ok": true, "message": "已推送播放《\(fav.title)》"])
                }
            }
            return jsonResponse(["ok": false, "error": "未找到该追剧收藏"], status: "400 Bad Request")
        case ("POST", "/api/push/play"):
            return handlePushPlay(body: req.body)
        default:
            return jsonResponse(["ok": false, "error": "接口不存在: \(req.path)"], status: "404 Not Found")
        }
    }

    private func handleGetConfig(store: SettingsStore) -> Data {
        let vodSources = store.allVodSources.map { s -> [String: Any] in
            [
                "key": s.key, "name": s.name, "url": s.url, "detail": s.detail ?? "",
                "isAdult": s.isAdult, "origin": s.origin, "enabled": !store.disabledVodKeys.contains(s.key),
            ]
        }
        let liveSources = store.allLiveSources.map { s -> [String: Any] in
            [
                "key": s.key, "name": s.name, "url": s.url, "epg": s.epg ?? "",
                "origin": s.origin, "isLocalM3u": s.url.hasPrefix(SettingsStore.localM3uScheme),
            ]
        }
        let vodFavs = store.vodFavorites.map { f -> [String: Any] in
            [
                "title": f.title, "sourceKey": f.sourceKey, "sourceName": f.sourceName, "vodId": f.vodId,
                "remarks": f.remarks ?? "", "knownEpisodeCount": f.knownEpisodeCount,
                "latestEpisodeName": f.latestEpisodeName ?? "", "lastWatchedEpisodeIndex": f.lastWatchedEpisodeIndex,
                "hasUpdate": f.hasUpdate, "newEpisodeCount": f.newEpisodeCount, "pinned": f.pinned,
                "addedAt": f.addedAt, "updatedAt": f.updatedAt,
            ]
        }
        let history = store.watchHistory.map { h -> [String: Any] in
            [
                "title": h.title, "sourceKey": h.sourceKey, "sourceName": h.sourceName, "vodId": h.vodId,
                "episodeName": h.episodeName, "positionMs": h.positionMs, "updatedAt": h.updatedAt,
            ]
        }
        #if canImport(UIKit)
        let devModel = UIDevice.current.name
        let osVer = "\(UIDevice.current.systemName) \(UIDevice.current.systemVersion)"
        #else
        let devModel = "Apple Device"
        let osVer = "iOS"
        #endif

        let payload: [String: Any] = [
            "ok": true,
            "device": [
                "model": devModel,
                "androidVersion": osVer,
                "appVersion": Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "1.2.0",
            ],
            "serverConfig": [
                "fallbackProxyUrl": store.config.fallbackProxyUrl,
                "filterAdult": store.config.filterAdult,
                "enableMultiThreadBuffer": store.config.enableMultiThreadBuffer,
                "customEpgUrl": store.config.customEpgUrl,
                "darkTheme": store.config.darkTheme,
                "recommendSource": store.config.recommendSource,
            ],
            "vodSources": vodSources,
            "liveSources": liveSources,
            "favoriteChannels": Array(store.liveFavorites),
            "vodFavorites": vodFavs,
            "watchHistory": history,
        ]
        return jsonResponse(payload)
    }

    private func handleUpdatePrefs(body: String, store: SettingsStore) -> Data {
        guard let obj = parseObj(body) else { return jsonResponse(["ok": false, "error": "无效 JSON"], status: "400 Bad Request") }
        if let dark = obj["darkTheme"] as? Bool { store.config.darkTheme = dark }
        if let filter = obj["filterAdult"] as? Bool { store.config.filterAdult = filter }
        if let proxy = obj["fallbackProxyUrl"] as? String { store.config.fallbackProxyUrl = proxy.trimmingCharacters(in: .whitespaces) }
        if let epg = obj["customEpgUrl"] as? String { store.config.customEpgUrl = epg.trimmingCharacters(in: .whitespaces) }
        if let rec = obj["recommendSource"] as? String { store.config.recommendSource = rec }
        store.saveConfig()
        log("更新偏好设置")
        return jsonResponse(["ok": true, "message": "偏好设置已实时生效"])
    }

    private func handleSaveVodSources(body: String, store: SettingsStore) -> Data {
        guard let obj = parseObj(body), let arr = obj["sources"] as? [[String: Any]] else {
            return jsonResponse(["ok": false, "error": "缺少 sources"], status: "400 Bad Request")
        }
        var custom: [SourceConfig] = []
        var disabled = store.disabledVodKeys
        var seen = Set<String>()

        for (idx, item) in arr.enumerated() {
            let url = ((item["url"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let origin = (item["origin"] as? String) ?? "custom"
            let key = ((item["key"] as? String)?.isEmpty == false ? (item["key"] as! String) : "web_vod_\(idx)")
            let enabled = (item["enabled"] as? Bool) ?? true
            if enabled { disabled.remove(key) } else { disabled.insert(key) }

            if origin != "default", url.lowercased().hasPrefix("http"), seen.insert(url.lowercased()).inserted {
                custom.append(SourceConfig(
                    key: key,
                    name: (item["name"] as? String) ?? url,
                    url: url,
                    detail: (item["detail"] as? String)?.isEmpty == false ? (item["detail"] as? String) : nil,
                    isAdult: (item["isAdult"] as? Bool) ?? false,
                    origin: origin == "subscription" ? "subscription" : "custom"
                ))
            }
        }
        store.customVodSources = custom
        store.disabledVodKeys = disabled
        store.saveVodSources()
        store.saveDisabledVodKeys()
        log("同步点播源（\(custom.count) 个自定义源）")
        return jsonResponse(["ok": true, "message": "点播源已同步到 App"])
    }

    private func handleSaveLiveSources(body: String, store: SettingsStore) -> Data {
        guard let obj = parseObj(body), let arr = obj["sources"] as? [[String: Any]] else {
            return jsonResponse(["ok": false, "error": "缺少 sources"], status: "400 Bad Request")
        }
        var nextCustom: [LiveSourceConfig] = []
        for (idx, item) in arr.enumerated() {
            let origin = (item["origin"] as? String) ?? "custom"
            if origin == "default" { continue }
            let url = ((item["url"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            guard url.lowercased().hasPrefix("http") || url.hasPrefix(SettingsStore.localM3uScheme) else { continue }
            let key = (item["key"] as? String) ?? "web_live_\(idx)"
            nextCustom.append(LiveSourceConfig(key: key, name: (item["name"] as? String) ?? url, url: url, epg: item["epg"] as? String, origin: origin))
        }
        store.customLiveSources = nextCustom
        store.saveLiveSources()
        log("同步直播源（\(nextCustom.count) 个）")
        return jsonResponse(["ok": true, "message": "直播源已同步到 App"])
    }

    private func handleImportSubscription(body: String, store: SettingsStore) async -> Data {
        guard let obj = parseObj(body),
              let urlStr = (obj["url"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
              let url = URL(string: urlStr) else {
            return jsonResponse(["ok": false, "error": "无效订阅链接"], status: "400 Bad Request")
        }
        do {
            let raw = try await HTTPClient.shared.getString(url: url, userAgent: AppEndpoints.tvboxUserAgent)
            let bundle = try CmsAndM3uParser.parseSubscriptionJson(raw)
            store.applyImportedBundle(bundle)
            let msg = "已导入 \(bundle.sources.count) 个点播源、\(bundle.liveSources.count) 个直播源"
            log(msg)
            return jsonResponse(["ok": true, "message": msg])
        } catch {
            return jsonResponse(["ok": false, "error": error.localizedDescription], status: "400 Bad Request")
        }
    }

    private func handleImportRaw(body: String, store: SettingsStore) -> Data {
        guard let obj = parseObj(body),
              let content = (obj["content"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
              !content.isEmpty else {
            return jsonResponse(["ok": false, "error": "内容为空"], status: "400 Bad Request")
        }
        let fileName = (obj["fileName"] as? String) ?? "局域网推送 M3U"
        if content.uppercased().contains("#EXTM3U") || content.uppercased().contains("#EXTINF:") {
            let channels = CmsAndM3uParser.parseM3u(content)
            _ = store.saveLocalM3u(content: content, name: fileName)
            let msg = "已保存本地 M3U「\(fileName)」（\(channels.count) 频道）"
            log(msg)
            return jsonResponse(["ok": true, "message": msg])
        }
        do {
            let bundle = try CmsAndM3uParser.parseSubscriptionJson(content)
            store.applyImportedBundle(bundle)
            let msg = "已导入 \(bundle.sources.count) 点播源、\(bundle.liveSources.count) 直播源"
            log(msg)
            return jsonResponse(["ok": true, "message": msg])
        } catch {
            return jsonResponse(["ok": false, "error": error.localizedDescription], status: "400 Bad Request")
        }
    }

    private func handlePushPlay(body: String) -> Data {
        guard let obj = parseObj(body),
              let input = (obj["input"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
              !input.isEmpty else {
            return jsonResponse(["ok": false, "error": "请输入片名或视频直链"], status: "400 Bad Request")
        }
        let title = ((obj["title"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)).flatMap { $0.isEmpty ? nil : $0 } ?? "网页推送播放"
        let lower = input.lowercased()
        if lower.hasPrefix("http://") || lower.hasPrefix("https://") || lower.hasPrefix("rtmp://") || lower.hasPrefix("rtsp://") {
            onPushDirectPlay?(input, title)
            log("推送直链：\(title)")
            return jsonResponse(["ok": true, "message": "已推送至设备开始播放"])
        } else {
            onPushSearch?(input)
            log("推送搜索：\(input)")
            return jsonResponse(["ok": true, "message": "已推送搜索「\(input)」"])
        }
    }

    private func log(_ message: String) {
        let fmt = DateFormatter()
        fmt.dateFormat = "HH:mm:ss"
        recentLogs.insert(WebPushLogEntry(time: fmt.string(from: Date()), message: message), at: 0)
        if recentLogs.count > 12 { recentLogs = Array(recentLogs.prefix(12)) }
    }

    private func parseObj(_ text: String) -> [String: Any]? {
        guard let d = text.data(using: .utf8) else { return nil }
        return try? JSONSerialization.jsonObject(with: d) as? [String: Any]
    }

    private func jsonResponse(_ obj: [String: Any], status: String = "200 OK") -> Data {
        let body = (try? JSONSerialization.data(withJSONObject: obj)) ?? Data("{}".utf8)
        return buildResponse(status: status, contentType: "application/json; charset=utf-8", body: body)
    }

    private func buildResponse(status: String, contentType: String, extraHeaders: [String: String] = [:], body: Data) -> Data {
        var head = "HTTP/1.1 \(status)\r\n"
        head += "Content-Type: \(contentType)\r\n"
        head += "Content-Length: \(body.count)\r\n"
        head += "Access-Control-Allow-Origin: *\r\n"
        head += "Access-Control-Allow-Headers: Content-Type, X-Config-Pin\r\n"
        head += "Connection: close\r\n"
        for (k, v) in extraHeaders { head += "\(k): \(v)\r\n" }
        head += "\r\n"
        var out = Data(head.utf8)
        out.append(body)
        return out
    }

    static func detectLanIPv4Addresses() -> [String] {
        var addresses: [String] = []
        var ifaddr: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&ifaddr) == 0, let first = ifaddr else { return [] }
        defer { freeifaddrs(ifaddr) }

        var ptr: UnsafeMutablePointer<ifaddrs>? = first
        while let current = ptr {
            defer { ptr = current.pointee.ifa_next }
            let flags = Int32(current.pointee.ifa_flags)
            guard (flags & IFF_UP) != 0, (flags & IFF_LOOPBACK) == 0 else { continue }
            guard let addr = current.pointee.ifa_addr, addr.pointee.sa_family == UInt8(AF_INET) else { continue }
            var hostname = [CChar](repeating: 0, count: Int(NI_MAXHOST))
            if getnameinfo(addr, socklen_t(addr.pointee.sa_len), &hostname, socklen_t(hostname.count), nil, 0, NI_NUMERICHOST) == 0 {
                let ip = String(cString: hostname)
                if ip.hasPrefix("192.168.") || ip.hasPrefix("10.") || ip.hasPrefix("172.") {
                    addresses.append(ip)
                }
            }
        }
        return addresses
    }
}
