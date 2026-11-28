package cn.dumate.a6studio.bridge

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull

/**
 * ProxyPin 抓包响应的纯解析工具（与 UI 解耦，便于单测）。
 *
 * 三条硬规则：
 * 1. 只从 `request.body` 取请求体，绝不把 `response.body` 当成请求体；
 * 2. 已脱敏（`[REDACTED]` / `***redacted***`）、已截断（`[TRUNCATED`）的字段不进入生成的脚本；
 * 3. 正文不是合法 JSON 却带占位符时返回 null，宁可让用户手填，也不生成必然跑不通的代码。
 */
object ProxyPinFlow {

    const val REDACTED = "[REDACTED]"
    const val PROXYPIN_REDACTED = "***redacted***"
    private const val TRUNCATED_MARK = "[TRUNCATED"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** 取 ProxyPin `get_flow_detail` 的请求正文；兼容本地合成数据与旧版字段。 */
    fun requestBody(detail: JsonElement?): String? {
        val root = detail as? JsonObject ?: return null
        val request = root["request"] as? JsonObject
        if (request != null) return bodyText(request["body"])
        // 旧版/合成数据把正文放在顶层；response 分支永远不读。
        return bodyText(root["requestBody"]) ?: bodyText(root["postData"])
    }

    private fun bodyText(body: JsonElement?): String? = when (body) {
        is JsonPrimitive -> body.contentOrNull?.takeIf { it.isNotBlank() }
        is JsonObject -> {
            val binary = (body["binary"] as? JsonPrimitive)?.contentOrNull.equals("true", true)
            if (binary) null else (body["text"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        }
        else -> null
    }

    fun isPlaceholder(value: String): Boolean =
        value == REDACTED || value == PROXYPIN_REDACTED || value.contains(TRUNCATED_MARK)

    fun containsPlaceholder(text: String): Boolean =
        text.contains(REDACTED) || text.contains(PROXYPIN_REDACTED) || text.contains(TRUNCATED_MARK)

    /**
     * 剔除 JSON 正文里已脱敏/已截断的字段后重新序列化；
     * 非 JSON 正文只要带占位符就返回 null（无法安全还原）。
     */
    fun sanitizeBody(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        if (!containsPlaceholder(trimmed)) return trimmed
        val parsed = runCatching { json.parseToJsonElement(trimmed) }.getOrNull() ?: return null
        if (parsed !is JsonObject && parsed !is JsonArray) return null
        return scrub(parsed)?.toString()
    }

    private fun scrub(value: JsonElement): JsonElement? = when (value) {
        is JsonObject -> buildJsonObject {
            value.forEach { (key, child) ->
                val primitive = child as? JsonPrimitive
                if (primitive != null && primitive.isString && isPlaceholder(primitive.content)) {
                    return@forEach
                }
                scrub(child)?.let { put(key, it) }
            }
        }
        is JsonArray -> buildJsonArray {
            value.forEach { child ->
                val primitive = child as? JsonPrimitive
                if (primitive != null && primitive.isString && isPlaceholder(primitive.content)) {
                    return@forEach
                }
                scrub(child)?.let { add(it) }
            }
        }
        is JsonPrimitive -> value
    }

    /** 从请求体 JSON 里提取字符串型参数（供「请求积木」预填），已剔除脱敏/截断字段。 */
    fun requestParams(detail: JsonElement?): Map<String, String> {
        val body = requestBody(detail) ?: return emptyMap()
        val safe = sanitizeBody(body) ?: return emptyMap()
        val obj = runCatching { json.parseToJsonElement(safe) as? JsonObject }.getOrNull() ?: return emptyMap()
        return obj.mapNotNull { (key, value) ->
            val primitive = value as? JsonPrimitive ?: return@mapNotNull null
            if (!primitive.isString) return@mapNotNull null
            primitive.contentOrNull?.takeIf { it.isNotBlank() }?.let { key to it }
        }.toMap()
    }

    /**
     * 把界面上的参数编辑覆盖到完整请求体上：
     * - 未编辑的字段保留原始 JSON 类型与嵌套结构（数字仍是数字、布尔仍是布尔）；
     * - 编辑过的字段按原字段类型写回，避免把 `1` 写成 `"1"`；
     * - 空值表示删除该字段。
     *
     * 返回 null 表示正文不是合法 JSON 对象，调用方应提示手填，而不是生成空 body。
     */
    fun mergeEdits(
        rawBody: String,
        edits: Map<String, String>,
        original: Map<String, String> = emptyMap()
    ): String? {
        val safe = sanitizeBody(rawBody) ?: return null
        if (edits.isEmpty()) return safe
        val obj = runCatching { json.parseToJsonElement(safe) as? JsonObject }.getOrNull() ?: return null
        val out = obj.toMutableMap()
        edits.forEach { (key, text) ->
            if (text.isBlank()) {
                out.remove(key)
                return@forEach
            }
            if (original[key] == text) return@forEach
            val current = obj[key]
            out[key] = when {
                current is JsonPrimitive && !current.isString && text.toBooleanStrictOrNull() != null ->
                    JsonPrimitive(text.toBoolean())
                current is JsonPrimitive && !current.isString && text.toLongOrNull() != null ->
                    JsonPrimitive(text.toLong())
                current is JsonPrimitive && !current.isString && text.toDoubleOrNull() != null ->
                    JsonPrimitive(text.toDouble())
                else -> JsonPrimitive(text)
            }
        }
        return JsonObject(out).toString()
    }
}
