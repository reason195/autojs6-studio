package com.autojs6.studio.ui

import com.autojs6.studio.ai.AgentApprovalRequest
import com.autojs6.studio.ai.modelLabelFor
import com.autojs6.studio.ai.AgentDeviceDriver
import com.autojs6.studio.ai.AgentObservation
import com.autojs6.studio.ai.AgentScriptRunResult
import com.autojs6.studio.ai.AiDeviceAgentEngine
import com.autojs6.studio.bridge.BridgeException
import com.autojs6.studio.bridge.SelectorDialectTranslator
import com.autojs6.studio.bridge.runScriptStructured
import com.autojs6.studio.bridge.uiDumpCompact
import com.autojs6.studio.bridge.uiSetText
import com.autojs6.studio.catalog.Js
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Keep the approved settings for the entire run, including later model calls. */
internal class AiAgentRequest(state: StudioState, val task: Task) {
    enum class Task { EXPLORE, REPAIR }

    val project = state.repo.current
    val goal = state.aiWorkflowPrompt.trim()
    val llmProvider = state.llmProvider
    val llmConfig = state.llmConfig
    val maxSteps = state.aiAgentMaxSteps
    val useVision = state.aiAgentUseVision
    private val target = state.normUrl(state.bridgeUrl)
    private val includeTraffic = state.aiIncludeTrafficContext
    val deepLinks = if (includeTraffic) state.stepDeepLinks.toList() else emptyList()

    fun changedSetting(state: StudioState): String? = when {
        target != state.normUrl(state.bridgeUrl) || state.bridgeUrl.isBlank() -> "真机目标"
        project != state.repo.current -> "项目"
        goal != state.aiWorkflowPrompt.trim() -> "任务目标"
        llmProvider != state.llmProvider || llmConfig != state.llmConfig -> "模型配置"
        includeTraffic != state.aiIncludeTrafficContext || (includeTraffic && deepLinks != state.stepDeepLinks) -> "流量上下文"
        task == Task.EXPLORE && (maxSteps != state.aiAgentMaxSteps || useVision != state.aiAgentUseVision) -> "探索选项"
        else -> null
    }
}

/**
 * 基于真实 AutoJs6 MCP 桥接实现的控机驱动：
 *  - 负责真机界面观测（控件树 + 可选压缩截屏）、点击/滑动/输入/深链直达、以及脚本下发试跑与日志采集。
 */
