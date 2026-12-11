package com.autojs6.studio.bridge

/**
 * Bridge failures carry a machine-readable [code] so the UI can give actionable advice
 * (timeouts on the phone MCP server have a very specific recovery path).
 */
class BridgeException(
    message: String,
    val code: String = "UNKNOWN",
    val retryAfterMs: Long = 0
) : Exception(message)

data class McpToolResult(
    val text: String,
    val content: List<McpContent> = emptyList(),
    val isError: Boolean = false,
    val structuredContent: kotlinx.serialization.json.JsonObject? = null
)

data class McpContent(
    val type: String,
    val text: String? = null,
    val data: String? = null,        // base64 image payload
    val mimeType: String? = null
)

data class ScreenCapture(
    val base64: String,
    val mimeType: String,
    val metaJson: String
)

data class UiFindResult(
    val count: Int,
    val returned: Int,
    val truncated: Boolean,
    val nodesJson: String
)

/** AutoJs6 6.8.x 插件就绪状态（来自 device_info.plugins / pluginTools）。 */
data class DevicePluginStatus(
    val id: String,
    val name: String,
    val available: Boolean,
    val activePlugins: List<String> = emptyList(),
    val hint: String = ""
)

/** MCP Resource 元信息（如离线文档插件 `autojs6://docs/{+path}`）。 */
data class McpResourceItem(
    val uri: String,
    val name: String,
    val description: String = "",
    val mimeType: String = ""
)

/** 设备工作区脚本/文件条目（来自 files_list / script_catalog）。 */
data class DeviceScriptEntry(
    val name: String,
    val path: String,
    val isDir: Boolean = false,
    val size: Long = 0L
)

/** `files_list` 单次响应（含服务端是否截断标记）。 */
data class DeviceFilesListPage(
    val entries: List<DeviceScriptEntry>,
    val truncated: Boolean = false
)

/** Device info shown on the 真机 page. */
data class DeviceInfo(
    val manufacturer: String = "",
    val model: String = "",
    val androidRelease: String = "",
    val androidApi: String = "",
    val versionName: String = "",
    val versionCode: String = "",
    val plugin: String = "",
    val pluginId: String = "",
    val process: String = "",
    val time: String = "",
    /** True when AutoJs6's accessibility service is running — selectors never work without it. */
    val accessibilityReady: Boolean = false,
    val batteryPercent: String = "",
    val plugins: List<DevicePluginStatus> = emptyList(),
    /** 屏幕分辨率（像素）；0 表示插件没报告。诊断用它判断坐标积木是否越界。 */
    val screenWidth: Int = 0,
    val screenHeight: Int = 0
) {
    val label: String
        get() = listOf(manufacturer, model).filter { it.isNotBlank() }.joinToString(" ").ifBlank { "未知设备" }
}

/** Current-foreground-window summary, used to detect screen changes before writing a selector. */
data class WindowInfo(val packageName: String = "", val activityName: String = "")

/** 目标设备屏幕像素尺寸；坐标手势按它换算，避免写死分辨率。 */
data class ScreenSize(val width: Int = 0, val height: Int = 0) {
    val usable: Boolean get() = width > 0 && height > 0
}

/**
 * device_info 里的屏幕分辨率。新插件放在 `display.{width,height}` 或 `screen.{width,height}`，
 * 旧版是平铺的 `screenWidth` / `screenHeight`；都没有（或不是数字）就返回 0，表示未知。
 */
fun screenSizeOf(root: kotlinx.serialization.json.JsonObject): Pair<Int, Int> {
    val d = (root["display"] ?: root["screen"]) as? kotlinx.serialization.json.JsonObject
    fun dim(key: String, flat: String) =
        ((d?.get(key) ?: root[flat]) as? kotlinx.serialization.json.JsonPrimitive)
            ?.content?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }?.toInt() ?: 0
    return dim("width", "screenWidth") to dim("height", "screenHeight")
}
