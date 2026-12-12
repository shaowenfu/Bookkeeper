@file:OptIn(ExperimentalLayoutApi::class)

package com.shaowenfu.bookkeeper.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shaowenfu.bookkeeper.data.Tx
import com.shaowenfu.bookkeeper.insight.Habits
import com.shaowenfu.bookkeeper.settings.BatteryGuide
import java.util.Calendar
import java.util.Date

private class MonthRange(val start: Long, val lastStart: Long, val lastSamePoint: Long, val day: Int, val daysInMonth: Int)

private fun monthRange(): MonthRange {
    val now = System.currentTimeMillis()
    val c = Calendar.getInstance()
    val day = c.get(Calendar.DAY_OF_MONTH)
    val days = c.getActualMaximum(Calendar.DAY_OF_MONTH)
    c.set(Calendar.DAY_OF_MONTH, 1); c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
    val start = c.timeInMillis
    c.add(Calendar.MONTH, -1)
    val lastStart = c.timeInMillis
    // 上月同期：上个月 1 号到“同样过了这么久”的时刻
    return MonthRange(start, lastStart, minOf(lastStart + (now - start), start), day, days)
}

@Composable
internal fun HomeScreen(vm: MainViewModel, nav: NavState, actions: ScreenActions) {
    val c = LocalBk.current
    val txs by vm.txs.collectAsStateWithLifecycle()
    val withItems by vm.txIdsWithItems.collectAsStateWithLifecycle()
    val budget by vm.budget.collectAsStateWithLifecycle()
    val failed by vm.failedCount.collectAsStateWithLifecycle()
    val h by vm.health.collectAsStateWithLifecycle()
    val allItems by vm.allItems.collectAsStateWithLifecycle()
    val habits = remember(txs, allItems) { Habits.insights(txs, allItems) }
    val r = remember(txs) { monthRange() }

    val month = remember(txs) { txs.filter { it.occurredAt >= r.start } }
    val expenses = month.filter { it.direction == "expense" }
    val spent = net(month)
    val lastSame = net(txs.filter { it.occurredAt >= r.lastStart && it.occurredAt < r.lastSamePoint })
    val byNecessity = expenses.groupBy { it.necessity }
    val untagged = byNecessity[null].orEmpty()
    val byCat = expenses.groupBy { it.category ?: "其他" }.map { (k, v) -> k to v.sumOf { it.amountCents } }.sortedByDescending { it.second }
    val review = txs.filter { it.needsReview }
    // 金额不小、又不知道买了什么的：最值得补明细
    val noItems = expenses.filter { it.id !in withItems && it.amountCents >= 2000 && it.category != "交通" && it.category != "住房与生活缴费" }
        .sortedByDescending { it.amountCents }
    var triage by remember { mutableStateOf(false) }
    val monthNames = listOf("一", "二", "三", "四", "五", "六", "七", "八", "九", "十", "十一", "十二")

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
        // 本月支出：这一屏只有这一个大数字
        Row(Modifier.fillMaxWidth().padding(top = 28.dp), verticalAlignment = Alignment.Bottom) {
            Text("${monthNames[Calendar.getInstance().get(Calendar.MONTH)]}月支出", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = c.muted, modifier = Modifier.weight(1f))
            Text("第 ${r.day} 天，共 ${expenses.size} 笔", fontSize = 13.sp, color = c.muted)
        }
        val whole = Money.grouped(spent).substringBefore('.')
        val big = if (whole.length > 6) 60.sp else 84.sp
        Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.Bottom) {
            NumText("¥", 30.sp, Modifier.padding(end = 6.dp, bottom = 12.dp), FontWeight.Medium, c.inkBlue)
            NumText(whole, big)
            NumText("." + Money.grouped(spent).substringAfter('.'), 40.sp, Modifier.padding(bottom = 8.dp), FontWeight.Medium, c.inkBlue)
        }
        TotalRule(Modifier.padding(top = 4.dp))

        val figure = SpanStyle(fontFamily = Num, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
        if (budget > 0) {
            val left = budget - spent
            val daysLeft = r.daysInMonth - r.day + 1
            Text(
                buildAnnotatedString {
                    append("预算 ${Money.grouped(budget).substringBefore('.')}，")
                    if (left >= 0) {
                        append("还剩 "); withStyle(figure) { append(Money.grouped(left)) }; append("。\n剩下 $daysLeft 天，每天可花 ")
                        withStyle(figure.copy(color = c.green)) { append(Money.grouped(left / daysLeft)) }; append("。")
                    } else {
                        append("已经超出 "); withStyle(figure.copy(color = c.sealText)) { append(Money.grouped(-left)) }; append("。")
                    }
                },
                fontSize = 15.sp, lineHeight = 26.sp, modifier = Modifier.padding(top = 12.dp),
            )
        } else {
            LinkText("设一个每月预算，这里会告诉你每天还能花多少") { nav.tab = NavState.TAB_ME; nav.mePage = "settings" }
        }
        if (lastSame > 0) {
            val d = spent - lastSame
            Text(if (d >= 0) "比上月同期多花 ${Money.grouped(d)}" else "比上月同期少花 ${Money.grouped(-d)}", fontSize = 13.sp, color = c.muted, modifier = Modifier.padding(top = 4.dp))
        }

        // 准备工作没做完时的提醒
        if (!h.apiKeySet || !h.serviceConnected || failed > 0 || (h.batteryGuideDoneAt == 0L && BatteryGuide.isVivo)) {
            Column(Modifier.padding(top = 18.dp)) {
                Rule(strong = true)
                if (!h.apiKeySet) NoticeRow("还没填 DeepSeek API Key，截图暂时识别不了", "去填写") { nav.tab = NavState.TAB_ME; nav.mePage = "settings" }
                else if (!h.serviceConnected) NoticeRow("无障碍服务没连上，长按两个音量键可以唤醒", "查看") { nav.tab = NavState.TAB_ME; nav.mePage = "settings" }
                if (h.batteryGuideDoneAt == 0L && BatteryGuide.isVivo) NoticeRow("vivo 要允许后台高耗电，否则长按音量键会没反应", "去设置", actions.openBatterySettings)
                if (failed > 0) NoticeRow("最近 7 天有 $failed 张截图没识别出来", "查看") { nav.openEvents() }
                Rule(strong = true)
            }
        }

        // 北极星：不必要的开销
        Row(Modifier.fillMaxWidth().padding(top = 22.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("可以省下的", fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (untagged.isNotEmpty()) LinkText("过一遍 ${untagged.size} 笔") { triage = true }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(Tx.WASTE to -5f, Tx.WANT to 3f, Tx.NEED to -2f).forEach { (n, rot) ->
                val list = byNecessity[n].orEmpty()
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Stamp(n, rotation = rot)
                    NumText(Money.grouped(list.sumOf { it.amountCents }), if (list.sumOf { it.amountCents } >= 1_000_000) 22.sp else 28.sp)
                    Text("${list.size} 笔", fontSize = 12.sp, color = c.muted)
                }
            }
        }
        LinkText("问助手：哪些钱可以不花") { nav.ask("这个月哪些钱可以不花？按能省多少排序，给我具体建议") }

        // 消费习惯：不用盖章，App 自己从账本里看出来的规律
        if (habits.isNotEmpty()) {
            Text("消费习惯", fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 14.dp))
            Text("最近 30 天，同一家店的不同店名已经合在一起算。", fontSize = 12.sp, color = c.muted, modifier = Modifier.padding(top = 2.dp, bottom = 4.dp))
            habits.take(5).forEachIndexed { i, hb ->
                if (i > 0) Rule()
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(hb.title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text(hb.detail, fontSize = 13.sp, lineHeight = 19.sp, color = c.muted, modifier = Modifier.padding(top = 2.dp))
                    }
                    if (hb.saveCents > 0) {
                        Column(horizontalAlignment = Alignment.End) {
                            Text("每月可省", fontSize = 11.sp, color = c.muted)
                            NumText(Money.grouped(hb.saveCents).substringBefore('.'), 20.sp, color = c.sealText)
                        }
                    }
                }
            }
            LinkText("问助手：我的消费习惯怎么改") { nav.ask("看看我最近的消费习惯，哪些可以改？按能省多少排序，说具体的店和次数") }
        }

        // 分类占比：一条分段的线 + 图例
        if (byCat.isNotEmpty()) {
            Text("钱花在哪", fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 14.dp))
            Row(Modifier.fillMaxWidth().padding(top = 12.dp).height(14.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                byCat.forEach { (cat, sum) -> Box(Modifier.weight(sum.toFloat().coerceAtLeast(1f)).fillMaxHeight().background(categoryColor(cat))) }
            }
            Column(Modifier.padding(top = 8.dp)) {
                byCat.forEachIndexed { i, (cat, sum) ->
                    Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).background(categoryColor(cat)))
                        Text(cat, Modifier.padding(start = 10.dp).weight(1f), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        NumText(Money.grouped(sum), 18.sp, weight = FontWeight.Medium)
                    }
                    if (i < byCat.lastIndex) Rule()
                }
            }
        }

        // 待补全
        if (review.isNotEmpty() || noItems.isNotEmpty()) {
            Text("待补全", fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 22.dp))
            if (review.isNotEmpty()) NoticeRow("${review.size} 笔金额待核对", "去核对") { nav.openTx(review.first().id) }
            if (noItems.isNotEmpty()) {
                Text("这几笔还不知道买了什么，拍张小票或订单截图就能补上。", fontSize = 13.sp, color = c.muted, modifier = Modifier.padding(top = 4.dp, bottom = 4.dp))
                noItems.take(3).forEach { t ->
                    Rule()
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { nav.openTx(t.id) }, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(t.merchant ?: t.app ?: "未知商户", fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(shortFmt.format(Date(t.occurredAt)), fontSize = 12.sp, color = c.muted)
                        }
                        NumText(Money.grouped(t.amountCents), 20.sp)
                    }
                }
                Rule()
                if (noItems.size > 3) Text("还有 ${noItems.size - 3} 笔，在账本里点“没明细”查看。", fontSize = 12.sp, color = c.muted, modifier = Modifier.padding(top = 6.dp))
            }
        }

        if (txs.isEmpty()) {
            Text("还没有记录", fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 22.dp))
            Text("付完款停在支付成功页，长按两个音量键约 3 秒，几秒后就会记上。也可以点下面的“记”。\n\n刚重装过？到“我的”里的“设置与数据”，用之前导出的 JSON 恢复账本。",
                fontSize = 15.sp, lineHeight = 24.sp, modifier = Modifier.padding(top = 6.dp))
        }
        Spacer(Modifier.height(28.dp))
    }

    if (triage) TriageScreen(vm, untagged) { triage = false }
}