private class McpAgentDeviceDriver(
    private val state: StudioState,
    private val request: AiAgentRequest
) : AgentDeviceDriver {

    override suspend fun observe(includeScreenshot: Boolean): AgentObservation {
        state.applyBridgeConfig()
        val win = withContext(Dispatchers.Default) {
            runSuspendCatching { state.bridge.currentWindow(timeoutMs = 6_000) }.getOrNull()
        }
        val pkg = win?.packageName.orEmpty()
        val activity = win?.activityName.orEmpty()
        val dump = withContext(Dispatchers.Default) {
            state.bridge.uiDumpSupplemented(maxNodes = 400, maxDepth = 32, timeoutMs = 10_000)
        }
        val allBounds = parseAllBoundsNodes(dump)
        if (allBounds.isNotEmpty()) {
            state.stepAllBoundsNodes = allBounds
            state.stepLayoutNodes = parseLayoutNodes(dump)
        }
        val screenW = state.stepScreenWidth.coerceAtLeast(1080)
        val screenH = state.stepScreenHeight.coerceAtLeast(2400)
        var shotB64: String? = null
        var snapshotId = ""
        var compactText = ""
        var annotated = false
        if (includeScreenshot) {
            // Set-of-Mark：先拉紧凑文本界面树（在宿主侧建立 snapshotId + #n），再截带 #n 标注框的图
            val compact = withContext(Dispatchers.Default) {
                runSuspendCatching { state.bridge.uiDumpCompact(maxNodes = 250, maxDepth = 24, timeoutMs = 10_000) }.getOrNull()
            }
            if (compact != null && compact.snapshotId.isNotBlank()) {
                snapshotId = compact.snapshotId
                compactText = compact.text
            }
            val shot = withContext(Dispatchers.Default) {
                runSuspendCatching {
                    state.bridge.screenCapture(maxWidth = 640, quality = 50, annotate = snapshotId.isNotBlank())
                }.getOrNull()
            }
            if (shot != null && shot.base64.isNotBlank()) {
                shotB64 = shot.base64
                annotated = snapshotId.isNotBlank()
            }
        }
        val appName = when {
            pkg == state.stepTargetPkg && state.stepTargetApp.isNotBlank() -> state.stepTargetApp
            pkg == "com.jingdong.app.mall" -> "京东"
            pkg == "com.taobao.taobao" -> "淘宝"
            pkg == "com.eg.android.AlipayGphone" -> "支付宝"
            pkg == "com.tencent.mm" -> "微信"
            else -> pkg.substringAfterLast('.')
        }
        return AgentObservation(
            packageName = pkg,
            activityName = activity,
            appName = appName,
            screenWidth = screenW,
            screenHeight = screenH,
            nodes = allBounds,
            screenshotBase64 = shotB64,
            deepLinks = request.deepLinks,
            snapshotId = snapshotId,
            compactTreeText = compactText,
            annotatedScreenshot = annotated
        )
    }

    override suspend fun launchApp(pkg: String): String {
        state.applyBridgeConfig()
        return withContext(Dispatchers.Default) { state.bridge.launchApp(pkg) }
    }

    override suspend fun openDeepLink(url: String): String {
        state.applyBridgeConfig()
        val safeUrl = url.trim()
        require(safeUrl.contains("://")) { "非法深链/网址格式" }
        // 这些 scheme 可以读本地文件或直接拉起任意组件，AI 永远不应该自动调用。
        val scheme = safeUrl.substringBefore("://").lowercase()
        require(scheme !in setOf("intent", "file", "content", "javascript", "data", "android-app")) {
            "出于安全考虑，AI 不能打开 $scheme:// 链接"
        }
        // 使用默认开启的 script_run 调用 app.openUrl，不再依赖默认关闭的 shell 分组，且无 shell 注入风险
        val js = "app.openUrl(${Js.quote(safeUrl)});"
        return withContext(Dispatchers.Default) {
            state.bridge.runScript(js, "a6studio_open_url")
        }
    }

    override suspend fun clickNodeRef(
        nodeRef: String,
        snapshotId: String,
        fallbackNode: LayoutNode?,
        by: String,
        value: String,
        compass: String
    ): String {
        state.applyBridgeConfig()
        val tried = withContext(Dispatchers.Default) {
            runSuspendCatching {
                state.bridge.uiClick(nodeRef = nodeRef, snapshotId = snapshotId.takeIf { it.isNotBlank() })
            }
        }
        if (tried.isSuccess) {
            return "已通过快照引用 $nodeRef 点击：${tried.getOrNull()?.text.orEmpty().take(60)}"
        }
        if (fallbackNode == null && value.isBlank()) {
            throw tried.exceptionOrNull() ?: IllegalStateException("快照引用 $nodeRef 点击失败")
        }
        return clickNode(fallbackNode, by, value, compass)
    }

    override suspend fun inputTextRef(
        nodeRef: String,
        snapshotId: String,
        fallbackNode: LayoutNode?,
        text: String
    ): String {
        state.applyBridgeConfig()
        val tried = withContext(Dispatchers.Default) {
            runSuspendCatching {
                state.bridge.uiSetText(text = text, nodeRef = nodeRef, snapshotId = snapshotId.takeIf { it.isNotBlank() })
            }
        }
        if (tried.isSuccess) {
            return "已通过快照引用 $nodeRef 输入文字：${tried.getOrNull()?.text.orEmpty().take(60)}"
        }
        if (fallbackNode == null) {
            throw tried.exceptionOrNull() ?: IllegalStateException("快照引用 $nodeRef 输入失败")
        }
        return inputText(fallbackNode, text)
    }

    override suspend fun clickNode(
        node: LayoutNode?,
        by: String,
        value: String,
        compass: String
    ): String {
        state.applyBridgeConfig()
        // 1. 优先用默认开启的 ui_click(selector) 精确点击（宿主自动爬升可点祖先，不依赖默认关闭的 ui_gesture 分组）
        if (node != null && !node.isVisualOnly) {
            val exactSel = SelectorDialectTranslator.exactNodeSelector(node)
            if (exactSel.isNotEmpty()) {
                val tried = withContext(Dispatchers.Default) {
                    runSuspendCatching { state.bridge.uiClick(selector = exactSel) }
                }
                if (tried.isSuccess) {
                    return "已通过无障碍选择器点击「${node.label.ifBlank { value }}」 ${tried.getOrNull()?.text.orEmpty().take(60)}"
                }
            }
        }
        // 2. 指定了 by/value 时按方言翻译后的 selector 点击（content* 会依次尝试 text* / desc*）
        if (value.isNotBlank()) {
            val selectors = SelectorDialectTranslator.toBridgeSelectors(by.ifBlank { "text" }, value)
            for (sel in selectors) {
                val tried = withContext(Dispatchers.Default) {
                    runSuspendCatching { state.bridge.uiClick(selector = sel) }
                }
                if (tried.isSuccess) {
                    return "已按 ${by.ifBlank { "text" }}(\"$value\") 点击：${tried.getOrNull()?.text.orEmpty().take(60)}"
                }
            }
        }
        // 3. 视觉节点或选择器失败时再退回坐标点击（需开启 ui_gesture）
        if (node != null && node.hasValidBounds) {
            val target = resolveClickableNodeCenter(node, state.stepAllBoundsNodes)
            val res = withContext(Dispatchers.Default) {
                state.bridge.uiClick(x = target.first, y = target.second)
            }
            return "已点击节点坐标「${node.label.ifBlank { value }}」(${target.first},${target.second}) ${res.text.take(60)}"
        }
        val fallbackSelectors = SelectorDialectTranslator.toBridgeSelectors(by.ifBlank { "text" }, value)
        var lastError: Throwable? = null
        for (sel in fallbackSelectors) {
            val res = withContext(Dispatchers.Default) {
                runSuspendCatching { state.bridge.uiClick(selector = sel) }
            }
            if (res.isSuccess) {
                return "已按 $by(\"$value\") 点击：${res.getOrThrow().text.take(60)}"
            }
            lastError = res.exceptionOrNull()
        }
        throw lastError ?: IllegalStateException("点击失败：$by(\"$value\")")
    }

    override suspend fun clickXy(x: Int, y: Int): String {
        state.applyBridgeConfig()
        val res = withContext(Dispatchers.Default) { state.bridge.uiClick(x = x, y = y) }
        return "已点击坐标 ($x,$y)：${res.text.take(60)}"
    }

    override suspend fun inputText(node: LayoutNode?, text: String): String {
        state.applyBridgeConfig()
        // MCP ui_set_text 必须提供 selector 或 nodeRef，且无需焦点/键盘即可直接设文本。
        // 以前找不到节点时盲选 className=EditText，多输入框页面会把文字填进错误字段；
        // 现在没有可靠的目标选择器就直接报错，由上层记录失败并停止/重试。
        val selector = node
            ?.takeIf { !it.isVisualOnly }
            ?.let { SelectorDialectTranslator.exactNodeSelector(it) }
            ?.takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("无法定位输入框：当前节点没有可用的选择器")
        val res = withContext(Dispatchers.Default) {
            state.bridge.uiSetText(text = text, selector = selector, timeoutMs = 10_000)
        }
        return "已输入文字：${res.text.take(60)}"
    }

    override suspend fun swipe(direction: String, screenWidth: Int, screenHeight: Int): String {
        state.applyBridgeConfig()
        val w = screenWidth.coerceAtLeast(720)
        val h = screenHeight.coerceAtLeast(1280)
        val (x1, y1, x2, y2) = when (direction.lowercase()) {
            "down" -> listOf(w / 2, (h * 0.42).toInt(), w / 2, (h * 0.64).toInt())
            "left" -> listOf((w * 0.82).toInt(), h / 2, (w * 0.18).toInt(), h / 2)
            "right" -> listOf((w * 0.18).toInt(), h / 2, (w * 0.82).toInt(), h / 2)
            else -> listOf(w / 2, (h * 0.64).toInt(), w / 2, (h * 0.42).toInt())
        }
        return try {
            val res = withContext(Dispatchers.Default) { state.bridge.uiSwipe(x1, y1, x2, y2, durationMs = 620) }
            "已滑动($direction)：${res.text.take(60)}"
        } catch (e: BridgeException) {
            if (e.code != "TOOL_DISABLED") throw e
            // ui_gesture 分组默认关闭时，自动降级到默认开启的 ui_scroll
            val scrollDir = when (direction.lowercase()) {
                "down" -> "backward"
                "left" -> "right"
                "right" -> "left"
                else -> "forward"
            }
            val res = withContext(Dispatchers.Default) { state.bridge.uiScroll(scrollDir, times = 1) }
            "手势分组未开启，已改用无障碍滚动($scrollDir)：${res.text.take(60)}"
        }
    }

    override suspend fun pressKey(key: String): String {
        state.applyBridgeConfig()
        val res = withContext(Dispatchers.Default) { state.bridge.uiPressKey(key) }
        return "已按键($key)：${res.text.take(60)}"
    }

    override suspend fun waitMs(ms: Long) {
        delay(ms.coerceIn(100L, 20_000L))
    }

    override suspend fun runScriptAndInspect(
        jsSource: String,
        scriptName: String,
        observeAfterMs: Long
    ): AgentScriptRunResult {
        state.applyBridgeConfig()
        val outcome = withContext(Dispatchers.Default) {
            state.bridge.runScriptStructured(jsSource, scriptName)
        }
        state.aiAgentScriptExecutionId = outcome.executionId
        // runScriptStructured 在服务端返回纯文本时会放进 rawText（consoleEntries 为空），
        // logSummary 兜底 rawText，不会把试跑输出吞成空串。
        val runOut = outcome.logSummary
        delay(observeAfterMs.coerceIn(1_500L, 15_000L))
        val tail = withContext(Dispatchers.Default) {
            runSuspendCatching { state.bridge.consoleTail(40) }.getOrDefault("")
        }
        val obs = runSuspendCatching { observe(includeScreenshot = false) }.getOrDefault(AgentObservation())
        val combinedLog = buildString {
            if (runOut.isNotBlank()) appendLine(runOut.trim())
            if (tail.isNotBlank()) append(tail.trim())
        }.trim()
        val err = outcome.exceptionMessage?.takeIf { it.isNotBlank() }
            ?: AiDeviceAgentEngine.extractFirstErrorFromLog(combinedLog)
        return AgentScriptRunResult(
            ok = err.isBlank() && !outcome.isError,
            consoleLog = combinedLog,
            errorSummary = err,
            observationAfter = obs
        )
    }

    override suspend fun stopAllScripts() {
        val id = state.aiAgentScriptExecutionId ?: return
        runSuspendCatching {
            state.applyBridgeConfig()
            withContext(Dispatchers.Default) { state.bridge.scriptStop(id) }
        }
        state.aiAgentScriptExecutionId = null
    }

    private fun resolveClickableNodeCenter(node: LayoutNode, allNodes: List<LayoutNode>): Pair<Int, Int> {
        if (node.clickable) return node.centerX to node.centerY
        var cur = node
        var hops = 0
        while (hops < 8 && cur.parentIndex in allNodes.indices) {
            val parent = allNodes[cur.parentIndex]
            if (parent.clickable && parent.hasValidBounds) {
                // 若当前子节点本就在可点父容器内部，直接点子节点中心最不容易偏到卡片边缘
                if (node.centerX in parent.left..parent.right && node.centerY in parent.top..parent.bottom) {
                    return node.centerX to node.centerY
                }
                return parent.centerX to parent.centerY
            }
            cur = parent
            hops++
        }
        return node.centerX to node.centerY
    }
}

