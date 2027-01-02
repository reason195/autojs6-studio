package com.autojs6.studio.ai

import com.autojs6.studio.security.UrlSecurity
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.encodeURLQueryComponent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** 从 [LlmClient] 拆出的各通道模型目录拉取实现。 */
internal suspend fun LlmClient.listGeminiModelsImpl(config: LlmConfig, timeoutMs: Long): List<LlmModelInfo> {
    val key = config.geminiApiKey.trim()
    require(key.isNotEmpty()) { "未配置 Gemini API Key" }
    val raw = mutableListOf<LlmModelInfo>()
    var pageToken: String? = null
    var fetchedPages = 0
    while (fetchedPages < 5) {
        fetchedPages++
        val endpoint = buildString {
            append(LlmClient.geminiBaseUrl.trimEnd('/'))
            append("/v1beta/models?pageSize=200")
            pageToken?.let { append("&pageToken=").append(it.encodeURLQueryComponent()) }
        }
        val resp = http.get(endpoint) {
            applyLlmTimeout(timeoutMs)
            header("x-goog-api-key", key)
        }
        val rawText = readLlmBodyCapped(resp)
        if (resp.status.value !in 200..299) {
            throw IllegalStateException(httpFailureText(resp.status.value, rawText))
        }
        val root = runCatching { json.parseToJsonElement(rawText) as? JsonObject }.getOrNull() ?: break
        (root["models"] as? JsonArray)?.forEach { el ->
            val m = el as? JsonObject ?: return@forEach
            val id = (m["name"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                ?.removePrefix("models/") ?: return@forEach
            if (id.isEmpty()) return@forEach
            val methods = (m["supportedGenerationMethods"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                .orEmpty()
            if ("generateContent" !in methods) return@forEach
            val display = (m["displayName"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull.orEmpty()
            raw += LlmModelInfo(id = id, displayName = display.ifEmpty { id })
        }
        pageToken = (root["nextPageToken"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: break
    }
    return finishModelList(raw)
}

internal suspend fun LlmClient.listOpenAiStyleModelsImpl(
    pid: LlmProviderId,
    rawBaseUrl: String,
    apiKey: String,
    allowLocal: Boolean,
    timeoutMs: Long
): List<LlmModelInfo> {
    val check = UrlSecurity.validateEndpointUrlResolved(
        rawBaseUrl,
        allowLocal = allowLocal,
        requireHttpsForPublic = apiKey.isNotBlank()
    )
    if (!check.valid || check.normalizedUrl == null) {
        throw IllegalStateException(check.reason ?: "URL 校验失败")
    }
    val base = check.normalizedUrl ?: error("unreachable")
    val resp = http.get("$base/models") {
        applyLlmTimeout(timeoutMs)
        if (apiKey.isNotBlank()) header("Authorization", "Bearer ${apiKey.trim()}")
    }
    var rawText = readLlmBodyCapped(resp)
    if (resp.status.value !in 200..299) {
        if (pid == LlmProviderId.OLLAMA && resp.status.value in setOf(404, 405, 501)) {
            val nativeBase = base.removeSuffix("/v1")
            val native = http.get("$nativeBase/api/tags") {
                applyLlmTimeout(timeoutMs)
            }
            rawText = readLlmBodyCapped(native)
            if (native.status.value in 200..299) {
                val root = runCatching { json.parseToJsonElement(rawText) as? JsonObject }.getOrNull()
                val names = (root?.get("models") as? JsonArray)
                    ?.mapNotNull { el ->
                        val m = el as? JsonObject ?: return@mapNotNull null
                        (m["name"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                    }
                    .orEmpty()
                return finishModelList(names.map { LlmModelInfo(id = it) })
            }
            throw IllegalStateException(httpFailureText(native.status.value, rawText))
        }
        throw IllegalStateException(httpFailureText(resp.status.value, rawText))
    }
    val root = runCatching { json.parseToJsonElement(rawText) as? JsonObject }.getOrNull()
    val ids = (root?.get("data") as? JsonArray)
        ?.mapNotNull { el ->
            val m = el as? JsonObject ?: return@mapNotNull null
            (m["id"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        }
        .orEmpty()
    return finishModelList(ids.map { LlmModelInfo(id = it) })
}

private fun finishModelList(raw: List<LlmModelInfo>): List<LlmModelInfo> =
    raw.distinctBy { it.id }.sortedBy { it.id }.take(500)
