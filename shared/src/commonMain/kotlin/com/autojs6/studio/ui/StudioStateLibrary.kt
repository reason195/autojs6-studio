package com.autojs6.studio.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.autojs6.studio.store.LibraryEntry
import com.autojs6.studio.store.ProjectLibrary

/** C5：项目库 UI 状态（抽屉开关 + 列表快照）。 */
object LibraryUi {
    var open by mutableStateOf(false)
    var entries by mutableStateOf<List<LibraryEntry>>(emptyList())
}

private val StudioState.library get() = ProjectLibrary(repo.storageForLibrary, repo)

fun StudioState.openProjectLibrary() { LibraryUi.entries = library.list(); LibraryUi.open = true }
fun StudioState.closeProjectLibrary() { LibraryUi.open = false }

private fun StudioState.afterLibraryOp(err: String?, ok: String) {
    if (err != null) toast(err) else { refreshAll(); toast(ok) }
    LibraryUi.entries = library.list()
}

fun StudioState.switchProject(slot: String) { flushSave(); afterLibraryOp(library.switchTo(slot), "已切换项目") }
fun StudioState.newLibraryProject(name: String = "") { flushSave(); afterLibraryOp(library.createNew(name), "已新建项目，原项目已存入项目库") }
fun StudioState.duplicateCurrentProject() { flushSave(); library.duplicateCurrent(); afterLibraryOp(null, "已复制为副本") }
fun StudioState.deleteLibraryProject(slot: String) { flushSave(); library.delete(slot); LibraryUi.entries = library.list() }
fun StudioState.renameLibraryProject(slot: String, name: String) { library.rename(slot, name); LibraryUi.entries = library.list() }
