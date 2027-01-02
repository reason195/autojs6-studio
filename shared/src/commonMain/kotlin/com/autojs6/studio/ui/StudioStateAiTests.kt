package com.autojs6.studio.ui

import com.autojs6.studio.ai.completeJsonValidated
import com.autojs6.studio.ai.AiTestDraftPreview
import com.autojs6.studio.ai.AiTestEngineer
import com.autojs6.studio.ai.LlmConfig
import com.autojs6.studio.ai.LlmProviderId
import com.autojs6.studio.ai.TestPromptBundle
import com.autojs6.studio.ai.TestSuiteRunResult
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.Scope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---- P3：AI 测试工程师（生成草案 → 结构校验 → 本地执行断言 → 覆盖映射） ----

private fun StudioState.clearPendingTestCloud() {
    pendingAiTestRequirement = null
    pendingAiTestConfig = null
    pendingAiTestProvider = null
    pendingAiTestBaseProject = null
    pendingAiTestBundle = null
    pendingAiTestOutbound = ""
    pendingAiTestCloudPreview = null
}

fun StudioState.requestAiTestDraft() {
    if (anyAiBusy()) return
    val requirement = aiTestRequirement.trim().ifBlank {
        "为当前积木流程生成覆盖关键步骤、分支与异常路径的本地断言测试"
    }
    aiTestRequirement = requirement
    if (aiDisableNetworkForTest) {
        aiTestStatus = "⚠ 生成测试草案失败：网络未配置（测试模式）"
        return
    }
    val baseProject = repo.current
    val bundle = AiTestEngineer.buildPrompt(baseProject, requirement)
    val outbound = AiTestEngineer.describeOutbound(requirement, bundle, llmProvider, llmConfig)
    if (mayUseCloudProvider()) {
        pendingAiTestRequirement = requirement
        pendingAiTestConfig = llmConfig
        pendingAiTestProvider = llmProvider
        pendingAiTestBaseProject = baseProject
        pendingAiTestBundle = bundle
        pendingAiTestOutbound = outbound
        pendingAiTestCloudPreview = buildString {
            appendLine(outbound)
            appendLine()
            appendLine("脱敏载荷预览（共 ${bundle.charCount} 字符）：")
            append(bundle.prompt.take(1200))
            if (bundle.prompt.length > 1200) append("\n…")
        }
        aiTestStatus = "即将把脱敏需求与积木摘要发送至云端模型，请核对预览后点「确认生成」"
        return
    }
    clearPendingTestCloud()
    executeAiTestDraft(requirement, llmProvider, llmConfig, baseProject, bundle, outbound)
}

fun StudioState.confirmAiTestCloudSend() {
    val requirement = pendingAiTestRequirement ?: return
    val bundle = pendingAiTestBundle ?: return
    if (anyAiBusy()) return
    val config = pendingAiTestConfig ?: return
    val provider = pendingAiTestProvider ?: return
    val baseProject = pendingAiTestBaseProject ?: return
    val changed = when {
        baseProject != repo.current -> "项目"
        requirement != aiTestRequirement.trim() -> "测试需求"
        config != llmConfig || provider != llmProvider -> "模型配置"
        else -> null
    }
    if (changed != null) {
        clearPendingTestCloud()
        aiTestStatus = "${changed}已变化，请重新生成预览后再确认。"
        toast(aiTestStatus)
        return
    }
    val outbound = pendingAiTestOutbound
    clearPendingTestCloud()
    executeAiTestDraft(requirement, provider, config, baseProject, bundle, outbound)
}

fun StudioState.cancelAiTestCloudSend() {
    clearPendingTestCloud()
    aiTestStatus = "已取消发送云端，工程未改动"
}

