@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.shaowenfu.bookkeeper.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Person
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
    val snackbar = remember { SnackbarHostState() }
    val message by vm.message.collectAsStateWithLifecycle()
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); vm.clearMessage() } }
    var showAdd by remember { mutableStateOf(false) }
    var showManual by remember { mutableStateOf(false) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(nav.tab == NavState.TAB_HOME, { nav.switchTo(NavState.TAB_HOME) }, { Icon(Icons.Filled.Home, null) }, label = { Text("概览") })
                NavigationBarItem(nav.tab == NavState.TAB_LEDGER, { nav.switchTo(NavState.TAB_LEDGER) }, { Icon(Icons.Filled.List, null) }, label = { Text("账本") })
                NavigationBarItem(nav.tab == NavState.TAB_CHAT, { nav.switchTo(NavState.TAB_CHAT) }, { Icon(Icons.Filled.Face, null) }, label = { Text("助手") })
                NavigationBarItem(nav.tab == NavState.TAB_ME, { nav.switchTo(NavState.TAB_ME) }, { Icon(Icons.Filled.Person, null) }, label = { Text("我的") })
            }
        },
        floatingActionButton = {
            if (nav.tab <= NavState.TAB_LEDGER && nav.txId == 0L) {
                ExtendedFloatingActionButton(onClick = { showAdd = true }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("记一笔") })
            }
        },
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
        ModalBottomSheet(onDismissRequest = { showAdd = false }) {
            Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("记一笔", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text("付款后长按两个音量键最快。下面是补充的入口。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                AddOption("拍小票", "拍下纸质小票，自动提取每件商品并关联到对应的那笔付款") { showAdd = false; actions.takeReceipt(null) }
                AddOption("从相册选", "支付截图、订单详情、电子小票、账单长截图都可以，可多选") { showAdd = false; actions.pickImages(null) }
                AddOption("手动输入", "现金、别人代付、没法截图的开销") { showAdd = false; showManual = true }
            }
        }
    }
    if (showManual) ManualTxDialog(onDismiss = { showManual = false }) { cents, merchant, category, note ->
        showManual = false
        vm.addManualTx(cents, merchant, category, note) { nav.openTx(it) }
    }
}

@Composable
private fun AddOption(title: String, detail: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp)) {
        Text(title, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.titleMedium)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
        title = { Text("手动记一笔") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(amount, { amount = it }, label = { Text("金额（元）") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(merchant, { merchant = it }, label = { Text("在哪花的（可不填）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Prompts.CATEGORIES.forEach { c ->
                        FilterChip(selected = category == c, onClick = { category = if (category == c) null else c }, label = { Text(c) })
                    }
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
    Row(verticalAlignment = Alignment.CenterVertically) { TextButton(onClick = onBack) { Text("← $label") } }
}
