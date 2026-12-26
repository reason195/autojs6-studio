package com.autojs6.studio.ui

import com.autojs6.studio.bridge.CallMcpGatewayOptions
import com.autojs6.studio.bridge.McpServerId
import com.autojs6.studio.model.Ids
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * 「工具模块」：把常用的「MCP 工具 + 参数」保存成可复用模块，列表一键运行；
 * 多个模块按保存顺序「依次运行」即构成一个简单流程。
 *
 * 纯 Studio 侧能力：模块保存的是对设备的 MCP 工具调用（Studio 宿主发起），
 * 不写进 AutoJs6 脚本（脚本在手机端执行，运行时不同）。
 */
private const val TOOL_MODULES_PATH = "a6studio.toolmodules.v1"

/** 从本机私有存储读取已保存的工具模块（坏数据静默忽略）。 */
internal fun StudioState.loadToolModules() {
    val raw = platformRef.readTextFile(TOOL_MODULES_PATH) ?: return
    runCatching {
        val arr = Json.parseToJsonElement(raw) as? JsonArray ?: return
        toolModules = arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val tool = s("tool")
            if (tool.isBlank()) null else ToolModule(
                id = s("id").ifBlank { Ids.nextWith("tm") },
                name = s("name").ifBlank { tool },
                tool = tool,
                argsJson = s("args").ifBlank { "{}" },
                server = s("server").ifBlank { "autojs" }
            )
        }
    }
}

private fun StudioState.persistToolModules() {
    val arr = buildJsonArray {
        toolModules.forEach { m ->
            add(buildJsonObject {
                put("id", m.id); put("name", m.name); put("tool", m.tool); put("args", m.argsJson); put("server", m.server)
            })
        }
    }
    runCatching { platformRef.writeTextFile(TOOL_MODULES_PATH, arr.toString()) }
}

/** 用当前工具表单值拼出参数 JSON（数字/布尔按 schema 类型转换）。 */
private fun StudioState.buildToolArgsJson(): String {
    val obj = buildJsonObject {
        toolParamsFor(deviceToolNameDraft).forEach { p ->
            val raw = deviceToolParamValues[p.name]?.trim().orEmpty()
            if (raw.isNotEmpty()) {
                when (p.type.lowercase()) {
                    "number", "integer" -> put(p.name, raw.toDoubleOrNull() ?: 0.0)
                    "boolean" -> put(p.name, raw.equals("true", true))
                    else -> put(p.name, raw)
                }
            }
        }
    }
    return obj.toString()
}

fun StudioState.openToolModuleSave() {
    if (deviceToolNameDraft.isBlank()) { toast("先在工具列表里选一个工具"); return }
    toolModuleNameDraft = com.autojs6.studio.bridge.McpToolLabels.name(deviceToolNameDraft)
    toolModuleSaveOpen = true
}

fun StudioState.closeToolModuleSave() { toolModuleSaveOpen = false }

fun StudioState.confirmSaveToolModule() {
    if (deviceToolNameDraft.isBlank()) return
    val name = toolModuleNameDraft.trim().ifBlank { com.autojs6.studio.bridge.McpToolLabels.name(deviceToolNameDraft) }
    toolModules = toolModules + ToolModule(Ids.nextWith("tm"), name, deviceToolNameDraft, buildToolArgsJson(), deviceToolServer)
    persistToolModules()
    toolModuleSaveOpen = false
    toast("已保存工具模块：$name")
}

fun StudioState.deleteToolModule(id: String) {
    toolModules = toolModules.filterNot { it.id == id }
    persistToolModules()
}

private fun parseToolArgs(json: String): JsonObject =
    runCatching { Json.parseToJsonElement(json.ifBlank { "{}" }) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())

/** 待确认的高危工具模块调用：[single] 为 true 表示运行单个模块，否则运行整个流程。 */
data class PendingRiskyToolModule(val modules: List<ToolModule>, val single: Boolean)

