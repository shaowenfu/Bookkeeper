import Foundation
import SwiftData

/// 消费习惯：从账本里直接看出来的规律。与 Android 版 insight/Habits.kt 规则一致
@MainActor
enum Habits {
    struct Insight: Identifiable {
        let id = UUID()
        let title: String
        let detail: String
        /// 照建议做，每月大约能省多少（分）；0 = 只是提醒
        let saveCents: Int
    }

    private static let day: TimeInterval = 24 * 3600

    static func insights(_ txs: [Tx], _ items: [LineItem], now: Date = .now) -> [Insight] {
        let active = txs.filter { $0.status != Tx.voided }
        let from = now.addingTimeInterval(-30 * day)
        let exp = active.filter { $0.direction == "expense" && $0.occurredAt >= from && $0.occurredAt <= now }
        guard !exp.isEmpty, let first = active.map(\.occurredAt).min() else { return [] }
        let spanDays = min(30, max(3, now.timeIntervalSince(max(from, first)) / day))
        let perMonth = 30 / spanDays
        var out: [Insight] = []

        // 1. 同一品牌去得太勤
        let brands = Brands.group(exp.compactMap(\.merchant))
        let frequent = Dictionary(grouping: exp.filter {
            $0.merchant != nil && $0.category != "交通" && $0.category != "住房与生活缴费" && !$0.isAutoDebit
        }) { brands[$0.merchant!] ?? $0.merchant! }
        for (brand, list) in frequent where list.count >= 4 {
            let total = list.reduce(0) { $0 + $1.amountCents }
            let avg = total / list.count
            let perWeek = Double(list.count) / spanDays * 7
            let streak = longestStreak(list.map(\.occurredAt))
            let save = perWeek > 2 ? Int(((perWeek - 2) * 30 / 7 * Double(avg)).rounded()) : 0
            var d = "平均每次 \(yuan(avg))，每周约 \(String(format: "%.1f", perWeek)) 次"
            if streak >= 3 { d += "，最长连续 \(streak) 天" }
            d += "。"
            if save > 0 { d += "一周控制在 2 次，每月约省 \(yuan(save))。" }
            out.append(Insight(title: "\(brand) \(list.count) 次，\(yuan(total))", detail: d, saveCents: save))
        }

        // 2. 配送费、打包费
        let ids = Set(exp.map(\.id))
        let fees = items.filter { ids.contains($0.txId) && ($0.amountCents ?? 0) > 0 && isFee($0.name) }
        let feeSum = fees.reduce(0) { $0 + ($1.amountCents ?? 0) }
        if feeSum >= 500 {
            out.append(Insight(title: "配送费、打包费 \(yuan(feeSum))", detail: "\(fees.count) 次。到店吃或自提，这部分可以全省。",
                               saveCents: Int(Double(feeSum) * perMonth)))
        }

        // 3. 吃饭日均
        let food = exp.filter { $0.category == "餐饮" }
        if food.count >= 5 {
            let daily = Int(Double(food.reduce(0) { $0 + $1.amountCents }) / spanDays)
            out.append(Insight(title: "吃饭日均 \(yuan(daily))", detail: "最近 \(Int(spanDays)) 天 \(food.count) 笔。", saveCents: 0))
        }

        // 4. 自动扣费
        let auto = exp.filter(\.isAutoDebit)
        if !auto.isEmpty {
            out.append(Insight(title: "自动扣费 \(auto.count) 项，\(yuan(auto.reduce(0) { $0 + $1.amountCents }))",
                               detail: auto.map { $0.merchant ?? $0.app ?? "未知" }.joined(separator: "、") + "。不用的及时退订。", saveCents: 0))
        }

        // 5. 同一品牌一天内两笔大钱：可能重复购买
        let big = Dictionary(grouping: exp.filter { $0.amountCents >= 5000 && $0.merchant != nil }) { brands[$0.merchant!] ?? $0.merchant! }
        for (brand, list) in big where brand.count >= 2 {
            let sorted = list.sorted { $0.occurredAt < $1.occurredAt }
            if sorted.count >= 2, let i = (0..<(sorted.count - 1)).first(where: { sorted[$0 + 1].occurredAt.timeIntervalSince(sorted[$0].occurredAt) < day }) {
                let a = sorted[i], b = sorted[i + 1]
                out.append(Insight(title: "\(brand) 一天内付了两笔", detail: "\(yuan(a.amountCents)) 和 \(yuan(b.amountCents))。确认一下是不是同一样东西买了两次。",
                                   saveCents: min(a.amountCents, b.amountCents)))
            }
        }
        return out.sorted { $0.saveCents > $1.saveCents }
    }

    /// 记账时的一句提醒：同一品牌 7 天内第几次、本月花了多少。第 2 次起才说
    static func nudge(_ ctx: ModelContext, for tx: Tx) -> String? {
        guard let key = Brands.key(tx.merchant) else { return nil }
        let confirmed = Tx.confirmed
        let all = ((try? ctx.fetch(FetchDescriptor<Tx>(predicate: #Predicate { $0.status == confirmed }))) ?? [])
            .filter { $0.direction == "expense" && Brands.same(Brands.key($0.merchant), key) }
        let week = all.filter { $0.occurredAt > tx.occurredAt.addingTimeInterval(-7 * day) && $0.occurredAt <= tx.occurredAt.addingTimeInterval(60) }.count
        guard week >= 2 else { return nil }
        let month = all.filter { Calendar.current.isDate($0.occurredAt, equalTo: tx.occurredAt, toGranularity: .month) }
        let name = Brands.group(all.compactMap(\.merchant))[tx.merchant ?? ""] ?? key
        return "7 天内第 \(week) 次\(name)，本月 \(month.count) 次共 \(yuan(month.reduce(0) { $0 + $1.amountCents }))"
    }

    private static func isFee(_ name: String) -> Bool {
        for w in ["配送费", "打包费", "运费", "服务费"] where name.contains(w) { return true }
        return false
    }

    private static func longestStreak(_ dates: [Date]) -> Int {
        let cal = Calendar.current
        let days = Set(dates.map { cal.startOfDay(for: $0) }).sorted()
        var best = 0, cur = 0
        var prev: Date?
        for d in days {
            if let p = prev, cal.dateComponents([.day], from: p, to: d).day == 1 { cur += 1 } else { cur = 1 }
            best = max(best, cur)
            prev = d
        }
        return best
    }

    static func yuan(_ cents: Int) -> String {
        cents % 100 == 0 ? "¥\(cents / 100)" : "¥" + String(format: "%.2f", Double(cents) / 100)
    }
}
