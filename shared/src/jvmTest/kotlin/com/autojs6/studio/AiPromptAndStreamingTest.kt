package com.autojs6.studio

import com.autojs6.studio.ai.AiGenMode
import com.autojs6.studio.ai.AiWorkflowRequest
import com.autojs6.studio.ai.LlmClient
import com.autojs6.studio.ai.LlmConfig
import com.autojs6.studio.ai.LlmProviderId
import com.autojs6.studio.ai.LlmStreamProgress
import com.autojs6.studio.ai.WorkflowPromptCatalog
import com.autojs6.studio.ai.completeJsonValidated
import kotlin.test.assertNotNull
import com.autojs6.studio.ai.shouldRetryWithoutResponseFormat
import com.autojs6.studio.catalog.Catalog
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** AI 工作流白名单单一来源校验、OpenAI response_format 降级与 SSE 流式进度测试。 */
class AiPromptAndStreamingTest {

    @Test
    fun workflowPromptWhitelistMatchesCatalogDefinitionsWithoutDrift() {
        val clause = WorkflowPromptCatalog.buildWhitelistClause()
        assertTrue(clause.isNotBlank())
        for (type in WorkflowPromptCatalog.PREFERRED_NATIVE_BLOCK_TYPES) {
            val def = Catalog.byType(type)
            assertTrue(def != null, "白名单积木 $type 必须存在于 Catalog")
            assertTrue(clause.contains(type), "Prompt 白名单应包含 $type")
            if (def.slots.isNotEmpty()) {
                assertTrue(clause.contains("+children"), "容器积木 $type 应标注 +children")
            }
        }
        assertTrue(LlmClient.WORKFLOW_SYSTEM_PROMPT.contains(clause))
    }

    @Test
    fun openAiResponseFormatFallbackHelperMatchesOnlyUnsupportedFormatErrors() {
        assertTrue(shouldRetryWithoutResponseFormat(400, """{"error":"response_format json_object is not supported"}"""))
        assertTrue(shouldRetryWithoutResponseFormat(422, """{"detail":"unsupported response_format"}"""))
        assertFalse(shouldRetryWithoutResponseFormat(401, """{"error":"response_format"}"""))
        assertFalse(shouldRetryWithoutResponseFormat(400, """{"error":"invalid model"}"""))
        assertFalse(shouldRetryWithoutResponseFormat(500, """{"error":"response_format"}"""))
    }

