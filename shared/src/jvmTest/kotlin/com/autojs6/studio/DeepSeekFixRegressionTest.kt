package com.autojs6.studio

import com.autojs6.studio.audit.AuditController
import com.autojs6.studio.audit.AuditStatus
import com.autojs6.studio.bridge.McpClient
import com.autojs6.studio.bridge.parseScriptRunOutcome
import com.autojs6.studio.diagnose.lintScriptOrNull
import com.autojs6.studio.importer.ScriptImporter
import com.autojs6.studio.model.MemoryProjectStorage
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.platform.Platform
import com.autojs6.studio.recorder.RecEvent
import com.autojs6.studio.recorder.RecorderController
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.cancelProjectScopedWork
import com.autojs6.studio.ui.executeRegisteredScript
import com.autojs6.studio.ui.importDeviceSample
import com.autojs6.studio.ui.loadDeviceSamples
import com.autojs6.studio.ui.loadRegisteredScripts
import com.autojs6.studio.ui.updateBridgeUrl
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 锁住审查修复项的回归测试，防止后续改动把已修好的 bug 改回去。
 */
class DeepSeekFixRegressionTest {

    private class MemPlatform : Platform {
        override val name = "test"
        override val supportsFileDialogs = false
        val files = mutableMapOf<String, String>()
        val writtenFiles = mutableListOf<String>()
        override fun readTextFile(path: String): String? = files[path]
        override fun writeTextFile(path: String, content: String): Boolean {
            files[path] = content
            writtenFiles += path
            return true
        }
        override suspend fun saveTextAs(suggestedName: String, content: String, mimeType: String): String? = null
        override suspend fun openTextFile(extensions: List<String>): Pair<String, String>? = null
        override fun copyToClipboard(text: String) {}
        override fun setWindowTitle(title: String) {}
    }

    private fun rules(src: String): List<String> = assertNotNull(lintScriptOrNull(src)).map { it.ruleId }

    private fun codeOf(p: com.autojs6.studio.model.Project): String =
        com.autojs6.studio.catalog.CodeGen.code(p, markers = false)

    @Test
    fun continueIsNotALoopExit() {
        assertTrue("lint_endless_loop" in rules("while(true) { continue; }"))
        assertTrue("lint_endless_loop" in rules("for (;;) { if (x) continue; }"))
        assertTrue("lint_endless_loop" in rules("while(true) { for (let i=0;i<3;i++) { break; } }"))
        assertTrue("lint_endless_loop" !in rules("while(true) { if (x) break; }"))
        assertTrue("lint_endless_loop" !in rules("outer: while(true) { inner: while(true) { break outer; } }"))
        assertTrue("lint_endless_loop" in rules("while(true) { inner: for (let i=0;i<3;i++) { break inner; } }"))
        assertTrue("lint_endless_loop" !in rules("while(true) { return; }"))
    }

    @Test
    fun importerDoesNotSplitStatementsInsideComments() {
        val imp = ScriptImporter.import("let a = 1; // note; toast('pwn')", "c")
        val js = codeOf(imp.project)
        assertTrue(
            js.lines().none { it.trimStart().startsWith("toast('pwn')") },
            "注释中的 toast 被拆成了可执行代码：\n$js"
        )
        assertTrue(imp.rawCount >= 1)
    }

    @Test
    fun forOfConstStaysRawWhileLetConverts() {
        assertEquals(0, ScriptImporter.import("for (let item of [1,2]) { log(item); }", "let").rawCount)
        assertTrue(ScriptImporter.import("for (const item of [1,2]) { log(item); }", "const").rawCount >= 1)
    }

    @Test
    fun recorderInputFallbackNeverAppendsToAllInputs() {
        val http = HttpClient(CIO)
        try {
            val rec = RecorderController(McpClient(http)) {}
            val blocks = rec.blocksFor(listOf(RecEvent(type = "input", x = 320, y = 640, text = "hello123")), 0)
            assertEquals(1, blocks.size)
            val code = blocks[0].params["code"]?.asText().orEmpty()
            assertFalse(Regex("""\binput\s*\(""").containsMatchIn(code), "不允许退回全局 input(text)：\n$code")
            assertTrue("click(320, 640)" in code, "应先点击原坐标聚焦：\n$code")
            assertTrue("focused(true)" in code && "_et.setText(\"hello123\")" in code, "只写聚焦的输入框：\n$code")
        } finally {
            http.close()
        }
    }

