package com.autojs6.studio

import com.autojs6.studio.bridge.McpClient
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 跨设备切换时，旧地址的在途响应不得覆盖新设备的 MCP session。
 *
 * 回归点：`setUrl()` 必须前移 epoch，否则 `readResponse()` 的
 * `epochAtSend == epoch` 检查仍然成立，旧响应会写回旧 session。
 */
class McpSessionEpochTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun send(ex: HttpExchange, obj: JsonObject, status: Int = 200, session: String? = null) {
        val bytes = obj.toString().toByteArray(Charsets.UTF_8)
        ex.responseHeaders.set("Content-Type", "application/json")
        session?.let { ex.responseHeaders.set("mcp-session-id", it) }
        ex.sendResponseHeaders(status, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    private fun result(ex: HttpExchange, id: JsonPrimitive, session: String?) {
        send(
            ex,
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", id)
                put("result", buildJsonObject { })
            },
            session = session
        )
    }

    @Test
    fun `late response from previous device cannot overwrite the new session`() = runBlocking {
        val oldRequestSeen = CountDownLatch(1)
        val releaseOldResponse = CountDownLatch(1)
        val newSessionSeenByServer = AtomicReference<String?>(null)

        val oldServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool()
        }
        oldServer.createContext("/mcp") { ex ->
            try {
                val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
                val req = json.parseToJsonElement(body).jsonObject
                val method = (req["method"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val id = (req["id"] as? JsonPrimitive) ?: JsonPrimitive(1)
                when (method) {
                    "initialize" -> result(ex, id, "sess-old")
                    "notifications/initialized" -> ex.sendResponseHeaders(202, -1)
                    "tools/call" -> {
                        oldRequestSeen.countDown()
                        // 保持响应在途，模拟设备 A 的慢响应。
                        releaseOldResponse.await(10, TimeUnit.SECONDS)
                        result(ex, id, "sess-old-late")
                    }
                    else -> result(ex, id, null)
                }
            } catch (_: Exception) {
                runCatching { ex.sendResponseHeaders(500, -1) }
            } finally {
                ex.close()
            }
        }
        oldServer.start()

        val newServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool()
        }
        newServer.createContext("/mcp") { ex ->
            try {
                val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
                val req = json.parseToJsonElement(body).jsonObject
                val method = (req["method"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val id = (req["id"] as? JsonPrimitive) ?: JsonPrimitive(1)
                when (method) {
                    "initialize" -> result(ex, id, "sess-new")
                    "notifications/initialized" -> ex.sendResponseHeaders(202, -1)
                    "tools/call" -> {
                        newSessionSeenByServer.set(ex.requestHeaders.getFirst("mcp-session-id"))
                        result(ex, id, null)
                    }
                    else -> result(ex, id, null)
                }
            } catch (_: Exception) {
                runCatching { ex.sendResponseHeaders(500, -1) }
            } finally {
                ex.close()
            }
        }
        newServer.start()

        val http = HttpClient(CIO) { install(HttpTimeout) }
        try {
            val client = McpClient(http)
            val oldEndpoint = "http://127.0.0.1:${oldServer.address.port}/mcp"
            val newEndpoint = "http://127.0.0.1:${newServer.address.port}/mcp"

            client.setUrl(oldEndpoint)
            client.initialize()

            val inFlight = launch(Dispatchers.IO) {
                runCatching { client.callTool("slow_tool") }
            }
            assertTrue(oldRequestSeen.await(5, TimeUnit.SECONDS), "旧设备的请求应已发出")

            // 切到新设备并完成握手，然后才释放旧设备的迟到响应。
            client.setUrl(newEndpoint)
            client.initialize()
            releaseOldResponse.countDown()
            inFlight.join()

            // 新设备的下一次请求必须携带新 session，而不是旧设备迟到响应里的 sess-old-late。
            client.callTool("next_tool")
            assertEquals(
                "sess-new",
                newSessionSeenByServer.get(),
                "旧设备迟到响应不得覆盖新设备的 mcp-session-id"
            )
        } finally {
            releaseOldResponse.countDown()
            http.close()
            oldServer.stop(0)
            newServer.stop(0)
        }
    }
}
