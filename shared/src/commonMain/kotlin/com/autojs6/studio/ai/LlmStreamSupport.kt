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
import kotlinx.serialization.json.jsonObject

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
private const val PROGRESS_INTERVAL_MS = 120L

private fun HttpResponse.isEventStream(): Boolean =
    headers["Content-Type"].orEmpty().contains("text/event-stream", ignoreCase = true)

/** 逐个交出 SSE 的 JSON 分片；返回是否收到 `[DONE]`。分片里夹带的服务端错误直接抛出，不当成空回复。 */
private suspend fun forEachSseChunk(
    resp: HttpResponse,
    json: Json,
    label: String,
    onChunk: (JsonObject) -> Unit
): Boolean {
    val channel = resp.bodyAsChannel()
    var done = false
    while (true) {
        val line = channel.readUTF8Line(MAX_STREAM_CHARS) ?: break
        if (!line.startsWith("data:")) continue
        val data = line.removePrefix("data:").trim()
        if (data.isEmpty()) continue
        if (data == "[DONE]") {
            done = true
            continue
        }
        val chunk = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
        inBandErrorText(chunk)?.let { error("$label 返回错误：$it") }
        onChunk(chunk)
    }
    return done
}

/** 累积正文并按固定间隔回调进度。 */
private class StreamCollector(
    private val provider: LlmProviderId,
    private val model: String,
    private val onProgress: (LlmStreamProgress) -> Unit
) {
    private val content = StringBuilder()
    private var thinkingChars = 0
    private var lastEmitAt = 0L
    val text: String get() = content.toString()

    fun append(piece: String) {
        if (content.length + piece.length > MAX_STREAM_CHARS) error("${provider.label} 流式响应超过大小上限")
        content.append(piece)
    }

    fun appendThinking(piece: String) { thinkingChars += piece.length }

    fun tick() {
        val now = nowMillis()
        if (now - lastEmitAt < PROGRESS_INTERVAL_MS) return
        lastEmitAt = now
        // 有些网关把思考内容放在正文的 <think> 标签里，标签还可能被拆进两个分片，所以按累积文本判断。
        val open = content.lastIndexOf("<think>")
        val inThinkTag = open >= 0 && content.indexOf("</think>", open) < 0
        emit(thinking = inThinkTag || (thinkingChars > 0 && content.isEmpty()))
    }

    fun emit(thinking: Boolean = false) =
        onProgress(LlmStreamProgress(provider, model, content.length + thinkingChars, thinking))
}

/** 没有任何结束标记时，只有正文本身已经是一段完整 JSON 才接受。 */
private fun isCompleteJson(json: Json, text: String): Boolean =
    runCatching { json.parseToJsonElement(LlmClient.extractJsonObjectText(text)) is JsonObject }.getOrDefault(false)

private fun truncated(label: String): Nothing = error("$label 的回复中途断开，内容不完整，请重试")

/**
 * 读取 OpenAI 兼容响应：SSE 增量回调 [onProgress]；服务端忽略 `stream` 返回普通 JSON 时按一次性响应处理。
 * 回复被长度上限截断、被过滤或中途断开都会抛错，不把半截内容当成结果。
 */
internal suspend fun readOpenAiStreamOrJson(
    resp: HttpResponse,
    json: Json,
    provider: LlmProviderId,
    model: String,
    readWhole: suspend (HttpResponse) -> String,
    onProgress: (LlmStreamProgress) -> Unit
): String {
    val out = StreamCollector(provider, model, onProgress)
    if (!resp.isEventStream()) {
        val root = json.parseToJsonElement(readWhole(resp)).jsonObject
        inBandErrorText(root)?.let { error("${provider.label} 返回错误：$it") }
        out.append(openAiMessageText(root) ?: error("${provider.label} 返回缺少 choices[0].message.content"))
        out.emit()
        return out.text
    }
    var finish: String? = null
    val done = forEachSseChunk(resp, json, provider.label) { chunk ->
        openAiFinishReason(chunk)?.takeIf { it.isNotBlank() }?.let { finish = it }
        val choice = (chunk["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return@forEachSseChunk
        val delta = choice["delta"] as? JsonObject ?: choice["message"] as? JsonObject ?: return@forEachSseChunk
        out.appendThinking((delta["reasoning_content"] as? JsonPrimitive)?.contentOrNull.orEmpty())
        out.append(openAiContentText(delta["content"], ""))
        out.tick()
    }
    when (finish) {
        "length" -> error("${provider.label} 的回复达到长度上限被截断，请缩小范围或换用输出更长的模型")
        "content_filter" -> error("${provider.label} 的回复被内容过滤拦截")
    }
    if (out.text.isBlank()) error("${provider.label} 流式返回为空")
    if (!done && finish == null && !isCompleteJson(json, out.text)) truncated(provider.label)
    out.emit()
    return out.text
}

/** 读取 Gemini `:streamGenerateContent?alt=sse` 响应；规则与 [readOpenAiStreamOrJson] 一致。 */
internal suspend fun readGeminiStreamOrJson(
    resp: HttpResponse,
    json: Json,
    model: String,
    readWhole: suspend (HttpResponse) -> String,
    onProgress: (LlmStreamProgress) -> Unit
): String {
    val provider = LlmProviderId.GEMINI
    val out = StreamCollector(provider, model, onProgress)
    if (!resp.isEventStream()) {
        val root = json.parseToJsonElement(readWhole(resp)).jsonObject
        inBandErrorText(root)?.let { error("${provider.label} 返回错误：$it") }
        out.append(geminiAnswerText(root) ?: error(geminiEmptyReason(geminiBlockReason(root), geminiFinishReason(root))))
        out.emit()
        return out.text
    }
    var finish: String? = null
    var blocked: String? = null
    forEachSseChunk(resp, json, provider.label) { chunk ->
        geminiFinishReason(chunk)?.takeIf { it.isNotBlank() }?.let { finish = it }
        geminiBlockReason(chunk)?.let { blocked = it }
        val parts = geminiParts(chunk)
        parts.thought.forEach(out::appendThinking)
        parts.answer.forEach(out::append)
        out.tick()
    }
    if (blocked != null || out.text.isBlank()) error(geminiEmptyReason(blocked, finish))
    when {
        finish == "MAX_TOKENS" -> error("Gemini 的回复达到长度上限被截断，请缩小范围或换用输出更长的模型")
        finish != null && finish != "STOP" -> error("Gemini 的回复未正常结束（finishReason=$finish）")
        finish == null && !isCompleteJson(json, out.text) -> truncated(provider.label)
    }
    out.emit()
    return out.text
}