    @Test
    fun scriptRunOutcomeLogSummaryKeepsRawTextAndException() {
        assertEquals("toast 已执行完成", parseScriptRunOutcome("toast 已执行完成").logSummary)
        val errObj = buildJsonObject {
            put("status", "error")
            put("exception", buildJsonObject { put("message", "JavaScriptException: boom") })
        }.toString()
        val err = parseScriptRunOutcome(errObj)
        assertTrue(err.isError)
        assertEquals("JavaScriptException: boom", err.logSummary)
        val entries = buildJsonObject {
            put("status", "finished")
            put("console", JsonArray(listOf(buildJsonObject { put("message", "step 1 ok") })))
        }.toString()
        assertEquals("step 1 ok", parseScriptRunOutcome(entries).logSummary)
    }

    @Test
    fun kitRegexAuditRowsDoNotOfferOverwritingExactFixes() = runBlocking {
        val server = startMcpServer { method, params, _ ->
            if (method == "tools/call" && (params["name"] as? JsonPrimitive)?.contentOrNull == "ui_find") {
                toolEnvelope("""{"count":2,"returned":2,"nodes":[{"text":"订单123"},{"text":"订单456"}]}""")
            } else {
                envelope("{}")
            }
        }
        val http = HttpClient(CIO)
        try {
            val client = McpClient(http).apply { setUrl(server.url) }
            val p = Samples.emptyProject().let {
                it.copy(root = it.root.copy(children = mapOf("body" to listOf(
                    newBlock("kitClick", mapOf(
                        "by" to ParamValue.Text("text"),
                        "match" to ParamValue.Text("regex"),
                        "value" to ParamValue.Text("订单\\d+")
                    ))
                ))))
            }
            val rowsSeen = mutableListOf<List<com.autojs6.studio.audit.AuditRow>>()
            val audit = AuditController(client) { rows, _ -> rowsSeen += rows }
            val collected = audit.collect(p)
            assertEquals(1, collected.size)
            assertTrue(collected[0].isKitRegex)
            assertTrue(collected[0].queryValue.contains(".*"))
            audit.run(p)
            val finalRow = rowsSeen.last().single()
            assertEquals(AuditStatus.MULTIPLE, finalRow.status)
            assertNull(finalRow.fix, "Kit 正则行不应给出覆盖成正则外的精确选择器 fix")
        } finally {
            http.close()
            server.stop()
        }
    }

    @Test
    fun freshLaunchDoesNotSeedBuiltinLanIps() = runBlocking {
        val platform = MemPlatform()
        val state = StudioState(platform, MemoryProjectStorage(), CIO)
        try {
            state.init()
            assertTrue(state.bridgeUrl.isBlank(), "默认桥接地址应为空，实际=${state.bridgeUrl}")
            assertTrue(state.repo.current.bridge.devices.isEmpty(), "不应预置作者内网 AutoJs6 地址")
            assertTrue(state.repo.current.bridge.proxyPinDevices.isEmpty(), "不应预置作者内网 ProxyPin 地址")
            assertFalse(state.proxyPinUrl.contains("192.168."), "proxyPinUrl 不应指向作者内网")
            delay(300)
            assertFalse(platform.files.values.any { it.contains("192.168.1.6") || it.contains("192.168.1.17") })
        } finally {
            state.dispose()
        }
    }

    @Test
    fun userOwnPresetTokensFileStillSuppliesPresetDevices() {
        val platform = MemPlatform()
        platform.files[com.autojs6.studio.config.PresetTokens.PATH] = """
            {
              "http://10.20.30.40:9637/mcp": "user-auto-token",
              "http://10.20.30.41:9127/mcp": "user-proxy-token"
            }
        """.trimIndent()
        val state = StudioState(platform, MemoryProjectStorage(), CIO)
        try {
            state.init()
            assertTrue(state.repo.current.bridge.devices.any { it.url.contains("10.20.30.40:9637") })
            assertTrue(state.repo.current.bridge.proxyPinDevices.any { it.url.contains("10.20.30.41:9127") })
            assertEquals("http://10.20.30.41:9127/mcp", state.proxyPinUrl)
            assertEquals("user-proxy-token", state.proxyPinToken)
        } finally {
            state.dispose()
        }
    }

    @Test
    fun mcpClientConcurrentSetUrlIsAtomic() {
        val client = McpClient(HttpClient(CIO))
        val start = CountDownLatch(1)
        val threads = (0 until 4).map { idx ->
            Thread {
                start.await()
                val port = 9000 + idx
                repeat(400) { client.setUrl("http://127.0.0.1:$port/mcp") }
            }
        }
        threads.forEach { it.start() }
        start.countDown()
        threads.forEach { it.join(10_000) }
        assertTrue(
            Regex("""http://127\.0\.0\.1:90\d\d/mcp""").matches(client.currentUrl),
            "并发 setUrl 后地址应是完整写入值，实际=${client.currentUrl}"
        )
        assertTrue(client.authMap().isEmpty())
    }

