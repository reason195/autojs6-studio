package com.autojs6.studio.bridge

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Builds a selector object from a by/value pair, mirroring the picker's output. */
fun selectorJson(by: String, value: String): JsonObject = buildJsonObject { put(by, value) }

/** Reads the node array out of a `ui_find` / `ui_dump` payload. */
fun parseNodes(nodesJson: String): List<JsonObject> {
    val parsed = runCatching { Json.parseToJsonElement(nodesJson) }.getOrNull() ?: return emptyList()
    return (parsed as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
}

/**
 * Incremental SSE byte buffer.
 *
 * Socket reads split wherever the kernel feels like it, and decoding each chunk on its own
 * corrupts any multi-byte character that straddles the boundary: a 3-byte Chinese character cut
 * in half became two U+FFFD, so `ui_dump` labels (and every selector synthesised from them) came
 * back as garbage. Bytes are therefore buffered and the *whole* buffer is decoded when checking
 * for a payload, so a character split across two reads is intact once its tail arrives.
 */
class SseAccumulator(initialCapacity: Int = 8 * 1024) {
    private var data = ByteArray(initialCapacity)
    private var size = 0

    /** Appends [length] bytes from [chunk]; true when a new frame boundary may have appeared. */
    private fun append(chunk: ByteArray, length: Int): Boolean {
        val need = size + length
        if (need > MAX_BYTES) throw BridgeException("SSE 响应超过 ${MAX_BYTES / 1024 / 1024}MB 上限，已中止", "RESPONSE_TOO_LARGE")
        if (need > data.size) data = data.copyOf(maxOf(data.size * 2, need))
        val oldSize = size
        chunk.copyInto(data, size, 0, length)
        size = need
        // L2: only re-scan when a frame boundary may have appeared in the new bytes (with 2-byte overlap for split `\n\r` + `\n` frames). Avoids O(n^2) on screenshot-sized base64 streams.
        val scanFrom = (oldSize - 2).coerceAtLeast(0)
        for (i in scanFrom until size - 1) {
            val b = data[i]
            if (b == LF && (data[i + 1] == LF || (data[i + 1] == CR && i + 2 < size && data[i + 2] == LF))) return true
        }
        return false
    }

    /** Appends [length] bytes from [chunk]; returns the first complete payload, if any. */
    fun feed(chunk: ByteArray, length: Int = chunk.size): String? =
        if (append(chunk, length)) SseFrames.extractPayload(text()) else null

    /**
     * Appends [length] bytes and returns the first complete answer frame (a JSON-RPC
     * response carrying result or error), skipping notification frames and server
     * requests that some implementations push before the actual reply.
     */
    fun feedAnswer(chunk: ByteArray, length: Int = chunk.size): String? =
        if (append(chunk, length)) SseFrames.extractAnswer(text()) else null

    fun text(): String = data.decodeToString(0, size)

    companion object {
        const val MAX_BYTES = 8 * 1024 * 1024
        private const val LF: Byte = 10
        private const val CR: Byte = 13
    }
}

/**
 * AutoJs6 MCP Server 的 Binder 单次请求编码上限通常为 96 KiB（98304 字节，含 JSON 转义与协议头）。
 * 留出充足余量：默认单片上限 40 KB；命中降级时保守退避到 20 KB。
 */
internal const val BRIDGE_SAFE_CHUNK_BYTES = 40_000
internal const val BRIDGE_FALLBACK_CHUNK_BYTES = 20_000

internal fun isBridgeSizeLimitError(e: BridgeException): Boolean {
    val msg = e.message.orEmpty()
    return msg.contains("LIMIT_EXCEEDED", ignoreCase = true) ||
        msg.contains("byte budget", ignoreCase = true) ||
        msg.contains("exceeds the negotiated", ignoreCase = true)
}

private val TEMP_SCRIPT_UNSAFE_RE = Regex("[^A-Za-z0-9_\\-\\u4E00-\\u9FFF]")

internal fun sanitizeTempScriptName(name: String): String {
    val cleaned = name.trim()
        .removeSuffix(".js")
        .replace(TEMP_SCRIPT_UNSAFE_RE, "_")
        .trim('_')
        .take(48)
    return cleaned.ifEmpty { "a6studio_run" }
}

/** 估算字符串经 JSON 字符串编码后的 UTF-8 字节数（不含外层双引号）。 */
internal fun estimateJsonStringBytes(text: String): Int {
    var total = 0
    var i = 0
    while (i < text.length) {
        val c = text[i]
        total += when {
            c == '"' || c == '\\' || c == '\n' || c == '\r' || c == '\t' || c == '\b' || c == '\u000C' -> 2
            c.code < 0x20 -> 6
            c.code <= 0x7F -> 1
            c.code <= 0x7FF -> 2
            c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate() -> {
                i++
                4
            }
            else -> 3
        }
        i++
    }
    return total
}

/** 按 JSON 编码后 UTF-8 字节上限安全切分文本，绝不拆断 Unicode 代理对。 */
internal fun splitTextForBridgeBudget(text: String, maxEncodedBytes: Int = BRIDGE_SAFE_CHUNK_BYTES): List<String> {
    if (text.isEmpty()) return listOf("")
    val limit = maxEncodedBytes.coerceAtLeast(1024)
    val result = mutableListOf<String>()
    var start = 0
    var acc = 0
    var i = 0
    while (i < text.length) {
        val c = text[i]
        val isSurrogatePair = c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()
        val stepChars = if (isSurrogatePair) 2 else 1
        val stepBytes = when {
            isSurrogatePair -> 4
            c == '"' || c == '\\' || c == '\n' || c == '\r' || c == '\t' || c == '\b' || c == '\u000C' -> 2
            c.code < 0x20 -> 6
            c.code <= 0x7F -> 1
            c.code <= 0x7FF -> 2
            else -> 3
        }
        if (acc + stepBytes > limit && i > start) {
            result += text.substring(start, i)
            start = i
            acc = 0
        }
        acc += stepBytes
        i += stepChars
    }
    if (start < text.length) {
        result += text.substring(start)
    }
    return result
}