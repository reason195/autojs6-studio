package com.autojs6.studio.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.autojs6.studio.ai.BlockPatch
import com.autojs6.studio.ai.BlockPatchOp
import com.autojs6.studio.ai.LlmClient
import com.autojs6.studio.ai.LlmConfig
import com.autojs6.studio.ai.LlmModelInfo
import com.autojs6.studio.ai.LlmProviderId
import com.autojs6.studio.audit.AuditController
import com.autojs6.studio.audit.AuditRow
import com.autojs6.studio.bridge.BridgeException
import com.autojs6.studio.bridge.CallMcpGatewayOptions
import com.autojs6.studio.bridge.DeviceInfo
import com.autojs6.studio.bridge.DualMcpGateway
import com.autojs6.studio.bridge.McpClient
import com.autojs6.studio.bridge.McpServerId
import com.autojs6.studio.bridge.ProxyPinBridge
import com.autojs6.studio.bridge.ProxyPinFlow
import com.autojs6.studio.security.Redaction
import com.autojs6.studio.security.RedactionReport
import com.autojs6.studio.security.UrlSecurity
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.diagnose.Issue
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.store.ProjectRepo
import com.autojs6.studio.model.Samples
import com.autojs6.studio.picker.PickKind
import com.autojs6.studio.picker.PickTarget
import com.autojs6.studio.picker.PickerController
import com.autojs6.studio.picker.PickerState
import com.autojs6.studio.platform.Platform
import com.autojs6.studio.platform.nowMillis
import com.autojs6.studio.recorder.RecorderController
import com.autojs6.studio.recorder.RecorderState
import com.autojs6.studio.runtime.LogEntry
import com.autojs6.studio.runtime.RunResult
import com.autojs6.studio.step.StepEntry
import com.autojs6.studio.step.StepTemplates
import com.autojs6.studio.step.TemplateActionDef
import com.autojs6.studio.step.NodeTapStep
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

    private fun proxyPinStatusSummary(payload: JsonElement): String {
        val status = payload as? JsonObject ?: return "运行状态格式异常"
        fun enabled(name: String): String = when ((status[name] as? JsonPrimitive)?.booleanOrNull) {
            true -> "开"
            false -> "关"
            null -> "未知"
        }
        fun value(name: String): String = (status[name] as? JsonPrimitive)?.contentOrNull ?: "未知"
        return buildString {
            append("录制：${enabled("recording")}｜HTTPS 解密：${enabled("sslInterception")}｜代理：${value("proxyPort")}｜缓冲：${value("bufferedFlows")}")
            val version = (status["mcpVersion"] as? JsonPrimitive)?.contentOrNull
            if (!version.isNullOrBlank()) append("｜MCP：$version")
        }
    }

    fun StudioState.fetchProxyPinTraffic() {
        if (aiBusy) return
        scope.launch {
            aiBusy = true
            trafficStatus = "正在读取 ProxyPin 运行状态与抓包…"
            try {
                proxyPin.configure(proxyPinUrl, proxyPinToken, allowLocal = true)
                // 状态诊断不应阻断抓包：服务端可能只暴露 list_flows，仍可安全读取并脱敏。
                val statusResp = withContext(Dispatchers.Default) {
                    proxyPin.getProxyStatus()
                }
                val statusSummary = if (statusResp.ok) {
                    proxyPinStatusSummary(statusResp.data)
                } else {
                    "运行状态暂不可读"
                }
                val resp = withContext(Dispatchers.Default) {
                    proxyPin.listHttpFlows(
                        domain = proxyPinDomainFilter,
                        limit = 50,
                        historyId = selectedProxyPinHistoryId
                    )
                }
                if (!resp.ok) {
                    // listHttpFlows 内部已处理 list_flows → list_http_flows 的老版本回退，这里不再重复请求。
                    // 列表失败时不保留旧抓包；状态摘要仍可帮助判断是否是录制或 HTTPS 解密配置问题。
                    clearTrafficCapture()
                    val errMsg = "$statusSummary；ProxyPin 拉取失败：${resp.errorMessage}"
                    trafficStatus = errMsg
                    toast(errMsg)
                } else {
                    val report = resp.redactionReport ?: Redaction.redactTrafficPayload(resp.data)
                    lastTrafficReport = report
                    val flowsArr = ((resp.data as? JsonObject)?.get("flows") as? JsonArray) ?: JsonArray(emptyList())
                    val tf = parseTrafficFlowsArray(flowsArr)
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
                    trafficStatus = "$statusSummary；已载入 ${tf.size} 条流量（${trafficDomains.size} 个域名），脱敏屏蔽键 ${report.stats.redactedKeyCount}，掩码 ${report.stats.maskedPatternCount}"
                    toast("ProxyPin 流量已脱敏载入（${tf.size} 条）")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message ?: e::class.simpleName ?: "未知错误"
                clearTrafficCapture()
                val authRejected = msg.contains("401") || msg.contains("拒绝了令牌") ||
                    (e is com.autojs6.studio.bridge.BridgeException && e.code == "UNAUTHORIZED")
                trafficStatus = if (authRejected) {
                    "ProxyPin 令牌被拒绝（401）。请在 ProxyPin 右上角 MCP 面板重新复制配置，粘贴后点「导入配置」；移动端重启后端口会变化，也需重新导入。"
                } else {
                    "ProxyPin 拉取失败：$msg"
                }
                toast(trafficStatus)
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
