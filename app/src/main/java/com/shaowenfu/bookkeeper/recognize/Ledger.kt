package com.shaowenfu.bookkeeper.recognize

import android.content.Context
import androidx.room.withTransaction
import com.shaowenfu.bookkeeper.data.AppDatabase
import com.shaowenfu.bookkeeper.data.LineItem
import com.shaowenfu.bookkeeper.data.RawEvent
import com.shaowenfu.bookkeeper.data.Tx
import com.shaowenfu.bookkeeper.data.TxEvent
import com.shaowenfu.bookkeeper.insight.Brands
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * 把一次识别结果写进账本。
 * 同一笔钱可能从支付成功页、订单详情、账单列表多次进来：同金额、同方向、时间接近的合并成一笔，只补空缺字段。
 */
object Ledger {
    data class Outcome(val tx: Tx, val merged: Boolean)

    private val DIRECTIONS = setOf("expense", "refund", "income", "transfer", "repayment")
    private const val MIN = 60_000L

    /** 屏幕文字里确实出现过金额，才拿它核对模型读出的金额 */
    private val MONEY_IN_TEXT = Regex("[¥￥]\\s*\\d|\\d+\\.\\d{2}")

    suspend fun apply(context: Context, raw: RawEvent, result: JSONObject): List<Outcome> {
        val db = AppDatabase.get(context)
        val arr = result.optJSONArray("transactions") ?: return emptyList()
        val pageApp = clean(result.optString("app"))?.takeIf { it != "其他" } ?: Prompts.appName(raw.packageName)
        val outcomes = ArrayList<Outcome>()

        db.withTransaction {
            // 用户指定了“给这一笔补明细”：不走金额匹配，直接把小票内容补到那一笔上
            val target = raw.targetTxId?.let { db.txs().get(it) }
            if (target != null) {
                val o = arr.optJSONObject(0) ?: return@withTransaction
                val items = parseItems(o.optJSONArray("items"), clean(o.optString("merchant")))
                val now = System.currentTimeMillis()
                if (raw.source.startsWith("product")) {
                    // 拍商品：只认出买了什么，追加到这一笔，不动商户和已有明细
                    if (items.isEmpty()) return@withTransaction
                    val hadItems = db.lineItems().count(target.id) > 0
                    // 这一笔原来没有明细、照片里只有一种东西：整笔钱就是它的
                    val filled = if (!hadItems && items.size == 1 && items[0].amountCents == null) {
                        listOf(items[0].copy(amountCents = target.amountCents))
                    } else items
                    db.lineItems().insertAll(filled.map { it.copy(txId = target.id, rawEventId = raw.id) })
                    val merged = target.copy(updatedAt = now, category = target.category ?: clean(o.optString("category")))
                    db.txs().update(merged)
                    db.txEvents().insert(TxEvent(target.id, raw.id, "enrich"))
                    outcomes += Outcome(merged, merged = true)
                    return@withTransaction
                }
                val merged = target.copy(
                    updatedAt = now,
                    merchant = target.merchant ?: normMerchant(clean(o.optString("merchant"))),
                    channel = target.channel ?: clean(o.optString("channel")),
                    funding = target.funding ?: normFunding(clean(o.optString("funding"))),
                    category = target.category?.takeIf { it != "其他" } ?: clean(o.optString("category")) ?: target.category,
                )
                db.txs().update(merged)
                db.txEvents().insert(TxEvent(target.id, raw.id, "enrich"))
                if (items.isNotEmpty()) {
                    db.lineItems().deleteForTx(target.id)
                    db.lineItems().insertAll(items.map { it.copy(txId = target.id, rawEventId = raw.id) })
                }
                outcomes += Outcome(merged, merged = true)
                return@withTransaction
            }

            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val cents = parseCents(o.optString("amount")) ?: continue
                if (cents <= 0) continue
                val direction = o.optString("direction").takeIf { it in DIRECTIONS } ?: "expense"
                val parsedTime = parseTime(clean(o.optString("time")))
                val estimated = parsedTime == null
                val occurredAt = parsedTime ?: raw.createdAt
                val confidence = o.optDouble("confidence", 1.0)
                val amountStr = BigDecimal(cents).movePointLeft(2).setScale(2).toPlainString()
                val textMismatch = !raw.flatText.isNullOrBlank() && raw.textChars >= 10 && MONEY_IN_TEXT.containsMatchIn(raw.flatText) &&
                    !raw.flatText.replace(",", "").contains(amountStr)
                val merchant = normMerchant(clean(o.optString("merchant")))
                val funding = normFunding(clean(o.optString("funding")))
                val items = parseItems(o.optJSONArray("items"), merchant)
                val now = System.currentTimeMillis()

                val window = if (estimated) 30 * MIN else 15 * MIN
                val alreadyFromThisEvent = db.txEvents().txIdsFor(raw.id).toSet()
                val cand = db.txs().candidates(cents, direction, occurredAt, occurredAt - window, occurredAt + window)
                    .firstOrNull { it.id !in alreadyFromThisEvent }

                if (cand != null) {
                    // 同一笔拍了两次、商户名不一样（比如第一张被通知横幅挡住）：信把握更大的那张
                    val better = merchant != null && cand.merchant != null && merchant != cand.merchant &&
                        confidence > (cand.confidence ?: 1.0) + 0.05
                    val merged = cand.copy(
                        updatedAt = now,
                        occurredAt = if (cand.timeEstimated && !estimated) occurredAt else cand.occurredAt,
                        timeEstimated = cand.timeEstimated && estimated,
                        merchant = if (better) merchant else cand.merchant ?: merchant,
                        confidence = if (better) confidence else cand.confidence,
                        app = cand.app ?: pageApp,
                        channel = cand.channel ?: clean(o.optString("channel")),
                        funding = cand.funding ?: funding,
                        category = cand.category?.takeIf { it != "其他" } ?: clean(o.optString("category")) ?: cand.category,
                        isAutoDebit = cand.isAutoDebit || o.optBoolean("is_auto_debit"),
                    )
                    db.txs().update(merged)
                    db.txEvents().insert(TxEvent(cand.id, raw.id, "enrich"))
                    if (items.isNotEmpty() && db.lineItems().count(cand.id) == 0) {
                        db.lineItems().insertAll(items.map { it.copy(txId = cand.id, rawEventId = raw.id) })
                    }
                    outcomes += Outcome(merged, merged = true)
                } else {
                    // 这个商户以前手动改过分类 / 必要性的，直接沿用
                    val rule = merchant?.let { db.rules().get(it) ?: Brands.ruleFor(it, db.rules().all()) }
                    val tx = Tx(
                        createdAt = now, updatedAt = now,
                        occurredAt = occurredAt, timeEstimated = estimated,
                        amountCents = cents, direction = direction,
                        merchant = merchant,
                        app = pageApp,
                        channel = clean(o.optString("channel")),
                        funding = funding,
                        category = rule?.category ?: clean(o.optString("category")),
                        isAutoDebit = o.optBoolean("is_auto_debit"),
                        needsReview = textMismatch || confidence < 0.6,
                        necessity = rule?.necessity,
                        confidence = confidence,
                    )
                    val id = db.txs().insert(tx)
                    db.txEvents().insert(TxEvent(id, raw.id, "source"))
                    if (items.isNotEmpty()) db.lineItems().insertAll(items.map { it.copy(txId = id, rawEventId = raw.id) })
                    outcomes += Outcome(tx.copy(id = id), merged = false)
                }
            }
        }
        return outcomes
    }

    /** 同一种付款方式的不同写法归成一个，方便统计 */
    fun normFunding(s: String?): String? {
        if (s == null) return null
        val t = s.replace(Regex("[(（]\\s*\\d{3,4}\\s*[)）]"), "").trim()
        val l = t.lowercase()
        val boc = l.contains("boc") || l.contains("bank of china") || t.contains("中国银行") || t.contains("中行")
        return when {
            boc && (l.contains("credit") || t.contains("信用")) -> "中国银行信用卡"
            boc -> "中国银行储蓄卡"
            l == "balance" || l == "change" -> "零钱"
            else -> t.ifEmpty { null }
        }
    }

    /** “贾雪 (*雪)” 和 “贾雪（*雪）” 是同一个商户：括号统一成全角，去掉括号前的空格 */
    fun normMerchant(s: String?): String? =
        s?.replace('(', '（')?.replace(')', '）')?.replace(Regex("\\s+（"), "（")?.trim()?.ifEmpty { null }

    fun parseCents(s: String?): Long? {
        val t = s?.replace(",", "")?.replace("¥", "")?.replace("￥", "")?.trim()?.removePrefix("-")?.removePrefix("+") ?: return null
        if (t.isEmpty() || t == "null") return null
        return try {
            BigDecimal(t).setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact()
        } catch (e: Exception) { null }
    }

    private fun parseTime(s: String?): Long? {
        if (s == null) return null
        for (p in listOf("yyyy-MM-dd HH:mm", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd")) {
            try {
                val f = SimpleDateFormat(p, Locale.US).apply { isLenient = false }
                return f.parse(s)?.time
            } catch (_: Exception) { }
        }
        return null
    }

    /** 商品行的金额保留正负：优惠、减免是负数 */
    fun parseSignedCents(s: String?): Long? {
        val t = s?.replace("−", "-")?.trim() ?: return null
        val v = parseCents(t) ?: return null
        return if (t.startsWith("-")) -v else v
    }

    private fun parseItems(arr: JSONArray?, merchant: String?): List<LineItem> {
        if (arr == null) return emptyList()
        val list = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val name = clean(o.optString("name")) ?: return@mapNotNull null
            LineItem(
                txId = 0, name = name,
                qty = if (o.has("qty") && !o.isNull("qty")) o.optDouble("qty") else null,
                amountCents = parseSignedCents(o.optString("amount")),
            )
        }
        // 支付成功页没有商品时，模型有时会把商户名当成唯一一件“商品”，这不是明细
        if (list.size == 1 && merchant != null && normMerchant(list[0].name) == merchant) return emptyList()
        return list
    }

    private fun clean(s: String?): String? = s?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
}
