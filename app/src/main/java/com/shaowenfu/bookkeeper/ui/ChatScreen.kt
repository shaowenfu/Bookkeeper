package com.shaowenfu.bookkeeper.ui

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.border
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shaowenfu.bookkeeper.assistant.Agent
import com.shaowenfu.bookkeeper.data.ChatMessage

private val SUGGESTIONS = listOf(
    "这个月哪些钱可以不花？",
    "这个月钱都花在哪了？画个图",
    "最近 7 天每天花了多少",
    "我在哪些商户花得最多",
)

@Composable
internal fun ChatScreen(vm: MainViewModel, nav: NavState) {
    val c = LocalBk.current
    val messages by vm.chat.collectAsStateWithLifecycle()
    val busy by vm.chatBusy.collectAsStateWithLifecycle()
    var input by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    // 从概览页带过来的问题，进来就发
    LaunchedEffect(nav.pendingQuestion) {
        nav.pendingQuestion?.let { vm.ask(it); nav.pendingQuestion = null }
    }
    val count = messages.size + if (busy) 1 else 0
    LaunchedEffect(count) { if (count > 0) listState.animateScrollToItem(count - 1) }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.padding(start = 24.dp, end = 12.dp)) {
            ScreenTitle("助手") {
                if (messages.isNotEmpty()) TextButton(onClick = { confirmClear = true }) { Text("清空对话", fontSize = 15.sp, color = c.ink) }
            }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(), state = listState,
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (messages.isEmpty() && !busy) {
                item {
                    Column {
                        Text("问任何和支出有关的事。\n数字都从你的账本里算。", fontSize = 22.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp, bottom = 16.dp))
                        Box(Modifier.fillMaxWidth().height(1.5.dp).background(c.ink))
                        SUGGESTIONS.forEach { s ->
                            Text(s, Modifier.fillMaxWidth().clickable { vm.ask(s) }.padding(vertical = 15.dp), fontSize = 16.sp)
                            Rule()
                        }
                        Text("助手先在本地账本里查，再把查到的那部分数据发给 DeepSeek 解释和画图。",
                            fontSize = 12.sp, lineHeight = 18.sp, color = c.muted, modifier = Modifier.padding(top = 12.dp))
                    }
                }
            }
            items(messages, key = { it.id }) { m -> Bubble(m) }
            if (busy) item(key = "busy") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = c.ink, strokeWidth = 2.dp)
                    Text("  正在查账", color = c.muted, fontSize = 14.sp)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 12.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val shape = RoundedCornerShape(6.dp)
            Box(
                Modifier.weight(1f).heightIn(min = 48.dp).clip(shape).background(c.slip).border(1.dp, c.ruleStrong, shape).padding(horizontal = 14.dp, vertical = 13.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (input.isEmpty()) Text("问问你的支出", fontSize = 15.sp, color = c.muted)
                BasicTextField(input, { input = it }, maxLines = 4, textStyle = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, color = c.ink),
                    cursorBrush = SolidColor(c.ink), modifier = Modifier.fillMaxWidth())
            }
            val canSend = input.isNotBlank() && !busy
            Box(
                Modifier.size(48.dp).clip(shape).background(if (canSend) c.ink else c.ruleStrong)
                    .clickable(enabled = canSend, onClickLabel = "发送", role = Role.Button) { vm.ask(input); input = "" },
                contentAlignment = Alignment.Center,
            ) { BkIconView(BkIcon.Send, c.paper, 22.dp, 2f) }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空对话？") },
            text = { Text("只清空聊天记录，账本不受影响。") },
            confirmButton = { TextButton(onClick = { vm.clearChat(); confirmClear = false }) { Text("清空") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } },
        )
    }
}

/** 我的问题是一块墨色；助手的回答直接写在纸上，不套气泡 */
@Composable
private fun Bubble(m: ChatMessage) {
    val c = LocalBk.current
    val user = m.role == "user"
    var showSql by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
        if (m.text.isNotBlank()) {
            SelectionContainer {
                if (user) {
                    Text(
                        m.text, color = c.paper, fontSize = 15.sp, lineHeight = 22.sp,
                        modifier = Modifier.widthIn(max = 280.dp).clip(RoundedCornerShape(10.dp, 10.dp, 2.dp, 10.dp)).background(c.ink).padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                } else {
                    Text(m.text, color = if (m.isError) c.sealText else c.ink, fontSize = 15.sp, lineHeight = 26.sp)
                }
            }
        }
        m.html?.let { Spacer(Modifier.height(12.dp)); HtmlCard(it) }
        if (!user && m.sql != null) {
            LinkText(if (showSql) "收起查询" else "数字是怎么算的") { showSql = !showSql }
            if (showSql) {
                SelectionContainer {
                    Text(m.sql.orEmpty(), fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 16.sp, color = c.muted,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(c.slip).border(1.dp, c.rule, RoundedCornerShape(4.dp)).padding(10.dp))
                }
            }
        }
    }
}

/**
 * 对话里的可视化卡片：把助手生成的 HTML 渲染在一个断网的 WebView 里。
 * 卡片本身不接收触摸（否则会和对话列表的滚动打架），点一下放大后可以滚动、交互。
 */
@Composable
internal fun HtmlCard(html: String) {
    val c = LocalBk.current
    val page = remember(html, c.dark) { Agent.wrapHtml(html, c.dark) }
    var height by remember(html) { mutableIntStateOf(48) }
    var full by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(4.dp)

    Column(Modifier.fillMaxWidth().clip(shape).background(c.slip).border(1.dp, c.rule, shape)) {
        Box {
            HtmlWeb(page, Modifier.fillMaxWidth().height(height.dp)) { h -> height = h.coerceIn(48, 640) }
            Box(Modifier.matchParentSize().clickable(onClickLabel = "放大图表") { full = true })
        }
        Text("点一下放大", fontSize = 12.sp, color = c.muted, modifier = Modifier.align(Alignment.End).padding(end = 12.dp, bottom = 8.dp))
    }

    if (full) {
        Dialog(onDismissRequest = { full = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Column(Modifier.fillMaxSize().background(c.slip).systemBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("图表", Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = { full = false }) { Text("关闭", fontSize = 15.sp, color = c.ink) }
                }
                Rule()
                HtmlWeb(page, Modifier.fillMaxSize(), null)
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun HtmlWeb(page: String, modifier: Modifier, onHeight: ((Int) -> Unit)?) {
    val report by rememberUpdatedState(onHeight)
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                setBackgroundColor(0)
                settings.javaScriptEnabled = true
                // 助手生成的页面不允许访问网络和本机文件
                settings.blockNetworkLoads = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                isVerticalScrollBarEnabled = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true
                    override fun onPageFinished(view: WebView, url: String?) {
                        val measure = Runnable {
                            view.evaluateJavascript("Math.ceil(document.body.scrollHeight)") { v ->
                                v?.toDoubleOrNull()?.let { h -> if (h > 0) report?.invoke(h.toInt()) }
                            }
                        }
                        measure.run()
                        // 脚本画图可能在加载完成之后才撑开高度，再量一次
                        view.postDelayed(measure, 500)
                    }
                }
                tag = page
                loadDataWithBaseURL(null, page, "text/html", "utf-8", null)
            }
        },
        update = { w ->
            if (w.tag != page) {
                w.tag = page
                w.loadDataWithBaseURL(null, page, "text/html", "utf-8", null)
            }
        },
        onRelease = { it.destroy() },
    )
}
