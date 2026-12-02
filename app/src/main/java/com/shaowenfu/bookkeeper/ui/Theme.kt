package com.shaowenfu.bookkeeper.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.shaowenfu.bookkeeper.R

/**
 * 视觉语言：账本纸 + 印章。
 * 淡青色的纸、蓝黑墨水的字、窄体数字；朱红只留给“判断”——印章和总计下面的双线。
 */
data class BkColors(
    /** 账本纸：页面底色 */
    val paper: Color,
    /** 小票纸：比账本纸更白，浮在上面的东西用它 */
    val slip: Color,
    /** 蓝黑墨水：正文和主按钮 */
    val ink: Color,
    /** 稍浅的蓝墨水：链接、“必要”章 */
    val inkBlue: Color,
    /** 次要文字 */
    val muted: Color,
    /** 账本的格线 */
    val rule: Color,
    /** 表头、输入框的深一点的线 */
    val ruleStrong: Color,
    /** 朱红印泥 */
    val seal: Color,
    /** 印章文字压在纸上时用的深一点的红，保证对比度 */
    val sealText: Color,
    /** 省下来的、对上了的 */
    val green: Color,
    val dark: Boolean,
)

private val LightBk = BkColors(
    paper = Color(0xFFEEF2EE), slip = Color(0xFFFBFCFA), ink = Color(0xFF1B2B3A), inkBlue = Color(0xFF23415F),
    muted = Color(0xFF4A5B57), rule = Color(0xFFC9D8D0), ruleStrong = Color(0xFF9FB5AB),
    seal = Color(0xFFC8372D), sealText = Color(0xFFA82A22), green = Color(0xFF3F7A5E), dark = false,
)

private val DarkBk = BkColors(
    paper = Color(0xFF121A1C), slip = Color(0xFF1C2628), ink = Color(0xFFE4EAE6), inkBlue = Color(0xFFA5C2E0),
    muted = Color(0xFF9DADA7), rule = Color(0xFF2B3A38), ruleStrong = Color(0xFF465955),
    seal = Color(0xFFE2594D), sealText = Color(0xFFF07B70), green = Color(0xFF7FC3A2), dark = true,
)

val LocalBk = staticCompositionLocalOf { LightBk }

/** 数字专用的窄体字（Bricolage Grotesque，宽度 75）。金额是这个 App 里最重要的内容，给它单独的字 */
val Num = FontFamily(
    Font(R.font.bricolage_medium, FontWeight.Medium),
    Font(R.font.bricolage_semibold, FontWeight.SemiBold),
)

@Composable
fun BkTheme(content: @Composable () -> Unit) {
    val c = if (isSystemInDarkTheme()) DarkBk else LightBk
    val scheme = if (c.dark) {
        darkColorScheme(
            primary = c.ink, onPrimary = c.paper, primaryContainer = c.rule, onPrimaryContainer = c.ink,
            secondary = c.inkBlue, onSecondary = c.paper, secondaryContainer = c.rule, onSecondaryContainer = c.ink,
            tertiary = c.seal, onTertiary = c.paper, tertiaryContainer = c.rule, onTertiaryContainer = c.ink,
            background = c.paper, onBackground = c.ink, surface = c.paper, onSurface = c.ink,
            surfaceVariant = c.rule, onSurfaceVariant = c.muted,
            surfaceContainerLowest = c.paper, surfaceContainerLow = c.slip, surfaceContainer = c.slip,
            surfaceContainerHigh = c.slip, surfaceContainerHighest = c.rule,
            outline = c.ruleStrong, outlineVariant = c.rule, error = c.sealText, onError = c.paper,
        )
    } else {
        lightColorScheme(
            primary = c.ink, onPrimary = c.paper, primaryContainer = c.rule, onPrimaryContainer = c.ink,
            secondary = c.inkBlue, onSecondary = c.paper, secondaryContainer = c.rule, onSecondaryContainer = c.ink,
            tertiary = c.seal, onTertiary = c.paper, tertiaryContainer = c.rule, onTertiaryContainer = c.ink,
            background = c.paper, onBackground = c.ink, surface = c.paper, onSurface = c.ink,
            surfaceVariant = c.rule, onSurfaceVariant = c.muted,
            surfaceContainerLowest = c.slip, surfaceContainerLow = c.slip, surfaceContainer = c.slip,
            surfaceContainerHigh = c.slip, surfaceContainerHighest = c.rule,
            outline = c.ruleStrong, outlineVariant = c.rule, error = c.sealText, onError = c.paper,
        )
    }
    // 圆角很小：纸、票据、印章都是方的
    val shapes = Shapes(
        extraSmall = RoundedCornerShape(4.dp), small = RoundedCornerShape(6.dp), medium = RoundedCornerShape(6.dp),
        large = RoundedCornerShape(10.dp), extraLarge = RoundedCornerShape(14.dp),
    )
    CompositionLocalProvider(LocalBk provides c) {
        MaterialTheme(colorScheme = scheme, shapes = shapes, content = content)
    }
}
