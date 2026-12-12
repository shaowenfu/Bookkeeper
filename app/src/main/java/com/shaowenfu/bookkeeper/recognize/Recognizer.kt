package com.shaowenfu.bookkeeper.recognize

import android.content.Context
import com.shaowenfu.bookkeeper.capture.Images
import com.shaowenfu.bookkeeper.capture.ScreenReaderService
import com.shaowenfu.bookkeeper.insight.Habits
import com.shaowenfu.bookkeeper.insight.ItemPrompt
import com.shaowenfu.bookkeeper.insight.Suggest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.shaowenfu.bookkeeper.capture.Masking
import com.shaowenfu.bookkeeper.data.AppDatabase
import com.shaowenfu.bookkeeper.data.RawEvent
import com.shaowenfu.bookkeeper.settings.Prefs
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File

/** 识别队列：逐条处理待识别的原始事件，失败的最多重试 3 次。 */
object Recognizer {
    private val mutex = Mutex()

    /** 处理所有待识别事件，直到队列为空。多个入口同时调用时串行执行。 */
    suspend fun processAll(context: Context) = mutex.withLock {
        val dao = AppDatabase.get(context).rawEvents()
        if (Prefs(context).apiKey.isBlank()) {
            // 没有 Key：截图先存着，填好 Key 后再识别
            if (dao.todoCount() > 0) Notifier.missingKey(context.applicationContext)
            return@withLock
        }
        val tried = HashSet<Long>()
        while (true) {
            val next = dao.todo().firstOrNull { it.id !in tried } ?: break
            tried += next.id
            process(context, next)
        }
    }

    private suspend fun process(context: Context, e: RawEvent) {
        val app = context.applicationContext
        val dao = AppDatabase.get(app).rawEvents()
        val prefs = Prefs(app)
        val image = e.imagePath?.takeIf { e.imageStatus == "ok" }?.let { File(it) }?.takeIf { it.exists() }
        val text = e.flatText?.takeIf { e.textChars >= 10 }?.let { Masking.mask(it) }
        if (image == null && text == null) {
            dao.update(e.copy(status = RawEvent.STATUS_NO_TX, lastError = "截图失败且读不到文字", processedAt = System.currentTimeMillis()))
            Notifier.noTransaction(app, e)
            return
        }

        val start = System.currentTimeMillis()
        val attempt = e.copy(attempts = e.attempts + 1, model = prefs.model)
        try {
            val parts = image?.let { Images.prepareForUpload(it) }.orEmpty()
            val client = DeepSeekClient(prefs.baseUrl, prefs.apiKey)
            val user = Prompts.user(
                e.createdAt, e.packageName, parts.size, text,
                receipt = e.source.startsWith("receipt"), product = e.source.startsWith("product"),
            )
            // 空内容多半是偶发的，马上再试一次；还不行就标失败，下次打开 App / 长按时自动重试（以前当成“没有交易”直接放弃了）
            val out = try {
                client.chat(prefs.model, Prompts.SYSTEM, user, parts)
            } catch (empty: DeepSeekClient.EmptyOutputException) {
                client.chat(prefs.model, Prompts.SYSTEM, user, parts)
            }
            val json = JSONObject(out)
            val outcomes = Ledger.apply(app, attempt, json)
            dao.update(
                attempt.copy(
                    status = if (outcomes.isEmpty()) RawEvent.STATUS_NO_TX else RawEvent.STATUS_DONE,
                    resultJson = out, lastError = null,
                    latencyMs = System.currentTimeMillis() - start, processedAt = System.currentTimeMillis(),
                )
            )
            if (outcomes.isEmpty()) Notifier.noTransaction(app, e) else afterRecorded(app, e, outcomes)
        } catch (ex: Exception) {
            val failed = attempt.copy(
                status = RawEvent.STATUS_FAILED,
                lastError = ex.message ?: ex.toString(),
                latencyMs = System.currentTimeMillis() - start,
            )
            dao.update(failed)
            if (failed.attempts >= RawEvent.MAX_ATTEMPTS) Notifier.failed(app, failed)
        }
    }

    /**
     * 记上之后：发通知；新记的一笔如果不知道买了什么，就在当前屏幕上弹一张小卡片让用户点选（不用回 App 手填）。
     * 只对“长按 / 磁贴 / 唤醒”这种付完款当场截的屏弹，相册批量导入的不弹。
     */
    private suspend fun afterRecorded(app: Context, e: RawEvent, outcomes: List<Ledger.Outcome>) {
        val db = AppDatabase.get(app)
        val live = e.source == ScreenReaderService.TRIGGER_SHORTCUT || e.source == ScreenReaderService.TRIGGER_AUTO_WAKE ||
            e.source == ScreenReaderService.TRIGGER_TILE
        val prompts = HashMap<Long, ItemPrompt>()
        for (o in outcomes) {
            val t = o.tx
            if (o.merged || t.direction != "expense" || db.lineItems().count(t.id) > 0) continue
            prompts[t.id] = ItemPrompt(t, Suggest.items(db, t), Habits.nudge(db, t))
        }
        Notifier.recorded(app, e, outcomes, prompts)
        if (!live) return
        val first = prompts.values.firstOrNull() ?: return
        withContext(Dispatchers.Main) { ScreenReaderService.instance?.showItemPicker(first) }
    }
}
