package com.autojs6.studio

import com.autojs6.studio.model.MemoryProjectStorage
import com.autojs6.studio.platform.HeadlessPlatform
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.runOnDevice
import com.autojs6.studio.ui.stopPending
import com.autojs6.studio.ui.stopRun
import com.sun.net.httpserver.HttpServer
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScopedRunStopTest {
    /** script_run 还在等待回包，此时不能拿同机其他脚本的 ID，也不能用全停兜底。 */
    @Test fun retryAfterMissingIdAndRejectedStopStaysOnThisExecution() = runBlocking(Dispatchers.Main) {
        val executor = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = executor
        val calls = CopyOnWriteArrayList<String>()
        val stops = CopyOnWriteArrayList<String>()
        val name = AtomicReference<String>()
        val release = CountDownLatch(1)
        server.createContext("/mcp") { ex ->
            ex.use {
                val req = Json.parseToJsonElement(ex.requestBody.readBytes().decodeToString()).jsonObject
                val params = req["params"]?.jsonObject
                val tool = params?.get("name")?.jsonPrimitive?.content
                val args = params?.get("arguments")?.jsonObject
                if (tool != null) calls += tool
                val response = when (tool) {
                    "script_run" -> {
                        name.set(args!!.getValue("name").jsonPrimitive.content)
                        release.await(15, TimeUnit.SECONDS)
                        """{"status":"finished"}"""
                    }
                    "script_list" -> {
                        val match = if (calls.count { it == tool } == 1) ""
                            else """,{"executionId":41,"name":${JsonPrimitive(name.get())}}"""
                        """{"executions":[{"executionId":99,"name":"unrelated"}$match]}"""
                    }
                    "script_stop" -> {
                        stops += args!!.getValue("executionId").jsonPrimitive.content
                        if (stops.size == 1) "rejected" else "ok"
                    }
                    else -> "{}"
                }
                val result = if (tool == null) "{}" else
                    """{"isError":${response == "rejected"},"content":[{"type":"text","text":${JsonPrimitive(response)}}]}"""
                val data = """{"jsonrpc":"2.0","id":${req["id"] ?: 1},"result":$result}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.responseHeaders.add("Mcp-Session-Id", "test-session")
                ex.sendResponseHeaders(200, data.size.toLong())
                ex.responseBody.write(data)
            }
        }
        server.start()
        val state = StudioState(HeadlessPlatform, MemoryProjectStorage(), CIO)
        try {
            state.bridgeUrl = "http://127.0.0.1:${server.address.port}/mcp"
            state.stopRun()
            assertFalse(state.stopPending)
            // 在发起任何网络请求前立即停止，必须真正撤销下发。
            state.runOnDevice()
            state.stopRun()
            state.runJob!!.join()
            assertFalse(state.running)
            assertEquals("已取消下发", state.runStatus)
            assertTrue(calls.isEmpty())
            state.runOnDevice()
            withTimeout(10_000) {
                while (name.get() == null) delay(10)
                repeat(3) { attempt ->
                    state.stopRun()
                    state.stopRun()
                    while (state.stopPending) delay(10)
                    if (attempt < 2) assertTrue(state.running)
                }
                state.runJob!!.join()
            }
            assertFalse(state.running)
            assertEquals("cancelled", state.lastRun?.status)
            assertEquals(listOf("41", "41"), stops.toList())
            assertEquals(3, calls.count { it == "script_list" })
            assertFalse("script_stop_all" in calls)
        } finally {
            release.countDown()
            state.dispose()
            server.stop(0)
            executor.shutdownNow()
        }
    }
}
