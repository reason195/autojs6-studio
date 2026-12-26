package com.autojs6.studio.store

import com.autojs6.studio.model.Block
import com.autojs6.studio.model.LocatedBlock
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.StudioModule
import com.autojs6.studio.model.TreeOps
import com.autojs6.studio.model.Ids
import com.autojs6.studio.model.newBlock

// ---- v1.2.0 批量编辑：一次作用于多块选中积木 ------------------------------------
//
// 放在扩展函数里而不是继续写进 ProjectRepo：那个文件已经接近行数预算，
// 而这一组操作只用到公开的树编辑语义（snapshot / updateScopeBody / save）。

/**
 * 多选的目标列表，按文档顺序（先上后下、先父后子）。
 *
 * 选中父积木时自动忽略它里面也选中的子积木：否则"删除"会先删父再删不存在的子，
 * "复制"会把同一棵子树重复展开两次——用户看到的选中是 2 块，拿到的却是 4 块。
 */
internal fun ProjectRepo.batchTargets(): List<LocatedBlock> {
    val picked = multiSelectedIds
    if (picked.isEmpty()) return emptyList()
    val outermost = mutableSetOf<String>()
    fun visit(list: List<Block>, ancestorPicked: Boolean) {
        for (block in list) {
            val here = block.id in picked
            if (here && !ancestorPicked) outermost += block.id
            block.children.values.forEach { visit(it, ancestorPicked || here) }
        }
    }
    visit(scopeList(), false)
    val order = mutableListOf<String>()
    TreeOps.walk(scopeList()) { if (it.id in outermost) order += it.id }
    return order.mapNotNull { locate(it) }
}

/** 批量删除。返回实际删除的块数。 */
fun ProjectRepo.removeSelectedBlocks(): Int {
    val targets = batchTargets()
    if (targets.isEmpty()) return 0
    snapshot("批量删除积木")
    var body = scopeList()
    targets.forEach { body = TreeOps.remove(body, it.block.id).first }
    updateScopeBody(body)
    clearMultiSelection()
    save()
    return targets.size
}

/** 批量复制（每块复制到它自己后面）。新的选中集合 = 复制出来的那些块。 */
fun ProjectRepo.duplicateSelectedBlocks(): Int {
    val targets = batchTargets()
    if (targets.isEmpty()) return 0
    snapshot("批量复制积木")
    var body = scopeList()
    val created = mutableListOf<String>()
    // 从后往前插入：先插下面那块，上面那些块的下标就不会被顶偏。
    targets.asReversed().forEach { loc ->
        val copy = TreeOps.cloneBlock(loc.block)
        body = TreeOps.insert(body, loc.parentId, loc.slot, loc.index + 1, copy, scopeRootId())
        created += copy.id
    }
    updateScopeBody(body)
    setMultiSelection(created.toSet())
    save()
    return created.size
}

/** 批量「跳过 / 恢复」：每块各自取反。返回处理的块数。 */
fun ProjectRepo.toggleDisabledSelected(): Int {
    val targets = batchTargets()
    if (targets.isEmpty()) return 0
    snapshot("批量跳过/恢复积木")
    var body = scopeList()
    targets.forEach { loc ->
        body = TreeOps.replace(body, loc.block.id) { block -> block.copy(disabled = !block.disabled) }
    }
    updateScopeBody(body)
    save()
    return targets.size
}

/**
 * 批量上移/下移一档。
 *
 * 只搬"还能搬的"那些（第一个不能再上移、最后一个不能再下移），其余原样保留——
 * 一批里只要有一块到边就整批不动，用户会以为按钮坏了。
 */
fun ProjectRepo.shiftSelectedBlocks(delta: Int): Int {
    val targets = batchTargets()
    if (targets.isEmpty()) return 0
    val movable = targets.filter { loc ->
        val next = loc.index + delta
        next >= 0 && next < loc.list.size
    }
    if (movable.isEmpty()) return 0
    snapshot(if (delta > 0) "批量下移" else "批量上移")
    // 下移从后往前处理，避免同一父容器里互相顶掉位置。
    val ordered = if (delta > 0) movable.asReversed() else movable
    var moved = 0
    ordered.forEach { loc ->
        if (shiftBlock(loc.block.id, delta, snapshot = false, saveNow = false)) moved++
    }
    save()
    return moved
}

/**
 * 把选中的连续积木合成一个模块（"合成函数"）。
 *
 * 只接受同一父容器里连续的一段：跨层级或中间夹着没选中的块时，替换成一条
 * `moduleCall` 会改变执行顺序，宁可返回 null 让 UI 提示"请选连续的一段"。
 */
fun ProjectRepo.extractSelectionToModule(name: String = "选中片段"): StudioModule? {
    val targets = batchTargets()
    if (targets.isEmpty()) return null
    val first = targets.first()
    if (targets.any { it.parentId != first.parentId || it.slot != first.slot }) return null
    val sorted = targets.sortedBy { it.index }
    // 一块不需要"合成"，合成反而多出一条跳转
    if (sorted.size < 2) return null
    if ((1 until sorted.size).any { sorted[it].index != sorted[it - 1].index + 1 }) return null

    snapshot("合成模块")
    val module = StudioModule(
        id = Ids.nextWith("mod"),
        name = uniqueModuleName(name),
        children = mapOf("body" to sorted.map { TreeOps.cloneBlock(it.block) })
    )
    var body = scopeList()
    sorted.forEach { body = TreeOps.remove(body, it.block.id).first }
    val call = newBlock("moduleCall", mapOf("module" to ParamValue.Text(module.id)))
    body = TreeOps.insert(body, first.parentId, first.slot, sorted.first().index, call, scopeRootId())
    setProject(withBody(body).copy(modules = current.modules + module), "合成模块", snapshot = false)
    setMultiSelection(setOf(call.id))
    return module
}