private fun StudioState.executeAiTestDraft(
    requirement: String,
    provider: LlmProviderId,
    config: LlmConfig,
    baseProject: Project,
    bundle: TestPromptBundle,
    outbound: String
) {
    aiTestJob?.cancel()
    aiTestBusy = true
    val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
        try {
            aiTestStatus = "正在由 ${provider.label} 起草本地可执行测试 DSL…"
            // 网络与结构校验/覆盖计算放到后台，避免大工程阻塞 UI
            val (reply, preview) = withContext(Dispatchers.Default) {
                llmClient.completeJsonValidated(
                    systemPrompt = AiTestEngineer.SYSTEM_PROMPT,
                    userPrompt = bundle.prompt,
                    provider = provider,
                    config = config,
                    timeoutMs = 120_000L,
                    purpose = "生成本地测试 DSL 草案",
                    onProgress = { p ->
                        val phase = if (p.thinking) "思考中 · " else ""
                        val msg = "正在接收 ${p.provider.label} (${p.model}) 测试草案（${phase}已收 ${p.receivedChars} 字）…"
                        scope.launch { if (aiTestBusy) aiTestStatus = msg }
                    }
                ) { r ->
                    val p = AiTestEngineer.parseSuiteText(
                        rawText = r.text,
                        project = baseProject,
                        provider = r.provider,
                        model = r.model,
                        routingNote = r.routingNote,
                        outboundSummary = outbound
                    )
                    r to p
                }
            }
            aiTestDraft = preview
            aiTestRunResult = null
            aiTestExecutedProject = null
            val stale = repo.current != baseProject
            aiTestStatus = when {
                !preview.structurallyValid ->
                    "⚠ 草案结构校验未通过：${preview.validationErrors.first()}。未通过的草案不能运行或写入工程。"
                stale ->
                    "✓ ${reply.routingNote} · 测试草案已通过结构校验（${preview.suite.cases.size} 个用例），但工程在生成期间已变化，运行/写入前会按当前工程重新校验"
                else ->
                    "✓ ${reply.routingNote} · 测试草案已通过结构校验（${preview.suite.cases.size} 个用例），尚未执行；点「运行本地测试」查看真实结果"
            }
            aiTestSessionEntryId = recordAiSession(
                kind = "test_draft",
                title = "AI 测试草案 · ${preview.suite.name.take(30)}",
                provider = reply.provider,
                model = reply.model,
                requestSummary = requirement.take(120),
                references = preview.suite.cases.take(8).map { "case:${it.id}" },
                status = if (preview.structurallyValid) "previewed" else "rejected",
                verification = if (preview.structurallyValid) "结构校验通过（${preview.suite.cases.size} 个用例），尚未执行"
                else "结构校验失败：${preview.validationErrors.firstOrNull().orEmpty()}"
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (aiTestJob === coroutineContext[Job]) {
                aiTestStatus = "⚠ 生成测试草案失败：${safeErrorMessage(e)}。请检查模型配置/网络后重试。"
                toast("生成测试草案失败")
            }
        } finally {
            if (aiTestJob === coroutineContext[Job]) {
                aiTestJob = null
                aiTestBusy = false
            }
        }
    }
    aiTestJob = job
    job.start()
}

private data class TestRunComputation(
    val errors: List<String>,
    val warnings: List<String>,
    val result: TestSuiteRunResult?
)

private fun computeTestRun(draft: AiTestDraftPreview, project: Project): TestRunComputation {
    val (errors, warnings) = AiTestEngineer.validateSuite(draft.suite, project)
    if (errors.isNotEmpty()) return TestRunComputation(errors, warnings, null)
    return TestRunComputation(errors, warnings, AiTestEngineer.runSuite(draft.suite, project))
}

private fun StudioState.applyTestRunComputation(
    draft: AiTestDraftPreview,
    snapshot: Project,
    computed: TestRunComputation
) {
    if (computed.result == null) {
        aiTestDraft = draft.copy(
            validationErrors = computed.errors,
            validationWarnings = computed.warnings,
            coverage = AiTestEngineer.coverage(draft.suite, snapshot)
        )
        aiTestRunResult = null
        aiTestExecutedProject = null
        aiTestStatus = "⚠ 草案结构校验未通过（工程已变化）：${computed.errors.first()}"
        toast("测试草案未通过结构校验")
        return
    }
    if (computed.errors != draft.validationErrors || computed.warnings != draft.validationWarnings) {
        aiTestDraft = draft.copy(
            validationErrors = computed.errors,
            validationWarnings = computed.warnings,
            coverage = computed.result.coverage
        )
    }
    val result = computed.result
    aiTestRunResult = result
    aiTestExecutedProject = snapshot
    aiTestStatus = "本地执行结果：${result.headline} · ${result.coverage.headline}"
    recordAiSession(
        kind = "test_run",
        title = "本地测试执行 · ${draft.suite.name.take(30)}",
        provider = draft.providerUsed,
        model = draft.modelUsed,
        requestSummary = "本地执行 ${result.total} 个用例",
        references = result.results.take(8).map { "case:${it.caseId}" },
        status = if (result.total > 0 && result.failed == 0) "passed" else "failed",
        verification = "${result.passed}/${result.total} 通过；${result.coverage.headline}"
    )
}

/** 同步本地执行（供测试/小工程使用）：通过/失败只看断言求值结果，模型自述不参与判定。 */
fun StudioState.runAiTestSuite() {
    val draft = aiTestDraft
    if (draft == null) {
        toast("请先生成或载入测试草案")
        return
    }
    val snapshot = repo.current
    applyTestRunComputation(draft, snapshot, computeTestRun(draft, snapshot))
}

