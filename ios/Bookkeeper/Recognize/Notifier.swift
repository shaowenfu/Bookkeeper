import Foundation
import SwiftData
import UserNotifications

/// 记账结果通知。记上了的带“撤销”按钮，不用打开 App。
enum Notifier {
    static let recordedCategory = "recorded"
    static let undoAction = "undo"

    static let writeAction = "write_item"
    static let pickPrefix = "pick_"
    private static let savedKey = "item_categories"

    /**
     * 通知分类。“已记账、还不知道买了什么”的那条，每条有自己的分类：按钮是这笔的候选商品（标题每次不一样），
     * 再加一个“写商品”输入框和“撤销”。系统只认最后一次注册的全部分类，所以最近 10 个存起来，启动时一起重新注册。
     */
    static func registerCategories() {
        let undo = UNNotificationAction(identifier: undoAction, title: "撤销", options: [.destructive])
        var cats: Set<UNNotificationCategory> = [UNNotificationCategory(identifier: recordedCategory, actions: [undo], intentIdentifiers: [])]
        for (id, names) in savedCategories() { cats.insert(itemCategory(id: id, suggestions: names)) }
        UNUserNotificationCenter.current().setNotificationCategories(cats)
    }

    private static func itemCategory(id: String, suggestions: [String]) -> UNNotificationCategory {
        var actions: [UNNotificationAction] = suggestions.prefix(2).enumerated().map { i, n in
            UNNotificationAction(identifier: "\(pickPrefix)\(i)", title: n.count > 12 ? String(n.prefix(11)) + "…" : n, options: [])
        }
        actions.append(UNTextInputNotificationAction(identifier: writeAction, title: "写商品", options: [],
                                                     textInputButtonTitle: "记上", textInputPlaceholder: "买了什么，几样用逗号隔开"))
        actions.append(UNNotificationAction(identifier: undoAction, title: "撤销", options: [.destructive]))
        return UNNotificationCategory(identifier: id, actions: actions, intentIdentifiers: [])
    }

    private static func savedCategories() -> [(String, [String])] {
        let raw = UserDefaults.standard.array(forKey: savedKey) as? [[String: Any]] ?? []
        return raw.compactMap { d in
            guard let id = d["id"] as? String, let names = d["names"] as? [String] else { return nil }
            return (id, names)
        }
    }

    private static func saveCategory(id: String, suggestions: [String]) {
        var raw = UserDefaults.standard.array(forKey: savedKey) as? [[String: Any]] ?? []
        raw.append(["id": id, "names": suggestions])
        UserDefaults.standard.set(Array(raw.suffix(10)), forKey: savedKey)
        registerCategories()
    }

    static func requestPermission() {
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { _, _ in }
    }

    static func notificationsAllowed() async -> Bool {
        let s = await UNUserNotificationCenter.current().notificationSettings()
        return s.authorizationStatus == .authorized || s.authorizationStatus == .provisional
    }

    /// 一句话总结，快捷指令和通知都用
    @MainActor
    static func summary(_ r: Recognizer.Result) -> (title: String, body: String) {
        if let err = r.error {
            let final = r.event.attempts >= RawEvent.maxAttempts
            return ("识别失败", final ? "已重试 \(r.event.attempts) 次：\(err)" : "\(err)。打开 App 时会自动重试")
        }
        if r.outcomes.isEmpty { return ("没有识别到交易", "这一屏上没有找到付款信息") }
        let lines = r.outcomes.map { o -> String in
            let t = o.tx
            let who = t.merchant ?? t.app ?? "未知商户"
            return "\(Money.directionLabel(t.direction)) ¥\(Money.yuan(t.amountCents)) · \(who)" + (o.merged ? "（补充到已有的一笔）" : "")
        }
        return (r.outcomes.count == 1 ? "已记账" : "已记账 \(r.outcomes.count) 笔", lines.joined(separator: "\n"))
    }

    @MainActor
    static func report(_ r: Recognizer.Result) {
        // 失败但还会重试的不打扰
        if r.error != nil && r.event.attempts < RawEvent.maxAttempts { return }
        let s = summary(r)
        let c = UNMutableNotificationContent()
        c.title = s.title
        c.body = s.body
        let created = r.outcomes.filter { !$0.merged }.map { $0.tx.id.uuidString }
        if !created.isEmpty {
            c.categoryIdentifier = recordedCategory
            c.userInfo = ["tx_ids": created]
        }
        // 只记了一笔、不知道买了什么：通知上直接点选 / 写商品，不用回 App
        if r.outcomes.count == 1, let p = r.prompts[r.outcomes[0].tx.id] {
            let catId = "items-" + p.tx.id.uuidString
            saveCategory(id: catId, suggestions: p.suggestions)
            c.categoryIdentifier = catId
            c.userInfo = ["tx_ids": created, "tx_id": p.tx.id.uuidString, "suggestions": Array(p.suggestions.prefix(2))]
            if let n = p.nudge { c.body += "\n" + n }
            c.body += "\n买了什么？长按这条通知点选或直接写"
        }
        let req = UNNotificationRequest(identifier: r.event.id.uuidString, content: c, trigger: nil)
        UNUserNotificationCenter.current().add(req)
    }

    /// 通知上点了候选商品或写了商品：补到那一笔。写了几样用逗号隔开；原来没明细、只写一样时整笔钱算它的
    @MainActor
    static func addItems(txId: String, text: String) {
        guard let id = UUID(uuidString: txId) else { return }
        let ctx = Storage.container.mainContext
        guard let t = try? ctx.fetch(FetchDescriptor<Tx>(predicate: #Predicate { $0.id == id })).first else { return }
        let names = text.components(separatedBy: CharacterSet(charactersIn: ",，、;；\n"))
            .map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }.prefix(10)
        guard !names.isEmpty else { return }
        let existing = (try? ctx.fetchCount(FetchDescriptor<LineItem>(predicate: #Predicate { $0.txId == id }))) ?? 0
        for (i, n) in names.enumerated() {
            let amount = existing == 0 && names.count == 1 ? t.amountCents : nil
            ctx.insert(LineItem(txId: id, name: n, qty: 1, amountCents: amount, rawEventId: nil, position: existing + i))
        }
        t.updatedAt = .now
        try? ctx.save()
    }

    @MainActor
    static func undo(txIds: [String]) {
        let ctx = Storage.container.mainContext
        for s in txIds {
            guard let id = UUID(uuidString: s) else { continue }
            let fd = FetchDescriptor<Tx>(predicate: #Predicate { $0.id == id })
            if let t = try? ctx.fetch(fd).first {
                t.status = Tx.voided
                t.updatedAt = .now
            }
        }
        try? ctx.save()
    }
}
