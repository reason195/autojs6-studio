package com.autojs6.studio

import com.autojs6.studio.ai.AgentActionType
import com.autojs6.studio.ai.AgentApprovalRequest
import com.autojs6.studio.ai.AgentDecision
import com.autojs6.studio.ai.AgentDeviceDriver
import com.autojs6.studio.ai.AgentObservation
import com.autojs6.studio.ai.AgentScriptRunResult
import com.autojs6.studio.ai.AgentStepRequest
import com.autojs6.studio.ai.AiDeviceAgentEngine
import com.autojs6.studio.ai.AiGenMode
import com.autojs6.studio.ai.AiStepSpec
import com.autojs6.studio.ai.AiWorkflowBuilder
import com.autojs6.studio.ai.AiWorkflowPlan
import com.autojs6.studio.ai.LlmClient
import com.autojs6.studio.ai.LlmConfig
import com.autojs6.studio.ai.LlmProviderId
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.model.Samples
import com.autojs6.studio.ui.LayoutNode
import com.autojs6.studio.ui.parseAllBoundsNodes
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AiDeviceAgentTest {

    private fun jdSignPageNodes(): List<LayoutNode> {
        val dump = Json.parseToJsonElement(
            """
            {
              "nodes": [
                {"depth": 26, "index": 0, "className": "android.view.View", "text": "", "desc": "", "id": "", "clickable": false, "bounds": {"left": 0, "top": 1000, "right": 1080, "bottom": 2100}},
                {"depth": 27, "index": 0, "className": "android.view.View", "text": "", "desc": "", "id": "", "clickable": true, "bounds": {"left": 552, "top": 1137, "right": 1065, "bottom": 1329}},
                {"depth": 28, "index": 0, "className": "android.view.View", "text": "", "desc": "", "id": "", "clickable": false, "bounds": {"left": 579, "top": 1164, "right": 825, "bottom": 1236}},
                {"depth": 29, "index": 0, "className": "android.view.View", "text": "", "desc": "", "id": "", "clickable": false, "bounds": {"left": 579, "top": 1164, "right": 636, "bottom": 1236}},
                {"depth": 30, "index": 0, "className": "android.widget.Image", "text": "", "desc": "sign icon", "id": "", "clickable": false, "bounds": {"left": 588, "top": 1164, "right": 627, "bottom": 1203}}
              ]
            }
            """.trimIndent()
        ).jsonObject
        return parseAllBoundsNodes(dump)
    }

    @Test
    fun `multi-page device explore records compass selector and compiles runnable offline script`(): Unit = runBlocking {
        // 搭建 3 页模拟真机：桌面 -> 京东特价页（含 sign icon + p3）-> 签到成功页
        var page = 0
        val launchedPkgs = mutableListOf<String>()
        val clickedRecords = mutableListOf<String>()
        val jdNodes = jdSignPageNodes()

        val fakeDriver = object : AgentDeviceDriver {
            override suspend fun observe(includeScreenshot: Boolean): AgentObservation = when (page) {
                0 -> AgentObservation(
                    packageName = "com.android.launcher",
                    appName = "桌面",
                    nodes = emptyList(),
                    screenshotBase64 = if (includeScreenshot) "ZmFrZV9qcGVnX2RhdGE=" else null
                )
                1 -> AgentObservation(
                    packageName = "com.jingdong.app.mall",
                    appName = "京东",
                    nodes = jdNodes,
                    screenshotBase64 = if (includeScreenshot) "ZmFrZV9qcGVnX2pk" else null
                )
                else -> AgentObservation(
                    packageName = "com.jingdong.app.mall",
                    appName = "京东",
                    nodes = listOf(
                        LayoutNode(
                            depth = 5, className = "android.widget.TextView", text = "今日已签到 +10京豆", desc = "", id = "",
                            clickable = false, left = 200, top = 600, right = 880, bottom = 700
                        )
                    ),
                    screenshotBase64 = if (includeScreenshot) "ZmFrZV9qcGVnX2RvbmU=" else null
                )
            }

            override suspend fun launchApp(pkg: String): String {
                launchedPkgs += pkg
                page = 1
                return "launched $pkg"
            }

            override suspend fun openDeepLink(url: String): String = "opened $url"

            override suspend fun clickNode(node: LayoutNode?, by: String, value: String, compass: String): String {
                clickedRecords += "$by=$value|$compass"
                page = 2
                return "clicked $value"
            }

            override suspend fun clickXy(x: Int, y: Int): String = "xy $x,$y"
            override suspend fun inputText(node: LayoutNode?, text: String): String = "input $text"
            override suspend fun swipe(direction: String, screenWidth: Int, screenHeight: Int): String = "swipe $direction"
            override suspend fun pressKey(key: String): String = "key $key"
            override suspend fun waitMs(ms: Long) {}
            override suspend fun runScriptAndInspect(jsSource: String, scriptName: String, observeAfterMs: Long) =
                AgentScriptRunResult(ok = true, consoleLog = "ok")
            override suspend fun stopAllScripts() {}
        }

        // 启动本地 HTTP 桩模拟 Gemini 多模态 API（逐轮返回：启动京东 -> 点 sign icon -> 完成）
        val callCount = AtomicInteger(0)
        val receivedBodies = mutableListOf<String>()
        val server = com.sun.net.httpserver.HttpServer.create(
            InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0
        )
        server.createContext("/v1beta/models/gemini-2.5-flash:generateContent") { ex ->
            val reqBody = ex.requestBody.bufferedReader(Charsets.UTF_8).readText()
            receivedBodies += reqBody
            val turn = callCount.incrementAndGet()
            val replyJson = when (turn) {
                1 -> """{"action":"launch_app","thought":"当前在桌面，先启动京东","label":"打开京东","pkg":"com.jingdong.app.mall"}"""
                2 -> """{"action":"click_node","thought":"看到 sign icon 签到卡片，点击进入签到","label":"点签到领京豆","nodeIndex":0}"""
                else -> """{"action":"done","thought":"页面已显示今日已签到 +10京豆，任务达成","label":"签到完成"}"""
            }
            val escaped = Json.encodeToString(kotlinx.serialization.serializer<String>(), replyJson)
            val body = """{"candidates":[{"content":{"parts":[{"text":$escaped}]}}]}""".toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        val prevGeminiBase = LlmClient.geminiBaseUrl
        LlmClient.geminiBaseUrl = "http://127.0.0.1:${server.address.port}"
        val http = HttpClient(CIO)
        try {
            val client = LlmClient(http)
            val outcome = AiDeviceAgentEngine.runExploreLoop(
                goal = "打开京东完成签到领京豆",
                driver = fakeDriver,
                decideStep = { req ->
                    client.decideAgentStep(
                        req,
                        LlmConfig(geminiApiKey = "test-gemini-key", geminiModel = "gemini-2.5-flash")
                    )
                },
                maxSteps = 8,
                provider = LlmProviderId.GEMINI,
                useVision = true
            )

            assertTrue(outcome.completed, "多页探索应顺利完成：${outcome.summary}")
            assertEquals(listOf("com.jingdong.app.mall"), launchedPkgs)
            assertTrue(clickedRecords.any { it.contains("sign icon") && it.contains("p3") }, clickedRecords.toString())
            assertTrue(receivedBodies.all { it.contains("\"inlineData\"") && it.contains("image/jpeg") }, "开启视觉模式时 Gemini 请求应附带 inlineData 截屏")

            // 校验固化出的离线脚本包含安全护栏 + compass("p3") 且语法解析无误
            val plan = assertNotNull(outcome.compiledPlan)
            val built = AiWorkflowBuilder.compileToProject(plan, Samples.emptyProject(), AiGenMode.CREATE_FULL)
            assertTrue(built.accepted, "轨迹固化的离线脚本必须通过护栏校验：${built.errors}")
            val js = CodeGen.code(built.project, markers = false)
            assertTrue(js.contains("com.jingdong.app.mall"), js)
            assertTrue(js.contains("sign icon") && js.contains(""".compass("p3")"""), "固化脚本必须带出 compass=p3：$js")
            assertTrue(js.contains("smartClick(") && js.contains("launchAndWait("), "固化脚本应采用 AutoJs6 6.8.1 原生积木：$js")
            JsSyntaxTestHelper.assertParses(js, "agent_compiled.js")
        } finally {
            LlmClient.geminiBaseUrl = prevGeminiBase
            http.close()
            server.stop(0)
        }
    }

    @Test
    fun `high-risk payment action is intercepted and blocked when user denies`(): Unit = runBlocking {
        var clickedCount = 0
        val payNode = LayoutNode(
            depth = 8, className = "android.widget.Button", text = "立即支付 ¥99.00", desc = "", id = "btn_pay",
            clickable = true, left = 600, top = 2000, right = 1020, bottom = 2120
        )
        val fakeDriver = object : AgentDeviceDriver {
            override suspend fun observe(includeScreenshot: Boolean) = AgentObservation(
                packageName = "com.jingdong.app.mall", appName = "京东", nodes = listOf(payNode)
            )
            override suspend fun launchApp(pkg: String) = "ok"
            override suspend fun openDeepLink(url: String) = "ok"
            override suspend fun clickNode(node: LayoutNode?, by: String, value: String, compass: String): String {
                clickedCount++
                return "clicked"
            }
            override suspend fun clickXy(x: Int, y: Int): String { clickedCount++; return "xy" }
            override suspend fun inputText(node: LayoutNode?, text: String) = "ok"
            override suspend fun swipe(direction: String, screenWidth: Int, screenHeight: Int) = "ok"
            override suspend fun pressKey(key: String) = "ok"
            override suspend fun waitMs(ms: Long) {}
            override suspend fun runScriptAndInspect(jsSource: String, scriptName: String, observeAfterMs: Long) =
                AgentScriptRunResult(ok = true, consoleLog = "")
            override suspend fun stopAllScripts() {}
        }

        val approvals = mutableListOf<AgentApprovalRequest>()
        val outcome = AiDeviceAgentEngine.runExploreLoop(
            goal = "结算订单",
            driver = fakeDriver,
            decideStep = {
                AgentDecision(
                    action = AgentActionType.CLICK_NODE,
                    thought = "点击支付按钮",
                    label = "立即支付",
                    nodeIndex = 0
                )
            },
            onRequestApproval = { req ->
                approvals += req
                false // 用户拒绝高危支付动作
            }
        )

        assertFalse(outcome.completed)
        assertEquals(1, approvals.size, "命中「立即支付」必须触发高危人工审批")
        assertTrue(approvals[0].reason.contains("支付"), approvals[0].reason)
        assertEquals(0, clickedCount, "用户拒绝高危审批后绝不允许触发真实点击")
    }

    @Test
    fun `auto verify and repair loop fixes broken selector on device and passes on round 2`(): Unit = runBlocking {
        val jdNodes = jdSignPageNodes()
        val runCount = AtomicInteger(0)

        // 初始工程使用错误的旧选择器「旧版签到」
        val brokenPlan = AiWorkflowPlan(
            projectName = "京东旧签到",
            summary = "旧脚本",
            steps = listOf(
                AiStepSpec("autoWait", "等待无障碍"),
                AiStepSpec(
                    "kitBoot", "开启护栏",
                    mapOf(
                        "name" to kotlinx.serialization.json.JsonPrimitive("京东旧签到"),
                        "pkg" to kotlinx.serialization.json.JsonPrimitive("com.jingdong.app.mall"),
                        "maxRuntimeMs" to kotlinx.serialization.json.JsonPrimitive(300000)
                    )
                ),
                AiStepSpec(
                    "kitClick", "点旧按钮",
                    mapOf(
                        "by" to kotlinx.serialization.json.JsonPrimitive("text"),
                        "match" to kotlinx.serialization.json.JsonPrimitive("contains"),
                        "value" to kotlinx.serialization.json.JsonPrimitive("旧版签到")
                    )
                ),
                AiStepSpec("kitFinish", "结束", mapOf("result" to kotlinx.serialization.json.JsonPrimitive("auto")))
            ),
            providerUsed = LlmProviderId.OPENAI_COMPATIBLE,
            modelUsed = "test",
            routingNote = "init"
        )
        val brokenProject = AiWorkflowBuilder.compileToProject(brokenPlan, Samples.emptyProject(), AiGenMode.CREATE_FULL).project

        val fakeDriver = object : AgentDeviceDriver {
            override suspend fun observe(includeScreenshot: Boolean) =
                AgentObservation(packageName = "com.jingdong.app.mall", appName = "京东", nodes = jdNodes)
            override suspend fun launchApp(pkg: String) = "ok"
            override suspend fun openDeepLink(url: String) = "ok"
            override suspend fun clickNode(node: LayoutNode?, by: String, value: String, compass: String) = "ok"
            override suspend fun clickXy(x: Int, y: Int) = "ok"
            override suspend fun inputText(node: LayoutNode?, text: String) = "ok"
            override suspend fun swipe(direction: String, screenWidth: Int, screenHeight: Int) = "ok"
            override suspend fun pressKey(key: String) = "ok"
            override suspend fun waitMs(ms: Long) {}
            override suspend fun stopAllScripts() {}
            override suspend fun runScriptAndInspect(jsSource: String, scriptName: String, observeAfterMs: Long): AgentScriptRunResult {
                val r = runCount.incrementAndGet()
                return if (jsSource.contains("sign icon") && jsSource.contains("p3")) {
                    AgentScriptRunResult(ok = true, consoleLog = "[info] 第${r}轮点击 sign icon (p3) 成功，脚本结束")
                } else {
                    AgentScriptRunResult(
                        ok = false,
                        consoleLog = "[error] 第${r}轮超时未找到控件「旧版签到」",
                        errorSummary = "超时未找到控件「旧版签到」",
                        observationAfter = AgentObservation(packageName = "com.jingdong.app.mall", appName = "京东", nodes = jdNodes)
                    )
                }
            }
        }

        val outcome = AiDeviceAgentEngine.runAutoVerifyAndRepairLoop(
            initialProject = brokenProject,
            goal = "点击京东签到按钮",
            driver = fakeDriver,
            generateRepairPlan = { req ->
                // 确认修复请求自动带上了报错日志与最新真机控件 sign icon
                assertTrue(req.lastErrorLog.contains("旧版签到"), req.lastErrorLog)
                val targetNode = req.screenNodes.firstOrNull { it.desc == "sign icon" }
                assertNotNull(targetNode, "修复请求应包含最新真机控件 sign icon")
                AiWorkflowPlan(
                    projectName = "京东签到修复版",
                    summary = "已替换为真实控件 desc=sign icon (p3)",
                    steps = listOf(
                        AiStepSpec("autoWait", "等待无障碍"),
                        AiStepSpec(
                            "kitBoot", "开启护栏",
                            mapOf(
                                "name" to kotlinx.serialization.json.JsonPrimitive("京东签到修复版"),
                                "pkg" to kotlinx.serialization.json.JsonPrimitive("com.jingdong.app.mall"),
                                "maxRuntimeMs" to kotlinx.serialization.json.JsonPrimitive(300000)
                            )
                        ),
                        AiStepSpec(
                            "kitClick", "点真实签到图标",
                            mapOf(
                                "by" to kotlinx.serialization.json.JsonPrimitive("desc"),
                                "match" to kotlinx.serialization.json.JsonPrimitive("contains"),
                                "value" to kotlinx.serialization.json.JsonPrimitive(targetNode.desc),
                                "compass" to kotlinx.serialization.json.JsonPrimitive(targetNode.compassPath)
                            )
                        ),
                        AiStepSpec("kitFinish", "结束", mapOf("result" to kotlinx.serialization.json.JsonPrimitive("auto")))
                    ),
                    providerUsed = LlmProviderId.OPENAI_COMPATIBLE,
                    modelUsed = "test-repair-model",
                    routingNote = "repaired"
                )
            },
            maxRounds = 3
        )

        assertTrue(outcome.succeeded, "第 2 轮真机复测应自动修复并通过：${outcome.summary}")
        assertEquals(2, outcome.rounds)
        val finalJs = CodeGen.code(outcome.finalProject, markers = false)
        assertTrue(finalJs.contains("sign icon") && finalJs.contains("""compass: "p3""""), finalJs)
    }

    @Test
    fun `multimodal openai payload redacts secrets and blocks plaintext key output`(): Unit = runBlocking {
        var capturedReq = ""
        val server = com.sun.net.httpserver.HttpServer.create(
            InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0
        )
        server.createContext("/v1/chat/completions") { ex ->
            capturedReq = ex.requestBody.bufferedReader(Charsets.UTF_8).readText()
            val body = """
            {"choices":[{"message":{"content":"{\"action\":\"swipe\",\"thought\":\"上滑查找任务\",\"label\":\"上滑一屏\",\"direction\":\"up\"}"}}]}
            """.trimIndent().toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        val http = HttpClient(CIO)
        try {
            val client = LlmClient(http)
            val decision = client.decideAgentStep(
                AgentStepRequest(
                    goal = "帮我刷任务 Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.abc.def",
                    stepNumber = 1,
                    maxSteps = 8,
                    observation = AgentObservation(
                        packageName = "com.jingdong.app.mall",
                        screenshotBase64 = "data:image/jpeg;base64,ZmFrZQ=="
                    ),
                    indexedNodes = emptyList(),
                    history = emptyList(),
                    provider = LlmProviderId.OPENAI_COMPATIBLE,
                    useVision = true
                ),
                LlmConfig(
                    openAiBaseUrl = "http://127.0.0.1:${server.address.port}/v1",
                    openAiApiKey = "local-test-key",
                    openAiModel = "gpt-4o-mini",
                    allowLocalInference = true
                )
            )
            assertEquals(AgentActionType.SWIPE, decision.action)
            assertTrue(capturedReq.contains("\"image_url\"") && capturedReq.contains("data:image/jpeg;base64,ZmFrZQ=="), capturedReq)
            assertTrue(!capturedReq.contains("eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9"), "请求体中的明文 JWT 必须已脱敏：$capturedReq")
        } finally {
            http.close()
            server.stop(0)
        }

        // 模型输出明文密钥必须强拦截
        assertFailsWith<IllegalArgumentException> {
            AiDeviceAgentEngine.parseDecisionJson(
                """{"action":"input_text","text":"sk-1234567890abcdefghijklmnop"}""",
                LlmProviderId.OPENAI_COMPATIBLE,
                "gpt-4o-mini"
            )
        }
    }

    @Test
    fun `llm client throws instead of silently falling back when provider is unavailable`(): Unit = runBlocking {
        val http = HttpClient(CIO)
        try {
            val client = LlmClient(http)
            assertFailsWith<IllegalStateException> {
                client.decideAgentStep(
                    AgentStepRequest(
                        goal = "打开京东签到",
                        stepNumber = 1,
                        maxSteps = 4,
                        observation = AgentObservation(packageName = "com.jingdong.app.mall"),
                        indexedNodes = emptyList(),
                        history = emptyList(),
                        provider = LlmProviderId.OPENAI_COMPATIBLE,
                        useVision = false
                    ),
                    LlmConfig(allowLocalInference = false)
                )
            }
        } finally {
            http.close()
        }
    }
}
