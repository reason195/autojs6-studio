package com.autojs6.studio.ui

/**
 * StudioState 拆分后共享的轻量数据类型（原为 StudioState 的内部类）。
 * 提到顶层后，各分组文件（扩展函数）可直接引用，无需 `StudioState.X` 限定。
 */
data class TrafficFlow(val flowId: String, val method: String, val url: String, val domain: String, val path: String)

data class CodeLine(val text: String, val blockId: String?, val isEmptyMarker: Boolean)

/**
 * 一个可点候选。[exact] = true 表示节点自身带 clickable（如 Button desc="关注"），
 * 生成的脚本用「精确等于」匹配更稳；false 表示文案在不可点的子节点上（TextView "推荐"），
 * 真正可点的是它的父容器，脚本按坐标点文案中心即可。
 */
internal data class AutoCand(val by: String, val value: String, val exact: Boolean = false)

data class ToolParamField(
    val name: String,
    val type: String,
    val desc: String,
    val required: Boolean,
    val options: List<String> = emptyList()
)

/**
 * 从 ui_dump(json) 解析出的一个界面节点，用于「可点击的 layouts」列表：
 * 保留缩进层级、类名、text/desc/id 与 bounds，点击即可下发真机点击并记录成一步。
 * depth 只用于展示缩进；label 是选中/记录时优先使用的定位文案。
 */
data class LayoutNode(
    val depth: Int,
    val className: String,
    val text: String,
    val desc: String,
    val id: String,
    val clickable: Boolean,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    /** 优先 text，其次 desc，再次 id 名，最后类名——用于列表展示与选择器取值。 */
    val label: String
        get() = when {
            text.isNotBlank() -> text
            desc.isNotBlank() -> desc
            id.isNotBlank() -> id.substringAfterLast('/')
            else -> className.substringAfterLast('.')
        }

    /** 能被脚本积木定位的节点：有 text 或 desc（kitClick/kitWaitFor 只支持这两种）。 */
    val locatable: Boolean get() = text.isNotBlank() || desc.isNotBlank()

    val shortClass: String get() = className.substringAfterLast('.').ifBlank { "View" }
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
}

/**
 * 保存下来的「工具模块」：一个可复用的 MCP 工具调用（工具名 + 参数 JSON）。
 * 列表里可一键运行；多个模块按保存顺序「依次运行」即构成一个简单流程。
 */
data class ToolModule(
    val id: String,
    val name: String,
    val tool: String,
    val argsJson: String,
    /** 来自哪个服务器：autojs / proxypin。 */
    val server: String = "autojs"
)
