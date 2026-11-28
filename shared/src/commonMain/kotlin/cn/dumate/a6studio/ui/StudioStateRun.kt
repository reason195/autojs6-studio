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

    // ---- run ----------------------------------------------------------------
    fun StudioState.run() {
        if (running) return
        showPane(Pane.RUN)
        // On a phone the panes live behind a sheet; a beginner pressing 运行 expects to *see*
        // the result, so switch there automatically instead of leaving them on the canvas.
        mobileSheet = MobileSheet.PANE
        runLogs = emptyList()
        simNodes = emptyList()
        simBubble = null
        if (sendToDevice) { runOnDevice(); return }

        running = true
        runStatus = "运行中"
        runStatusLevel = "run"
        val control = RunControl()
        runControl = control
        // The simulator runs on a worker thread and may render thousands of times per second;
        // a StateFlow conflates that to the latest frame so the UI thread only draws what it can.
        val frames = MutableStateFlow<Pair<List<SimNode>, SimStateView>?>(null)
        val sink = object : SimSink {
            override fun onRender(nodes: List<SimNode>, state: SimStateView) {
                frames.value = nodes to state
            }
            override fun onToast(msg: String) {
                scope.launch {
                    simBubble = msg
                    bubbleJob?.cancel()
                    bubbleJob = scope.launch { delay(2400); simBubble = null }
                }
            }
        }
        val project = repo.current
        val frameJob = scope.launch {
            frames.collect { f -> if (f != null) { simNodes = f.first; simView = f.second } }
        }
        scope.launch {
            val result = try {
                withContext(Dispatchers.Default) { engine.run(project, sink, control) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                // M2/M3: StackOverflowError, OutOfMemoryError or an engine bug must still end
                // the run and report it, or 运行 stays greyed out forever.
                cn.dumate.a6studio.runtime.RunResult(
                    status = "error", error = e.message ?: e::class.simpleName ?: "未知错误",
                    logs = emptyList(), code = "", virtualMs = 0, sim = null
                )
            } finally {
                frameJob.cancel()
                frames.value?.let { simNodes = it.first; simView = it.second }
                runControl = null
                running = false
            }
            lastRun = result
            runLogs = result.logs
            when (result.status) {
                "error" -> {
                    runStatus = "异常"
                    runStatusLevel = "err"
                    runLogs = runLogs + LogEntry("error", "异常：${result.error}", result.virtualMs)
                }
                "exited" -> { runStatus = "已退出"; runStatusLevel = "warn" }
                "stopped" -> { runStatus = "已停止"; runStatusLevel = "warn" }
                "timeout" -> { runStatus = "超时"; runStatusLevel = "err" }
                else -> { runStatus = "完成 · 模拟 ${result.virtualMs / 1000}s"; runStatusLevel = "ok" }
            }
            recomputeDiag()
        }
    }

    /** Stops the simulation or test run in flight; on a real device, stops its scripts. */
    fun StudioState.stopRun() {
        runControl?.cancel()
        testControl?.cancel()
        if (running && sendToDevice && runControl == null) {
            scope.launch {
                try {
                    bridge.stopAllScripts()
                    appendDevice("sys", "已请求手机停止所有脚本")
                } catch (e: BridgeException) {
                    appendDevice("error", "停止失败：${e.message}")
                }
            }
        }
    }

    internal fun StudioState.runOnDevice() {
        if (hasExternalMcpChanges) {
            pendingExternalDeviceConfirm = true
            showPane(Pane.AI)
            toast("工程含外部 MCP 修改，请先在「AI 抓包」面板确认后再真机运行")
            return
        }
        running = true
        runStatus = "运行中"
        runStatusLevel = "run"
        applyBridgeConfig()
        scope.launch {
            try {
                val name = (repo.current.name.ifBlank { "a6studio" }) + "_" + nowMillis()
                val r = bridge.runScript(CodeGen.code(repo.current), name)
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
                appendDevice("error", "真机调用失败：${e.message}")
                appendDevice("info", "常见原因：MCP 未开启 / 地址不对 / 网络不可达。可先跑本地模拟。")
                runStatus = "真机不可用"
                runStatusLevel = "err"
                deviceStatusText = "真机：连接失败"
                deviceStatusLevel = "err"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // M2: a malformed reply (e.g. .jsonObject on a JSON array) is not a BridgeException.
                appendDevice("error", "真机返回无法解析：${e.message ?: e}")
                runStatus = "真机返回异常"
                runStatusLevel = "err"
            } finally {
                running = false
            }
        }
    }

    // ---- tests ---------------------------------------------------------------
    fun StudioState.runTests(onlyIds: List<String>? = null) {
        if (testsRunning) return
        showPane(Pane.TEST)
        testSummary = "运行中…"
        testsRunning = true
        val control = RunControl()
        testControl = control
        val project = repo.current
        scope.launch {
            val results = try {
                withContext(Dispatchers.Default) { engine.runTests(project, onlyIds, control = control) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                toast("测试运行失败：${e.message ?: e::class.simpleName}")
                emptyList()
            } finally {
                testControl = null
                testsRunning = false
            }
            testResults = results
            val pass = results.count { it.ok }
            testSummary = "$pass / ${results.size} 通过"
            toast("测试：$pass / ${results.size} 通过")
        }
    }
