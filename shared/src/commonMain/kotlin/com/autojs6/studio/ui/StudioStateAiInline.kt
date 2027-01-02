package com.autojs6.studio.ui

import com.autojs6.studio.ai.completeJsonValidated
import com.autojs6.studio.ai.AiInlineCopilot
import com.autojs6.studio.ai.AiSessionLog
import com.autojs6.studio.ai.BlockPatch
import com.autojs6.studio.ai.InlineCopilotAction
import com.autojs6.studio.ai.InlineCopilotRequest
import com.autojs6.studio.ai.LlmConfig
import com.autojs6.studio.ai.LlmJsonReply
import com.autojs6.studio.ai.InlinePatchPreview
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.Scope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---- P1：编辑器内联副驾（选中积木 → 解释/改写/补护栏/注释 → 受限补丁预览 → 确认应用） ----

fun StudioState.requestAiInlineCopilot(action: InlineCopilotAction = aiInlineAction) {
    if (anyAiBusy()) return
    val baseProject = repo.current
    val blockId = repo.selectedId
    if (blockId.isNullOrBlank()) {
        toast("请先在画布选中一个积木")
        return
    }
    val block = BlockPatch.locateBlock(baseProject, blockId)
    if (block == null) {
        toast("所选积木已不存在，请重新选择")
        return
    }
    if (aiDisableNetworkForTest) {
        aiInlineStatus = "⚠ 内联副驾生成失败：网络未配置（测试模式）"
        return
    }
    val req = AiInlineCopilot.buildRequest(
        action = action,
        block = block,
        project = baseProject,
        diagnostics = issues,
        provider = llmProvider
    )
    val bundle = AiInlineCopilot.buildPrompt(req)
    val outbound = AiInlineCopilot.describeOutbound(req, llmProvider, llmConfig, bundle)
    aiInlineAction = action
    aiInlineTargetBlockId = blockId
    aiInlinePreview = null
    aiInlineSessionEntryId = null
    aiInlineOutboundSummary = outbound
    if (mayUseCloudProvider()) {
        pendingAiInlineRequest = req
        pendingAiInlineConfig = llmConfig
        pendingAiInlineBaseProject = baseProject
        pendingAiInlineCloudPreview = buildString {
            appendLine(outbound)
            appendLine()
            appendLine("脱敏载荷预览（共 ${bundle.charCount} 字符）：")
            append(bundle.prompt.take(1200))
            if (bundle.prompt.length > 1200) append("\n…")
        }
        aiInlineStatus = "即将把脱敏上下文发送至云端模型，请核对预览后点「确认发送并生成」"
        return
    }
    pendingAiInlineRequest = null
    pendingAiInlineConfig = null
    pendingAiInlineBaseProject = null
    pendingAiInlineCloudPreview = null
    executeAiInlineCopilot(req, llmConfig, baseProject)
}

fun StudioState.confirmAiInlineCloudSend() {
    val req = pendingAiInlineRequest ?: return
    if (anyAiBusy() || repo.selectedId != req.blockId) return
    if (repo.current != pendingAiInlineBaseProject) {
        cancelAiInlineCloudSend()
        aiInlineStatus = "工程已变化，请重新生成"
        toast(aiInlineStatus)
        return
    }
    val config = pendingAiInlineConfig ?: return
    val baseProject = pendingAiInlineBaseProject ?: return
    if (config != llmConfig || req.provider != llmProvider) {
        cancelAiInlineCloudSend()
        aiInlineStatus = "模型配置已变化，请重新生成预览后再确认。"
        toast(aiInlineStatus)
        return
    }
    pendingAiInlineRequest = null
    pendingAiInlineConfig = null
    pendingAiInlineBaseProject = null
    pendingAiInlineCloudPreview = null
    executeAiInlineCopilot(req, config, baseProject)
}

fun StudioState.cancelAiInlineCloudSend() {
    pendingAiInlineRequest = null
    pendingAiInlineConfig = null
    pendingAiInlineBaseProject = null
    pendingAiInlineCloudPreview = null
    aiInlineStatus = "已取消发送云端，工程未改动"
}

