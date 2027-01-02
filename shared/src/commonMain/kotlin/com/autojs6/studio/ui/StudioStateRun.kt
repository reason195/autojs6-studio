package com.autojs6.studio.ui

import com.autojs6.studio.bridge.BRIDGE_SAFE_CHUNK_BYTES
import com.autojs6.studio.bridge.BridgeException
import com.autojs6.studio.bridge.ConsoleTailEntry
import com.autojs6.studio.bridge.McpClient
import com.autojs6.studio.bridge.RunningScriptEntry
import com.autojs6.studio.bridge.consoleTailPage
import com.autojs6.studio.bridge.estimateJsonStringBytes
import com.autojs6.studio.bridge.runScriptStructured
import com.autojs6.studio.bridge.scriptList
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.picker.PickKind
import com.autojs6.studio.platform.nowMillis
import com.autojs6.studio.runtime.LogEntry
import com.autojs6.studio.runtime.PartialRun
import com.autojs6.studio.runtime.RunLogLine
import com.autojs6.studio.runtime.RunPlan
import com.autojs6.studio.runtime.RunRecord
import com.autojs6.studio.runtime.RunResult
import com.autojs6.studio.runtime.RunStepTiming
import com.autojs6.studio.runtime.RunTrace
import com.autojs6.studio.runtime.after
import com.autojs6.studio.runtime.projectKey
import com.autojs6.studio.runtime.withRunRecord
import com.autojs6.studio.runtime.withoutRunRecords
import com.autojs6.studio.ui.canvas.locateOnCanvas
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 真机后台运行的日志跟踪上限：超过就不再轮询 `script_list`。
 * 脚本本身不会被停掉（那是用户的决定），只是不再无限期地占着 running 状态与日志滚动。
 */
private const val DEVICE_RUN_TRACK_TIMEOUT_MS = 10 * 60_000L

