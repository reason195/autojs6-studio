package com.autojs6.studio.ui

import com.autojs6.studio.ai.AiGenMode
import com.autojs6.studio.ai.AiWorkflowBuilder
import com.autojs6.studio.ai.AiWorkflowRequest
import com.autojs6.studio.bridge.ProxyPinFlow
import com.autojs6.studio.config.StudioAppIds
import com.autojs6.studio.importer.OfficialSamplesSupport
import com.autojs6.studio.security.Redaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

// ---- 零代码大模型脚本生成与自动修复 ----

/** 焦点提示不重复复制积木参数；完整工程上下文仍走现有脱敏与外发确认流程。 */
internal fun aiBlockFocusPrompt(block: com.autojs6.studio.model.Block): String {
    val label = com.autojs6.studio.catalog.Catalog.byType(block.type)?.let {
        com.autojs6.studio.catalog.Catalog.cleanName(it)
    } ?: block.type
    return "请聚焦检查并改进当前工程中选中的积木：$label（类型 ${block.type}，ID ${block.id}）。" +
        "只在确有必要时调整该步骤及直接相关的等待/选择器护栏；保留其他正常业务步骤、模块和工程设置。" +
        "先说明问题与修改理由，结果必须通过现有积木白名单校验。"
}

internal fun StudioState.openAiAssistant() {
    aiPaneSubTab = "ai"
    showPane(Pane.AI)
}

/** 将画布当前选中的积木作为焦点带入 AI 修复工作台。 */
fun StudioState.openAiAssistantForBlock(block: com.autojs6.studio.model.Block) {
    aiWorkflowMode = AiGenMode.FIX_CURRENT
    aiWorkflowPrompt = aiBlockFocusPrompt(block)
    openAiAssistant()
}

/** 将当前诊断转为修复请求；上下文内容在真正生成时仍经过原有脱敏/云端确认门禁。 */
internal fun aiIssueFocusPrompt(issue: com.autojs6.studio.diagnose.Issue): String = buildString {
    append("请解释并处理这条静态/运行诊断。标题：${issue.title}。")
    if (issue.ruleId.isNotBlank()) append("规则：${issue.ruleId}。")
    if (issue.loc.isNotBlank()) append("位置：${issue.loc}。")
    if (issue.blockId != null) append("关联积木 ID：${issue.blockId}。")
    val reason = issue.plainReason.ifBlank { issue.hint }
    if (reason.isNotBlank()) append("诊断详情：${reason.take(800)}。")
    append("先用简洁中文说明原因；如需改动，只修相关步骤并保留其他业务流程，给出可审阅的安全积木修复方案。")
}

fun StudioState.openAiAssistantForIssue(issue: com.autojs6.studio.diagnose.Issue) {
    aiWorkflowMode = AiGenMode.FIX_CURRENT
    aiWorkflowPrompt = aiIssueFocusPrompt(issue)
    openAiAssistant()
}

/**
 * 发起零代码 AI 流程规划：
 *  - 自动按需采集真机当前页面控件树（含 compass 路径），杜绝模型瞎编按钮名；
 *  - 自动融合 ProxyPin 深链与接口摘要、当前工程积木与最近报错日志；
 *  - 若将调用云端模型，先弹出脱敏载荷预览由用户确认，严守隐私安全门禁。
 */
