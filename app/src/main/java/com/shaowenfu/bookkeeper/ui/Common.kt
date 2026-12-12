@file:OptIn(ExperimentalLayoutApi::class)

package com.shaowenfu.bookkeeper.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shaowenfu.bookkeeper.capture.ScreenReaderService
import com.shaowenfu.bookkeeper.data.RawEvent
import com.shaowenfu.bookkeeper.data.Tx
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.roundToInt

internal val dayFmt = SimpleDateFormat("M月d日 EEE", Locale.CHINA)
internal val timeFmt = SimpleDateFormat("HH:mm", Locale.CHINA)
internal val shortFmt = SimpleDateFormat("M月d日 EEE HH:mm", Locale.CHINA)
internal val fullFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)

internal fun sourceLabel(s: String) = when (s) {
    ScreenReaderService.TRIGGER_SHORTCUT -> "音量键"
    ScreenReaderService.TRIGGER_AUTO_WAKE -> "唤醒自动识别"
    ScreenReaderService.TRIGGER_TILE -> "磁贴"
    "share" -> "分享"
    "gallery" -> "相册"
    "receipt_camera" -> "拍小票"
    "receipt_gallery" -> "相册小票"
    "product_camera" -> "拍商品"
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
    else -> "没盖章"
}

/** 分类的代表色：概览的占比条和图例用同一套，彼此明度不同，不只靠色相区分 */
internal fun categoryColor(c: String?): Color = when (c) {
    "餐饮" -> Color(0xFFB8862B)
    "交通" -> Color(0xFF8C968F)
    "日用购物" -> Color(0xFF3F7A5E)
    "数码与软件订阅" -> Color(0xFF7A4B6A)
    "学习与科研" -> Color(0xFF2F7F8A)
    "运动" -> Color(0xFF6E8F3A)
    "社交与礼物" -> Color(0xFFA8527A)
    "住房与生活缴费" -> Color(0xFF7C6A4E)
    "医疗" -> Color(0xFFB0574B)
    "娱乐" -> Color(0xFF9A7BC0)
    else -> Color(0xFF4C6E94)
}

/** 净支出：支出减退款，其余方向不算 */
internal fun net(list: List<Tx>): Long = list.sumOf {
    when (it.direction) {
        "expense" -> it.amountCents
        "refund" -> -it.amountCents
        else -> 0L
    }
}

/** 页面标题 */
@Composable
internal fun ScreenTitle(title: String, subtitle: String? = null, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            if (subtitle != null) Text(subtitle, fontSize = 13.sp, color = LocalBk.current.muted)
        }
        action?.invoke()
    }
}

/** 数字：金额、日期、计数都用窄体数字字 */
@Composable
internal fun NumText(text: String, size: TextUnit, modifier: Modifier = Modifier, weight: FontWeight = FontWeight.SemiBold, color: Color = Color.Unspecified) {
    Text(text, modifier, fontFamily = Num, fontSize = size, fontWeight = weight, color = color, maxLines = 1, softWrap = false)
}

/** 记账里“总计”下面的红色双线 */
@Composable
internal fun TotalRule(modifier: Modifier = Modifier) {
    val seal = LocalBk.current.seal
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Box(Modifier.fillMaxWidth().height(1.5.dp).background(seal))
        Box(Modifier.fillMaxWidth().height(1.5.dp).background(seal))
    }
}

@Composable
internal fun Rule(strong: Boolean = false) {
    val c = LocalBk.current
    Box(Modifier.fillMaxWidth().height(1.dp).background(if (strong) c.ruleStrong else c.rule))
}

/**
 * 印章。整套界面里唯一“用力”的地方：
 * 不必要 = 实心朱红；可选 = 朱红框；必要 = 蓝墨水框（最安静）。
 */
@Composable
internal fun Stamp(necessity: String, modifier: Modifier = Modifier, size: TextUnit = 15.sp, rotation: Float = -5f) {
    val c = LocalBk.current
    val border = if (size.value >= 24f) 3.dp else 2.dp
    val shape = RoundedCornerShape(if (size.value >= 24f) 8.dp else 5.dp)
    val (fg, bg, line) = when (necessity) {
        Tx.WASTE -> Triple(c.slip, c.seal, c.seal)
        Tx.WANT -> Triple(c.seal, Color.Transparent, c.seal)
        else -> Triple(c.inkBlue, Color.Transparent, c.inkBlue)
    }
    Text(
        necessityLabel(necessity), color = fg, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Black,
        fontSize = size, letterSpacing = (size.value / 12f).sp, maxLines = 1, softWrap = false,
        modifier = modifier.rotate(rotation).clip(shape).background(bg).border(border, line, shape)
            .padding(horizontal = (size.value * 0.42f).dp, vertical = (size.value * 0.12f).dp),
    )
}

/** 小票的锯齿边：上下两条撕口 */
internal object SlipShape : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val tooth = with(density) { 12.dp.toPx() }
        val depth = with(density) { SLIP_TEETH.toPx() }
        val n = (size.width / tooth).roundToInt().coerceAtLeast(1)
        val w = size.width / n
        val p = Path().apply {
            moveTo(0f, depth)
            for (i in 0 until n) { lineTo(w * i + w / 2, 0f); lineTo(w * (i + 1), depth) }
            lineTo(size.width, size.height - depth)
            for (i in n - 1 downTo 0) { lineTo(w * i + w / 2, size.height); lineTo(w * i, size.height - depth) }
            close()
        }
        return Outline.Generic(p)
    }
}

internal val SLIP_TEETH: Dp = 7.dp

/** 普通的内容块：一张白一点的纸，细线描边 */
@Composable
internal fun BkCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalBk.current
    val shape = RoundedCornerShape(4.dp)
    val m = modifier.fillMaxWidth().clip(shape).background(c.slip).border(1.dp, c.rule, shape)
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }
        .padding(16.dp)
    Column(m, content = content)
}

/** 主按钮：墨色实心 */
@Composable
internal fun InkButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    Button(onClick, modifier.heightIn(min = 48.dp), enabled = enabled, shape = RoundedCornerShape(6.dp), content = content)
}

/** 次按钮：墨线描边 */
@Composable
internal fun LineButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    OutlinedButton(
        onClick, modifier.heightIn(min = 48.dp), enabled = enabled, shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, if (enabled) LocalBk.current.ink else LocalBk.current.ruleStrong), content = content,
    )
}

/** 文字链接 */
@Composable
internal fun LinkText(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Text(
        text, color = LocalBk.current.inkBlue, fontSize = 14.sp, fontWeight = FontWeight.Medium,
        modifier = modifier.clip(RoundedCornerShape(4.dp)).clickable(onClick = onClick).padding(vertical = 12.dp),
    )
}

/** 筛选标签：选中是墨色实心 */
@Composable
internal fun Tag(text: String, selected: Boolean, onClick: () -> Unit) {
    val c = LocalBk.current
    val shape = RoundedCornerShape(6.dp)
    Text(
        text, fontSize = 14.sp, fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
        color = if (selected) c.paper else c.ink, maxLines = 1, softWrap = false,
        modifier = Modifier.clip(shape).background(if (selected) c.ink else Color.Transparent)
            .border(1.dp, if (selected) c.ink else c.ruleStrong, shape).clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
    )
}
