import Foundation

/// 品牌归并，与 Android 版 insight/Brands.kt 规则一致：
/// “煲仔皇北京海淀大悦城店”“煲仔皇煲仔饭专门店（北京海淀…”都算煲仔皇，“北京盒马鲜生北清路店”和“盒马”是一家。
enum Brands {
    private static let cities = [
        "北京", "上海", "天津", "重庆", "广州", "深圳", "杭州", "南京", "苏州", "成都", "武汉", "西安", "长沙", "郑州",
        "青岛", "厦门", "宁波", "合肥", "济南", "福州", "昆明", "沈阳", "大连", "哈尔滨", "海淀", "朝阳",
    ]
    private static let suffixes = [
        "有限责任公司", "股份有限公司", "有限公司", "官方旗舰店", "旗舰店", "专卖店", "专营店", "专门店", "直营店", "分店", "总店", "门店", "店",
    ]

    static func key(_ merchant: String?) -> String? {
        guard var s = merchant?.trimmingCharacters(in: .whitespaces), !s.isEmpty else { return nil }
        if let i = s.firstIndex(where: { $0 == "（" || $0 == "(" }) { s = String(s[..<i]) }
        s = s.replacingOccurrences(of: "…", with: "").replacingOccurrences(of: "...", with: "").replacingOccurrences(of: "*", with: "")
        for c in cities where s.hasPrefix(c) && s.count > c.count + 1 { s = String(s.dropFirst(c.count)); break }
        for c in cities {
            if let r = s.range(of: c), s.distance(from: s.startIndex, to: r.lowerBound) >= 2 { s = String(s[..<r.lowerBound]); break }
        }
        var changed = true
        while changed {
            changed = false
            for suf in suffixes where s.hasSuffix(suf) && s.count > suf.count + 1 { s = String(s.dropLast(suf.count)); changed = true; break }
        }
        s = s.trimmingCharacters(in: .whitespaces)
        return s.isEmpty ? nil : s
    }

    static func same(_ a: String?, _ b: String?) -> Bool {
        guard let a, let b else { return false }
        let (short, long) = a.count <= b.count ? (a, b) : (b, a)
        return short.count >= 2 && long.hasPrefix(short)
    }

    /// 店名 → 品牌（同组里最短的关键词）
    static func group(_ merchants: [String]) -> [String: String] {
        var keys: [String: String?] = [:]
        for m in merchants { keys[m] = key(m) }
        var roots: [String] = []
        for k in Set(keys.values.compactMap { $0 }).sorted(by: { $0.count < $1.count }) where !roots.contains(where: { same($0, k) }) {
            roots.append(k)
        }
        var out: [String: String] = [:]
        for (m, k) in keys {
            if let k, let r = roots.first(where: { same($0, k) }) { out[m] = r } else { out[m] = m }
        }
        return out
    }
}
