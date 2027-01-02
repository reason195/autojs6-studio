package com.autojs6.studio.ui

import com.autojs6.studio.ai.completeJsonValidated
import com.autojs6.studio.ai.AiDiagnosisCandidate
import com.autojs6.studio.ai.AiDiagnosisReview
import com.autojs6.studio.ai.AiDiagnosisReviewer
import com.autojs6.studio.ai.AiSessionLog
import com.autojs6.studio.ai.BlockPatch
import com.autojs6.studio.ai.DiagnosisPromptBundle
import com.autojs6.studio.ai.DiagnosisTarget
import com.autojs6.studio.ai.LlmConfig
import com.autojs6.studio.ai.LlmProviderId
import com.autojs6.studio.diagnose.Issue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.Scope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---- P2：诊断 → 多候选修复方案 → 本地校验 → 用户触发真机验证 ----

private fun StudioState.clearPendingDiagCloud() {
    pendingAiDiagIssue = null
    pendingAiDiagTarget = null
    pendingAiDiagConfig = null
    pendingAiDiagProvider = null
    pendingAiDiagBaseProject = null
    pendingAiDiagLogs = emptyList()
    pendingAiDiagBundle = null
    pendingAiDiagOutbound = ""
    pendingAiDiagCloudPreview = null
}

fun StudioState.openAiDiagnosisReview(issue: Issue, autoRequest: Boolean = false) {
    // 切换问题时取消旧任务并递增代次，防止旧请求回包覆盖新问题。
    aiDiagJob?.cancel()
    aiDiagJob = null
    aiDiagBusy = false
    aiDiagToken++
    clearPendingDiagCloud()
    val baseProject = repo.current
    val logs = deviceLog.map { it.msg }
    val target = AiDiagnosisReviewer.mapIssueToBlocks(baseProject, issue, logs)
    aiDiagIssue = issue
    aiDiagTarget = target
    aiDiagAppliedCandidateId = ""
    aiDiagAppliedProject = null
    aiDiagSessionEntryId = null
    aiPaneSubTab = "ai"
    showPane(Pane.AI)
    mobileSheet = MobileSheet.PANE
    if (target == null) {
        aiDiagReview = null
        aiDiagStatus = "⚠ 未能把这条诊断映射到任何积木：请确认工程中仍有相关步骤，或在画布中手动定位后重试。"
        return
    }
    val local = AiDiagnosisReviewer.localQuickFixCandidate(baseProject, issue)
    aiDiagReview = local?.let {
        AiDiagnosisReview(
            issueTitle = issue.title,
            issueRuleId = issue.ruleId,
            issueBlockId = issue.blockId,
            relatedBlockIds = (it.relatedBlockIds + target.block.id).distinct(),
            relatedBlockSource = target.source,
            explanation = "已根据内置诊断规则生成本地候选方案（不调用模型）；可点「AI 生成多方案」补充模型方案。",
            candidates = listOf(it),
            providerUsed = LlmProviderId.AUTO,
            modelUsed = "",
            routingNote = "本地诊断规则",
            outboundSummary = ""
        )
    }
    aiDiagStatus = "已映射到积木 ${target.block.type}（${target.block.id}，${target.scope} 第 ${target.stepIndex} 块）" +
        "· 定位来源：${target.source}" +
        (if (target.logExcerpt.isNotBlank()) " · 已关联相关真机日志" else "") +
        (if (local != null) " · 已生成 ${if (local.accepted) "1 个本地候选方案" else "本地候选（未通过校验）"}" else "") +
        "。点「AI 生成多方案」可获取模型方案。"
    if (autoRequest) requestAiDiagnosisPlans()
}

fun StudioState.requestAiDiagnosisPlans() {
    if (anyAiBusy()) return
    val issue = aiDiagIssue
    if (issue == null) {
        toast("请先在「诊断」页选择一条问题")
        return
    }
    if (aiDisableNetworkForTest) {
        aiDiagStatus = "⚠ 生成诊断方案失败：网络未配置（测试模式）"
        return
    }
    val baseProject = repo.current
    val logs = deviceLog.map { it.msg }
    val target = AiDiagnosisReviewer.mapIssueToBlocks(baseProject, issue, logs)
    if (target == null) {
        aiDiagStatus = "⚠ 未能把这条诊断映射到任何积木，无法生成方案"
        return
    }
    aiDiagTarget = target
    val bundle = AiDiagnosisReviewer.buildPrompt(issue, baseProject, target, logs)
    val outbound = AiDiagnosisReviewer.describeOutbound(issue, bundle, llmProvider, llmConfig)
    if (mayUseCloudProvider()) {
        pendingAiDiagIssue = issue
        pendingAiDiagTarget = target
        pendingAiDiagConfig = llmConfig
        pendingAiDiagProvider = llmProvider
        pendingAiDiagBaseProject = baseProject
        pendingAiDiagLogs = logs
        pendingAiDiagBundle = bundle
        pendingAiDiagOutbound = outbound
        pendingAiDiagCloudPreview = buildString {
            appendLine(outbound)
            appendLine()
            appendLine("脱敏载荷预览（共 ${bundle.charCount} 字符）：")
            append(bundle.prompt.take(1200))
            if (bundle.prompt.length > 1200) append("\n…")
        }
        aiDiagStatus = "即将把脱敏诊断上下文发送至云端模型，请核对预览后点「确认生成」"
        return
    }
    clearPendingDiagCloud()
    executeAiDiagnosisPlans(issue, target, llmProvider, llmConfig, baseProject, logs, bundle, outbound)
}

