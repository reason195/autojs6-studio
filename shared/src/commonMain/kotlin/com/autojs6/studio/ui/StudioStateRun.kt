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
import com.autojs6.studio.bridge.BRIDGE_SAFE_CHUNK_BYTES
import com.autojs6.studio.bridge.BridgeException
import com.autojs6.studio.bridge.CallMcpGatewayOptions
import com.autojs6.studio.bridge.DeviceInfo
import com.autojs6.studio.bridge.DualMcpGateway
import com.autojs6.studio.bridge.McpClient
import com.autojs6.studio.bridge.McpServerId
import com.autojs6.studio.bridge.ProxyPinBridge
import com.autojs6.studio.bridge.ProxyPinFlow
import com.autojs6.studio.bridge.estimateJsonStringBytes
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

    // ---- run (真机运行) ------------------------------------------------------
    fun StudioState.run() {
        if (running) return
        showPane(Pane.RUN)
        mobileSheet = MobileSheet.PANE
        if (bridgeUrl.isBlank()) {
            runStatus = "未连真机"
            runStatusLevel = "warn"
            appendDevice("warn", "尚未配置真机 AutoJs6 地址，请先到「真机 → 连接」连上手机再运行。")
            toast("请先连接真机 AutoJs6")
            return
        }
        runOnDevice()
    }

    /** 停止真机上正在运行的脚本。 */
    fun StudioState.stopRun() {
        if (bridgeUrl.isBlank()) return
        scope.launch {
            try {
                applyBridgeConfig()
                bridge.stopAllScripts()
                appendDevice("sys", "已请求手机停止所有脚本")
                runStatus = "已停止"
                runStatusLevel = "warn"
            } catch (e: BridgeException) {
                appendDevice("error", "停止失败：${e.message}")
            } finally {
                running = false
            }
        }
    }

    internal enum class DeviceBridgeFailureKind {
        PAYLOAD_LIMIT,
        BIZ_TOOL_ERROR,
        DISCONNECTED
    }

    internal fun classifyDeviceBridgeError(e: BridgeException): DeviceBridgeFailureKind {
        val msg = e.message.orEmpty()
        val isPayloadLimit = msg.contains("LIMIT_EXCEEDED", ignoreCase = true) ||
            msg.contains("byte budget", ignoreCase = true)
        if (isPayloadLimit) return DeviceBridgeFailureKind.PAYLOAD_LIMIT
        val isBizToolError = e.code == "INVALID_ARGUMENTS" ||
            e.code == "TOOL_ERROR" ||
            e.code == "MCP_TOOL_ERROR"
        return if (isBizToolError) DeviceBridgeFailureKind.BIZ_TOOL_ERROR else DeviceBridgeFailureKind.DISCONNECTED
    }

    internal fun StudioState.runOnDevice() {
        running = true
        val script = CodeGen.code(repo.current)
        val encodedBytes = estimateJsonStringBytes(script)
        val chunked = encodedBytes > BRIDGE_SAFE_CHUNK_BYTES
        runStatus = if (chunked) "分片下发中…" else "正在下发…"
        runStatusLevel = "run"
        applyBridgeConfig()
        scope.launch {
            try {
                if (chunked) {
                    val approxKb = (encodedBytes / 1024).coerceAtLeast(1)
                    appendDevice("info", "脚本较大（约 ${approxKb} KB），正在分片下发到真机执行…")
                } else {
                    appendDevice("sys", "正在发送脚本到真机执行…")
                }
                val name = (repo.current.name.ifBlank { "a6studio" }) + "_" + nowMillis()
                val r = bridge.runScript(script, name)
                appendDevice("sys", "真机返回：${r.take(800)}")
                val tail = bridge.consoleTail(120)
                val obj = runCatching { Json.parseToJsonElement(tail) as? kotlinx.serialization.json.JsonObject }.getOrNull()
                val entries = (obj?.get("entries") ?: obj?.get("lines")) as? kotlinx.serialization.json.JsonArray
                entries?.forEach { el ->
                    val o = el as? kotlinx.serialization.json.JsonObject
                    val level = (o?.get("level") as? JsonPrimitive)?.contentOrNull ?: "info"
                    val msg = (o?.get("message") as? JsonPrimitive)?.contentOrNull
                        ?: (o?.get("msg") as? JsonPrimitive)?.contentOrNull
                        ?: el.toString()
                    appendDevice(level, msg)
                }
                runStatus = "真机 · 完成"
                runStatusLevel = "ok"
                deviceStatusText = "真机：已连接"
                deviceStatusLevel = "ok"
            } catch (e: BridgeException) {
                val msg = e.message.orEmpty()
                appendDevice("error", "真机调用失败：$msg")
                when (classifyDeviceBridgeError(e)) {
                    DeviceBridgeFailureKind.PAYLOAD_LIMIT -> {
                        appendDevice("info", "提示：单次桥接请求超过设备字节预算，已自动支持分片传输；若仍受限请检查设备存储空间或等待在跑脚本结束。")
                        runStatus = "请求超限"
                        runStatusLevel = "err"
                    }
                    DeviceBridgeFailureKind.BIZ_TOOL_ERROR -> {
                        runStatus = "真机执行失败"
                        runStatusLevel = "err"
                    }
                    DeviceBridgeFailureKind.DISCONNECTED -> {
                        appendDevice("info", "常见原因：AutoJs6 MCP 未开启 / 地址不对 / 不在同一局域网，请到「真机 → 连接」重新测通。")
                        runStatus = "真机不可用"
                        runStatusLevel = "err"
                        deviceStatusText = "真机：连接失败"
                        deviceStatusLevel = "err"
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // M2: a malformed reply (e.g. .jsonObject on a JSON array) is not a BridgeException.
                appendDevice("error", "真机返回无法解析：${e.message ?: e}")
                runStatus = "真机返回异常"
                runStatusLevel = "err"
            } finally {
                running = false
                // 把本次真机日志喂给运行后诊断（Diagnose.fromRun）
                val hadErr = deviceLog.any { it.level == "error" }
                lastRun = RunResult(
                    status = if (hadErr) "error" else "ok",
                    error = deviceLog.lastOrNull { it.level == "error" }?.msg,
                    logs = deviceLog.takeLast(120),
                    code = script
                )
                recomputeDiag()
            }
        }
    }
