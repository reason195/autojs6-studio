package com.autojs6.studio.bridge

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** 已登记的 `@agent` 脚本目录条目（来自 `script_catalog`）。 */
data class RegisteredAgentScript(
    val id: String,
    val path: String,
    val description: String = "",
    val risk: String = "normal",
    val confirm: String = "never",
    val timeoutMs: Long = 60_000L,
    val parametersSchema: JsonObject? = null,
    val tags: List<String> = emptyList()
) {
    val requiresConfirm: Boolean
        get() = confirm.equals("before-run", ignoreCase = true) || risk.equals("sensitive", ignoreCase = true)
}

/** MCP Prompt 元信息（来自 `prompts/list`）。 */
data class McpPromptItem(
    val name: String,
    val description: String = "",
    val arguments: List<String> = emptyList()
)

/**
 * `McpClient` 面向 AutoJs6 `6.8.1` + MCP Server `1.4.0` 的强类型扩展方法：
 * 拆成独立文件，保持 `McpClient.kt` 在单文件预算内，同时集中提供结构化脚本执行、
 * 游标日志、紧凑快照、`ui_wait_for`、`editor_open`、`script_catalog` 与 `prompts` 能力。
 */

/** 结构化运行脚本（超 96 KiB Binder 预算时自动走分片落盘 + `script_run_file`）。 */
suspend fun McpClient.runScriptStructured(source: String, name: String): ScriptRunOutcome {
    val raw = runScript(source, name)
    return parseScriptRunOutcome(raw)
}

/** 游标增量拉取控制台输出（对齐 MCP Server `console_tail` 的 `sinceId` / `level` / `nextSinceId`）。 */
suspend fun McpClient.consoleTailPage(
    lines: Int = 120,
    sinceId: Long? = null,
    level: String? = null,
    timeoutMs: Long = 10_000
): ConsoleTailPage {
    val r = callTool("console_tail", buildJsonObject {
        put("lines", lines.coerceIn(1, 500))
        if (sinceId != null && sinceId > 0) put("sinceId", sinceId)
        if (!level.isNullOrBlank()) put("level", level)
    }, timeoutMs = timeoutMs)
    return parseConsoleTailPage(r.text, r.structuredContent)
}

/** 列出真机当前正在运行的脚本（`script_list`）。 */
suspend fun McpClient.scriptList(timeoutMs: Long = 8_000): List<RunningScriptEntry> {
    val r = callTool("script_list", buildJsonObject { }, timeoutMs = timeoutMs)
    return parseScriptList(r.text, r.structuredContent)
}

/**
 * 读取紧凑文本格式界面树（`ui_dump(format="text")`），返回带 `snapshotId` 与 `#n` 节点引用的结果。
 * 配合 `screenCapture(annotate = true)` 可实现 Set-of-Mark 视觉控机。
 */
suspend fun McpClient.uiDumpCompact(
    maxNodes: Int = 400,
    maxDepth: Int = 32,
    visibleOnly: Boolean = true,
    window: String = "active",
    timeoutMs: Long = 15_000
): CompactDumpResult {
    val safeWindow = if (window == "all") "all" else "active"
    val r = callTool("ui_dump", buildJsonObject {
        put("format", "text")
        put("maxNodes", maxNodes.coerceIn(1, 400))
        put("maxDepth", maxDepth.coerceIn(1, 32))
        put("visibleOnly", visibleOnly)
        if (safeWindow != "active") put("window", safeWindow)
    }, timeoutMs = timeoutMs)
    return parseCompactUiDump(r.text, r.structuredContent)
}

/** 等待匹配选择器的节点出现（`appear`）或消失（`disappear`）。 */
suspend fun McpClient.uiWaitFor(
    selector: JsonObject,
    state: String = "appear",
    timeoutMs: Long = 10_000
): McpToolResult {
    val safeState = if (state == "disappear") "disappear" else "appear"
    val clamped = timeoutMs.coerceIn(500L, 60_000L)
    return callTool("ui_wait_for", buildJsonObject {
        put("selector", selector)
        put("state", safeState)
        put("timeoutMs", clamped)
    }, timeoutMs = clamped + 5_000L)
}

/** 向指定节点输入文本（`ui_set_text`），支持 `nodeRef` 或 `selector`。 */
suspend fun McpClient.uiSetText(
    text: String,
    selector: JsonObject? = null,
    nodeRef: String? = null,
    snapshotId: String? = null,
    append: Boolean = false,
    timeoutMs: Long = 10_000
): McpToolResult {
    require(!nodeRef.isNullOrBlank() || selector != null) { "ui_set_text 需要提供 nodeRef 或 selector" }
    return callTool("ui_set_text", buildJsonObject {
        put("text", text)
        if (!nodeRef.isNullOrBlank()) {
            put("nodeRef", nodeRef)
            if (!snapshotId.isNullOrBlank()) put("snapshotId", snapshotId)
        } else if (selector != null) {
            put("selector", selector)
        }
        if (append) put("append", true)
    }, timeoutMs = timeoutMs)
}

