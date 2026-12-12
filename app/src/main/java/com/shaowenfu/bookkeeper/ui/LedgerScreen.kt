@file:OptIn(ExperimentalLayoutApi::class)

package com.shaowenfu.bookkeeper.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import java.util.Calendar
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shaowenfu.bookkeeper.data.LineItem
import com.shaowenfu.bookkeeper.data.RawEvent
import com.shaowenfu.bookkeeper.data.Tx
import com.shaowenfu.bookkeeper.recognize.Ledger
import com.shaowenfu.bookkeeper.recognize.Prompts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Date

// ---------------- 账本列表 ----------------

private val DAY_COL = 58.dp
private val AMOUNT_COL = 104.dp
private val weekFmt = java.text.SimpleDateFormat("EEE", java.util.Locale.CHINA)

private sealed interface LedgerLine
private class MonthLine(val label: String, val total: Long) : LedgerLine
private class TxLine(val tx: Tx, val firstOfDay: Boolean) : LedgerLine

/** 账本就是一页账：日 / 摘要 / 金额 三栏，日期栏右边是账本纸上那道红色双线 */
@Composable
internal fun LedgerScreen(vm: MainViewModel, onOpen: (Long) -> Unit) {
    val c = LocalBk.current
    val txs by vm.txs.collectAsStateWithLifecycle()
    val withItems by vm.txIdsWithItems.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("全部") }

    val expenses = txs.filter { it.direction == "expense" }
    val shown = remember(txs, withItems, query, filter) {
        txs.filter { t ->
            val q = query.trim()
            val matchQuery = q.isEmpty() || listOfNotNull(t.merchant, t.app, t.category, t.note).any { it.contains(q, ignoreCase = true) }
            val matchFilter = when (filter) {
                "全部" -> true
                "待核对" -> t.needsReview
                "没明细" -> t.direction == "expense" && t.id !in withItems
                "没盖章" -> t.direction == "expense" && t.necessity == null
                "不必要" -> t.necessity == Tx.WASTE
                "可选" -> t.necessity == Tx.WANT
                else -> (t.category ?: "其他") == filter
            }
            matchQuery && matchFilter
        }
    }
    // 按月分段，每段开头一行月份和合计；同一天只在第一笔写日期
    val lines = remember(shown) {
        val out = ArrayList<LedgerLine>()
        val cal = Calendar.getInstance()
        var lastMonth = -1
        var lastDay = -1
        shown.forEach { t ->
            cal.timeInMillis = t.occurredAt
            val m = cal.get(Calendar.YEAR) * 12 + cal.get(Calendar.MONTH)
            val d = cal.get(Calendar.DAY_OF_YEAR) + cal.get(Calendar.YEAR) * 400
            if (m != lastMonth) {
                val month = shown.filter { x -> cal.timeInMillis = x.occurredAt; cal.get(Calendar.YEAR) * 12 + cal.get(Calendar.MONTH) == m }
                out += MonthLine("${m / 12} 年 ${m % 12 + 1} 月", net(month))
                lastMonth = m
            }
            out += TxLine(t, d != lastDay)
            lastDay = d
        }
        out
    }
    val usedCats = remember(txs) { txs.mapNotNull { it.category }.distinct() }
    val counts = mapOf(
        "没盖章" to expenses.count { it.necessity == null },
        "没明细" to expenses.count { it.id !in withItems },
        "待核对" to txs.count { it.needsReview },
    )

    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Column(Modifier.padding(horizontal = 24.dp)) {
                ScreenTitle("账本", if (filter == "全部" && query.isBlank()) "共 ${txs.size} 笔" else "筛出 ${shown.size} 笔，合计 ${Money.grouped(net(shown))}")
                SearchField(query, "搜商户、分类、备注") { query = it }
            }
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf("全部", "没盖章", "没明细", "待核对", "不必要", "可选") + usedCats).forEach { f ->
                    val n = counts[f]
                    if (n == null || n > 0) Tag(if (n != null) "$f $n" else f, filter == f) { filter = f }
                }
            }
        }
        // 表头
        item {
            Row(
                Modifier.fillMaxWidth().height(30.dp).drawBehind {
                    drawLine(c.ink, Offset(0f, 0f), Offset(size.width, 0f), 1.5.dp.toPx())
                    drawLine(c.ruleStrong, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
                    ledgerColumns(c, DAY_COL.toPx(), AMOUNT_COL.toPx())
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("日", Modifier.width(DAY_COL), fontSize = 12.sp, color = c.muted, textAlign = TextAlign.Center)
                Text("摘要", Modifier.weight(1f).padding(start = 16.dp), fontSize = 12.sp, color = c.muted)
                Text("金额", Modifier.width(AMOUNT_COL).padding(end = 20.dp), fontSize = 12.sp, color = c.muted, textAlign = TextAlign.End)
            }
        }
        if (shown.isEmpty()) {
            item { Text(if (txs.isEmpty()) "还没有记录。付完款停在支付成功页，长按两个音量键试试。" else "没有符合条件的记录。", Modifier.padding(24.dp), fontSize = 15.sp, lineHeight = 24.sp) }
        }
        items(lines.size, key = { i -> when (val l = lines[i]) { is TxLine -> l.tx.id; is MonthLine -> "m-${l.label}" } }) { i ->
            when (val l = lines[i]) {
                is MonthLine -> Row(
                    Modifier.fillMaxWidth().height(34.dp).background(c.rule.copy(alpha = 0.45f)).padding(start = 16.dp, end = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(l.label, Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text("合计 ", fontSize = 12.sp, color = c.muted)
                    NumText(Money.grouped(l.total), 16.sp)
                }
                is TxLine -> LedgerRow(l.tx, l.firstOfDay, l.tx.id in withItems) { onOpen(l.tx.id) }
            }
        }
    }
}

/** 三栏之间的竖线：日期栏右侧红色双线，金额栏左侧一道格线 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.ledgerColumns(c: BkColors, dayCol: Float, amountCol: Float) {
    val w = 1.dp.toPx()
    drawLine(c.seal, Offset(dayCol, 0f), Offset(dayCol, size.height), w)
    drawLine(c.seal, Offset(dayCol + 3.dp.toPx(), 0f), Offset(dayCol + 3.dp.toPx(), size.height), w)
    drawLine(c.ruleStrong, Offset(size.width - amountCol, 0f), Offset(size.width - amountCol, size.height), w)
}

@Composable
private fun LedgerRow(t: Tx, firstOfDay: Boolean, hasItems: Boolean, onClick: () -> Unit) {
    val c = LocalBk.current
    val cal = remember(t.occurredAt) { Calendar.getInstance().apply { timeInMillis = t.occurredAt } }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 62.dp).clickable(onClick = onClick).drawBehind {
            drawLine(c.rule, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
            ledgerColumns(c, DAY_COL.toPx(), AMOUNT_COL.toPx())
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(DAY_COL), horizontalAlignment = Alignment.CenterHorizontally) {
            if (firstOfDay) {
                NumText(cal.get(Calendar.DAY_OF_MONTH).toString(), 24.sp)
                Text(weekFmt.format(Date(t.occurredAt)), fontSize = 11.sp, color = c.muted)
            }
        }
        Column(Modifier.weight(1f).padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp)) {
            Text(t.merchant ?: t.app ?: "未知商户", fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(
                    timeFmt.format(Date(t.occurredAt)), t.note ?: t.category,
                    if (t.direction != "expense") Money.directionLabel(t.direction) else null,
                    if (t.isAutoDebit) "自动扣费" else null, if (hasItems) "有明细" else null,
                    if (t.needsReview) "待核对" else null,
                ).joinToString("  "),
                fontSize = 12.sp, color = if (t.needsReview) c.sealText else c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        val n = t.necessity
        if (n != null && n != Tx.NEED) Stamp(n, Modifier.padding(end = 8.dp), size = 12.sp, rotation = if (n == Tx.WASTE) -6f else 4f)
        Box(Modifier.width(AMOUNT_COL).padding(end = 20.dp), contentAlignment = Alignment.CenterEnd) {
            NumText(
                (if (t.direction == "refund" || t.direction == "income") "+" else "") + Money.grouped(t.amountCents), 20.sp,
                color = if (t.direction == "refund" || t.direction == "income") c.green else Color.Unspecified,
            )
        }
    }
}

/** 搜索框：一条细线框，不是药丸 */
@Composable
internal fun SearchField(value: String, hint: String, onChange: (String) -> Unit) {
    val c = LocalBk.current
    val shape = RoundedCornerShape(6.dp)
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp).height(46.dp).clip(shape).background(c.slip).border(1.dp, c.ruleStrong, shape).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BkIconView(BkIcon.Search, c.muted, 18.dp)
        Box(Modifier.weight(1f).padding(start = 8.dp)) {
            if (value.isEmpty()) Text(hint, fontSize = 15.sp, color = c.muted)
            BasicTextField(value, onChange, singleLine = true, textStyle = TextStyle(fontSize = 15.sp, color = c.ink), cursorBrush = SolidColor(c.ink), modifier = Modifier.fillMaxWidth())
        }
    }
}

