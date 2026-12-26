package com.autojs6.studio.picker

import com.autojs6.studio.model.ParamValue

/**
 * 把"画面上的一个控件"翻译成积木参数。
 *
 * 语义与画布上的拾取一致（能按文字就不按坐标），但这里是从零**生成**新积木，
 * 而不是往已有积木里填值，所以必须给出稳定的定位方式：只有坐标时宁可返回空，
 * 让 UI 提示用户改用坐标点击，也不要生成一个换了手机就点偏的块。
 */
object PickToBlock {

    /** 优先文字，其次描述，最后 id（id 常带后缀，最不稳）。 */
    fun clickParams(node: UiNode): Map<String, ParamValue> {
        val text = node.text.trim()
        if (text.isNotEmpty()) return mapOf("by" to ParamValue.Text("text"), "value" to ParamValue.Text(text))
        val desc = node.desc.trim()
        if (desc.isNotEmpty()) return mapOf("by" to ParamValue.Text("desc"), "value" to ParamValue.Text(desc))
        val id = node.id.trim()
        if (id.isNotEmpty()) return mapOf("by" to ParamValue.Text("id"), "value" to ParamValue.Text(id))
        return emptyMap()
    }

    /** 等待积木同上，外加一个默认超时（画面上"等它出现"通常比"马上点"更宽容）。 */
    fun waitParams(node: UiNode, timeoutMs: Double = 8000.0): Map<String, ParamValue> =
        clickParams(node) + ("timeout" to ParamValue.Num(timeoutMs))

    /** 用于 toast / 列表的一行描述。 */
    fun label(node: UiNode): String = when {
        node.text.isNotBlank() -> "文字「${node.text.trim().take(18)}」"
        node.desc.isNotBlank() -> "描述「${node.desc.trim().take(18)}」"
        node.id.isNotBlank() -> "id ${node.id.trim().take(24)}"
        else -> "坐标 (${node.centerX}, ${node.centerY})"
    }
}