fun StudioState.requestAiWorkflowGenerate(
    rawPrompt: String = aiWorkflowPrompt,
    mode: AiGenMode = aiWorkflowMode
) {
    if (anyAiBusy()) return
    cancelAiWorkflowCloudSend()
    aiWorkflowPlan = null
    aiWorkflowPlanBaseline = com.autojs6.studio.model.LenientProject.encode(repo.current)
    val prompt = rawPrompt.trim().ifBlank {
        when (mode) {
            AiGenMode.FIX_CURRENT -> "分析当前脚本报错与真机屏幕控件，修复找不到的选择器并补全弹窗/等待护栏"
            AiGenMode.APPEND_STEPS -> "根据当前真机页面控件，为当前脚本追加下一步核心操作"
            AiGenMode.CREATE_FULL -> "自动完成当前应用页面的核心任务，并处理倒计时与弹窗"
        }
    }
    aiWorkflowPrompt = prompt
    aiWorkflowMode = mode
    aiWorkflowStatus = "正在汇总真机画面与抓包上下文…"
    launchAiWorkflow {
        try {
            var nodes = stepAllBoundsNodes.ifEmpty { stepLayoutNodes }
            var pkg = stepTargetPkg
            var appName = stepTargetApp

            // 勾选了读取真机画面时，尝试实时抓取一次最新前台窗口与控件树（失败容错不阻断生成，并给出清晰状态）
            var screenContextNote = ""
            if (aiIncludeScreenContext && bridgeUrl.isNotBlank()) {
                val captureRes = runSuspendCatching {
                    applyBridgeConfig()
                    val win = withContext(Dispatchers.Default) { bridge.currentWindow(timeoutMs = 5_000) }
                    if (win.packageName.isNotBlank() && !StudioAppIds.isStudio(win.packageName)) {
                        pkg = win.packageName
                        if (appName.isBlank()) appName = pkg
                    }
                    val dump = withContext(Dispatchers.Default) {
                        bridge.uiDumpSupplemented(maxNodes = 400, maxDepth = 32, timeoutMs = 8_000)
                    }
                    val freshBounds = parseAllBoundsNodes(dump)
                    if (freshBounds.isNotEmpty()) {
                        nodes = freshBounds
                        stepAllBoundsNodes = freshBounds
                        stepLayoutNodes = parseLayoutNodes(dump)
                    }
                }
                if (captureRes.isFailure) {
                    val cause = captureRes.exceptionOrNull()?.let { safeErrorMessage(it) } ?: "连接失败"
                    screenContextNote = if (nodes.isNotEmpty()) {
                        "（实时抓屏失败：$cause，已回退使用缓存控件）"
                    } else {
                        "（实时抓屏失败：$cause，当前无屏幕控件上下文）"
                    }
                }
            }

            // 若未连真机，尝试从工程已有启动积木（launchAndWait / launchPackage / kitBoot）读取包名
            if (pkg.isBlank()) {
                val launcher = repo.current.root.children["body"].orEmpty().firstOrNull {
                    it.type == "launchAndWait" || it.type == "launchPackage" || it.type == "kitBoot"
                }
                pkg = launcher?.params?.get("pkg")?.asText().orEmpty()
            }

            // 汇总最近真机日志中的完整上下文与报错（修错模式额外补拉一次真机控制台尾行）
            val activeLogs = deviceLog
            val errEntries = activeLogs.filter { entry ->
                entry.level == "error" || entry.level == "warn" ||
                    entry.msg.contains("失败") || entry.msg.contains("未找到") ||
                    entry.msg.contains("超时") || entry.msg.contains("找不到") ||
                    entry.msg.contains("异常") || entry.msg.contains("error", ignoreCase = true) ||
                    entry.msg.contains("exception", ignoreCase = true) ||
                    entry.msg.contains("timeout", ignoreCase = true)
            }.takeLast(12)
            val recentTail = activeLogs.takeLast(25)
            val liveConsoleTail = if (mode == AiGenMode.FIX_CURRENT && bridgeUrl.isNotBlank()) {
                runSuspendCatching {
                    withContext(Dispatchers.Default) { bridge.consoleTail(40) }
                }.getOrDefault("").trim()
            } else ""
            val errLogs = buildString {
                if (errEntries.isNotEmpty()) {
                    appendLine("【报错与警告摘要】")
                    errEntries.forEach { appendLine("[${it.level}] ${it.msg}") }
                }
                if (recentTail.isNotEmpty()) {
                    appendLine("【最近执行日志（最后 ${recentTail.size} 条）】")
                    recentTail.forEach { appendLine("[${it.level}] ${it.msg}") }
                }
                if (liveConsoleTail.isNotBlank()) {
                    appendLine("【真机控制台尾行】")
                    append(liveConsoleTail.takeLast(1200))
                }
            }.trim()
            aiLastFixErrorLog = errLogs

            if (!workflowProjectUnchanged()) return@launchAiWorkflow
            val req = AiWorkflowRequest(
                prompt = prompt,
                mode = mode,
                appPackage = pkg,
                appName = appName,
                screenNodes = if (aiIncludeScreenContext) nodes else emptyList(),
                deepLinks = if (aiIncludeTrafficContext) stepDeepLinks else emptyList(),
                trafficEndpoints = if (aiIncludeTrafficContext) trafficEndpoints else emptyList(),
                currentBlocksSummary = AiWorkflowBuilder.summarizeProjectBlocks(repo.current),
                projectModulesSummary = AiWorkflowBuilder.summarizeProjectModules(repo.current),
                diagnosticsSummary = AiWorkflowBuilder.summarizeDiagnostics(repo.current),
                lastErrorLog = if (mode == AiGenMode.FIX_CURRENT) errLogs else "",
                officialSampleRefs = runCatching {
                    OfficialSamplesSupport.buildAiReferences(
                        goal = prompt,
                        samples = agentTools.deviceSamples,
                        sources = agentTools.sampleSources
                    )
                }.getOrDefault(""),
                provider = llmProvider
            )

            if (mayUseCloudProvider()) {
                val preview = llmClient.buildWorkflowUserPrompt(req)
                pendingAiWorkflowRequest = req
                pendingAiWorkflowConfig = llmConfig
                pendingAiWorkflowProvider = llmProvider
                pendingAiWorkflowPreview = buildString {
                    appendLine("模式：${mode.label} · 通道：${llmProvider.label}")
                    if (screenContextNote.isNotBlank()) appendLine(screenContextNote)
                    appendLine("已自动脱敏载荷（共 ${preview.length} 字符，以下为预览）：")
                    append(preview.take(1200))
                    if (preview.length > 1200) append("\n…")
                }
                aiWorkflowStatus = "即将发送脱敏上下文至云端大模型，请核对下方预览并点「确认生成」$screenContextNote"
                return@launchAiWorkflow
            }

            pendingAiWorkflowRequest = null
            pendingAiWorkflowPreview = null
            pendingAiWorkflowConfig = null
            pendingAiWorkflowProvider = null
            executeAiWorkflowGenerate(req, llmConfig, llmProvider)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            aiWorkflowStatus = "准备上下文失败：${safeErrorMessage(e)}"
        }
    }
}

