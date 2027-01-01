package com.autojs6.studio.ui

// ---- editor intents ------------------------------------------------------
fun StudioState.addBlock(type: String) {
    val def = com.autojs6.studio.catalog.Catalog.byType(type) ?: return
    val block = repo.addBlock(type)
    palettePreferences.used(type)
    canvasNavigation.locate(repo, block.id)
    commit()
    toast("已添加：${com.autojs6.studio.catalog.Catalog.cleanName(def)}")
}

/** Inserts a block where it was dropped (one undo step, selected afterwards). */
fun StudioState.dropBlock(type: String, target: com.autojs6.studio.ui.canvas.DropTarget) {
    val def = com.autojs6.studio.catalog.Catalog.byType(type) ?: return
    val (parent, slot, index) = target
    val inScope = if (parent == repo.scopeRootId()) slot == "body" else repo.scopeOfBlock(parent) == repo.currentScope
    if (multiEdit || !inScope || index !in 0..(repo.containerList(parent, slot)?.size ?: -1)) {
        toast("画布已变化，请重新拖放积木。")
        return
    }
    val block = repo.addBlock(type, parentId = parent, slot = slot, index = index)
    canvasNavigation.locate(repo, block.id)
    palettePreferences.used(type)
    commit()
    toast("已放入：${com.autojs6.studio.catalog.Catalog.cleanName(def)}")
}

fun StudioState.removeSelected() {
    val id = repo.selectedId ?: return
    repo.removeBlock(id)
    commit()
}

fun StudioState.undo() {
    val label = repo.undo()
    if (label != null) {
        commit()
        toast("撤销：$label")
    } else toast("没有可撤销的操作")
}

fun StudioState.redo() {
    val label = repo.redo()
    if (label != null) {
        commit()
        toast("重做：$label")
    } else toast("没有可重做的操作")
}