// ---- StudioState 面向 UI 的 AI Agent 控机与自动试跑修复入口 ----

/**
 * 启动「AI 自主控机探索并生成脚本」：
 * 若使用云端大模型，先弹出一次脱敏告知确认卡（确认后本次探索连续执行，遇支付/下单等高危操作再逐项暂停确认）。
 */
fun StudioState.requestAiDeviceAgentExplore() {
    if (anyAiBusy()) return
    if (bridgeUrl.isBlank()) {
        aiAgentStatus = "请先在「真机 → 连接」连上 AutoJs6 真机后再启动 AI 控机探索"
        toast(aiAgentStatus)
        return
    }
    val goal = aiWorkflowPrompt.trim().ifBlank {
        "打开当前应用完成签到与领福利任务，关闭干扰弹窗"
    }
    aiWorkflowPrompt = goal

    val request = AiAgentRequest(this, AiAgentRequest.Task.EXPLORE)
    if (mayUseCloudProvider()) {
        val visionNote = if (aiAgentUseVision) "控件树 + 压缩屏幕截图（多模态）" else "仅脱敏控件树（纯文本）"
        pendingAiAgentAction = request
        pendingAiAgentCloudConfirm = buildString {
            appendLine("即将启动 AI 控机探索（最多 $aiAgentMaxSteps 步）")
            appendLine("目标：$goal")
            appendLine("通道：${llmProvider.label} · 视觉模式：$visionNote")
            append("安全保证：每步发送前自动脱敏；遇到支付/下单/删除/授权等高危操作会强制暂停等您确认；随时可点「⏹ 紧急停止」。")
        }
        return
    }
    startAiDeviceAgentExploreInternal(request)
}