    @Test
    fun openAiClientSendsJsonResponseFormatAndFallsBackWhenRejected() = runBlocking {
        val calls = AtomicInteger(0)
        val bodies = mutableListOf<String>()
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        srv.createContext("/v1/chat/completions") { ex ->
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            bodies += body
            val n = calls.incrementAndGet()
            if (n == 1) {
                val err = """{"error":{"message":"response_format json_object not supported by this model"}}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(400, err.size.toLong())
                ex.responseBody.use { it.write(err) }
            } else {
                val ok = """{"choices":[{"message":{"content":"{\"ok\":true}"}}]}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, ok.size.toLong())
                ex.responseBody.use { it.write(ok) }
            }
        }
        srv.start()
        val http = HttpClient(CIO) { expectSuccess = false }
        try {
            val client = LlmClient(http)
            val (text, model) = client.callOpenAiRawJson(
                pid = LlmProviderId.OPENAI_COMPATIBLE,
                rawBaseUrl = "http://127.0.0.1:${srv.address.port}/v1",
                apiKey = "sk-test-fake",
                model = "test-model",
                allowLocal = true,
                systemPrompt = "return json",
                userPrompt = "ping",
                timeoutMs = 10_000L
            )
            assertEquals("{\"ok\":true}", text)
            assertEquals("test-model", model)
            assertEquals(2, calls.get(), "首次带 response_format 报 400 后应自动去掉并重试一次")
            assertTrue(bodies[0].contains("\"response_format\""), "首次请求应携带 response_format")
            assertFalse(bodies[1].contains("\"response_format\""), "降级重试不应再带 response_format")
        } finally {
            http.close()
            srv.stop(0)
        }
    }

    @Test
    fun openAiWorkflowStreamingEmitsProgressAndAssemblesJson() = runBlocking {
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val receivedStreamFlag = mutableListOf<Boolean>()
        srv.createContext("/v1/chat/completions") { ex ->
            val reqBody = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            receivedStreamFlag += reqBody.contains("\"stream\":true")
            val sse = buildString {
                append("data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"分析控件树…\"}}]}\n\n")
                append("data: {\"choices\":[{\"delta\":{\"content\":\"{\\\"projectName\\\":\\\"流式测试\\\",\"}}]}\n\n")
                append("data: {\"choices\":[{\"delta\":{\"content\":\"\\\"summary\\\":\\\"完成\\\",\\\"steps\\\":[{\\\"type\\\":\\\"autoWait\\\",\\\"title\\\":\\\"等待无障碍\\\"}]}\"}}]}\n\n")
                append("data: [DONE]\n\n")
            }.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
            ex.sendResponseHeaders(200, sse.size.toLong())
            ex.responseBody.use { it.write(sse) }
        }
        srv.start()
        val http = HttpClient(CIO) { expectSuccess = false }
        try {
            val client = LlmClient(http)
            val progressEvents = mutableListOf<LlmStreamProgress>()
            val plan = client.generateWorkflow(
                req = AiWorkflowRequest(
                    prompt = "等待无障碍服务",
                    mode = AiGenMode.CREATE_FULL,
                    provider = LlmProviderId.OPENAI_COMPATIBLE
                ),
                config = LlmConfig(
                    openAiBaseUrl = "http://127.0.0.1:${srv.address.port}/v1",
                    openAiApiKey = "sk-test-fake",
                    openAiModel = "stream-model",
                    allowLocalInference = true
                ),
                onProgress = { progressEvents += it }
            )
            assertEquals(listOf(true), receivedStreamFlag, "传入 onProgress 时应开启 stream:true")
            assertEquals("流式测试", plan.projectName)
            assertEquals(1, plan.steps.size)
            assertEquals("autoWait", plan.steps.first().type)
            assertTrue(progressEvents.isNotEmpty(), "流式接收期间应至少触发一次进度回调")
            assertTrue(progressEvents.last().receivedChars > 20)
        } finally {
            http.close()
            srv.stop(0)
        }
    }

    @Test
    fun completeJsonValidatedStreamsProgressAcrossCopilotAndDiagnosisCalls() = runBlocking {
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        srv.createContext("/v1/chat/completions") { ex ->
            val sse = buildString {
                append("data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"检查积木参数\"}}]}\n\n")
                append("data: {\"choices\":[{\"delta\":{\"content\":\"{\\\"answer\\\":\\\"ok\\\"}\"}}]}\n\n")
                append("data: [DONE]\n\n")
            }.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
            ex.sendResponseHeaders(200, sse.size.toLong())
            ex.responseBody.use { it.write(sse) }
        }
        srv.start()
        val http = HttpClient(CIO) { expectSuccess = false }
        try {
            val client = LlmClient(http)
            val events = mutableListOf<LlmStreamProgress>()
            val parsed = client.completeJsonValidated(
                systemPrompt = "return json",
                userPrompt = "check",
                provider = LlmProviderId.OPENAI_COMPATIBLE,
                config = LlmConfig(
                    openAiBaseUrl = "http://127.0.0.1:${srv.address.port}/v1",
                    openAiApiKey = "sk-test-fake",
                    openAiModel = "copilot-model",
                    allowLocalInference = true
                ),
                onProgress = { events += it }
            ) { reply -> reply.text }
            assertEquals("""{"answer":"ok"}""", parsed)
            assertTrue(events.isNotEmpty(), "completeJsonValidated 应透传流式进度回调")
        } finally {
            http.close()
            srv.stop(0)
        }
    }

    @Test
    fun streamRetriesTransient429BeforeReadingBody() = runBlocking {
        var attempts = 0
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        srv.createContext("/v1/chat/completions") { ex ->
            attempts++
            if (attempts == 1) {
                val err = """{"error":{"message":"too many requests"}}""".toByteArray(Charsets.UTF_8)
                ex.responseHeaders.add("Retry-After", "0")
                ex.sendResponseHeaders(429, err.size.toLong())
                ex.responseBody.use { it.write(err) }
                return@createContext
            }
            val sse = "data: {\"choices\":[{\"delta\":{\"content\":\"{\\\"ok\\\":true}\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"
                .toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
            ex.sendResponseHeaders(200, sse.size.toLong())
            ex.responseBody.use { it.write(sse) }
        }
        srv.start()
        val http = HttpClient(CIO) { expectSuccess = false }
        try {
            val client = LlmClient(http)
            val reply = client.completeJsonValidated(
                systemPrompt = "json",
                userPrompt = "ping",
                provider = LlmProviderId.OPENAI_COMPATIBLE,
                config = LlmConfig(
                    openAiBaseUrl = "http://127.0.0.1:${srv.address.port}/v1",
                    openAiApiKey = "sk-test-fake",
                    openAiModel = "retry-model",
                    allowLocalInference = true
                ),
                onProgress = { }
            ) { it.text }
            assertEquals(2, attempts, "流式请求遇到 429 应自动重试")
            assertEquals("""{"ok":true}""", reply)
        } finally {
            http.close()
            srv.stop(0)
        }
    }

    @Test
    fun streamSurfacesInBandErrorTruncationAndIncompleteDisconnect() = runBlocking {
        var mode = "error"
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        srv.createContext("/v1/chat/completions") { ex ->
            val sse = when (mode) {
                "error" -> "data: {\"error\":{\"message\":\"upstream failed with sk-1234567890abcdef12345678\"}}\n\n"
                "length" -> "data: {\"choices\":[{\"delta\":{\"content\":\"{\\\"a\\\":1\"},\"finish_reason\":\"length\"}]}\n\ndata: [DONE]\n\n"
                else -> "data: {\"choices\":[{\"delta\":{\"content\":\"{\\\"half\\\":\"}}]}\n\n"
            }.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
            ex.sendResponseHeaders(200, sse.size.toLong())
            ex.responseBody.use { it.write(sse) }
        }
        srv.start()
        val http = HttpClient(CIO) { expectSuccess = false }
        try {
            val client = LlmClient(http)
            val cfg = LlmConfig(
                openAiBaseUrl = "http://127.0.0.1:${srv.address.port}/v1",
                openAiApiKey = "sk-test-fake",
                openAiModel = "err-model",
                allowLocalInference = true
            )

            mode = "error"
            val err1 = kotlin.runCatching {
                client.completeJsonValidated("sys", "u", LlmProviderId.OPENAI_COMPATIBLE, cfg, onProgress = {}) { it.text }
            }.exceptionOrNull()
            assertNotNull(err1)
            assertTrue(err1.message.orEmpty().contains("upstream failed"), "流内错误应原样透出，实际：${err1.message}")
            assertTrue(!err1.message.orEmpty().contains("sk-1234567890abcdef"), "流内错误里的密钥必须脱敏")

            mode = "length"
            val err2 = kotlin.runCatching {
                client.completeJsonValidated("sys", "u", LlmProviderId.OPENAI_COMPATIBLE, cfg, onProgress = {}) { it.text }
            }.exceptionOrNull()
            assertNotNull(err2)
            assertTrue(err2.message.orEmpty().contains("截断"), "finish_reason=length 必须明确报截断，实际：${err2.message}")

            mode = "disconnect"
            val err3 = kotlin.runCatching {
                client.completeJsonValidated("sys", "u", LlmProviderId.OPENAI_COMPATIBLE, cfg, onProgress = {}) { it.text }
            }.exceptionOrNull()
            assertNotNull(err3)
            assertTrue(err3.message.orEmpty().contains("断开") || err3.message.orEmpty().contains("不完整"), "中途断开应报错，实际：${err3.message}")
        } finally {
            http.close()
            srv.stop(0)
        }
    }

    @Test
    fun geminiStreamSeparatesThoughtPartsAndReportsBlockReason() = runBlocking {
        var mode = "thought"
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        srv.createContext("/v1beta/models/") { ex ->
            val sse = if (mode == "thought") {
                buildString {
                    append("data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"内部思考\",\"thought\":true}]}}]}\n\n")
                    append("data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"{\\\"ok\\\":1}\"}]},\"finishReason\":\"STOP\"}]}\n\n")
                }
            } else {
                "data: {\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}\n\n"
            }.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
            ex.sendResponseHeaders(200, sse.size.toLong())
            ex.responseBody.use { it.write(sse) }
        }
        srv.start()
        val http = HttpClient(CIO) { expectSuccess = false }
        val prevGeminiBase = LlmClient.geminiBaseUrl
        LlmClient.geminiBaseUrl = "http://127.0.0.1:${srv.address.port}"
        try {
            val client = LlmClient(http)
            val cfg = LlmConfig(geminiApiKey = "fake-gemini-key", geminiModel = "gemini-2.5-flash")

            mode = "thought"
            val text = client.completeJsonValidated("sys", "u", LlmProviderId.GEMINI, cfg, onProgress = {}) { it.text }
            assertEquals("""{"ok":1}""", text, "Gemini 流式输出应剔除 thought=true 段落")

            mode = "blocked"
            val err = kotlin.runCatching {
                client.completeJsonValidated("sys", "u", LlmProviderId.GEMINI, cfg, onProgress = {}) { it.text }
            }.exceptionOrNull()
            assertNotNull(err)
            assertTrue(err.message.orEmpty().contains("SAFETY"), "Gemini 拦截原因必须透出，实际：${err.message}")
        } finally {
            LlmClient.geminiBaseUrl = prevGeminiBase
            http.close()
            srv.stop(0)
        }
    }
}
