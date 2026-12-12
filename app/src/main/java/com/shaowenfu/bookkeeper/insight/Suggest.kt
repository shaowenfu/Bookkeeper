package com.shaowenfu.bookkeeper.insight

import com.shaowenfu.bookkeeper.data.AppDatabase
import com.shaowenfu.bookkeeper.data.Tx
import java.util.Calendar

/** 记账弹窗里的商品选项 + 记账提醒，一起交给弹窗 / 通知 */
data class ItemPrompt(val tx: Tx, val suggestions: List<String>, val nudge: String?)

/**
 * “这笔买了什么”的候选：先用同一品牌以前买过的商品（按次数），不够再按分类和时间段补几个常见的。
 */
object Suggest {
    /** 优惠、运费这类不是“买了什么” */
    private val NOT_GOODS = Regex("配送|打包|运费|优惠|红包|补贴|减免|立减|满减|折扣|抵扣|券|免单|Discount|服务费|餐具|按饭数量", RegexOption.IGNORE_CASE)

    suspend fun items(db: AppDatabase, tx: Tx, max: Int = 4): List<String> {
        val out = LinkedHashSet<String>()
        val key = Brands.key(tx.merchant)
        if (key != null) {
            val sameBrand = db.txs().allActive().filter { it.id != tx.id && Brands.same(Brands.key(it.merchant), key) }.map { it.id }.toSet()
            if (sameBrand.isNotEmpty()) {
                db.lineItems().all().asSequence()
                    .filter { it.txId in sameBrand && (it.amountCents ?: 0L) >= 0L && !NOT_GOODS.containsMatchIn(it.name) }
                    .groupingBy { it.name.trim() }.eachCount()
                    .entries.sortedByDescending { it.value }
                    .forEach { if (out.size < max) out += it.key }
            }
        }
        for (p in presets(tx)) { if (out.size >= max) break; out += p }
        return out.toList()
    }

    private fun presets(tx: Tx): List<String> {
        val h = Calendar.getInstance().apply { timeInMillis = tx.occurredAt }.get(Calendar.HOUR_OF_DAY)
        val meal = when (h) { in 4..9 -> "早饭"; in 10..14 -> "午饭"; in 15..16 -> "下午茶"; in 17..21 -> "晚饭"; else -> "夜宵" }
        return when (tx.category) {
            "餐饮" -> listOf(meal, "饮料", "零食")
            "交通" -> listOf("地铁", "打车", "公交", "共享单车")
            "日用购物" -> listOf("零食", "水果", "日用品", "衣物")
            "数码与软件订阅" -> listOf("配件", "会员订阅", "云服务")
            "住房与生活缴费" -> listOf("话费", "电费", "水费", "房租")
            "娱乐" -> listOf("电影", "游戏", "会员")
            "运动" -> listOf("健身", "球场", "装备")
            "医疗" -> listOf("药", "挂号", "检查")
            else -> listOf(meal, "零食", "日用品")
        }
    }
}
