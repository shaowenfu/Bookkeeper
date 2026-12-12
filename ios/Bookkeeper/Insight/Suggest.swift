import Foundation
import SwiftData

/// 记账通知里的商品候选 + 一句提醒
struct ItemPrompt {
    let tx: Tx
    let suggestions: [String]
    let nudge: String?
}

/// “这笔买了什么”的候选：同一品牌以前买过的（按次数），不够再按分类和时间段补。与 Android 版 Suggest.kt 一致
@MainActor
enum Suggest {
    private static let notGoods = try! NSRegularExpression(pattern: "配送|打包|运费|优惠|红包|补贴|减免|立减|满减|折扣|抵扣|券|免单|Discount|服务费|餐具|按饭数量", options: [.caseInsensitive])

    static func items(_ ctx: ModelContext, for tx: Tx, max: Int = 4) -> [String] {
        var out: [String] = []
        if let key = Brands.key(tx.merchant) {
            let confirmed = Tx.confirmed
            let all = (try? ctx.fetch(FetchDescriptor<Tx>(predicate: #Predicate { $0.status == confirmed }))) ?? []
            let ids = Set(all.filter { $0.id != tx.id && Brands.same(Brands.key($0.merchant), key) }.map(\.id))
            if !ids.isEmpty {
                let items = (try? ctx.fetch(FetchDescriptor<LineItem>())) ?? []
                var count: [String: Int] = [:]
                for it in items where ids.contains(it.txId) && (it.amountCents ?? 0) >= 0 {
                    let n = it.name.trimmingCharacters(in: .whitespaces)
                    if notGoods.firstMatch(in: n, range: NSRange(n.startIndex..., in: n)) != nil { continue }
                    count[n, default: 0] += 1
                }
                for (n, _) in count.sorted(by: { $0.value > $1.value }) where out.count < max { out.append(n) }
            }
        }
        for p in presets(tx) where out.count < max && !out.contains(p) { out.append(p) }
        return out
    }

    private static func presets(_ tx: Tx) -> [String] {
        let h = Calendar.current.component(.hour, from: tx.occurredAt)
        let meal: String
        switch h {
        case 4...9: meal = "早饭"
        case 10...14: meal = "午饭"
        case 15...16: meal = "下午茶"
        case 17...21: meal = "晚饭"
        default: meal = "夜宵"
        }
        switch tx.category {
        case "餐饮": return [meal, "饮料", "零食"]
        case "交通": return ["地铁", "打车", "公交", "共享单车"]
        case "日用购物": return ["零食", "水果", "日用品", "衣物"]
        case "数码与软件订阅": return ["配件", "会员订阅", "云服务"]
        case "住房与生活缴费": return ["话费", "电费", "水费", "房租"]
        case "娱乐": return ["电影", "游戏", "会员"]
        case "运动": return ["健身", "球场", "装备"]
        case "医疗": return ["药", "挂号", "检查"]
        default: return [meal, "零食", "日用品"]
        }
    }
}
