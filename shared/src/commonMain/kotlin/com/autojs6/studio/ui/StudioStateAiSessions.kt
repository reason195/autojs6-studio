package com.autojs6.studio.ui

import com.autojs6.studio.ai.AiSessionEntry
import com.autojs6.studio.ai.AiSessionLog
import com.autojs6.studio.ai.LlmProviderId

// ---- P4：可选 AI 会话与来源追踪（本机文件，可清除） ----

internal fun StudioState.loadAiSessionLog() {
    aiSessionEntries = AiSessionLog.decodeAny(platform.readTextFile(StudioState.AI_SESSIONS_PATH))
}

internal fun StudioState.persistAiSessionLog() {
    platform.writeTextFile(StudioState.AI_SESSIONS_PATH, AiSessionLog.encode(aiSessionEntries))
}

fun StudioState.setAiSessionLogEnabled(enabled: Boolean) {
    aiSessionLogEnabled = enabled
    persistAiConfig()
    toast(if (enabled) "已开启 AI 会话记录（仅本机，已脱敏）" else "已关闭 AI 会话记录（不再新增记录）")
}

fun StudioState.clearAiSessionLog() {
    aiSessionEntries = emptyList()
    aiInlineSessionEntryId = null
    aiDiagSessionEntryId = null
    aiTestSessionEntryId = null
    aiWorkflowSessionEntryId = null
    persistAiSessionLog()
    toast("已清除本机 AI 会话记录")
}

/**
 * 记录一条脱敏后的会话/来源条目；关闭记录时不写入。
 * 返回记录 ID（未记录时为 null），供后续应用补丁时补充 patchId 与验证结果。
 */
internal fun StudioState.recordAiSession(
    kind: String,
    title: String,
    provider: LlmProviderId = llmProvider,
    model: String = "",
    requestSummary: String = "",
    references: List<String> = emptyList(),
    status: String = "recorded",
    verification: String = "",
    storage: String = "localFile"
): String? {
    if (!aiSessionLogEnabled) return null
    val entry = AiSessionLog.newEntry(
        kind = kind,
        title = title,
        provider = provider.label,
        model = model,
        requestSummary = requestSummary,
        references = references,
        projectName = repo.current.name,
        status = status,
        verification = verification,
        storage = storage,
        dataBoundary = AiSessionLog.providerLocationLabel(provider, llmConfig)
    )
    aiSessionEntries = (aiSessionEntries + entry).takeLast(AiSessionLog.MAX_ENTRIES)
    persistAiSessionLog()
    return entry.id
}

/** 应用补丁后，把补丁 ID 与验证结果回写到对应记录（不会新增含原文的条目）。 */
internal fun StudioState.attachAiSessionPatch(
    entryId: String?,
    patchId: String,
    verification: String
) {
    if (entryId == null || !aiSessionLogEnabled) return
    aiSessionEntries = AiSessionLog.attachPatchResult(aiSessionEntries, entryId, patchId, verification)
    persistAiSessionLog()
}

/** 界面展示用：最近 N 条（倒序）。 */
fun StudioState.recentAiSessions(limit: Int = 30): List<AiSessionEntry> =
    aiSessionEntries.takeLast(limit).reversed()


/**
 * 工程被其他入口替换/改写时清掉本轮新增的 AI 预览、待确认请求、诊断方案与测试草案，
 * 防止旧工程的补丁/草案被误用到新工程上。
 */
internal fun StudioState.clearAiProjectDrafts() {
    cancelAiInlineWork()
    aiDiagJob?.cancel()
    aiDiagJob = null
    aiDiagBusy = false
    aiDiagToken++
    aiDiagIssue = null
    aiDiagTarget = null
    aiDiagReview = null
    aiDiagStatus = ""
    aiDiagAppliedCandidateId = ""
    aiDiagAppliedProject = null
    pendingAiDiagIssue = null
    pendingAiDiagTarget = null
    pendingAiDiagConfig = null
    pendingAiDiagProvider = null
    pendingAiDiagBaseProject = null
    pendingAiDiagLogs = emptyList()
    pendingAiDiagBundle = null
    pendingAiDiagOutbound = ""
    pendingAiDiagCloudPreview = null
    aiDiagSessionEntryId = null
    cancelAiTestWork()
    pendingAiWorkflowRequest = null
    pendingAiWorkflowConfig = null
    pendingAiWorkflowProvider = null
    pendingAiWorkflowPreview = null
    aiWorkflowJob?.cancel()
    aiWorkflowJob = null
    aiWorkflowBusy = false
    aiWorkflowStatus = ""
    aiWorkflowPlan = null
    aiWorkflowSessionEntryId = null
    aiLastFixErrorLog = ""
}

// 从 StudioStateWorkbench 拆出的 AI 配置更新入口（保持 Workbench 在行数棘轮内）。
fun StudioState.updateProxyPinDomainFilter(filter: String) {
    proxyPinDomainFilter = filter
    persistAiConfig()
}

fun StudioState.updateLlmProvider(pid: com.autojs6.studio.ai.LlmProviderId) {
    llmProvider = pid
    persistAiConfig()
}

fun StudioState.updateLlmConfig(cfg: com.autojs6.studio.ai.LlmConfig) {
    val secretChanged = cfg.geminiApiKey != llmConfig.geminiApiKey || cfg.openAiApiKey != llmConfig.openAiApiKey
    llmConfig = cfg
    persistAiConfig()
    if (secretChanged) persistAiTokens()
}
