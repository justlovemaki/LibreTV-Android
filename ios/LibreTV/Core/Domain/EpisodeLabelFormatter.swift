import Foundation

/// 智能选集短标签格式化器（完整对齐 Android `EpisodeLabelFormatter.kt`）：
/// - 连续剧/动漫精准提炼 `第01集`；
/// - 电影/多版本提炼清晰画质/版本标（`4K HDR` / `1080P` / `蓝光`），避免将 `[18.43GB]` 或 `H 264` 误判成集数；
/// - 重名标签自动附加画质或文件体积短标（如 `4K·18G`）区分。
enum EpisodeLabelFormatter {
    private static let cnEpisodeRegex = try! NSRegularExpression(pattern: #"第\s*(\d{1,4})\s*[集话期話回]"#)
    private static let seasonEpRegex = try! NSRegularExpression(pattern: #"(?:^|[^a-zA-Z0-9])S\d{1,2}\s*[-_.]?\s*E(\d{1,4})(?:[^a-zA-Z0-9]|$)"#, options: [.caseInsensitive])
    private static let epPrefixRegex = try! NSRegularExpression(pattern: #"(?:^|[^a-zA-Z0-9])EP?(\d{1,4})(?:[^a-zA-Z0-9]|$)"#, options: [.caseInsensitive])
    private static let pureNumRegex = try! NSRegularExpression(pattern: #"^\s*0*(\d{1,4})\s*(?:\.(?:mp4|mkv|ts|flv|avi|mov|m3u8))?\s*$"#, options: [.caseInsensitive])
    private static let fileExtRegex = try! NSRegularExpression(pattern: #"\.(mp4|mkv|ts|flv|avi|mov|webm|m3u8|rmvb)$"#, options: [.caseInsensitive])
    private static let fileSizeRegex = try! NSRegularExpression(pattern: #"\[?\s*(\d+(?:\.\d+)?)\s*(TB|GB|MB|KB|GiB|MiB|G|M)\s*\]?"#, options: [.caseInsensitive])
    private static let noiseRegex = try! NSRegularExpression(
        pattern: #"(19\d{2}|20\d{2}|2160[pP]?|1440[pP]?|1080[pP]?|720[pP]?|480[pP]?|4[kK]|8[kK]|[hHxX][\s._-]?26[45]|HEVC|AVC|AV1|10bit|8bit|120fps|60fps|30fps|24fps|120帧|60帧|30帧|HDR10?\+?|DV|Dolby|Vision|AAC[\s._-]?\d?(?:[\s._-]\d)?|DDP[\s._-]?\d(?:[\s._-]\d)?|AC3|DTS|TrueHD|Atmos|WEB[\s._-]?DL|BluRay|REMUX|HQ|SDR|DUAL|[257][\s.]1|2[\s.]0)"#,
        options: [.caseInsensitive]
    )
    private static let trailingNumRegex = try! NSRegularExpression(pattern: #"(?:^|[\s._\-\[\]()【】第\u4e00-\u9fa5])0*(\d{1,4})(?:$|[\s._\-\[\]()【】集话期\u4e00-\u9fa5])"#)

    static func formatLabels(_ episodes: [VodEpisode], filmTitle: String? = nil) -> [String] {
        guard !episodes.isEmpty else { return [] }
        let total = episodes.count
        let rawShorts = episodes.enumerated().map { idx, ep in
            formatSingle(ep.name, index: idx, filmTitle: filmTitle, totalCount: total)
        }
        let counts = Dictionary(grouping: rawShorts, by: { $0 }).mapValues(\.count)
        let disambiguated = rawShorts.enumerated().map { idx, shortLabel -> String in
            if (counts[shortLabel] ?? 0) > 1 {
                let raw = episodes[idx].name
                let q = extractQualityTag(raw)
                let sz = extractSizeTag(raw)
                if let q, !shortLabel.localizedCaseInsensitiveContains(q) {
                    return "\(shortLabel)·\(q)"
                } else if let sz {
                    return "\(shortLabel)·\(sz)"
                } else {
                    return "\(shortLabel)(#\(idx + 1))"
                }
            }
            return shortLabel
        }
        let counts2 = Dictionary(grouping: disambiguated, by: { $0 }).mapValues(\.count)
        return disambiguated.enumerated().map { idx, label in
            (counts2[label] ?? 0) > 1 ? "\(label)(#\(idx + 1))" : label
        }
    }

    static func formatSingle(_ rawName: String?, index: Int, filmTitle: String? = nil, totalCount: Int = 1) -> String {
        let raw = rawName?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard !raw.isEmpty else { return totalCount <= 1 ? "正片" : "第\(index + 1)集" }

        let noExt = replacing(fileExtRegex, in: raw, with: "").trimmingCharacters(in: .whitespacesAndNewlines)
        if noExt.count <= 7, !noExt.contains(".") {
            if let num = firstGroup(pureNumRegex, in: noExt) {
                return formatEpNumber(num)
            }
            return noExt
        }

        if let num = firstGroup(cnEpisodeRegex, in: noExt) { return formatEpNumber(num) }
        if let num = firstGroup(seasonEpRegex, in: noExt) { return formatEpNumber(num) }
        if let num = firstGroup(epPrefixRegex, in: noExt) { return formatEpNumber(num) }

        if totalCount >= 3 {
            var cleaned = replacing(fileSizeRegex, in: noExt, with: " ")
            if let film = filmTitle?.trimmingCharacters(in: .whitespacesAndNewlines), film.count >= 2 {
                cleaned = cleaned.replacingOccurrences(of: film, with: " ", options: [.caseInsensitive])
            }
            cleaned = replacing(noiseRegex, in: cleaned, with: " ")
            let maxReasonable = max(totalCount + 10, 30)
            let nums = allGroups(trailingNumRegex, in: cleaned).compactMap(Int.init).filter { $0 >= 1 && $0 <= maxReasonable }
            if let last = nums.last {
                return formatEpNumber("\(last)")
            }
        }

        let specials = ["正片", "预告", "花絮", "番外", "彩蛋", "特辑", "先导", "抢先", "TC", "蓝光", "原画"]
        let special = specials.first { noExt.localizedCaseInsensitiveContains($0) }
        let quality = extractQualityTag(noExt)
        if let special, let quality, special.caseInsensitiveCompare(quality) != .orderedSame {
            return "\(special)·\(quality)"
        }
        if let quality { return quality }
        if let special { return special }

        let stripped = replacing(fileSizeRegex, in: noExt, with: "").trimmingCharacters(in: .whitespacesAndNewlines)
        let base = stripped.isEmpty ? noExt : stripped
        return base.count > 8 ? String(base.prefix(8)) : base
    }

    static func extractQualityTag(_ text: String) -> String? {
        let u = text.uppercased()
        if u.contains("8K") { return "8K" }
        if u.contains("4K") || u.contains("2160") {
            return (u.contains("HDR") || u.contains("DV") || u.contains("VISION")) ? "4K HDR" : "4K"
        }
        if u.contains("2K") || u.contains("1440") { return "2K" }
        if u.contains("1080") {
            return (u.contains("HDR") || u.contains("DV")) ? "1080P HDR" : "1080P"
        }
        if u.contains("720") { return "720P" }
        if u.contains("原画") { return "原画" }
        if u.contains("蓝光") || u.contains("BLURAY") { return "蓝光" }
        if u.contains("REMUX") { return "REMUX" }
        if u.contains("超清") { return "超清" }
        if u.contains("高清") { return "高清" }
        return nil
    }

    static func extractSizeTag(_ text: String) -> String? {
        let ns = text as NSString
        guard let m = fileSizeRegex.firstMatch(in: text, range: NSRange(location: 0, length: ns.length)),
              m.numberOfRanges >= 3,
              let num = Double(ns.substring(with: m.range(at: 1))),
              let unit = ns.substring(with: m.range(at: 2)).uppercased().first else {
            return nil
        }
        let numStr: String
        if num >= 10.0 {
            numStr = "\(Int(num))"
        } else {
            let formatted = String(format: "%.1f", num)
            numStr = formatted.hasSuffix(".0") ? String(formatted.dropLast(2)) : formatted
        }
        return "\(numStr)\(unit)"
    }

    private static func formatEpNumber(_ raw: String) -> String {
        guard let n = Int(raw) else { return raw }
        return n < 10 ? "第0\(n)集" : "第\(n)集"
    }

    private static func replacing(_ regex: NSRegularExpression, in text: String, with template: String) -> String {
        let ns = text as NSString
        return regex.stringByReplacingMatches(in: text, range: NSRange(location: 0, length: ns.length), withTemplate: template)
    }

    private static func firstGroup(_ regex: NSRegularExpression, in text: String) -> String? {
        let ns = text as NSString
        guard let m = regex.firstMatch(in: text, range: NSRange(location: 0, length: ns.length)), m.numberOfRanges >= 2 else { return nil }
        return ns.substring(with: m.range(at: 1))
    }

    private static func allGroups(_ regex: NSRegularExpression, in text: String) -> [String] {
        let ns = text as NSString
        return regex.matches(in: text, range: NSRange(location: 0, length: ns.length)).compactMap { m in
            guard m.numberOfRanges >= 2 else { return nil }
            return ns.substring(with: m.range(at: 1))
        }
    }
}
