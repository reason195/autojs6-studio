package com.autojs6.studio

import com.autojs6.studio.ai.AiGenMode
import com.autojs6.studio.ai.AiStepSpec
import com.autojs6.studio.ai.AiWorkflowBuilder
import com.autojs6.studio.ai.AiWorkflowPlan
import com.autojs6.studio.ai.AiWorkflowRequest
import com.autojs6.studio.ai.LlmClient
import com.autojs6.studio.ai.LlmConfig
import com.autojs6.studio.ai.LlmProviderId
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.StudioModule
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.step.detectRepeatedBlockPatterns
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 外部模型调用稳定性回归测试：
 *  1) 共享 HttpClient 安装较短默认 socketTimeoutMillis 时，LlmClient 单请求必须同时覆盖 socketTimeoutMillis；
 *  2) 思考模型返回 `<think>...</think>` 与前后说明文字包裹的 JSON 能稳定解析；
 *  3) Gemini 2.5+ 多 parts（含 thought=true 思考块）能跳过思考段提取正文 JSON；
 *  4) OpenAI 兼容接口返回数组型 message.content 时能正常提取文本。
 */
class LlmTimeoutAndParsingTest {

    private fun newServer(): Pair<com.sun.net.httpserver.HttpServer, Int> {
        val server = com.sun.net.httpserver.HttpServer.create(
            java.net.InetSocketAddress(java.net.InetAddress.getByName("127.0.0.1"), 0), 0
        )
        server.start()
        return server to server.address.port
    }

    @Test
    fun `generateWorkflow overrides global short socketTimeoutMillis`() = runBlocking {
        val (server, port) = newServer()
        server.createContext("/v1/chat/completions") { ex ->
            // 模拟慢模型推理：大于客户端全局默认 socketTimeoutMillis (300ms)，小于请求级 timeoutMs (4000ms)
            Thread.sleep(750)
            val contentJson = """
                <think>先分析当前页面结构，可能出现 {临时括号} 干扰。</think>
                好的，已生成安全积木流程：
                ```json
                {
                  "projectName": "慢响应外部模型流程",
                  "summary": "测试超过默认 socket 超时后仍可正常返回",
                  "tips": ["测试提示"],
                  "steps": [
                    {"type": "autoWait", "title": "等待无障碍", "params": {}},
                    {"type": "toast", "title": "完成提示", "params": {"text": "ok"}}
                  ]
                }
                ```
            """.trimIndent()
            val body = """{"choices":[{"message":{"role":"assistant","content":${kotlinx.serialization.json.JsonPrimitive(contentJson)}}}]}"""
            val bytes = body.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }

        // 复现 StudioState.kt 的全局 HttpTimeout 默认短超时配置
        val http = HttpClient(CIO) {
            expectSuccess = false
            install(HttpTimeout) {
                requestTimeoutMillis = 300
                connectTimeoutMillis = 300
                socketTimeoutMillis = 300
            }
        }
        try {
            val client = LlmClient(http)
            val plan = client.generateWorkflow(
                req = AiWorkflowRequest(
                    prompt = "测试慢模型",
                    mode = AiGenMode.CREATE_FULL,
                    provider = LlmProviderId.OPENAI_COMPATIBLE,
                    timeoutMs = 4_000L
                ),
                config = LlmConfig(
                    openAiBaseUrl = "http://127.0.0.1:$port/v1",
                    openAiApiKey = "sk-test-dummy-key",
                    openAiModel = "dumate/deepseek-v41-flash",
                    allowLocalInference = true
                )
            )
            assertEquals(LlmProviderId.OPENAI_COMPATIBLE, plan.providerUsed, "不应被默认 socket_timeout 提前超时降级：${plan.routingNote}")
            assertEquals("dumate/deepseek-v41-flash", plan.modelUsed)
            assertEquals("慢响应外部模型流程", plan.projectName)
            assertEquals(2, plan.steps.size)
        } finally {
            http.close()
            server.stop(0)
        }
    }

