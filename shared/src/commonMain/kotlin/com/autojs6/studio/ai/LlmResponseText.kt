package com.autojs6.studio.ai

import com.autojs6.studio.security.Redaction
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * 从模型响应里取正文与失败原因。流式分片和一次性返回共用这一份，避免两条路径对同一种响应给出不同结果。
 */

private fun JsonElement?.textOrNull(): String? = (this as? JsonPrimitive)?.contentOrNull

private fun JsonObject.firstOf(key: String): JsonObject? = (this[key] as? JsonArray)?.firstOrNull() as? JsonObject

/** OpenAI 的 content 可能是字符串，也可能是多段数组（`[{"type":"text","text":"..."}]`）。 */
internal fun openAiContentText(content: JsonElement?, separator: String): String = when (content) {
    is JsonPrimitive -> content.contentOrNull.orEmpty()
    is JsonArray -> content.mapNotNull { item ->
        if (item is JsonObject) item["text"].textOrNull() else item.textOrNull()
    }.joinToString(separator)
    else -> ""
}

internal fun openAiMessageText(root: JsonObject): String? =
    openAiContentText((root.firstOf("choices")?.get("message") as? JsonObject)?.get("content"), "\n")
        .takeIf { it.isNotBlank() }

internal fun openAiFinishReason(root: JsonObject): String? = root.firstOf("choices")?.get("finish_reason").textOrNull()

/** Gemini 一个响应（或一个分片）里的正文与思考段落；`thought=true` 的段落不是答案。 */
internal class GeminiParts(val answer: List<String>, val thought: List<String>)

internal fun geminiParts(root: JsonObject): GeminiParts {
    val parts = (root.firstOf("candidates")?.get("content") as? JsonObject)?.get("parts") as? JsonArray
    val answer = mutableListOf<String>()
    val thought = mutableListOf<String>()
    parts?.forEach { el ->
        val part = el as? JsonObject ?: return@forEach
        val text = part["text"].textOrNull()?.takeIf { it.isNotEmpty() } ?: return@forEach
        if ((part["thought"] as? JsonPrimitive)?.booleanOrNull == true) thought += text else answer += text
    }
    return GeminiParts(answer, thought)
}

/** 一次性返回的正文：优先非思考段落；整段都标成思考时退回第一段文本（沿用旧行为）。 */
internal fun geminiAnswerText(root: JsonObject): String? {
    val parts = geminiParts(root)
    return parts.answer.filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.joinToString("\n")
        ?: parts.thought.firstOrNull { it.isNotBlank() }
}

internal fun geminiFinishReason(root: JsonObject): String? = root.firstOf("candidates")?.get("finishReason").textOrNull()

internal fun geminiBlockReason(root: JsonObject): String? =
    (root["promptFeedback"] as? JsonObject)?.get("blockReason").textOrNull()?.takeIf { it.isNotBlank() }

/** Gemini 没有给出正文时的可诊断说明（透出 blockReason / finishReason）。 */
internal fun geminiEmptyReason(blockReason: String?, finishReason: String?): String = when {
    !blockReason.isNullOrBlank() -> "Gemini 请求被拦截（blockReason=$blockReason），请检查提示词或脱敏内容"
    !finishReason.isNullOrBlank() && finishReason != "STOP" -> "Gemini 未返回正文（finishReason=$finishReason）"
    else -> "Gemini 返回缺少文本内容"
}

/** HTTP 200 里夹带的服务端错误（`{"error":{"message":"..."}}`），脱敏后返回；没有错误返回 null。 */
internal fun inBandErrorText(root: JsonObject): String? {
    val raw = when (val err = root["error"]) {
        is JsonObject -> err["message"].textOrNull() ?: err["code"].textOrNull() ?: err.toString()
        is JsonPrimitive -> err.contentOrNull
        else -> null
    }?.takeIf { it.isNotBlank() } ?: return null
    return Redaction.redactTextPatterns(raw, maxStringLength = Int.MAX_VALUE).text.take(180)
}
