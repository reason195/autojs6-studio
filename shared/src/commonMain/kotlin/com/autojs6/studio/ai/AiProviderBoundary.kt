package com.autojs6.studio.ai

import com.autojs6.studio.security.UrlSecurity

/**
 * Provider 外发边界判定：本地 Provider 的 Base URL 也可能被填成公网反代/远程主机，
 * 因此是否“需要云端外发确认”按实际端点主机判断，而不是只按 Provider 枚举。
 */
fun LlmConfig.endpointBaseUrl(pid: LlmProviderId): String = when (pid) {
    LlmProviderId.GEMINI -> "https://generativelanguage.googleapis.com"
    LlmProviderId.OPENAI_COMPATIBLE -> openAiBaseUrl
    LlmProviderId.OLLAMA -> ollamaBaseUrl
    LlmProviderId.LMSTUDIO -> lmStudioBaseUrl
    LlmProviderId.AUTO -> ""
}

/** 本地模型通道的端点是否严格为本机/私网地址；云端通道恒为 false。 */
fun LlmConfig.endpointIsLocal(pid: LlmProviderId): Boolean = when (pid) {
    LlmProviderId.GEMINI -> false
    LlmProviderId.OPENAI_COMPATIBLE -> UrlSecurity.isLocalEndpoint(openAiBaseUrl)
    LlmProviderId.OLLAMA -> UrlSecurity.isLocalEndpoint(ollamaBaseUrl)
    LlmProviderId.LMSTUDIO -> UrlSecurity.isLocalEndpoint(lmStudioBaseUrl)
    LlmProviderId.AUTO -> false
}

/**
 * 本次请求是否可能离开本机/私网（需要脱敏外发预览确认）：
 * - Gemini / OpenAI 兼容：配置了云端 Key 且地址有效；
 * - Ollama / LM Studio：允许本地推理且 Base URL 指向非本机/私网地址（远程/公网反代）；
 * - AUTO：以上任一成立即需要确认。
 */
fun LlmConfig.providerMayUseCloud(pid: LlmProviderId): Boolean = when (pid) {
    LlmProviderId.GEMINI -> geminiApiKey.isNotBlank()
    LlmProviderId.OPENAI_COMPATIBLE -> openAiApiKey.isNotBlank() && openAiBaseUrl.isNotBlank()
    LlmProviderId.OLLAMA ->
        allowLocalInference && ollamaBaseUrl.isNotBlank() && !UrlSecurity.isLocalEndpoint(ollamaBaseUrl)
    LlmProviderId.LMSTUDIO ->
        allowLocalInference && lmStudioBaseUrl.isNotBlank() && !UrlSecurity.isLocalEndpoint(lmStudioBaseUrl)
    LlmProviderId.AUTO -> geminiApiKey.isNotBlank() ||
        (openAiApiKey.isNotBlank() && openAiBaseUrl.isNotBlank()) ||
        (allowLocalInference && ollamaBaseUrl.isNotBlank() && !UrlSecurity.isLocalEndpoint(ollamaBaseUrl)) ||
        (allowLocalInference && lmStudioBaseUrl.isNotBlank() && !UrlSecurity.isLocalEndpoint(lmStudioBaseUrl))
}

fun LlmConfig.providerBoundaryNote(pid: LlmProviderId): String = when {
    pid == LlmProviderId.OLLAMA || pid == LlmProviderId.LMSTUDIO -> {
        if (endpointIsLocal(pid)) "本地 Provider：数据只发往你配置的本地服务地址，仍不等同于绝对安全。"
        else "注意：该本地 Provider 的 Base URL 不是本机/私网地址，将按云端外发处理并需要确认。"
    }
    else -> "云端 Provider：仅在确认后发送脱敏载荷。"
}

fun LlmConfig.providerDataBoundaryLabel(pid: LlmProviderId): String = when (pid) {
    LlmProviderId.OLLAMA, LlmProviderId.LMSTUDIO ->
        if (endpointIsLocal(pid)) "本地模型服务（本机/私网）" else "远程/公网模型服务（按云端确认）"
    LlmProviderId.GEMINI, LlmProviderId.OPENAI_COMPATIBLE -> "云端模型服务"
    LlmProviderId.AUTO ->
        if (providerMayUseCloud(pid)) "自动路由（可能使用云端或非本机服务）" else "自动路由（本地模型服务）"
}
