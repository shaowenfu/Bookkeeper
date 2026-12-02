@file:OptIn(ExperimentalLayoutApi::class)

package com.shaowenfu.bookkeeper.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shaowenfu.bookkeeper.BuildConfig
import com.shaowenfu.bookkeeper.data.RawEvent
import com.shaowenfu.bookkeeper.recognize.Ledger
import com.shaowenfu.bookkeeper.recognize.Prompts
import com.shaowenfu.bookkeeper.settings.BatteryGuide
import org.json.JSONObject
import java.util.Date

@Composable
internal fun MeScreen(vm: MainViewModel, nav: NavState, actions: ScreenActions) {
    when (nav.mePage) {
        "feedback" -> FeedbackPage(vm) { nav.mePage = "" }
        "events" -> if (nav.eventId > 0) EventDetail(vm, nav.eventId) { nav.eventId = 0 } else EventsPage(vm, { nav.eventId = it }) { nav.mePage = "" }
        "settings" -> SettingsPage(vm, actions) { nav.mePage = "" }
        else -> MeHome(vm, nav, actions)
    }
}

@Composable
private fun MeHome(vm: MainViewModel, nav: NavState, actions: ScreenActions) {
    val feedback by vm.feedback.collectAsStateWithLifecycle()
    val failed by vm.failedCount.collectAsStateWithLifecycle()
    val h by vm.health.collectAsStateWithLifecycle()
    val lastExport by vm.lastExport.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenTitle("我的")
        BkCard(onClick = { nav.mePage = "feedback" }) {
            MenuRow("反馈", if (feedback.isEmpty()) "用着哪里不顺手，随手记下来" else "已记 ${feedback.size} 条，会随 JSON 一起导出")
        }
        BkCard(onClick = { nav.mePage = "events"; nav.eventId = 0 }) {
            MenuRow("识别记录", if (failed > 0) "最近 7 天有 $failed 张识别失败" else "每一次截图、小票的识别过程")
        }
        BkCard(onClick = { nav.mePage = "settings" }) {
            MenuRow("设置与数据", listOfNotNull(
                if (!h.apiKeySet) "还没填 API Key" else null,
                if (!h.serviceConnected) "无障碍服务没连上" else null,
            ).joinToString("，").ifEmpty { "预算、API Key、触发方式、备份恢复" })
        }
        BkCard {
            Text("导出测试数据", fontWeight = FontWeight.SemiBold)
            Text("JSON 里有账本、商品明细、识别记录、你写的反馈和助手对话，发给开发者用来改进下一版；它同时也是备份文件。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                InkButton(onClick = { vm.export(json = true) }) { Text("导出 JSON") }
                LineButton(onClick = { vm.export(json = false) }) { Text("导出 CSV 表格") }
            }
            lastExport?.let { (uri, mime) -> TextButton(onClick = { actions.share(uri, mime) }) { Text("分享刚导出的文件") } }
        }
        Text("截图记账 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）· 数据只存在这台手机上",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp))
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun MenuRow(title: String, detail: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("›", fontSize = 22.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---------------- 反馈 ----------------

private val KINDS = listOf("bug" to "问题", "idea" to "想法", "other" to "其他")

@Composable
private fun FeedbackPage(vm: MainViewModel, onBack: () -> Unit) {
    val list by vm.feedback.collectAsStateWithLifecycle()
    var kind by remember { mutableStateOf("bug") }
    var text by remember { mutableStateOf("") }

    LazyColumn(contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { BackRow("我的", onBack) }
        item { ScreenTitle("反馈", "记下来的内容会随“导出 JSON”一起导出") }
        item {
            BkCard {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    KINDS.forEach { (k, label) -> Tag(label, kind == k) { kind = k } }
                }
                OutlinedTextField(text, { text = it }, placeholder = { Text("哪里不顺手、哪里识别错了、想要什么功能……") }, minLines = 4, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
                InkButton(enabled = text.isNotBlank(), onClick = { vm.addFeedback(kind, text); text = "" }, modifier = Modifier.padding(top = 8.dp)) { Text("记下来") }
            }
        }
        if (list.isEmpty()) item { Text("还没有反馈。", Modifier.padding(8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(list, key = { it.id }) { f ->
            BkCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        listOfNotNull(KINDS.firstOrNull { it.first == f.kind }?.second ?: f.kind, shortFmt.format(Date(f.createdAt)),
                            f.txId?.let { "针对交易 #$it" }, f.appVersion?.let { "v$it" }).joinToString(" · "),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
                    )
                    Text("删除", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable { vm.deleteFeedback(f) }.padding(4.dp))
                }
                Text(f.text, Modifier.padding(top = 4.dp))
            }
        }
    }
}

// ---------------- 识别记录 ----------------

@Composable
private fun EventsPage(vm: MainViewModel, onOpen: (Long) -> Unit, onBack: () -> Unit) {
    val events by vm.events.collectAsStateWithLifecycle()
    LazyColumn(contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { BackRow("我的", onBack) }
        item { ScreenTitle("识别记录") }
        if (events.isEmpty()) item { Text("还没有识别记录。", Modifier.padding(8.dp)) }
        items(events, key = { it.id }) { e ->
            BkCard(onClick = { onOpen(e.id) }) {
                Row {
                    Text("${shortFmt.format(Date(e.createdAt))} · ${sourceLabel(e.source)}", fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    Text(statusLabel(e), style = MaterialTheme.typography.labelMedium,
                        color = if (e.status == RawEvent.STATUS_FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    listOfNotNull(Prompts.appName(e.packageName) ?: e.packageName, e.latencyMs?.let { "${it / 1000.0} 秒" }, e.lastError?.take(60)).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun EventDetail(vm: MainViewModel, id: Long, onBack: () -> Unit) {
    val ev by vm.observeEvent(id).collectAsState(initial = null)
    val e = ev ?: run {
        Column(Modifier.padding(16.dp)) { BackRow("返回", onBack); Text("记录不存在") }
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BackRow("识别记录", onBack)
        Text("${fullFmt.format(Date(e.createdAt))} · ${sourceLabel(e.source)} · ${statusLabel(e)}", fontWeight = FontWeight.Medium)
        Text(
            listOfNotNull(
                e.packageName?.let { "前台 App：$it" }, "截图：${e.imageStatus}", "屏幕文字：${e.textChars} 字",
                e.model?.let { "模型：$it" }, e.latencyMs?.let { "耗时：${it / 1000.0} 秒" }, "尝试次数：${e.attempts}",
                e.targetTxId?.let { "指定补到交易 #$it" }, e.lastError?.let { "错误：$it" },
            ).joinToString("\n"),
            style = MaterialTheme.typography.bodySmall,
        )
        if (e.imagePath != null) LineButton(onClick = { vm.retry(e) }) { Text("重新识别") }
        e.resultJson?.let { r ->
            Text("识别结果", fontWeight = FontWeight.Medium)
            SelectionContainer {
                Text(runCatching { JSONObject(r).toString(2) }.getOrDefault(r), fontFamily = FontFamily.Monospace, fontSize = 11.sp,
                    modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()))
            }
        }
        if (!e.flatText.isNullOrBlank()) {
            Text("屏幕文字", fontWeight = FontWeight.Medium)
            SelectionContainer {
                Text(e.flatText, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                    modifier = Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()))
            }
        }
        e.imagePath?.let { Screenshot(it) }
        Spacer(Modifier.height(24.dp))
    }
}

// ---------------- 设置与数据 ----------------

@Composable
private fun StatusRow(ok: Boolean?, title: String, detail: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (ok == null) "○" else "●",
            color = when (ok) { true -> LocalBk.current.green; false -> LocalBk.current.seal; null -> LocalBk.current.ruleStrong },
            modifier = Modifier.padding(end = 10.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (action != null) TextButton(onClick = onAction) { Text(action) }
    }
}

@Composable
private fun SettingsPage(vm: MainViewModel, actions: ScreenActions, onBack: () -> Unit) {
    val h by vm.health.collectAsStateWithLifecycle()
    val serviceEvents by vm.serviceEvents.collectAsStateWithLifecycle()
    val budget by vm.budget.collectAsStateWithLifecycle()
    val p = vm.prefs
    var key by remember { mutableStateOf(p.apiKey) }
    var base by remember { mutableStateOf(p.baseUrl) }
    var model by remember { mutableStateOf(p.model) }
    var onWake by remember { mutableStateOf(p.captureOnWake) }
    var budgetText by remember(budget) { mutableStateOf(if (budget > 0) (budget / 100).toString() else "") }
    val batteryDone = h.batteryGuideDoneAt > 0
    // 只统计“已设置好”之后、最近 7 天内的延迟长按，用来判断设置是否真的生效
    val since = maxOf(System.currentTimeMillis() - 7 * 24 * 3600_000L, h.batteryGuideDoneAt)
    val staleCount = serviceEvents.count { it.type == "stale_trigger" && it.at >= since }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BackRow("我的", onBack)
        ScreenTitle("设置与数据")

        BkCard {
            Text("每月预算", fontWeight = FontWeight.SemiBold)
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(budgetText, { budgetText = it }, label = { Text("元 / 月") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                InkButton(onClick = { vm.saveBudget((Ledger.parseCents(budgetText) ?: 0L).coerceAtLeast(0L)) }) { Text("保存") }
            }
            Text("概览页会显示进度，以及剩下每天还能花多少。留空保存 = 不设预算。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        BkCard {
            Text("触发与权限", fontWeight = FontWeight.SemiBold)
            StatusRow(
                ok = h.serviceConnected, title = "无障碍服务“截图记账”",
                detail = when {
                    h.serviceConnected -> "已连接"
                    h.serviceEnabled -> "开着但没连上（被系统杀了）。长按两个音量键一次就会唤醒"
                    else -> "未开启。开关是灰的话：先到应用信息 → 右上角 ⋮ → 允许受限制的设置"
                },
                action = "去设置", onAction = actions.openAccessibilitySettings,
            )
            if (!h.serviceEnabled) TextButton(onClick = actions.openAppDetails) { Text("打开应用信息") }
            StatusRow(
                ok = if (staleCount > 0) false else if (batteryDone) true else null,
                title = "允许后台高耗电（防止长按没反应）",
                detail = buildString {
                    append(BatteryGuide.steps)
                    if (staleCount > 0) append(if (batteryDone) "。设置之后仍有 $staleCount 次长按被系统延迟，请检查是否已锁定" else "。最近 7 天有 $staleCount 次长按被系统延迟")
                },
                action = "去设置", onAction = actions.openBatterySettings,
            )
            if (!batteryDone) TextButton(onClick = { vm.markBatteryGuideDone() }) { Text("我已设置好") }
            StatusRow(ok = null, title = "触发方式：长按两个音量键",
                detail = "无障碍设置 → 截图记账 → 快捷方式，勾选“长按音量键”。付完款停在成功页，长按两个音量键约 3 秒")
            StatusRow(ok = null, title = "磁贴（备用）", detail = "下拉通知栏点“截图记账”", action = "添加", onAction = actions.addTile)
            StatusRow(
                ok = h.notificationsAllowed, title = "通知权限",
                detail = if (h.notificationsAllowed) "记账后弹通知，可以直接撤销" else "未允许：看不到记账结果",
                action = if (h.notificationsAllowed) null else "允许", onAction = actions.requestPostNotifications,
            )
        }

        BkCard {
            Text("识别与助手（DeepSeek）", fontWeight = FontWeight.SemiBold)
            Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(key, { key = it }, label = { Text("DeepSeek API Key") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(base, { base = it }, label = { Text("接口地址") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(model, { model = it }, label = { Text("模型（需支持看图）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("唤醒时直接识别")
                        Text("服务被杀后，长按音量键唤醒它时，如果前台是微信、支付宝等付款 App，就直接识别", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = onWake, onCheckedChange = { onWake = it })
                }
                InkButton(onClick = { vm.saveSettings(key, base, model, onWake) }) { Text("保存") }
                Text("截图会整张发给模型识别；屏幕文字发送前会把手机号和长数字打码。助手只把它查询到的那部分账目发给模型。", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        BkCard {
            Text("备份与恢复", fontWeight = FontWeight.SemiBold)
            Text("从这一版起，更新 App 直接覆盖安装，数据会保留。卸载重装或换手机时：先在“我的”页导出 JSON，装好后在这里选那个文件恢复。可以重复恢复，已有的记录会跳过。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LineButton(onClick = actions.pickBackup, modifier = Modifier.padding(top = 8.dp)) { Text("从 JSON 备份恢复") }
        }

        BkCard {
            Text("无障碍服务连接记录", fontWeight = FontWeight.SemiBold)
            if (serviceEvents.isEmpty()) Text("暂无", style = MaterialTheme.typography.bodySmall)
            serviceEvents.take(20).forEach { s ->
                Text("${fullFmt.format(Date(s.at))}  ${s.type}${s.detail?.let { " · $it" } ?: ""}",
                    style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
