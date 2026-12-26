package com.autojs6.studio.outline

import com.autojs6.studio.catalog.BlockDef
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.Scope
import com.autojs6.studio.model.TreeOps
import com.autojs6.studio.ui.canvas.formatBlockSummary

/**
 * 流程大纲里的一行。
 *
 * 只用于显示与跳转：折叠状态存在本机界面里（[OutlineUi]，见 UI 层），
 * 不写进项目文件，也不影响生成的脚本与撤销栈。
 */
data class OutlineRow(
    val id: String,
    /** 缩进层级：作用域顶层为 0，容器里的积木 +1。 */
    val depth: Int,
    /** 积木的中文名（来自分类目录）；未知类型退化为 type。 */
    val title: String,
    /** 一行参数摘要（取前两条，过长截断），便于不开画布也能认出这一步在干什么。 */
    val detail: String,
    /** 非 body 槽位的标签（「否则」「失败时」…）；body 槽位为空串。 */
    val slotLabel: String,
    val childCount: Int,
    val folded: Boolean,
    val disabled: Boolean,
    val index: Int,
    val siblings: Int
) {
    val container: Boolean get() = childCount > 0

    /** 能否上移 / 下移：同级内换位，第一个不能上移、最后一个不能下移。 */
    val canMoveUp: Boolean get() = index > 0
    val canMoveDown: Boolean get() = index < siblings - 1
}

/**
 * 把当前作用域（主程序或某个模块）展开成大纲行。
 *
 * 为什么不复用画布的渲染逻辑：画布是一个 LazyColumn 里的嵌套卡片，要拿"整棵树的顺序"
 * 得把每张卡片都组合一遍；大纲只需要 id/标题/摘要，遍历一遍模型即可，也就能单测。
 */
object Outline {

    fun scopeBody(project: Project, scope: Scope): List<Block> = when (scope) {
        is Scope.Module -> project.modules.firstOrNull { it.id == scope.id }?.children?.get("body").orEmpty()
        Scope.Root -> project.root.children["body"].orEmpty()
    }

    fun scopeLabel(project: Project, scope: Scope): String = when (scope) {
        is Scope.Module -> project.modules.firstOrNull { it.id == scope.id }?.name?.let { "模块：$it" } ?: "已删除的模块"
        Scope.Root -> "主程序"
    }

    /** 折叠 [folded] 里的容器后得到的可见行（深度优先，父在前、子在后的阅读顺序）。 */
    fun rows(project: Project, scope: Scope, folded: Set<String>): List<OutlineRow> {
        val out = mutableListOf<OutlineRow>()
        fun visit(list: List<Block>, depth: Int, slot: String, slotLabel: String) {
            list.forEachIndexed { i, block ->
                val def = Catalog.byType(block.type)
                val childCount = block.children.values.sumOf { it.size }
                out += OutlineRow(
                    id = block.id,
                    depth = depth,
                    // 目录里的 name 是带 `{pkg}` 占位符的模板，必须用当前参数填好再显示，
                    // 否则大纲上会出现「启动并等待就绪 {pkg}」这种半成品标题。
                    // 「调用模块」的 module 参数存的是模块 id，和画布一样换成模块名。
                    title = if (block.type == "moduleCall") {
                        val mid = block.params["module"]?.asText().orEmpty()
                        "调用模块 " + (project.modules.firstOrNull { it.id == mid }?.name ?: "未选择模块")
                    } else {
                        def?.let { Catalog.filledName(it, block.params) } ?: block.type
                    },
                    detail = if (block.type == "moduleCall") {
                        // module 参数是模块 id，直接显示 id 对用户没有意义
                        val mid = block.params["module"]?.asText().orEmpty()
                        project.modules.firstOrNull { it.id == mid }?.let { "模块：${it.name}" } ?: "模块未选择"
                    } else detail(block, def),
                    slotLabel = if (slot == "body") "" else slotLabel,
                    childCount = childCount,
                    folded = block.id in folded,
                    disabled = block.disabled,
                    index = i,
                    siblings = list.size
                )
                if (childCount > 0 && block.id !in folded) {
                    block.children.forEach { (key, children) ->
                        visit(children, depth + 1, key, slotLabelOf(def, key))
                    }
                }
            }
        }
        visit(scopeBody(project, scope), 0, "body", "")
        return out
    }

    /** 当前作用域里所有"有子积木"的容器 id：折叠/展开全部用它，不必再遍历一遍 UI。 */
    fun containerIds(project: Project, scope: Scope): Set<String> {
        val out = mutableSetOf<String>()
        fun visit(list: List<Block>) {
            list.forEach { block ->
                if (block.children.values.any { it.isNotEmpty() }) out += block.id
                block.children.values.forEach { visit(it) }
            }
        }
        visit(scopeBody(project, scope))
        return out
    }

    fun stepCount(project: Project, scope: Scope): Int = TreeOps.count(scopeBody(project, scope))

    /** 大纲顶部的作用域切换项：主程序 + 每个模块，带块数。 */
    fun scopes(project: Project): List<Pair<Scope, String>> =
        listOf(Scope.Root to "主程序") +
            project.modules.map { m -> Scope.Module(m.id) to m.name }

    private fun slotLabelOf(def: BlockDef?, slot: String): String =
        def?.slots?.firstOrNull { it.key == slot }?.label ?: when (slot) {
            "body" -> "执行"
            "else" -> "否则"
            "catch" -> "失败时"
            else -> slot
        }

    private fun detail(block: Block, def: BlockDef?): String {
        if (def == null) return block.type
        val chips = formatBlockSummary(block, def)
        if (chips.isEmpty()) return ""
        val text = chips.take(2).joinToString(" · ")
        return if (text.length > 46) text.take(45) + "…" else text
    }
}