@Composable
private fun NoticeRow(text: String, action: String, onAction: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), fontSize = 14.sp, lineHeight = 20.sp)
        LinkText(action, Modifier.padding(start = 12.dp), onAction)
    }
}

/** 过一遍：一次只看一张小票，盖一个章，自动翻到下一张 */
@Composable
private fun TriageScreen(vm: MainViewModel, untagged: List<Tx>, onDone: () -> Unit) {
    val c = LocalBk.current
    // 打开时定格这份清单，盖完一笔翻到下一笔
    val queue = remember { untagged.sortedByDescending { it.amountCents } }
    var index by remember { mutableIntStateOf(0) }
    var stamped by remember { mutableStateOf<String?>(null) }
    val t = queue.getOrNull(index)
    if (t == null) { LaunchedEffect(Unit) { onDone() }; return }
    val items by vm.observeItems(t.id).collectAsState(initial = emptyList())

    // 章落下的那一下：从大到小砸在纸上
    val thump = remember { Animatable(1f) }
    LaunchedEffect(stamped, index) {
        if (stamped != null) {
            thump.snapTo(1.9f)
            thump.animateTo(1f, tween(200))
            delay(520)
            stamped = null
            index++
        }
    }
    fun pick(n: String) {
        if (stamped != null) return
        vm.setNecessity(t, n)
        stamped = n
    }

    Dialog(onDismissRequest = onDone, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(if (c.dark) c.paper else Color(0xFFDDE6E0)).systemBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("第 ", fontSize = 15.sp); NumText("${index + 1}", 20.sp); Text(" 笔，共 ${queue.size} 笔", fontSize = 15.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = onDone) { Text("先到这", fontSize = 15.sp, color = c.ink) }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val shown = queue.size.coerceAtMost(24)
                repeat(shown) { i -> Box(Modifier.weight(1f).height(4.dp).background(if (i * queue.size / shown <= index) c.ink else c.ruleStrong)) }
            }
            Text("这笔钱，\n有必要花吗？", fontSize = 26.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 24.dp, top = 24.dp))

            Box(Modifier.padding(horizontal = 28.dp, vertical = 20.dp).rotate(-1.2f)) {
                Column(
                    Modifier.fillMaxWidth().shadow(10.dp, SlipShape).background(c.slip, SlipShape)
                        .padding(start = 20.dp, end = 20.dp, top = SLIP_TEETH + 16.dp, bottom = SLIP_TEETH + 18.dp),
                ) {
                    Text(t.merchant ?: t.app ?: "未知商户", fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(shortFmt.format(Date(t.occurredAt)), t.channel ?: t.app, t.category).joinToString("，"), fontSize = 12.sp, color = c.muted)
                    if (items.isNotEmpty()) {
                        DashedRule(Modifier.padding(top = 12.dp, bottom = 6.dp))
                        items.take(4).forEach { li ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Bottom) {
                                Text(li.name, Modifier.weight(1f).padding(end = 8.dp), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                li.amountCents?.let { NumText(Money.grouped(it), 17.sp, weight = FontWeight.Medium) }
                            }
                        }
                        if (items.size > 4) Text("等 ${items.size} 件", fontSize = 12.sp, color = c.muted)
                    } else if (t.note != null) {
                        Text(t.note, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
                    }
                    DashedRule(Modifier.padding(top = 12.dp, bottom = 10.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                        Text("实付", Modifier.weight(1f).padding(bottom = 8.dp), fontSize = 14.sp, color = c.muted)
                        NumText(Money.grouped(t.amountCents), 56.sp)
                    }
                }
                stamped?.let { n ->
                    Stamp(n, Modifier.align(Alignment.TopEnd).padding(top = 26.dp, end = 16.dp).scale(thump.value).alpha(0.92f), size = 34.sp, rotation = -9f)
                }
            }

            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StampButton(Tx.NEED, Modifier.weight(1f)) { pick(Tx.NEED) }
                StampButton(Tx.WANT, Modifier.weight(1f)) { pick(Tx.WANT) }
                StampButton(Tx.WASTE, Modifier.weight(1f)) { pick(Tx.WASTE) }
            }
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("盖完自动翻到下一笔，同一商户以后沿用。", Modifier.weight(1f), fontSize = 12.sp, color = c.muted)
                TextButton(onClick = { if (stamped == null) index++ }) { Text("跳过", fontSize = 15.sp, color = c.ink) }
            }
        }
    }
}

/** 盖章用的大按钮，样子就是那枚章 */
@Composable
internal fun StampButton(necessity: String, modifier: Modifier = Modifier, height: Int = 84, selected: Boolean = false, onClick: () -> Unit) {
    val c = LocalBk.current
    val shape = RoundedCornerShape(10.dp)
    val line = if (necessity == Tx.NEED) c.inkBlue else c.seal
    val filled = necessity == Tx.WASTE
    Box(
        modifier.height(height.dp).clip(shape)
            .background(if (filled) c.seal else if (selected) line.copy(alpha = 0.14f) else c.paper)
            .border(if (selected) 3.dp else 2.dp, line, shape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            necessityLabel(necessity), fontFamily = FontFamily.Serif, fontWeight = FontWeight.Black,
            fontSize = if (height >= 80) 22.sp else 17.sp, letterSpacing = 2.sp,
            color = if (filled) c.slip else if (necessity == Tx.NEED) c.inkBlue else c.sealText,
        )
    }
}

/** 小票上的虚线 */
@Composable
internal fun DashedRule(modifier: Modifier = Modifier) {
    val color = LocalBk.current.ruleStrong
    Canvas(modifier.fillMaxWidth().height(1.dp)) {
        drawLine(color, Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
    }
}
