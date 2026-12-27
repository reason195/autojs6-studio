package com.autojs6.studio.runtime

import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.TreeOps

/** 本次运行覆盖的范围。 */
enum class RunScopeKind(val label: String) {
    FULL("完整运行"),
    ONLY("单独运行此积木"),
    FROM("从这块开始"),
    UNTIL("运行到这块之前")
}

/**
 * 一次真机运行要用的工程快照。
 *
 * [project] 是**裁剪后的副本**：积木 id 全部保留，所以报错行号映射、画布定位、运行历史里的
 * 「失败积木」都还能对回原工程；原工程本身一个字都不改。`partial` 时运行前必须提醒用户
 * 「前面的步骤没有执行，变量/页面状态可能不存在」。
 */
data class RunPlan(
    val kind: RunScopeKind,
    val project: Project,
    val blockId: String? = null,
    val label: String = "",
    val warning: String = ""
) {
    val partial: Boolean get() = kind != RunScopeKind.FULL
}

/**
 * 单步/断点的纯函数实现。
 *
 * 真机脚本是一整段 JS，变量与页面状态只存在于手机上的那一次执行里；MCP 也没有「暂停脚本」的
 * 通道。因此这里采用"裁剪脚本"的分段试跑：把脚本裁到目标积木处（之前 / 之后 / 只有它），
 * 每次运行都是确定、可测试的，不会出现"暂停在手机上、桌面失联后永久挂起"的风险。
 *
 * 代价是「继续到下一个断点」= 从开头重跑到下一个断点，前面的步骤会再执行一次——界面文案必须
 * 明确写出来，不能假装是真正的挂起-继续。
 */
object PartialRun {

    private enum class Mode { BEFORE, AT, ALONG }

    fun full(project: Project): RunPlan =
        RunPlan(RunScopeKind.FULL, project, label = RunScopeKind.FULL.label)

    /** 只运行选中的那一块（位于循环/条件里时，外层容器保留，只执行到这一块）。 */
    fun only(project: Project, blockId: String): RunPlan? = plan(project, blockId, RunScopeKind.ONLY, Mode.ALONG)

    /** 从这一块开始运行（之前的兄弟积木跳过，后面的照常执行）。 */
    fun from(project: Project, blockId: String): RunPlan? = plan(project, blockId, RunScopeKind.FROM, Mode.AT)

    /** 运行到这一块之前停下，不执行这一块。 */
    fun until(project: Project, blockId: String): RunPlan? = plan(project, blockId, RunScopeKind.UNTIL, Mode.BEFORE)

    /**
     * 运行到第一个断点之前。断点按"主程序里从上到下、容器先于其子积木"的顺序取第一个；
     * 没有任何断点、或断点已不在当前工程里时返回 null。
     */
    fun untilFirstBreakpoint(project: Project, breakpoints: Set<String>, after: String? = null): RunPlan? {
        if (breakpoints.isEmpty()) return null
        val order = mutableListOf<Block>()
        fun visit(list: List<Block>) {
            for (block in list) {
                if (block.disabled) continue
                order += block
                block.children.values.forEach(::visit)
            }
        }
        visit(project.root.children["body"].orEmpty())
        val start = if (after == null) 0 else order.indexOfFirst { it.id == after }.let { if (it < 0) return null else it + 1 }
        val first = order.drop(start).firstOrNull { it.id in breakpoints } ?: return null
        val plan = until(project, first.id) ?: return null
        return plan.copy(
            label = "运行到断点：${blockName(project, first.id)}",
            warning = "将从头运行到断点之前，不执行断点积木"
        )
    }

    /** 主程序（不含模块）里第一个命中的断点，顺序与脚本执行顺序一致。 */
    fun firstBreakpoint(body: List<Block>, breakpoints: Set<String>): Block? {
        for (b in body) {
            if (b.disabled) continue
            if (b.id in breakpoints) return b
            b.children.values.forEach { kids ->
                firstBreakpoint(kids, breakpoints)?.let { return it }
            }
        }
        return null
    }

    private fun plan(project: Project, blockId: String, kind: RunScopeKind, mode: Mode): RunPlan? {
        if (TreeOps.find(project.root.children["body"].orEmpty(), blockId) == null) return null
        val trimmed = replaceInBlock(project.root, blockId, mode) ?: return null
        val nested = parentOf(project.root.children["body"].orEmpty(), blockId) != null
        val warning = when (kind) {
            RunScopeKind.ONLY ->
                "单独运行只执行这一块：前面定义的变量和页面状态都不会存在" +
                    if (nested) "；这一块在循环/条件内部，外层条件也会照常判断" else ""
            RunScopeKind.FROM ->
                "从这块开始会跳过之前的步骤，前面定义的变量可能不存在" +
                    if (nested) "；这一块在循环/条件内部，会从容器里它的位置开始" else ""
            RunScopeKind.UNTIL -> "运行到这块之前就会停下，这一块及之后的积木都不会执行"
            RunScopeKind.FULL -> ""
        }
        return RunPlan(
            kind = kind,
            project = project.copy(root = trimmed),
            blockId = blockId,
            label = "${kind.label}：${blockName(project, blockId)}",
            warning = warning
        )
    }

    /**
     * 按 [mode] 裁剪：命中目标的那一层列表直接截断；目标在更深处时，外层容器保留，
     * 只把通往目标的那条路径调整成"之前 / 从它开始 / 只有它"。
     */
    private fun replaceInBlock(block: Block, targetId: String, mode: Mode): Block? {
        // 只保留通向目标的分支，避免重试时条件改变而执行另一侧的动作。
        fun trimmed(slot: String, children: List<Block>): Block =
            block.copy(children = block.children.mapValues { (key, _) -> if (key == slot) children else emptyList() })
        for ((slot, kids) in block.children) {
            val idx = kids.indexOfFirst { it.id == targetId }
            if (idx >= 0) {
                val next = when (mode) {
                    Mode.BEFORE -> kids.take(idx)
                    Mode.AT -> kids.drop(idx)
                    Mode.ALONG -> listOf(kids[idx])
                }
                return trimmed(slot, next)
            }
            kids.forEachIndexed { i, kid ->
                val modified = replaceInBlock(kid, targetId, mode) ?: return@forEachIndexed
                val next = when (mode) {
                    Mode.BEFORE -> kids.take(i) + modified
                    Mode.AT -> listOf(modified) + kids.drop(i + 1)
                    Mode.ALONG -> listOf(modified)
                }
                return trimmed(slot, next)
            }
        }
        return null
    }

    /** 目标积木的直接父积木；顶层返回 null。 */
    private fun parentOf(list: List<Block>, id: String): Block? {
        for (b in list) {
            if (b.children.values.any { kids -> kids.any { it.id == id } }) return b
            b.children.values.forEach { kids -> parentOf(kids, id)?.let { return it } }
        }
        return null
    }

    fun blockName(project: Project, blockId: String): String {
        val block = TreeOps.find(project.root.children["body"].orEmpty(), blockId)
            ?: project.modules.firstNotNullOfOrNull { TreeOps.find(it.children["body"].orEmpty(), blockId) }
            ?: return "未知积木"
        val def = Catalog.byType(block.type) ?: return block.type
        return Catalog.filledName(def, block.params)
    }
}
