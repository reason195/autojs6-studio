package com.autojs6.studio.ai

import com.autojs6.studio.platform.nowMillis
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.readUTF8Line
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** 大模型流式输出的实时进度快照（用于界面展示思考阶段与已接收字数）。 */
data class LlmStreamProgress(
    val provider: LlmProviderId,
    val model: String,
    val receivedChars: Int,
    val thinking: Boolean = false
)

/**
 * 判断 OpenAI 兼容服务端是否因不支持 `response_format: {"type":"json_object"}` 返回了参数错误。
 * 遇到此类 400/422 时客户端会自动去掉 `response_format` 重试一次，兼容旧版网关与本地模型。
 */
internal fun shouldRetryWithoutResponseFormat(statusCode: Int, responseBody: String): Boolean {
    if (statusCode != 400 && statusCode != 422) return false
    val lower = responseBody.lowercase()
    return lower.contains("response_format") ||
        lower.contains("json_object") ||
        lower.contains("json mode")
}

private const val MAX_STREAM_CHARS = 2 * 1024 * 1024

/**
 * 增量读取 OpenAI 兼容 SSE 响应流，并兼容未开启 SSE 的纯 JSON 响应体。
 * 提取 `choices[0].delta.content` 与 `reasoning_content`，节流回调 [onProgress]。
 */
internal suspend fun readOpenAiStreamOrJson(
    resp: HttpResponse,
    json: Json,
    provider: LlmProviderId,
    model: String,
    onProgress: (LlmStreamProgress) -> Unit
): String {
    val contentType = resp.headers["Content-Type"].orEmpty().lowercase()
    val channel = resp.bodyAsChannel()
    if (!contentType.contains("text/event-stream")) {
        val full = buildString {
            while (true) {
                val line = channel.readUTF8Line() ?: break
                if (length + line.length > MAX_STREAM_CHARS) error("大模型响应超过大小上限")
                append(line).append('\n')
            }
        }
        val root = json.parseToJsonElement(full).jsonObject
        val text = extractOpenAiContentFromObject(root)
            ?: error("${provider.label} 返回缺少 choices[0].message.content")
        onProgress(LlmStreamProgress(provider, model, text.length, thinking = false))
        return text
    }

    val contentBuf = StringBuilder()
    var reasoningChars = 0
    var inThinkTag = false
    var lastEmitAt = 0L
    while (true) {
        val line = channel.readUTF8Line() ?: break
        val trimmed = line.trim()
        if (!trimmed.startsWith("data:")) continue
        val data = trimmed.removePrefix("data:").trim()
        if (data.isEmpty() || data == "[DONE]") continue
        val chunk = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
        val choices = chunk["choices"] as? JsonArray ?: continue
        val first = choices.firstOrNull() as? JsonObject ?: continue
        val delta = first["delta"] as? JsonObject ?: first["message"] as? JsonObject ?: continue
        val reasoning = (delta["reasoning_content"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        if (reasoning.isNotEmpty()) {
            reasoningChars += reasoning.length
        }
        val piece = (delta["content"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        if (piece.isNotEmpty()) {
            if (contentBuf.length + piece.length > MAX_STREAM_CHARS) error("大模型流式响应超过大小上限")
            contentBuf.append(piece)
            if (piece.contains("<think>", ignoreCase = true)) inThinkTag = true
            if (piece.contains("</think>", ignoreCase = true)) inThinkTag = false
        }
        val now = nowMillis()
        if (now - lastEmitAt >= 120L) {
            lastEmitAt = now
            onProgress(
                LlmStreamProgress(
                    provider = provider,
                    model = model,
                    receivedChars = contentBuf.length + reasoningChars,
                    thinking = inThinkTag || (reasoningChars > 0 && contentBuf.isEmpty())
                )
            )
        }
    }
    val finalText = contentBuf.toString()
    onProgress(LlmStreamProgress(provider, model, finalText.length + reasoningChars, thinking = false))
    if (finalText.isBlank()) error("${provider.label} 流式返回为空")
    return finalText
}

/**
 * 增量读取 Gemini `:streamGenerateContent?alt=sse` 响应流，并兼容纯 JSON 响应体。
 */
internal suspend fun readGeminiStreamOrJson(
    resp: HttpResponse,
    json: Json,
    model: String,
    onProgress: (LlmStreamProgress) -> Unit
): String {
    val contentType = resp.headers["Content-Type"].orEmpty().lowercase()
    val channel = resp.bodyAsChannel()
    if (!contentType.contains("text/event-stream")) {
        val full = buildString {
            while (true) {
                val line = channel.readUTF8Line() ?: break
                if (length + line.length > MAX_STREAM_CHARS) error("Gemini 响应超过大小上限")
                append(line).append('\n')
            }
        }
        val root = json.parseToJsonElement(full).jsonObject
        val text = extractGeminiContentFromObject(root) ?: error("Gemini 返回内容为空")
        onProgress(LlmStreamProgress(LlmProviderId.GEMINI, model, text.length, thinking = false))
        return text
    }

    val contentBuf = StringBuilder()
    var lastEmitAt = 0L
    while (true) {
        val line = channel.readUTF8Line() ?: break
        val trimmed = line.trim()
        if (!trimmed.startsWith("data:")) continue
        val data = trimmed.removePrefix("data:").trim()
        if (data.isEmpty() || data == "[DONE]") continue
        val chunk = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
        val piece = extractGeminiContentFromObject(chunk).orEmpty()
        if (piece.isNotEmpty()) {
            if (contentBuf.length + piece.length > MAX_STREAM_CHARS) error("Gemini 流式响应超过大小上限")
            contentBuf.append(piece)
        }
        val now = nowMillis()
        if (now - lastEmitAt >= 120L) {
            lastEmitAt = now
            onProgress(LlmStreamProgress(LlmProviderId.GEMINI, model, contentBuf.length, thinking = false))
        }
    }
    val finalText = contentBuf.toString()
    onProgress(LlmStreamProgress(LlmProviderId.GEMINI, model, finalText.length, thinking = false))
    if (finalText.isBlank()) error("Gemini 流式返回为空")
    return finalText
}

private fun extractOpenAiContentFromObject(root: JsonObject): String? {
    val choices = root["choices"]?.jsonArray ?: return null
    val msg = choices.firstOrNull()?.jsonObject?.get("message")?.jsonObject ?: return null
    return (msg["content"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
}

private fun extractGeminiContentFromObject(root: JsonObject): String? {
    val candidates = root["candidates"] as? JsonArray ?: return null
    val parts = (candidates.firstOrNull() as? JsonObject)
        ?.get("content")?.let { it as? JsonObject }
        ?.get("parts") as? JsonArray ?: return null
    return parts.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }
        .joinToString("")
        .takeIf { it.isNotEmpty() }
}
