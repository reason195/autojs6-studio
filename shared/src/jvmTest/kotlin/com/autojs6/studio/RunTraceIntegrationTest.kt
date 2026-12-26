package com.autojs6.studio

import com.autojs6.studio.model.MemoryProjectStorage
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.platform.HeadlessPlatform
import com.autojs6.studio.platform.Platform
import com.autojs6.studio.runtime.RunHistoryStore
import com.autojs6.studio.runtime.RunTrace
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.runOnDevice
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
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 端到端：进度标记 → 画布高亮/耗时 → 报错行号 → 失败现场 → 运行历史。
 * 用本地假 MCP 服务回放 console_tail 与 script_run，不依赖真机。
 */
class RunTraceIntegrationTest {
    private class Files : Platform by HeadlessPlatform {
        val files = mutableMapOf<String, String>()
        override fun readTextFile(path: String) = files[path]
        override fun writeTextFile(path: String, content: String): Boolean {
            files[path] = content
            return true
        }
    }

    @Test fun traceDrivesProgressFailureSceneAndHistory() = runBlocking(Dispatchers.Main) {
        val logBlock = newBlock("log", mapOf("text" to ParamValue.Text("hello")))
        val toastBlock = newBlock("toast", mapOf("text" to ParamValue.Text("done")))
        val project = Project(
            name = "调试",
            root = Project.rootBlock().copy(children = mapOf("body" to listOf(logBlock, toastBlock))),
            createdAt = 55
        )

        val executor = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = executor
        server.createContext("/mcp") { ex ->
            ex.use {
                val req = Json.parseToJsonElement(ex.requestBody.readBytes().decodeToString()).jsonObject
                val params = req["params"]?.jsonObject
                val tool = params?.get("name")?.jsonPrimitive?.content
                val args = params?.get("arguments")?.jsonObject
                val response = when (tool) {
                    "console_tail" -> buildString {
                        append("""{"entries":[""")
                        append("""{"id":1,"level":"info","message":"${RunTrace.PREFIX}${logBlock.id}|1000"},""")
                        append("""{"id":2,"level":"info","message":"${RunTrace.PREFIX}${toastBlock.id}|1400"},""")
                        append("""{"id":3,"level":"info","message":"hello"}""")
                        append("""],"nextSinceId":3,"latestId":3}""")
                    }
                    "script_run" -> {
                        val source = args?.get("source")?.jsonPrimitive?.content.orEmpty()
                        val line = source.lines().indexOfFirst { it.contains("toast(") } + 1
                        """{"status":"error","exception":{"message":"boom","line":$line}}"""
                    }
                    "script_list" -> """{"executions":[]}"""
                    else -> "{}"
                }
                val result = if (tool == null) "{}" else
                    """{"isError":false,"content":[{"type":"text","text":${JsonPrimitive(response)}}]}"""
                val data = """{"jsonrpc":"2.0","id":${req["id"] ?: 1},"result":$result}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.responseHeaders.add("Mcp-Session-Id", "trace-session")
                ex.sendResponseHeaders(200, data.size.toLong())
                ex.responseBody.write(data)
            }
        }
        server.start()
        val platform = Files()
        val state = StudioState(platform, MemoryProjectStorage(), CIO)
        try {
            state.repo.setProjectDirect(project)
            state.bridgeUrl = "http://127.0.0.1:${server.address.port}/mcp"
            state.runOnDevice()
            withTimeout(15_000) {
                while (state.running) delay(20)
            }

            // 进度：两块都有回报，第一块耗时按时间戳差算出
            assertEquals(2, state.runStepCount)
            assertEquals(logBlock.id, state.runTimings.firstOrNull()?.blockId)
            assertEquals(400L, state.runTimings.firstOrNull()?.ms)
            assertNull(state.runTraceBlockId)

            // 失败现场：异常行号反查到第二块
            assertEquals(toastBlock.id, state.runFailedBlockId)
            assertTrue(state.runFailedBlockLabel.isNotEmpty())
            assertTrue(state.runFailureText.orEmpty().contains("boom"))

            // 历史：状态、失败积木、进度标记不进日志面板
            val record = state.runHistory.first()
            assertEquals("error", record.status)
            assertEquals(toastBlock.id, record.failedBlockId)
            assertEquals(2, record.steps)
            assertTrue(state.deviceLog.any { it.msg == "hello" })
            assertTrue(state.deviceLog.none { RunTrace.isTrace(it.msg) })
            assertNotNull(platform.files[RunHistoryStore.PATH])
            assertTrue(platform.files.getValue(RunHistoryStore.PATH).contains(toastBlock.id))
            assertFalse(state.running)
        } finally {
            state.dispose()
            server.stop(0)
            executor.shutdownNow()
        }
    }
}
