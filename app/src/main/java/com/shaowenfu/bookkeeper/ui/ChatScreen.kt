package com.shaowenfu.bookkeeper.ui

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Send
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
    "这个月钱都花在哪了？画个图",
    "哪些开销可以省？给我具体建议",
    "最近 7 天每天花了多少",
    "我在哪些商户花得最多",
    "餐饮里外卖、食堂、饮品各占多少",
)

@Composable
internal fun ChatScreen(vm: MainViewModel, nav: NavState) {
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
        Box(Modifier.padding(horizontal = 16.dp)) {
            ScreenTitle("助手", "问任何和支出有关的问题，数字都从你的账本里算") {
                if (messages.isNotEmpty()) TextButton(onClick = { confirmClear = true }) { Text("清空") }
            }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(), state = listState,
            contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (messages.isEmpty() && !busy) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("可以这样问：", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        SUGGESTIONS.forEach { s ->
                            Text(
                                s,
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow)
                                    .clickable { vm.ask(s) }.padding(horizontal = 14.dp, vertical = 12.dp),
                            )
                        }
                        Text("助手会先在本地账本里查询，再把查到的那部分数据发给 DeepSeek 做解释和画图。",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            items(messages, key = { it.id }) { m -> Bubble(m) }
            if (busy) item(key = "busy") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text("  正在查账…", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
            OutlinedTextField(
                input, { input = it }, placeholder = { Text("问问你的支出…") }, maxLines = 4,
                modifier = Modifier.weight(1f), shape = RoundedCornerShape(24.dp),
            )
            IconButton(enabled = input.isNotBlank() && !busy, onClick = { vm.ask(input); input = "" }) {
                Icon(Icons.Filled.Send, contentDescription = "发送",
                    tint = if (input.isNotBlank() && !busy) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
            }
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

@Composable
private fun Bubble(m: ChatMessage) {
    val user = m.role == "user"
    var showSql by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
        if (m.text.isNotBlank()) {
            SelectionContainer {
                Text(
                    m.text,
                    color = when {
                        m.isError -> MaterialTheme.colorScheme.error
                        user -> MaterialTheme.colorScheme.onPrimary
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.widthIn(max = 320.dp).clip(RoundedCornerShape(16.dp))
                        .background(if (user) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }
        m.html?.let { Spacer(Modifier.height(8.dp)); HtmlCard(it) }
        if (!user && m.sql != null) {
            Text(
                if (showSql) "收起查询" else "数字是怎么算的",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clickable { showSql = !showSql }.padding(horizontal = 6.dp, vertical = 6.dp),
            )
            if (showSql) {
                SelectionContainer {
                    Text(m.sql.orEmpty(), fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(10.dp))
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
    val dark = isSystemInDarkTheme()
    val page = remember(html, dark) { Agent.wrapHtml(html, dark) }
    var height by remember(html) { mutableIntStateOf(48) }
    var full by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Box {
            HtmlWeb(page, Modifier.fillMaxWidth().height(height.dp)) { h -> height = h.coerceIn(48, 640) }
            Box(Modifier.matchParentSize().clickable { full = true })
        }
        Text("点击放大", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.End).padding(end = 12.dp, bottom = 8.dp))
    }

    if (full) {
        Dialog(onDismissRequest = { full = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize().systemBarsPadding(), color = MaterialTheme.colorScheme.background) {
                Column {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("图表", Modifier.weight(1f).padding(start = 8.dp), fontWeight = FontWeight.SemiBold)
                        TextButton(onClick = { full = false }) { Text("关闭") }
                    }
                    HtmlWeb(page, Modifier.fillMaxSize(), null)
                }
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
