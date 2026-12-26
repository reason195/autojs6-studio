package com.autojs6.studio.diagnose

import com.autojs6.studio.model.Block
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project

/**
 * 智能等待建议：把"动作之后 sleep 固定毫秒"换成"等目标控件出现"。
 *
 * 固定等待是脚本在不同网络/机型上点空的第一大原因；而用户往往已经在后面写了要操作的目标，
 * 目标文字就是天然的等待条件，所以这条建议完全可以本地算出来，不需要 AI，也不会改坏参数：
 * 只有「上一块是页面动作 + 下一块有明确文字选择器 + sleep 不是被跳过状态」三条同时成立才提示。
 */
object SmartWait {

    private const val SEP = "\u0001"

    /** 会改变页面的动作：只有紧跟在它们后面的固定等待才有"等页面"的意义。 */
    private val pageActions = setOf(
        "clickNode", "longClickNode", "setTextNode", "smartClick", "clickIfExists", "clickAny",
        "typeInto", "dismissPopups", "pressBack", "pressKey", "launchPackage", "launchAndWait",
        "openUrl", "swipe", "swipeUpList", "scrollNode", "kitSwipe", "kitSwipeUp", "kitBack", "moduleCall"
    )

    /** 能从参数里取到文字选择器的积木。 */
    private val selectorTypes = setOf(
        "waitText", "clickNode", "longClickNode", "existsVar", "nodeTextVar",
        "smartClick", "clickIfExists", "clickAny", "setTextNode"
    )

    /**
     * 只有"文本类"选择器才当等待条件：id/content 也能定位，但提示文案写成
     * "等「btn」出现"对用户没有意义，而且用户看不到 id 时无法判断建议是否正确。
     */
    private val textBy = setOf("text", "textContains", "desc", "descContains")

    fun issues(project: Project): List<Issue> {
        val out = mutableListOf<Issue>()
        collect(project.root.children["body"].orEmpty(), "主程序", out)
        project.modules.forEach { m ->
            collect(m.children["body"].orEmpty(), "模块「${m.name}」", out)
        }
        return out
    }

    private fun collect(list: List<Block>, scope: String, out: MutableList<Issue>) {
        list.forEachIndexed { i, block ->
            if (block.type == "sleep" && !block.disabled) {
                suggestion(list, i, scope)?.let { out += it }
            }
            block.children.values.forEach { kids -> collect(kids, scope, out) }
        }
    }

    private fun suggestion(list: List<Block>, index: Int, scope: String): Issue? {
        val sleep = list[index]
        val ms = sleep.params["ms"]?.asNumber() ?: 0.0
        if (ms < 500 || ms > 20_000) return null
        val prev = previousAction(list, index) ?: return null
        if (prev.type !in pageActions) return null
        val next = nextTarget(list, index) ?: return null
        if (next.type !in selectorTypes) return null
        if (next.params["expr"]?.asText().orEmpty().trim().isNotEmpty()) return null
        val by = next.params["by"]?.asText()?.trim().orEmpty()
        val value = next.params["value"]?.asText()?.trim().orEmpty()
        if (by !in textBy || value.isEmpty()) return null
        val timeout = ms.toLong().coerceAtLeast(3000).coerceAtMost(15_000)
        val waitText = if (timeout % 1000L == 0L) "${timeout / 1000} 秒" else "${timeout} 毫秒"
        return Issue(
            level = Level.WARN,
            title = "第 ${index + 1} 块固定等待 ${ms.toLong()}ms，可以改成等「$value」出现",
            hint = "动作之后用固定等待，页面慢时会点空、页面快时白等。改成等「$value」出现，" +
                "最多 $waitText，控件一出现就继续。",
            loc = "$scope · 第 ${index + 1} 块",
            blockId = sleep.id,
            ruleId = "fixed_sleep_after_action",
            plainReason = "换成按页面状态等待，脚本在不同网速下都更稳。",
            quickFix = QuickFix(
                kind = QuickFixKind.SLEEP_TO_WAIT,
                label = "改成等待「$value」出现",
                targetBlockId = sleep.id,
                detail = by + SEP + value + SEP + timeout
            )
        )
    }

    /** 跳过注释/被跳过积木的前一个动作。 */
    private fun previousAction(list: List<Block>, index: Int): Block? {
        for (i in index - 1 downTo 0) {
            val b = list[i]
            if (b.type == "comment" || b.disabled) continue
            return b
        }
        return null
    }

    /** 跳过注释/被跳过积木的下一个操作目标。 */
    private fun nextTarget(list: List<Block>, index: Int): Block? {
        for (i in index + 1 until list.size) {
            val b = list[i]
            if (b.type == "comment" || b.disabled) continue
            return b
        }
        return null
    }

    /** 把 sleep 换成 waitText；参数只来自这条建议，别的积木不动。 */
    fun apply(project: Project, blockId: String, detail: String): Project? {
        val parts = detail.split(SEP)
        if (parts.size < 3) return null
        val by = parts[0].trim()
        val value = parts[1]
        val timeout = parts[2].toDoubleOrNull() ?: return null
        if (by !in textBy || value.isEmpty()) return null
        val params = mapOf(
            "by" to ParamValue.Text(by),
            "value" to ParamValue.Text(value),
            "timeout" to ParamValue.Num(timeout)
        )
        var changed = false
        fun patchList(list: List<Block>): List<Block> = list.map { b ->
            if (b.id == blockId) {
                changed = true
                if (b.type == "sleep") b.copy(type = "waitText", params = params) else b
            } else {
                b.copy(children = b.children.mapValues { (_, kids) -> patchList(kids) })
            }
        }
        val root = project.root.copy(children = project.root.children.mapValues { (_, kids) -> patchList(kids) })
        val modules = project.modules.map { m ->
            m.copy(children = m.children.mapValues { (_, kids) -> patchList(kids) })
        }
        if (!changed) return null
        return project.copy(root = root, modules = modules)
    }
}
