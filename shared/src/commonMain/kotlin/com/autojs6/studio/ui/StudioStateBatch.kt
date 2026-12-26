package com.autojs6.studio.ui

import com.autojs6.studio.model.TreeOps
import com.autojs6.studio.store.batchTargets
import com.autojs6.studio.store.duplicateSelectedBlocks
import com.autojs6.studio.store.extractSelectionToModule
import com.autojs6.studio.store.removeSelectedBlocks
import com.autojs6.studio.store.shiftSelectedBlocks
import com.autojs6.studio.store.toggleDisabledSelected

// ---- v1.2.0 多选与批量编辑 ------------------------------------------------------

/** 开关多选模式。关掉时清空选中，避免下次打开时"莫名其妙已经选定了几块"。 */
fun StudioState.toggleMultiEdit() {
    multiEdit = !multiEdit
    if (!multiEdit) repo.clearMultiSelection()
}

fun StudioState.batchToggleSelect(id: String) {
    repo.toggleMultiSelection(id)
}

/** 全选当前作用域的顶层积木（含层级里的所有积木，由 batchTargets 取最外层）。 */
fun StudioState.batchSelectAll() {
    val ids = mutableSetOf<String>()
    TreeOps.walk(repo.scopeList()) { ids += it.id }
    repo.setMultiSelection(ids)
    toast("已选中本作用域 ${ids.size} 块")
}

fun StudioState.batchClearSelection() {
    repo.clearMultiSelection()
}

fun StudioState.batchDelete() {
    val n = repo.removeSelectedBlocks()
    if (n == 0) {
        toast("先勾选要删除的积木")
        return
    }
    commit()
    toast("已删除 $n 块积木（可用撤销）")
}

fun StudioState.batchDuplicate() {
    val n = repo.duplicateSelectedBlocks()
    if (n == 0) {
        toast("先勾选要复制的积木")
        return
    }
    commit()
    toast("已复制 $n 块积木，选中已切到新的副本")
}

fun StudioState.batchToggleDisabled() {
    val n = repo.toggleDisabledSelected()
    if (n == 0) {
        toast("先勾选积木")
        return
    }
    commit()
    toast("已切换 $n 块积木的跳过状态")
}

fun StudioState.batchShift(delta: Int) {
    val n = repo.shiftSelectedBlocks(delta)
    if (n == 0) {
        toast(if (delta > 0) "选中的积木已经在最下面了" else "选中的积木已经在最上面了")
        return
    }
    commit()
}

/** 把选中的连续积木合成一个模块（相当于本地生成一个"函数"）。 */
fun StudioState.batchExtractModule() {
    val selected = repo.batchTargets()
    if (selected.isEmpty()) {
        toast("先勾选要合成的积木")
        return
    }
    val module = repo.extractSelectionToModule()
    if (module == null) {
        toast("只能合成同一层里连续的一段：请只勾选相邻的积木后重试")
        return
    }
    commit()
    multiEdit = false
    toast("已合成模块「${module.name}」，需要时可在「模块库」里插入调用")
}
