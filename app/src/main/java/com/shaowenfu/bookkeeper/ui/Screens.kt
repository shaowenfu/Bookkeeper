@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.shaowenfu.bookkeeper.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shaowenfu.bookkeeper.recognize.Ledger
import com.shaowenfu.bookkeeper.recognize.Prompts

data class ScreenActions(
    val openAccessibilitySettings: () -> Unit,
    val openAppDetails: () -> Unit,
    val openBatterySettings: () -> Unit,
    val requestPostNotifications: () -> Unit,
    val addTile: () -> Unit,
    /** 从相册选截图 / 小票；参数是要补明细的交易 id，没有就自动匹配 */
    val pickImages: (Long?) -> Unit,
    /** 拍小票；参数同上 */
    val takeReceipt: (Long?) -> Unit,
    /** 拍商品实物；参数是要补的交易 id，没有就补到最近一笔没明细的 */
    val takeProduct: (Long?) -> Unit,
    val pickBackup: () -> Unit,
    val share: (Uri, String) -> Unit,
)

/** 页面导航：底部标签 + 当前打开的交易 / 识别记录 / “我的”里的子页面。通知点进来时也走这里。 */
class NavState {
    var tab by mutableIntStateOf(TAB_HOME)
    var txId by mutableLongStateOf(0L)
    var eventId by mutableLongStateOf(0L)
    /** "" 主页 / feedback / events / settings */
    var mePage by mutableStateOf("")
    /** 从首页带到助手页、自动发出的问题 */
    var pendingQuestion by mutableStateOf<String?>(null)

    fun openTx(id: Long) { tab = TAB_LEDGER; txId = id }
    fun openEvent(id: Long) { tab = TAB_ME; mePage = "events"; eventId = id }
    fun openEvents() { tab = TAB_ME; mePage = "events"; eventId = 0 }
    fun ask(question: String) { pendingQuestion = question; tab = TAB_CHAT }
    fun switchTo(t: Int) { tab = t; txId = 0; eventId = 0; mePage = "" }

    companion object {
        const val TAB_HOME = 0
        const val TAB_LEDGER = 1
        const val TAB_CHAT = 2
        const val TAB_ME = 3
    }
}

@Composable
fun MainScreen(vm: MainViewModel, nav: NavState, actions: ScreenActions) {
    val c = LocalBk.current
    val snackbar = remember { SnackbarHostState() }
    val message by vm.message.collectAsStateWithLifecycle()
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); vm.clearMessage() } }
    var showAdd by remember { mutableStateOf(false) }
    var showManual by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = c.paper,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = { BottomBar(nav) { showAdd = true } },
    ) { pad ->
        Box(Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize()) {
            when (nav.tab) {
                NavState.TAB_HOME -> HomeScreen(vm, nav, actions)
                NavState.TAB_LEDGER -> if (nav.txId > 0) TxDetail(vm, nav.txId, actions) { nav.txId = 0 } else LedgerScreen(vm) { nav.txId = it }
                NavState.TAB_CHAT -> ChatScreen(vm, nav)
                else -> MeScreen(vm, nav, actions)
            }
        }
    }

    if (showAdd) {
        ModalBottomSheet(onDismissRequest = { showAdd = false }, containerColor = c.paper, shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)) {
            Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 28.dp)) {
                Text("记一笔", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("最快的记法：付完款停在成功页，长按两个音量键。下面是它记不到、或者想补上买了什么时的几种办法。",
                    fontSize = 13.sp, lineHeight = 20.sp, color = c.muted, modifier = Modifier.padding(top = 4.dp, bottom = 14.dp))
                Box(Modifier.fillMaxWidth().height(1.5.dp).background(c.ink))
                AddOption(BkIcon.Receipt, "拍小票", "逐行读出商品，自动贴到金额对得上的那笔付款") { showAdd = false; actions.takeReceipt(null) }
                Rule()
                AddOption(BkIcon.Photos, "拍商品", "没有小票？拍一下买到的东西，认出是什么，补到最近一笔") { showAdd = false; actions.takeProduct(null) }
                Rule()
                AddOption(BkIcon.Photos, "从相册选", "支付截图、订单详情、账单长截图，可以多选") { showAdd = false; actions.pickImages(null) }
                Rule()
                AddOption(BkIcon.Pen, "手写一笔", "现金、别人代付、没法截图的开销") { showAdd = false; showManual = true }
                Rule()
            }
        }
    }
    if (showManual) ManualTxDialog(onDismiss = { showManual = false }) { cents, merchant, category, note ->
        showManual = false
        vm.addManualTx(cents, merchant, category, note) { nav.openTx(it) }
    }
}

