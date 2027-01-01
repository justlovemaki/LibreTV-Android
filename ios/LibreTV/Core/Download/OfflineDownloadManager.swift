import AVFoundation
import Foundation

/// 离线缓存管理器：
/// - iOS 端使用系统原生 `AVAssetDownloadURLSession` 对 HLS (`.m3u8`) 进行后台原生离线缓存（生成 `.movpkg`，`AVPlayer` 直接离线播放）；
/// - 非 HLS 直链（如 `.mp4`）自动回退至 `URLSession` 下载至本地 `Documents/Downloads/`；
/// - tvOS 端安全降级为仅任务清单占位以保证跨平台编译通过。
@MainActor
final class OfflineDownloadManager: NSObject, ObservableObject {
    static let shared = OfflineDownloadManager()

    @Published var tasks: [DownloadTaskItem] = []

    private let metadataFile: URL
    private let downloadsDir: URL
    private let encoder = JSONEncoder()
    private let decoder = JSONDecoder()

    #if os(iOS)
    private var assetSession: AVAssetDownloadURLSession?
    private var activeAssetTasks: [String: AVAssetDownloadTask] = [:]
    #endif
    private var activeDirectTasks: [String: Task<Void, Never>] = [:]

    var activeCount: Int {
        tasks.filter { $0.status == .downloading || $0.status == .queued }.count
    }

    override init() {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first!
        self.downloadsDir = docs.appendingPathComponent("Downloads", isDirectory: true)
        self.metadataFile = downloadsDir.appendingPathComponent("download_tasks.json")
        try? FileManager.default.createDirectory(at: downloadsDir, withIntermediateDirectories: true)
        super.init()

        #if os(iOS)
        let bgConfig = URLSessionConfiguration.background(withIdentifier: "com.libretv.ios.hls.download")
        bgConfig.isDiscretionary = false
        bgConfig.sessionSendsLaunchEvents = true
        self.assetSession = AVAssetDownloadURLSession(configuration: bgConfig, assetDownloadDelegate: self, delegateQueue: .main)
        #endif

        loadTasks()
    }

    func enqueue(title: String, episodeName: String, cover: String?, streamUrl: String) {
        let taskId = "dl_\(abs("\(title)_\(episodeName)_\(streamUrl)".hashValue))"
        if tasks.contains(where: { $0.id == taskId && ($0.status == .downloading || $0.status == .completed) }) {
            return
        }
        let item = DownloadTaskItem(
            id: taskId,
            title: title,
            episodeName: episodeName,
            cover: cover,
            streamUrl: streamUrl,
            status: .queued
        )
        tasks.removeAll { $0.id == taskId }
        tasks.insert(item, at: 0)
        saveTasks()
        startDownload(taskId: taskId)
    }

    func enqueueBatch(title: String, cover: String?, episodes: [VodEpisode]) {
        for ep in episodes {
            enqueue(title: title, episodeName: ep.name, cover: cover, streamUrl: ep.url)
        }
    }

