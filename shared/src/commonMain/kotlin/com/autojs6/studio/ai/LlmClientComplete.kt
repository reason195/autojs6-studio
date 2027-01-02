package com.autojs6.studio.ai

import kotlinx.coroutines.CancellationException

/** 通用 JSON 补全结果：模型原文 + 实际使用的通道/模型与路由说明。 */
data class LlmJsonReply(
    val text: String,
    val provider: LlmProviderId,
    val model: String,
    val routingNote: String
)

/** 当前配置下某个通道会使用的模型名（仅用于界面展示模型目标，不涉及密钥）。 */
fun LlmConfig.modelLabelFor(pid: LlmProviderId): String = when (pid) {
    LlmProviderId.GEMINI -> geminiModel.ifBlank { "gemini-2.5-flash" }
    LlmProviderId.OPENAI_COMPATIBLE -> openAiModel.ifBlank { "gpt-4o-mini" }
    LlmProviderId.OLLAMA -> ollamaModel.ifBlank { "qwen2.5:7b" }
    LlmProviderId.LMSTUDIO -> lmStudioModel.ifBlank { "local-model" }
    LlmProviderId.AUTO -> listOf(
        "Gemini ${geminiModel.ifBlank { "gemini-2.5-flash" }}",
        "OpenAI兼容 ${openAiModel.ifBlank { "gpt-4o-mini" }}",
        "Ollama ${ollamaModel.ifBlank { "qwen2.5:7b" }}",
        "LM Studio ${lmStudioModel.ifBlank { "local-model" }}"
    ).joinToString(" / ")
}

private fun LlmClient.candidatesFor(provider: LlmProviderId): List<LlmProviderId> = when (provider) {
    LlmProviderId.AUTO -> listOf(
        LlmProviderId.GEMINI,
        LlmProviderId.OPENAI_COMPATIBLE,
        LlmProviderId.OLLAMA,
        LlmProviderId.LMSTUDIO
    )
    else -> listOf(provider)
}

private suspend fun LlmClient.callProviderJson(
    pid: LlmProviderId,
    systemPrompt: String,
    userPrompt: String,
    config: LlmConfig,
    timeoutMs: Long,
    onProgress: ((LlmStreamProgress) -> Unit)? = null
): Pair<String, String> = when (pid) {
    LlmProviderId.GEMINI -> callGeminiRawJson(
        systemPrompt = systemPrompt,
        userPrompt = userPrompt,
        config = config,
        timeoutMs = timeoutMs,
        onProgress = onProgress
    )
    LlmProviderId.OPENAI_COMPATIBLE -> callOpenAiRawJson(
        pid = pid,
        rawBaseUrl = config.openAiBaseUrl,
        apiKey = config.openAiApiKey,
        model = config.openAiModel,
        allowLocal = config.allowLocalInference,
        systemPrompt = systemPrompt,
        userPrompt = userPrompt,
        timeoutMs = timeoutMs,
        onProgress = onProgress
    )
    LlmProviderId.OLLAMA -> callOpenAiRawJson(
        pid = pid,
        rawBaseUrl = config.ollamaBaseUrl,
        apiKey = "",
        model = config.ollamaModel,
        allowLocal = config.allowLocalInference,
        systemPrompt = systemPrompt,
        userPrompt = userPrompt,
        timeoutMs = timeoutMs,
        onProgress = onProgress
    )
    LlmProviderId.LMSTUDIO -> callOpenAiRawJson(
        pid = pid,
        rawBaseUrl = config.lmStudioBaseUrl,
        apiKey = "",
        model = config.lmStudioModel,
        allowLocal = config.allowLocalInference,
        systemPrompt = systemPrompt,
        userPrompt = userPrompt,
        timeoutMs = timeoutMs,
        onProgress = onProgress
    )
    LlmProviderId.AUTO -> error("unreachable")
}

/**
 * 通用 JSON 补全入口（内联副驾 / 诊断多方案 / 测试草案共用）：
 * 与 [LlmClient.generateWorkflow] 一致的多通道自动路由、超时与重试、错误汇总；
 * 提示词由调用方负责先脱敏，返回值解析与安全校验由各业务入口完成。
 */
suspend fun LlmClient.completeJson(
    systemPrompt: String,
    userPrompt: String,
    provider: LlmProviderId = LlmProviderId.AUTO,
    config: LlmConfig = LlmConfig(),
    timeoutMs: Long = 90_000L,
    purpose: String = "生成结构化结果",
    onProgress: ((LlmStreamProgress) -> Unit)? = null
): LlmJsonReply {
    val errors = mutableListOf<String>()
    for (pid in candidatesFor(provider)) {
        val attempt = try {
            Result.success(callProviderJson(pid, systemPrompt, userPrompt, config, timeoutMs, onProgress))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        if (attempt.isSuccess) {
            val (text, model) = attempt.getOrThrow()
            return LlmJsonReply(
                text = text,
                provider = pid,
                model = model,
                routingNote = "由 ${pid.label} ($model) $purpose"
            )
        }
        errors += "${pid.id}: ${attempt.exceptionOrNull()?.message ?: "unknown"}"
    }
    val errDetail = errors.joinToString("; ")
    throw IllegalStateException("外部大模型调用失败（$errDetail），请先配置可用的云端或本地模型通道")
}

/**
 * 带输出校验的自动路由补全：某通道 HTTP 成功但解析/密钥扫描/结构校验失败时，
 * 与 [LlmClient.generateWorkflow] 一致地继续尝试 AUTO 的下一候选通道。
 */
suspend fun <T> LlmClient.completeJsonValidated(
    systemPrompt: String,
    userPrompt: String,
    provider: LlmProviderId = LlmProviderId.AUTO,
    config: LlmConfig = LlmConfig(),
    timeoutMs: Long = 90_000L,
    purpose: String = "生成结构化结果",
    onProgress: ((LlmStreamProgress) -> Unit)? = null,
    parse: (LlmJsonReply) -> T
): T {
    val errors = mutableListOf<String>()
    for (pid in candidatesFor(provider)) {
        val attempt = try {
            val (text, model) = callProviderJson(pid, systemPrompt, userPrompt, config, timeoutMs, onProgress)
            val reply = LlmJsonReply(
                text = text,
                provider = pid,
                model = model,
                routingNote = "由 ${pid.label} ($model) $purpose"
            )
            Result.success(parse(reply))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        if (attempt.isSuccess) return attempt.getOrThrow()
        errors += "${pid.id}: ${attempt.exceptionOrNull()?.message ?: "unknown"}"
    }
    val errDetail = errors.joinToString("; ")
    throw IllegalStateException("外部大模型调用失败（$errDetail），请先配置可用的云端或本地模型通道")
}
