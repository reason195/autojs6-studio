package com.autojs6.studio.ui

import com.autojs6.studio.platform.nowMillis
import com.autojs6.studio.store.SavedModule
import com.autojs6.studio.store.moduleLibraryEntry
import com.autojs6.studio.store.withSavedModule
import com.autojs6.studio.store.withoutSavedModule
import com.autojs6.studio.ui.canvas.locateOnCanvas

// ---- v1.2.0 模块库：跨项目复用 ------------------------------------------------

/**
 * 把当前编辑中的模块收进模块库。
 *
 * 只收模块、不收主程序：主程序是一整套流程（含启动与收尾），复制到别的工程里
 * 通常跑不通；用户真正想复用的是"填表""过弹窗"这类中间片段。
 */
fun StudioState.saveCurrentModuleToLibrary() {
    val module = repo.currentModule()
    if (module == null) {
        toast("先切到某个模块（画布顶部的「模块：…」）再存；模块库只收模块")
        return
    }
    saveModuleToLibrary(module.id)
}

/** 按 id 收藏某个模块——模块库面板里每行都能直接存，不必先切作用域。 */
fun StudioState.saveModuleToLibrary(moduleId: String) {
    val module = repo.current.modules.firstOrNull { it.id == moduleId } ?: return
    val entry = moduleLibraryEntry(module, repo.current.name, nowMillis())
    moduleLibrary = moduleLibrary.withSavedModule(entry)
    moduleLibraryStore.save(moduleLibrary)
    toast("已把「${module.name}」收进模块库，其它项目也能导入")
}

/** 把库里的模块导入当前工程（积木 id 会重新分配，不会和现有积木撞车）。 */
fun StudioState.importSavedModule(saved: SavedModule) {
    val blocks = saved.blocks()
    if (blocks.isEmpty()) {
        toast("这个模块里没有积木（文件可能已损坏），导入没有意义")
        return
    }
    val module = repo.importModule(saved.name, blocks, saved.args, saved.desc)
    commit()
    toast("已导入模块「${module.name}」")
}

fun StudioState.deleteSavedModule(saved: SavedModule) {
    moduleLibrary = moduleLibrary.withoutSavedModule(saved.id, saved.savedAt)
    moduleLibraryStore.save(moduleLibrary)
    toast("已从模块库删除「${saved.name}」")
}

/** 在当前作用域末尾插入一条「调用模块」积木，并跳到它（顺手关掉模块库面板，否则看不到结果）。 */
fun StudioState.insertModuleCall(moduleId: String) {
    val block = repo.addModuleCall(moduleId) ?: return
    commit()
    closeModuleLibrary()
    locateOnCanvas(block.id)
    toast("已插入一条「调用模块」积木")
}

fun StudioState.openModuleLibrary() {
    overlay = Overlay.MODULES
}

fun StudioState.closeModuleLibrary() {
    if (overlay == Overlay.MODULES) overlay = Overlay.NONE
}
