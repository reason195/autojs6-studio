package com.autojs6.studio.ui

// 领域类型已迁出 ui 包（领域层不再反向依赖 ui）；别名保持 UI 侧引用不变。
typealias TrafficFlow = com.autojs6.studio.bridge.TrafficFlow
typealias ProxyPinHistorySession = com.autojs6.studio.bridge.ProxyPinHistorySession
typealias LayoutNode = com.autojs6.studio.model.LayoutNode

/**
 * StudioState 拆分后共享的轻量数据类型（原为 StudioState 的内部类）。
 * 提到顶层后，各分组文件（扩展函数）可直接引用，无需 `StudioState.X` 限定。
 */


data class CodeLine(val text: String, val blockId: String?, val isEmptyMarker: Boolean)

internal data class AutoCand(val by: String, val value: String)

data class ToolParamField(
    val name: String,
    val type: String,
    val desc: String,
    val required: Boolean,
    val options: List<String> = emptyList()
)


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
