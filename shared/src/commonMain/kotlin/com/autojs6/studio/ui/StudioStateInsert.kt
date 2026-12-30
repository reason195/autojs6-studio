package com.autojs6.studio.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.ui.palette.PalettePanel
import com.autojs6.studio.ui.panes.SmallButton

internal data class InsertPoint(val project: Project, val root: String, val parent: String, val slot: String, val index: Int)

internal fun StudioState.openInsert(parent: String = repo.scopeRootId(), slot: String = "body", index: Int = repo.scopeList().size) {
    insertPoint = InsertPoint(repo.current, repo.scopeRootId(), parent, slot, index)
    overlay = Overlay.INSERT
}

internal fun StudioState.openInsertBefore(id: String) = openRelativeInsert(id, after = false)

internal fun StudioState.openInsertAfter(id: String) = openRelativeInsert(id, after = true)

private fun StudioState.openRelativeInsert(id: String, after: Boolean) {
    if (multiEdit || paletteDrag.active || repo.scopeOfBlock(id) != repo.currentScope) return
    val where = repo.locate(id) ?: return
    openInsert(where.parentId, where.slot, if (after) where.index + 1 else where.index)
}

internal fun StudioState.insertHere(type: String, params: Map<String, ParamValue> = emptyMap()): Boolean {
    val at = insertPoint ?: return false
    if (Catalog.byType(type) == null || at.project !== repo.current || at.root != repo.scopeRootId() ||
        at.index !in 0..(repo.containerList(at.parent, at.slot)?.size ?: -1)) {
        overlay = Overlay.NONE
        insertPoint = null
        toast("画布已改变，请重新选择插入位置")
        return false
    }
    val added = repo.addBlock(type, at.parent, at.slot, at.index, params)
    insertPoint = at.copy(project = repo.current, index = at.index + 1)
    palettePreferences.used(type)
    canvasNavigation.locate(repo, added.id)
    commit()
    return true
}

internal fun suggestionsAfter(block: Block?): List<String> = when (block?.type) {
    "launchPackage", "launchAndWait" -> listOf("waitForPackage", "waitText")
    "waitText", "setTextNode" -> listOf("clickNode", "expectText")
    "clickNode", "coordClick", "swipe", "openUrl" -> listOf("expectText", "waitText")
    "existsVar", "varSet" -> listOf("if", "logExpr")
    "forRange", "whileGuard", "retry" -> listOf("expectText", "log")
    "httpGet", "httpPostJson" -> listOf("if", "tryCatch")
    else -> listOf("toast", "sleep", "log")
}.filter { Catalog.byType(it) != null }

internal fun suggestedParams(previous: Block?, type: String): Map<String, ParamValue> {
    val keys = when {
        previous?.type == "launchPackage" && type == "waitForPackage" -> setOf("pkg")
        previous?.type == "waitText" && type == "clickNode" -> setOf("by", "value", "expr")
        else -> emptySet()
    }
    return previous?.params?.filterKeys { it in keys }.orEmpty()
}

@Composable
internal fun SuggestionRow(state: StudioState, block: Block?) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        suggestionsAfter(block).forEach { type ->
            QuietTextAction("＋ " + Catalog.cleanName(Catalog.byType(type)!!)) {
                val direct = state.overlay != Overlay.INSERT
                if (direct) {
                    state.inspectingId = null
                    if (block == null) state.openInsert() else state.openInsertAfter(block.id)
                }
                if (state.insertHere(type, suggestedParams(block, type)) && direct) {
                    state.overlay = Overlay.NONE
                    state.insertPoint = null
                    state.mobileSheet = MobileSheet.CANVAS
                }
            }
        }
    }
}

@Composable
internal fun InsertOverlay(state: StudioState) {
    val point = state.insertPoint ?: return
    val parent = state.repo.blockById(point.parent)
    val def = parent?.let { Catalog.byType(it.type) }
    val branch = def?.slots?.find { it.key == point.slot }?.label
    val label = if (def == null) state.repo.scopeLabel() else "${Catalog.cleanName(def)} · $branch"
    val previous = state.repo.containerList(point.parent, point.slot)?.getOrNull(point.index - 1)
    val close = { state.overlay = Overlay.NONE; state.insertPoint = null }
    OverlayFrame("插入积木", "$label · 第 ${point.index + 1} 个位置", close, headerActions = {
        SmallButton("完成", primary = true, onClick = close)
    }) { modifier ->
        Column(modifier.fillMaxSize()) {
            Text("可连续插入 · 推荐下一步", fontSize = 12.sp, color = Palette.textDim, modifier = Modifier.padding(horizontal = 14.dp))
            SuggestionRow(state, previous)
            PalettePanel(state.palettePreferences, { state.palettePreferences.toggle(it) },
                { state.insertHere(it) }, Modifier.weight(1f), longPressDrag = state.platformRef.name == "android")
        }
    }
}
