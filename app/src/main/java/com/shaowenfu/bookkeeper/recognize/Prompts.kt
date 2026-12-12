package com.shaowenfu.bookkeeper.recognize

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Prompts {
    val CATEGORIES = listOf(
        "餐饮", "交通", "日用购物", "数码与软件订阅", "学习与科研", "运动",
        "社交与礼物", "住房与生活缴费", "医疗", "娱乐", "其他",
    )

    val SYSTEM = """
你是一个记账助手。输入是一部 Android 手机屏幕的截图，有时附带从屏幕读到的文字。页面通常是支付成功页、订单详情、账单列表、银行交易明细或小票。
只提取屏幕上明确出现的信息，不要猜测、补全或编造。屏幕上没有的字段填 null。

只输出一个 JSON 对象：
{
  "page_type": "pay_success | order_detail | bill_list | bank_detail | receipt | other",
  "app": "微信 | 支付宝 | 美团 | 抖音 | 京东 | 小红书 | 淘宝 | 饿了么 | 拼多多 | 中国银行 | 其他",
  "transactions": [
    {
      "amount": "38.00",
      "direction": "expense | refund | income | transfer | repayment",
      "merchant": "收款方或店铺名",
      "channel": "支付渠道，如 微信支付、支付宝、美团月付、抖音月付",
      "funding": "付款方式，统一用中文，如 中国银行储蓄卡、零钱、余额、花呗；不要输出卡号。BOC Debit Card 写成 中国银行储蓄卡",
      "time": "YYYY-MM-DD HH:mm",
      "category": "${CATEGORIES.joinToString(" | ")}",
      "items": [{"name": "商品名", "qty": 1, "amount": "12.00"}],
      "is_auto_debit": false,
      "confidence": 0.9
    }
  ],
  "notes": "看不清或不确定的地方，没有就填空字符串"
}

规则：
- amount 是实际支付或退款的金额，字符串，两位小数，不带货币符号和正负号。原价、优惠券面额、余额、积分都不是 amount。
- time 是交易时间，换算成 YYYY-MM-DD HH:mm。“今天”“昨天”、只有月日没有年份的，按输入里给出的当前时间推算。屏幕上没有交易时间就填 null，不要用状态栏的时钟。
- 账单列表、交易明细要逐行输出每一笔，按屏幕从上到下的顺序。
- items 只填屏幕上逐行列出的商品或费用（含打包费、配送费）；优惠、满减、红包、免单这类减免行的 amount 用负数，如 "-3.00"。屏幕上没有商品明细就填空数组，不要把商户名当商品。
- 小票、订单详情要把每一行商品都列全，名称照抄，不要合并或省略。
- merchant 被弹窗或通知横幅挡住、看不全时，confidence 不要高于 0.7，并在 notes 里说明。
- 广告、推荐商品、“猜你喜欢”不是交易。
- 自动续费、代扣、月付扣款、自动还款标 is_auto_debit = true。月付或信用账单的还款用 direction = repayment。
- category 按买的东西选；看不出来选“其他”。饭卡、校园卡、食堂充值选“餐饮”；话费、电费、水费、燃气、宽带选“住房与生活缴费”。
- 订单详情页文字很多（物流、售后、推荐），只看实付款、店铺名、商品行和下单 / 付款时间，其余忽略。
- 屏幕上没有任何交易时，transactions 为空数组。
- 多张图片是同一张长截图从上到下切开的片段，相邻片段有重叠，重叠部分的同一笔只输出一次。
""".trimIndent()

    private val appNames = mapOf(
        "com.tencent.mm" to "微信",
        "com.eg.android.AlipayGphone" to "支付宝",
        "com.sankuai.meituan" to "美团",
        "com.sankuai.meituan.takeoutnew" to "美团外卖",
        "com.ss.android.ugc.aweme" to "抖音",
        "com.jingdong.app.mall" to "京东",
        "com.xingin.xhs" to "小红书",
        "com.taobao.taobao" to "淘宝",
        "me.ele" to "饿了么",
        "com.xunmeng.pinduoduo" to "拼多多",
        "com.chinamworld.bocmbci" to "中国银行",
        "com.taobao.idlefish" to "闲鱼",
        "com.autonavi.minimap" to "高德地图",
        "com.sdu.didi.psnger" to "滴滴出行",
        "com.dianping.v1" to "大众点评",
        "com.wudaokou.hippo" to "盒马",
    )

    fun appName(pkg: String?): String? = pkg?.let { appNames[it] }

    /** 拍商品：照片里是买到的东西本身，不是小票。只要认出是什么 */
    const val PRODUCT_HINT = "这是用户拍的商品实物照片，不是小票，也不是付款页。请认出照片里买的是什么：" +
        "transactions 只输出一笔，amount 填 null，merchant 填 null；items 里每种商品一行，name 写看得清的 品牌 + 品名 + 规格（如 “农夫山泉 饮用天然水 550ml”），" +
        "认不出品牌就写通用名（如 “红富士苹果”）；qty 是照片里同一种商品的件数；只有价签上清楚写着价格时才填 amount，否则 null。category 按商品选。"

    fun user(createdAt: Long, packageName: String?, imageParts: Int, maskedText: String?, receipt: Boolean = false, product: Boolean = false): String = buildString {
        if (product) append(PRODUCT_HINT)
        else if (receipt) append("这是一张购物小票或订单明细的照片 / 截图，重点是把每一行商品（名称、数量、金额）列全。")
        append("当前时间：").append(SimpleDateFormat("yyyy-MM-dd HH:mm EEEE", Locale.CHINA).format(Date(createdAt))).append("。")
        if (packageName != null) {
            append("截图时的前台 App：").append(appName(packageName) ?: packageName).append("（").append(packageName).append("）。")
        }
        when {
            imageParts == 1 -> append("附一张截图。")
            imageParts > 1 -> append("附同一张长截图从上到下切成的 ").append(imageParts).append(" 段。")
        }
        if (!maskedText.isNullOrBlank()) {
            append("\n\n下面是用无障碍服务从屏幕读到的文字，按位置从上到下排列，可用来核对数字：\n")
            append(maskedText)
        }
    }
}
