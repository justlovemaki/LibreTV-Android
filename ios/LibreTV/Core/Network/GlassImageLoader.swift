import CommonCrypto
import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

/// 支持豆瓣封面镜像自动回退、JavBus/红果自定义 Referer、黄果 AES-128-CBC 封面透明解密与内存+磁盘缓存的异步图片加载器。
final class GlassImageLoader: @unchecked Sendable {
    static let shared = GlassImageLoader()

    private let memoryCache = NSCache<NSString, UIImage>()
    private let diskDirectory: URL
    private let session: URLSession

    init() {
        memoryCache.countLimit = 220
        memoryCache.totalCostLimit = 64 * 1024 * 1024

        let caches = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first!
        diskDirectory = caches.appendingPathComponent("LibreTVImageCache", isDirectory: true)
        try? FileManager.default.createDirectory(at: diskDirectory, withIntermediateDirectories: true)

        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 12
        cfg.timeoutIntervalForResource = 20
        cfg.urlCache = nil
        session = URLSession(configuration: cfg)
    }

    func clearCache() {
        memoryCache.removeAllObjects()
        try? FileManager.default.removeItem(at: diskDirectory)
        try? FileManager.default.createDirectory(at: diskDirectory, withIntermediateDirectories: true)
    }

    func loadImage(from rawURL: String) async -> UIImage? {
        let trimmed = rawURL.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }

        let cacheKey = trimmed as NSString
        if let cached = memoryCache.object(forKey: cacheKey) {
            return cached
        }

        let diskFile = diskURL(for: trimmed)
        if let data = try? Data(contentsOf: diskFile), let img = UIImage(data: data) {
            memoryCache.setObject(img, forKey: cacheKey, cost: data.count)
            return img
        }

        let needsHgAes = trimmed.contains("#\(AppEndpoints.HgRank.imgAesFragment)")
        let cleanURLStr = trimmed.components(separatedBy: "#").first ?? trimmed
        let candidates = buildCandidateURLs(cleanURLStr)

        for candidate in candidates {
            guard let url = URL(string: candidate) else { continue }
            var req = URLRequest(url: url)
            req.setValue(AppEndpoints.webUserAgent, forHTTPHeaderField: "User-Agent")
            if let referer = resolveReferer(for: url) {
                req.setValue(referer, forHTTPHeaderField: "Referer")
            }
            guard let (rawData, resp) = try? await session.data(for: req),
                  let http = resp as? HTTPURLResponse,
                  (200..<300).contains(http.statusCode),
                  !rawData.isEmpty else {
                continue
            }

            let imageData: Data
            if needsHgAes, UIImage(data: rawData) == nil, let decrypted = decryptHgAesImage(rawData) {
                imageData = decrypted
            } else {
                imageData = rawData
            }

            if let image = UIImage(data: imageData) {
                memoryCache.setObject(image, forKey: cacheKey, cost: imageData.count)
                try? imageData.write(to: diskFile, options: .atomic)
                return image
            }
        }
        return nil
    }

    private func buildCandidateURLs(_ raw: String) -> [String] {
        guard let url = URL(string: raw), let host = url.host?.lowercased() else { return [raw] }
        if host.contains("doubanio.com") {
            var list: [String] = []
            for mirror in AppEndpoints.Douban.imageMirrorHosts {
                var comp = URLComponents(url: url, resolvingAgainstBaseURL: false)
                comp?.host = mirror
                comp?.scheme = "https"
                if let u = comp?.string { list.append(u) }
            }
            list.append(raw.replacingOccurrences(of: "http://", with: "https://"))
            var fallbackComp = URLComponents(url: url, resolvingAgainstBaseURL: false)
            fallbackComp?.host = AppEndpoints.Douban.imageFallbackHost
            fallbackComp?.scheme = "https"
            if let u = fallbackComp?.string, !list.contains(u) { list.append(u) }
            return list
        }
        return [raw]
    }

    private func resolveReferer(for url: URL) -> String? {
        let host = (url.host ?? "").lowercased()
        if host.contains("doubanio.com") { return AppEndpoints.Douban.refererWeb }
        if host.contains("javbus") || host.contains("javcdn") { return AppEndpoints.JavBus.referer }
        if host.contains("hongguoduanju") { return AppEndpoints.HongguoRank.referer }
        return nil
    }

    /// AES-128-CBC + PKCS7 解密黄果加密封面字节流
    func decryptHgAesImage(_ data: Data) -> Data? {
        guard let keyData = AppEndpoints.HgRank.imgAesKey.data(using: .utf8),
              let ivData = AppEndpoints.HgRank.imgAesIv.data(using: .utf8),
              keyData.count == kCCKeySizeAES128,
              ivData.count == kCCBlockSizeAES128 else {
            return nil
        }

        let bufferSize = data.count + kCCBlockSizeAES128
        var buffer = Data(count: bufferSize)
        var numBytesDecrypted: size_t = 0

        let status = buffer.withUnsafeMutableBytes { outPtr in
            data.withUnsafeBytes { inPtr in
                keyData.withUnsafeBytes { keyPtr in
                    ivData.withUnsafeBytes { ivPtr in
                        CCCrypt(
                            CCOperation(kCCDecrypt),
                            CCAlgorithm(kCCAlgorithmAES),
                            CCOptions(kCCOptionPKCS7Padding),
                            keyPtr.baseAddress,
                            kCCKeySizeAES128,
                            ivPtr.baseAddress,
                            inPtr.baseAddress,
                            data.count,
                            outPtr.baseAddress,
                            bufferSize,
                            &numBytesDecrypted
                        )
                    }
                }
            }
        }

        guard status == kCCSuccess, numBytesDecrypted > 0 else { return nil }
        return buffer.prefix(numBytesDecrypted)
    }

    private func diskURL(for key: String) -> URL {
        let digest = sha256Hex(key)
        return diskDirectory.appendingPathComponent(digest)
    }

    private func sha256Hex(_ input: String) -> String {
        let data = Data(input.utf8)
        var hash = [UInt8](repeating: 0, count: Int(CC_SHA256_DIGEST_LENGTH))
        data.withUnsafeBytes { _ = CC_SHA256($0.baseAddress, CC_LONG(data.count), &hash) }
        return hash.map { String(format: "%02x", $0) }.joined()
    }
}

/// 替代系统 AsyncImage 的全能封面组件（自带缓存、豆瓣镜像、Referer 与 AES 解密）。
struct GlassAsyncImage: View {
    let urlString: String?
    var contentMode: ContentMode = .fill

    @State private var image: UIImage?
    @State private var loadedKey: String = ""

    var body: some View {
        ZStack {
            Color.white.opacity(0.06)
            if let image {
                Image(uiImage: image)
                    .resizable()
                    .aspectRatio(contentMode: contentMode)
            } else {
                Image(systemName: "film")
                    .font(.title3)
                    .foregroundStyle(GlassPalette.textMuted)
            }
        }
        .task(id: urlString ?? "") {
            let key = urlString?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            guard !key.isEmpty, key != loadedKey else {
                if key.isEmpty {
                    image = nil
                    loadedKey = ""
                }
                return
            }
            if let loaded = await GlassImageLoader.shared.loadImage(from: key) {
                image = loaded
                loadedKey = key
            }
        }
    }
}