/**
 * 启动「真机自动试跑并自愈修复」闭环（最多 3 轮：发真机试跑 → 读控制台日志与新页面 → AI 修复积木 → 重跑）。
 */
fun StudioState.requestAiAutoVerifyRepair() {
    if (anyAiBusy()) return
    if (bridgeUrl.isBlank()) {
        aiAgentStatus = "请先在「真机 → 连接」连上 AutoJs6 真机后再启动自动试跑修复"
        toast(aiAgentStatus)
        return
    }
    if (repo.current.root.children["body"].orEmpty().isEmpty()) {
        aiAgentStatus = "当前画布为空，请先生成或打开一套脚本再试跑修复"
        toast(aiAgentStatus)
        return
    }
    showPane(Pane.AI)
    mobileSheet = MobileSheet.PANE

    val request = AiAgentRequest(this, AiAgentRequest.Task.REPAIR)
    if (mayUseCloudProvider()) {
        pendingAiAgentAction = request
        pendingAiAgentCloudConfirm = buildString {
            appendLine("即将启动真机自动试跑与 AI 自愈修复（最多 3 轮）")
            appendLine("工程：${repo.current.name} · 通道：${llmProvider.label}")
            append("将自动下发脚本到真机试跑、读取脱敏控制台报错与当前控件树并自动修补；随时可点「⏹ 紧急停止」。")
        }
        return
    }
    startAiAutoVerifyRepairInternal(request)
}