    @Test
    fun agentToolsJobsAreSeparated() = runBlocking {
        val server = startMcpServer { method, params, _ ->
            when {
                method == "tools/call" && (params["name"] as? JsonPrimitive)?.contentOrNull == "script_catalog" -> {
                    Thread.sleep(600)
                    toolEnvelope("""{"scripts":[{"path":"/sdcard/a.js","id":"a"}]}""")
                }
                method == "tools/call" && (params["name"] as? JsonPrimitive)?.contentOrNull == "script_registered_run" -> {
                    Thread.sleep(200)
                    toolEnvelope("""{"status":"finished","console":[{"message":"ran-ok"}]}""")
                }
                method == "resources/list" -> {
                    Thread.sleep(500)
                    envelope("""{"resources":[{"uri":"autojs6://samples/demo.js","name":"demo"}]}""")
                }
                method == "resources/read" -> {
                    Thread.sleep(400)
                    envelope("""{"contents":[{"uri":"autojs6://samples/demo.js","text":"toast('demo');"}]}""")
                }
                else -> envelope("{}")
            }
        }
        val state = StudioState(MemPlatform(), MemoryProjectStorage(), CIO)
        try {
            state.init()
            state.updateBridgeUrl(server.url)
            state.deviceStatusLevel = "ok"

            state.loadRegisteredScripts()
            delay(60)
            assertTrue(state.agentTools.registeredScriptsLoading)
            state.executeRegisteredScript(com.autojs6.studio.bridge.RegisteredAgentScript(id = "a", path = "/sdcard/a.js"), "{}")
            delay(80)
            assertTrue(state.agentTools.registeredScriptRunning)
            assertTrue(state.agentTools.registeredScriptsLoading, "运行已登记脚本不应取消目录拉取任务")

            state.loadDeviceSamples()
            delay(60)
            assertTrue(state.agentTools.deviceSamplesLoading)
            val item = com.autojs6.studio.bridge.McpResourceItem(uri = "autojs6://samples/demo.js", name = "demo")
            state.importDeviceSample(item)
            delay(80)
            assertTrue(state.agentTools.deviceSamplesLoading, "导入示例不应取消示例列表刷新任务")

            state.cancelProjectScopedWork()
            delay(50)
            assertFalse(state.agentTools.registeredScriptsLoading)
            assertFalse(state.agentTools.registeredScriptRunning)
            assertFalse(state.agentTools.deviceSamplesLoading)
            assertFalse(state.agentTools.sampleImporting)
        } finally {
            state.dispose()
            server.stop()
        }
    }

    // ---- local HTTP MCP test server helpers ----

    private class MiniMcpServer(val server: HttpServer) {
        val url: String get() = "http://127.0.0.1:${server.address.port}/mcp"
        fun stop() = server.stop(0)
    }

    private fun envelope(resultJson: String): Pair<String, String?> =
        """{"jsonrpc":"2.0","id":1,"result":$resultJson}""" to null

    private fun toolEnvelope(textOrJson: String): Pair<String, String?> {
        val parsed = runCatching { Json.parseToJsonElement(textOrJson) }.getOrNull()
        val structuredPart = if (parsed is JsonObject) """, "structuredContent": $textOrJson""" else ""
        val escaped = JsonPrimitive(textOrJson).toString()
        return envelope("""{"content":[{"type":"text","text":$escaped}]$structuredPart}""")
    }

    private fun startMcpServer(handler: (String, JsonObject, HttpExchange) -> Pair<String, String?>): MiniMcpServer {
        val json = Json { ignoreUnknownKeys = true }
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        srv.executor = Executors.newCachedThreadPool()
        srv.createContext("/mcp") { ex ->
            try {
                val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
                val req = json.parseToJsonElement(body).jsonObject
                val method = (req["method"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val id = (req["id"] as? JsonPrimitive)?.contentOrNull ?: "1"
                if (method == "notifications/initialized") {
                    ex.sendResponseHeaders(202, -1)
                    ex.close()
                    return@createContext
                }
                val params = req["params"] as? JsonObject ?: buildJsonObject {}
                val (rawPayload, session) = handler(method, params, ex)
                val payload = if (rawPayload.contains("\"jsonrpc\"")) {
                    rawPayload.replace("\"id\":1", "\"id\":$id")
                } else {
                    """{"jsonrpc":"2.0","id":$id,"result":$rawPayload}"""
                }
                val bytes = payload.toByteArray(Charsets.UTF_8)
                ex.responseHeaders.set("Content-Type", "application/json")
                if (method == "initialize") ex.responseHeaders.set("mcp-session-id", session ?: "s1")
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            } catch (e: Exception) {
                runCatching { ex.sendResponseHeaders(500, -1) }
            } finally {
                ex.close()
            }
        }
        srv.start()
        return MiniMcpServer(srv)
    }
}
