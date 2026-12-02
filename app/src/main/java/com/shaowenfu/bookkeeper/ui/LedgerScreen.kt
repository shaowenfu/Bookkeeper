@file:OptIn(ExperimentalLayoutApi::class)

package com.shaowenfu.bookkeeper.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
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

@Composable
internal fun LedgerScreen(vm: MainViewModel, onOpen: (Long) -> Unit) {
    val txs by vm.txs.collectAsStateWithLifecycle()
    val withItems by vm.txIdsWithItems.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("全部") }

    val shown = remember(txs, withItems, query, filter) {
        txs.filter { t ->
            val q = query.trim()
            val matchQuery = q.isEmpty() || listOfNotNull(t.merchant, t.app, t.category, t.note).any { it.contains(q, ignoreCase = true) }
            val matchFilter = when (filter) {
                "全部" -> true
                "待核对" -> t.needsReview
                "没明细" -> t.direction == "expense" && t.id !in withItems
                "未标记" -> t.direction == "expense" && t.necessity == null
                "不必要" -> t.necessity == Tx.WASTE
                else -> (t.category ?: "其他") == filter
            }
            matchQuery && matchFilter
        }
    }
    val byDay = remember(shown) { shown.groupBy { dayFmt.format(Date(it.occurredAt)) } }
    val usedCats = remember(txs) { txs.mapNotNull { it.category }.distinct() }

    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { ScreenTitle("账本", if (filter == "全部" && query.isBlank()) "共 ${txs.size} 笔" else "筛出 ${shown.size} 笔，合计 ¥${Money.yuan(net(shown))}") }
        item {
            OutlinedTextField(query, { query = it }, placeholder = { Text("搜索商户、分类、备注") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (listOf("全部", "待核对", "没明细", "未标记", "不必要") + usedCats).forEach { f ->
                    FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f) })
                }
            }
        }
        if (shown.isEmpty()) {
            item { Text(if (txs.isEmpty()) "还没有记录。付完款停在支付成功页，长按两个音量键试试。" else "没有符合条件的记录。", Modifier.padding(8.dp)) }
        }
        byDay.forEach { (day, list) ->
            item(key = "h-$day") {
                Row(Modifier.fillMaxWidth().padding(top = 10.dp, start = 4.dp, end = 4.dp)) {
                    Text(day, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                    Text("支出 ¥${Money.yuan(net(list))}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(list, key = { it.id }) { t -> TxRow(t, t.id in withItems) { onOpen(t.id) } }
        }
    }
}

// ---------------- 交易详情 ----------------

@Composable
internal fun TxDetail(vm: MainViewModel, id: Long, actions: ScreenActions, onBack: () -> Unit) {
    val tx by vm.observeTx(id).collectAsState(initial = null)
    val items by vm.observeItems(id).collectAsState(initial = emptyList())
    val sources by produceState(emptyList<RawEvent>(), id, items.size) { value = vm.eventsForTx(id) }
    val t = tx ?: run {
        Column(Modifier.padding(16.dp)) { BackRow("返回账本", onBack); Text("这笔不存在") }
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

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BackRow("返回账本", onBack)
        if (t.status == Tx.STATUS_VOID) Text("这笔已删除（撤销），不计入统计", color = MaterialTheme.colorScheme.error)
        if (t.needsReview) Text("待核对：金额没能在屏幕文字里找到，或识别把握不大。核对后点保存即可。", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)

        BkCard {
            Text(Money.signed(t.amountCents, t.direction), fontSize = 34.sp, fontWeight = FontWeight.SemiBold)
            Text(t.merchant ?: t.app ?: "未知商户", fontWeight = FontWeight.Medium, style = MaterialTheme.typography.titleMedium)
            Text(
                listOfNotNull(
                    fullFmt.format(Date(t.occurredAt)) + if (t.timeEstimated) "（屏幕上没有交易时间，用的是截图时间）" else "",
                    listOfNotNull(t.app?.let { "平台 $it" }, t.channel?.let { "渠道 $it" }, t.funding?.let { "付款方式 $it" }).joinToString(" · ").ifEmpty { null },
                    if (t.isAutoDebit) "自动扣费" else null,
                ).joinToString("\n"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
            )
        }

        // 必要性：点一下立即生效
        if (t.direction == "expense") {
            BkCard {
                Text("这笔钱有必要花吗？", fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(Tx.NEED, Tx.WANT, Tx.WASTE).forEach { n ->
                        FilterChip(selected = t.necessity == n, onClick = { vm.setNecessity(t, if (t.necessity == n) null else n) }, label = { Text(necessityLabel(n)) })
                    }
                }
                Text("同一商户以后默认沿用这个标记。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // 商品明细
        BkCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("商品明细", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(onClick = { editing = LineItem(txId = t.id, name = "") }) { Text("+ 添加") }
            }
            if (items.isEmpty()) {
                Text("还不知道这笔买了什么。拍小票、选订单截图，或者手动添加。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items.forEach { li ->
                Row(Modifier.fillMaxWidth().clickable { editing = li }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(li.name + (li.qty?.let { q -> if (q != 1.0) "  ×${fmtQty(q)}" else "" } ?: ""), Modifier.weight(1f))
                    Text(li.amountCents?.let { if (it < 0) "-¥${Money.yuan(-it)}" else "¥${Money.yuan(it)}" } ?: "—",
                        color = if ((li.amountCents ?: 0L) < 0L) Green else MaterialTheme.colorScheme.onSurface)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            if (items.isNotEmpty()) {
                val sum = items.sumOf { it.amountCents ?: 0L }
                val diff = sum - t.amountCents
                Text(
                    "明细合计 ¥${Money.yuan(sum)}" + when {
                        diff == 0L -> "，和实付一致"
                        diff > 0 -> "，比实付多 ¥${Money.yuan(diff)}（可能有没列出的优惠）"
                        else -> "，比实付少 ¥${Money.yuan(-diff)}（可能有没列出的商品或运费）"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (diff == 0L) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { actions.takeReceipt(t.id) }) { Text("拍小票") }
                OutlinedButton(onClick = { actions.pickImages(t.id) }) { Text("选订单截图") }
            }
            if (items.isNotEmpty()) Text("重新拍小票会替换现有明细。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        // 修改
        BkCard {
            Text("修改", fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(amount, { amount = it }, label = { Text("金额（元）") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(merchant, { merchant = it }, label = { Text("商户") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("类型", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("expense", "refund", "income", "transfer", "repayment").forEach { d ->
                        FilterChip(selected = direction == d, onClick = { direction = d }, label = { Text(Money.directionLabel(d)) })
                    }
                }
                Text("分类", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Prompts.CATEGORIES.forEach { c ->
                        FilterChip(selected = category == c, onClick = { category = if (category == c) null else c }, label = { Text(c) })
                    }
                }
                OutlinedTextField(note, { note = it }, label = { Text("备注") }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        val cents = Ledger.parseCents(amount)
                        if (cents != null && cents > 0) {
                            vm.saveTx(t.copy(amountCents = cents, merchant = Ledger.normMerchant(merchant), category = category,
                                direction = direction, note = note.ifBlank { null }))
                        }
                    }) { Text("保存") }
                    if (t.status != Tx.STATUS_VOID) OutlinedButton(onClick = { vm.voidTx(t.id); onBack() }) { Text("删除这笔") }
                }
                Text("改过分类后，同一商户以后自动用这个分类。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        TextButton(onClick = { feedback = true }) { Text("这笔识别得不对？告诉我哪里有问题") }

        if (sources.isNotEmpty()) {
            Text("来源截图（${sources.size}）", fontWeight = FontWeight.SemiBold)
            sources.forEach { e ->
                Text("${fullFmt.format(Date(e.createdAt))} · ${sourceLabel(e.source)}", style = MaterialTheme.typography.bodySmall)
                e.imagePath?.let { Screenshot(it) }
            }
        }
        Spacer(Modifier.height(24.dp))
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