fun StudioState.confirmAiAgentCloudStart() {
    val request = pendingAiAgentAction ?: return
    if (anyAiBusy()) return
    pendingAiAgentAction = null
    pendingAiAgentCloudConfirm = null
    val changed = request.changedSetting(this)
    if (changed != null) {
        aiAgentStatus = "${changed}已变化，请重新预览并确认真机任务。"
        toast(aiAgentStatus)
        return
    }
    when (request.task) {
        AiAgentRequest.Task.EXPLORE -> startAiDeviceAgentExploreInternal(request)
        AiAgentRequest.Task.REPAIR -> startAiAutoVerifyRepairInternal(request)
    }
}

fun StudioState.cancelAiAgentCloudStart() {
    pendingAiAgentAction = null
    pendingAiAgentCloudConfirm = null
    aiAgentStatus = "已取消启动 AI 控机"
}

/** 人工审批高危控机动作（允许执行这一步 / 拒绝并安全停止）。 */
fun StudioState.approveAiAgentStep(allow: Boolean) {
    val deferred = aiAgentApprovalDeferred
    aiAgentApprovalDeferred = null
    aiAgentPendingApproval = null
    deferred?.complete(allow)
}

/** 紧急停止正在运行的 AI 控机探索或自动修复循环，并通知真机停止脚本。 */
fun StudioState.stopAiDeviceAgent() {
    aiAgentApprovalDeferred?.complete(false)
    aiAgentApprovalDeferred = null
    aiAgentPendingApproval = null
    aiAgentJob?.cancel()
    aiAgentJob = null
    // 状态这里已经复位；递增代次，让被取消任务迟到的 catch/finally 不再改写它。
    aiAgentToken++
    aiAgentRunning = false
    aiAgentStatus = "已紧急停止 AI 控机"
    val scriptId = aiAgentScriptExecutionId
    aiAgentScriptExecutionId = null
    if (scriptId != null) {
        scope.launch {
            runSuspendCatching {
                applyBridgeConfig()
                withContext(Dispatchers.Default) { bridge.scriptStop(scriptId) }
            }
        }
    }
    toast(if (scriptId != null) "已停止 AI 控机与本次试跑脚本" else "已停止 AI 控机")
}

