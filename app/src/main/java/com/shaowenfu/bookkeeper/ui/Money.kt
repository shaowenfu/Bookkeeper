package com.shaowenfu.bookkeeper.ui

import java.math.BigDecimal

object Money {
    fun yuan(cents: Long): String = BigDecimal(cents).movePointLeft(2).setScale(2).toPlainString()

    /** 带千分位：2,000.86 */
    fun grouped(cents: Long): String {
        val neg = cents < 0
        val abs = kotlin.math.abs(cents)
        val whole = (abs / 100).toString().reversed().chunked(3).joinToString(",").reversed()
        return (if (neg) "−" else "") + whole + "." + (abs % 100).toString().padStart(2, '0')
    }

    /** 支出显示为 ¥26.00，退款和收入带 + 号 */
    fun signed(cents: Long, direction: String): String = when (direction) {
        "refund", "income" -> "+¥${yuan(cents)}"
        else -> "¥${yuan(cents)}"
    }

    fun directionLabel(d: String) = when (d) {
        "expense" -> "支出"
        "refund" -> "退款"
        "income" -> "收入"
        "transfer" -> "转账"
        "repayment" -> "还款"
        else -> d
    }
}
