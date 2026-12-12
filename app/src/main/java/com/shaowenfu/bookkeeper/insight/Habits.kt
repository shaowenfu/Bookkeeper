package com.shaowenfu.bookkeeper.insight

import com.shaowenfu.bookkeeper.data.AppDatabase
import com.shaowenfu.bookkeeper.data.LineItem
import com.shaowenfu.bookkeeper.data.Tx
import java.util.Calendar
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

/**
 * 消费习惯：不靠用户一笔笔盖章，直接从账本里看出来的规律。
 * 概览页的“消费习惯”、记账弹窗 / 通知里的那句提醒、助手的背景信息都用这里。
 */
object Habits {
    data class Insight(
        val title: String,
        val detail: String,
        /** 照建议做，每月大约能省多少（分）；0 = 只是提醒 */
        val saveCents: Long,
    )

    private const val DAY = 24 * 3600_000L
    private val FEE = Regex("配送费|打包费|运费|服务费")

    /** 最近 30 天（账本不满 30 天就按实际天数）的习惯，按能省多少排 */
    fun insights(txs: List<Tx>, items: List<LineItem>, now: Long = System.currentTimeMillis()): List<Insight> {
        val active = txs.filter { it.status != Tx.STATUS_VOID }
        val from = now - 30 * DAY
        val exp = active.filter { it.direction == "expense" && it.occurredAt in from..now }
        if (exp.isEmpty()) return emptyList()
        val firstAt = active.minOf { it.occurredAt }
        val spanDays = ((now - maxOf(from, firstAt)).toDouble() / DAY).coerceIn(3.0, 30.0)
        val perMonth = 30.0 / spanDays
        val out = ArrayList<Insight>()

        // 1. 同一品牌去得太勤
        val brands = Brands.group(exp.mapNotNull { it.merchant })
        exp.filter { it.merchant != null && it.category != "交通" && it.category != "住房与生活缴费" && !it.isAutoDebit }
            .groupBy { brands[it.merchant!!]!! }
            .filter { it.value.size >= 4 }
            .forEach { (brand, list) ->
                val total = list.sumOf { it.amountCents }
                val avg = total / list.size
                val perWeek = list.size / spanDays * 7
                val streak = longestStreak(list.map { it.occurredAt })
                val save = if (perWeek > 2) ((perWeek - 2) * 30 / 7 * avg).roundToLong() else 0L
                out += Insight(
                    "$brand ${list.size} 次，${yuan(total)}",
                    buildString {
                        append("平均每次 ${yuan(avg)}，每周约 ${"%.1f".format(perWeek)} 次")
                        if (streak >= 3) append("，最长连续 $streak 天")
                        append("。")
                        if (save > 0) append("一周控制在 2 次，每月约省 ${yuan(save)}。")
                    },
                    save,
                )
            }

        // 2. 外卖 / 快递的配送费、打包费
        val ids = exp.map { it.id }.toSet()
        val fees = items.filter { it.txId in ids && (it.amountCents ?: 0L) > 0 && FEE.containsMatchIn(it.name) }
        val feeSum = fees.sumOf { it.amountCents ?: 0L }
        if (feeSum >= 500) {
            out += Insight("配送费、打包费 ${yuan(feeSum)}", "${fees.size} 次。到店吃或自提，这部分可以全省。", (feeSum * perMonth).roundToLong())
        }

        // 3. 自己盖过“可选 / 不必要”的
        val optional = exp.filter { it.necessity == Tx.WANT || it.necessity == Tx.WASTE }
        if (optional.isNotEmpty()) {
            val sum = optional.sumOf { it.amountCents }
            val waste = optional.filter { it.necessity == Tx.WASTE }.sumOf { it.amountCents }
            out += Insight(
                "盖了“可选 / 不必要”的 ${optional.size} 笔，${yuan(sum)}",
                if (waste > 0) "其中不必要的 ${yuan(waste)}，这部分可以直接不花。" else "都是可选的，少买一半就是 ${yuan(sum / 2)}。",
                ((waste + (sum - waste) / 2) * perMonth).roundToLong(),
            )
        }

        // 4. 吃饭的日均
        val food = exp.filter { it.category == "餐饮" }
        if (food.size >= 5) {
            val daily = (food.sumOf { it.amountCents } / spanDays).roundToLong()
            out += Insight("吃饭日均 ${yuan(daily)}", "最近 ${spanDays.roundToLong()} 天 ${food.size} 笔。", 0)
        }

        // 5. 自动扣费：容易忘
        val auto = active.filter { it.isAutoDebit && it.direction == "expense" && it.occurredAt in from..now }
        if (auto.isNotEmpty()) {
            out += Insight(
                "自动扣费 ${auto.size} 项，${yuan(auto.sumOf { it.amountCents })}",
                auto.joinToString("、") { it.merchant ?: it.app ?: "未知" } + "。不用的及时退订。",
                0,
            )
        }

        // 6. 同一品牌短时间里付了两笔大钱：可能重复购买
        exp.filter { it.amountCents >= 5000 && it.merchant != null }.groupBy { brands[it.merchant!!]!! }.forEach { (brand, list) ->
            val sorted = list.sortedBy { it.occurredAt }
            val dup = sorted.zipWithNext().firstOrNull { (a, b) -> b.occurredAt - a.occurredAt < DAY }
            if (dup != null && brand.length >= 2) {
                out += Insight(
                    "$brand 一天内付了两笔",
                    "${yuan(dup.first.amountCents)} 和 ${yuan(dup.second.amountCents)}。确认一下是不是同一样东西买了两次。",
                    minOf(dup.first.amountCents, dup.second.amountCents),
                )
            }
        }
        return out.sortedByDescending { it.saveCents }
    }

    /** 记账时的一句提醒：同一品牌这周第几次、这个月花了多少。只有第 2 次起才说 */
    suspend fun nudge(db: AppDatabase, tx: Tx): String? {
        val key = Brands.key(tx.merchant) ?: return null
        val all = db.txs().allActive().filter { it.direction == "expense" && Brands.same(Brands.key(it.merchant), key) }
        val week = all.count { it.occurredAt > tx.occurredAt - 7 * DAY && it.occurredAt <= tx.occurredAt + 60_000 }
        if (week < 2) return null
        val monthStart = Calendar.getInstance().apply {
            timeInMillis = tx.occurredAt
            set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val month = all.filter { it.occurredAt >= monthStart }
        val name = Brands.group(all.mapNotNull { it.merchant })[tx.merchant] ?: key
        return "7 天内第 $week 次$name，本月 ${month.size} 次共 ${yuan(month.sumOf { it.amountCents })}"
    }

    /** 给助手的背景：几行文字 */
    fun summary(txs: List<Tx>, items: List<LineItem>): String =
        insights(txs, items).take(6).joinToString("\n") { "- ${it.title}：${it.detail}" }

    private fun longestStreak(times: List<Long>): Int {
        val days = times.map { dayIndex(it) }.toSortedSet().toList()
        var best = 0; var cur = 0; var prev = Long.MIN_VALUE
        for (d in days) { cur = if (d == prev + 1) cur + 1 else 1; best = maxOf(best, cur); prev = d }
        return best
    }

    private fun dayIndex(t: Long): Long {
        val offset = java.util.TimeZone.getDefault().getOffset(t)
        return TimeUnit.MILLISECONDS.toDays(t + offset)
    }

    private fun yuan(cents: Long): String {
        val y = cents / 100.0
        return if (cents % 100 == 0L) "¥${cents / 100}" else "¥" + "%.2f".format(y)
    }
}
