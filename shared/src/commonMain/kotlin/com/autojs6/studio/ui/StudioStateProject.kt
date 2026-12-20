package com.autojs6.studio.ui

import com.autojs6.studio.ai.providerMayUseCloud

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.autojs6.studio.ai.LlmProviderId
import com.autojs6.studio.bridge.BridgeException
import com.autojs6.studio.security.Redaction
import com.autojs6.studio.catalog.CodeGen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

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
            when (val saved = platform.saveTextAsResult(name, code, "text/javascript")) {
                is com.autojs6.studio.platform.SaveFileResult.Saved -> toast("已导出 JS")
                is com.autojs6.studio.platform.SaveFileResult.Failed -> toast("导出失败：${saved.message}")
                com.autojs6.studio.platform.SaveFileResult.Cancelled -> toast("已取消导出")
            }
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
        aiBusy = true
        scope.launch {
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

    /**
     * 是否必须先走脱敏外发预览确认：按实际端点主机判断（本地 Provider 填了公网/远程地址同样需要确认）。
     */
    internal fun StudioState.mayUseCloudProvider(): Boolean =
        llmConfig.providerMayUseCloud(llmProvider)