/** 运行单个工具模块：高危工具先进入确认队列，确认后再执行。 */
fun StudioState.runToolModule(m: ToolModule) {
    if (deviceToolRunning) return
    if (m.server != "proxypin" && isRiskyDeviceTool(m.tool)) {
        pendingRiskyToolModule = PendingRiskyToolModule(listOf(m), single = true)
        return
    }
    executeToolModule(m)
}

/** 用户在确认框点「仍然执行」：放行刚才拦下的高危模块/流程。 */
fun StudioState.confirmPendingRiskyToolModule() {
    val pending = pendingRiskyToolModule ?: return
    pendingRiskyToolModule = null
    if (pending.single) pending.modules.firstOrNull()?.let { executeToolModule(it) }
    else executeToolFlow(pending.modules)
}

fun StudioState.cancelPendingRiskyToolModule() { pendingRiskyToolModule = null }

private fun StudioState.executeToolModule(m: ToolModule) {
    if (deviceToolRunning) return
    deviceToolRunning = true
    scope.launch {
        deviceToolResultName = m.tool
        deviceToolResult = "正在调用 ${m.name}（${com.autojs6.studio.bridge.McpToolLabels.name(m.tool)}）…"
        try {
            applyBridgeConfig()
            val isProxy = m.server == "proxypin"
            val resp = withContext(Dispatchers.Default) {
                mcpGateway.call(
                    CallMcpGatewayOptions(
                        serverId = if (isProxy) McpServerId.PROXYPIN else McpServerId.AUTOJS6,
                        method = "tools/call",
                        toolName = m.tool,
                        args = parseToolArgs(m.argsJson),
                        endpointUrl = if (isProxy) proxyPinUrl else bridgeUrl,
                        allowLocal = true,
                        authToken = if (isProxy) proxyPinToken else bridgeToken
                    )
                )
            }
            deviceToolResult = if (resp.ok) "成功（${resp.latencyMs}ms）：\n" + resp.data.toString().take(6000)
            else "失败：${resp.errorMessage}"
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            deviceToolResult = "调用失败：${e.message}"
        } finally {
            deviceToolRunning = false
        }
    }
}

/** 依次运行全部工具模块（简单流程）。流程含高危工具时先汇总确认一次。 */
fun StudioState.runAllToolModules() {
    if (toolFlowRunning) return
    val modules = toolModules
    if (modules.isEmpty()) { toast("还没有工具模块，先把工具+参数保存为模块"); return }
    if (modules.any { it.server != "proxypin" && isRiskyDeviceTool(it.tool) }) {
        pendingRiskyToolModule = PendingRiskyToolModule(modules, single = false)
        return
    }
    executeToolFlow(modules)
}

private fun StudioState.executeToolFlow(modules: List<ToolModule>) {
    if (toolFlowRunning) return
    toolFlowRunning = true
    scope.launch {
        toolFlowResult = ""
        val sb = StringBuilder()
        try {
            applyBridgeConfig()
            for ((i, m) in modules.withIndex()) {
                sb.append("▶ ${i + 1}. ${m.name}（${com.autojs6.studio.bridge.McpToolLabels.name(m.tool)}）\n")
                val isProxy = m.server == "proxypin"
                val resp = runSuspendCatching {
                    withContext(Dispatchers.Default) {
                        mcpGateway.call(
                            CallMcpGatewayOptions(
                                serverId = if (isProxy) McpServerId.PROXYPIN else McpServerId.AUTOJS6,
                                method = "tools/call",
                                toolName = m.tool,
                                args = parseToolArgs(m.argsJson),
                                endpointUrl = if (isProxy) proxyPinUrl else bridgeUrl,
                                allowLocal = true,
                                authToken = if (isProxy) proxyPinToken else bridgeToken
                            )
                        )
                    }
                }.getOrNull()
                sb.append(
                    if (resp?.ok == true) "   成功（${resp.latencyMs}ms）\n"
                    else "   失败：${resp?.errorMessage ?: "异常"}\n"
                )
                toolFlowResult = sb.toString()
            }
        } finally {
            toolFlowRunning = false
        }
    }
}
