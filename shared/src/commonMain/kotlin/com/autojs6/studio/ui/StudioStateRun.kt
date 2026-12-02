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
import com.autojs6.studio.ai.LlmRefineInput
import com.autojs6.studio.ai.LlmRefineOutput
import com.autojs6.studio.audit.AuditController
import com.autojs6.studio.audit.AuditRow
import com.autojs6.studio.bridge.BridgeException
import com.autojs6.studio.bridge.CallMcpGatewayOptions
import com.autojs6.studio.bridge.DeviceInfo
import com.autojs6.studio.bridge.DualMcpGateway
import com.autojs6.studio.bridge.McpClient
import com.autojs6.studio.bridge.McpServerId
import com.autojs6.studio.bridge.McpTransport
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
import com.autojs6.studio.runtime.RunControl
import com.autojs6.studio.runtime.RunEngine
import com.autojs6.studio.runtime.SimNode
import com.autojs6.studio.runtime.SimSink
import com.autojs6.studio.runtime.SimStateView
import com.autojs6.studio.runtime.TestResult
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
                com.autojs6.studio.runtime.RunResult(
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

    /**
     * 把护栏运行时写到设备上（只做一次）。
     *
     * 分包原因：files_write 也受桥接请求体上限约束（~32 KB）。运行时约 127 KB，
     * 切成 24 KB 的分片逐个写，最后用一个极小的脚本把分片拼起来并删掉分片。
     */
    private suspend fun StudioState.ensureKitOnDevice() {
        val src = com.autojs6.studio.runtime.Aj6KitRuntime.SOURCE
        val ver = "${src.length}-${src.hashCode()}"
        val verPath = KIT_DEVICE_PATH + ".ver"
        val existing = runCatching { bridge.filesRead(verPath) }.getOrNull()?.trim()
        if (existing == ver) return   // 版本没变，直接用设备上那份
        appendDevice("info", "写入运行时到设备：$KIT_DEVICE_PATH（${src.length} 字符）")
        val chunkSize = 24 * 1024
        val chunks = mutableListOf<String>()
        var i = 0
        while (i < src.length) {
            val end = minOf(i + chunkSize, src.length)
            chunks += src.substring(i, end)
            i = end
        }
        chunks.forEachIndexed { idx, part ->
            bridge.filesWrite("$KIT_DEVICE_PATH.p$idx", part)
        }
        // 合并脚本：读所有分片 → 拼接 → 写正文件 → 删分片 → 写版本号
        val merge = buildString {
            appendLine("var dir = ${'"'}$KIT_DEVICE_PATH${'"'};")
            appendLine("var n = ${chunks.size};")
            appendLine("var all = '';")
            appendLine("for (var i = 0; i < n; i++) { all += files.read(dir + '.p' + i) || ''; }")
            appendLine("files.write(dir, all);")
            appendLine("for (var j = 0; j < n; j++) { try { files.remove(dir + '.p' + j); } catch (e) {} }")
            appendLine("files.write(dir + '.ver', ${'"'}$ver${'"'});")
            appendLine("console.log('kit written ' + all.length);")
        }
        bridge.runScript(merge, "write_kit")
        appendDevice("info", "运行时已写入设备（${chunks.size} 个分片合并）")
    }

/** 桥接 payload 实测安全线：32 KB 通、48 KB 起 400，取 32 KB。 */
private const val DEVICE_PAYLOAD_LIMIT = 32 * 1024

/** 设备上的护栏运行时路径（和手写脚本放在一起，方便手动拷脚本时一并带上）。 */
private const val KIT_DEVICE_PATH = "/storage/emulated/0/脚本/a6studio/aj6_kit.js"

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
                // MCP 桥接单次请求体上限很小（实测 payload 32 KB 通、48 KB 起 400），
                // 而带护栏运行时的脚本 JSON 编码后约 129 KB —— 直接下发必然 LIMIT_EXCEEDED，
                // 真机上根本跑不起来。所以超过阈值时把运行时外置成设备文件，主脚本只留几 KB。
                val inline = CodeGen.code(repo.current)
                val sizeBytes = inline.toByteArray(Charsets.UTF_8).size
                val r = if (sizeBytes > DEVICE_PAYLOAD_LIMIT && inline.contains("aj6_kit")) {
                    appendDevice("info", "脚本 ${sizeBytes / 1024} KB 超过桥接上限，改为外置运行时（首次会写入 aj6_kit.js）")
                    ensureKitOnDevice()
                    val external = CodeGen.code(repo.current, externalKitPath = KIT_DEVICE_PATH)
                    appendDevice("info", "主脚本降到 ${external.toByteArray(Charsets.UTF_8).size / 1024} KB")
                    bridge.runScript(external, name)
                } else {
                    bridge.runScript(inline, name)
                }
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