// ---------------- 交易详情：一张小票 ----------------

@Composable
internal fun TxDetail(vm: MainViewModel, id: Long, actions: ScreenActions, onBack: () -> Unit) {
    val c = LocalBk.current
    val tx by vm.observeTx(id).collectAsState(initial = null)
    val items by vm.observeItems(id).collectAsState(initial = emptyList())
    val sources by produceState(emptyList<RawEvent>(), id, items.size) { value = vm.eventsForTx(id) }
    val t = tx ?: run {
        Column(Modifier.padding(16.dp)) { BackRow("账本", onBack); Text("这笔不存在") }
        return
    }

    var amount by remember(t.id, t.updatedAt) { mutableStateOf(Money.yuan(t.amountCents)) }
    var merchant by remember(t.id, t.updatedAt) { mutableStateOf(t.merchant ?: "") }
    var category by remember(t.id, t.updatedAt) { mutableStateOf(t.category) }
    var direction by remember(t.id, t.updatedAt) { mutableStateOf(t.direction) }
    var note by remember(t.id, t.updatedAt) { mutableStateOf(t.note ?: "") }
    /** 正在编辑的商品；id = 0 表示新增 */
    var editing by remember { mutableStateOf<LineItem?>(null) }
    var feedback by remember { mutableStateOf(false) }
    var editOpen by remember(t.id) { mutableStateOf(t.needsReview) }

    Column(Modifier.fillMaxSize().background(if (c.dark) c.paper else Color(0xFFDDE6E0)).verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { BackRow("账本", onBack) }
            TextButton(onClick = { editOpen = !editOpen }) { Text(if (editOpen) "收起修改" else "修改", fontSize = 15.sp, color = c.ink) }
        }
        if (t.status == Tx.STATUS_VOID) Text("这笔已删除，不计入统计。", color = c.sealText, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 28.dp))
        if (t.needsReview) Text("待核对：金额没能在屏幕文字里找到，或识别把握不大。核对后点保存。", color = c.sealText, fontSize = 13.sp, lineHeight = 20.sp, modifier = Modifier.padding(horizontal = 28.dp))

        // 小票
        Box(Modifier.padding(horizontal = 28.dp, vertical = 10.dp)) {
            Column(
                Modifier.fillMaxWidth().shadow(8.dp, SlipShape).background(c.slip, SlipShape)
                    .padding(start = 20.dp, end = 20.dp, top = SLIP_TEETH + 14.dp, bottom = SLIP_TEETH + 16.dp),
            ) {
                Text(t.merchant ?: t.app ?: "未知商户", fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = if (t.necessity != null) 96.dp else 0.dp))
                Text(
                    listOfNotNull(
                        shortFmt.format(Date(t.occurredAt)) + if (t.timeEstimated) "（截图时间）" else "",
                        listOfNotNull(t.channel ?: t.app, t.funding, t.category, if (t.isAutoDebit) "自动扣费" else null).joinToString("，").ifEmpty { null },
                        t.note,
                    ).joinToString("\n"),
                    fontSize = 12.sp, lineHeight = 18.sp, color = c.muted, modifier = Modifier.padding(top = 2.dp),
                )
                DashedRule(Modifier.padding(top = 12.dp))
                if (items.isEmpty()) {
                    Text("还不知道这笔买了什么。", fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(vertical = 14.dp))
                }
                items.forEach { li ->
                    val negative = (li.amountCents ?: 0L) < 0L
                    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { editing = li }, verticalAlignment = Alignment.CenterVertically) {
                        Text(li.name + (li.qty?.let { q -> if (q != 1.0) " ×${fmtQty(q)}" else "" } ?: ""), Modifier.weight(1f).padding(end = 10.dp),
                            fontSize = 14.sp, color = if (negative) c.green else c.ink)
                        NumText(li.amountCents?.let { Money.grouped(it) } ?: "—", 17.sp, weight = FontWeight.Medium, color = if (negative) c.green else Color.Unspecified)
                    }
                }
                DashedRule(Modifier.padding(bottom = 10.dp))
                val sum = items.sumOf { it.amountCents ?: 0L }
                val diff = sum - t.amountCents
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    Text(
                        when {
                            items.isEmpty() -> "实付"
                            diff == 0L -> "实付，和明细一致"
                            diff > 0 -> "实付，明细多出 ${Money.grouped(diff)}"
                            else -> "实付，明细少 ${Money.grouped(-diff)}"
                        },
                        Modifier.weight(1f).padding(bottom = 6.dp), fontSize = 13.sp, color = if (items.isNotEmpty() && diff == 0L) c.green else c.muted,
                    )
                    NumText((if (t.direction == "refund" || t.direction == "income") "+" else "") + Money.grouped(t.amountCents), 44.sp)
                }
                TotalRule(Modifier.padding(top = 6.dp).fillMaxWidth(0.5f).align(Alignment.End))
            }
            t.necessity?.let { n ->
                Stamp(n, Modifier.align(Alignment.TopEnd).padding(top = 24.dp, end = 14.dp).alpha(0.9f), size = 28.sp, rotation = 9f)
            }
        }

        Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // 盖章：点一下立即生效
            if (t.direction == "expense") {
                Column {
                    Text("这笔钱有必要花吗？", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf(Tx.NEED, Tx.WANT, Tx.WASTE).forEach { n ->
                            StampButton(n, Modifier.weight(1f), height = 48, selected = t.necessity == n) { vm.setNecessity(t, if (t.necessity == n) null else n) }
                        }
                    }
                    Text(if (t.merchant != null && t.necessity != null) "以后 ${t.merchant} 的消费默认盖“${necessityLabel(t.necessity)}”。" else "同一商户以后默认沿用。",
                        fontSize = 12.sp, color = c.muted, modifier = Modifier.padding(top = 8.dp))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                InkButton(onClick = { actions.takeReceipt(t.id) }, Modifier.weight(1f)) { Text(if (items.isEmpty()) "拍小票" else "重拍小票") }
                InkButton(onClick = { actions.takeProduct(t.id) }, Modifier.weight(1f)) { Text("拍商品") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LineButton(onClick = { actions.pickImages(t.id) }, Modifier.weight(1f)) { Text("选订单截图") }
                LineButton(onClick = { editing = LineItem(txId = t.id, name = "") }, Modifier.weight(1f)) { Text("加一行商品") }
            }
            Text(if (items.isNotEmpty()) "点小票上的任意一行可以改。重拍小票会替换现有明细，拍商品是往后加。" else "没有小票就拍一下买到的东西，认出来补在这里。",
                fontSize = 12.sp, color = c.muted)

            if (editOpen) {
                Rule(strong = true)
                Text("修改", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(amount, { amount = it }, label = { Text("金额（元）") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(merchant, { merchant = it }, label = { Text("商户") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("类型", fontSize = 13.sp, color = c.muted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("expense", "refund", "income", "transfer", "repayment").forEach { d -> Tag(Money.directionLabel(d), direction == d) { direction = d } }
                }
                Text("分类", fontSize = 13.sp, color = c.muted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Prompts.CATEGORIES.forEach { cat -> Tag(cat, category == cat) { category = if (category == cat) null else cat } }
                }
                OutlinedTextField(note, { note = it }, label = { Text("备注") }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    InkButton(onClick = {
                        val cents = Ledger.parseCents(amount)
                        if (cents != null && cents > 0) {
                            vm.saveTx(t.copy(amountCents = cents, merchant = Ledger.normMerchant(merchant), category = category,
                                direction = direction, note = note.ifBlank { null }))
                        }
                    }) { Text("保存修改") }
                    if (t.status != Tx.STATUS_VOID) LineButton(onClick = { vm.voidTx(t.id); onBack() }) { Text("删除这笔") }
                }
                Text("改过分类后，同一商户以后自动用这个分类。", fontSize = 12.sp, color = c.muted)
            }

            LinkText("识别得不对，告诉开发者") { feedback = true }

            if (sources.isNotEmpty()) {
                Rule(strong = true)
                Text("来源截图 ${sources.size} 张", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                sources.forEach { e ->
                    Text("${fullFmt.format(Date(e.createdAt))}  ${sourceLabel(e.source)}", fontSize = 12.sp, color = c.muted)
                    e.imagePath?.let { Screenshot(it) }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    editing?.let { li ->
        ItemDialog(li, onDismiss = { editing = null }, onSave = { vm.saveItem(it); editing = null }, onDelete = { vm.deleteItem(li); editing = null })
    }
    if (feedback) {
        FeedbackDialog("这笔哪里不对？", onDismiss = { feedback = false }) { text ->
            vm.addFeedback("bug", text, t.id); feedback = false
        }
    }
}

private fun fmtQty(q: Double): String = if (q % 1.0 == 0.0) q.toLong().toString() else q.toString()

/** 商品详情弹窗：新增 / 修改 / 删除一行商品 */
@Composable
private fun ItemDialog(item: LineItem, onDismiss: () -> Unit, onSave: (LineItem) -> Unit, onDelete: () -> Unit) {
    var name by remember { mutableStateOf(item.name) }
    var qty by remember { mutableStateOf(item.qty?.let { fmtQty(it) } ?: "1") }
    var amount by remember { mutableStateOf(item.amountCents?.let { (if (it < 0) "-" else "") + Money.yuan(kotlin.math.abs(it)) } ?: "") }
    val isNew = item.id == 0L
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "添加商品" else "商品详情") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("商品名") }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(qty, { qty = it }, label = { Text("数量") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    OutlinedTextField(amount, { amount = it }, label = { Text("小计（元）") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text), modifier = Modifier.weight(1.4f))
                }
                Text("小计是这一行的总价，不是单价。优惠、减免填负数，例如 -3.00。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                onSave(item.copy(name = name.trim(), qty = qty.trim().toDoubleOrNull(), amountCents = Ledger.parseSignedCents(amount)))
            }) { Text("保存") }
        },
        dismissButton = {
            Row {
                if (!isNew) TextButton(onClick = onDelete) { Text("删除", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}

@Composable
internal fun FeedbackDialog(title: String, onDismiss: () -> Unit, onSubmit: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(text, { text = it }, placeholder = { Text("比如：商户名识别错了，应该是……") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                Text("会和这笔交易的识别记录一起导出到 JSON。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onSubmit(text) }) { Text("提交") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun Screenshot(path: String) {
    val bmp by produceState<android.graphics.Bitmap?>(null, path) {
        value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = 2 }) }
    }
    bmp?.let { Image(it.asImageBitmap(), contentDescription = "截图", contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth()) }
}
