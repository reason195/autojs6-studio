package cn.dumate.a6studio.ui

/**
 * StudioState 拆分后共享的轻量数据类型（原为 StudioState 的内部类）。
 * 提到顶层后，各分组文件（扩展函数）可直接引用，无需 `StudioState.X` 限定。
 */
data class TrafficFlow(val flowId: String, val method: String, val url: String, val domain: String, val path: String)

data class CodeLine(val text: String, val blockId: String?, val isEmptyMarker: Boolean)

internal data class AutoCand(val by: String, val value: String)

data class ToolParamField(
    val name: String,
    val type: String,
    val desc: String,
    val required: Boolean,
    val options: List<String> = emptyList()
)
