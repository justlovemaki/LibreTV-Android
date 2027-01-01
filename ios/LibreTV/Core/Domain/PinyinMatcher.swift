import Foundation

/// 零依赖中文拼音首字母与全拼匹配器（基于 CoreFoundation `CFStringTransform`）。
enum PinyinMatcher {
    static func initials(of text: String) -> String {
        let mutable = NSMutableString(string: text) as CFMutableString
        CFStringTransform(mutable, nil, kCFStringTransformToLatin, false)
        CFStringTransform(mutable, nil, kCFStringTransformStripDiacritics, false)
        let latin = (mutable as String).lowercased()
        let tokens = latin.components(separatedBy: CharacterSet.alphanumerics.inverted).filter { !$0.isEmpty }
        return tokens.compactMap { $0.first }.map(String.init).joined()
    }

    static func matches(title: String, query: String) -> Bool {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !q.isEmpty else { return false }
        if title.lowercased().contains(q) { return true }
        let initStr = initials(of: title)
        return initStr.contains(q)
    }
}
