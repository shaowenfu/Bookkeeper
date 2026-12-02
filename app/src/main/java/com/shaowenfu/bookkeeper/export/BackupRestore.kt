package com.shaowenfu.bookkeeper.export

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.shaowenfu.bookkeeper.data.AppDatabase
import com.shaowenfu.bookkeeper.data.ChatMessage
import com.shaowenfu.bookkeeper.data.Feedback
import com.shaowenfu.bookkeeper.data.LineItem
import com.shaowenfu.bookkeeper.data.MerchantRule
import com.shaowenfu.bookkeeper.data.RawEvent
import com.shaowenfu.bookkeeper.data.ServiceEvent
import com.shaowenfu.bookkeeper.data.Tx
import com.shaowenfu.bookkeeper.data.TxEvent
import com.shaowenfu.bookkeeper.recognize.Ledger
import com.shaowenfu.bookkeeper.settings.Prefs
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * 从“导出 JSON”恢复账本（卸载重装、换手机后用）。
 * 可以重复导入：已经在账本里的记录会跳过，不会变成两笔。截图本身不在备份里，恢复后只有识别结果。
 */
object BackupRestore {
    data class Result(val txs: Int, val skipped: Int, val items: Int, val feedback: Int)

    private fun time(s: String?): Long? {
        if (s.isNullOrBlank() || s == "null") return null
        return runCatching { SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US).parse(s)?.time }.getOrNull()
    }

    private fun JSONObject.str(k: String): String? = if (isNull(k)) null else optString(k).takeIf { it.isNotEmpty() }
    private fun JSONObject.long(k: String): Long? = if (isNull(k)) null else optLong(k)
    private fun JSONObject.dbl(k: String): Double? = if (isNull(k)) null else optDouble(k).takeIf { !it.isNaN() }
    private fun JSONObject.arr(k: String): JSONArray = optJSONArray(k) ?: JSONArray()
    private inline fun JSONArray.each(f: (JSONObject) -> Unit) {
        for (i in 0 until length()) optJSONObject(i)?.let(f)
    }

    suspend fun restore(context: Context, uri: Uri): Result {
        val app = context.applicationContext
        val text = app.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: error("读不到这个文件")
        val root = runCatching { JSONObject(text.trimStart('\uFEFF')) }.getOrElse { error("不是 JSON 文件") }
        if (root.optString("format") != "bookkeeper-ledger") error("不是截图记账导出的 JSON 备份")

        val db = AppDatabase.get(app)
        var txNew = 0; var txSkipped = 0; var itemCount = 0; var fbCount = 0

        db.withTransaction {
            // 备份里的 id → 这台手机上的新 id
            val rawMap = HashMap<Long, Long>()
            val txMap = HashMap<Long, Long>()
            val freshTx = HashSet<Long>()

            root.arr("raw_events").each { o ->
                val createdAt = time(o.str("created_at")) ?: return@each
                val source = o.str("source") ?: "restore"
                val oldId = o.optLong("id")
                val existing = db.rawEvents().findId(createdAt, source)
                if (existing != null) { rawMap[oldId] = existing; return@each }
                val status = o.str("status") ?: RawEvent.STATUS_DONE
                // 截图不在备份里，没识别完的也没法再识别：标成失败且不再重试
                val unfinished = status == RawEvent.STATUS_PENDING || status == RawEvent.STATUS_FAILED
                val result = if (o.isNull("result")) null else o.opt("result")?.toString()
                rawMap[oldId] = db.rawEvents().insert(
                    RawEvent(
                        createdAt = createdAt, source = source, packageName = o.str("package_name"),
                        imagePath = null, imageStatus = o.str("image_status") ?: "none",
                        flatText = o.str("flat_text"), textChars = o.optInt("text_chars"),
                        status = if (unfinished) RawEvent.STATUS_FAILED else status,
                        attempts = if (unfinished) RawEvent.MAX_ATTEMPTS else o.optInt("attempts"),
                        lastError = o.str("last_error"), model = o.str("model"), resultJson = result,
                        latencyMs = o.long("latency_ms"),
                    )
                )
            }

            root.arr("transactions").each { o ->
                val createdAt = time(o.str("created_at")) ?: return@each
                val occurredAt = time(o.str("occurred_at")) ?: createdAt
                val amount = o.optLong("amount_cents")
                val oldId = o.optLong("id")
                val existing = db.txs().findId(createdAt, amount)
                if (existing != null) { txMap[oldId] = existing; txSkipped++; return@each }
                val id = db.txs().insert(
                    Tx(
                        createdAt = createdAt, updatedAt = time(o.str("updated_at")) ?: createdAt,
                        occurredAt = occurredAt, timeEstimated = o.optBoolean("time_estimated"),
                        amountCents = amount, direction = o.str("direction") ?: "expense",
                        merchant = Ledger.normMerchant(o.str("merchant")), app = o.str("app"), channel = o.str("channel"),
                        funding = Ledger.normFunding(o.str("funding")), category = o.str("category"),
                        isAutoDebit = o.optBoolean("is_auto_debit"), needsReview = o.optBoolean("needs_review"),
                        status = o.str("status") ?: Tx.STATUS_CONFIRMED, note = o.str("note"),
                        necessity = o.str("necessity"), confidence = o.dbl("confidence"),
                    )
                )
                txMap[oldId] = id; freshTx += id; txNew++
            }

            // 商品明细和来源关系只给这次新恢复的交易补，已有的不动
            root.arr("line_items").each { o ->
                val txId = txMap[o.optLong("tx_id")] ?: return@each
                if (txId !in freshTx) return@each
                val name = o.str("name") ?: return@each
                db.lineItems().insert(
                    LineItem(txId = txId, name = name, qty = o.dbl("qty"), amountCents = o.long("amount_cents"),
                        rawEventId = o.long("raw_event_id")?.let { rawMap[it] })
                )
                itemCount++
            }
            root.arr("tx_events").each { o ->
                val txId = txMap[o.optLong("tx_id")] ?: return@each
                val rawId = rawMap[o.optLong("raw_event_id")] ?: return@each
                if (txId in freshTx) db.txEvents().insert(TxEvent(txId, rawId, o.str("role") ?: "source"))
            }
            root.arr("service_events").each { o ->
                val at = time(o.str("at")) ?: return@each
                val type = o.str("type") ?: return@each
                if (db.serviceEvents().count(at, type) == 0) db.serviceEvents().insert(ServiceEvent(at = at, type = type, detail = o.str("detail")))
            }
            root.arr("feedback").each { o ->
                val at = time(o.str("created_at")) ?: return@each
                val body = o.str("text") ?: return@each
                if (db.feedback().count(at, body) == 0) {
                    db.feedback().insert(
                        Feedback(createdAt = at, kind = o.str("kind") ?: "other", text = body,
                            txId = o.long("tx_id")?.let { txMap[it] }, appVersion = o.str("app_version"))
                    )
                    fbCount++
                }
            }
            root.arr("chat_messages").each { o ->
                val at = time(o.str("created_at")) ?: return@each
                val role = o.str("role") ?: return@each
                if (db.chat().count(at, role) == 0) {
                    db.chat().insert(
                        ChatMessage(createdAt = at, role = role, text = o.optString("text"), html = o.str("html"),
                            sql = o.str("sql"), isError = o.optBoolean("is_error"))
                    )
                }
            }
            root.arr("merchant_rules").each { o ->
                val m = o.str("merchant") ?: return@each
                if (db.rules().get(m) == null) {
                    db.rules().upsert(MerchantRule(m, o.str("category"), o.str("necessity"), time(o.str("updated_at")) ?: System.currentTimeMillis()))
                }
            }
        }
        root.optJSONObject("settings")?.optLong("monthly_budget_cents")?.takeIf { it > 0 }?.let { budget ->
            val prefs = Prefs(app)
            if (prefs.monthlyBudgetCents == 0L) prefs.monthlyBudgetCents = budget
        }
        return Result(txNew, txSkipped, itemCount, fbCount)
    }
}