fun StudioState.confirmAiDiagnosisCloudSend() {
    val issue = pendingAiDiagIssue ?: return
    val target = pendingAiDiagTarget ?: return
    val bundle = pendingAiDiagBundle ?: return
    if (anyAiBusy()) return
    val config = pendingAiDiagConfig ?: return
    val provider = pendingAiDiagProvider ?: return
    val baseProject = pendingAiDiagBaseProject ?: return
    val changed = when {
        baseProject != repo.current -> "项目"
        issue != aiDiagIssue -> "诊断项"
        config != llmConfig || provider != llmProvider -> "模型配置"
        else -> null
    }
    if (changed != null) {
        clearPendingDiagCloud()
        aiDiagStatus = "${changed}已变化，请重新生成预览后再确认。"
        toast(aiDiagStatus)
        return
    }
    val logs = pendingAiDiagLogs
    val outbound = pendingAiDiagOutbound
    clearPendingDiagCloud()
    executeAiDiagnosisPlans(issue, target, provider, config, baseProject, logs, bundle, outbound)
}

fun StudioState.cancelAiDiagnosisCloudSend() {
    clearPendingDiagCloud()
    aiDiagStatus = "已取消发送云端，工程未改动"
}

private fun StudioState.executeAiDiagnosisPlans(
    issue: Issue,
    target: DiagnosisTarget,
    provider: LlmProviderId,
    config: LlmConfig,
    baseProject: Project,
    logs: List<String>,
    bundle: DiagnosisPromptBundle,
    outbound: String
) {
    aiDiagJob?.cancel()
    val token = ++aiDiagToken
    aiDiagBusy = true
    val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
        try {
            aiDiagStatus = "正在由 ${provider.label} 生成多个候选修复方案…"
            // 网络 + 多候选护栏/语法/诊断校验全部放到后台线程
            val computed = withContext(Dispatchers.Default) {
                llmClient.completeJsonValidated(
                    systemPrompt = AiDiagnosisReviewer.SYSTEM_PROMPT,
                    userPrompt = bundle.prompt,
                    provider = provider,
                    config = config,
                    timeoutMs = 120_000L,
                    purpose = "生成诊断修复候选方案",
                    onProgress = { p ->
                        val phase = if (p.thinking) "思考中 · " else ""
                        val msg = "正在接收 ${p.provider.label} (${p.model}) 诊断方案（${phase}已收 ${p.receivedChars} 字）…"
                        scope.launch { if (aiDiagBusy) aiDiagStatus = msg }
                    }
                ) { reply ->
                    val review = AiDiagnosisReviewer.buildReview(
                        rawText = reply.text,
                        issue = issue,
                        baseProject = baseProject,
                        target = target,
                        provider = reply.provider,
                        model = reply.model,
                        routingNote = reply.routingNote,
                        outboundSummary = outbound,
                        logs = logs
                    )
                    val local = AiDiagnosisReviewer.localQuickFixCandidate(baseProject, issue)
                    Triple(reply, review, local)
                }
            }
            val (reply, review, local) = computed
            // 回写前校验代次与当前问题，旧任务不得覆盖新审阅
            if (aiDiagToken != token || aiDiagIssue != issue) return@launch
            val merged = if (local != null && review.candidates.none { it.id == local.id }) {
                review.copy(candidates = listOf(local) + review.candidates)
            } else review
            aiDiagReview = merged
            aiDiagAppliedCandidateId = ""
            aiDiagAppliedProject = null
            val okCount = merged.candidates.count { it.accepted }
            aiDiagStatus = "✓ ${reply.routingNote} · 共 ${merged.candidates.size} 个候选方案（本地校验通过 $okCount 个）" +
                (if (repo.current != baseProject) " · 注意：工程在生成期间已变化，应用前需重新生成" else "")
            aiDiagSessionEntryId = recordAiSession(
                kind = "diag_plans",
                title = "诊断修复方案 · ${issue.title.take(36)}",
                provider = reply.provider,
                model = reply.model,
                requestSummary = "规则 ${issue.ruleId.ifBlank { "(无)" }} · ${issue.title} · 目标 ${target.block.type}(${target.block.id})",
                references = listOfNotNull(
                    "issue:${issue.ruleId.ifBlank { issue.title }}",
                    "block:${target.block.id}"
                ),
                status = "previewed",
                verification = "候选 ${merged.candidates.size} 个，本地校验通过 $okCount 个，未应用"
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (aiDiagToken == token) {
                aiDiagStatus = "⚠ 生成诊断方案失败：${safeErrorMessage(e)}。请检查模型配置/网络后重试。"
                toast("生成诊断方案失败")
            }
        } finally {
            if (aiDiagJob === coroutineContext[Job]) {
                aiDiagJob = null
                aiDiagBusy = false
            }
        }
    }
    aiDiagJob = job
    job.start()
}

