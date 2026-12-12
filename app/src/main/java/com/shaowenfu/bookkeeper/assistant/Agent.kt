package com.shaowenfu.bookkeeper.assistant

import android.content.Context
import com.shaowenfu.bookkeeper.data.AppDatabase
import com.shaowenfu.bookkeeper.data.ChatMessage
import com.shaowenfu.bookkeeper.insight.Habits
import com.shaowenfu.bookkeeper.recognize.DeepSeekClient
import com.shaowenfu.bookkeeper.recognize.Prompts
import com.shaowenfu.bookkeeper.settings.Prefs
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 支出助手：用自然语言问账本。
 *
 * 原则：数字必须由本地 SQL 算出来，模型只负责写查询、解释结果、画图。
 * 一次提问最多 6 轮：模型回 ```sql 代码块 → 本地只读执行 → 把结果交回模型 → …… → 模型给出最终回答，
 * 回答里可以带一个 ```html 代码块，在对话里渲染成可视化小网页。
 * 发给模型的只有它查询到的那部分数据，不会整库上传。
 */
object Agent {
    data class Reply(val text: String, val html: String?, val sqls: List<String>, val action: String? = null)

    private const val MAX_ROUNDS = 6
    private const val MAX_ROWS = 200
    private const val MAX_RESULT_CHARS = 6000

