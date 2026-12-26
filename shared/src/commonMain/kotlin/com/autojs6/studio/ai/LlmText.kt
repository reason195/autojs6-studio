package com.autojs6.studio.ai

/**
 * 纯文本补全：只拿模型的文字回复，不解析成积木 JSON。
 *
 * 用在「给选中的一段操作起名 / 写说明」这种小请求上。和 [LlmClient.generateWorkflow]
 * 共用同一套多通道路由；未配置或调用失败直接抛错，由调用方降级到本地默认值——
 * 起名失败不该挡住用户本来要做的事。
 */
suspend fun LlmClient.completeText(
    systemPrompt: String,
    userPrompt: String,
    pid: LlmProviderId = LlmProviderId.AUTO,
    config: LlmConfig = LlmConfig(),
    timeoutMs: Long = 30_000L
): String {
    val target = when (pid) {
        LlmProviderId.AUTO -> when {
            config.geminiApiKey.isNotBlank() -> LlmProviderId.GEMINI
            config.openAiBaseUrl.isNotBlank() && config.openAiApiKey.isNotBlank() -> LlmProviderId.OPENAI_COMPATIBLE
            config.allowLocalInference && config.ollamaBaseUrl.isNotBlank() -> LlmProviderId.OLLAMA
            config.allowLocalInference && config.lmStudioBaseUrl.isNotBlank() -> LlmProviderId.LMSTUDIO
            else -> throw IllegalStateException("未配置任何外部模型通道")
        }
        else -> pid
    }
    return when (target) {
        LlmProviderId.GEMINI -> callGeminiRawJson(systemPrompt, userPrompt, config, timeoutMs).first
        LlmProviderId.OPENAI_COMPATIBLE -> callOpenAiRawJson(
            target, config.openAiBaseUrl, config.openAiApiKey, config.openAiModel,
            config.allowLocalInference, systemPrompt, userPrompt, timeoutMs
        ).first
        LlmProviderId.OLLAMA -> callOpenAiRawJson(
            target, config.ollamaBaseUrl, "", config.ollamaModel,
            config.allowLocalInference, systemPrompt, userPrompt, timeoutMs
        ).first
        LlmProviderId.LMSTUDIO -> callOpenAiRawJson(
            target, config.lmStudioBaseUrl, "", config.lmStudioModel,
            config.allowLocalInference, systemPrompt, userPrompt, timeoutMs
        ).first
        LlmProviderId.AUTO -> error("unreachable")
    }
}