/** 界面按钮入口：把校验与执行放到后台线程，避免大工程卡 UI。 */
fun StudioState.runAiTestSuiteAsync() {
    if (anyAiBusy()) return
    val draft = aiTestDraft
    if (draft == null) {
        toast("请先生成或载入测试草案")
        return
    }
    val snapshot = repo.current
    aiTestJob?.cancel()
    aiTestBusy = true
    aiTestStatus = "正在本地执行测试断言…"
    val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
        try {
            val computed = withContext(Dispatchers.Default) { computeTestRun(draft, snapshot) }
            if (aiTestJob !== coroutineContext[Job]) return@launch
            applyTestRunComputation(draft, snapshot, computed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (aiTestJob === coroutineContext[Job]) {
                aiTestStatus = "⚠ 本地测试执行失败：${safeErrorMessage(e)}"
                toast("本地测试执行失败")
            }
        } finally {
            if (aiTestJob === coroutineContext[Job]) {
                aiTestJob = null
                aiTestBusy = false
            }
        }
    }
    aiTestJob = job
    job.start()
}

/** 将通过结构校验的草案写入工程（可撤销）。写入不会自动把测试标记为通过。 */
fun StudioState.saveAiTestSuiteToProject() {
    if (anyAiBusy()) { toast("其他 AI 任务正在运行，请稍候再写入"); return }
    val draft = aiTestDraft ?: return
    // 写入前按当前工程重新校验：草案生成后积木可能被删除/改类型，旧校验结果不能作为写入门禁。
    val (errors, warnings) = AiTestEngineer.validateSuite(draft.suite, repo.current)
    if (errors.isNotEmpty()) {
        aiTestDraft = draft.copy(
            validationErrors = errors,
            validationWarnings = warnings,
            coverage = AiTestEngineer.coverage(draft.suite, repo.current)
        )
        aiTestStatus = "⚠ 草案结构校验未通过（工程已变化），不能写入工程：${errors.first()}"
        toast("测试草案未通过结构校验")
        return
    }
    val prevScope = repo.currentScope
    val prevSelected = repo.selectedId
    repo.snapshot("AI 测试草案写入工程")
    repo.setProjectDirect(repo.current.copy(testSuite = draft.suite))
    if (prevScope is Scope.Module && repo.current.modules.any { it.id == prevScope.id }) repo.setScope(prevScope)
    if (prevSelected != null) repo.select(prevSelected)
    commit()
    val updated = repo.current
    val (postErrors, postWarnings) = AiTestEngineer.validateSuite(draft.suite, updated)
    aiTestDraft = draft.copy(
        validationErrors = postErrors,
        validationWarnings = postWarnings,
        coverage = AiTestEngineer.coverage(draft.suite, updated)
    )
    // 工程变了：旧的执行结果不再代表当前工程
    aiTestRunResult = null
    aiTestExecutedProject = null
    aiTestStatus = "✓ 已写入工程测试 DSL（可撤销）；点「运行本地测试」执行本地断言"
    toast("测试 DSL 已写入工程")
}

/** 把工程里已保存的测试套件载入为当前草案（便于重新执行）。 */
fun StudioState.loadSavedAiTestSuite() {
    val saved = repo.current.testSuite
    if (saved == null || saved.cases.isEmpty()) {
        toast("当前工程还没有已保存的测试套件")
        return
    }
    val (errors, warnings) = AiTestEngineer.validateSuite(saved, repo.current)
    aiTestDraft = AiTestDraftPreview(
        suite = saved,
        validationErrors = errors,
        validationWarnings = warnings,
        coverage = AiTestEngineer.coverage(saved, repo.current),
        providerUsed = LlmProviderId.AUTO,
        modelUsed = "",
        routingNote = "已载入工程保存的测试 DSL",
        outboundSummary = ""
    )
    aiTestRunResult = null
    aiTestExecutedProject = null
    aiTestStatus = "已载入工程保存的测试 DSL（${saved.cases.size} 个用例）；点「运行本地测试」查看真实结果"
}

fun StudioState.clearAiTestDraft() {
    clearPendingTestCloud()
    aiTestDraft = null
    aiTestRunResult = null
    aiTestExecutedProject = null
    aiTestStatus = ""
    aiTestSessionEntryId = null
}

fun StudioState.aiTestResultStale(): Boolean =
    aiTestRunResult != null && aiTestExecutedProject != repo.current

internal fun StudioState.cancelAiTestWork() {
    clearPendingTestCloud()
    aiTestJob?.cancel()
    aiTestJob = null
    aiTestBusy = false
    aiTestDraft = null
    aiTestRunResult = null
    aiTestExecutedProject = null
    aiTestStatus = ""
    aiTestSessionEntryId = null
}