/** 跟踪期间的 `script_list` 轮询间隔。 */
private const val DEVICE_RUN_POLL_INTERVAL_MS = 2_000L

    // ---- run (真机运行) ------------------------------------------------------
    /**
     * 运行期间是否允许把当前设备/地址改成 [newUrl]。
     * 返回 false 时已经给出提示；调用方直接 return，不要改动 bridgeUrl / 共享 bridge。
     */
    internal fun StudioState.guardRunTargetChange(newUrl: String, action: String = "切换设备"): Boolean {
        if (aiAgentRunning && normUrl(newUrl) != normUrl(bridgeUrl)) {
        toast("AI 真机任务进行中，请先停止任务再切换设备。")
        return false
    }
    if (!running || runSession.runTargetUrl.isBlank()) return true
        if (normUrl(newUrl) == normUrl(runSession.runTargetUrl)) return true
        val now = nowMillis()
        if (now - runSession.runTargetLockToastAt > 1500L) {
            runSession.runTargetLockToastAt = now
            toast("真机脚本正在运行，请先停止或等待完成后再$action")
        }
        return false
    }

    fun StudioState.run(keepCanvas: Boolean = false) {
        if (running) return
        if (!keepCanvas) showPane(Pane.RUN)
        if (bridgeUrl.isBlank()) {
            runSession.runStatus = "未连真机"
            runSession.runStatusLevel = "warn"
            appendDevice("warn", "尚未配置真机 AutoJs6 地址，请先到「真机 → 连接」连上手机再运行。")
            toast("请先连接真机 AutoJs6")
            return
        }
        startRun(PartialRun.full(repo.current))
    }

    // ---- v1.1.0 单步 / 断点 / 调试运行 -----------------------------------------
    /** 按裁剪后的 [plan] 运行；单步与调试入口共用这一条下发路径。 */
    fun StudioState.runPlan(plan: RunPlan, stoppedAtBreakpoint: String? = null) {
        if (running) {
            toast("真机脚本正在运行，先停止再试")
            return
        }
        if (bridgeUrl.isBlank()) {
            runSession.runStatus = "未连真机"
            runSession.runStatusLevel = "warn"
            appendDevice("warn", "尚未配置真机 AutoJs6 地址，请先到「真机 → 连接」连上手机再运行。")
            toast("请先连接真机 AutoJs6")
            return
        }
        startRun(plan, stoppedAtBreakpoint)
    }

    /** 单独运行选中的那一块。 */
    fun StudioState.runBlockOnly(blockId: String) {
        val plan = PartialRun.only(repo.current, blockId)
        if (plan == null) {
            toast("这块积木不在主程序里：先切到主程序，或用完整运行")
            return
        }
        runPlan(plan)
    }

    /** 从选中的积木开始运行。 */
    fun StudioState.runFromBlock(blockId: String) {
        val plan = PartialRun.from(repo.current, blockId)
        if (plan == null) {
            toast("这块积木不在主程序里：先切到主程序，或用完整运行")
            return
        }
        runPlan(plan)
    }

    /** 运行到选中的积木之前停下（不执行它）。 */
    fun StudioState.runUntilBlock(blockId: String) {
        val plan = PartialRun.until(repo.current, blockId)
        if (plan == null) {
            toast("这块积木不在主程序里：先切到主程序，或用完整运行")
            return
        }
        runPlan(plan)
    }

    /** 调试运行：在第一个断点之前停下。 */
    fun StudioState.runUntilBreakpoint() {
        val plan = PartialRun.untilFirstBreakpoint(repo.current, breakpoints)
        if (plan == null) {
            toast(
                if (breakpoints.isEmpty()) "还没有断点：点积木操作栏里的「断点」先设一个"
                else "断点都在模块里，暂时只能在主程序设断点；也可以直接用「运行到这一块之前」"
            )
            return
        }
        runPlan(plan, stoppedAtBreakpoint = plan.blockId)
    }

    /**
     * 继续到下一个断点。
     *
     * 真机脚本没有"挂起"通道，这里是从头重新下发、裁到下一个断点——前面的步骤会再执行一次。
     * 界面文案必须把这一点写清楚，不能让人以为脚本在手机上停着。
     */
    internal fun StudioState.nextBreakpointPlan(): RunPlan? {
        val stopped = runStoppedAtBreakpointId ?: return null
        return PartialRun.untilFirstBreakpoint(repo.current, breakpoints, after = stopped)
    }

    fun StudioState.continueToNextBreakpoint() {
        val plan = nextBreakpointPlan()
        if (plan == null) {
            toast("没有后续断点，如需从头执行全部步骤，请选完整运行")
            return
        }
        runPlan(plan, stoppedAtBreakpoint = plan.blockId)
    }

    /** 断点只存在本机、按项目分开；不进项目文件，也不影响导出脚本。 */
    fun StudioState.toggleBreakpoint(blockId: String) {
        if (blockId.isBlank()) return
        val key = projectKey(repo.current)
        val current = runDebug.breakpointsOf(key)
        val next = if (blockId in current) current - blockId else current + blockId
        runDebug = runDebug.copy(breakpoints = runDebug.breakpoints + (key to next.sorted()))
        runDebugPrefs.save(runDebug)
        val name = PartialRun.blockName(repo.current, blockId)
        toast(if (blockId in next) "已设置断点：$name" else "已取消断点：$name")
    }

    fun StudioState.setFollowRun(value: Boolean) {
        runDebug = runDebug.copy(follow = value)
        runDebugPrefs.save(runDebug)
    }

    fun StudioState.setRunTrace(value: Boolean) {
        runDebug = runDebug.copy(trace = value)
        runDebugPrefs.save(runDebug)
        toast(if (value) "已开启执行进度记录：脚本每进入一块会回报进度" else "已关闭执行进度记录：日志里不再有进度标记")
    }

    /** 失败现场 → 重新拾取：默认取本次失败积木，也可指定历史记录里的积木。 */
    fun StudioState.retryPickFailedBlock(blockId: String? = null) {
        val id = blockId ?: runFailedBlockId ?: return
        val def = repo.blockById(id)?.type?.let { com.autojs6.studio.catalog.Catalog.byType(it) } ?: return
        val key = when {
            def.params.any { it.key == "value" } -> "value"
            def.params.any { it.key == "text" } -> "text"
            else -> null
        }
        if (key == null) {
            toast("这块积木没有可拾取的参数，打开画布手动改更直接")
            return
        }
        openPicker(id, key, PickKind.SELECTOR)
    }

    /** 同步下发尚未返回时，只接受本次随机命名的唯一精确匹配。 */
    internal fun findRunId(name: String, scripts: List<RunningScriptEntry>): Long? {
        if (name.isBlank()) return null
        return scripts.singleOrNull {
            it.name == name || it.name == "$name.js" ||
                it.path == ".studio_tmp/$name.js" || it.path.endsWith("/.studio_tmp/$name.js")
        }?.executionId
    }

    /** 停止范围严格限定为本次执行。全停只允许从真机工具页显式确认。 */
    fun StudioState.stopRun() {
        if (!running || runSession.stopPending) return
        if (!runSession.runSubmitted) {
            // 尚在读取日志游标，没有脚本发往手机。作废代次，避免未启动的任务跳过 finally。
            if (runSession.scheduledRunPending) {
                recordSkippedSchedule(repo.current, deviceInfo?.label.orEmpty(), "已取消定时下发")
                runSession.scheduledRunPending = false
            }
            ++runSession.runToken
            runJob?.cancel()
            runSession.running = false
            runSession.runStatus = "已取消下发"
            runSession.runStatusLevel = "warn"
            appendDevice("sys", "已取消，脚本尚未下发")
            return
        }
        val targetClient = runSession.runClient ?: return
        val token = runSession.runToken
        val job = runJob
        val name = runSession.runName
        runSession.stopPending = true
        scope.launch {
            try {
                if (runSession.runToken != token || !running) return@launch
                var id = runSession.activeExecutionId
                if (id == null) {
                    appendDevice("info", "正在确认本次脚本的执行 ID…")
                    val scripts = targetClient.scriptList(timeoutMs = 3_000)
                    if (runSession.runToken != token || !running) return@launch
                    id = runSession.activeExecutionId ?: findRunId(name, scripts)
                }
                if (id == null) {
                    val hint = "暂时无法确认执行 ID，请稍后重试或在手机上停止当前脚本"
                    appendDevice("warn", hint)
                    toast(hint)
                    return@launch
                }
                targetClient.scriptStop(id)
                if (runSession.runToken != token || !running) return@launch
                appendDevice("sys", "已请求手机停止当前脚本（#$id）")
                runSession.runStatus = "已请求停止"
                runSession.runStatusLevel = "warn"
                job?.cancel()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (runSession.runToken != token || !running) return@launch
                appendDevice("error", "停止失败：${safeErrorMessage(e)}")
                toast("未能停止当前脚本，请重试或在手机上停止")
            } finally {
                if (runSession.runToken == token) runSession.stopPending = false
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

    /** 完整运行（历史上唯一的入口，保留给测试与既有调用方）。 */
    internal fun StudioState.runOnDevice() = startRun(PartialRun.full(repo.current))

    /**
     * 下发并跟踪一次真机运行。
     *
     * [plan] 是裁剪后的工程快照；脚本带进度标记时，运行中会持续更新 [StudioState.runTraceBlockId]
     * 与每块耗时，结束后把本次执行写进本项目运行历史（只存本机）。停止 / 报错 / 断点停止都走
     * 同一个 finally，保证界面不会卡在"运行中"。
     */
    internal fun StudioState.startRun(plan: RunPlan, stoppedAtBreakpoint: String? = null, scheduled: Boolean = false) {
        if (running) return
        if (schedule != null) cancelSchedule("已另行运行，计划已取消")
        runSession.lastRun = null
        val token = ++runSession.runToken
        val logMark = deviceLog.lastOrNull() // 运行后诊断只看本次运行的日志
        runSession.running = true
        runSession.scheduledRunPending = scheduled
        runSession.activeExecutionId = null
        runSession.stopPending = false
        runSession.runSubmitted = false
        runSession.runStartedAt = nowMillis()
        runSession.runLastTraceAt = 0L
        runSession.runTraceTimings.clear()
        runSession.runTraceBlockId = null
        runSession.runTimings = emptyList()
        runSession.runStepCount = 0
        runSession.runFailedBlockId = null
        runSession.runFailedBlockLabel = ""
        runSession.runFailureText = null
        runSession.runStoppedAtBreakpointId = null
        runSession.runScopeKind = plan.kind
        runSession.runPlanLabel = plan.label
        val projectSnapshot = plan.project
        val owner = projectKey(projectSnapshot)
        val deviceLabel = deviceInfo?.label.orEmpty()
        val name = com.autojs6.studio.bridge.sanitizeTempScriptName(
            "studio_${nowMillis().toString(36)}_${kotlin.random.Random.nextInt().toUInt().toString(36)}_${projectSnapshot.name}"
        )
        runSession.runName = name
        val trace = runDebug.trace
        watchValues = emptyMap()
        val watch = watchEnabled
        val script = CodeGen.code(projectSnapshot, trace = trace, watch = watch)
        val markedScript = CodeGen.code(projectSnapshot, markers = true, trace = trace, watch = watch)
        var stepCount = 0
        val encodedBytes = estimateJsonStringBytes(script)
        val chunked = encodedBytes > BRIDGE_SAFE_CHUNK_BYTES
        runSession.runStatus = if (chunked) "分片下发中…" else "正在下发…"
        runSession.runStatusLevel = "run"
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
        runSession.runTargetUrl = targetUrl
        runSession.runAuthHeader = targetAuth
        runSession.runClient = boundClient
        if (plan.partial) {
            appendDevice("info", "本次为${plan.kind.label}：${plan.label}")
            if (plan.warning.isNotEmpty()) appendDevice("warn", plan.warning)
        }
        runSession.runJob = scope.launch {
            var finalStatus = "finished"
            var finalError: String? = null
            var missingControl: String? = null
            try {
                if (chunked) {
                    val approxKb = (encodedBytes / 1024).coerceAtLeast(1)
                    appendDevice("info", "脚本较大（约 ${approxKb} KB），正在分片下发到真机执行…")
                } else {
                    appendDevice("sys", "正在发送脚本到真机执行…")
                }

                // 使用 MCP Server 官方 console_tail sinceId 游标做零重复增量拉取。
                var sinceId: Long? = runSuspendCatching { boundClient.consoleTailPage(lines = 1).latestId }.getOrNull()
                val emittedIds = HashSet<Long>()
                /** 进度标记只更新高亮与耗时，不进日志面板。 */
                fun onStep(step: RunTrace.Step) {
                    val at = if (step.at > 0) step.at else nowMillis()
                    if (runSession.runLastTraceAt > 0) {
                        val lastId = runTraceBlockId
                        if (lastId != null && runSession.runTraceTimings.size < 240) {
                            runSession.runTraceTimings += RunStepTiming(lastId, (at - runSession.runLastTraceAt).coerceAtLeast(0))
                        }
                    }
                    runSession.runLastTraceAt = at
                    runSession.runTraceBlockId = step.blockId
                    stepCount++
                    runSession.runStepCount = stepCount
                    runSession.runTimings = runSession.runTraceTimings.toList()
                    if (runDebug.follow) canvasNavigation.follow(repo, step.blockId)
                }
                fun emitEntries(entries: List<ConsoleTailEntry>) {
                    entries.forEach { entry ->
                        if (entry.id != null && !emittedIds.add(entry.id)) return@forEach
                        if (inspectValue(entry.message)) return@forEach
                        RunTrace.parse(entry.message)?.let { step ->
                            onStep(step)
                            return@forEach
                        }
                        val current = runTraceBlockId
                        if (current != null && missingControl == null &&
                            missingTarget(projectSnapshot, current, entry.message)) {
                            missingControl = entry.message
                            runSession.runFailedBlockId = current
                            runSession.runFailedBlockLabel = PartialRun.blockName(projectSnapshot, current)
                        }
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
                    // 进度高亮要跟得上执行：默认 2s 一轮太慢，这里 1.2s 一轮（只在运行期间占用）。
                    delay(900)
                    while (true) {
                        pullTail()
                        delay(1_200)
                    }
                }
                val outcome = try {
                    runSession.runSubmitted = true
                    boundClient.runScriptStructured(script, name)
                } finally {
                    poller.cancelAndJoin()
                }
                runSession.activeExecutionId = outcome.executionId.takeIf { outcome.isRunning }
                pullTail()
                // script_run.console 条目可能不含 id；仅当游标轮询未收到日志时回放，避免同一行重复打印
                if (emittedIds.isEmpty() && outcome.consoleEntries.isNotEmpty()) {
                    emitEntries(outcome.consoleEntries)
                }

                when {
                    outcome.isError -> {
                        val errText = outcome.exceptionMessage?.ifBlank { "脚本执行异常" } ?: "脚本执行异常"
                        val currentRunLogs = deviceLog.after(logMark)
                        if (isIntentionalScriptExit(errText, runSession.stopPending, currentRunLogs)) {
                            finalStatus = "exited"
                            finalError = null
                            appendDevice("ok", "真机脚本已按「结束脚本」积木主动退出")
                            runSession.runStatus = "真机 · 已主动结束"
                            runSession.runStatusLevel = "ok"
                            deviceStatusText = "真机：已连接"
                            deviceStatusLevel = "ok"
                        } else {
                            finalStatus = "error"
                            val lineInfo = outcome.exceptionLine?.let { "（第 $it 行）" }.orEmpty()
                            finalError = "$errText$lineInfo"
                            appendDevice("error", "真机脚本报错$lineInfo：$errText")
                            outcome.exceptionLine?.let { lineNo ->
                                val bid = blockIdAtGeneratedLine(projectSnapshot, markedScript, lineNo)
                                if (bid != null) {
                                    runSession.runFailedBlockId = bid
                                    runSession.runFailedBlockLabel = PartialRun.blockName(projectSnapshot, bid)
                                    if (repo.current === projectSnapshot && locateOnCanvas(bid)) {
                                        appendDevice("info", "已定位到报错积木（生成代码第 $lineNo 行）")
                                        toast("第 $lineNo 行报错，已选中对应积木")
                                    } else {
                                        appendDevice("info", "失败积木：${runFailedBlockLabel}（生成代码第 $lineNo 行）")
                                    }
                                }
                            }
                            runSession.runFailureText = finalError
                            runSession.runStatus = "真机 · 报错$lineInfo"
                            runSession.runStatusLevel = "err"
                            deviceStatusText = "真机：已连接"
                            deviceStatusLevel = "ok"
                        }
                    }
                    outcome.isRunning && outcome.executionId != null -> {
                        val execId = outcome.executionId
                        runSession.runStatus = "真机运行中（#$execId）"
                        runSession.runStatusLevel = "run"
                        appendDevice("info", "脚本仍在真机后台运行（executionId=$execId），持续跟踪日志，可随时点「停止」…")
                        // 超过 60s 等待上限后，持续轮询 script_list 直到脚本真正结束——但必须有上限。
                        // 脚本卡在死循环、或设备一直把同一个 executionId 报活时，无上限轮询会让
                        // running 永久为 true、运行按钮一直置灰，界面上还说不清到底在等什么。
                        var trackedMs = 0L
                        var finished = false
                        while (trackedMs < DEVICE_RUN_TRACK_TIMEOUT_MS) {
                            delay(DEVICE_RUN_POLL_INTERVAL_MS)
                            trackedMs += DEVICE_RUN_POLL_INTERVAL_MS
                            pullTail()
                            val active = runSuspendCatching { boundClient.scriptList() }.getOrNull()
                            // 查询失败不能当成「跑完了」：那会把一次仍在进行的运行显示成绿色已完成。
                            if (active == null) {
                                finalStatus = "unknown"
                                runSession.runStatus = "无法确认运行状态"
                                runSession.runStatusLevel = "warn"
                                appendDevice("warn", "无法查询脚本 #$execId 的状态，可能仍在运行，请在手机上确认。")
                                return@launch
                            }
                            if (active.none { it.executionId == execId }) { finished = true; break }
                        }
                        pullTail()
                        when {
                            finished -> {
                                runSession.runStatus = "真机 · 完成"
                                runSession.runStatusLevel = "ok"
                            }
                            else -> {
                                // 跟踪到达上限：手机上的脚本可能仍在跑（死循环 / 等弹窗），如实标成「未确认」，
                                // 不能记成已完成，否则历史里会出现一次假成功。
                                finalStatus = "unknown"
                                val minutes = DEVICE_RUN_TRACK_TIMEOUT_MS / 60_000
                                appendDevice("warn", "已跟踪 $minutes 分钟仍未结束：#$execId 可能卡在死循环或等待弹窗。已停止跟踪日志，可点「停止」终止手机上的脚本。")
                                runSession.runStatus = "真机 · 仍在运行（#$execId）"
                                runSession.runStatusLevel = "warn"
                            }
                        }
                        deviceStatusText = "真机：已连接"
                        deviceStatusLevel = "ok"
                    }
                    outcome.isRunning -> {
                        runSession.runStatus = "真机运行中，缺少执行 ID"
                        runSession.runStatusLevel = "warn"
                        appendDevice("warn", "手机未返回执行 ID，无法继续跟踪，请在手机上确认脚本状态。")
                        finalStatus = "unknown"
                    }
                    else -> {
                        val dur = if (outcome.durationMs > 0) "（${outcome.durationMs}ms）" else ""
                        appendDevice("ok", "真机脚本执行完成$dur")
                        if (stepCount > 0) appendDevice("info", "共执行 $stepCount 块积木（进度标记统计）")
                        runSession.runStatus = "真机 · 完成"
                        runSession.runStatusLevel = "ok"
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
                        runSession.runStatus = "请求超限"
                        runSession.runStatusLevel = "err"
                    }
                    DeviceBridgeFailureKind.BIZ_TOOL_ERROR -> {
                        runSession.runStatus = when (e.code) {
                            "A11Y_SERVICE_NOT_RUNNING" -> "无障碍未开启"
                            "TOOL_DISABLED" -> "工具分组未开启"
                            "PAIRING_REQUIRED" -> "等待手机配对"
                            else -> "真机执行失败"
                        }
                        runSession.runStatusLevel = "err"
                    }
                    DeviceBridgeFailureKind.DISCONNECTED -> {
                        appendDevice("info", "常见原因：AutoJs6 MCP 未开启 / 地址不对 / 不在同一局域网，请到「真机 → 连接」重新测通。")
                        runSession.runStatus = "真机不可用"
                        runSession.runStatusLevel = "err"
                        deviceStatusText = "真机：连接失败"
                        deviceStatusLevel = "err"
                    }
                }
                runSession.runFailureText = finalError
            } catch (e: kotlinx.coroutines.CancellationException) {
                finalStatus = "cancelled"
                throw e
            } catch (e: Exception) {
                finalStatus = "error"
                finalError = e.message ?: e.toString()
                appendDevice("error", "真机返回无法解析：${e.message ?: e}")
                runSession.runStatus = "真机返回异常"
                runSession.runStatusLevel = "err"
                runSession.runFailureText = finalError
            } finally {
                if (runSession.runToken == token) {
                    runSession.activeExecutionId = null
                    runSession.stopPending = false
                    runSession.runSubmitted = false
                    runSession.scheduledRunPending = false
                    runSession.running = false
                    runSession.runTraceBlockId = null
                    val runLogs = deviceLog.after(logMark)
                    val hadErr = finalStatus == "error" || missingControl != null || runLogs.any { it.level == "error" }
                    if (finalStatus == "finished" && hadErr) {
                        runSession.runStatusLevel = "err"
                        runSession.runStatus = "执行结束 · 有错误"
                        runSession.runFailureText = missingControl ?: runLogs.lastOrNull { it.level == "error" }?.msg
                    } else if (finalStatus == "finished" && plan.partial) {
                        runSession.runStatus = if (stoppedAtBreakpoint == null) "局部试跑完成" else "已运行到断点前"
                        if (owner == projectKey(repo.current)) runSession.runStoppedAtBreakpointId = stoppedAtBreakpoint
                    }
                    runSession.lastRun = RunResult(
                        status = if (hadErr && finalStatus == "finished") "error" else finalStatus,
                        error = finalError ?: missingControl ?: runLogs.lastOrNull { it.level == "error" }?.msg,
                        logs = runLogs.takeLast(120),
                        code = script
                    )
                    val key = projectKey(projectSnapshot)
                    runHistoryMap = runHistoryMap.withRunRecord(
                        key,
                        RunRecord(
                            at = runSession.runStartedAt,
                            status = lastRun?.status ?: finalStatus,
                            mode = if (scheduled) "定时 · ${plan.label}" else plan.label,
                            scheduled = scheduled,
                            device = deviceLabel,
                            durationMs = (nowMillis() - runSession.runStartedAt).coerceAtLeast(0),
                            steps = stepCount,
                            failedBlockId = runFailedBlockId,
                            failedBlockLabel = runFailedBlockLabel,
                            failedStep = stepCount,
                            error = lastRun?.error,
                            timings = runSession.runTraceTimings.toList(),
                            logs = runLogs.filterNot { RunTrace.isTrace(it.msg) }
                                .map { RunLogLine(it.level, it.msg) }
                        )
                    )
                    runHistoryStore.save(runHistoryMap)
                    if (scheduled) {
                        scheduleNote = if (lastRun?.ok == true) "定时运行完成" else "定时任务未成功，请查看运行历史"
                        if (lastRun?.ok != true) scheduleAlert = scheduleNote
                        toast(scheduleNote)
                    }
                    // v1.2.0：运行成功后自动存一版工程快照，可一键回退（失败的运行不存档）。
                    if (!plan.partial && lastRun?.status == "finished") {
                        runCatching { captureRunVersion(projectSnapshot, ok = true, steps = com.autojs6.studio.model.TreeOps.count(projectSnapshot.root.children["body"].orEmpty())) }
                    }
                    recomputeDiag()
                }
            }
        }
    }

    /** 判断脚本因 `exitScript` 积木主动调用 `exit()` 抛出中断异常（而非用户点击停止或业务报错）。 */
    internal fun isIntentionalScriptExit(
        errText: String,
        stopPending: Boolean,
        runLogs: List<com.autojs6.studio.runtime.LogEntry>
    ): Boolean = !stopPending &&
        errText.contains("Interrupted", ignoreCase = true) &&
        runLogs.any { it.msg.contains(com.autojs6.studio.runtime.RunLogMarkers.SCRIPT_EXIT) }

    private fun missingTarget(project: com.autojs6.studio.model.Project, id: String, message: String): Boolean {
        val prefix = when {
            message.startsWith("未找到输入框: ") -> "未找到输入框: "
            message.startsWith("未找到控件: ") -> "未找到控件: "
            message.startsWith(com.autojs6.studio.runtime.RunLogMarkers.WAIT_TIMEOUT) ->
                com.autojs6.studio.runtime.RunLogMarkers.WAIT_TIMEOUT
            else -> return false
        }
        val block = com.autojs6.studio.model.TreeOps.find(project.root.children["body"].orEmpty(), id)
            ?: project.modules.firstNotNullOfOrNull { com.autojs6.studio.model.TreeOps.find(it.children["body"].orEmpty(), id) }
            ?: return false
        return block.type in setOf("clickNode", "longClickNode", "waitText", "setTextNode") &&
            block.params["value"]?.asText() == message.removePrefix(prefix)
    }

    /** 历史回看：把某次运行记录的日志铺到日志面板（不改写记录本身）。 */
    fun StudioState.viewRunRecordLogs(record: RunRecord) {
        val header = LogEntry("sys", "历史运行：${record.mode} · ${record.statusLabel} · ${record.steps} 块", 0, 1)
        val lines = record.logs.mapIndexed { i, line -> LogEntry(line.level, line.msg, 0, (i + 2).toLong()) }
        deviceLog = listOf(header) + lines
        toast("已载入历史运行日志（${record.logs.size} 行）")
    }

    /** 只清当前项目的运行历史；断点设置不受影响。 */
    fun StudioState.clearRunHistory() {
        runHistoryMap = runHistoryMap.withoutRunRecords(projectKey(repo.current))
        runHistoryStore.save(runHistoryMap)
        toast("已清空本项目的运行历史")
    }