/** 应用候选方案：保留快照、记录补丁 ID；不自动触发真机运行。 */
fun StudioState.applyAiDiagnosisCandidate(candidate: AiDiagnosisCandidate) {
    if (anyAiBusy()) { toast("其他 AI 任务正在运行，请稍候再应用"); return }
    if (aiDiagReview?.candidates?.none { it.id == candidate.id } != false) {
        toast("该方案不属于当前审阅结果，请重新生成")
        return
    }
    if (!candidate.accepted || candidate.after == null) {
        toast("该方案未通过本地校验：${candidate.errors.firstOrNull() ?: "无可用改动"}")
        return
    }
    if (repo.current != candidate.before) {
        aiDiagStatus = "⚠ 工程在生成方案后已变化，请重新生成方案再应用，避免覆盖你的新改动"
        toast("工程已变化，请重新生成方案")
        return
    }
    val after = candidate.after
    val targetId = candidate.relatedBlockIds.firstOrNull { BlockPatch.locateBlock(after, it) != null }
        ?: aiDiagTarget?.block?.id
    val prevScope = repo.currentScope
    repo.snapshot("诊断修复方案：${candidate.title}")
    repo.setProjectDirect(after)
    if (prevScope is Scope.Module && after.modules.any { it.id == prevScope.id }) {
        repo.setScope(prevScope)
    }
    if (targetId != null && BlockPatch.locateBlock(repo.current, targetId) != null) {
        repo.select(targetId)
    }
    commit()
    aiDiagAppliedCandidateId = candidate.id
    aiDiagAppliedProject = repo.current
    val patchId = AiSessionLog.newPatchId(candidate.ops)
    attachAiSessionPatch(
        aiDiagSessionEntryId,
        patchId,
        "${candidate.validationNote}；已应用，可撤销"
    )
    aiDiagStatus = "✓ 已应用方案「${candidate.title}」（补丁 $patchId）。${candidate.validationNote}。工程已快照可撤销；" +
        "确认无误后点「▶ 去真机验证」由你手动触发真机运行。"
    toast("已应用修复方案，可撤销")
}

/** 用户显式点击后才把已应用方案下发真机；未连真机/工程已变/正在运行时给出降级提示。 */
fun StudioState.verifyAiDiagnosisOnDevice() {
    if (aiDiagAppliedCandidateId.isBlank()) {
        toast("请先应用一个通过本地校验的修复方案")
        return
    }
    if (aiDiagAppliedProject != repo.current) {
        aiDiagAppliedCandidateId = ""
        aiDiagAppliedProject = null
        aiDiagStatus = "⚠ 已应用方案后工程又发生变化（或已撤销），请重新应用/生成方案后再做真机验证"
        toast("工程已变化，请重新应用方案")
        return
    }
    if (running) {
        aiDiagStatus = "⚠ 真机正在运行中：请先等待当前运行结束或到运行页停止，再触发验证"
        toast("真机正在运行中")
        return
    }
    if (bridgeUrl.isBlank() || (autojs6Conn != "ok" && deviceInfo == null)) {
        aiDiagStatus = "⚠ 未确认连接真机 AutoJs6（当前连接状态：${autojs6Conn}）：请先到「真机 → 连接」连上手机，再回来点「▶ 去真机验证」"
        toast("请先连接真机")
        return
    }
    aiDiagStatus = "已由你触发真机运行验证，可在运行页查看日志或随时停止"
    recordAiSession(
        kind = "diag_verify",
        title = "诊断修复 · 真机验证",
        provider = aiDiagReview?.providerUsed ?: llmProvider,
        model = aiDiagReview?.modelUsed.orEmpty(),
        requestSummary = aiDiagIssue?.title?.take(60).orEmpty(),
        references = listOfNotNull(aiDiagIssue?.ruleId?.takeIf { it.isNotBlank() }?.let { "issue:$it" }),
        status = "running",
        verification = "用户手动触发真机运行"
    )
    run()
}
