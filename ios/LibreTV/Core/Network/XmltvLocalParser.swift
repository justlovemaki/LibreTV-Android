import Foundation

/// 纯客户端 XMLTV 节目单解析器（完整对齐 Android `XmltvLocalParser.kt`）：
/// - 自动识别 `.xml.gz`（GZIP 魔数 `1F 8B`）并原生解压；
/// - 解析 `<channel><display-name>` 别名并构建标准化倒排索引；
/// - 支持中英文 / CCTV / 卫视模糊匹配（`CCTV-1 综合 HD` ↔ `CCTV1`、`湖南卫视超清` ↔ `湖南卫视`）。
final class XmltvLocalParser: @unchecked Sendable {
    static let shared = XmltvLocalParser()

    struct XmltvIndex: Sendable {
        let byExactId: [String: [EpgProgram]]
        let byLowerId: [String: [EpgProgram]]
        let byNormalizedKey: [String: [EpgProgram]]
    }

    private let lock = NSLock()
    private var cache: [String: (savedAt: Date, index: XmltvIndex)] = [:]
    private let cacheTTL: TimeInterval = 3 * 3600

    private static let bracketRegex = try! NSRegularExpression(pattern: #"[\[\(（【].*?[\]\)）】]"#)
    private static let qualitySuffixRegex = try! NSRegularExpression(pattern: #"(?i)(uhd|fhd|hd|sd|4k|8k|1080p|720p|50fps|60fps|hdr|hevc|h265|超清|高清|标清|蓝光|流畅|测试|备用|频道)$"#)
    private static let cctvRegex = try! NSRegularExpression(pattern: #"(?i)(?:cctv|中央)[\s\-_]*(\d{1,2}\+?|[一二三四五六七八九十]+)"#)
    private static let nonWordRegex = try! NSRegularExpression(pattern: #"[\s\-_·•./|]+"#)

    func getCached(_ epgUrl: String) -> XmltvIndex? {
        lock.lock()
        defer { lock.unlock() }
        guard let entry = cache[epgUrl] else { return nil }
        if Date().timeIntervalSince(entry.savedAt) > cacheTTL {
            cache.removeValue(forKey: epgUrl)
            return nil
        }
        return entry.index
    }

    func parseAndCache(epgUrl: String, data: Data) -> XmltvIndex {
        let xmlData = ZlibDecompressor.inflateAuto(data)
        let delegate = XmltvStreamDelegate()
        let parser = XMLParser(data: xmlData)
        parser.delegate = delegate
        parser.parse()

        let index = delegate.buildIndex()
        lock.lock()
        if cache.count >= 6, let first = cache.keys.first {
            cache.removeValue(forKey: first)
        }
        cache[epgUrl] = (Date(), index)
        lock.unlock()
        return index
    }

    func queryChannel(index: XmltvIndex, primaryKey: String, aliases: [String] = []) -> LiveEpgResponse {
        var candidates: [String] = []
        for raw in ([primaryKey] + aliases) {
            let t = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            if !t.isEmpty && !candidates.contains(t) { candidates.append(t) }
        }
        let programs = resolvePrograms(index: index, candidates: candidates)
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let current = programs.first { $0.start <= nowMs && nowMs < $0.stop }
        let next = programs.first { $0.start >= (current?.stop ?? nowMs) }
        return LiveEpgResponse(channelId: primaryKey, current: current, next: next, programs: programs)
    }

    private func resolvePrograms(index: XmltvIndex, candidates: [String]) -> [EpgProgram] {
        for c in candidates {
            if let hit = index.byExactId[c] { return hit }
        }
        for c in candidates {
            if let hit = index.byLowerId[c.lowercased()] { return hit }
        }
        let normalized = candidates.map { Self.normalizeChannelKey($0) }.filter { !$0.isEmpty }
        for norm in normalized {
            if let hit = index.byNormalizedKey[norm] { return hit }
        }
        for norm in normalized where norm.count >= 3 {
            if let hit = index.byNormalizedKey.first(where: { k, _ in
                (k.hasPrefix(norm) && !(k.dropFirst(norm.count).first?.isNumber ?? false)) ||
                    (norm.hasPrefix(k) && k.count >= 3 && !(norm.dropFirst(k.count).first?.isNumber ?? false))
            })?.value {
                return hit
            }
        }
        return []
    }

    static func normalizeChannelKey(_ raw: String) -> String {
        var s = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !s.isEmpty else { return "" }
        s = replace(bracketRegex, in: s, with: "").trimmingCharacters(in: .whitespacesAndNewlines)

        let ns = s as NSString
        if let m = cctvRegex.firstMatch(in: s, range: NSRange(location: 0, length: ns.length)), m.numberOfRanges >= 2 {
            let token = ns.substring(with: m.range(at: 1))
            let num = chineseNumToArabic(token).replacingOccurrences(of: "+", with: "plus")
            if !num.isEmpty { return "cctv\(num)" }
        }

        var prev = ""
        repeat {
            prev = s
            s = replace(qualitySuffixRegex, in: s.trimmingCharacters(in: .whitespaces), with: "").trimmingCharacters(in: .whitespaces)
        } while s != prev && !s.isEmpty

        s = replace(nonWordRegex, in: s, with: "").lowercased()
        if s.hasSuffix("卫视台") { s = String(s.dropLast()) }
        return s
    }

    private static func chineseNumToArabic(_ token: String) -> String {
        if token.first?.isNumber == true { return token }
        let map: [String: String] = [
            "一": "1", "二": "2", "三": "3", "四": "4", "五": "5",
            "六": "6", "七": "7", "八": "8", "九": "9", "十": "10",
            "十一": "11", "十二": "12", "十三": "13", "十四": "14",
            "十五": "15", "十六": "16", "十七": "17",
        ]
        return map[token] ?? token
    }

    private static func replace(_ regex: NSRegularExpression, in text: String, with template: String) -> String {
        let ns = text as NSString
        return regex.stringByReplacingMatches(in: text, range: NSRange(location: 0, length: ns.length), withTemplate: template)
    }

    // MARK: - XMLParser Delegate

    private final class XmltvStreamDelegate: NSObject, XMLParserDelegate {
        private let windowStart: Int64
        private let windowEnd: Int64
        private var result: [String: [EpgProgram]] = [:]
        private var channelAliases: [String: [String]] = [:]

        private var inChannel = false
        private var channelDefId = ""
        private var inProgramme = false
        private var curChannel = ""
        private var curStart: Int64 = 0
        private var curStop: Int64 = 0
        private var curTitle = ""
        private var curDesc = ""
        private var currentElement = ""

        override init() {
            let now = Int64(Date().timeIntervalSince1970 * 1000)
            self.windowStart = now - 6 * 3600 * 1000
            self.windowEnd = now + 24 * 3600 * 1000
        }

        func parser(_ parser: XMLParser, didStartElement elementName: String, namespaceURI: String?, qualifiedName qName: String?, attributes attributeDict: [String: String] = [:]) {
            let tag = elementName.lowercased()
            currentElement = tag
            if tag == "channel" {
                channelDefId = (attributeDict["id"] ?? "").trimmingCharacters(in: .whitespaces)
                inChannel = !channelDefId.isEmpty
            } else if tag == "programme" {
                curChannel = (attributeDict["channel"] ?? "").trimmingCharacters(in: .whitespaces)
                curStart = parseXmltvTime(attributeDict["start"])
                curStop = parseXmltvTime(attributeDict["stop"])
                curTitle = ""
                curDesc = ""
                inProgramme = !curChannel.isEmpty && curStop >= windowStart && curStart <= windowEnd
            }
        }

        func parser(_ parser: XMLParser, foundCharacters string: String) {
            if inChannel && currentElement == "display-name" {
                let t = string.trimmingCharacters(in: .whitespacesAndNewlines)
                if !t.isEmpty { channelAliases[channelDefId, default: []].append(t) }
            } else if inProgramme {
                if currentElement == "title" { curTitle += string }
                else if currentElement == "desc" { curDesc += string }
            }
        }

        func parser(_ parser: XMLParser, didEndElement elementName: String, namespaceURI: String?, qualifiedName qName: String?) {
            let tag = elementName.lowercased()
            if tag == "channel" {
                inChannel = false
                channelDefId = ""
            } else if tag == "programme" && inProgramme {
                let title = curTitle.trimmingCharacters(in: .whitespacesAndNewlines)
                if !title.isEmpty {
                    let desc = curDesc.trimmingCharacters(in: .whitespacesAndNewlines)
                    result[curChannel, default: []].append(
                        EpgProgram(channelId: curChannel, start: curStart, stop: curStop, title: title, desc: desc.isEmpty ? nil : desc)
                    )
                }
                inProgramme = false
            }
            currentElement = ""
        }

        func buildIndex() -> XmltvIndex {
            var exact: [String: [EpgProgram]] = [:]
            var lower: [String: [EpgProgram]] = [:]
            var normalized: [String: [EpgProgram]] = [:]

            for (chId, list) in result {
                let sorted = list.sorted { $0.start < $1.start }
                exact[chId] = sorted
                let lId = chId.lowercased()
                if lower[lId] == nil { lower[lId] = sorted }
                let norm = XmltvLocalParser.normalizeChannelKey(chId)
                if !norm.isEmpty && normalized[norm] == nil { normalized[norm] = sorted }

                for alias in channelAliases[chId] ?? [] {
                    let la = alias.lowercased()
                    if lower[la] == nil { lower[la] = sorted }
                    let na = XmltvLocalParser.normalizeChannelKey(alias)
                    if !na.isEmpty && normalized[na] == nil { normalized[na] = sorted }
                }
            }
            return XmltvIndex(byExactId: exact, byLowerId: lower, byNormalizedKey: normalized)
        }

        private func parseXmltvTime(_ raw: String?) -> Int64 {
            guard let cleaned = raw?.trimmingCharacters(in: .whitespacesAndNewlines), !cleaned.isEmpty else { return 0 }
            let formats = ["yyyyMMddHHmmss Z", "yyyyMMddHHmmss", "yyyyMMddHHmm Z"]
            let fmt = DateFormatter()
            fmt.locale = Locale(identifier: "en_US_POSIX")
            for pattern in formats {
                fmt.dateFormat = pattern
                fmt.timeZone = pattern.contains("Z") ? nil : TimeZone.current
                if let date = fmt.date(from: cleaned) {
                    return Int64(date.timeIntervalSince1970 * 1000)
                }
            }
            return 0
        }
    }
}
