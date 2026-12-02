package com.shaowenfu.bookkeeper.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp

/** 自己画的线条图标，都画在 22×22 的格子里，粗细一致 */
internal enum class BkIcon { Overview, Ledger, Chat, Me, Receipt, Photos, Pen, Back, Send, Search }

@Composable
internal fun BkIconView(icon: BkIcon, color: Color, size: Dp, strokeWidth: Float = 1.6f) {
    Canvas(Modifier.size(size)) {
        val u = this.size.width / 22f
        val stroke = Stroke(width = strokeWidth * u, cap = StrokeCap.Butt, join = StrokeJoin.Miter)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(color, Offset(x1 * u, y1 * u), Offset(x2 * u, y2 * u), strokeWidth * u)
        fun path(vararg pts: Float, close: Boolean = false) {
            val p = Path()
            p.moveTo(pts[0] * u, pts[1] * u)
            var i = 2
            while (i < pts.size) { p.lineTo(pts[i] * u, pts[i + 1] * u); i += 2 }
            if (close) p.close()
            drawPath(p, color, style = stroke)
        }
        when (icon) {
            BkIcon.Overview -> { line(3f, 19f, 3f, 9f); line(9f, 19f, 9f, 3f); line(15f, 19f, 15f, 12f); line(1f, 19f, 21f, 19f) }
            BkIcon.Ledger -> { rect(color, 3f, 2f, 16f, 18f, u, stroke); line(8f, 2f, 8f, 20f); line(11f, 7f, 16f, 7f); line(11f, 11f, 16f, 11f); line(11f, 15f, 16f, 15f) }
            BkIcon.Chat -> path(3f, 4f, 19f, 4f, 19f, 15f, 9f, 15f, 5f, 19f, 5f, 15f, 3f, 15f, close = true)
            BkIcon.Me -> {
                drawCircle(color, 4f * u, Offset(11f * u, 8f * u), style = stroke)
                val p = Path().apply { moveTo(3f * u, 20f * u); cubicTo(4f * u, 16f * u, 7f * u, 14f * u, 11f * u, 14f * u); cubicTo(15f * u, 14f * u, 18f * u, 16f * u, 19f * u, 20f * u) }
                drawPath(p, color, style = stroke)
            }
            BkIcon.Receipt -> {
                path(5.5f, 2f, 16.5f, 2f, 16.5f, 20f, 14.3f, 18.3f, 12.6f, 20f, 11f, 18.3f, 9.4f, 20f, 7.7f, 18.3f, 5.5f, 20f, close = true)
                line(8.3f, 6.6f, 13.7f, 6.6f); line(8.3f, 10f, 13.7f, 10f); line(8.3f, 13.2f, 11.5f, 13.2f)
            }
            BkIcon.Photos -> { rect(color, 3.3f, 4.4f, 13.2f, 13.2f, u, stroke); path(6f, 2.2f, 18.7f, 2.2f, 18.7f, 14.8f); path(3.3f, 14.3f, 7.7f, 9.9f, 11f, 13.2f, 13.2f, 11f, 16.5f, 14.3f) }
            BkIcon.Pen -> { path(4.4f, 17.6f, 6f, 12.6f, 15.4f, 3.3f, 18.7f, 6.6f, 9.3f, 16f, close = true); line(13.2f, 5.5f, 16.5f, 8.8f); line(3.3f, 19.8f, 18.7f, 19.8f) }
            BkIcon.Back -> path(13.5f, 4f, 6.5f, 11f, 13.5f, 18f)
            BkIcon.Send -> { line(11f, 18f, 11f, 4.5f); path(5.5f, 10f, 11f, 4.5f, 16.5f, 10f) }
            BkIcon.Search -> { drawCircle(color, 6f * u, Offset(9.5f * u, 9.5f * u), style = stroke); line(14f, 14f, 19f, 19f) }
        }
    }
}

private fun DrawScope.rect(color: Color, x: Float, y: Float, w: Float, h: Float, u: Float, stroke: Stroke) {
    drawRect(color, Offset(x * u, y * u), Size(w * u, h * u), style = stroke)
}