fun StudioState.confirmAiWorkflowCloudSend() {
    val req = pendingAiWorkflowRequest ?: return
    if (anyAiBusy() || !workflowProjectUnchanged()) return
    val config = pendingAiWorkflowConfig ?: return
    val provider = pendingAiWorkflowProvider ?: return
    val changed = when {
        req.prompt != aiWorkflowPrompt.trim() || req.mode != aiWorkflowMode -> "需求或生成模式"
        provider != llmProvider || config != llmConfig -> "模型配置"
        !aiIncludeScreenContext && req.screenNodes.isNotEmpty() -> "屏幕上下文选项"
        !aiIncludeTrafficContext && (req.deepLinks.isNotEmpty() || req.trafficEndpoints.isNotEmpty()) -> "流量上下文选项"
        else -> null
    }
    if (changed != null) {
        cancelAiWorkflowCloudSend()
        aiWorkflowStatus = "${changed}已变化，请重新生成预览后再确认。"
        toast(aiWorkflowStatus)
        return
    }
    pendingAiWorkflowRequest = null
    pendingAiWorkflowConfig = null
    pendingAiWorkflowProvider = null
    pendingAiWorkflowPreview = null
    launchAiWorkflow {
        try {
            executeAiWorkflowGenerate(req, config, provider)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            aiWorkflowStatus = "AI 生成失败：${safeErrorMessage(e)}"
        }
    }
}

/**
 * AI 生成任务的唯一出入口。busy 在 launch **之前**同步置位：Main 调度是排队执行的，旧写法在协程体里
 * 才置位，连点两下会并发两次生成。句柄存进 [StudioState.aiWorkflowJob]，切换项目时才能真正取消；
 * LAZY 启动保证协程体运行前句柄已赋值。finally 只在句柄仍是自己时复位——已被取消、替换的旧任务
 * 不得清掉新任务的 busy。
 */
private fun StudioState.launchAiWorkflow(block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) {
    aiWorkflowBusy = true
    val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
        try {
            block()
        } finally {
            if (aiWorkflowJob === coroutineContext[kotlinx.coroutines.Job]) {
                aiWorkflowJob = null
                aiWorkflowBusy = false
            }
        }
    }
    aiWorkflowJob = job
    job.start()
}

fun StudioState.cancelAiWorkflowCloudSend() {
    pendingAiWorkflowRequest = null
    pendingAiWorkflowConfig = null
    pendingAiWorkflowProvider = null
    pendingAiWorkflowPreview = null
    aiWorkflowStatus = "已取消发送云端"
}

private fun StudioState.workflowProjectUnchanged(): Boolean {
    if (aiWorkflowPlanBaseline == com.autojs6.studio.model.LenientProject.encode(repo.current)) return true
    cancelAiWorkflowCloudSend()
    aiWorkflowStatus = "工程已变化，请重新生成 AI 方案"
    return false
}

