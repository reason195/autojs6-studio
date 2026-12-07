package com.autojs6.studio

import com.autojs6.studio.ai.AiGenMode
import com.autojs6.studio.ai.AiWorkflowBuilder
import com.autojs6.studio.ai.AiWorkflowRequest
import com.autojs6.studio.ai.LlmClient
import com.autojs6.studio.ai.LlmConfig
import com.autojs6.studio.ai.LlmProviderId
import com.autojs6.studio.bridge.ProxyPinFlow
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.model.Samples
import com.autojs6.studio.picker.NodeSelectorEngine
import com.autojs6.studio.ui.LayoutNode
import com.autojs6.studio.ui.extractDeepLinksFromBodyText
import com.autojs6.studio.ui.parseAllBoundsNodes
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * 覆盖 AutoJs6 节点识别增强、ProxyPin 全链路能力扩展、以及大模型零代码脚本生成与安全护栏。
 */
class DeepIntegrationUpgradeTest {

    @Test
    fun `autojs6 selector engine proposes compass pN, compass k, sibling compass, pickup and ocr nodes`() {
        // 1) 无文案可点卡片 + 内部唯一子锚点 sign icon (depth=30 -> p3) + 重名兄弟按钮
        val dump = Json.parseToJsonElement(
            """
            {
              "nodes": [
                {"depth": 26, "index": 0, "className": "android.view.View", "text": "", "desc": "", "id": "", "clickable": false, "bounds": {"left": 0, "top": 1000, "right": 1080, "bottom": 2100}},
                {"depth": 27, "index": 0, "className": "android.view.View", "text": "", "desc": "", "id": "", "clickable": true, "bounds": {"left": 552, "top": 1137, "right": 1065, "bottom": 1329}},
                {"depth": 28, "index": 0, "className": "android.view.View", "text": "", "desc": "", "id": "", "clickable": false, "bounds": {"left": 579, "top": 1164, "right": 825, "bottom": 1236}},
                {"depth": 29, "index": 0, "className": "android.view.View", "text": "", "desc": "", "id": "", "clickable": false, "bounds": {"left": 579, "top": 1164, "right": 636, "bottom": 1236}},
                {"depth": 30, "index": 0, "className": "android.widget.Image", "text": "", "desc": "sign icon", "id": "", "clickable": false, "bounds": {"left": 588, "top": 1164, "right": 627, "bottom": 1203}},
                {"depth": 27, "index": 1, "className": "android.widget.LinearLayout", "text": "", "desc": "", "id": "", "clickable": false, "bounds": {"left": 20, "top": 1400, "right": 1060, "bottom": 1520}},
                {"depth": 28, "index": 0, "className": "android.widget.TextView", "text": "每日浏览好物", "desc": "", "id": "", "clickable": false, "bounds": {"left": 40, "top": 1420, "right": 500, "bottom": 1500}},
                {"depth": 28, "index": 1, "className": "android.widget.Button", "text": "去完成", "desc": "", "id": "", "clickable": true, "bounds": {"left": 820, "top": 1420, "right": 1020, "bottom": 1500}},
                {"depth": 27, "index": 2, "className": "android.widget.LinearLayout", "text": "", "desc": "", "id": "", "clickable": false, "bounds": {"left": 20, "top": 1540, "right": 1060, "bottom": 1660}},
                {"depth": 28, "index": 0, "className": "android.widget.TextView", "text": "逛品牌会场", "desc": "", "id": "", "clickable": false, "bounds": {"left": 40, "top": 1560, "right": 500, "bottom": 1640}},
                {"depth": 28, "index": 1, "className": "android.widget.Button", "text": "去完成", "desc": "", "id": "", "clickable": true, "bounds": {"left": 820, "top": 1560, "right": 1020, "bottom": 1640}}
              ]
            }
            """.trimIndent()
        ).jsonObject

        val all = parseAllBoundsNodes(dump)
        val signIcon = all.first { it.desc == "sign icon" }
        assertEquals("p3", signIcon.compassPath)
        assertTrue(signIcon.parentIndex in all.indices, "应记录有效 parentIndex 以支持选父节点 ↑")

        // 沿 parentIndex 向上爬 3 步应回到 clickable=true 卡片容器
        val p1 = all[signIcon.parentIndex]
        val p2 = all[p1.parentIndex]
        val p3 = all[p2.parentIndex]
        assertTrue(p3.clickable && p3.left == 552 && p3.right == 1065, "向上 3 步应精准回到可点击卡片容器")

        // 选中无文案卡片 p3，NodeSelectorEngine 应自动推荐子锚点 desc("sign icon") + p3 与抗改版 k5
        val cardProposals = NodeSelectorEngine.propose(p3, all)
        assertTrue(cardProposals.any { it.by == "desc" && it.value == "sign icon" && it.compass == "p3" }, cardProposals.toString())
        assertTrue(cardProposals.any { it.by == "desc" && it.value == "sign icon" && it.compass == "k5" }, cardProposals.toString())
        assertTrue(cardProposals.any { it.pickupCode.contains("pickup({ desc: \"sign icon\", className: \"Image\" }") }, cardProposals.toString())

        // 选中重名按钮「去完成」，应自动通过同父唯一兄弟「每日浏览好物」算出 s>1
        val dupBtn = all.first { it.text == "去完成" }
        val dupProposals = NodeSelectorEngine.propose(dupBtn, all)
        assertTrue(
            dupProposals.any { it.strategy == "sibling_compass" && it.by == "text" && it.value == "每日浏览好物" && it.compass == "s>1" },
            "重名按钮应生成兄弟锚点 s>1：$dupProposals"
        )

        // OCR structuredContent.items 解析为 OCR 坐标框
        val ocrJson = Json.parseToJsonElement(
            """{"items":[{"text":"点击领京豆 >","confidence":0.95,"bounds":{"left":576,"top":1244,"right":780,"bottom":1310}}]}"""
        ).jsonObject
        val ocrNodes = NodeSelectorEngine.parseOcrItemsAsLayoutNodes(ocrJson)
        assertEquals(1, ocrNodes.size)
        assertTrue(ocrNodes[0].isOcrOnly && ocrNodes[0].isVisualOnly && !ocrNodes[0].locatable)
        assertEquals("点击领京豆 >", ocrNodes[0].text)
        assertEquals(678, ocrNodes[0].centerX)
    }

