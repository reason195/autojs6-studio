package cn.dumate.a6studio.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.dumate.a6studio.ai.BlockPatch
import cn.dumate.a6studio.ai.BlockPatchOp
import cn.dumate.a6studio.ai.LlmClient
import cn.dumate.a6studio.ai.LlmConfig
import cn.dumate.a6studio.ai.LlmModelInfo
import cn.dumate.a6studio.ai.LlmProviderId
import cn.dumate.a6studio.ai.LlmRefineInput
import cn.dumate.a6studio.ai.LlmRefineOutput
import cn.dumate.a6studio.audit.AuditController
import cn.dumate.a6studio.audit.AuditRow
import cn.dumate.a6studio.bridge.BridgeException
import cn.dumate.a6studio.bridge.CallMcpGatewayOptions
import cn.dumate.a6studio.bridge.DeviceInfo
import cn.dumate.a6studio.bridge.DualMcpGateway
import cn.dumate.a6studio.bridge.McpClient
import cn.dumate.a6studio.bridge.McpServerId
import cn.dumate.a6studio.bridge.McpTransport
import cn.dumate.a6studio.bridge.ProxyPinBridge
import cn.dumate.a6studio.bridge.ProxyPinFlow
import cn.dumate.a6studio.security.Redaction
import cn.dumate.a6studio.security.RedactionReport
import cn.dumate.a6studio.security.UrlSecurity
import cn.dumate.a6studio.catalog.CodeGen
import cn.dumate.a6studio.diagnose.Diagnose
import cn.dumate.a6studio.diagnose.Issue
import cn.dumate.a6studio.model.ParamValue
import cn.dumate.a6studio.model.Block
import cn.dumate.a6studio.model.Project
import cn.dumate.a6studio.model.newBlock
import cn.dumate.a6studio.store.ProjectRepo
import cn.dumate.a6studio.model.Samples
import cn.dumate.a6studio.picker.PickKind
import cn.dumate.a6studio.picker.PickTarget
import cn.dumate.a6studio.picker.PickerController
import cn.dumate.a6studio.picker.PickerState
import cn.dumate.a6studio.platform.Platform
import cn.dumate.a6studio.platform.nowMillis
import cn.dumate.a6studio.recorder.RecorderController
import cn.dumate.a6studio.recorder.RecorderState
import cn.dumate.a6studio.runtime.LogEntry
import cn.dumate.a6studio.runtime.RunResult
import cn.dumate.a6studio.step.StepEntry
import cn.dumate.a6studio.step.StepTemplates
import cn.dumate.a6studio.step.TemplateActionDef
import cn.dumate.a6studio.step.NodeTapStep
import cn.dumate.a6studio.runtime.RunControl
import cn.dumate.a6studio.runtime.RunEngine
import cn.dumate.a6studio.runtime.SimNode
import cn.dumate.a6studio.runtime.SimSink
import cn.dumate.a6studio.runtime.SimStateView
import cn.dumate.a6studio.runtime.TestResult
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.cancel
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

    // ---- project io ----------------------------------------------------------
    fun StudioState.exportJs() {
        scope.launch {
            val code = CodeGen.code(repo.current)
            val leaked = Redaction.assertNoPlaintextSecrets(code)
            if (leaked.isNotEmpty()) {
                toast("导出已拦截：脚本包含疑似明文凭据（${leaked.joinToString("、")}）")
                return@launch
            }
            val name = (repo.current.name.ifBlank { "autojs6" }) + ".js"
            val saved = platform.saveTextAs(name, code, "text/javascript")
            toast(if (saved != null) "已导出 JS" else "已取消导出")
        }
    }

    fun StudioState.toggleDevMode(enable: Boolean) {
        devMode = enable
        if (!enable && mcpTransport == McpTransport.LOCAL_BRIDGE) {
            mcpTransport = McpTransport.HTTP_JSONRPC
            persistAiConfig()
        }
    }

    internal suspend fun StudioState.collectAutoJsState(): Boolean {
        aiStatusMsg = "正在通过 AutoJs6 MCP 采集设备与控件树状态…"
        val effectiveTransport = if (!devMode && mcpTransport == McpTransport.LOCAL_BRIDGE) {
            McpTransport.HTTP_JSONRPC
        } else mcpTransport
        if (effectiveTransport == McpTransport.HTTP_JSONRPC) {
            applyBridgeConfig()
        }
        val resp = withContext(Dispatchers.Default) {
            mcpGateway.call(
                CallMcpGatewayOptions(
                    serverId = McpServerId.AUTOJS6,
                    transport = effectiveTransport,
                    endpointUrl = bridgeUrl,
                    method = "tools/call",
                    toolName = "get_device_state",
                    allowLocal = true,
                    authToken = bridgeToken,
                    devMode = devMode
                )
            )
        }
        if (!resp.ok) {
            aiStatusMsg = "AutoJs6 MCP 采集失败：${resp.errorMessage}"
            toast(aiStatusMsg)
            return false
        }
        lastAutoJsStateReport = resp.redactionReport ?: Redaction.redactTrafficPayload(resp.data)
        lastAutoJsIsSynthetic = resp.isSynthetic
        val tag = if (resp.isSynthetic) "【合成数据】" else ""
        aiStatusMsg = "${tag}已采集 AutoJs6 设备状态（耗时 ${resp.latencyMs}ms）"
        toast("${tag}AutoJs6 设备状态已载入")
        return true
    }

    fun StudioState.fetchAutoJsDeviceState() {
        if (aiBusy) return
        scope.launch {
            aiBusy = true
            try {
                collectAutoJsState()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                aiStatusMsg = "AutoJs6 状态采集失败：${e.message}"
                toast(aiStatusMsg)
            } finally {
                aiBusy = false
            }
        }
    }

    /** 小白一键：先采集当前界面，再让 AI 用人话给出下一步；不配置模型时走离线规则引擎。 */
    fun StudioState.analyzeCurrentScreenWithAi(goal: String) {
        if (aiBusy) return
        scope.launch {
            aiBusy = true
            try {
                if (!collectAutoJsState()) return@launch
                aiBusy = false
                requestAiRefine(goal)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                aiStatusMsg = "AI 分析失败：${e.message}"
            } finally {
                if (aiBusy) aiBusy = false
            }
        }
    }

    fun StudioState.fetchProxyPinTraffic() {
        if (aiBusy) return
        scope.launch {
            aiBusy = true
            aiStatusMsg = "正在连接 ProxyPin MCP 并拉取流量…"
            try {
                val effectiveTransport = if (!devMode && mcpTransport == McpTransport.LOCAL_BRIDGE) {
                    McpTransport.HTTP_JSONRPC
                } else mcpTransport
                if (effectiveTransport == McpTransport.HTTP_JSONRPC) {
                    proxyPin.configure(proxyPinUrl, proxyPinToken, allowLocal = true)
                }
                val resp = withContext(Dispatchers.Default) {
                    proxyPin.listHttpFlows(
                        domain = proxyPinDomainFilter,
                        limit = 20,
                        transport = effectiveTransport,
                        devMode = devMode
                    )
                }
                if (!resp.ok) {
                    // listHttpFlows 内部已处理 list_flows → list_http_flows 的老版本回退，这里不再重复请求。
                    clearTrafficCapture()
                    aiStatusMsg = "ProxyPin 拉取失败：${resp.errorMessage}"
                    toast(aiStatusMsg)
                } else {
                    val report = resp.redactionReport ?: Redaction.redactTrafficPayload(resp.data)
                    lastTrafficReport = report
                    lastTrafficIsSynthetic = resp.isSynthetic
                    val tag = if (resp.isSynthetic) "【合成数据】" else ""
                    aiStatusMsg = "${tag}已获取并脱敏（${resp.latencyMs}ms）：屏蔽键 ${report.stats.redactedKeyCount}，掩码 ${report.stats.maskedPatternCount}"
                    toast("${tag}ProxyPin 流量已脱敏载入")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message ?: e::class.simpleName ?: "未知错误"
                clearTrafficCapture()
                val authRejected = msg.contains("401") || msg.contains("拒绝了令牌") ||
                    (e is cn.dumate.a6studio.bridge.BridgeException && e.code == "UNAUTHORIZED")
                if (authRejected) {
                    aiStatusMsg = "ProxyPin 令牌被拒绝（401）。请在 ProxyPin 右上角 MCP 面板重新复制配置，粘贴后点「导入配置」；移动端重启后端口会变化，也需重新导入。"
                } else {
                    aiStatusMsg = "ProxyPin 拉取失败：$msg"
                }
                toast(aiStatusMsg)
            } finally {
                aiBusy = false
            }
        }
    }

    internal fun StudioState.mayUseCloudProvider(): Boolean = when (llmProvider) {
        LlmProviderId.GEMINI -> llmConfig.geminiApiKey.isNotBlank()
        LlmProviderId.OPENAI_COMPATIBLE -> llmConfig.openAiApiKey.isNotBlank() && llmConfig.openAiBaseUrl.isNotBlank()
        LlmProviderId.AUTO -> llmConfig.geminiApiKey.isNotBlank() ||
            (llmConfig.openAiApiKey.isNotBlank() && llmConfig.openAiBaseUrl.isNotBlank())
        else -> false
    }

    fun StudioState.requestAiRefine(goal: String) {
        if (aiBusy) return
        if (mayUseCloudProvider()) {
            val devState = lastAutoJsStateReport?.redactedPayload ?: kotlinx.serialization.json.JsonNull
            val traffic = lastTrafficReport?.redactedPayload ?: kotlinx.serialization.json.JsonNull
            // 两份 payload 已由网关脱敏；再脱一次只会把正文截回 512 字符、把统计翻倍。
            // 分开预览，避免设备状态太长把抓包段整段挤出 1200 字，用户看不到就点了“确认发送”。
            val devText = devState.toString()
            val trafficText = traffic.toString()
            pendingCloudGoal = goal
            pendingCloudPreview = buildString {
                append("AutoJs6 设备状态：${devText.length} 字符\n")
                append(devText.take(500))
                append("\n\nProxyPin 抓包：${trafficText.length} 字符\n")
                if (trafficText == "null") append("（本次没有抓包数据）") else append(trafficText.take(900))
                append("\n\n（以上仅为预览；实际发送完整脱敏载荷）")
            }
            aiStatusMsg = "即将把双 MCP 脱敏上下文发送往云端模型，请先核对下方脱敏预览并点「确认发送云端」"
            return
        }
        pendingCloudPreview = null
        runAiRefine(goal)
    }

    fun StudioState.confirmCloudRefine() {
        if (aiBusy) return
        val g = pendingCloudGoal
        pendingCloudPreview = null
        runAiRefine(g)
    }

    fun StudioState.cancelCloudRefine() {
        pendingCloudPreview = null
        aiStatusMsg = "已取消发送云端"
    }

    fun StudioState.runAiRefine(goal: String) {
        if (aiBusy) return
        scope.launch {
            aiBusy = true
            aiStatusMsg = "正在联合双 MCP 上下文提炼…"
            try {
                val devState = lastAutoJsStateReport?.redactedPayload ?: kotlinx.serialization.json.JsonNull
                val traffic = lastTrafficReport?.redactedPayload ?: kotlinx.serialization.json.JsonNull
                // N-L16：从工程里的 kitBoot 读包名，找不到时用默认值
                val kitBootBlock = cn.dumate.a6studio.ai.BlockPatch.locateBlock(repo.current,
                    repo.current.root.children["body"].orEmpty()
                        .firstOrNull { it.type == "kitBoot" }?.id.orEmpty()
                ) ?: repo.current.root.children["body"].orEmpty().firstOrNull { it.type == "kitBoot" }
                val appPackage = kitBootBlock?.params?.get("pkg")?.asText()?.ifBlank { null }
                    ?: "com.jingdong.app.mall"
                val out = withContext(Dispatchers.Default) {
                    llmClient.refine(
                        LlmRefineInput(
                            goal = goal.ifBlank { "提取可执行任务按钮与推荐等待时长" },
                            workflowName = repo.current.name,
                            appPackage = appPackage,
                            fallbackKeywords = listOf("去完成", "立即签到", "去浏览"),
                            autojsState = devState,
                            proxypinTraffic = traffic,
                            provider = llmProvider
                        ),
                        llmConfig
                    )
                }
                val isSyn = (lastAutoJsStateReport != null && lastAutoJsIsSynthetic) ||
                    (lastTrafficReport != null && lastTrafficIsSynthetic) ||
                    (devMode && mcpTransport == McpTransport.LOCAL_BRIDGE)
                lastRefineOutput = out
                lastRefineIsSynthetic = isSyn
                val tag = if (isSyn) "【合成数据】" else ""
                aiStatusMsg = tag + out.routingNote
                toast("${tag}提炼完成（${out.providerUsed.label}）")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                aiStatusMsg = "提炼失败：${e.message}"
                toast(aiStatusMsg)
            } finally {
                aiBusy = false
            }
        }
    }