/** 在手机 AutoJs6 内置编辑器中打开工作区文件并定位到指定行/列（1-based）。 */
suspend fun McpClient.editorOpen(path: String, line: Int = 1, column: Int = 1, timeoutMs: Long = 10_000): McpToolResult =
    callTool("editor_open", buildJsonObject {
        put("path", path.trim())
        put("line", line.coerceAtLeast(1))
        put("column", column.coerceAtLeast(1))
    }, timeoutMs = timeoutMs)

/** 列出手机工作区已登记的 `@agent` 脚本（`script_catalog`）。 */
suspend fun McpClient.scriptCatalog(query: String = "", limit: Int = 50, timeoutMs: Long = 12_000): List<RegisteredAgentScript> {
    val r = callTool("script_catalog", buildJsonObject {
        if (query.isNotBlank()) put("query", query.trim())
        put("limit", limit.coerceIn(1, 200))
    }, timeoutMs = timeoutMs)
    val root = r.structuredContent
        ?: runCatching { kotlinx.serialization.json.Json.parseToJsonElement(r.text) as? JsonObject }.getOrNull()
        ?: return emptyList()
    val arr = root["scripts"] as? JsonArray ?: return emptyList()
    return arr.mapNotNull { el ->
        val o = el as? JsonObject ?: return@mapNotNull null
        val path = (o["path"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val id = (o["id"] as? JsonPrimitive)?.contentOrNull.orEmpty().ifBlank { path }
        if (path.isBlank()) return@mapNotNull null
        val tags = (o["tags"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        RegisteredAgentScript(
            id = id,
            path = path,
            description = (o["description"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
            risk = (o["risk"] as? JsonPrimitive)?.contentOrNull ?: "normal",
            confirm = (o["confirm"] as? JsonPrimitive)?.contentOrNull ?: "never",
            timeoutMs = (o["timeoutMs"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 60_000L,
            parametersSchema = o["parameters"] as? JsonObject,
            tags = tags
        )
    }
}

/** 按路径或 id 运行已登记的 `@agent` 脚本（`script_registered_run`）。 */
suspend fun McpClient.scriptRegisteredRun(
    path: String? = null,
    id: String? = null,
    arguments: JsonObject = buildJsonObject { },
    timeoutMs: Long = 60_000L
): McpToolResult {
    require(!path.isNullOrBlank() || !id.isNullOrBlank()) { "script_registered_run 必须提供 path 或 id" }
    val clamped = timeoutMs.coerceIn(1_000L, 300_000L)
    return callTool("script_registered_run", buildJsonObject {
        if (!path.isNullOrBlank()) put("path", path.trim()) else put("id", id!!.trim())
        if (arguments.isNotEmpty()) put("arguments", arguments)
        put("timeoutMs", clamped)
    }, timeoutMs = clamped + 10_000L)
}

/** 列出 MCP 服务端提供的提示词模板（`prompts/list`）。 */
suspend fun McpClient.listPrompts(timeoutMs: Long = 10_000): List<McpPromptItem> {
    ensureReady()
    val res = rpc("prompts/list", buildJsonObject { }, timeoutMs) as? JsonObject ?: return emptyList()
    val arr = res["prompts"] as? JsonArray ?: return emptyList()
    return arr.mapNotNull { el ->
        val o = el as? JsonObject ?: return@mapNotNull null
        val name = (o["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        if (name.isBlank()) return@mapNotNull null
        val args = (o["arguments"] as? JsonArray)?.mapNotNull { arg ->
            ((arg as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull
        }.orEmpty()
        McpPromptItem(
            name = name,
            description = (o["description"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
            arguments = args
        )
    }
}

/** 获取指定 MCP Prompt 的展开文本（`prompts/get`，如 `write_autojs6_script` / `automate_task` / `debug_selector`）。 */
suspend fun McpClient.getPrompt(
    name: String,
    arguments: Map<String, String> = emptyMap(),
    timeoutMs: Long = 10_000
): String {
    ensureReady()
    val res = rpc("prompts/get", buildJsonObject {
        put("name", name)
        if (arguments.isNotEmpty()) {
            put("arguments", buildJsonObject {
                arguments.forEach { (k, v) -> put(k, v) }
            })
        }
    }, timeoutMs) as? JsonObject ?: return ""
    val messages = res["messages"] as? JsonArray ?: return ""
    return messages.mapNotNull { el ->
        val content = (el as? JsonObject)?.get("content") as? JsonObject
        (content?.get("text") as? JsonPrimitive)?.contentOrNull
    }.joinToString("\n\n")
}
