package com.shaowenfu.bookkeeper.insight

import com.shaowenfu.bookkeeper.data.MerchantRule

/**
 * 品牌归并：同一家店在不同页面上的名字不一样，
 * 例如“煲仔皇北京海淀大悦城店”“煲仔皇煲仔饭专门店（北京海淀…”都是煲仔皇，“北京盒马鲜生北清路店”和“盒马”是一家。
 * 统计习惯、沿用分类、给商品建议时按品牌算，而不是按完整店名。
 */
object Brands {
    private val CITIES = listOf(
        "北京", "上海", "天津", "重庆", "广州", "深圳", "杭州", "南京", "苏州", "成都", "武汉", "西安", "长沙", "郑州",
        "青岛", "厦门", "宁波", "合肥", "济南", "福州", "昆明", "沈阳", "大连", "哈尔滨", "海淀", "朝阳",
    )
    private val SUFFIXES = listOf(
        "有限责任公司", "股份有限公司", "有限公司", "官方旗舰店", "旗舰店", "专卖店", "专营店", "专门店", "直营店", "分店", "总店", "门店", "店",
    )

    /** 店名 → 品牌关键词；认不出时返回去掉括号的店名 */
    fun key(merchant: String?): String? {
        var s = merchant?.trim() ?: return null
        s = s.substringBefore('（').substringBefore('(').replace("…", "").replace("...", "").replace("*", "").trim()
        for (city in CITIES) if (s.startsWith(city) && s.length > city.length + 1) { s = s.removePrefix(city); break }
        for (city in CITIES) {
            val i = s.indexOf(city)
            if (i >= 2) { s = s.substring(0, i); break }
        }
        var changed = true
        while (changed) {
            changed = false
            for (suf in SUFFIXES) if (s.endsWith(suf) && s.length > suf.length + 1) { s = s.dropLast(suf.length); changed = true; break }
        }
        return s.trim().ifEmpty { null }
    }

    /** 两个关键词是不是同一个品牌：短的是长的开头，且至少两个字 */
    fun same(a: String?, b: String?): Boolean {
        if (a == null || b == null) return false
        val (short, long) = if (a.length <= b.length) a to b else b to a
        return short.length >= 2 && long.startsWith(short)
    }

    /** 给一组店名分品牌：店名 → 品牌（同组里最短的关键词） */
    fun group(merchants: Collection<String>): Map<String, String> {
        val keys = merchants.associateWith { key(it) }
        val roots = ArrayList<String>()
        keys.values.filterNotNull().distinct().sortedBy { it.length }.forEach { k ->
            if (roots.none { same(it, k) }) roots += k
        }
        return keys.mapValues { (m, k) -> k?.let { kk -> roots.firstOrNull { same(it, kk) } } ?: m }
    }

    /** 这个品牌下面别的店名设过的分类 / 必要性 */
    fun ruleFor(merchant: String, rules: List<MerchantRule>): MerchantRule? {
        val k = key(merchant) ?: return null
        return rules.filter { same(key(it.merchant), k) }.maxByOrNull { it.updatedAt }
    }
}
