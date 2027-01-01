import Foundation

/// 统一异步 HTTP 客户端（基于 URLSession，支持自定义 UA / Referer / 超时）。
final class HTTPClient: Sendable {
    static let shared = HTTPClient()

    private let session: URLSession

    init(timeoutInterval: TimeInterval = 15) {
        let config = URLSessionConfiguration.default
        config.timeoutIntervalForRequest = timeoutInterval
        config.timeoutIntervalForResource = timeoutInterval * 2
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        self.session = URLSession(configuration: config)
    }

    func getData(
        url: URL,
        userAgent: String = AppEndpoints.projectUserAgent,
        referer: String? = nil,
        headers: [String: String] = [:]
    ) async throws -> (Data, HTTPURLResponse) {
        var request = URLRequest(url: url)
        request.httpMethod = "GET"
        request.setValue(userAgent, forHTTPHeaderField: "User-Agent")
        if let referer {
            request.setValue(referer, forHTTPHeaderField: "Referer")
        }
        for (k, v) in headers {
            request.setValue(v, forHTTPHeaderField: k)
        }
        let (data, response) = try await session.data(for: request)
        guard let http = response as? HTTPURLResponse else {
            throw URLError(.badServerResponse)
        }
        guard (200..<300).contains(http.statusCode) else {
            throw HTTPError.statusCode(http.statusCode, url: url.absoluteString)
        }
        return (data, http)
    }

    func getString(
        url: URL,
        userAgent: String = AppEndpoints.projectUserAgent,
        referer: String? = nil,
        headers: [String: String] = [:]
    ) async throws -> String {
        let (data, _) = try await getData(url: url, userAgent: userAgent, referer: referer, headers: headers)
        return String(data: data, encoding: .utf8) ?? String(decoding: data, as: UTF8.self)
    }

    /// 兼容 `{url}` 占位符或前缀拼接形式（如 `https://proxy.example.com/?url=`）的回退代理模板
    static func applyProxyTemplate(_ template: String, targetUrl: String) -> String {
        let trimmed = template.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return targetUrl }
        var allowed = CharacterSet.alphanumerics
        allowed.insert(charactersIn: "-._~")
        let encoded = targetUrl.addingPercentEncoding(withAllowedCharacters: allowed) ?? targetUrl
        if trimmed.contains("{url}") {
            return trimmed.replacingOccurrences(of: "{url}", with: encoded)
        }
        return trimmed + encoded
    }
}

enum HTTPError: LocalizedError {
    case statusCode(Int, url: String)
    case invalidURL(String)

    var errorDescription: String? {
        switch self {
        case let .statusCode(code, url):
            return "HTTP \(code): \(url)"
        case let .invalidURL(raw):
            return "无效 URL: \(raw)"
        }
    }
}
