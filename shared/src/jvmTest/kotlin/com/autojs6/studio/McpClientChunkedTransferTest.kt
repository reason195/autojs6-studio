package com.autojs6.studio

import com.autojs6.studio.bridge.BRIDGE_SAFE_CHUNK_BYTES
import com.autojs6.studio.bridge.McpClient
import com.autojs6.studio.bridge.estimateJsonStringBytes
import com.autojs6.studio.bridge.splitTextForBridgeBudget
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class McpClientChunkedTransferTest {

    @Test
    fun `splitTextForBridgeBudget preserves exact content and stays below Binder byte budget`() {
        val line = "console.log(\"京东9.9包邮\\n测试😀\");\n"
        val bigScript = buildString {
            repeat(3200) { append(line) }
        }
        assertTrue(estimateJsonStringBytes(bigScript) > 98_304, "测试脚本编码后应超过 96 KiB Binder 预算")

        val chunks = splitTextForBridgeBudget(bigScript, BRIDGE_SAFE_CHUNK_BYTES)
        assertTrue(chunks.size >= 3, "超过 100 KB 的脚本应拆分为多个安全分片，实际：${chunks.size}")
        assertEquals(bigScript, chunks.joinToString(""), "拼接分片后必须 100% 无损还原原始源码")
        chunks.forEachIndexed { idx, chunk ->
            val encBytes = estimateJsonStringBytes(chunk)
            assertTrue(encBytes <= BRIDGE_SAFE_CHUNK_BYTES, "第 $idx 片编码字节($encBytes)超出安全阈值")
            // 确认没在代理对中间截断
            assertTrue(!chunk.last().isHighSurrogate(), "第 $idx 片末尾不得残留孤立高代理字符")
            assertTrue(!chunk.first().isLowSurrogate(), "第 $idx 片开头不得残留孤立低代理字符")
        }
    }

    @Test
    fun `runScript automatically chunks oversized script and executes via script_run_file under 96KiB`(): Unit = runBlocking {
        val line = "log(\"京东特价任务步骤测试_中文内容_1234567890\");\n"
        val bigScript = buildString { repeat(2200) { append(line) } }
        assertTrue(estimateJsonStringBytes(bigScript) > 98_304)

        val toolCalls = mutableListOf<String>()
        val writtenParts = LinkedHashMap<String, String>()
        var executedFilePath = ""
        var maxRequestBytes = 0

        val server = com.sun.net.httpserver.HttpServer.create(
            InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0
        )
        server.createContext("/mcp") { ex ->
            val reqBytes = ex.requestBody.readBytes()
            maxRequestBytes = maxOf(maxRequestBytes, reqBytes.size)
            val reqText = reqBytes.decodeToString()
            val reqJson = Json.parseToJsonElement(reqText).jsonObject
            val id = reqJson["id"]?.jsonPrimitive?.contentOrNull ?: "1"
            val method = reqJson["method"]?.jsonPrimitive?.contentOrNull.orEmpty()

            val respJson = when (method) {
                "initialize" -> """{"jsonrpc":"2.0","id":$id,"result":{"protocolVersion":"2025-03-26","capabilities":{},"serverInfo":{"name":"test-autojs6","version":"1.3.1"}}}"""
                "notifications/initialized" -> """{"jsonrpc":"2.0","result":{}}"""
                "tools/call" -> {
                    // 模拟真机严格 96 KiB (98304B) Binder 限制
                    if (reqBytes.size > 98_304) {
                        """{"jsonrpc":"2.0","id":$id,"result":{"isError":true,"content":[{"type":"text","text":"LIMIT_EXCEEDED: the encoded bridge request exceeds the negotiated 98304 byte budget"}]}}"""
                    } else {
                        val params = reqJson["params"]!!.jsonObject
                        val toolName = params["name"]!!.jsonPrimitive.content
                        val args = params["arguments"]!!.jsonObject
                        toolCalls += toolName
                        when (toolName) {
                            "files_write" -> {
                                val p = args["path"]!!.jsonPrimitive.content
                                val c = args["content"]!!.jsonPrimitive.content
                                writtenParts[p] = c
                                """{"jsonrpc":"2.0","id":$id,"result":{"content":[{"type":"text","text":"{\"path\":\"$p\",\"bytes\":${c.length}}"}]}}"""
                            }
                            "script_run" -> {
                                """{"jsonrpc":"2.0","id":$id,"result":{"content":[{"type":"text","text":"{\"status\":\"finished\",\"merged\":true}"}]}}"""
                            }
                            "script_run_file" -> {
                                executedFilePath = args["path"]!!.jsonPrimitive.content
                                """{"jsonrpc":"2.0","id":$id,"result":{"content":[{"type":"text","text":"{\"status\":\"finished\",\"path\":\"$executedFilePath\"}"}]}}"""
                            }
                            else -> """{"jsonrpc":"2.0","id":$id,"result":{"content":[{"type":"text","text":"ok"}]}}"""
                        }
                    }
                }
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
            val bytes = respJson.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
            ex.responseHeaders.add("Mcp-Session-Id", "sess-test-1")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        val http = HttpClient(CIO)
        try {
            val client = McpClient(http)
            client.setUrl("http://127.0.0.1:${server.address.port}/mcp")
            val result = client.runScript(bigScript, "京东9.9包邮-控件修复版")

            assertTrue(result.contains("finished"), result)
            assertTrue(maxRequestBytes < 98_304, "每次 MCP 请求体必须严格小于 98304 字节，实际最大：$maxRequestBytes")
            assertTrue(toolCalls.count { it == "files_write" } >= 3, "应拆分成多个 files_write 分片：$toolCalls")
            assertEquals("script_run_file", toolCalls.last(), "最终应通过 script_run_file 运行拼装后的完整脚本：$toolCalls")
            assertTrue(executedFilePath.startsWith(".studio_tmp/") && executedFilePath.endsWith(".js"), executedFilePath)
            assertEquals(bigScript, writtenParts.values.joinToString(""), "服务端收到的分片合集应与原脚本逐字一致")
        } finally {
            http.close()
            server.stop(0)
        }
    }
}
