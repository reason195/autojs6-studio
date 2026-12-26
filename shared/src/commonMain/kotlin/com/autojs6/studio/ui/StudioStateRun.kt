package com.autojs6.studio.ui

import com.autojs6.studio.bridge.BRIDGE_SAFE_CHUNK_BYTES
import com.autojs6.studio.bridge.BridgeException
import com.autojs6.studio.bridge.ConsoleTailEntry
import com.autojs6.studio.bridge.McpClient
import com.autojs6.studio.bridge.consoleTailPage
import com.autojs6.studio.bridge.estimateJsonStringBytes
import com.autojs6.studio.bridge.runScriptStructured
import com.autojs6.studio.bridge.scriptList
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.platform.nowMillis
import com.autojs6.studio.runtime.RunResult
import com.autojs6.studio.runtime.after
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

    // ---- run (真机运行) ------------------------------------------------------
    /**
     * 运行期间是否允许把当前设备/地址改成 [newUrl]。
     * 返回 false 时已经给出提示；调用方直接 return，不要改动 bridgeUrl / 共享 bridge。
     */
    internal fun StudioState.guardRunTargetChange(newUrl: String, action: String = "切换设备"): Boolean {
        if (!running || runTargetUrl.isBlank()) return true
        if (normUrl(newUrl) == normUrl(runTargetUrl)) return true
        val now = nowMillis()
        if (now - runTargetLockToastAt > 1500L) {
            runTargetLockToastAt = now
            toast("真机脚本正在运行，请先停止或等待完成后再$action")
        }
        return false
    }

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

    /** 停止真机上正在运行的脚本：只针对本次运行绑定的目标设备，不随当前界面切换而改道。 */
    fun StudioState.stopRun() {
        val targetUrl = runTargetUrl.ifBlank { bridgeUrl }
        if (targetUrl.isBlank()) return
        val token = runToken
        val execId = activeExecutionId
        val targetClient = runClient ?: bridge
        scope.launch {
            try {
                if (execId != null) {
                    runSuspendCatching { targetClient.scriptStop(execId) }
                        .onFailure { runSuspendCatching { targetClient.stopAllScripts() } }
                    appendDevice("sys", "已请求手机停止当前脚本（#$execId）")
                } else {
                    targetClient.stopAllScripts()
                    appendDevice("sys", "已请求手机停止所有脚本")
                }
                runJob?.cancel()
                runStatus = "已停止"
                runStatusLevel = "warn"
            } catch (e: BridgeException) {
                appendDevice("error", "停止失败：${e.message}")
                runJob?.cancel()
            } finally {
                if (runToken == token) {
                    activeExecutionId = null
                    running = false
                }
            }
        }
    }

    internal enum class DeviceBridgeFailureKind {
        PAYLOAD_LIMIT,
        BIZ_TOOL_ERROR,
        DISCONNECTED
    }

    private val BIZ_TOOL_ERROR_CODES = setOf(
        "INVALID_ARGUMENTS",
        "TOOL_ERROR",
        "MCP_TOOL_ERROR",
        "TOOL_DISABLED",
        "A11Y_SERVICE_NOT_RUNNING",
        "PLUGIN_UNAVAILABLE",
        "NODE_NOT_FOUND",
        "NODE_REF_STALE",
        "ACTION_FAILED",
        "CAPABILITY_DENIED",
        "RATE_LIMITED",
        "SCREEN_CONSENT_COOLDOWN",
        "PAIRING_REQUIRED",
        "PAIRING_DENIED",
        "HOST_ERROR"
    )

    internal fun classifyDeviceBridgeError(e: BridgeException): DeviceBridgeFailureKind {
        val msg = e.message.orEmpty()
        val isPayloadLimit = e.code == "LIMIT_EXCEEDED" ||
            msg.contains("LIMIT_EXCEEDED", ignoreCase = true) ||
            msg.contains("byte budget", ignoreCase = true)
        if (isPayloadLimit) return DeviceBridgeFailureKind.PAYLOAD_LIMIT
        return if (e.code in BIZ_TOOL_ERROR_CODES) {
            DeviceBridgeFailureKind.BIZ_TOOL_ERROR
        } else {
            DeviceBridgeFailureKind.DISCONNECTED
        }
    }

    /**
     * 通过 `CodeGen.code(project, markers = true)` 将真机 Rhino 报错的 1-based 行号精准映射回积木 ID。
     * `markers = false` 与 `markers = true` 的差异仅为每块前多一行 `//@<blockId>`，剥离标记行后行号一一对应。
     */
    internal fun blockIdAtGeneratedLine(markedCode: String, targetLine: Int): String? {
        if (targetLine <= 0) return null
        var currentBlockId: String? = null
        var cleanLine = 0
        for (line in markedCode.lineSequence()) {
            if (line.startsWith("//@")) {
                currentBlockId = line.removePrefix("//@").trim().takeIf { it.isNotEmpty() }
                continue
            }
            cleanLine++
            if (cleanLine == targetLine) return currentBlockId
        }
        return null
    }

    internal fun StudioState.runOnDevice() {
        val token = ++runToken
        val logMark = deviceLog.lastOrNull() // 运行后诊断只看本次运行的日志
        running = true
        activeExecutionId = null
        val projectSnapshot = repo.current
        val script = CodeGen.code(projectSnapshot)
        val markedScript = CodeGen.code(projectSnapshot, markers = true)
        val encodedBytes = estimateJsonStringBytes(script)
        val chunked = encodedBytes > BRIDGE_SAFE_CHUNK_BYTES
        runStatus = if (chunked) "分片下发中…" else "正在下发…"
        runStatusLevel = "run"
        applyBridgeConfig()
        // 运行绑定：把本次运行的地址与令牌快照到独立客户端，后续轮询日志、查询/停止脚本
        // 全程只用这个客户端；用户在运行中切换设备或修改地址不会把请求/停止误发到新设备。
        val targetUrl = bridgeUrl.trim()
        val targetKey = normUrl(targetUrl)
        val targetAuth = bridge.authMap()[targetKey]
            ?: bridge.currentAuthHeader()?.takeIf { normUrl(bridge.currentUrl) == targetKey }
        val boundClient = McpClient(http, label = "AutoJs6 运行").also { c ->
            c.setUrl(targetUrl)
            if (!targetAuth.isNullOrBlank()) {
                runCatching { c.setAuthFor(targetUrl, targetAuth) }
            }
        }
        runTargetUrl = targetUrl
        runAuthHeader = targetAuth
        runClient = boundClient
        runJob = scope.launch {
            var finalStatus = "finished"
            var finalError: String? = null
            try {
                if (chunked) {
                    val approxKb = (encodedBytes / 1024).coerceAtLeast(1)
                    appendDevice("info", "脚本较大（约 ${approxKb} KB），正在分片下发到真机执行…")
                } else {
                    appendDevice("sys", "正在发送脚本到真机执行…")
                }
                val name = (projectSnapshot.name.ifBlank { "a6studio" }) + "_" + nowMillis()

                // 使用 MCP Server 官方 console_tail sinceId 游标做零重复增量拉取。
                var sinceId: Long? = runSuspendCatching { boundClient.consoleTailPage(lines = 1).latestId }.getOrNull()
                val emittedIds = HashSet<Long>()
                fun emitEntries(entries: List<ConsoleTailEntry>) {
                    entries.forEach { entry ->
                        if (entry.id != null && !emittedIds.add(entry.id)) return@forEach
                        appendDevice(entry.level, entry.message)
                    }
                }
                suspend fun pullTail() {
                    val page = runSuspendCatching { boundClient.consoleTailPage(lines = 120, sinceId = sinceId) }.getOrNull() ?: return
                    if (page.entries.isNotEmpty()) emitEntries(page.entries)
                    page.nextSinceId?.let { next ->
                        val cur = sinceId
                        if (cur == null || next > cur) sinceId = next
                    }
                }

                val poller = launch {
                    delay(1_500)
                    while (true) {
                        pullTail()
                        delay(2_000)
                    }
                }
                val outcome = try {
                    boundClient.runScriptStructured(script, name)
                } finally {
                    poller.cancelAndJoin()
                }
                activeExecutionId = outcome.executionId
                pullTail()
                // script_run.console 条目可能不含 id；仅当游标轮询未收到日志时回放，避免同一行重复打印
                if (emittedIds.isEmpty() && outcome.consoleEntries.isNotEmpty()) {
                    emitEntries(outcome.consoleEntries)
                }

                when {
                    outcome.isError -> {
                        finalStatus = "error"
                        val lineInfo = outcome.exceptionLine?.let { "（第 $it 行）" }.orEmpty()
                        val errText = outcome.exceptionMessage?.ifBlank { "脚本执行异常" } ?: "脚本执行异常"
                        finalError = "$errText$lineInfo"
                        appendDevice("error", "真机脚本报错$lineInfo：$errText")
                        outcome.exceptionLine?.let { lineNo ->
                            blockIdAtGeneratedLine(markedScript, lineNo)?.let { bid ->
                                repo.select(bid)
                                appendDevice("info", "已定位到报错积木（生成代码第 $lineNo 行）")
                            }
                        }
                        runStatus = "真机 · 报错$lineInfo"
                        runStatusLevel = "err"
                        deviceStatusText = "真机：已连接"
                        deviceStatusLevel = "ok"
                    }
                    outcome.isRunning && outcome.executionId != null -> {
                        val execId = outcome.executionId
                        runStatus = "真机运行中（#$execId）"
                        runStatusLevel = "run"
                        appendDevice("info", "脚本仍在真机后台运行（executionId=$execId），持续跟踪日志，可随时点「停止」…")
                        // 超过 60s 等待上限后，持续轮询 script_list 直到脚本真正结束
                        while (true) {
                            delay(2_000)
                            pullTail()
                            val active = runSuspendCatching { boundClient.scriptList() }.getOrNull() ?: break
                            if (active.none { it.executionId == execId }) break
                        }
                        pullTail()
                        runStatus = "真机 · 完成"
                        runStatusLevel = "ok"
                        deviceStatusText = "真机：已连接"
                        deviceStatusLevel = "ok"
                    }
                    else -> {
                        val dur = if (outcome.durationMs > 0) "（${outcome.durationMs}ms）" else ""
                        appendDevice("ok", "真机脚本执行完成$dur")
                        runStatus = "真机 · 完成"
                        runStatusLevel = "ok"
                        deviceStatusText = "真机：已连接"
                        deviceStatusLevel = "ok"
                    }
                }
            } catch (e: BridgeException) {
                finalStatus = "error"
                val msg = e.message.orEmpty()
                finalError = msg
                appendDevice("error", "真机调用失败：$msg")
                when (classifyDeviceBridgeError(e)) {
                    DeviceBridgeFailureKind.PAYLOAD_LIMIT -> {
                        appendDevice("info", "提示：单次桥接请求超过设备字节预算，已自动支持分片传输；若仍受限请检查设备存储空间或等待在跑脚本结束。")
                        runStatus = "请求超限"
                        runStatusLevel = "err"
                    }
                    DeviceBridgeFailureKind.BIZ_TOOL_ERROR -> {
                        runStatus = when (e.code) {
                            "A11Y_SERVICE_NOT_RUNNING" -> "无障碍未开启"
                            "TOOL_DISABLED" -> "工具分组未开启"
                            "PAIRING_REQUIRED" -> "等待手机配对"
                            else -> "真机执行失败"
                        }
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
                finalStatus = "error"
                finalError = e.message ?: e.toString()
                appendDevice("error", "真机返回无法解析：${e.message ?: e}")
                runStatus = "真机返回异常"
                runStatusLevel = "err"
            } finally {
                if (runToken == token) {
                    activeExecutionId = null
                    running = false
                    val runLogs = deviceLog.after(logMark)
                    val hadErr = finalStatus == "error" || runLogs.any { it.level == "error" }
                    lastRun = RunResult(
                        status = if (hadErr) "error" else "finished",
                        error = finalError ?: runLogs.lastOrNull { it.level == "error" }?.msg,
                        logs = runLogs.takeLast(120),
                        code = script
                    )
                    recomputeDiag()
                }
            }
        }
    }
