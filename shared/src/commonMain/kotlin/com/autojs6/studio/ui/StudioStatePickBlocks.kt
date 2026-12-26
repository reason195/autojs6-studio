package com.autojs6.studio.ui

import com.autojs6.studio.picker.PickToBlock
import com.autojs6.studio.ui.canvas.locateOnCanvas

// ---- v1.2.0 真机画面直接生成积木 ------------------------------------------------

/**
 * 直接从真机画面生成积木：不先建空积木再回填参数，而是"在截图上圈中控件 → 一步生成"。
 *
 * 这是把已有的能力串起来：拾取器本来就能抓图、框选区域、命中最小控件；
 * 缺的只是"选中的控件直接变成一块新积木"这一步。
 */
fun StudioState.openPickerForNewBlock() {
    explainJob?.cancel()
    pickerExplainResult = ""
    pickerExplainBusy = false
    overlay = Overlay.PICKER
    applyBridgeConfig()
    launchPicker { picker.openStandalone() }
}

fun StudioState.createClickBlockFromPicked() = createBlockFromPicked(click = true)

fun StudioState.createWaitBlockFromPicked() = createBlockFromPicked(click = false)

private fun StudioState.createBlockFromPicked(click: Boolean) {
    val node = pickerState.selected
    if (node == null) {
        toast("先在截图上点一下目标控件")
        return
    }
    val params = if (click) PickToBlock.clickParams(node) else PickToBlock.waitParams(node)
    if (params.isEmpty()) {
        toast("这个控件没有文字 / 描述 / id，生成出来会点偏；请改用「坐标点击」")
        return
    }
    val type = if (click) "clickNode" else "waitText"
    val block = repo.addBlock(type)
    repo.patchParams(block.id, params, if (click) "从真机画面生成点击" else "从真机画面生成等待")
    commit()
    closeOverlay()
    locateOnCanvas(block.id)
    toast("已生成${if (click) "点击" else "等待"}积木：${PickToBlock.label(node)}")
}

/** 拾取器"只为生成"模式下的提示：此时没有目标积木，参数回填区是空的。 */
internal const val PICKER_NEW_BLOCK_HINT: String =
    "这是「直接生成积木」模式：在截图上点一下要操作的地方，再点右上角「生成点击积木」。"

/** 供 UI 判断当前是否处于"直接生成"模式（拾取器没有目标积木，blockId 为空）。 */
internal fun StudioState.isPickerStandalone(): Boolean =
    overlay == Overlay.PICKER && pickerState.target?.blockId.orEmpty().isEmpty()