    @Test
    fun `proxypin helpers parse histories, diagnose ssl config, extract response keys and deep links`() {
        val histJson = Json.parseToJsonElement(
            """{"count":2,"histories":[{"id":101,"name":"京东特价抓包","requestCount":42},{"id":102,"name":"淘宝签到","requestCount":18}]}"""
        )
        val histories = ProxyPinFlow.parseHistories(histJson)
        assertEquals(2, histories.size)
        assertEquals(101L, histories[0].id)
        assertEquals("京东特价抓包", histories[0].name)
        assertEquals(42, histories[0].requestCount)

        val sslOff = Json.parseToJsonElement("""{"sslInterception":false,"blacklist":{"enabled":false,"domains":[]},"whitelist":{"enabled":false,"domains":[]}}""")
        assertTrue(ProxyPinFlow.diagnoseSslConfig(sslOff, "api.m.jd.com").contains("未开启 HTTPS 解密"))

        val sslBlack = Json.parseToJsonElement("""{"sslInterception":true,"blacklist":{"enabled":true,"domains":["*.jd.com"]},"whitelist":{"enabled":false,"domains":[]}}""")
        assertTrue(ProxyPinFlow.diagnoseSslConfig(sslBlack, "api.m.jd.com").contains("黑名单"))

        val sslWhiteMiss = Json.parseToJsonElement("""{"sslInterception":true,"blacklist":{"enabled":false,"domains":[]},"whitelist":{"enabled":true,"domains":["taobao.com"]}}""")
        assertTrue(ProxyPinFlow.diagnoseSslConfig(sslWhiteMiss, "api.m.jd.com").contains("白名单"))

        val sslOk = Json.parseToJsonElement("""{"sslInterception":true,"blacklist":{"enabled":false,"domains":[]},"whitelist":{"enabled":true,"domains":["*.jd.com"]}}""")
        assertTrue(ProxyPinFlow.diagnoseSslConfig(sslOk, "api.m.jd.com").startsWith("✓"))

        val detail = Json.parseToJsonElement(
            """{"response":{"body":{"binary":false,"text":"{\"code\":0,\"data\":{\"tasks\":[],\"jump\":\"openapp.jdmobile://virtual?params=123\"}}"}}}"""
        )
        val keys = ProxyPinFlow.extractResponseKeys(detail)
        assertTrue("code" in keys && "data.tasks" in keys && "data.jump" in keys, keys.toString())
        val links = extractDeepLinksFromBodyText(ProxyPinFlow.responseBody(detail).orEmpty())
        assertTrue(links.any { it.startsWith("openapp.jdmobile://") }, links.toString())
    }

