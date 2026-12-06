package com.autojs6.studio.ui

/**
 * StudioState 拆分后共享的轻量数据类型（原为 StudioState 的内部类）。
 * 提到顶层后，各分组文件（扩展函数）可直接引用，无需 `StudioState.X` 限定。
 */
data class TrafficFlow(
    val flowId: String,
    val method: String,
    val url: String,
    val domain: String,
    val path: String,
    val status: Int = 0,
    val durationMs: Int = -1,
    val responseSize: Int = 0,
    val isWebSocket: Boolean = false
)

/** ProxyPin 已保存的历史抓包会话条目（来自 `list_histories`）。 */
data class ProxyPinHistorySession(
    val id: Long,
    val name: String,
    val requestCount: Int = 0
)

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
 * 从 ui_dump(json) + ui_find 补充解析出的一个界面节点，用于「可点击的 layouts」列表：
 * 保留缩进层级、类名、原始 text/desc（不 trim 尾随空格，如 "国家补贴×超级补贴, "）、id、bounds，
 * 以及通过祖先栈算出的可点击父容器步数（clickableAncestorSteps，即 AutoJs6 的 compass("pN")）
 * 与是否存在可点击子节点（clickableDescendant）。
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
    val bottom: Int,
    /** 自身 clickable=true 时为 0；向上第 N 层祖先可点击时为 N（对应 compass("pN")）；无则为 -1。 */
    val clickableAncestorSteps: Int = if (clickable) 0 else -1,
    /** 子树中存在 clickable=true 节点（如卡片容器本身不可点但内部子容器可点）。 */
    val clickableDescendant: Boolean = false,
    /** 在父容器中的子节点下标（来自 ui_dump `index`，用于 AutoJs6 compass 兄弟 `s>N`/`s<N` 与子节点 `cN` 相对路径）。 */
    val indexInParent: Int = -1,
    /** 在当前布局节点列表中的父节点下标（-1 表示根节点或未知，支持布局分析器「选父节点 ↑」逐级上爬）。 */
    val parentIndex: Int = -1
) {
    /** 优先 text，其次 desc，再次 id 名，最后类名——仅用于 UI 列表展示（已去首尾空白）。 */
    val label: String
        get() = when {
            text.isNotBlank() -> text.trim()
            desc.isNotBlank() -> desc.trim()
            id.isNotBlank() -> id.substringAfterLast('/')
            else -> className.substringAfterLast('.')
        }

    /** 供选择器/点击使用的原始文案（保留尾随空格与标点，不做 trim）。 */
    val rawSelectorValue: String
        get() = when {
            text.isNotBlank() -> text
            desc.isNotBlank() -> desc
            else -> ""
        }

    /** 来自 OCR 识别的视觉文本框（带屏幕 bounds）。 */
    val isOcrOnly: Boolean get() = className.startsWith("OCR:")

    /** 仅来自视觉检测（YOLO / OCR）的虚拟框，不属于 Android 无障碍节点树。 */
    val isVisualOnly: Boolean get() = className.startsWith("YOLO:") || isOcrOnly

    val selectorBy: String
        get() = when {
            isVisualOnly -> ""
            text.isNotBlank() -> "text"
            desc.isNotBlank() -> "desc"
            else -> ""
        }

    /** AutoJs6 compass 路径（如 "p2"），仅在自身不可点但存在可点击祖先时非空。 */
    val compassPath: String
        get() = if (!clickable && clickableAncestorSteps > 0) "p$clickableAncestorSteps" else ""

    /** 综合可点性：自身可点、存在可点父容器或存在可点子容器。 */
    val effectiveClickable: Boolean
        get() = clickable || clickableAncestorSteps > 0 || clickableDescendant

    /** 能被脚本积木定位的节点：有 text 或 desc 且非纯视觉框（kitClick/kitWaitFor 只支持无障碍节点）。 */
    val locatable: Boolean get() = !isVisualOnly && (text.isNotBlank() || desc.isNotBlank())

    val shortClass: String get() = className.substringAfterLast('.').ifBlank { "View" }
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    val hasValidBounds: Boolean get() = right > left && bottom > top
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
