import Foundation

/// 跨源同名影片相关性过滤、聚合与排序器（对齐 Android `VodAggregator.kt`）。
enum VodAggregator {
    private static let cnDigits: [Character: Int] = [
        "一": 1, "二": 2, "两": 2, "三": 3, "四": 4, "五": 5,
        "六": 6, "七": 7, "八": 8, "九": 9, "十": 10,
    ]

    static func normalizeTitle(_ raw: String) -> String {
        raw.lowercased()
            .replacingOccurrences(of: "[\\s\\-_:：·•()（）\\[\\]【】《》「」『』,，.。!！?？'\"/]+", with: "", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// 过滤部分 Apple CMS 源无结果时强行返回最新目录（20 条无关片单）的脏数据
    static func filterRelevant(_ items: [SearchResultItem], keyword: String) -> [SearchResultItem] {
        let trimmed = keyword.trimmingCharacters(in: .whitespacesAndNewlines)
        let normKw = normalizeTitle(trimmed)
        guard !normKw.isEmpty, !items.isEmpty else { return items }

        let tokens = trimmed.lowercased()
            .components(separatedBy: CharacterSet.whitespacesAndNewlines)
            .map { normalizeTitle($0) }
            .filter { !$0.isEmpty }
        let kwSeason = extractSeasonAlias(normKw)

        return items.filter { item in
            let normName = normalizeTitle(item.name)
            guard !normName.isEmpty else { return false }
            if normName.contains(normKw) || normKw.contains(normName) { return true }
            if tokens.count > 1 && tokens.allSatisfy({ normName.contains($0) }) { return true }
            if let ks = kwSeason, let ns = extractSeasonAlias(normName),
               ks.season == ns.season && (ns.base.contains(ks.base) || ks.base.contains(ns.base)) {
                return true
            }
            if normKw.allSatisfy({ $0.isASCII && $0.isLetter }) && normKw.count >= 2 {
                if PinyinMatcher.matches(title: item.name, query: normKw) { return true }
            }
            // 短中文关键词（>=3字）允许高字符重叠命中（兼容简繁/副标题差异）
            if normKw.count >= 3 {
                let kwChars = Set(normKw)
                let hit = kwChars.filter { normName.contains($0) }.count
                if Double(hit) / Double(kwChars.count) >= 0.75 { return true }
            }
            return false
        }
    }

    private static func extractSeasonAlias(_ norm: String) -> (base: String, season: Int)? {
        // 匹配「庆余年第二季」或「庆余年2」
        let ns = norm as NSString
        if let regex = try? NSRegularExpression(pattern: #"^(.+?)第([1-9]\d?|[一二两三四五六七八九十])[季部篇]"#),
           let m = regex.firstMatch(in: norm, range: NSRange(location: 0, length: ns.length)),
           m.numberOfRanges >= 3 {
            let base = ns.substring(with: m.range(at: 1))
            let sTok = ns.substring(with: m.range(at: 2))
            if let num = Int(sTok) ?? (sTok.first.flatMap { cnDigits[$0] }), !base.isEmpty {
                return (base, num)
            }
        }
        if let regex = try? NSRegularExpression(pattern: #"^(.+?)([1-9]\d?)$"#),
           let m = regex.firstMatch(in: norm, range: NSRange(location: 0, length: ns.length)),
           m.numberOfRanges >= 3 {
            let base = ns.substring(with: m.range(at: 1))
            let sTok = ns.substring(with: m.range(at: 2))
            if let num = Int(sTok), num <= 20, base.count >= 2 {
                return (base, num)
            }
        }
        return nil
    }

    static func aggregate(_ items: [SearchResultItem], keyword: String) -> [VodGroup] {
        guard !items.isEmpty else { return [] }
        let normKw = normalizeTitle(keyword)

        var grouped: [String: [SearchResultItem]] = [:]
        var keyOrder: [String] = []

        for item in items {
            let key = normalizeTitle(item.name)
            guard !key.isEmpty else { continue }
            if grouped[key] == nil {
                keyOrder.append(key)
                grouped[key] = [item]
            } else {
                grouped[key]?.append(item)
            }
        }

        let groups: [VodGroup] = keyOrder.compactMap { key in
            guard let variants = grouped[key], let primary = pickPrimary(variants) else { return nil }
            return VodGroup(groupKey: key, primary: primary, variants: variants)
        }

        return groups.sorted { lhs, rhs in
            let lScore = relevanceScore(key: lhs.groupKey, keyword: normKw, count: lhs.sourceCount)
            let rScore = relevanceScore(key: rhs.groupKey, keyword: normKw, count: rhs.sourceCount)
            if lScore != rScore { return lScore > rScore }
            return lhs.sourceCount > rhs.sourceCount
        }
    }

    private static func pickPrimary(_ variants: [SearchResultItem]) -> SearchResultItem? {
        variants.max { a, b in
            let aScore = ((a.pic?.hasPrefix("http") == true) ? 2 : 0) + ((a.remarks?.isEmpty == false) ? 1 : 0)
            let bScore = ((b.pic?.hasPrefix("http") == true) ? 2 : 0) + ((b.remarks?.isEmpty == false) ? 1 : 0)
            return aScore < bScore
        }
    }

    private static func relevanceScore(key: String, keyword: String, count: Int) -> Int {
        guard !keyword.isEmpty else { return count }
        if key == keyword { return 10_000 + count }
        if key.hasPrefix(keyword) { return 5_000 + count }
        if key.contains(keyword) { return 2_000 + count }
        return count
    }
}