    private val SQL_BLOCK = Regex("```sql\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
    private val HTML_BLOCK = Regex("```html\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
    private val HTML_OPEN = Regex("```html\\s*([\\s\\S]*)$", RegexOption.IGNORE_CASE)
    private val ACTION_BLOCK = Regex("```action\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
    private val NECESSITIES = setOf("need", "want", "waste")
    private val WRITE_WORDS =
        Regex("\\b(insert|update|delete|drop|alter|create|attach|detach|pragma|vacuum|reindex)\\b", RegexOption.IGNORE_CASE)

    private fun system(now: Long, budgetCents: Long, habits: String): String = """
你是“细账”App 里的支出助手。用户的目标是：看清钱花在哪，尽可能减少不必要的开销。
现在是 ${SimpleDateFormat("yyyy-MM-dd HH:mm EEEE", Locale.CHINA).format(Date(now))}。${if (budgetCents > 0) "用户设的每月预算是 ${budgetCents / 100} 元。" else "用户还没有设每月预算。"}

## 数据
账本在本地 SQLite 里，你通过写 SQL 查询来获取数据。表结构：

tx（一行一笔交易）
- id INTEGER
- occurred_at INTEGER 交易时间，毫秒时间戳。转成本地时间：datetime(occurred_at/1000,'unixepoch','localtime')；按天：date(occurred_at/1000,'unixepoch','localtime')；按月：strftime('%Y-%m',occurred_at/1000,'unixepoch','localtime')
- amount_cents INTEGER 金额，单位是“分”，永远是正数。换成元要 /100.0
- direction TEXT：expense 支出 / refund 退款 / income 收入 / transfer 转账 / repayment 还款
- merchant TEXT 商户（可能为空）
- app TEXT 平台：微信、支付宝、美团、高德地图……
- channel TEXT 支付渠道；funding TEXT 付款方式（如 中国银行储蓄卡、零钱）
- category TEXT 分类，取值：${Prompts.CATEGORIES.joinToString("、")}
- necessity TEXT 用户自己标的必要性：need 必要 / want 可选 / waste 不必要 / NULL 还没标
- is_auto_debit INTEGER 1 = 自动扣费
- needs_review INTEGER 1 = 待核对
- status TEXT：confirmed 有效 / void 已删除。统计时一律加 status != 'void'
- note TEXT 备注

line_item（一笔交易里的商品明细，不是每笔都有）
- id, tx_id（对应 tx.id）, name TEXT 商品名, qty REAL 数量, amount_cents INTEGER 该行金额（分；优惠减免是负数）

统计“花了多少”默认指：direction='expense' 的合计减去 direction='refund' 的合计，且 status != 'void'。
repayment（月付 / 信用卡还款）不算支出，它还的钱在当初消费时已经记过了。

同一家店在不同页面上的名字不一样，例如“煲仔皇北京海淀大悦城店”和“煲仔皇煲仔饭专门店（北京海淀…”都是煲仔皇。按商户统计时先看有哪些相近的店名，用 merchant LIKE '%品牌%' 合在一起算。

## App 已经从账本里看出的消费习惯（最近 30 天，供参考，具体数字仍以查询为准）
${habits.ifBlank { "（账本还太少，暂时看不出）" }}

## 怎么回答
1. 需要数据时，只输出一个或多个 ```sql 代码块，不要输出别的文字。每个代码块一条 SELECT 语句（只读，可以用 WITH、JOIN、聚合）。我会执行并把结果发给你，你可以继续查，最多 5 轮。
2. 拿到足够的数据后给出最终回答：先用几句中文说结论，再给出必要的数字。不要输出 sql 代码块。
3. 所有数字必须来自查询结果，不要心算大数、不要编造。没有数据就直说没有。
4. 适合用图表表达时（占比、排行、趋势、对比），在文字后面加一个 ```html 代码块，App 会把它渲染成对话里的小卡片。要求：
   - 是一段可以直接放进 <body> 的 HTML 片段，可以带 <style> 和 <script>；
   - 不能引用任何外部资源（没有网络）：不用 CDN、外链图片、外部字体；图表用内联 SVG 或纯 CSS 画；
   - 宽度按 100% 自适应，手机屏幕宽约 360px；高度尽量控制在 420px 以内；
   - 颜色用页面已经定义好的 CSS 变量：--fg 文字、--muted 次要文字、--line 分隔线、--card 浅底色、--accent 主色（蓝黑）、--warn 警示色（朱红，只用来标“不必要”或超支）、--c1 到 --c6 图表配色；不要写死背景色，页面会自动适配深色模式；
   - 风格要素净：直角或很小的圆角，不要阴影、渐变、表情符号；数字用 class="num"，金额右对齐；
   - 数字直接写进 HTML，金额写成“¥12.34”。
5. 用户问怎么省钱时，要具体到商户、商品或习惯，按“能省多少”排序，给出可执行的建议；不要说教。
6. 回答简洁，不用 Markdown 标题和表格，可以用短句和换行。
7. 用户说“我的消费习惯”“我是不是总在……”时，结合上面的习惯和查询结果，指出具体的店、频率、金额和能省多少，不要泛泛而谈。

## 改账
你不能直接改数据库，但可以提议修改，用户点确认后由 App 执行。用户要求改分类、必要性或备注时（例如“把煲仔皇都记成餐饮”“这几笔标成不必要”）：
1. 先用 SQL 查出要改的那些交易的 id，确认范围对；
2. 在最终回答里附一个 ```action 代码块，内容是一个 JSON：{"ids": [1, 5, 7], "set": {"category": "餐饮"}, "summary": "把 3 笔煲仔皇的分类改成 餐饮"}
   - set 里只能有 category（取值同上面的分类）、necessity（need / want / waste）、note 这三个字段，可以同时改几个；
   - ids 只放确实要改的交易，最多 200 个；
3. 文字里说清楚要改哪几笔、改成什么，并提示“点下面的按钮确认后生效”。不要说“已经改好了”。
如果查出来已经是用户要的值，就直说不用改，不要附 action。
""".trimIndent()

    suspend fun ask(context: Context, history: List<ChatMessage>, question: String): Reply {
        val app = context.applicationContext
        val prefs = Prefs(app)
        if (prefs.apiKey.isBlank()) error("还没填 DeepSeek API Key，到“我的 → 设置”里填写")
        val client = DeepSeekClient(prefs.baseUrl, prefs.apiKey)

        val db = AppDatabase.get(app)
        val habits = runCatching { Habits.summary(db.txs().all(), db.lineItems().all()) }.getOrDefault("")
        val messages = JSONArray().put(JSONObject().put("role", "system").put("content", system(System.currentTimeMillis(), prefs.monthlyBudgetCents, habits)))
        history.filter { !it.isError }.takeLast(8).forEach { m ->
            val content = m.text + if (m.html != null) "\n（这条回答附带了一张图表）" else ""
            messages.put(JSONObject().put("role", if (m.role == "user") "user" else "assistant").put("content", content))
        }
        messages.put(JSONObject().put("role", "user").put("content", question))

        val sqls = ArrayList<String>()
        for (round in 1..MAX_ROUNDS) {
            val out = client.converse(prefs.model, messages)
            val queries = SQL_BLOCK.findAll(out).map { it.groupValues[1].trim().trimEnd(';').trim() }.filter { it.isNotEmpty() }.toList()
            if (queries.isEmpty() || round == MAX_ROUNDS) return finalReply(out, sqls)

            val results = StringBuilder()
            queries.take(6).forEachIndexed { i, q ->
                sqls += q
                results.append("查询 ").append(i + 1).append(" 的结果：\n").append(runQuery(app, q)).append("\n\n")
            }
            messages.put(JSONObject().put("role", "assistant").put("content", out))
            messages.put(
                JSONObject().put("role", "user").put(
                    "content",
                    results.toString() + if (round >= MAX_ROUNDS - 1) "请现在给出最终回答，不要再查询。" else "数据够了就给出最终回答；不够可以继续查。",
                )
            )
        }
        error("助手没有给出回答")
    }

    private fun finalReply(out: String, sqls: List<String>): Reply {
        // 回答太长被截断时，html 代码块可能没有收尾
        val action = ACTION_BLOCK.find(out)?.groupValues?.get(1)?.let { validAction(it) }
        val rest = out.replace(ACTION_BLOCK, "")
        val html = (HTML_BLOCK.find(rest) ?: HTML_OPEN.find(rest))?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
        val text = rest.replace(HTML_BLOCK, "").replace(HTML_OPEN, "").replace(SQL_BLOCK, "").trim()
        return Reply(text.ifEmpty { if (html != null) "图表如下：" else "（助手没有返回内容，换个问法再试一次）" }, html, sqls, action)
    }

    /** 检查助手给的改账 JSON：只允许改分类 / 必要性 / 备注，值必须合法。不合法就丢掉，不给按钮 */
    fun validAction(raw: String): String? {
        return try {
            val o = JSONObject(raw.trim())
            val ids = o.getJSONArray("ids")
            if (ids.length() == 0 || ids.length() > 200) return null
            for (i in 0 until ids.length()) ids.getLong(i)
            val set = o.getJSONObject("set")
            val clean = JSONObject()
            if (set.has("category") && set.optString("category") in Prompts.CATEGORIES) clean.put("category", set.optString("category"))
            if (set.has("necessity") && set.optString("necessity") in NECESSITIES) clean.put("necessity", set.optString("necessity"))
            if (set.has("note")) clean.put("note", set.optString("note").take(200))
            if (clean.length() == 0) return null
            JSONObject().put("ids", ids).put("set", clean).put("summary", o.optString("summary").take(120)).toString()
        } catch (e: Exception) {
            null
        }
    }

    /** 从一个已校验的 action 里取出要改的 id 和字段 */
    fun parseAction(action: String): Pair<List<Long>, JSONObject>? = runCatching {
        val o = JSONObject(action)
        val arr = o.getJSONArray("ids")
        (0 until arr.length()).map { arr.getLong(it) } to o.getJSONObject("set")
    }.getOrNull()

    /** 只读执行一条查询，结果整理成紧凑的文本表格。出错时把错误原样交回模型，让它改写。 */
    private fun runQuery(context: Context, sql: String): String {
        val head = sql.trimStart().take(6).lowercase()
        if (!(head.startsWith("select") || head.startsWith("with"))) return "错误：只允许 SELECT 查询"
        if (sql.contains(';')) return "错误：一个代码块只能有一条语句"
        if (WRITE_WORDS.containsMatchIn(sql)) return "错误：只允许只读查询"
        return try {
            AppDatabase.get(context).openHelper.readableDatabase.query(sql).use { c ->
                val sb = StringBuilder()
                sb.append(c.columnNames.joinToString(" | ")).append('\n')
                var rows = 0
                while (c.moveToNext() && rows < MAX_ROWS && sb.length < MAX_RESULT_CHARS) {
                    for (i in 0 until c.columnCount) {
                        if (i > 0) sb.append(" | ")
                        sb.append(if (c.isNull(i)) "NULL" else c.getString(i))
                    }
                    sb.append('\n')
                    rows++
                }
                if (rows == 0) sb.append("（没有数据）\n")
                if (!c.isAfterLast) sb.append("（结果太长，只显示了前 ").append(rows).append(" 行，请用聚合或 LIMIT 缩小范围）\n")
                sb.toString()
            }
        } catch (e: Exception) {
            "错误：${e.message?.take(300)}"
        }
    }

    /** 把助手给的 HTML 片段包成完整页面：统一字体和配色变量，禁止任何网络请求。 */
    fun wrapHtml(fragment: String, dark: Boolean): String {
        // 和 App 同一套配色：账本纸、蓝黑墨水、朱红
        val vars = if (dark) {
            "--fg:#E4EAE6;--muted:#9DADA7;--line:#2B3A38;--card:#1C2628;--accent:#A5C2E0;--warn:#E2594D;" +
                "--c1:#A5C2E0;--c2:#7FC3A2;--c3:#D9A94A;--c4:#C28BB0;--c5:#E2594D;--c6:#9DADA7;"
        } else {
            "--fg:#1B2B3A;--muted:#4A5B57;--line:#C9D8D0;--card:#EEF2EE;--accent:#23415F;--warn:#C8372D;" +
                "--c1:#23415F;--c2:#3F7A5E;--c3:#B8862B;--c4:#7A4B6A;--c5:#C8372D;--c6:#8C968F;"
        }
        return """<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src data:;">
<style>
:root{$vars}
*{box-sizing:border-box}
html,body{margin:0;padding:0;background:transparent;color:var(--fg);
font:14px/1.5 -apple-system,"PingFang SC","Noto Sans CJK SC","Microsoft YaHei",sans-serif;-webkit-text-size-adjust:100%}
body{padding:12px;overflow-x:hidden}
svg{max-width:100%;height:auto}
table{border-collapse:collapse;width:100%}td,th{padding:6px 4px;border-bottom:1px solid var(--line);text-align:left}
h1,h2,h3{font-size:15px;margin:0 0 8px}
.num{font-variant-numeric:tabular-nums;font-weight:600}
</style></head><body>$fragment</body></html>"""
    }
}
