package com.autojs6.studio.runtime

/**
 * 源自 Jingdou Studio 的 AutoJs6 护栏运行时底座（aj6_kit.js v1.0，严格 ES5 语法）。
 *
 * 内置真机实战护栏：
 * - 无障碍控件树优先 + 离屏包围盒校验（inScreen）
 * - bounds 中心点安全点击
 * - 遇安全验证 / 风控立即停手等待（guardRisk）
 * - 危险落地页（结算/支付/购物车/授权弹窗）自动回退（guardRisky）
 * - 倒计时归零 + 余量轮询（waitCountdown）
 */
object Aj6KitRuntime {

    /**
     * 完整运行时源码。各段按语义拆在同包的 Kit*Source.kt 里，便于单独审阅：
     * PRIM 封装层 → 核心护栏 → 验证/等待 → 并排商品 → OCR/启动/导出。
     * 每段原始字符串以换行开头，去掉后直接首尾相接，结果与拆分前逐行一致。
     */
    val SOURCE: String by lazy {
        listOf(KIT_SRC_PRIM, KIT_SRC_CORE, KIT_SRC_FLOW, KIT_SRC_PRODUCTS, KIT_SRC_TAIL)
            .joinToString("") { it.removePrefix("\n") }
    }
}
