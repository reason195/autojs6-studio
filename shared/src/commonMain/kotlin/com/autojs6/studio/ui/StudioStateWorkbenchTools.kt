package com.autojs6.studio.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.autojs6.studio.ai.LlmConfig
import com.autojs6.studio.ai.LlmProviderId
import com.autojs6.studio.bridge.BridgeException
import com.autojs6.studio.bridge.CallMcpGatewayOptions
import com.autojs6.studio.bridge.McpClient
import com.autojs6.studio.bridge.McpServerId
import com.autojs6.studio.bridge.ProxyPinFlow
import com.autojs6.studio.config.StudioAppIds
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.model.Ids
import com.autojs6.studio.runtime.appendCapped
import com.autojs6.studio.step.StepEntry
import com.autojs6.studio.step.TemplateStep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

    // ---- 工作台增强：选 App 启动 / AI 深链 / OCR / layouts ----

// 真机 MCP 工具调用、已装应用加载与 ProxyPin 抓包分析（从 StudioStateWorkbench.kt 拆出）。

    fun StudioState.listDeviceTools() {
        applyBridgeConfig()
        deviceToolsText = "正在读取工具清单…"
        scope.launch {
            try {
                val all = LinkedHashMap<String, String>()
                val schemas = LinkedHashMap<String, JsonObject>()
                var cursor: String? = null
                var pages = 0
                var lastError: String? = null
                // MCP 的 tools/list 可能分页：每页 20 个并带 nextCursor，必须循环取完。
                do {
                    pages++
                    val cur = cursor
                    val resp = withContext(Dispatchers.Default) {
                        mcpGateway.call(
                            CallMcpGatewayOptions(
                                serverId = McpServerId.AUTOJS6,
                                method = "tools/list",
                                endpointUrl = bridgeUrl,
                                allowLocal = true,
                                authToken = bridgeToken,
                                args = buildJsonObject { if (!cur.isNullOrBlank()) put("cursor", cur) }
                            )
                        )
                    }
                    if (!resp.ok) { lastError = resp.errorMessage; break }
                    val obj = resp.data as? JsonObject
                    val arr = obj?.get("tools") as? JsonArray
                    arr?.forEach { el ->
                        val jo = el as? JsonObject ?: return@forEach
                        val n = (jo["name"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
                        val d = (jo["description"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                        all[n] = d
                        (jo["inputSchema"] as? JsonObject)?.let { schemas[n] = it }
                    }
                    cursor = (obj?.get("nextCursor") as? JsonPrimitive)?.contentOrNull
                } while (!cursor.isNullOrBlank() && pages < 10)

                deviceToolNames = all.keys.toList()
                deviceToolDescriptions = all
                deviceToolSchemas = schemas
                deviceToolParamValues = emptyMap()
                if (deviceToolNameDraft.isBlank()) deviceToolNameDraft = deviceToolNames.firstOrNull().orEmpty()
                // ProxyPin 工具（43 个）：单独取一份，供「工具」页第二个分组。
                // 失败原因必须留下来：以前静默吞掉，界面上只显示「ProxyPin 工具（0）」，
                // 看不出是没配置、没联网还是被网关拦了。
                proxyPinToolsError = ""
                runCatching {
                    val pNames = mutableListOf<String>()
                    val pDescs = LinkedHashMap<String, String>()
                    val pSchemas = LinkedHashMap<String, JsonObject>()
                    var pCursor: String? = null
                    var pPages = 0
                    do {
                        pPages++
                        val pc = pCursor
                        val pr = mcpGateway.call(
                            CallMcpGatewayOptions(
                                serverId = McpServerId.PROXYPIN,
                                method = "tools/list",
                                endpointUrl = proxyPinUrl,
                                allowLocal = true,
                                authToken = proxyPinToken,
                                args = buildJsonObject { if (!pc.isNullOrBlank()) put("cursor", pc) }
                            )
                        )
                        if (!pr.ok) {
                            proxyPinToolsError = pr.errorMessage?.takeIf { it.isNotBlank() }
                                ?: "ProxyPin 工具清单读取失败（${pr.errorKind?.id ?: "unknown"}）"
                            break
                        }
                        val po = pr.data as? JsonObject
                        (po?.get("tools") as? JsonArray)?.forEach { el ->
                            val jo = el as? JsonObject ?: return@forEach
                            val n = (jo["name"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
                            pNames += n
                            pDescs[n] = (jo["description"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                            (jo["inputSchema"] as? JsonObject)?.let { pSchemas[n] = it }
                        }
                        pCursor = (po?.get("nextCursor") as? JsonPrimitive)?.contentOrNull
                    } while (!pCursor.isNullOrBlank() && pPages < 10)
                    if (pNames.isNotEmpty()) {
                        proxyPinToolNames = pNames
                        proxyPinToolDescriptions = pDescs
                        proxyPinToolSchemas = pSchemas
                    } else if (proxyPinToolsError.isBlank()) {
                        proxyPinToolsError = "ProxyPin 已连接，但没有返回工具清单"
                    }
                }.onFailure {
                    proxyPinToolsError = "ProxyPin 工具清单读取异常：${it.message}"
                }
                deviceToolsText = when {
                    lastError != null && all.isEmpty() -> "读取工具清单失败：$lastError"
                    all.isEmpty() -> "该版本没有返回工具清单（可能是旧版 MCP 插件）"
                    // 成功时不打印任何清单文案：工具都在「直接调用工具」的下拉里，页面不用再列一遍。
                    else -> ""
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                deviceToolsText = "读取工具清单失败：${e.message}"
            }
        }
    }

    /** 直接调用任意真机 MCP 工具：工具名 + JSON 参数，结果脱敏后显示。 */
    fun StudioState.runDeviceTool(name: String, argsJson: String) {
        if (deviceToolRunning) return
        val tool = name.trim()
        if (tool.isEmpty()) { deviceToolResult = "先填工具名，或点上面的「工具清单」挑一个"; return }
        deviceToolRunning = true
        scope.launch {
            deviceToolResult = "正在调用 $tool …"
            try {
                val argsObj = runCatching {
                    Json.parseToJsonElement(argsJson.ifBlank { "{}" }) as? JsonObject
                }.getOrNull() ?: throw IllegalArgumentException("参数必须是 JSON 对象，例如 {\"lines\": 20}")
                applyBridgeConfig()
                val resp = withContext(Dispatchers.Default) {
                    mcpGateway.call(
                        CallMcpGatewayOptions(
                            serverId = if (deviceToolServer == "proxypin") McpServerId.PROXYPIN else McpServerId.AUTOJS6,
                            method = "tools/call",
                            toolName = tool,
                            args = argsObj,
                            endpointUrl = if (deviceToolServer == "proxypin") proxyPinUrl else bridgeUrl,
                            allowLocal = true,
                            authToken = if (deviceToolServer == "proxypin") proxyPinToken else bridgeToken
                        )
                    )
                }
                deviceToolResult = if (resp.ok) {
                    val text = resp.data.toString()
                    "成功（${resp.latencyMs}ms）：\n" + text.take(6000)
                } else {
                    "失败：${resp.errorMessage}"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                deviceToolResult = "调用失败：${e.message}"
            } finally {
                deviceToolRunning = false
            }
        }
    }


    /** 按工具的 inputSchema 生成表单字段：用户只点选/填值，不再手写 JSON。 */
    fun StudioState.toolParamsFor(name: String): List<ToolParamField> {
        val schemas = if (deviceToolServer == "proxypin") proxyPinToolSchemas else deviceToolSchemas
        val schema = schemas[name] ?: return emptyList()
        val props = schema["properties"] as? JsonObject ?: return emptyList()
        val required = (schema["required"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty().toSet()
        return props.map { (k, v) ->
            val o = v as? JsonObject
            val type = (o?.get("type") as? JsonPrimitive)?.contentOrNull.orEmpty().ifBlank { "string" }
            val desc = (o?.get("description") as? JsonPrimitive)?.contentOrNull.orEmpty()
            val options = (o?.get("enum") as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            ToolParamField(k, type, desc, k in required, options)
        }
    }

    fun StudioState.setToolParam(name: String, value: String) {
        deviceToolParamValues = deviceToolParamValues + (name to value)
    }

    /**
     * 工具参数的可选预置项，供「可编辑下拉」使用：
     *  - enum 参数：schema 给出的全部枚举值；
     *  - boolean：true / false；
     *  - 其他：类型化示例 + 本工具表单已输入过的历史值，真正做到免手输。
     * 历史值按「工具名.参数名」隔离，避免不同工具的同类参数（如 script_catalog.limit 与
     * ui_dump.limit）互相串值。
     */
    fun StudioState.toolParamPresets(toolName: String, p: ToolParamField): List<String> {
        if (p.options.isNotEmpty()) return p.options
        val presets = LinkedHashSet<String>()
        // 历史值优先：同工具之前填过的参数放最前
        val history = deviceToolParamHistory[historyKey(toolName, p.name)].orEmpty()
        presets += history

        // 按高频参数名给出开箱即用的推荐默认值，减少手填成本
        val lowerName = p.name.lowercase()
        when (lowerName) {
            "lines" -> presets += listOf("30", "50", "100")
            "limit", "maxcount", "count" -> presets += listOf("20", "50", "100")
            "maxnodes" -> presets += listOf("200", "400")
            "maxdepth" -> presets += listOf("24", "32")
            "visibleonly" -> presets += listOf("true", "false")
            "image" -> presets += listOf("screen")
            "quality" -> presets += listOf("65", "80")
            "maxwidth" -> presets += listOf("720", "1080")
            "timeout", "timeoutms" -> presets += listOf("3000", "5000", "10000")
            "key" -> presets += listOf("back", "home", "recents")
            "direction" -> presets += listOf("forward", "backward")
            "path", "dir", "directory" -> presets += listOf("/sdcard/脚本", "/sdcard")
            "packagename", "pkg" -> if (stepTargetPkg.isNotBlank()) presets += stepTargetPkg
            "domain", "host" -> if (proxyPinDomainFilter.isNotBlank()) presets += proxyPinDomainFilter
        }

        when (p.type.lowercase()) {
            "boolean" -> { presets += "true"; presets += "false" }
            "number", "integer" -> presets += listOf("0", "1", "10", "100", "30000", "60000")
            "string", "object", "array" -> {
                presets += listOf("", "{}", "[]")
            }
        }
        return presets.toList()
    }

    /** 为参数选一个开箱即用的推荐默认值（仅在安全、确定有意义的场景自动填入）。 */
    internal fun StudioState.recommendedParamDefault(toolName: String, p: ToolParamField): String? {
        val historyFirst = deviceToolParamHistory[historyKey(toolName, p.name)]?.firstOrNull()?.trim()
        if (!historyFirst.isNullOrEmpty()) return historyFirst
        if (p.options.isNotEmpty()) return p.options.first()
        val lowerName = p.name.lowercase()
        return when (lowerName) {
            "lines" -> "30"
            "limit", "maxcount", "count" -> "20"
            "maxnodes" -> "200"
            "maxdepth" -> "24"
            "visibleonly" -> "true"
            "image" -> "screen"
            "quality" -> "65"
            "maxwidth" -> "720"
            "timeout", "timeoutms" -> "3000"
            "key" -> "back"
            "direction" -> "forward"
            "path", "dir", "directory" -> if (toolName.startsWith("files_")) "/sdcard/脚本" else null
            "packagename", "pkg" -> stepTargetPkg.takeIf { it.isNotBlank() }
            "domain", "host" -> proxyPinDomainFilter.takeIf { it.isNotBlank() }
            else -> null
        }
    }

    /** 记录工具参数填过的值（内存，重启即清，仅用于下拉预置）。 */

    internal fun StudioState.historyKey(toolName: String, paramName: String): String = "$toolName.$paramName"

    fun StudioState.rememberToolParamValue(toolName: String, p: ToolParamField, v: String) {
        val t = v.trim()
        if (t.isEmpty()) return
        val list = deviceToolParamHistory.getOrPut(historyKey(toolName, p.name)) { mutableListOf() }
        if (t in list) list.remove(t)
        list.add(0, t)
        if (list.size > 6) list.removeAt(list.size - 1)
    }

    /** 从下拉列表选中工具名：切好来源并自动预填推荐默认参数，做到点开即可直接运行。 */
    fun StudioState.selectDeviceTool(name: String, preferredServer: String? = null) {
        deviceToolNameDraft = name
        deviceToolServer = when {
            preferredServer != null -> preferredServer
            name in proxyPinToolNames && name !in deviceToolNames -> "proxypin"
            else -> "autojs"
        }
        val defaults = LinkedHashMap<String, String>()
        toolParamsFor(name).forEach { p ->
            recommendedParamDefault(name, p)?.let { defaults[p.name] = it }
        }
        deviceToolParamValues = defaults
        deviceToolArgsDraft = "{}"
    }

    /** 一键傻瓜式执行指定服务器的 MCP 工具（免手填参数，直接回显脱敏结果）。 */
    fun StudioState.runQuickMcpTool(
        server: String,
        tool: String,
        argsObj: JsonObject = buildJsonObject {}
    ) {
        if (deviceToolRunning) return
        deviceToolServer = server
        deviceToolNameDraft = tool
        deviceToolArgsDraft = argsObj.toString()
        runDeviceToolJson(tool, argsObj)
    }

    /** 当前选中工具的说明：按来源服务器取对应描述。 */
    fun StudioState.currentToolDescription(tool: String): String =
        if (deviceToolServer == "proxypin") proxyPinToolDescriptions[tool].orEmpty()
        else deviceToolDescriptions[tool].orEmpty()

    /** 用表单值拼出 JSON 参数并调用；数字/开关按 schema 类型转换。 */
    fun StudioState.runDeviceToolFromForm(name: String) {
        val tool = name.trim()
        if (tool.isEmpty()) { deviceToolResult = "先点「工具清单」并选一个工具"; return }
        val args = buildJsonObject {
            toolParamsFor(tool).forEach { p ->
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
        runDeviceToolJson(tool, args)
    }

    internal fun StudioState.runDeviceToolJson(tool: String, argsObj: JsonObject) {
        if (deviceToolRunning) return
        // 高危工具统一在这里拦一次：任何入口（快捷按钮 / 工具卡片 / 手填表单）
        // 都必须先经过 pendingRiskyTool 的确认，不能再有“一键直发”的旁路。
        if (isRiskyDeviceTool(tool)) {
            pendingRiskyTool = tool to argsObj
            return
        }
        executeDeviceToolJson(tool, argsObj)
    }

    /** 用户在确认框点「仍然执行」：放行刚才拦下的高危调用。 */
    fun StudioState.confirmPendingRiskyTool() {
        val (tool, args) = pendingRiskyTool ?: return
        pendingRiskyTool = null
        executeDeviceToolJson(tool, args)
    }

    fun StudioState.cancelPendingRiskyTool() { pendingRiskyTool = null }

    internal fun StudioState.executeDeviceToolJson(tool: String, argsObj: JsonObject) {
        if (deviceToolRunning) return
        deviceToolRunning = true
        scope.launch {
            // 结果标题跟着「真正执行过的工具」走：高危工具被拦下又取消时，
            // 不能把上一次的结果改标题成「停止全部脚本 · 成功」，那会骗用户。
            deviceToolResultName = tool
            deviceToolResult = "正在调用 $tool …"
            try {
                applyBridgeConfig()
                val resp = withContext(Dispatchers.Default) {
                    mcpGateway.call(
                        CallMcpGatewayOptions(
                            serverId = if (deviceToolServer == "proxypin") McpServerId.PROXYPIN else McpServerId.AUTOJS6,
                            method = "tools/call",
                            toolName = tool,
                            args = argsObj,
                            endpointUrl = if (deviceToolServer == "proxypin") proxyPinUrl else bridgeUrl,
                            allowLocal = true,
                            authToken = if (deviceToolServer == "proxypin") proxyPinToken else bridgeToken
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

    /** 读取已安装应用列表，供分步搭建「选目标 App」使用。 */
    fun StudioState.loadInstalledApps() {
        if (appsLoading) return
        scope.launch {
            appsLoading = true
            stepStatus = "正在读取已装应用…"
            try {
                applyBridgeConfig()
                installedApps = withContext(Dispatchers.Default) {
                    kotlinx.coroutines.withTimeoutOrNull(20_000) { bridge.listApps() } ?: throw BridgeException("读取应用列表超时（20s）", "TIMEOUT")
                }.sortedBy { it.second.lowercase() }
                if (installedApps.isEmpty()) {
                    val msg = "没读到应用列表：请确认 AutoJs6 MCP 的 app_list 工具可用（工具组已开）"
                    stepStatus = msg
                    toast(msg)
                } else {
                    stepStatus = "已读取 ${installedApps.size} 个应用，点击即可启动并识别"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = "读取应用列表失败：${safeErrorMessage(e)}"
                stepStatus = msg
                toast(msg)
            } finally {
                appsLoading = false
            }
        }
    }

    /** 拉取/解析失败时清掉上一台设备的抓包结果，避免继续用旧数据生成请求。 */
    internal fun StudioState.clearTrafficCapture() {
        trafficDomains = emptyList()
        trafficEndpoints = emptyList()
        trafficFlows = emptyList()
        trafficParamValues = emptyMap()
        trafficParamOriginal = emptyMap()
        trafficPayloadRaw = "{}"
        lastTrafficReport = null
    }

    fun StudioState.autoAnalyzeProxyPin() {
        if (aiBusy) return
        aiBusy = true
        scope.launch {
            trafficStatus = "正在读取 ProxyPin 抓包…"
            try {
                proxyPin.configure(proxyPinUrl, proxyPinToken, allowLocal = true)
                val resp = withContext(Dispatchers.Default) {
                    proxyPin.listHttpFlows(
                        domain = proxyPinDomainFilter,
                        limit = 50,
                        historyId = selectedProxyPinHistoryId
                    )
                }
                if (!resp.ok) {
                    clearTrafficCapture()
                    trafficStatus = "读取抓包失败：${resp.errorMessage}"
                    return@launch
                }
                lastTrafficReport = resp.redactionReport
                val flows = ((resp.data as? JsonObject)?.get("flows") as? JsonArray) ?: JsonArray(emptyList())
                val tf = parseTrafficFlowsArray(flows)
                val doms = LinkedHashSet<String>()
                val eps = LinkedHashSet<String>()
                tf.forEach { item ->
                    if (item.domain.isNotBlank()) doms += item.domain
                    if (item.path.isNotBlank()) eps += "${item.method} ${item.path}"
                }
                trafficDomains = doms.toList().take(12)
                trafficEndpoints = eps.toList().take(30)
                trafficFlows = tf
                if (selectedTrafficFlowId.isBlank() || tf.none { it.flowId == selectedTrafficFlowId }) {
                    selectedTrafficFlowId = tf.firstOrNull { it.method.uppercase() in setOf("POST", "PUT", "PATCH") }?.flowId
                        ?: tf.firstOrNull()?.flowId.orEmpty()
                }
                // 自动把第一条 POST 的请求体拆成参数，后面生成请求积木直接用它，无需用户写 JSON
                trafficParamValues = emptyMap()
                trafficParamOriginal = emptyMap()
                trafficPayloadRaw = "{}"
                var droppedRedactedFields = false
                tf.firstOrNull { it.method.uppercase() in setOf("POST", "PUT", "PATCH") }?.let { first ->
                    if (first.flowId.isNotBlank()) {
                        val detail = runSuspendCatching {
                            withContext(Dispatchers.Default) {
                                proxyPin.getFlowDetail(first.flowId)
                            }
                        }.getOrNull()
                        val rawPayload = if (detail?.ok == true) ProxyPinFlow.requestBody(detail.data) else null
                        if (!rawPayload.isNullOrBlank()) {
                            val safePayload = ProxyPinFlow.sanitizeBody(rawPayload)
                            if (safePayload != null) {
                                trafficPayloadRaw = safePayload
                                val params = ProxyPinFlow.requestParams(detail?.data)
                                trafficParamValues = params
                                trafficParamOriginal = params
                            } else {
                                // 正文含脱敏/截断字段且不是合法 JSON：留空让用户手填，避免生成必然失败的积木
                                droppedRedactedFields = true
                            }
                        }
                    }
                }
                if (proxyPinDomainFilter.isBlank() && trafficDomains.isNotEmpty()) {
                    updateProxyPinDomainFilter(trafficDomains.first())
                }
                trafficStatus = when {
                    flows.isEmpty() -> "没读到抓包：先在 ProxyPin 里抓一次目标 App 的请求，再点一次"
                    droppedRedactedFields -> "解析到 ${flows.size} 条包、${trafficDomains.size} 个域名、${trafficEndpoints.size} 个接口；请求正文含脱敏/截断字段，生成请求时需手动补"
                    else -> "解析到 ${flows.size} 条包、${trafficDomains.size} 个域名、${trafficEndpoints.size} 个接口"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                clearTrafficCapture()
                trafficStatus = "读取抓包失败：${e.message}"
            } finally {
                aiBusy = false
            }
        }
    }

    fun StudioState.setTrafficParam(name: String, value: String) {
        trafficParamValues = trafficParamValues + (name to value)
    }


    /** 用抓到的目标接口（优先当前选中条目，否则第一条 POST/首条），自动生成 GET/POST 请求积木。 */
    fun StudioState.autoGenerateRequestFromTraffic(flowOverride: TrafficFlow? = null) {
        val f = flowOverride
            ?: trafficFlows.firstOrNull { it.flowId == selectedTrafficFlowId && selectedTrafficFlowId.isNotBlank() }
            ?: trafficFlows.firstOrNull { it.method.uppercase() in setOf("POST", "PUT", "PATCH") }
            ?: trafficFlows.firstOrNull()
        if (f == null) { trafficStatus = "先点「自动解析接口」拿到抓包"; return }
        if (aiBusy) return
        aiBusy = true
        scope.launch {
            trafficStatus = "正在按抓包生成请求积木…"
            try {
                proxyPin.configure(proxyPinUrl, proxyPinToken, allowLocal = true)
                var payload = "{}"
                var bodyDropped = false
                val m = f.method.uppercase()
                if (m in setOf("POST", "PUT", "PATCH")) {
                    // 完整脱敏 JSON 是权威值；参数表只做“按 key 覆盖”的编辑层，
                    // 这样数字/布尔/嵌套字段不会被字符串化的参数表丢掉。
                    var base = trafficPayloadRaw
                    if (base == "{}" && f.flowId.isNotBlank()) {
                        val detail = runSuspendCatching {
                            withContext(Dispatchers.Default) {
                                proxyPin.getFlowDetail(f.flowId)
                            }
                        }.getOrNull()
                        if (detail?.ok != true) {
                            trafficStatus = "生成失败：读取抓包详情失败（${detail?.errorMessage ?: "无响应"}）。请重新解析，或手动补请求体"
                            return@launch
                        }
                        val raw = ProxyPinFlow.requestBody(detail.data)
                        if (raw.isNullOrBlank()) {
                            trafficStatus = "生成失败：这条请求没有请求体，请手动补请求体后重试"
                            return@launch
                        }
                        val safe = ProxyPinFlow.sanitizeBody(raw)
                        if (safe == null) {
                            bodyDropped = true
                        } else {
                            base = safe
                        }
                    }
                    if (base != "{}" && !bodyDropped) {
                        val merged = ProxyPinFlow.mergeEdits(base, trafficParamValues, trafficParamOriginal)
                        if (merged != null) {
                            payload = merged
                        } else {
                            payload = base
                            // 非 JSON 正文（如表单）原样保留；只有参数表非空却合并不进去时才提示
                            if (trafficParamValues.isNotEmpty()) bodyDropped = true
                        }
                    }
                }
                val url = f.url.ifBlank { "https://${f.domain}${f.path}" }
                val blocks = mutableListOf<Block>()
                if (m == "GET") {
                    blocks += newBlock("httpGet", mapOf("url" to ParamValue.Text(url), "var" to ParamValue.Text("res")))
                } else {
                    blocks += newBlock(
                        "httpPostJson",
                        mapOf(
                            "url" to ParamValue.Text(url),
                            "payload" to ParamValue.Text(payload),
                            "var" to ParamValue.Text("res")
                        )
                    )
                }
                // 一次生成两块积木，必须有独立撤销点；否则「撤销」会回滚到更早的无关编辑。
                repo.snapshot("按抓包生成请求")
                repo.addBlocksAtScopeEnd(blocks)
                commit()
                trafficStatus = if (bodyDropped) {
                    "已生成请求积木：$m $url（正文含脱敏/截断字段，请手动补请求体）"
                } else {
                    "已生成请求积木：$m $url（请求体来自抓包，已脱敏）"
                }
                toast("已按抓包生成 ${blocks.size} 个请求积木")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                trafficStatus = "生成请求积木失败：${e.message}"
            } finally {
                aiBusy = false
            }
        }
    }

// ─────────────────────────────────────────────────────────────────
// 抓包 URL 判型常量（见 StudioState.isPageLikeUrl / isCustomDeepLinkScheme）。
// 放在文件顶层：这些函数每条抓包记录都会调用一次，正则必须在类初始化时编译一次就够。
// ─────────────────────────────────────────────────────────────────

internal val DEEP_LINK_SCHEME_FORMAT_RE = Regex("^[a-z][a-z0-9+.-]*$")
internal val SCHEME_PREFIX_RE = Regex("^[a-z][a-z0-9+.\\-]*://", RegexOption.IGNORE_CASE)
internal val DEEP_LINK_SCHEME_RE = Regex("^([a-z][a-z0-9+.\\-]{1,30})://", RegexOption.IGNORE_CASE)
internal val API_HOST_RE = Regex("^(api|gw|ajax|rest|graphql|static|img|cdn|log|monitor|collect|upload)\\.")
internal val API_PATH_SEGMENT_RE = Regex("/(gw|api|ajax|rest|graphql)/")
internal val MOBILE_HOST_RE = Regex("^(m|pro\\.m|item\\.m|h5|msec|so\\.m|u\\.j|pc)\\.")
/** parseOcrLines：纯数字 / 时间行（「12:30」「· 3」）不当候选。 */
internal val OCR_NOISE_LINE_RE = Regex("^[\\d:：．.·\\s-]{0,6}\\d{1,4}$|^\\d{1,2}:\\d{2}$")

internal val API_FIRST_SEGMENTS = setOf("api", "gw", "ajax", "rest", "graphql", "upload", "log", "monitor", "collect", "wq")

internal val STATIC_RESOURCE_EXTS = listOf(
    ".js", ".css", ".png", ".jpg", ".jpeg", ".gif", ".webp", ".svg",
    ".woff", ".woff2", ".ttf", ".ico", ".mp4", ".map", ".json"
)

internal val PAGE_PATH_HINTS = listOf(
    ".html", "/mall/", "/active/", "/h5", "/detail", "/pages/", "/item/",
    "/activity/", "/promotion/", "/topic/", "/index"
)

internal val NON_APP_SCHEMES = setOf(
    "http", "https", "data", "javascript", "mailto", "tel", "about",
    "file", "blob", "ws", "wss", "chrome", "content", "ftp"
)