/** 将当前已探索成功的控机轨迹立刻固化为离线积木蓝图（零 Token 可重复运行）。 */
fun StudioState.compileAiAgentTracesNow() {
    if (aiAgentTraces.none { it.ok }) {
        toast("暂无可固化的成功操作轨迹")
        return
    }
    val plan = AiDeviceAgentEngine.compileTracesToPlan(
        goal = aiWorkflowPrompt.ifBlank { "AI 控机录制任务" },
        traces = aiAgentTraces,
        targetPkg = aiAgentLastTargetPkg.ifBlank { stepTargetPkg },
        targetAppName = aiAgentLastTargetApp.ifBlank { stepTargetApp },
        providerUsed = llmProvider,
        modelUsed = llmConfig.geminiModel.ifBlank { llmConfig.openAiModel }
    )
    aiWorkflowPlan = plan
    aiWorkflowPlanBaseline = com.autojs6.studio.model.LenientProject.encode(repo.current)
    aiWorkflowStatus = "✓ 已将 ${aiAgentTraces.count { it.ok }} 步实测轨迹固化为 ${plan.steps.size} 步离线安全脚本"
    toast("已固化为离线脚本，点下方一键写入画布")
}

private fun StudioState.startAiDeviceAgentExploreInternal(request: AiAgentRequest) {
    val goal = request.goal
    aiAgentJob?.cancel()
    val token = ++aiAgentToken
    // 同步置位：launch 体是异步派发的，在它真正开始前按钮不能再被点第二次。
    aiAgentRunning = true
    aiAgentJob = scope.launch {
        aiAgentTraces = emptyList()
        aiAgentRepairLogs = emptyList()
        aiAgentPendingApproval = null
        aiAgentStatus = "正在初始化 AI 控机引擎…"
        try {
            val driver = McpAgentDeviceDriver(this@startAiDeviceAgentExploreInternal, request)
            val outcome = AiDeviceAgentEngine.runExploreLoop(
                goal = goal,
                driver = driver,
                decideStep = { req ->
                    withContext(Dispatchers.Default) {
                        llmClient.decideAgentStep(req, request.llmConfig)
                    }
                },
                maxSteps = request.maxSteps,
                provider = request.llmProvider,
                useVision = request.useVision,
                deepLinks = request.deepLinks,
                onProgress = { status, traces ->
                    aiAgentStatus = status
                    aiAgentTraces = traces
                },
                onRequestApproval = { approvalReq: AgentApprovalRequest ->
                    val deferred = CompletableDeferred<Boolean>()
                    aiAgentApprovalDeferred = deferred
                    aiAgentPendingApproval = approvalReq
                    deferred.await()
                }
            )
            aiAgentTraces = outcome.traces
            aiAgentLastTargetPkg = outcome.targetPkg
            aiAgentLastTargetApp = outcome.targetAppName
            if (outcome.compiledPlan != null) {
                aiWorkflowPlan = outcome.compiledPlan
                aiWorkflowPlanBaseline = com.autojs6.studio.model.LenientProject.encode(repo.current)
                aiWorkflowStatus = "✓ ${outcome.compiledPlan.routingNote}（共 ${outcome.compiledPlan.steps.size} 步，可一键写入画布离线运行）"
            }
            aiAgentStatus = if (outcome.completed) "✓ ${outcome.summary}" else outcome.summary
            recordAiSession(
                kind = "device_agent",
                title = "AI 控机探索",
                provider = outcome.compiledPlan?.providerUsed ?: request.llmProvider,
                model = outcome.compiledPlan?.modelUsed?.takeIf { it.isNotBlank() }
                    ?: request.llmConfig.modelLabelFor(request.llmProvider),
                requestSummary = goal.take(120),
                references = outcome.traces.take(8).map { "step:${it.stepIndex}" },
                status = if (outcome.completed) "completed" else "stopped",
                verification = "${outcome.traces.count { it.ok }}/${outcome.traces.size} 步成功 · ${outcome.summary}"
            )
            toast(if (outcome.completed) "AI 控机完成并已生成离线脚本" else outcome.summary.take(36))
        } catch (e: CancellationException) {
            if (aiAgentToken == token) aiAgentStatus = "AI 控机已手动中止（已走通轨迹仍可一键固化）"
            throw e
        } catch (e: Exception) {
            aiAgentStatus = "AI 控机中断：${safeErrorMessage(e)}"
            toast(aiAgentStatus)
        } finally {
            // 被新任务顶替时，审批框和 running 已经属于新任务，旧 finally 不能去动。
            if (aiAgentToken == token) {
                aiAgentApprovalDeferred?.complete(false)
                aiAgentApprovalDeferred = null
                aiAgentPendingApproval = null
                aiAgentRunning = false
            }
        }
    }
}

