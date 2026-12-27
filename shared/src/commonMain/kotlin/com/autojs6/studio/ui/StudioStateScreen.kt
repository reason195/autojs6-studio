package com.autojs6.studio.ui

import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.picker.*
import com.autojs6.studio.runtime.projectKey

internal data class BlockRepair(val original: Block, val owner: String)
private val repairable = setOf("clickNode", "waitText", "expectText", "longClickNode", "setTextNode",
    "nodeTextVar", "existsVar", "scrollNode")
internal fun StudioState.canRepairSelector(id: String): Boolean = repo.blockById(id)?.let {
    it.type in repairable && it.params["expr"]?.asText().isNullOrBlank()
} == true

/** 按连续相同文字排序。相似度只作筛选，不能当作唯一命中的证据。 */
internal fun similarControls(value: String, nodes: List<UiNode>): List<UiNode> {
    val old = value.trim().lowercase().take(80)
    if (old.isBlank()) return emptyList()
    val pairs = old.windowed(2).toSet()
    fun score(raw: String): Int {
        val text = raw.trim().lowercase().take(80)
        if (text.isEmpty()) return 0
        if (text == old) return 1000
        if (old in text || text.length >= 2 && text in old) return 500 - text.length
        val overlap = text.windowed(2).count { it in pairs }
        return if (overlap == 0) 0 else 200 * overlap / (text.length + old.length)
    }
    return nodes.asSequence().filter { it.visible && it.enabled }
        .map { it to maxOf(score(it.text), score(it.desc), score(PickerLogic.shortId(it.id))) }
        .filter { it.second > 0 }.sortedByDescending { it.second }.take(5).map { it.first }.toList()
}

internal fun StudioState.openScreenEditor(id: String? = null) {
    if (id != null && !canRepairSelector(id)) {
        toast("请用属性编辑器检查自定义表达式或坐标")
        return
    }
    repairTarget = id?.let { BlockRepair(repo.blockById(it)!!, projectKey(repo.current)) }
    repairResult = null
    drawSwipe = false
    showPane(Pane.SCREEN)
    if (bridgeUrl.isNotBlank()) readScreen()
}

internal fun StudioState.readScreen() {
    if (bridgeUrl.isBlank()) return
    applyBridgeConfig()
    screenSource = normUrl(bridgeUrl)
    launchPicker { picker.openStandalone() }
}

internal fun StudioState.finishScreenDrag(start: Pair<Int,Int>, end: Pair<Int,Int>, l: Int, t: Int, r: Int, b: Int) {
    if (overlay == Overlay.NONE && pane == Pane.SCREEN && drawSwipe) {
        pickerClearSwipePoints()
        pickerSwipePoint(start.first, start.second)
        pickerSwipePoint(end.first, end.second)
    } else pickerDrill(l, t, r, b)
}

internal fun StudioState.addScreenSwipe() {
    val (start, end) = pickerState.swipePoints
    if (start == null || end == null || start == end || !drawSwipe || screenSource != normUrl(bridgeUrl)) return
    val coords = mapOf("x1" to start.first, "y1" to start.second, "x2" to end.first, "y2" to end.second)
    val block = repo.addBlock("swipe", overrides = coords.mapValues { ParamValue.of(it.value) })
    canvasNavigation.locate(repo, block.id)
    commit()
    pickerClearSwipePoints()
    toast("已添加滑动，未操作手机")
}

internal fun selectorPatch(type: String, c: Candidate): Map<String, ParamValue> {
    if (!c.unique || type !in repairable || c.value.isBlank() || Catalog.BY.none { it.value == c.by }) return emptyMap()
    return buildMap {
        put("by", ParamValue.Text(c.by))
        put("value", ParamValue.Text(c.value))
        if (type == "clickNode") put("compass", ParamValue.Text(c.compass))
    }
}

/** 只读验证与写入共用同一份候选。响应迟到、页面已换、设备或工程已改时不写入。 */
internal fun StudioState.confirmScreenAction(type: String?, candidate: Candidate) {
    val project = repo.current
    val root = repo.scopeRootId()
    val selected = repo.selectedId
    val repair = repairTarget
    val device = screenSource
    if (device.isBlank() || device != normUrl(bridgeUrl) || !candidate.unique ||
        candidate !in pickerState.candidates) return
    launchPicker {
        val count = runSuspendCatching { bridge.uiFind(PickerLogic.selectorJson(candidate), 20).count }
            .getOrElse { toast(safeErrorMessage(it)); return@launchPicker }
        if (device != normUrl(bridgeUrl) || project !== repo.current || root != repo.scopeRootId() ||
            selected != repo.selectedId || repairTarget != repair || pane != Pane.SCREEN || overlay != Overlay.NONE ||
            candidate !in pickerState.candidates) {
            toast("画布或设备已变化，请重新选择控件")
            return@launchPicker
        }
        if (count != 1) {
            toast("本次命中 $count 个控件，请重新选择")
            pickerRefresh()
            return@launchPicker
        }
        if (type == null) {
            toast("已验证唯一匹配，未点击手机")
            return@launchPicker
        }
        val patch = selectorPatch(type, candidate)
        if (patch.isEmpty()) return@launchPicker
        if (repair != null) {
            val id = repair.original.id
            if (repair.owner != projectKey(project) || repo.blockById(id) != repair.original || type != repair.original.type) {
                toast("原积木已变化，请重新发起修复")
                return@launchPicker
            }
            repo.patchParams(id, patch, "修复控件定位")
            repairResult = id
            repairTarget = null
            canvasNavigation.locate(repo, id)
        } else {
            val block = repo.addBlock(type, overrides = patch)
            palettePreferences.used(type)
            canvasNavigation.locate(repo, block.id)
        }
        commit()
        toast(if (repair == null) "已插入积木，未操作手机" else "已修改定位，可撤销或单独试跑")
    }
}
