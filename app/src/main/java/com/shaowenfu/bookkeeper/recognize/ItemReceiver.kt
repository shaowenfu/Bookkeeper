package com.shaowenfu.bookkeeper.recognize

import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.shaowenfu.bookkeeper.BookkeeperApp
import com.shaowenfu.bookkeeper.data.AppDatabase
import com.shaowenfu.bookkeeper.data.LineItem
import kotlinx.coroutines.launch

/** 通知上的“候选商品”按钮和“写商品”输入框：给那一笔补一行商品 */
class ItemReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(EXTRA_TX_ID, -1)
        val typed = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_TEXT)?.toString()
        val name = (typed ?: intent.getStringExtra(EXTRA_NAME))?.trim()
        if (id <= 0 || name.isNullOrEmpty()) return
        val pending = goAsync()
        val app = context.applicationContext
        BookkeeperApp.scope.launch {
            try {
                addItem(app, id, name)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val EXTRA_TX_ID = "tx_id"
        const val EXTRA_NAME = "name"
        const val KEY_TEXT = "item_text"

        /**
         * 补一行商品。用户可以一次写几样，用逗号、顿号或空格隔开。
         * 这一笔原来没有明细、只写了一样：整笔钱算在它头上。
         */
        suspend fun addItem(context: Context, txId: Long, text: String) {
            val db = AppDatabase.get(context)
            val t = db.txs().get(txId) ?: return
            val names = text.split(Regex("[,，、;；\\n]+")).map { it.trim() }.filter { it.isNotEmpty() }.take(10)
            if (names.isEmpty()) return
            val had = db.lineItems().count(txId) > 0
            val items = names.map { n ->
                LineItem(txId = txId, name = n, qty = 1.0, amountCents = if (!had && names.size == 1) t.amountCents else null)
            }
            db.lineItems().insertAll(items)
            Notifier.itemAdded(context, t, names.joinToString("、"))
        }
    }
}