private fun StudioState.startAiAutoVerifyRepairInternal(request: AiAgentRequest) {
    aiAgentJob?.cancel()
    val token = ++aiAgentToken
    aiAgentRunning = true
    // 记下试跑基于的工程：几分钟的闭环期间用户可能继续编辑，写回前必须确认工程没被动过。
    val initialProject = request.project
    aiAgentJob = scope.launch {
        aiAgentRepairLogs = emptyList()
        aiAgentStatus = "正在启动真机自动试跑与自愈修复闭环…"
        try {
            val driver = McpAgentDeviceDriver(this@startAiAutoVerifyRepairInternal, request)
            val outcome = AiDeviceAgentEngine.runAutoVerifyAndRepairLoop(
                initialProject = initialProject,
                goal = request.goal,
                driver = driver,
                generateRepairPlan = { repairReq ->
                    withContext(Dispatchers.Default) {
                        llmClient.generateWorkflow(repairReq, request.llmConfig)
                    }
                },
                maxRounds = 3,
                provider = request.llmProvider,
                onProgress = { msg -> aiAgentStatus = msg }
            )
            aiAgentRepairLogs = outcome.roundLogs
            if (outcome.lastPlan != null) {
                aiWorkflowPlan = outcome.lastPlan
                aiWorkflowPlanBaseline = com.autojs6.studio.model.LenientProject.encode(repo.current)
            }
            val changed = outcome.finalProject != initialProject
            val userEdited = repo.current != initialProject
            if (changed && !userEdited) {
                repo.snapshot("AI 真机自动试跑修复")
                repo.setProjectDirect(outcome.finalProject)
                refreshAll()
            }
            if (changed && userEdited) {
                // 不整体覆盖用户在试跑期间的编辑：修复方案（如有）保留为待审方案，由用户决定是否写入。
                aiAgentStatus = if (outcome.lastPlan != null) "试跑期间工程已被修改，修复结果未自动写回；修复方案已保留在下方，确认后可手动写入画布"
                else "试跑期间工程已被修改，修复结果未自动写回；本轮没有产出可保留的修复方案，可在确认工程后重新试跑"
                toast("工程已变更，未自动覆盖")
            } else {
                aiAgentStatus = if (outcome.succeeded) "✓ ${outcome.summary}" else outcome.summary
                toast(if (outcome.succeeded) "真机自动试跑验证通过" else outcome.summary.take(40))
            }
            recordAiSession(
                kind = "auto_repair",
                title = "真机自动试跑修复",
                provider = outcome.lastPlan?.providerUsed ?: request.llmProvider,
                model = outcome.lastPlan?.modelUsed?.takeIf { it.isNotBlank() }
                    ?: request.llmConfig.modelLabelFor(request.llmProvider),
                requestSummary = request.goal.take(120),
                references = listOf("rounds:${outcome.roundLogs.size}"),
                status = when {
                    changed && userEdited -> "not_applied"
                    outcome.succeeded -> "passed"
                    else -> "failed"
                },
                verification = "${outcome.summary.take(160)} · 未自动覆盖用户编辑=${changed && userEdited}"
            )
        } catch (e: CancellationException) {
            if (aiAgentToken == token) aiAgentStatus = "自动试跑修复已手动停止"
            throw e
        } catch (e: Exception) {
            aiAgentStatus = "自动试跑修复异常：${safeErrorMessage(e)}"
            toast(aiAgentStatus)
        } finally {
            if (aiAgentToken == token) aiAgentRunning = false
        }
    }
}
