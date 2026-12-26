package com.autojs6.studio.catalog

/** 本地检索，别名只推荐积木，绝不修改参数或执行动作。 */
internal object BlockSearch {
    private val aliases = mapOf(
        "sleep" to "等一下 等一会 延时 延迟 暂停几秒 休眠",
        "waitText" to "找按钮 找文字 等按钮出现 等加载完成 等待加载完成",
        "waitForStable" to "等页面稳定 等加载完成 等待加载完成",
        "expectText" to "成功条件 确认成功 检查结果 看看成功没 校验",
        "clickNode" to "点一下 点按钮 点击文字 按文字点击",
        "smartClick" to "找按钮 点一下 智能点击",
        "clickIfExists" to "如果有就点 有就点 找到就点 存在时点击",
        "launchAndWait" to "打开应用 打开软件 打开app 启动程序",
        "launchPackage" to "打开应用 打开软件 打开app 按包名启动",
        "forRange" to "重复几次 重复执行 循环执行",
        "whileGuard" to "一直执行 一直循环 条件循环 反复执行",
        "retry" to "出错了再试 失败重试 再试一次",
        "swipeUpList" to "向上滑 往上滑 上滑 翻页",
        "swipe" to "划屏 滑屏 向下滑 往下滑",
        "typeInto" to "输入文字 填表 填写文本",
        "dismissPopups" to "关闭弹窗 关弹窗",
        "toast" to "提示消息 弹出提示 弹窗提示",
        "log" to "打印日志 输出日志 调试输出",
        "longClickNode" to "按住 长按按钮",
        "tryCatch" to "错误处理 异常处理 出错怎么办"
    )

    private val index by lazy {
        Catalog.all().associate { def ->
            def.type to listOf(
                def.name, Catalog.cleanName(def), def.type, aliases[def.type].orEmpty()
            ).joinToString(" ").lowercase()
        }
    }

    fun matches(def: BlockDef, query: String): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return true
        if (q in index[def.type].orEmpty()) return true
        return q.length >= 2 && Friendly.describe(def.type).contains(q, ignoreCase = true)
    }
}
