import SwiftData
import SwiftUI

struct TxDetailView: View {
    @Bindable var tx: Tx
    @Environment(\.modelContext) private var ctx
    @Environment(\.dismiss) private var dismiss
    @Query private var items: [LineItem]
    @State private var amount = ""
    /// 正在拍的是 "product_camera" 还是 "receipt_camera"；nil = 没在拍
    @State private var shooting: String?
    @State private var newItem = ""
    @State private var addingItem = false
    @State private var working = false

    init(tx: Tx) {
        self.tx = tx
        let id = tx.id
        _items = Query(filter: #Predicate<LineItem> { $0.txId == id }, sort: \LineItem.position)
    }

    var body: some View {
        Form {
            Section("金额") {
                TextField("金额（元）", text: $amount)
                    .keyboardType(.decimalPad)
                    .onAppear { amount = Money.yuan(tx.amountCents) }
                Picker("类型", selection: $tx.direction) {
                    ForEach(Money.directions, id: \.self) { Text(Money.directionLabel($0)).tag($0) }
                }
                DatePicker("时间", selection: $tx.occurredAt)
            }
            Section("信息") {
                TextField("商户", text: optional($tx.merchant))
                Picker("分类", selection: optional($tx.category)) {
                    Text("未分类").tag("")
                    ForEach(Prompts.categories, id: \.self) { Text($0).tag($0) }
                }
                TextField("备注", text: optional($tx.note), axis: .vertical)
                LabeledContent("渠道", value: tx.channel ?? "—")
                LabeledContent("付款方式", value: tx.funding ?? "—")
                LabeledContent("App", value: tx.app ?? "—")
                Toggle("自动扣费", isOn: $tx.isAutoDebit)
                if tx.needsReview { Toggle("需核对", isOn: $tx.needsReview) }
            }
            Section {
                ForEach(items) { it in
                    HStack {
                        Text(it.name)
                        if let q = it.qty, q != 1 { Text("×\(q.formatted())").foregroundStyle(.secondary) }
                        Spacer()
                        if let c = it.amountCents { Text((c < 0 ? "-¥" : "¥") + Money.yuan(abs(c))).monospacedDigit().foregroundStyle(c < 0 ? .green : .primary) }
                    }
                }
                .onDelete { idx in
                    for i in idx { ctx.delete(items[i]) }
                    try? ctx.save()
                }
                if items.isEmpty { Text("还不知道这笔买了什么。").foregroundStyle(.secondary) }
                HStack {
                    Button { shooting = "product_camera" } label: { Label("拍商品", systemImage: "camera") }
                        .buttonStyle(.bordered)
                    Button { shooting = "receipt_camera" } label: { Label(items.isEmpty ? "拍小票" : "重拍小票", systemImage: "doc.text.viewfinder") }
                        .buttonStyle(.bordered)
                    Spacer()
                    Button("加一行") { newItem = ""; addingItem = true }
                }
                if working { ProgressView("正在识别…") }
            } header: {
                Text("买了什么")
            } footer: {
                Text("拍商品：拍买到的东西本身，认出来往后加；拍小票会替换现有明细。左滑可以删除一行。")
            }
            Section {
                Button("删除这笔", role: .destructive) {
                    tx.status = Tx.voided
                    tx.updatedAt = .now
                    try? ctx.save()
                    dismiss()
                }
            }
        }
        .sheet(isPresented: Binding(get: { shooting != nil }, set: { if !$0 { shooting = nil } })) {
            CameraPicker { data in
                let source = shooting ?? "product_camera"
                working = true
                Task {
                    if let e = try? Recognizer.shared.enqueue(imageData: data, source: source, targetTxId: tx.id) {
                        _ = await Recognizer.shared.process(e)
                    }
                    working = false
                }
            }
            .ignoresSafeArea()
        }
        .alert("加一行商品", isPresented: $addingItem) {
            TextField("商品名，几样用逗号隔开", text: $newItem)
            Button("记上") { Notifier.addItems(txId: tx.id.uuidString, text: newItem) }
            Button("取消", role: .cancel) {}
        }
        .navigationTitle("¥\(Money.yuan(tx.amountCents))")
        .navigationBarTitleDisplayMode(.inline)
        .onDisappear {
            if let c = Ledger.parseCents(amount), c > 0 { tx.amountCents = c }
            tx.updatedAt = .now
            try? ctx.save()
        }
    }

    private func optional(_ b: Binding<String?>) -> Binding<String> {
        Binding(get: { b.wrappedValue ?? "" }, set: { b.wrappedValue = $0.isEmpty ? nil : $0 })
    }
}