private suspend fun StudioState.executeAiWorkflowGenerate(
    req: AiWorkflowRequest,
    config: com.autojs6.studio.ai.LlmConfig = llmConfig,
    provider: com.autojs6.studio.ai.LlmProviderId = llmProvider
) {
    aiWorkflowStatus = if (req.mode == AiGenMode.FIX_CURRENT) {
        "正在由 ${provider.label} 诊断当前工程报错并生成修复方案…"
    } else {
        "正在由 ${provider.label} 规划可视化积木流程…"
    }
    val plan = try {
        withContext(Dispatchers.Default) {
            llmClient.generateWorkflow(req.copy(provider = provider), config) { p ->
                val phase = if (p.thinking) "思考中 · " else ""
                val msg = "正在接收 ${p.provider.label} (${p.model}) 响应（${phase}已收 ${p.receivedChars} 字）…"
                scope.launch { if (aiWorkflowBusy) aiWorkflowStatus = msg }
            }
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        aiWorkflowPlan = null
        val errMsg = safeErrorMessage(e)
        aiWorkflowStatus = "⚠ 外部模型调用失败：$errMsg。请展开「模型配置」检查地址/Key 并点「测试连通」后重试。"
        toast("外部模型调用失败")
        return
    }
    if (!workflowProjectUnchanged()) return
    aiWorkflowPlan = plan
    aiWorkflowPlanMode = req.mode
    aiWorkflowStatus = "✓ ${plan.routingNote}（共 ${plan.steps.size} 步，审阅后写入画布）"
    aiWorkflowSessionEntryId = recordAiSession(
        kind = "workflow_generate",
        title = "AI 流程生成 · ${req.mode.label}",
        provider = plan.providerUsed,
        model = plan.modelUsed,
        requestSummary = "${req.mode.label} · ${req.prompt.take(120)}",
        references = listOf("mode:${req.mode.id}"),
        status = "previewed",
        verification = "蓝图解析与密钥扫描通过（${plan.steps.size} 步），尚未应用"
    )
    toast(if (req.mode == AiGenMode.FIX_CURRENT) "AI 修复方案已生成（${plan.steps.size} 步）" else "AI 流程已生成：${plan.steps.size} 步")
}

/** 将 AI 生成的蓝图经安全护栏编译写入画布，并自动跳转到运行页供试跑。 */
fun StudioState.applyAiWorkflowPlan(replaceCurrent: Boolean) {
    val mode = if (replaceCurrent) AiGenMode.CREATE_FULL else AiGenMode.APPEND_STEPS
    applyAiWorkflowPlan(mode)
}

/** 按明确模式（全新替换 / 末尾追加 / 修复当前工程并保留模块）将 AI 蓝图写入画布。 */
fun StudioState.applyAiWorkflowPlan(mode: AiGenMode) {
    val plan = aiWorkflowPlan ?: return
    if (running || anyAiBusy()) {
        toast("请等待运行或 AI 任务结束再应用方案")
        return
    }
    // 方案是针对生成那一刻的工程算的；若期间用户改过画布，直接套用可能覆盖或错接步骤。
    val baseline = aiWorkflowPlanBaseline
    if (baseline != null && baseline != com.autojs6.studio.model.LenientProject.encode(repo.current)) {
        aiWorkflowStatus = "⚠ 工程在方案生成后已被修改，为避免覆盖新改动，请重新生成方案后再应用"
        toast("工程已变化，请重新生成 AI 方案")
        return
    }
    val res = AiWorkflowBuilder.compileToProject(
        plan = plan,
        baseProject = repo.current,
        mode = mode,
        failedLogHint = aiLastFixErrorLog
    )
    if (!res.accepted) {
        aiWorkflowStatus = "⚠ 护栏拦截：${res.errors.joinToString("；")}"
        toast(aiWorkflowStatus)
        return
    }
    val snapLabel = when (mode) {
        AiGenMode.CREATE_FULL -> "AI 生成整套脚本"
        AiGenMode.APPEND_STEPS -> "AI 追加步骤"
        AiGenMode.FIX_CURRENT -> "AI 自动修复当前脚本"
    }
    repo.snapshot(snapLabel)
    repo.setProjectDirect(res.project)
    aiWorkflowPlan = null
    aiWorkflowPlanBaseline = null
    refreshAll()
    val patchId = com.autojs6.studio.ai.AiSessionLog.newPatchIdForCount(res.addedCount)
    if (aiWorkflowSessionEntryId != null) {
        attachAiSessionPatch(
            aiWorkflowSessionEntryId,
            patchId,
            "积木白名单/护栏/密钥扫描通过，已写入画布（可撤销），主流程 ${res.addedCount} 步"
        )
        aiWorkflowSessionEntryId = null
    } else {
        recordAiSession(
            kind = "apply_plan",
            title = snapLabel,
            provider = plan.providerUsed,
            model = plan.modelUsed,
            requestSummary = "应用 ${plan.steps.size} 步方案（${mode.label}）",
            references = listOf("mode:${mode.id}"),
            status = "applied",
            verification = "积木白名单/护栏/密钥扫描通过，已写入画布（可撤销），主流程 ${res.addedCount} 步"
        )
    }
    val warnSuffix = if (res.warnings.isNotEmpty()) "（提示：${res.warnings.first()}）" else ""
    aiWorkflowStatus = when (mode) {
        AiGenMode.FIX_CURRENT ->
            "✓ 已应用修复（主流程 ${res.addedCount} 步，已保留 ${res.project.modules.size} 个模块）$warnSuffix，可直接点「▶ 运行」复测"
        else ->
            "✓ 已写入画布（${res.addedCount} 个积木）$warnSuffix，可直接点「▶ 运行」试跑"
    }
    toast(if (mode == AiGenMode.FIX_CURRENT) "修复已应用，点「▶ 运行」复测" else "已写入画布，点「▶ 运行」即可试跑")
    showPane(Pane.RUN)
}

/** 先让用户检查失败线索及上下文选项，点生成后再采集、发送。 */
fun StudioState.openAiFixCurrentProject() {
    val activeLogs = deviceLog
    val firstErr = activeLogs.lastOrNull { entry ->
        entry.level == "error" || entry.level == "warn" ||
            entry.msg.contains("失败") || entry.msg.contains("未找到") ||
            entry.msg.contains("超时") || entry.msg.contains("找不到") ||
            entry.msg.contains("error", ignoreCase = true) ||
            entry.msg.contains("exception", ignoreCase = true)
    }?.msg?.trim().orEmpty()
    val firstDiag = com.autojs6.studio.diagnose.Diagnose.scan(repo.current).firstOrNull()?.let {
        val hintText = it.hint.ifBlank { it.plainReason }
        if (hintText.isNotBlank()) "${it.title}：$hintText" else it.title
    }.orEmpty()
    val clue = com.autojs6.studio.security.Redaction.redactAndTruncate(
        runFailureText.orEmpty().ifBlank { firstErr }.ifBlank { firstDiag }, 120
    )
    if (!aiWorkflowBusy) {
        cancelAiWorkflowCloudSend()
        aiWorkflowPlan = null
        aiWorkflowStatus = "检查下方需求和上下文选项，点「诊断并修复当前脚本」生成方案"
    }
    aiWorkflowMode = AiGenMode.FIX_CURRENT
    aiWorkflowPrompt = if (clue.isNotBlank()) {
        "修复当前脚本报错「${clue.take(120)}」，保留原有正常步骤和模块，结合真机当前页面控件修正失败节点"
    } else {
        "检查当前工程积木与真机当前页面控件，修复找不到节点或执行失败的步骤并保留原有模块"
    }
    openAiAssistant()
}

// ---- ProxyPin 1.4+ 全链路 MCP 深度能力 ----

private fun StudioState.ensureProxyPinConfigured() {
    proxyPin.configure(proxyPinUrl, proxyPinToken, allowLocal = true)
}

/** 读取 ProxyPin 已保存的历史抓包会话列表（`list_histories`）。 */
fun StudioState.loadProxyPinHistories() {
    if (proxyPinActionBusy) return
    proxyPinState.actionBusy = true
    scope.launch {
        trafficStatus = "正在读取 ProxyPin 历史抓包会话…"
        try {
            ensureProxyPinConfigured()
            val resp = withContext(Dispatchers.Default) {
                proxyPin.listHistories()
            }
            if (!resp.ok) {
                trafficStatus = "读取历史会话失败：${resp.errorMessage}"
                return@launch
            }
            val list = ProxyPinFlow.parseHistories(resp.data)
            proxyPinState.histories = list
            trafficStatus = if (list.isEmpty()) "ProxyPin 暂无已保存的历史会话（当前使用实时缓冲）"
            else "✓ 已读取 ${list.size} 个历史会话，点选即可切换数据源"
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            trafficStatus = "读取历史会话异常：${safeErrorMessage(e)}"
        } finally {
            proxyPinState.actionBusy = false
        }
    }
}

fun StudioState.selectProxyPinHistory(historyId: Long?) {
    proxyPinState.selectedHistoryId = historyId
    val label = if (historyId == null) "实时抓包缓冲" else {
        proxyPinHistories.firstOrNull { it.id == historyId }?.name ?: "历史会话 #$historyId"
    }
    trafficStatus = "已切换抓包来源：$label"
    autoAnalyzeProxyPin()
}

/** 使用 ProxyPin `search_flows` 在请求/响应体全文中搜索业务关键词（如 sign / taskList / openapp）。 */
fun StudioState.searchProxyPinBodyFlows(rawKeyword: String = proxyPinBodySearchQuery, side: String = "both") {
    val kw = rawKeyword.trim()
    if (kw.isEmpty()) {
        trafficStatus = "先输入要在请求/响应体中搜索的关键词（如 sign、taskList、openapp）"
        return
    }
    if (proxyPinActionBusy || aiBusy) return
    proxyPinState.bodySearchQuery = kw
    proxyPinState.actionBusy = true
    scope.launch {
        trafficStatus = "正在 ProxyPin 请求/响应体全文搜索「$kw」…"
        try {
            ensureProxyPinConfigured()
            val resp = withContext(Dispatchers.Default) {
                proxyPin.searchFlows(
                    keyword = kw,
                    side = side,
                    limit = 30,
                    historyId = selectedProxyPinHistoryId
                )
            }
            if (!resp.ok) {
                trafficStatus = "全文搜索失败：${resp.errorMessage}"
                return@launch
            }
            proxyPinState.lastTrafficReport = resp.redactionReport
            val flowsArr = ((resp.data as? JsonObject)?.get("flows") as? JsonArray) ?: JsonArray(emptyList())
            val parsed = parseTrafficFlowsArray(flowsArr)
            trafficFlows = parsed
            trafficDomains = parsed.map { it.domain }.filter { it.isNotBlank() }.distinct().take(12)
            trafficEndpoints = parsed.map { "${it.method} ${it.path}" }.distinct().take(30)
            trafficStatus = if (parsed.isEmpty()) "未在请求/响应体中搜到「$kw」（可尝试开启 HTTPS 解密或切换历史会话）"
            else "✓ 全文搜索「$kw」命中 ${parsed.size} 条请求，点任意条目可查看详情/重放/生成积木"
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            trafficStatus = "全文搜索异常：${safeErrorMessage(e)}"
        } finally {
            proxyPinState.actionBusy = false
        }
    }
}

/** 选中列表中的某条抓包，读取其脱敏详情、响应业务字段与可编辑请求参数。 */
fun StudioState.inspectTrafficFlow(flow: TrafficFlow) {
    if (proxyPinActionBusy) return
    proxyPinState.selectedFlowId = flow.flowId
    proxyPinState.actionBusy = true
    scope.launch {
        proxyPinState.selectedDetailText = "正在读取 ${flow.method} ${flow.path} 详情…"
        try {
            ensureProxyPinConfigured()
            val detail = withContext(Dispatchers.Default) {
                proxyPin.getFlowDetail(flow.flowId, historyId = selectedProxyPinHistoryId)
            }
            if (!detail.ok) {
                proxyPinState.selectedDetailText = "读取详情失败：${detail.errorMessage}"
                return@launch
            }
            val reqBody = ProxyPinFlow.requestBody(detail.data)
            val respBody = ProxyPinFlow.responseBody(detail.data)
            val respKeys = ProxyPinFlow.extractResponseKeys(detail.data)
            proxyPinState.selectedResponseKeys = respKeys

            // 同步更新参数编辑区，让「生成请求积木」直接针对当前选中的接口！
            trafficPayloadRaw = "{}"
            trafficParamValues = emptyMap()
            trafficParamOriginal = emptyMap()
            if (!reqBody.isNullOrBlank()) {
                val safe = ProxyPinFlow.sanitizeBody(reqBody)
                if (safe != null) {
                    trafficPayloadRaw = safe
                    val p = ProxyPinFlow.requestParams(detail.data)
                    trafficParamValues = p
                    trafficParamOriginal = p
                }
            }

            // 顺手提取响应体里的隐藏深链并补充进深链列表
            if (!respBody.isNullOrBlank()) {
                val extraLinks = extractDeepLinksFromBodyText(respBody)
                if (extraLinks.isNotEmpty()) {
                    stepDeepLinks = (stepDeepLinks + extraLinks).distinct().take(40)
                }
            }

            proxyPinState.selectedDetailText = buildString {
                appendLine("${flow.method} ${flow.url.ifBlank { "https://${flow.domain}${flow.path}" }}")
                if (flow.status > 0) appendLine("状态码：${flow.status}" + if (flow.durationMs >= 0) " · 耗时 ${flow.durationMs}ms" else "")
                if (respKeys.isNotEmpty()) appendLine("响应关键字段：${respKeys.joinToString(", ")}")
                if (!reqBody.isNullOrBlank()) {
                    appendLine("── 请求正文（脱敏预览）──")
                    appendLine(reqBody.take(600))
                }
                if (!respBody.isNullOrBlank()) {
                    appendLine("── 响应正文（脱敏预览）──")
                    append(respBody.take(900))
                }
            }.trim()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            proxyPinState.selectedDetailText = "读取详情异常：${safeErrorMessage(e)}"
        } finally {
            proxyPinState.actionBusy = false
        }
    }
}

/** 在 ProxyPin 侧一键重放当前选中的接口，验证不改参数时能否复现成功。 */
fun StudioState.replaySelectedTrafficFlow() {
    val flow = trafficFlows.firstOrNull { it.flowId == selectedTrafficFlowId } ?: trafficFlows.firstOrNull()
    if (flow == null || flow.flowId.isBlank()) {
        trafficStatus = "请先拉取并选中一条抓包记录"
        return
    }
    if (proxyPinActionBusy) return
    proxyPinState.actionBusy = true
    scope.launch {
        trafficStatus = "正在重放 ${flow.method} ${flow.path} …"
        try {
            ensureProxyPinConfigured()
            val resp = withContext(Dispatchers.Default) {
                proxyPin.replayFlow(flow.flowId, historyId = selectedProxyPinHistoryId)
            }
            if (!resp.ok) {
                trafficStatus = "重放失败：${resp.errorMessage}"
                return@launch
            }
            val dataObj = resp.data as? JsonObject
            val code = (dataObj?.get("status") as? JsonPrimitive)?.intOrNull
                ?: ((dataObj?.get("response") as? JsonObject)?.get("status") as? JsonPrimitive)?.intOrNull
            val preview = resp.data.toString().take(800)
            proxyPinState.selectedDetailText = "✓ 重放完成（耗时 ${resp.latencyMs}ms" +
                (if (code != null) "，HTTP $code" else "") +
                "）：\n$preview"
            trafficStatus = "✓ 重放完成（${resp.latencyMs}ms）"
            toast("接口重放完成")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            trafficStatus = "重放异常：${safeErrorMessage(e)}"
        } finally {
            proxyPinState.actionBusy = false
        }
    }
}

/** 导出当前选中抓包的脱敏 cURL 到剪贴板（`export_flow_curl`）。 */
fun StudioState.exportSelectedFlowCurl() {
    val flow = trafficFlows.firstOrNull { it.flowId == selectedTrafficFlowId } ?: trafficFlows.firstOrNull()
    if (flow == null || flow.flowId.isBlank()) {
        trafficStatus = "请先拉取并选中一条抓包记录"
        return
    }
    if (proxyPinActionBusy) return
    proxyPinState.actionBusy = true
    scope.launch {
        try {
            ensureProxyPinConfigured()
            val resp = withContext(Dispatchers.Default) {
                proxyPin.exportFlowCurl(flow.flowId, historyId = selectedProxyPinHistoryId)
            }
            if (!resp.ok) {
                trafficStatus = "导出 cURL 失败：${resp.errorMessage}"
                return@launch
            }
            val curl = ((resp.data as? JsonObject)?.get("curl") as? JsonPrimitive)?.contentOrNull
                ?: resp.data.toString()
            val safe = Redaction.redactTextPatterns(curl, maxStringLength = 16_000).text
            platform.copyToClipboard(safe)
            trafficStatus = "✓ 已复制脱敏 cURL（${safe.length} 字符）"
            toast("已复制脱敏 cURL 到剪贴板")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            trafficStatus = "导出 cURL 异常：${safeErrorMessage(e)}"
        } finally {
            proxyPinState.actionBusy = false
        }
    }
}

/** 诊断 ProxyPin HTTPS 解密开关与黑白名单配置（`get_ssl_proxying_list`）。 */
fun StudioState.diagnoseProxyPinSsl() {
    if (proxyPinActionBusy) return
    proxyPinState.actionBusy = true
    scope.launch {
        proxyPinState.sslDiagnosis = "正在检查 ProxyPin HTTPS 解密与黑白名单配置…"
        try {
            ensureProxyPinConfigured()
            val resp = withContext(Dispatchers.Default) {
                proxyPin.getSslProxyingList()
            }
            proxyPinState.sslDiagnosis = if (!resp.ok) {
                "诊断失败：${resp.errorMessage}"
            } else {
                ProxyPinFlow.diagnoseSslConfig(resp.data, proxyPinDomainFilter)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            proxyPinState.sslDiagnosis = "诊断异常：${safeErrorMessage(e)}"
        } finally {
            proxyPinState.actionBusy = false
        }
    }
}

internal fun parseTrafficFlowsArray(flows: JsonArray): List<TrafficFlow> {
    fun s(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    return flows.mapNotNull { el ->
        val o = el as? JsonObject ?: return@mapNotNull null
        val url = s(o, "url").ifBlank { s(o, "requestUrl") }
        // 这两条正则原先写在函数体里：一次抓包几千条 flow，就是几千次重复编译。
        val dom = s(o, "host").ifBlank { s(o, "domain") }.ifBlank {
            TRAFFIC_HOST_RE.find(url)?.groupValues?.get(1).orEmpty()
        }
        val path = s(o, "path").ifBlank { TRAFFIC_PATH_RE.find(url)?.groupValues?.get(1).orEmpty() }
        val method = s(o, "method").ifBlank { "GET" }
        val id = s(o, "id").ifBlank { s(o, "flowId") }
        val status = (o["status"] as? JsonPrimitive)?.intOrNull ?: 0
        val dur = (o["durationMs"] as? JsonPrimitive)?.intOrNull ?: -1
        val respSize = (o["responseSize"] as? JsonPrimitive)?.intOrNull ?: 0
        val ws = (o["websocket"] as? JsonPrimitive)?.booleanOrNull == true
        TrafficFlow(id, method, url, dom, path, status = status, durationMs = dur, responseSize = respSize, isWebSocket = ws)
    }
}

private val BODY_SCHEME_RE = Regex("""\b([a-z][a-z0-9+.-]{2,20}://[^\s"'<>\\]+)""", RegexOption.IGNORE_CASE)

internal fun extractDeepLinksFromBodyText(text: String, maxCount: Int = 12): List<String> {
    if (text.isBlank()) return emptyList()
    val out = LinkedHashSet<String>()
    BODY_SCHEME_RE.findAll(text).forEach { m ->
        val raw = m.groupValues[1].trimEnd(',', ';', ')', ']', '}')
        if (isCustomDeepLinkScheme(raw) && raw.length <= 512) {
            out += raw
            if (out.size >= maxCount) return out.toList()
        }
    }
    return out.toList()
}

// ---- ProxyPin 抓包列表纯逻辑筛选与同名接口去重 ----

internal enum class TrafficMethodFilter(val label: String) {
    ALL("全部"),
    POST("POST"),
    GET("GET")
}

internal data class TrafficDisplayGroup(
    val representative: TrafficFlow,
    val count: Int,
    val normalizedPath: String
)

private val STATIC_NOISE_EXTENSIONS = setOf(
    ".png", ".jpg", ".jpeg", ".gif", ".webp", ".svg", ".ico", ".bmp", ".avif",
    ".woff", ".woff2", ".ttf", ".otf", ".eot",
    ".mp4", ".mp3", ".m3u8", ".ts"
)

private val VOLATILE_QUERY_KEYS = setOf(
    "t", "_t", "ts", "timestamp", "nonce", "rand", "_", "r",
    "uuid", "traceid", "reqid", "requestid", "sign", "signature"
)

private val ROUTE_QUERY_KEYS = setOf(
    "functionid", "action", "method", "api", "op", "cmd", "type", "service", "event"
)

/** 判断抓包条目是否为常见静态图片/字体/音视频噪音资源（WebSocket 不视为静态噪音）。 */
internal fun isStaticNoiseTrafficFlow(flow: TrafficFlow): Boolean {
    if (flow.isWebSocket) return false
    val raw = flow.path.ifBlank { flow.url }.trim()
    if (raw.isEmpty()) return false
    val withoutQuery = raw.substringBefore('?').substringBefore('#').lowercase()
    return STATIC_NOISE_EXTENSIONS.any { ext -> withoutQuery.endsWith(ext) }
}

/** 归一化接口路径用于同名去重：剥离时间戳/随机数等易变参数，保留核心路由参数（如 functionId/action）。 */
internal fun normalizeTrafficPathForDedupe(rawPath: String): String {
    val trimmed = rawPath.trim()
    if (trimmed.isEmpty()) return "/"
    val withoutFragment = trimmed.substringBefore('#')
    val qIdx = withoutFragment.indexOf('?')
    val basePath = (if (qIdx >= 0) withoutFragment.substring(0, qIdx) else withoutFragment)
        .ifBlank { "/" }
    if (qIdx < 0) return basePath
    val query = withoutFragment.substring(qIdx + 1)
    if (query.isBlank()) return basePath
    val kept = query.split('&')
        .mapNotNull { part ->
            val eq = part.indexOf('=')
            val key = (if (eq >= 0) part.substring(0, eq) else part).trim()
            if (key.isEmpty()) return@mapNotNull null
            val lower = key.lowercase()
            if (lower in VOLATILE_QUERY_KEYS) return@mapNotNull null
            if (lower in ROUTE_QUERY_KEYS && eq >= 0) {
                val valPart = part.substring(eq + 1).trim()
                if (valPart.isNotEmpty()) "$key=$valPart" else key
            } else {
                key
            }
        }
        .distinct()
        .sorted()
    return if (kept.isEmpty()) basePath else "$basePath?${kept.joinToString("&")}"
}

/** 对抓包列表执行静态资源过滤、HTTP 方法筛选、关键词即时匹配及同名接口去重计数。 */
internal fun filterAndGroupTrafficFlows(
    flows: List<TrafficFlow>,
    methodFilter: TrafficMethodFilter = TrafficMethodFilter.ALL,
    keyword: String = "",
    hideStaticNoise: Boolean = true,
    dedupeSimilar: Boolean = true
): List<TrafficDisplayGroup> {
    if (flows.isEmpty()) return emptyList()
    val kw = keyword.trim().lowercase()

    val filtered = flows.filter { f ->
        if (hideStaticNoise && isStaticNoiseTrafficFlow(f)) return@filter false
        when (methodFilter) {
            TrafficMethodFilter.ALL -> Unit
            TrafficMethodFilter.POST -> if (!f.method.equals("POST", ignoreCase = true)) return@filter false
            TrafficMethodFilter.GET -> if (!f.method.equals("GET", ignoreCase = true)) return@filter false
        }
        if (kw.isNotEmpty()) {
            val hit = f.path.lowercase().contains(kw) ||
                f.domain.lowercase().contains(kw) ||
                f.url.lowercase().contains(kw) ||
                f.method.lowercase().contains(kw) ||
                (f.status > 0 && f.status.toString().contains(kw))
            if (!hit) return@filter false
        }
        true
    }

    if (!dedupeSimilar) {
        return filtered.map { f ->
            TrafficDisplayGroup(
                representative = f,
                count = 1,
                normalizedPath = f.path.ifBlank { f.url }
            )
        }
    }

    val grouped = LinkedHashMap<String, MutableList<TrafficFlow>>()
    for (f in filtered) {
        val normPath = normalizeTrafficPathForDedupe(f.path.ifBlank { f.url })
        val key = "${f.method.uppercase()}|${f.domain.lowercase()}|$normPath"
        grouped.getOrPut(key) { mutableListOf() }.add(f)
    }
    return grouped.values.map { list ->
        val rep = list.firstOrNull { it.flowId.isNotBlank() } ?: list.first()
        val normPath = normalizeTrafficPathForDedupe(rep.path.ifBlank { rep.url })
        TrafficDisplayGroup(
            representative = rep,
            count = list.size,
            normalizedPath = normPath
        )
    }
}

/** 从 URL 里补出 host / path（抓包记录缺字段时才用）。 */
private val TRAFFIC_HOST_RE = Regex("^https?://([^/:]+)")
private val TRAFFIC_PATH_RE = Regex("^https?://[^/]+(/.*)$")
