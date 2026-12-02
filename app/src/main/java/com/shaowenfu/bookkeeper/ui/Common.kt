@file:OptIn(ExperimentalLayoutApi::class)

package com.shaowenfu.bookkeeper.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shaowenfu.bookkeeper.capture.ScreenReaderService
import com.shaowenfu.bookkeeper.data.RawEvent
import com.shaowenfu.bookkeeper.data.Tx
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal val dayFmt = SimpleDateFormat("M月d日 EEE", Locale.CHINA)
internal val timeFmt = SimpleDateFormat("HH:mm", Locale.CHINA)
internal val shortFmt = SimpleDateFormat("M月d日 HH:mm", Locale.CHINA)
internal val fullFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)

internal val Green = Color(0xFF2E7D32)

internal fun sourceLabel(s: String) = when (s) {
    ScreenReaderService.TRIGGER_SHORTCUT -> "音量键"
    ScreenReaderService.TRIGGER_AUTO_WAKE -> "唤醒自动识别"
    ScreenReaderService.TRIGGER_TILE -> "磁贴"
    "share" -> "分享"
    "gallery" -> "相册"
    "receipt_camera" -> "拍小票"
    "receipt_gallery" -> "相册小票"
    else -> s
}

internal fun statusLabel(e: RawEvent) = when (e.status) {
    RawEvent.STATUS_PENDING -> if (e.attempts == 0) "等待识别" else "等待重试"
    RawEvent.STATUS_DONE -> "已入账"
    RawEvent.STATUS_NO_TX -> "没有付款信息"
    RawEvent.STATUS_FAILED -> if (e.attempts >= RawEvent.MAX_ATTEMPTS) "失败" else "失败，稍后重试（${e.attempts}/${RawEvent.MAX_ATTEMPTS}）"
    else -> e.status
}

internal fun necessityLabel(n: String?) = when (n) {
    Tx.NEED -> "必要"
    Tx.WANT -> "可选"
    Tx.WASTE -> "不必要"
    else -> "未标记"
}

/** 分类的代表色：首页占比条和账本里的小圆点用同一套 */
internal fun categoryColor(c: String?): Color = when (c) {
    "餐饮" -> Color(0xFFE08A3C)
    "交通" -> Color(0xFF3F7FD9)
    "日用购物" -> Color(0xFF1F8A5B)
    "数码与软件订阅" -> Color(0xFF7A5BD0)
    "学习与科研" -> Color(0xFF2A9DA8)
    "运动" -> Color(0xFF5BA838)
    "社交与礼物" -> Color(0xFFD45C8C)
    "住房与生活缴费" -> Color(0xFF8A6E4B)
    "医疗" -> Color(0xFFD04F4F)
    "娱乐" -> Color(0xFFB59A16)
    else -> Color(0xFF8A938C)
}

/** 净支出：支出减退款，其余方向不算 */
internal fun net(list: List<Tx>): Long = list.sumOf {
    when (it.direction) {
        "expense" -> it.amountCents
        "refund" -> -it.amountCents
        else -> 0L
    }
}

@Composable
internal fun ScreenTitle(title: String, subtitle: String? = null, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        action?.invoke()
    }
}

@Composable
internal fun BkCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val m = modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
        .background(MaterialTheme.colorScheme.surfaceContainerLow)
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }
        .padding(16.dp)
    Column(m, content = content)
}

/** 进度 / 占比条 */
@Composable
internal fun Bar(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    Box(modifier.height(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).clip(CircleShape).background(color))
    }
}

@Composable
internal fun Pill(text: String, color: Color) {
    Text(
        text, color = color, fontSize = 11.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(color.copy(alpha = 0.12f)).padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

@Composable
internal fun TxRow(t: Tx, hasItems: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(categoryColor(t.category)))
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(t.merchant ?: t.app ?: "未知商户", fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(
                    t.category, timeFmt.format(Date(t.occurredAt)), t.app?.takeIf { it != t.merchant },
                    if (t.direction != "expense") Money.directionLabel(t.direction) else null,
                    if (t.isAutoDebit) "自动扣费" else null,
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (t.needsReview) Pill("待核对", MaterialTheme.colorScheme.error)
                if (hasItems) Pill("有明细", MaterialTheme.colorScheme.primary)
                when (t.necessity) {
                    Tx.WASTE -> Pill("不必要", MaterialTheme.colorScheme.tertiary)
                    Tx.WANT -> Pill("可选", MaterialTheme.colorScheme.secondary)
                    else -> {}
                }
            }
        }
        Text(
            Money.signed(t.amountCents, t.direction), fontWeight = FontWeight.SemiBold, fontSize = 16.sp,
            color = if (t.direction == "refund" || t.direction == "income") Green else Color.Unspecified,
        )
    }
}