private fun StudioState.executeAiInlineCopilot(
    req: InlineCopilotRequest,
    config: LlmConfig,
    baseProject: Project
) {
    aiInlineJob?.cancel()
    aiInlineBusy = true
    val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
        try {
            val bundle = AiInlineCopilot.buildPrompt(req)
            val outbound = AiInlineCopilot.describeOutbound(req, req.provider, config, bundle)
            aiInlineStatus = "正在由 ${req.provider.label} 生成「${req.action.label}」受限补丁…"
            // 网络调用与解析/护栏校验都放到后台，避免大工程在 UI 线程跑 CodeGen/ScriptLint。
            val (reply, preview) = withContext(Dispatchers.Default) {
                llmClient.completeJsonValidated(
                    systemPrompt = AiInlineCopilot.SYSTEM_PROMPT,
                    userPrompt = bundle.prompt,
                    provider = req.provider,
                    config = config,
                    timeoutMs = req.timeoutMs,
                    purpose = "生成积木内联补丁",
                    onProgress = { p ->
                        val phase = if (p.thinking) "思考中 · " else ""
                        val msg = "正在接收 ${p.provider.label} (${p.model}) 副驾补丁（${phase}已收 ${p.receivedChars} 字）…"
                        scope.launch { if (aiInlineBusy) aiInlineStatus = msg }
                    }
                ) { r: LlmJsonReply ->
                    val p: InlinePatchPreview = AiInlineCopilot.parseDraft(
                        rawText = r.text,
                        action = req.action,
                        baseProject = baseProject,
                        selectedBlockId = req.blockId,
                        provider = r.provider,
                        model = r.model,
                        routingNote = r.routingNote,
                        outboundSummary = outbound
                    )
                    r to p
                }
            }
            aiInlinePreview = preview
            val stale = repo.current != baseProject
            aiInlineStatus = when {
                !preview.accepted -> "⚠ 本地护栏拦截：${preview.errors.joinToString("；")}"
                stale -> "✓ ${reply.routingNote} · 已通过本地护栏校验，但工程在生成期间已变化，请重新生成后再应用"
                preview.canApply -> "✓ ${reply.routingNote} · 已通过本地护栏校验，请审阅 before/after 后确认应用"
                else -> "✓ ${reply.routingNote} · 已生成说明（不改工程）"
            }
            val blockLabel = Catalog.byType(req.blockType)?.let { Catalog.cleanName(it) } ?: req.blockLabel
            aiInlineSessionEntryId = recordAiSession(
                kind = "inline_${req.action.id}",
                title = "内联副驾 · ${req.action.label}",
                provider = reply.provider,
                model = reply.model,
                requestSummary = "${req.action.label} · $blockLabel(${req.blockId})",
                references = listOf("block:${req.blockId}"),
                status = if (preview.accepted) "previewed" else "rejected",
                verification = if (preview.accepted) "本地护栏校验通过，未应用" else "本地护栏拦截：${preview.errors.firstOrNull().orEmpty()}"
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (aiInlineJob === coroutineContext[Job]) {
                aiInlinePreview = null
                aiInlineStatus = "⚠ 内联副驾生成失败：${safeErrorMessage(e)}。请检查「模型配置」中的地址/Key/网络后重试。"
                toast("内联副驾生成失败")
            }
        } finally {
            if (aiInlineJob === coroutineContext[Job]) {
                aiInlineJob = null
                aiInlineBusy = false
            }
        }
    }
    aiInlineJob = job
    job.start()
}

/** 用户确认后应用受限补丁：先保留快照，可随时撤销；生成期间工程被改过则拒绝应用。 */
fun StudioState.applyAiInlinePreview() {
    if (anyAiBusy()) { toast("其他 AI 任务正在运行，请稍候再应用"); return }
    val preview = aiInlinePreview ?: return
    if (aiInlineTargetBlockId.isNotEmpty() && repo.selectedId != aiInlineTargetBlockId) {
        toast("请重新选中原积木再应用补丁")
        return
    }
    if (!preview.canApply) {
        toast(if (preview.errors.isNotEmpty()) "补丁未通过校验：${preview.errors.first()}" else "当前没有可应用的积木补丁")
        return
    }
    if (repo.current != preview.before) {
        aiInlineStatus = "⚠ 工程在生成期间已变化，请重新生成内联补丁，避免覆盖你的新改动"
        toast("工程已变化，请重新生成")
        return
    }
    val after = preview.after ?: return
    val targetId = preview.changedBlockIds.firstOrNull { BlockPatch.locateBlock(after, it) != null } ?: repo.selectedId
    val prevScope = repo.currentScope
    repo.snapshot("AI 内联${preview.action.label}")
    repo.setProjectDirect(after)
    // setProjectDirect 会重置作用域到主程序：若原来在模块里编辑，恢复该模块作用域
    if (prevScope is Scope.Module && after.modules.any { it.id == prevScope.id }) {
        repo.setScope(prevScope)
    }
    if (targetId != null) repo.select(targetId)
    commit()
    val patchId = AiSessionLog.newPatchId(preview.ops)
    attachAiSessionPatch(
        aiInlineSessionEntryId,
        patchId,
        "本地护栏校验通过并已应用（可撤销）；改动 ${preview.changedBlockIds.size} 个积木"
    )
    aiInlineSessionEntryId = null
    aiInlinePreview = null
    aiInlineTargetBlockId = ""
    aiInlineStatus = "✓ 已应用内联${preview.action.label}（补丁 $patchId），可随时点撤销回退"
    toast("已应用内联补丁，可撤销")
}

fun StudioState.dismissAiInlinePreview() {
    aiInlinePreview = null
    pendingAiInlineRequest = null
    pendingAiInlineConfig = null
    pendingAiInlineBaseProject = null
    pendingAiInlineCloudPreview = null
    aiInlineStatus = ""
    aiInlineOutboundSummary = ""
    aiInlineSessionEntryId = null
    aiInlineTargetBlockId = ""
}

internal fun StudioState.cancelAiInlineWork() {
    pendingAiInlineRequest = null
    pendingAiInlineConfig = null
    pendingAiInlineBaseProject = null
    pendingAiInlineCloudPreview = null
    aiInlineJob?.cancel()
    aiInlineJob = null
    aiInlineBusy = false
    aiInlinePreview = null
    aiInlineTargetBlockId = ""
    aiInlineStatus = ""
    aiInlineOutboundSummary = ""
    aiInlineSessionEntryId = null
}
