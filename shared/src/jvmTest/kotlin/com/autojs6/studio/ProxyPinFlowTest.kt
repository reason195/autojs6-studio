package com.autojs6.studio

import com.autojs6.studio.bridge.DualMcpGateway
import com.autojs6.studio.bridge.McpErrorKind
import com.autojs6.studio.bridge.McpGatewayResponse
import com.autojs6.studio.bridge.McpServerId
import com.autojs6.studio.bridge.ProxyPinBridge
import com.autojs6.studio.bridge.ProxyPinFlow
import com.autojs6.studio.security.Redaction
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * ProxyPin 抓包解析与重试策略回归：
 * 请求体绝不误取响应体、脱敏占位符不进入脚本、详情只在旧版 flowId 参数错误时才重试。
 */
class ProxyPinFlowTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun `request body never falls back to response body`() {
        val detail = json.parseToJsonElement(
            """{"id":"f1","request":{"body":{"available":true,"text":"{\"a\":1}"}},"response":{"body":{"available":true,"text":"RESP_SECRET"}}}"""
        )
        assertEquals("{\"a\":1}", ProxyPinFlow.requestBody(detail))

        val responseOnly = json.parseToJsonElement(
            """{"id":"f2","request":{"body":{"available":false}},"response":{"body":{"text":"RESP_SECRET"}}}"""
        )
        assertNull(ProxyPinFlow.requestBody(responseOnly), "没有请求体时不能退回响应体")
    }

    @Test
    fun `binary request body is ignored`() {
        val detail = json.parseToJsonElement(
            """{"request":{"body":{"available":true,"binary":true,"text":"AAECAw=="}}}"""
        )
        assertNull(ProxyPinFlow.requestBody(detail))
    }

    @Test
    fun `sanitize drops redacted and truncated fields`() {
        val body = """{"token":"***redacted***","keep":"ok","nested":{"authorization":"[REDACTED]","id":"42"}}"""
        val safe = ProxyPinFlow.sanitizeBody(body)
        assertTrue(safe != null)
        val obj = json.parseToJsonElement(safe!!).jsonObject
        assertFalse(obj.containsKey("token"), "已脱敏字段应被剔除: $safe")
        val nested = obj["nested"].toString()
        assertFalse(nested.contains("authorization"), "嵌套对象里的脱敏字段应被剔除: $safe")
        assertTrue(nested.contains("\"id\":\"42\""), "嵌套对象里的普通字段应保留: $safe")
        assertEquals("ok", (obj["keep"] as JsonPrimitive).content)

        assertNull(ProxyPinFlow.sanitizeBody("not json token=[REDACTED]"), "非 JSON 且带占位符时应拒绝")
        assertNull(ProxyPinFlow.sanitizeBody("{\"a\":1 ...[TRUNCATED:999chars]"), "被截断的 JSON 不应进入脚本")
        assertEquals("{\"a\":1}", ProxyPinFlow.sanitizeBody("{\"a\":1}"), "正常 JSON 原样返回")
    }

    @Test
    fun `merge edits keeps untouched fields types and nesting`() {
        val raw = """{"taskId":"t1","count":3,"flag":true,"nested":{"a":1},"drop":"x"}"""
        val original = mapOf("taskId" to "t1", "count" to "3", "flag" to "true", "drop" to "x")
        val merged = ProxyPinFlow.mergeEdits(
            raw,
            mapOf("taskId" to "t2", "count" to "7", "flag" to "false", "drop" to ""),
            original
        )
        val out = json.parseToJsonElement(merged!!).jsonObject
        assertEquals("t2", (out["taskId"] as JsonPrimitive).content)
        assertEquals("7", out["count"].toString(), "数字字段被编辑后仍应是数字")
        assertEquals("false", out["flag"].toString(), "布尔字段被编辑后仍应是布尔")
        assertFalse(out.containsKey("drop"), "空值表示删除字段")
        assertEquals("{\"a\":1}", out["nested"].toString(), "未编辑的嵌套对象应原样保留")

        val unchanged = ProxyPinFlow.mergeEdits(raw, mapOf("count" to "3"), original)
        assertEquals("3", json.parseToJsonElement(unchanged!!).jsonObject["count"].toString())
        assertNull(ProxyPinFlow.mergeEdits("not json", mapOf("a" to "b")), "非 JSON 正文不能伪造参数")
        assertEquals(raw, ProxyPinFlow.mergeEdits(raw, emptyMap()), "无编辑时保留完整正文")
    }

    @Test
    fun `request params exclude redacted values and non strings`() {
        val detail = json.parseToJsonElement(
            """{"request":{"body":{"text":"{\"taskId\":\"t1\",\"count\":3,\"token\":\"[REDACTED]\"}"}}}"""
        )
        val params = ProxyPinFlow.requestParams(detail)
        assertEquals("t1", params["taskId"])
        assertFalse(params.containsKey("token"), "脱敏参数不应出现在请求积木里: $params")
        assertFalse(params.containsKey("count"), "非字符串参数保持原行为不提取")
    }

    @Test
    fun `detail retried only for legacy flowId argument errors`() {
        val http = HttpClient(CIO)
        try {
            val bridge = ProxyPinBridge(http)
            fun resp(kind: McpErrorKind?, message: String) = McpGatewayResponse(
                ok = false,
                degraded = false,
                serverId = McpServerId.PROXYPIN,
                method = "tools/call",
                latencyMs = 1,
                errorKind = kind,
                errorMessage = message
            )
            assertTrue(bridge.shouldRetryWithFlowId(resp(McpErrorKind.TOOL_EXECUTION_ERROR, "Missing required argument: flowId")))
            assertTrue(bridge.shouldRetryWithFlowId(resp(McpErrorKind.TOOL_EXECUTION_ERROR, "Invalid argument: flowId")))
            assertFalse(bridge.shouldRetryWithFlowId(resp(McpErrorKind.TOOL_EXECUTION_ERROR, "flow not found: 123")), "业务 404 不应重试")
            assertFalse(bridge.shouldRetryWithFlowId(resp(McpErrorKind.TOOL_EXECUTION_ERROR, "Flow flowId=abc not found")), "消息里带 flowId 不代表是参数错误")
            assertTrue(bridge.shouldRetryWithFlowId(resp(McpErrorKind.TOOL_EXECUTION_ERROR, "Unknown argument: id; use flowId")), "参数名不兼容时应回退")
            assertFalse(bridge.shouldRetryWithFlowId(resp(McpErrorKind.TIMEOUT_ERROR, "flowId timeout")), "超时不应重试")
            assertFalse(bridge.shouldRetryWithFlowId(resp(McpErrorKind.SSRF_BLOCKED, "flowId blocked")), "SSRF 拦截不应重试")
            assertFalse(bridge.shouldRetryWithFlowId(resp(null, "401 Unauthorized")), "鉴权失败不应重试")
        } finally {
            http.close()
        }
    }

    @Test
    fun `gateway keeps long detail body when ProxyPin redaction override is used`() {
        val body = buildString {
            append("{\"token\":\"abc123secret\",\"data\":\"")
            repeat(6_000) { append('x') }
            append("\",\"taskId\":\"t1\"}")
        }
        val payload = buildJsonObject {
            put("request", buildJsonObject { put("body", buildJsonObject { put("text", body) }) })
        }
        val defaultResp = DualMcpGateway.finalizeMcpRpcResponse(
            serverId = McpServerId.PROXYPIN,
            method = "tools/call",
            latencyMs = 1,
            optional = false,
            rawPayload = payload
        )
        assertTrue(defaultResp.data.toString().contains("[TRUNCATED"), "默认上限应截断 6KB 正文")

        val longResp = DualMcpGateway.finalizeMcpRpcResponse(
            serverId = McpServerId.PROXYPIN,
            method = "tools/call",
            latencyMs = 1,
            optional = false,
            rawPayload = payload,
            redactionOptions = ProxyPinBridge.PAYLOAD_REDACTION
        )
        val text = longResp.data.toString()
        assertFalse(text.contains("[TRUNCATED"), "20KB 预览不应再被截断")
        assertFalse(text.contains("abc123secret"), "token 仍必须被脱敏")
        assertTrue(text.contains("taskId"), "正文结构应完整: ${text.take(200)}")
    }

    @Test
    fun `redaction is idempotent for already masked payloads`() {
        val payload = buildJsonObject {
            put("Authorization", "Bearer secret-token-1234567890")
            put("body", "pt_key=SECRET; x=1")
        }
        val once = Redaction.redactTrafficPayload(payload)
        assertEquals(1, once.stats.redactedKeyCount)
        assertEquals(1, once.stats.maskedPatternCount)

        val twice = Redaction.redactTrafficPayload(once.redactedPayload)
        assertEquals(0, twice.stats.redactedKeyCount, "二次脱敏不应重复统计敏感键")
        assertEquals(0, twice.stats.maskedPatternCount, "二次脱敏不应重复统计掩码")
    }
}