    @Test
    fun `openai array content and gemini thought parts are extracted cleanly`() = runBlocking {
        val (server, port) = newServer()
        server.createContext("/v1/chat/completions") { ex ->
            val inner = """{"projectName":"数组内容输出","summary":"解析数组型 content","tips":[],"steps":[{"type":"autoWait","title":"等待无障碍","params":{}},{"type":"toast","title":"提示","params":{"text":"去签到"}}]}"""
            val body = """{"choices":[{"message":{"role":"assistant","content":[{"type":"text","text":${kotlinx.serialization.json.JsonPrimitive(inner)}}]}}]}"""
            val bytes = body.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.createContext("/v1beta/models/gemini-2.5-flash:generateContent") { ex ->
            val answer = """{"projectName":"Gemini思考输出","summary":"跳过thought段落","tips":[],"steps":[{"type":"autoWait","title":"等待无障碍","params":{}}]}"""
            val body = """
                {
                  "candidates": [
                    {
                      "content": {
                        "parts": [
                          {"thought": true, "text": "内部思考：{不是最终结果}"},
                          {"text": ${kotlinx.serialization.json.JsonPrimitive(answer)}}
                        ]
                      }
                    }
                  ]
                }
            """.trimIndent()
            val bytes = body.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }

        val http = HttpClient(CIO) {
            expectSuccess = false
            install(HttpTimeout) {
                requestTimeoutMillis = 500
                socketTimeoutMillis = 500
            }
        }
        val prevGeminiBase = LlmClient.geminiBaseUrl
        LlmClient.geminiBaseUrl = "http://127.0.0.1:$port"
        try {
            val client = LlmClient(http)
            val arrayPlan = client.generateWorkflow(
                req = AiWorkflowRequest(
                    prompt = "测试数组 content",
                    provider = LlmProviderId.OPENAI_COMPATIBLE,
                    timeoutMs = 3_000L
                ),
                config = LlmConfig(
                    openAiBaseUrl = "http://127.0.0.1:$port/v1",
                    openAiApiKey = "sk-test-dummy-key",
                    openAiModel = "test-model",
                    allowLocalInference = true
                )
            )
            assertEquals(LlmProviderId.OPENAI_COMPATIBLE, arrayPlan.providerUsed)
            assertEquals("数组内容输出", arrayPlan.projectName)
            assertEquals(2, arrayPlan.steps.size)

            val geminiPlan = client.generateWorkflow(
                req = AiWorkflowRequest(
                    prompt = "测试 Gemini thinking parts",
                    provider = LlmProviderId.GEMINI,
                    timeoutMs = 3_000L
                ),
                config = LlmConfig(
                    geminiApiKey = "AIzaTestDummyKey1234567890",
                    geminiModel = "gemini-2.5-flash"
                )
            )
            assertEquals(LlmProviderId.GEMINI, geminiPlan.providerUsed, "应跳过 thought=true 块并解析最终 JSON：${geminiPlan.routingNote}")
            assertEquals("Gemini思考输出", geminiPlan.projectName)
            assertTrue(geminiPlan.steps.isNotEmpty())
        } finally {
            LlmClient.geminiBaseUrl = prevGeminiBase
            http.close()
            server.stop(0)
        }
    }

    @Test
    fun `parsePlanJson strips think block and surrounding prose`() {
        val raw = """
            <think>先检查用户目标，考虑 { "steps": [] } 这种空数组不行。</think>
            以下是修复方案：
            ```json
            {"projectName":"修复方案","summary":"自动修复","tips":[],"steps":[{"type":"kitGuard","title":"清弹窗","params":{}}]}
            ```
            完成后可直接运行。
        """.trimIndent()
        val plan = AiWorkflowBuilder.parsePlanJson(raw, LlmProviderId.OPENAI_COMPATIBLE, "test", "ok")
        assertEquals("修复方案", plan.projectName)
        assertEquals(1, plan.steps.size)
        assertEquals("kitGuard", plan.steps.single().type)
    }

    @Test
    fun `fix current mode replaces broken steps preserves modules and supports moduleCall`() {
        val mod = StudioModule(
            id = "mod_bean_loop",
            name = "领豆任务",
            children = mapOf(
                "body" to listOf(
                    newBlock("kitClick", mapOf("by" to ParamValue.Text("text"), "match" to ParamValue.Text("contains"), "value" to ParamValue.Text("+1京豆")))
                )
            )
        )
        val base = Samples.emptyProject("交互 · 京东").copy(
            root = Samples.emptyProject("交互 · 京东").root.copy(
                children = mapOf(
                    "body" to listOf(
                        newBlock("autoWait"),
                        newBlock("kitBoot", mapOf("pkg" to ParamValue.Text("com.jingdong.app.mall"), "name" to ParamValue.Text("交互 · 京东"), "maxRuntimeMs" to ParamValue.Num(600_000.0))),
                        newBlock("kitGuard"),
                        newBlock("kitWaitFor", mapOf("by" to ParamValue.Text("desc"), "match" to ParamValue.Text("contains"), "value" to ParamValue.Text("坏掉的旧入口"), "timeoutMs" to ParamValue.Num(12_000.0))),
                        newBlock("moduleCall", mapOf("module" to ParamValue.Text("mod_bean_loop"))),
                        newBlock("kitFinish", mapOf("result" to ParamValue.Text("auto")))
                    )
                )
            ),
            modules = listOf(mod)
        )

        val fixPlan = AiWorkflowPlan(
            projectName = "交互 · 京东",
            summary = "已将坏掉的旧入口替换为国家补贴×超级补贴，并保留原有模块调用",
            steps = listOf(
                AiStepSpec("autoWait", "等待无障碍"),
                AiStepSpec("kitBoot", "启动护栏", mapOf("pkg" to JsonPrimitive("com.jingdong.app.mall"), "name" to JsonPrimitive("交互 · 京东"), "maxRuntimeMs" to JsonPrimitive(600_000))),
                AiStepSpec("kitWaitFor", "等待国家补贴", mapOf("by" to JsonPrimitive("desc"), "match" to JsonPrimitive("contains"), "value" to JsonPrimitive("国家补贴×超级补贴"), "timeoutMs" to JsonPrimitive(12_000))),
                AiStepSpec("coordClick", "点击任务面板", mapOf("x" to JsonPrimitive(540), "y" to JsonPrimitive(1749))),
                AiStepSpec("moduleCall", "调用领豆模块", mapOf("module" to JsonPrimitive("mod_bean_loop"))),
                AiStepSpec("moduleCall", "非法模块应被跳过", mapOf("module" to JsonPrimitive("mod_not_exist"))),
                AiStepSpec("kitFinish", "结束", mapOf("result" to JsonPrimitive("auto")))
            ),
            providerUsed = LlmProviderId.OPENAI_COMPATIBLE,
            modelUsed = "test-model",
            routingNote = "ok"
        )

        val built = AiWorkflowBuilder.compileToProject(fixPlan, base, AiGenMode.FIX_CURRENT)
        assertTrue(built.accepted, "修复方案应通过护栏：${built.errors}")
        assertEquals(1, built.project.modules.size, "必须完整保留原有模块")
        assertEquals("mod_bean_loop", built.project.modules.single().id)
        val js = CodeGen.code(built.project, markers = false)
        assertFalse(js.contains("坏掉的旧入口"), "旧的报错步骤必须已被替换移除：$js")
        assertTrue(js.contains("国家补贴×超级补贴"), "新的修复步骤必须存在：$js")
        assertTrue(js.contains("\$kit.tapPoint(540, 1749"), "护栏脚本中 coordClick 必须走 \$kit.tapPoint：$js")
        assertTrue(js.contains("mod_"), "合法 moduleCall 必须被保留：$js")
        assertTrue(built.warnings.any { it.contains("mod_not_exist") }, "不存在的模块引用必须被安全跳过并记录警告")
    }

    @Test
    fun `detectRepeatedBlockPatterns skips blocks referencing outer temp vars`() {
        val badIf = newBlock(
            "if",
            mapOf("cond" to ParamValue.Text("_r || !_r.ok"))
        ).copy(
            children = mapOf("body" to listOf(newBlock("rawJs", mapOf("code" to ParamValue.Text("\$kit.finish(\"failed\");")))))
        )
        val rawCall = newBlock("rawJs", mapOf("code" to ParamValue.Text("mod_test();")))
        val blocks = listOf(badIf, rawCall, badIf.copy(id = "b2"), rawCall.copy(id = "b3"))
        val patterns = detectRepeatedBlockPatterns(blocks)
        assertTrue(patterns.isEmpty(), "包含外层临时变量 _r 的积木段不应被建议提炼为独立无参模块：$patterns")
    }

    @Test
    fun jsonExtractionSkipsLeadingEmptyObjectAndPicksPayload() {
        val raw = "示例格式：{}。正式返回：{\"action\":\"click_node\",\"nodeRef\":\"#n12\",\"thought\":\"点击领豆\"}\n如需修改请返回 {}"
        val json = LlmClient.extractJsonObjectText(raw)
        assertTrue(json.contains("\"nodeRef\":\"#n12\""), "应跳过前置空对象并选中含 action 的 JSON：$json")
    }

    @Test
    fun jsonExtractionStopsAtFirstBalancedObject() {
        // 模型在 JSON 后补一句带花括号的说明，不能把说明截进 JSON。
        val raw = "说明：先执行下面计划。\n{\"steps\":[{\"text\":\"包含 } 和 { 的字符串\"}]}\n如需修改请返回 {}"
        val json = LlmClient.extractJsonObjectText(raw)
        assertTrue(json.startsWith("{") && json.endsWith("}"))
        assertTrue(json.contains("包含 } 和 { 的字符串"))
        assertFalse(json.contains("如需修改"))
    }

    @Test
    fun jsonExtractionHandlesEscapedQuotesAndNestedObjects() {
        val raw = """前缀 {"a":{"b":"x\"y"},"c":1} 后缀 {not json}"""
        val json = LlmClient.extractJsonObjectText(raw)
        assertEquals("""{"a":{"b":"x\"y"},"c":1}""", json)
    }
}
