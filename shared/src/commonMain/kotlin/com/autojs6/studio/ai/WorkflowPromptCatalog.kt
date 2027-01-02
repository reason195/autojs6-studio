package com.autojs6.studio.ai

import com.autojs6.studio.catalog.Catalog

/**
 * 工作流生成 Prompt 中「首选 AutoJs6 6.8.1 原生积木白名单」的单一来源构造器。
 *
 * 直接从 [Catalog] 读取每个积木已注册的参数键与子槽位，杜绝 Prompt 里的积木名/参数名
 * 与实际积木目录漂移；任意一项在 Catalog 中缺失时会在加载阶段立刻暴露。
 */
internal object WorkflowPromptCatalog {
    val PREFERRED_NATIVE_BLOCK_TYPES: List<String> = listOf(
        "autoWait",
        "launchAndWait",
        "openUrl",
        "dismissPopups",
        "smartClick",
        "clickIfExists",
        "clickAny",
        "scrollUntil",
        "typeInto",
        "waitForStable",
        "waitForGone",
        "backUntil",
        "backToApp",
        "toggleNode",
        "selectClick",
        "clickNode",
        "longClickNode",
        "setTextNode",
        "waitText",
        "coordClick",
        "swipe",
        "swipeUpList",
        "pressBack",
        "pressHome",
        "sleep",
        "toast",
        "log",
        "forRange",
        "flowWhenPresent",
        "flowRepeatUntil",
        "ocrSelect",
        "httpGet",
        "moduleCall"
    )

    /** 构造给大模型的积木签名清单，格式如 `launchAndWait(pkg,timeout,bringToFront), forRange(var,times)+children`。 */
    fun buildWhitelistClause(): String = PREFERRED_NATIVE_BLOCK_TYPES.joinToString(", ") { type ->
        val def = checkNotNull(Catalog.byType(type)) {
            "WorkflowPromptCatalog 引用的积木类型不存在于 Catalog：$type"
        }
        val params = def.params.joinToString(",") { it.key }
        val base = if (params.isEmpty()) type else "$type($params)"
        if (def.slots.isNotEmpty()) "$base+children" else base
    }
}