    @Test
    fun `zero-code ai workflow generator compiles guarded runnable project and blocks secrets`(): Unit = runBlocking {
        val screenNodes = listOf(
            LayoutNode(
                depth = 30, className = "android.widget.Image", text = "", desc = "sign icon", id = "",
                clickable = false, left = 588, top = 1164, right = 627, bottom = 1203, clickableAncestorSteps = 3
            )
        )
        val req = AiWorkflowRequest(
            prompt = "打开京东特价页，点击签到领京豆，循环 2 次逛 10 秒浏览任务并关弹窗",
            mode = AiGenMode.CREATE_FULL,
            screenNodes = screenNodes,
            deepLinks = listOf("openapp.jdmobile://virtual?params=%7B%22category%22%3A%22jump%22%7D"),
            provider = LlmProviderId.OPENAI_COMPATIBLE
        )

        // 启动真实本地 HTTP 桩服务模拟 OpenAI 兼容模型返回嵌套 JSON 蓝图（含企图混入的非法 rawJs 应被白名单自动过滤）
        val server = com.sun.net.httpserver.HttpServer.create(
            java.net.InetSocketAddress(java.net.InetAddress.getByName("127.0.0.1"), 0), 0
        )
        server.createContext("/v1/chat/completions") { ex ->
            val body = """
            {
              "choices": [{
                "message": {
                  "content": "{\"projectName\":\"AI京东签到\",\"summary\":\"打开京东并点击签到图标\",\"tips\":[\"已启用防跳出护栏\"],\"steps\":[{\"type\":\"autoWait\",\"title\":\"等待无障碍\"},{\"type\":\"kitBoot\",\"title\":\"开启护栏\",\"params\":{\"name\":\"AI京东签到\",\"pkg\":\"com.jingdong.app.mall\",\"maxRuntimeMs\":300000}},{\"type\":\"kitOpenDeepLink\",\"title\":\"直达活动页\",\"params\":{\"url\":\"openapp.jdmobile://virtual?params=%7B%22category%22%3A%22jump%22%7D\"}},{\"type\":\"rawJs\",\"title\":\"非法代码\",\"params\":{\"code\":\"exit()\"}},{\"type\":\"forRange\",\"title\":\"执行2轮\",\"params\":{\"var\":\"i\",\"times\":2},\"children\":[{\"type\":\"kitClick\",\"title\":\"点签到\",\"params\":{\"by\":\"desc\",\"match\":\"contains\",\"value\":\"sign icon\",\"compass\":\"p3\"}}]},{\"type\":\"kitFinish\",\"title\":\"结束\",\"params\":{\"result\":\"auto\"}}]}"
                }
              }]
            }
            """.trimIndent().toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        val http = HttpClient(CIO)
        try {
            val client = LlmClient(http)
            val llmPlan = client.generateWorkflow(
                req,
                LlmConfig(
                    openAiBaseUrl = "http://127.0.0.1:${server.address.port}/v1",
                    openAiApiKey = "test-local-token",
                    openAiModel = "test-model",
                    allowLocalInference = true
                )
            )
            assertEquals(LlmProviderId.OPENAI_COMPATIBLE, llmPlan.providerUsed)
            assertTrue(llmPlan.steps.none { it.type == "rawJs" }, "非白名单 rawJs 必须被过滤")
            val llmBuilt = AiWorkflowBuilder.compileToProject(llmPlan, Samples.emptyProject(), AiGenMode.CREATE_FULL)
            assertTrue(llmBuilt.accepted, "大模型生成的嵌套积木蓝图应通过护栏编译：${llmBuilt.errors}")
            val js = CodeGen.code(llmBuilt.project, markers = false)
            assertTrue(js.contains("openapp.jdmobile://"), js)
            assertTrue(js.contains("sign icon") && js.contains("""compass: "p3""""), "应保留 compass=p3：$js")
            assertTrue(js.contains("for (let i = 0; i < 2; i++)"), "forRange 应兼容 var/times -> i/n：$js")
            assertTrue(js.contains("\$kit.finish"), js)
            JsSyntaxTestHelper.assertParses(js, "ai_workflow.js")

            // 验证无可用外部模型时直接抛错，绝不静默降级
            assertFailsWith<IllegalStateException> {
                client.generateWorkflow(
                    req.copy(provider = LlmProviderId.AUTO),
                    LlmConfig(allowLocalInference = false)
                )
            }

            // 验证 Prompt 脱敏不会泄露明文 Token
            val safePrompt = client.buildWorkflowUserPrompt(
                req.copy(lastErrorLog = "Authorization: Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.abc.def")
            )
            assertTrue(!safePrompt.contains("eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9"), "发送给模型的日志必须完成脱敏：$safePrompt")
        } finally {
            http.close()
            server.stop(0)
        }

        // 验证模型输出明文密钥会被强拦截
        assertFailsWith<IllegalArgumentException> {
            AiWorkflowBuilder.parsePlanJson(
                """{"projectName":"bad","summary":"bad","steps":[{"type":"toast","params":{"text":"sk-1234567890abcdefghijklmnop"}}]}""",
                LlmProviderId.GEMINI, "gemini-2.5-flash", "test"
            )
        }
    }
}
