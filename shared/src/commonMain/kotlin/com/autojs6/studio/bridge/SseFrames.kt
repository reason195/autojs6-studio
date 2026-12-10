package com.autojs6.studio.bridge

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * SSE framing helpers, kept separate so they can be unit-tested without a socket.
 *
 * Measured against AutoJs6 6.8.0: the whole reply arrives in one chunk that begins with a `:`
 * comment frame, e.g. `":\n\nid: 8\nevent: message\ndata: {…}`.
 * Any parser that stops at the first blank line finds nothing.
 *
 * 大响应（截图 base64）按字符下标逐行扫描，不再用 `split('\n')` 一次创建整张行列表。
 */
object SseFrames {

    /** Line separator inside an SSE block. */
    private const val LF = '\n'

    /** 逐行遍历；end 不包含 `\n`，保留行尾的 `\r` 供调用方按原语义去掉。 */
    private inline fun forEachLine(text: String, block: (start: Int, end: Int) -> Unit) {
        var start = 0
        while (start <= text.length) {
            val lf = text.indexOf(LF, start)
            val end = if (lf < 0) text.length else lf
            block(start, end)
            if (lf < 0) return
            start = lf + 1
        }
    }

    private fun contentEnd(text: String, start: Int, end: Int): Int =
        if (end > start && text[end - 1] == '\r') end - 1 else end

    /** 等价于旧实现的 `line.removePrefix("data:").trim()`，但不创建 line 子串。 */
    private fun StringBuilder.appendDataLine(text: String, start: Int, end: Int) {
        var valueStart = start + 5
        var valueEnd = end
        while (valueStart < valueEnd && text[valueStart].isWhitespace()) valueStart++
        while (valueEnd > valueStart && text[valueEnd - 1].isWhitespace()) valueEnd--
        if (isNotEmpty()) append(LF) // L5: multi-line data: joined by newline
        append(text, valueStart, valueEnd)
    }

    /** Returns the first complete JSON payload carried by `data:` lines, or null. */
    fun extractPayload(text: String): String? {
        if (text.isBlank()) return null
        val data = StringBuilder()
        forEachLine(text) { start, rawEnd ->
            val end = contentEnd(text, start, rawEnd)
            when {
                end - start >= 5 && text.startsWith("data:", start) ->
                    data.appendDataLine(text, start, end)
                // A blank line closes a frame; comments (`:`) and other fields are skipped.
                end == start && data.isNotEmpty() -> {
                    val candidate = data.toString()
                    if (isBalanced(candidate)) return candidate
                    data.clear()
                }
            }
        }
        // The stream may end mid-frame; still accept what was collected.
        val tail = data.toString()
        return if (tail.isNotEmpty() && isBalanced(tail)) tail else null
    }

    /**
     * Returns the first complete frame that is a JSON-RPC *answer* (has `result` or `error`),
     * skipping notification frames (no id / no result) and server requests. Notification frames
     * are a valid SSE signal and must not be mistaken for a tool result.
     */
    fun extractAnswer(text: String): String? {
        if (text.isBlank()) return null
        val data = StringBuilder()
        fun check(candidate: String): String? {
            if (!isBalanced(candidate)) return null
            val obj = runCatching { Json.parseToJsonElement(candidate) as? JsonObject }.getOrNull()
                ?: return null
            // A JSON-RPC answer always carries result or error; notifications / server requests don't.
            return if (obj.containsKey("result") || obj.containsKey("error")) candidate else null
        }
        forEachLine(text) { start, rawEnd ->
            val end = contentEnd(text, start, rawEnd)
            when {
                end - start >= 5 && text.startsWith("data:", start) ->
                    data.appendDataLine(text, start, end)
                end == start && data.isNotEmpty() -> {
                    check(data.toString())?.let { return it }
                    data.clear()
                }
            }
        }
        val tail = data.toString()
        if (tail.isNotEmpty()) check(tail)?.let { return it }
        // Nothing that looks like a result yet (only notifications so far) — keep reading.
        return null
    }

    /** True when [text] is one complete JSON object (brace depth returns to zero outside strings). */
    fun isBalanced(text: String): Boolean {
        val t = text.trim()
        if (!t.startsWith("{")) return false
        var depth = 0
        var inString = false
        var escaped = false
        for (ch in t) {
            when {
                escaped -> escaped = false
                ch == '\\' && inString -> escaped = true
                ch == '"' -> inString = !inString
                inString -> Unit
                ch == '{' -> depth++
                ch == '}' -> {
                    depth--
                    if (depth == 0) return true
                }
            }
        }
        return false
    }
}
