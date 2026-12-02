package com.shaowenfu.bookkeeper.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.shaowenfu.bookkeeper.capture.Importer
import com.shaowenfu.bookkeeper.capture.ScreenReaderService
import com.shaowenfu.bookkeeper.BuildConfig
import com.shaowenfu.bookkeeper.assistant.Agent
import com.shaowenfu.bookkeeper.data.AppDatabase
import com.shaowenfu.bookkeeper.data.ChatMessage
import com.shaowenfu.bookkeeper.data.Feedback
import com.shaowenfu.bookkeeper.data.MerchantRule
import com.shaowenfu.bookkeeper.export.BackupRestore
import com.shaowenfu.bookkeeper.data.LineItem
import com.shaowenfu.bookkeeper.data.MonthTotal
import com.shaowenfu.bookkeeper.data.RawEvent
import com.shaowenfu.bookkeeper.data.ServiceEvent
import com.shaowenfu.bookkeeper.data.Tx
import com.shaowenfu.bookkeeper.export.Exporter
import com.shaowenfu.bookkeeper.recognize.RecognitionRunner
import com.shaowenfu.bookkeeper.settings.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Calendar

data class Health(
    val serviceEnabled: Boolean = false,
    val serviceConnected: Boolean = false,
    val notificationsAllowed: Boolean = false,
    val apiKeySet: Boolean = false,
    val batteryGuideDoneAt: Long = 0L,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val db = AppDatabase.get(app)
    val prefs = Prefs(app)

    val txs: StateFlow<List<Tx>> =
        db.txs().observeActive().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val monthTotal: StateFlow<MonthTotal> = run {
        val c = Calendar.getInstance().apply {
            set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val from = c.timeInMillis
        c.add(Calendar.MONTH, 1)
        db.txs().observeTotal(from, c.timeInMillis)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MonthTotal(0, 0, 0))
    }
    val events: StateFlow<List<RawEvent>> =
        db.rawEvents().observeRecent().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val serviceEvents: StateFlow<List<ServiceEvent>> =
        db.serviceEvents().observeRecent().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val feedback: StateFlow<List<Feedback>> =
        db.feedback().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val chat: StateFlow<List<ChatMessage>> =
        db.chat().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    /** 有商品明细的交易 id */
    val txIdsWithItems: StateFlow<Set<Long>> =
        db.lineItems().observeTxIdsWithItems().map { it.toSet() }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())
    /** 最近 7 天彻底识别失败的截图数 */
    val failedCount: StateFlow<Int> =
        db.rawEvents().observeFailedCount(System.currentTimeMillis() - 7 * 24 * 3600_000L)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    private val _budget = MutableStateFlow(prefs.monthlyBudgetCents)
    val budget: StateFlow<Long> = _budget
    private val _chatBusy = MutableStateFlow(false)
    val chatBusy: StateFlow<Boolean> = _chatBusy

    private val _health = MutableStateFlow(Health())
    val health: StateFlow<Health> = _health
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message
    private val _lastExport = MutableStateFlow<Pair<Uri, String>?>(null)
    val lastExport: StateFlow<Pair<Uri, String>?> = _lastExport

    private var reportedDead = false

    fun markBatteryGuideDone() {
        val now = System.currentTimeMillis()
        prefs.batteryGuideDoneAt = now
        _health.value = _health.value.copy(batteryGuideDoneAt = now)
        _message.value = "好的。之后如果长按又被延迟，设置页会提示"
    }

    fun refreshHealth(notificationsAllowed: Boolean) {
        val app = getApplication<Application>()
        val enabled = ScreenReaderService.isEnabledInSettings(app)
        val connected = ScreenReaderService.instance != null
        if (enabled && !connected && !reportedDead) {
            reportedDead = true
            ScreenReaderService.logEvent(app, "enabled_but_dead", "app_open")
        }
        if (connected) reportedDead = false
        _health.value = Health(enabled, connected, notificationsAllowed, prefs.apiKey.isNotBlank(), prefs.batteryGuideDoneAt)
        // 打开 App 时把没识别完的补上（App 在前台，可以起前台服务）
        viewModelScope.launch {
            if (prefs.apiKey.isNotBlank() && db.rawEvents().todoCount() > 0) RecognitionRunner.kick(app)
        }
    }

    fun observeTx(id: Long): Flow<Tx?> = db.txs().observe(id)
    fun observeItems(txId: Long): Flow<List<LineItem>> = db.lineItems().observeForTx(txId)
    fun observeEvent(id: Long): Flow<RawEvent?> = db.rawEvents().observe(id)
    suspend fun eventsForTx(txId: Long): List<RawEvent> = db.rawEvents().forTx(txId)

    fun saveTx(t: Tx) = viewModelScope.launch {
        val before = db.txs().get(t.id)
        db.txs().update(t.copy(updatedAt = System.currentTimeMillis(), needsReview = false))
        // 改过分类 / 必要性的商户记下来，以后同一商户自动沿用
        val m = t.merchant
        if (m != null && before != null && (before.category != t.category || before.necessity != t.necessity)) {
            val old = db.rules().get(m)
            db.rules().upsert(
                MerchantRule(m, t.category ?: old?.category, t.necessity ?: old?.necessity, System.currentTimeMillis())
            )
        }
        _message.value = "已保存"
    }

    /** 标记这笔钱有没有必要花；同一商户以后默认沿用 */
    fun setNecessity(t: Tx, necessity: String?) = viewModelScope.launch {
        db.txs().setNecessity(t.id, necessity)
        val m = t.merchant
        if (m != null && necessity != null) {
            val old = db.rules().get(m)
            db.rules().upsert(MerchantRule(m, old?.category, necessity, System.currentTimeMillis()))
        }
    }

    fun saveItem(item: LineItem) = viewModelScope.launch {
        if (item.id == 0L) db.lineItems().insert(item) else db.lineItems().update(item)
    }

    fun deleteItem(item: LineItem) = viewModelScope.launch { db.lineItems().delete(item) }

    /** 手动记一笔（现金、别人代付、没法截图的）。记完直接打开详情，可以接着补商品 */
    fun addManualTx(amountCents: Long, merchant: String?, category: String?, note: String?, onDone: (Long) -> Unit) = viewModelScope.launch {
        val now = System.currentTimeMillis()
        val rule = merchant?.let { db.rules().get(it) }
        val id = db.txs().insert(
            Tx(
                createdAt = now, updatedAt = now, occurredAt = now, timeEstimated = false,
                amountCents = amountCents, direction = "expense", merchant = merchant, app = "手动",
                category = category ?: rule?.category, note = note, necessity = rule?.necessity,
            )
        )
        _message.value = "已记一笔"
        onDone(id)
    }

    // ---------------- 反馈 ----------------

    fun addFeedback(kind: String, text: String, txId: Long? = null) = viewModelScope.launch {
        if (text.isBlank()) return@launch
        db.feedback().insert(
            Feedback(createdAt = System.currentTimeMillis(), kind = kind, text = text.trim(), txId = txId, appVersion = BuildConfig.VERSION_NAME)
        )
        _message.value = "反馈已记下，会随 JSON 一起导出"
    }

    fun deleteFeedback(f: Feedback) = viewModelScope.launch { db.feedback().delete(f) }

    // ---------------- 助手 ----------------

    fun ask(question: String) {
        val q = question.trim()
        if (q.isEmpty() || _chatBusy.value) return
        _chatBusy.value = true
        viewModelScope.launch {
            val history = db.chat().recent(8)
            db.chat().insert(ChatMessage(createdAt = System.currentTimeMillis(), role = "user", text = q))
            try {
                val r = withContext(Dispatchers.IO) { Agent.ask(getApplication(), history, q) }
                db.chat().insert(
                    ChatMessage(
                        createdAt = System.currentTimeMillis(), role = "assistant", text = r.text, html = r.html,
                        sql = r.sqls.joinToString("\n\n").ifEmpty { null },
                    )
                )
            } catch (e: Exception) {
                val msg = e.message.orEmpty()
                val friendly = when {
                    msg.contains("Insufficient Balance", ignoreCase = true) -> "DeepSeek 账户余额不足，充值后再试。"
                    msg.contains("Unable to resolve host") || msg.contains("timeout", ignoreCase = true) -> "网络连不上，稍后再试。"
                    else -> "出错了：${msg.take(200)}"
                }
                db.chat().insert(ChatMessage(createdAt = System.currentTimeMillis(), role = "assistant", text = friendly, isError = true))
            } finally {
                _chatBusy.value = false
            }
        }
    }

    fun clearChat() = viewModelScope.launch { db.chat().clear() }

    fun voidTx(id: Long) = viewModelScope.launch {
        db.txs().voidTx(id)
        _message.value = "已删除这笔"
    }

    fun retry(e: RawEvent) = viewModelScope.launch {
        db.rawEvents().update(e.copy(status = RawEvent.STATUS_PENDING, attempts = 0, lastError = null))
        RecognitionRunner.kick(getApplication())
        _message.value = "已重新提交识别"
    }

    /** 从相册导入截图 / 小票。targetTxId 不为空时，识别出的商品直接补到那一笔上 */
    fun importImages(uris: List<Uri>, targetTxId: Long? = null) = viewModelScope.launch {
        val source = if (targetTxId != null) "receipt_gallery" else "gallery"
        val ids = withContext(Dispatchers.IO) { Importer.importUris(getApplication(), uris, source, targetTxId) }
        _message.value = if (targetTxId != null) "正在识别，商品明细稍后会出现在这一笔里" else "已导入 ${ids.size} 张，正在识别"
    }

    /** 相机拍的小票 */
    fun importReceiptPhoto(file: File, targetTxId: Long?) = viewModelScope.launch {
        withContext(Dispatchers.IO) { Importer.importUris(getApplication(), listOf(Uri.fromFile(file)), "receipt_camera", targetTxId) }
        _message.value = if (targetTxId != null) "正在识别小票，商品明细稍后会出现在这一笔里" else "正在识别小票，稍后会出现在账本里"
    }

    fun restore(uri: Uri) = viewModelScope.launch {
        try {
            val r = withContext(Dispatchers.IO) { BackupRestore.restore(getApplication(), uri) }
            _budget.value = prefs.monthlyBudgetCents
            _message.value = "已恢复 ${r.txs} 笔、${r.items} 条商品明细" + if (r.skipped > 0) "，跳过已有的 ${r.skipped} 笔" else ""
        } catch (e: Exception) {
            _message.value = "恢复失败：${e.message}"
        }
    }

    fun export(json: Boolean) = viewModelScope.launch {
        try {
            val r = withContext(Dispatchers.IO) {
                if (json) Exporter.exportJson(getApplication()) else Exporter.exportCsv(getApplication())
            }
            _lastExport.value = r.uri to if (json) "application/json" else "text/csv"
            _message.value = "已导出 ${r.rows} 笔到 下载/Bookkeeper/${r.displayName}"
        } catch (e: Exception) {
            _message.value = "导出失败：${e.message}"
        }
    }

    fun saveBudget(cents: Long) {
        prefs.monthlyBudgetCents = cents
        _budget.value = cents
        _message.value = if (cents > 0) "预算已保存" else "已取消预算"
    }

    fun saveSettings(apiKey: String, baseUrl: String, model: String, captureOnWake: Boolean) {
        val hadKey = prefs.apiKey.isNotBlank()
        prefs.apiKey = apiKey; prefs.baseUrl = baseUrl; prefs.model = model; prefs.captureOnWake = captureOnWake
        _health.value = _health.value.copy(apiKeySet = prefs.apiKey.isNotBlank())
        _message.value = "设置已保存"
        if (!hadKey && prefs.apiKey.isNotBlank()) RecognitionRunner.kick(getApplication())
    }

    fun clearMessage() { _message.value = null }
}