    func startDownload(taskId: String) {
        guard let idx = tasks.firstIndex(where: { $0.id == taskId }),
              let url = URL(string: tasks[idx].streamUrl) else { return }

        tasks[idx].status = .downloading
        tasks[idx].errorMessage = nil
        saveTasks()

        let isHls = url.absoluteString.lowercased().contains(".m3u8") || url.absoluteString.lowercased().contains("m3u8")
        #if os(iOS)
        if isHls, let assetSession {
            let asset = AVURLAsset(url: url, options: ["AVURLAssetHTTPHeaderFieldsKey": ["User-Agent": AppEndpoints.webUserAgent]])
            if let dlTask = assetSession.makeAssetDownloadTask(
                asset: asset,
                assetTitle: "\(tasks[idx].title) - \(tasks[idx].episodeName)",
                assetArtworkData: nil,
                options: nil
            ) {
                dlTask.taskDescription = taskId
                activeAssetTasks[taskId] = dlTask
                dlTask.resume()
                return
            }
        }
        #endif

        // 直链文件下载（MP4 等）
        let streamUrl = url
        let handle = Task { [weak self] in
            guard let self else { return }
            do {
                var req = URLRequest(url: streamUrl)
                req.setValue(AppEndpoints.webUserAgent, forHTTPHeaderField: "User-Agent")
                let (tempURL, response) = try await URLSession.shared.download(for: req)
                guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
                    throw URLError(.badServerResponse)
                }
                let ext = streamUrl.pathExtension.isEmpty ? "mp4" : streamUrl.pathExtension
                let fileName = "\(taskId).\(ext)"
                let dest = self.downloadsDir.appendingPathComponent(fileName)
                try? FileManager.default.removeItem(at: dest)
                try FileManager.default.moveItem(at: tempURL, to: dest)
                let size = (try? FileManager.default.attributesOfItem(atPath: dest.path)[.size] as? Int64) ?? 0
                if let i = self.tasks.firstIndex(where: { $0.id == taskId }) {
                    self.tasks[i].localFileName = fileName
                    self.tasks[i].progress = 1.0
                    self.tasks[i].downloadedBytes = size
                    self.tasks[i].status = .completed
                    self.saveTasks()
                }
            } catch {
                if let i = self.tasks.firstIndex(where: { $0.id == taskId }), self.tasks[i].status != .paused {
                    self.tasks[i].status = .failed
                    self.tasks[i].errorMessage = error.localizedDescription
                    self.saveTasks()
                }
            }
        }
        activeDirectTasks[taskId] = handle
    }

    func pause(taskId: String) {
        #if os(iOS)
        activeAssetTasks[taskId]?.suspend()
        #endif
        activeDirectTasks[taskId]?.cancel()
        activeDirectTasks.removeValue(forKey: taskId)
        if let idx = tasks.firstIndex(where: { $0.id == taskId }) {
            tasks[idx].status = .paused
            saveTasks()
        }
    }

    func resume(taskId: String) {
        #if os(iOS)
        if let active = activeAssetTasks[taskId] {
            active.resume()
            if let idx = tasks.firstIndex(where: { $0.id == taskId }) {
                tasks[idx].status = .downloading
                saveTasks()
            }
            return
        }
        #endif
        startDownload(taskId: taskId)
    }

    func remove(taskId: String) {
        #if os(iOS)
        activeAssetTasks[taskId]?.cancel()
        activeAssetTasks.removeValue(forKey: taskId)
        #endif
        activeDirectTasks[taskId]?.cancel()
        activeDirectTasks.removeValue(forKey: taskId)

        if let item = tasks.first(where: { $0.id == taskId }), let fileName = item.localFileName {
            let fileURL = resolveLocalFileURL(fileName: fileName)
            try? FileManager.default.removeItem(at: fileURL)
        }
        tasks.removeAll { $0.id == taskId }
        saveTasks()
    }

    func localPlaybackURL(for item: DownloadTaskItem) -> URL? {
        guard item.status == .completed, let fileName = item.localFileName else { return nil }
        let url = resolveLocalFileURL(fileName: fileName)
        return FileManager.default.fileExists(atPath: url.path) ? url : nil
    }

    private func resolveLocalFileURL(fileName: String) -> URL {
        if fileName.hasPrefix("/") {
            return URL(fileURLWithPath: fileName)
        }
        return downloadsDir.appendingPathComponent(fileName)
    }

    private func loadTasks() {
        guard let data = try? Data(contentsOf: metadataFile),
              let saved = try? decoder.decode([DownloadTaskItem].self, from: data) else { return }
        tasks = saved.map { t in
            var copy = t
            if copy.status == .downloading || copy.status == .queued { copy.status = .paused }
            return copy
        }
    }

    private func saveTasks() {
        if let data = try? encoder.encode(tasks) {
            try? data.write(to: metadataFile, options: .atomic)
        }
    }
}

#if os(iOS)
extension OfflineDownloadManager: AVAssetDownloadDelegate {
    nonisolated func urlSession(_ session: URLSession, assetDownloadTask: AVAssetDownloadTask, didFinishDownloadingTo location: URL) {
        let taskId = assetDownloadTask.taskDescription ?? ""
        Task { @MainActor in
            if let idx = self.tasks.firstIndex(where: { $0.id == taskId }) {
                self.tasks[idx].localFileName = location.path
                self.tasks[idx].progress = 1.0
                self.tasks[idx].status = .completed
                self.activeAssetTasks.removeValue(forKey: taskId)
                self.saveTasks()
            }
        }
    }

    nonisolated func urlSession(_ session: URLSession, assetDownloadTask: AVAssetDownloadTask, didLoad timeRange: CMTimeRange, totalTimeRangesLoaded loadedTimeRanges: [NSValue], timeRangeExpectedToLoad: CMTimeRange) {
        let taskId = assetDownloadTask.taskDescription ?? ""
        let expected = timeRangeExpectedToLoad.duration.seconds
        guard expected.isFinite && expected > 0 else { return }
        let loaded = loadedTimeRanges.reduce(0.0) { $0 + $1.timeRangeValue.duration.seconds }
        let pct = min(max(loaded / expected, 0), 1)
        Task { @MainActor in
            if let idx = self.tasks.firstIndex(where: { $0.id == taskId }) {
                self.tasks[idx].progress = pct
                self.tasks[idx].status = .downloading
            }
        }
    }

    nonisolated func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard let error else { return }
        let taskId = task.taskDescription ?? ""
        Task { @MainActor in
            self.activeAssetTasks.removeValue(forKey: taskId)
            if let idx = self.tasks.firstIndex(where: { $0.id == taskId }), self.tasks[idx].status != .paused {
                self.tasks[idx].status = .failed
                self.tasks[idx].errorMessage = error.localizedDescription
                self.saveTasks()
            }
        }
    }
}
#endif
