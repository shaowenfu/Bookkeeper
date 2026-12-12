package com.shaowenfu.bookkeeper.capture

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.shaowenfu.bookkeeper.BookkeeperApp
import com.shaowenfu.bookkeeper.data.AppDatabase
import com.shaowenfu.bookkeeper.insight.ItemPrompt
import com.shaowenfu.bookkeeper.recognize.ItemReceiver
import com.shaowenfu.bookkeeper.recognize.Notifier
import com.shaowenfu.bookkeeper.ui.MainActivity
import com.shaowenfu.bookkeeper.ui.Money
import kotlinx.coroutines.launch

/**
 * 记上一笔、但不知道买了什么时，在当前屏幕底部弹一张小票样的卡片：点一个候选商品就记上，
 * 也可以直接写，或者去拍商品。用无障碍服务自己的悬浮层（TYPE_ACCESSIBILITY_OVERLAY），不需要悬浮窗权限。
 * 不碰它 15 秒自动收起；卡片外的屏幕照常能点。
 */
class ItemPicker(private val service: AccessibilityService) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var root: View? = null
    private var params: WindowManager.LayoutParams? = null
    private val autoHide = Runnable { dismiss() }

    private val dark = (service.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    private val paper = if (dark) 0xFF1C2628.toInt() else 0xFFFBFCFA.toInt()
    private val ink = if (dark) 0xFFE4EAE6.toInt() else 0xFF1B2B3A.toInt()
    private val muted = if (dark) 0xFF9DADA7.toInt() else 0xFF4A5B57.toInt()
    private val line = if (dark) 0xFF2B3A38.toInt() else 0xFFC9D8D0.toInt()
    private val seal = if (dark) 0xFFE2594D.toInt() else 0xFFC8372D.toInt()

    fun show(p: ItemPrompt) {
        dismiss()
        val t = p.tx
        val card = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(12))
            background = GradientDrawable().apply { setColor(paper); cornerRadius = dp(10).toFloat(); setStroke(dp(1), line) }
            elevation = dp(12).toFloat()
        }
        // 第一行：记上了多少、在哪
        card.addView(LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(text("记上了", 13f, muted), LinearLayout.LayoutParams(0, -2, 1f))
            addView(text(Money.signed(t.amountCents, t.direction), 22f, ink, bold = true))
        })
        card.addView(text(t.merchant ?: t.app ?: "未知商户", 15f, ink, bold = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        p.nudge?.let { card.addView(text(it, 13f, seal).apply { setPadding(0, dp(4), 0, 0) }) }
        card.addView(View(service).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(10); bottomMargin = dp(8) })
        card.addView(text("买了什么？点一下就记上", 13f, muted))

        // 候选商品：一行横向滑动的“标签”
        val chips = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, dp(4)) }
        p.suggestions.forEach { name -> chips.addView(chip(name) { pick(t.id, name) }) }
        card.addView(HorizontalScrollView(service).apply { isHorizontalScrollBarEnabled = false; addView(chips) })

        // 直接写
        val input = EditText(service).apply {
            hint = "都不是？写在这里，几样用逗号隔开"
            setHintTextColor(muted); setTextColor(ink); textSize = 14f
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_DONE
            background = GradientDrawable().apply { setColor(Color.TRANSPARENT); setStroke(dp(1), line); cornerRadius = dp(6).toFloat() }
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setSingleLine()
            setOnFocusChangeListener { _, has -> if (has) wantKeyboard() }
            setOnClickListener { wantKeyboard() }
            setOnEditorActionListener { v, action, ev ->
                val done = action == EditorInfo.IME_ACTION_DONE || (ev?.keyCode == KeyEvent.KEYCODE_ENTER && ev.action == KeyEvent.ACTION_UP)
                if (done) { val s = v.text.toString().trim(); if (s.isNotEmpty()) pick(t.id, s) }
                done
            }
        }
        val write = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(input, LinearLayout.LayoutParams(0, -2, 1f))
            addView(button("记上", filled = true) { val s = input.text.toString().trim(); if (s.isNotEmpty()) pick(t.id, s) },
                LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        }
        card.addView(write, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        // 底部：拍商品 / 撤销这笔 / 关闭
        card.addView(LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
            addView(button("拍商品") { openCamera(t.id) })
            addView(button("撤销这笔") { undo(t.id) }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
            addView(View(service), LinearLayout.LayoutParams(0, 1, 1f))
            addView(button("关闭") { dismiss() })
        })

        // 碰过卡片就不自动收起
        val frame = object : LinearLayout(service) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                main.removeCallbacks(autoHide)
                return super.dispatchTouchEvent(ev)
            }
        }.apply {
            setPadding(dp(12), 0, dp(12), dp(24))
            addView(card, LinearLayout.LayoutParams(-1, -2))
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        try {
            wm.addView(frame, lp)
            root = frame; params = lp
            main.postDelayed(autoHide, 15_000)
        } catch (e: Exception) {
            root = null
        }
    }

    fun dismiss() {
        main.removeCallbacks(autoHide)
        root?.let { v -> runCatching { wm.removeView(v) } }
        root = null; params = null
    }

    /** 默认不抢焦点（不影响下面 App 的返回键）；点了输入框才变成可聚焦、弹出键盘 */
    private fun wantKeyboard() {
        main.removeCallbacks(autoHide)
        val v = root ?: return
        val lp = params ?: return
        if (lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0) {
            lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            runCatching { wm.updateViewLayout(v, lp) }
        }
        main.postDelayed({
            val focused = v.findFocus() ?: return@postDelayed
            service.getSystemService(InputMethodManager::class.java).showSoftInput(focused, InputMethodManager.SHOW_IMPLICIT)
        }, 150)
    }

    private fun pick(txId: Long, name: String) {
        dismiss()
        BookkeeperApp.scope.launch { ItemReceiver.addItem(service.applicationContext, txId, name) }
        android.widget.Toast.makeText(service, "已记上：$name", android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun undo(txId: Long) {
        dismiss()
        val app = service.applicationContext
        BookkeeperApp.scope.launch {
            AppDatabase.get(app).txs().voidTx(txId)
            app.getSystemService(android.app.NotificationManager::class.java).cancel(Notifier.txNotificationId(txId))
        }
        android.widget.Toast.makeText(service, "已撤销", android.widget.Toast.LENGTH_SHORT).show()
    }

    /** 无障碍服务可以从后台打开 Activity：直接进这笔的详情并打开相机 */
    private fun openCamera(txId: Long) {
        dismiss()
        service.startActivity(
            Intent(service, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_TX_ID, txId)
                .putExtra(MainActivity.EXTRA_ACTION, MainActivity.ACTION_PRODUCT_PHOTO)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        )
    }

    private fun chip(label: String, onClick: () -> Unit) = TextView(service).apply {
        text = if (label.length > 16) label.take(15) + "…" else label
        textSize = 14f
        setTextColor(ink)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = GradientDrawable().apply { setColor(Color.TRANSPARENT); setStroke(dp(1), ink); cornerRadius = dp(6).toFloat() }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) }
        setOnClickListener { onClick() }
    }

    private fun button(label: String, filled: Boolean = false, onClick: () -> Unit) = TextView(service).apply {
        text = label
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(if (filled) paper else ink)
        gravity = Gravity.CENTER
        minHeight = dp(40)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        background = GradientDrawable().apply {
            setColor(if (filled) ink else Color.TRANSPARENT)
            if (!filled) setStroke(dp(1), line)
            cornerRadius = dp(6).toFloat()
        }
        setOnClickListener { onClick() }
    }

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(service).apply {
        text = s
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), service.resources.displayMetrics).toInt()
}