/** 底部导航：四个标签，中间是墨色方块的“记” */
@Composable
private fun BottomBar(nav: NavState, onAdd: () -> Unit) {
    val c = LocalBk.current
    Column(Modifier.background(c.paper).navigationBarsPadding()) {
        Rule()
        Row(Modifier.fillMaxWidth().height(68.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            NavItem(BkIcon.Overview, "概览", nav.tab == NavState.TAB_HOME, Modifier.weight(1f)) { nav.switchTo(NavState.TAB_HOME) }
            NavItem(BkIcon.Ledger, "账本", nav.tab == NavState.TAB_LEDGER, Modifier.weight(1f)) { nav.switchTo(NavState.TAB_LEDGER) }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.size(54.dp).clip(RoundedCornerShape(8.dp)).background(c.ink)
                        .clickable(onClickLabel = "记一笔", role = Role.Button, onClick = onAdd),
                    contentAlignment = Alignment.Center,
                ) { Text("记", color = c.paper, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Black, fontSize = 24.sp) }
            }
            NavItem(BkIcon.Chat, "助手", nav.tab == NavState.TAB_CHAT, Modifier.weight(1f)) { nav.switchTo(NavState.TAB_CHAT) }
            NavItem(BkIcon.Me, "我的", nav.tab == NavState.TAB_ME, Modifier.weight(1f)) { nav.switchTo(NavState.TAB_ME) }
        }
    }
}

@Composable
private fun NavItem(icon: BkIcon, label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = LocalBk.current
    val color = if (selected) c.ink else c.muted
    Column(
        modifier.fillMaxHeight().selectable(selected = selected, role = Role.Tab, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        BkIconView(icon, color, 22.dp, if (selected) 2f else 1.6f)
        Text(label, fontSize = 12.sp, color = color, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.padding(top = 3.dp))
    }
}

@Composable
private fun AddOption(icon: BkIcon, title: String, detail: String, onClick: () -> Unit) {
    val c = LocalBk.current
    Row(Modifier.fillMaxWidth().heightIn(min = 84.dp).clickable(onClick = onClick).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        BkIconView(icon, c.ink, 40.dp, 1.8f)
        Column(Modifier.padding(start = 16.dp)) {
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(detail, fontSize = 13.sp, lineHeight = 19.sp, color = c.muted)
        }
    }
}

@Composable
private fun ManualTxDialog(onDismiss: () -> Unit, onSave: (Long, String?, String?, String?) -> Unit) {
    var amount by remember { mutableStateOf("") }
    var merchant by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf("") }
    val cents = Ledger.parseCents(amount)?.takeIf { it > 0 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("手写一笔") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(amount, { amount = it }, label = { Text("金额（元）") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(merchant, { merchant = it }, label = { Text("在哪花的（可不填）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Prompts.CATEGORIES.forEach { cat -> Tag(cat, category == cat) { category = if (category == cat) null else cat } }
                }
                OutlinedTextField(note, { note = it }, label = { Text("备注（可不填）") }, modifier = Modifier.fillMaxWidth())
                Text("时间记为现在。保存后可以继续添加商品明细。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(enabled = cents != null, onClick = { onSave(cents!!, merchant.trim().ifEmpty { null }, category, note.trim().ifEmpty { null }) }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 子页面顶部的返回行 */
@Composable
internal fun BackRow(label: String, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val c = LocalBk.current
    Row(
        Modifier.padding(top = 4.dp).clip(RoundedCornerShape(6.dp)).clickable(onClickLabel = "返回$label", role = Role.Button, onClick = onBack)
            .heightIn(min = 44.dp).padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BkIconView(BkIcon.Back, c.ink, 22.dp, 1.8f)
        Text(label, fontSize = 15.sp, color = c.ink)
    }
}
