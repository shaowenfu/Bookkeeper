@file:OptIn(ExperimentalLayoutApi::class)

package com.shaowenfu.bookkeeper.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
    val txs by vm.txs.collectAsStateWithLifecycle()
    val withItems by vm.txIdsWithItems.collectAsStateWithLifecycle()
    val budget by vm.budget.collectAsStateWithLifecycle()
    val failed by vm.failedCount.collectAsStateWithLifecycle()
    val h by vm.health.collectAsStateWithLifecycle()
    val r = remember(txs) { monthRange() }

    val month = remember(txs) { txs.filter { it.occurredAt >= r.start } }
    val expenses = month.filter { it.direction == "expense" }
    val spent = net(month)
    val lastSame = net(txs.filter { it.occurredAt >= r.lastStart && it.occurredAt < r.lastSamePoint })
    val waste = expenses.filter { it.necessity == Tx.WASTE }.sumOf { it.amountCents }
    val want = expenses.filter { it.necessity == Tx.WANT }.sumOf { it.amountCents }
    val untagged = expenses.filter { it.necessity == null }
    val byCat = expenses.groupBy { it.category ?: "其他" }.map { (k, v) -> k to v.sumOf { it.amountCents } }.sortedByDescending { it.second }
    val review = txs.filter { it.needsReview }
    // 金额不小、又不知道买了什么的：最值得补明细
    val noItems = expenses.filter { it.id !in withItems && it.amountCents >= 2000 && it.category != "交通" && it.category != "住房与生活缴费" }
        .sortedByDescending { it.amountCents }
    var triage by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenTitle("概览", "${Calendar.getInstance().get(Calendar.MONTH) + 1} 月 · 第 ${r.day} 天")

        // 本月支出 + 预算
        BkCard {
            Text("本月支出", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("¥${Money.yuan(spent)}", fontSize = 36.sp, fontWeight = FontWeight.SemiBold)
            val daily = if (r.day > 0) spent / r.day else 0L
            Text(
                listOfNotNull(
                    "${expenses.size} 笔", "日均 ¥${Money.yuan(daily)}",
                    if (lastSame > 0) {
                        val d = spent - lastSame
                        if (d >= 0) "比上月同期多 ¥${Money.yuan(d)}" else "比上月同期少 ¥${Money.yuan(-d)}"
                    } else null,
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (budget > 0) {
                val f = spent.toFloat() / budget
                val pace = r.day.toFloat() / r.daysInMonth
                val over = f > pace + 0.05f
                Spacer(Modifier.height(12.dp))
                Bar(f, if (f >= 1f) MaterialTheme.colorScheme.error else if (over) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary, Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                val left = budget - spent
                val daysLeft = r.daysInMonth - r.day + 1
                val budgetLine = if (left >= 0) {
                    "预算 ¥${Money.yuan(budget)}，还剩 ¥${Money.yuan(left)}，剩下 $daysLeft 天平均每天可花 ¥${Money.yuan(left / daysLeft)}" +
                        (if (over) "。花得比时间进度快" else "")
                } else {
                    "预算 ¥${Money.yuan(budget)}，已超出 ¥${Money.yuan(-left)}"
                }
                Text(
                    budgetLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (left < 0 || over) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                TextButton(onClick = { nav.tab = NavState.TAB_ME; nav.mePage = "settings" }, contentPadding = PaddingValues(0.dp)) { Text("设一个每月预算") }
            }
        }

        // 准备工作没做完时的提醒
        if (!h.apiKeySet || !h.serviceConnected || failed > 0 || (h.batteryGuideDoneAt == 0L && BatteryGuide.isVivo)) {
            BkCard {
                Text("需要处理", fontWeight = FontWeight.SemiBold)
                if (!h.apiKeySet) NoticeRow("还没填 DeepSeek API Key，截图暂时无法识别", "去填写") { nav.tab = NavState.TAB_ME; nav.mePage = "settings" }
                else if (!h.serviceConnected) NoticeRow("无障碍服务没连上，长按两个音量键可以唤醒", "查看") { nav.tab = NavState.TAB_ME; nav.mePage = "settings" }
                if (h.batteryGuideDoneAt == 0L && BatteryGuide.isVivo) NoticeRow("vivo 需要允许后台高耗电，否则长按音量键会没反应", "去设置", actions.openBatterySettings)
                if (failed > 0) NoticeRow("最近 7 天有 $failed 张截图识别失败（网络或 DeepSeek 余额）", "查看") { nav.openEvents() }
            }
        }

        // 北极星：不必要的开销
        BkCard {
            Text("可以省下的", fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth()) {
                Stat("不必要", "¥${Money.yuan(waste)}", MaterialTheme.colorScheme.tertiary, Modifier.weight(1f))
                Stat("可选", "¥${Money.yuan(want)}", MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                Stat("未标记", "${untagged.size} 笔", MaterialTheme.colorScheme.onSurfaceVariant, Modifier.weight(1f))
            }
            if (spent > 0 && waste + want > 0) {
                Spacer(Modifier.height(10.dp))
                Bar((waste + want).toFloat() / spent, MaterialTheme.colorScheme.tertiary, Modifier.fillMaxWidth())
                Text("本月有 ${(waste + want) * 100 / spent}% 的支出不是必须花的", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (untagged.isNotEmpty()) Button(onClick = { triage = true }) { Text("过一遍 ${untagged.size} 笔") }
                OutlinedButton(onClick = { nav.ask("这个月哪些开销可以省？按能省多少排序，给我具体建议") }) { Text("问助手怎么省") }
            }
            if (untagged.isNotEmpty()) {
                Text("每笔点一下“必要 / 可选 / 不必要”，同一商户以后自动沿用。", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
        }

        // 分类占比
        if (byCat.isNotEmpty()) {
            BkCard {
                Text("钱花在哪", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                val max = byCat.first().second.coerceAtLeast(1L)
                val total = byCat.sumOf { it.second }.coerceAtLeast(1L)
                byCat.forEach { (cat, sum) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(categoryColor(cat)))
                        Text(cat, Modifier.padding(start = 8.dp).width(108.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        Bar(sum.toFloat() / max, categoryColor(cat), Modifier.weight(1f))
                        Text("¥${Money.yuan(sum)}", Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text("${sum * 100 / total}%", Modifier.width(40.dp).padding(start = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        // 待补全
        if (review.isNotEmpty() || noItems.isNotEmpty()) {
            BkCard {
                Text("待补全", fontWeight = FontWeight.SemiBold)
                if (review.isNotEmpty()) NoticeRow("${review.size} 笔金额待核对", "去核对") { nav.openTx(review.first().id) }
                if (noItems.isNotEmpty()) {
                    Text("这些还不知道买了什么，拍张小票或订单截图就能补上：", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                    noItems.take(3).forEach { t ->
                        Row(Modifier.fillMaxWidth().clickable { nav.openTx(t.id) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(t.merchant ?: t.app ?: "未知商户", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(shortFmt.format(Date(t.occurredAt)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text("¥${Money.yuan(t.amountCents)}", fontWeight = FontWeight.Medium)
                            Text("  ›", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (noItems.size > 3) Text("还有 ${noItems.size - 3} 笔，在账本里筛选“没明细”查看", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        if (txs.isEmpty()) {
            BkCard {
                Text("还没有记录", fontWeight = FontWeight.SemiBold)
                Text("付完款停在支付成功页，长按两个音量键约 3 秒，几秒后就会记上。也可以点右下角“记一笔”。\n\n刚重装过？到“我的 → 设置与数据”里用之前导出的 JSON 恢复账本。",
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
            }
        }
        Spacer(Modifier.height(88.dp))
    }

    if (triage) TriageDialog(vm, untagged) { triage = false }
}

@Composable
private fun Stat(label: String, value: String, color: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = color)
    }
}

@Composable
private fun NoticeRow(text: String, action: String, onAction: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = onAction) { Text(action) }
    }
}

/** 逐笔过一遍：这笔钱有必要花吗？ */
@Composable
private fun TriageDialog(vm: MainViewModel, untagged: List<Tx>, onDone: () -> Unit) {
    // 打开时定格这份清单，标完一笔翻到下一笔
    val queue = remember { untagged.sortedByDescending { it.amountCents } }
    var index by remember { mutableIntStateOf(0) }
    val t = queue.getOrNull(index)
    if (t == null) { LaunchedEffect(Unit) { onDone() }; return }
    val items by vm.observeItems(t.id).collectAsState(initial = emptyList())

    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("这笔钱有必要花吗？  ${index + 1}/${queue.size}", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("¥${Money.yuan(t.amountCents)}", fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
                Text(t.merchant ?: t.app ?: "未知商户", fontWeight = FontWeight.Medium)
                Text(listOfNotNull(shortFmt.format(Date(t.occurredAt)), t.category, t.note).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (items.isNotEmpty()) {
                    Text(items.take(6).joinToString("、") { it.name } + if (items.size > 6) " 等 ${items.size} 件" else "",
                        style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.setNecessity(t, Tx.NEED); index++ }) { Text("必要") }
                    FilledTonalButton(onClick = { vm.setNecessity(t, Tx.WANT); index++ }) { Text("可选") }
                    OutlinedButton(onClick = { vm.setNecessity(t, Tx.WASTE); index++ }) { Text("不必要") }
                }
            }
        },
        confirmButton = { TextButton(onClick = { index++ }) { Text("跳过") } },
        dismissButton = { TextButton(onClick = onDone) { Text("先到这") } },
    )
}
