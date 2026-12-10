package com.autojs6.studio

import com.autojs6.studio.bridge.SseFrames
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** SSE 分帧回归：注释帧、CRLF、多行 data、半截帧与大响应。 */
class SseParseTest {

    private val chunk = ":\n\nid: 8\nevent: message\ndata: {\"id\":1,\"result\":{\"protocolVersion\":\"2024-11-05\",\"capabilities\":{},\"serverInfo\":{\"name\":\"autojs6-mcp-server\",\"version\":\"1.3.1\"}},\"jsonrpc\":\"2.0\"}\n\n"

    @Test
    fun `extracts payload from a chunk that starts with a comment frame`() {
        val out = SseFrames.extractPayload(chunk)
        assertNotNull(out, "payload not found in: ${chunk.take(80)}")
        assertTrue(out.contains("\"protocolVersion\""))
    }

    @Test
    fun `joins multiline data and handles CRLF like split based parser`() {
        val text = "event: message\r\n" +
            "data:  {\"jsonrpc\":\"2.0\",  \r\n" +
            "data: \"id\":1,\"result\":{\"ok\":true}}  \r\n\r\n"
        assertEquals("{\"jsonrpc\":\"2.0\",\n\"id\":1,\"result\":{\"ok\":true}}", SseFrames.extractPayload(text))
    }

    @Test
    fun `accepts a balanced tail without a closing blank line`() {
        val payload = "{\"id\":1,\"result\":{}}"
        assertEquals(payload, SseFrames.extractPayload("data: $payload"))
    }

    @Test
    fun `incomplete JSON remains pending`() {
        assertNull(SseFrames.extractPayload("data: {\"id\":1,\n\n"))
        assertNull(SseFrames.extractAnswer("data: {\"id\":1,\"result\":\n\n"))
    }

    @Test
    fun `returns the first complete frame when several arrive together`() {
        val first = "{\"id\":1,\"result\":{\"n\":1}}"
        val second = "{\"id\":2,\"result\":{\"n\":2}}"
        assertEquals(first, SseFrames.extractPayload("data: $first\n\ndata: $second\n\n"))
    }

    @Test
    fun `braces and escaped quotes inside strings do not close the frame`() {
        val payload = """{"id":1,"result":{"text":"} { \" still string"}}"""
        assertEquals(payload, SseFrames.extractPayload("data: $payload\n\n"))
        assertTrue(SseFrames.isBalanced(payload))
    }

    @Test
    fun `parses a large screenshot payload without a trailing newline`() {
        val payload = "{\"id\":1,\"result\":{\"image\":\"${"x".repeat(256 * 1024)}\"}}"
        assertEquals(payload, SseFrames.extractPayload("event: message\ndata: $payload"))
    }
}
