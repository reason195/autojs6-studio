package com.autojs6.studio

import com.autojs6.studio.ai.AgentObservation
import com.autojs6.studio.ai.AgentStepRequest
import com.autojs6.studio.ai.LlmClient
import com.autojs6.studio.bridge.McpClient
import com.autojs6.studio.bridge.McpConfigParser
import com.autojs6.studio.bridge.SelectorDialectTranslator
import com.autojs6.studio.bridge.classifyRpcError
import com.autojs6.studio.bridge.classifyStructuredToolError
import com.autojs6.studio.bridge.parseCompactUiDump
import com.autojs6.studio.bridge.parseConsoleTailPage
import com.autojs6.studio.bridge.parseScriptList
import com.autojs6.studio.bridge.parseScriptRunOutcome
import com.autojs6.studio.catalog.AgentManifestEmitter
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.diagnose.AutoJs6Globals
import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.diagnose.ScriptLint
import com.autojs6.studio.importer.ScriptImporter
import com.autojs6.studio.model.AgentExportMeta
import com.autojs6.studio.model.AgentParamSpec
import com.autojs6.studio.model.LayoutNode
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.recorder.RecorderAccessibilityScript
import com.autojs6.studio.recorder.RecorderController
import com.autojs6.studio.recorder.RecorderMode
import com.autojs6.studio.ui.lineNumberOfBlockInGeneratedCode
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutoJs6V681UpgradeTest {

    // ---- Phase 0: Bug fixes, MCP v1.4.0 protocol & config parser ----

    @Test
    fun `P0-1 ocrSelect and barcodeDetect emit valid AutoJs6 6_8_1 APIs`() {
        val proj = Samples.emptyProject("ocr_barcode").copy(
            root = Project.rootBlock().copy(
                children = mapOf(
                    "body" to listOf(
                        newBlock("ocrSelect", mapOf("engine" to ParamValue.Text("paddle"), "var" to ParamValue.Text("txt"))),
                        newBlock("barcodeDetect", mapOf("var" to ParamValue.Text("codes")))
                    )
                )
            )
        )
        val code = CodeGen.code(proj, markers = false)
        assertFalse(code.contains("""ocr.mode("paddle")"""), "ocr.mode 是属性不是函数:\n$code")
        assertTrue(code.contains("""ocr.tap("paddle")""") && code.contains("""ocr.mode = "paddle""""), code)
        assertTrue(code.contains("barcode.detectAll("), "barcode 应优先调用 detectAll:\n$code")
        JsSyntaxTestHelper.assertParses(code, "p0_1_ocr_barcode.js")
    }

    @Test
    fun `P0-2 classifyRpcError and all 13 structured ToolErrorCodes plus consent cooldown`() {
        val pairReq = classifyRpcError(
            buildJsonObject {
                put("code", -32001)
                put("message", "PAIRING_REQUIRED: approve on phone")
            },
            "initialize"
        )
        assertEquals("PAIRING_REQUIRED", pairReq.code)
        val pairDenied = classifyRpcError(
            buildJsonObject {
                put("code", -32002)
                put("message", "PAIRING_DENIED")
            },
            "initialize"
        )
        assertEquals("PAIRING_DENIED", pairDenied.code)

        val allCodes = listOf(
            "TOOL_DISABLED", "PLUGIN_UNAVAILABLE", "HOST_UNAVAILABLE", "A11Y_SERVICE_NOT_RUNNING",
            "NODE_REF_STALE", "NODE_NOT_FOUND", "ACTION_FAILED", "CAPABILITY_DENIED",
            "LIMIT_EXCEEDED", "RATE_LIMITED", "INVALID_ARGUMENTS", "TIMEOUT", "HOST_ERROR"
        )
        for (c in allCodes) {
            val sc = buildJsonObject {
                put("code", c)
                put("message", "msg for $c")
                if (c == "RATE_LIMITED") put("retryAfterMs", 2500)
            }
            val ex = classifyStructuredToolError("ui_click", "", sc)
            assertEquals(c, ex.code)
        }

        val cooldown = classifyStructuredToolError(
            "screen_capture",
            "",
            buildJsonObject {
                put("code", "HOST_ERROR")
                put("message", "screen capture consent cooldown active for 60s")
            }
        )
        assertEquals("SCREEN_CONSENT_COOLDOWN", cooldown.code)
        assertEquals(60_000L, cooldown.retryAfterMs)
    }

    @Test
    fun `P0-3 structured script_run, console_tail cursor and script_list parsers`() {
        val errOutcome = parseScriptRunOutcome(
            """{"executionId":42,"name":"demo.js","status":"error","durationMs":120,"exception":{"message":"ReferenceError: foo is not defined","line":18},"console":[{"id":1,"level":"info","message":"step 1"}]}"""
        )
        assertEquals(42L, errOutcome.executionId)
        assertTrue(errOutcome.isError)
        assertEquals(18, errOutcome.exceptionLine)
        assertEquals(1, errOutcome.consoleEntries.size)

        val page = parseConsoleTailPage(
            """{"entries":[{"id":10,"level":"warn","message":"slow","timestamp":1000}],"nextSinceId":10,"latestId":10,"truncated":false,"evicted":true}"""
        )
        assertEquals(1, page.entries.size)
        assertEquals(10L, page.nextSinceId)
        assertTrue(page.evicted)

        val running = parseScriptList("""{"scripts":[{"executionId":77,"name":"bg.js","state":"running","uptimeMs":3400}]}""")
        assertEquals(1, running.size)
        assertEquals(77L, running[0].executionId)
    }

    @Test
    fun `P0-4 SelectorDialectTranslator maps non-bridge dialects into frozen 16 BridgeSelector keys`() {
        val idC = SelectorDialectTranslator.toBridgeSelector("idContains", "btn_ok")
        assertEquals(JsonPrimitive(".*\\Qbtn_ok\\E.*"), idC["idMatches"])

        val txtM = SelectorDialectTranslator.toBridgeSelector("textMatch", "领[0-9]+豆")
        assertEquals(JsonPrimitive(".*(?:领[0-9]+豆).*"), txtM["textMatches"])

        val starts = SelectorDialectTranslator.toBridgeSelector("descStartsWith", "签到")
        assertEquals(JsonPrimitive("^\\Q签到\\E.*"), starts["descMatches"])

        val node = LayoutNode(
            depth = 2, className = "android.widget.Button", text = "确定", desc = "", id = "com.app:id/ok",
            clickable = true, left = 10, top = 20, right = 110, bottom = 80
        )
        val exact = SelectorDialectTranslator.exactNodeSelector(node)
        assertEquals(JsonPrimitive("com.app:id/ok"), exact["id"])
        assertEquals(JsonPrimitive("确定"), exact["text"])
        assertNotNull(exact["boundsInside"])
    }

    @Test
    fun `P0-6 McpConfigParser parses Claude Code CLI, Codex TOML, VS Code input placeholder and LAN URL`() {
        val claude = McpConfigParser.parse(
            """claude mcp add --transport http autojs6 http://192.168.1.50:9637/mcp --header "Authorization: Bearer tok_claude_123""""
        ).first()
        assertEquals("http://192.168.1.50:9637/mcp", claude.url)
        assertEquals("tok_claude_123", claude.token)

        val codex = McpConfigParser.parse(
            """
            [mcp_servers.autojs6]
            url = "http://192.168.1.60:9637/mcp"
            http_headers = { Authorization = "Bearer tok_codex_456" }
            """.trimIndent()
        ).first()
        assertEquals("http://192.168.1.60:9637/mcp", codex.url)
        assertEquals("tok_codex_456", codex.token)

        val vscode = McpConfigParser.parse(
            """{"servers":{"autojs6":{"type":"http","url":"http://192.168.1.70:9637/mcp","headers":{"Authorization":"Bearer ${'$'}{input:autojs6Token}"}}}}"""
        ).first()
        assertEquals("http://192.168.1.70:9637/mcp", vscode.url)
        assertEquals("", vscode.token, "VS Code \${input:...} 占位符不得当成真实令牌写入")

        val lan = McpConfigParser.parse("http://192.168.1.88:9637/mcp").first()
        assertEquals("http://192.168.1.88:9637/mcp", lan.url)
        assertEquals("", lan.token)
    }

    // ---- Phase 1: 6.8.1 Globals, Lint, Diagnose, Accessibility Recorder, Set-of-Mark ----

    @Test
    fun `P1-1 AutoJs6Globals 6_8_1 symbols and new ScriptLint and Diagnose rules`() {
        assertNotNull(AutoJs6Globals.reservedKind("smartClick"))
        assertNotNull(AutoJs6Globals.reservedKind("dismissPopups"))
        assertNotNull(AutoJs6Globals.reservedKind("select"))
        assertNotNull(AutoJs6Globals.reservedKind("pangu"))
        assertNotNull(AutoJs6Globals.reservedKind("opencc"))
        assertNotNull(AutoJs6Globals.reservedKind("ai"))
        assertNull(AutoJs6Globals.reservedKind("enabled"), "enabled 不应误报遮蔽")

        val lintProj = Samples.emptyProject("lint_681").copy(
            root = Project.rootBlock().copy(
                children = mapOf(
                    "body" to listOf(
                        newBlock(
                            "rawJs",
                            mapOf(
                                "code" to ParamValue.Text(
                                    """
                                    "ui";
                                    let img = images.read("/sdcard/a.png");
                                    let cap = images.captureScreen();
                                    text("确定").findOne();
                                    textMatches("签到").findOne(3000);
                                    sleep(500);
                                    """.trimIndent()
                                )
                            )
                        )
                    )
                )
            )
        )
        val lintIssues = ScriptLint.scan(lintProj)
        val ruleIds = lintIssues.map { it.ruleId }.toSet()
        assertTrue("lint_image_recycle" in ruleIds, "images.read 未 recycle 应告警: $ruleIds")
        assertTrue("lint_unbounded_find_one" in ruleIds, "无参 findOne() 应告警: $ruleIds")
        assertTrue("lint_matches_whole_string" in ruleIds, "纯字面量 textMatches 应提示: $ruleIds")
        assertTrue("lint_ui_thread_blocking" in ruleIds, "ui 模式下阻塞调用应告警: $ruleIds")

        val diagProj = Samples.emptyProject("diag681").copy(
            root = Project.rootBlock().copy(
                children = mapOf(
                    "body" to listOf(
                        newBlock("autoWait"),
                        newBlock("smartClick", mapOf("by" to ParamValue.Text("textMatches"), "value" to ParamValue.Text("立即签到"))),
                        newBlock("selectClick", mapOf("query" to ParamValue.Text("")))
                    )
                )
            )
        )
        val oldDevice = com.autojs6.studio.bridge.DeviceInfo(versionName = "6.7.0", versionCode = "5000")
        val diagIssues = Diagnose.scan(diagProj, oldDevice)
        val diagRules = diagIssues.map { it.ruleId }.toSet()
        assertTrue("matches_whole_string_literal" in diagRules, "字面量 textMatches 应告警: $diagRules")
        assertTrue("empty_select_syntax" in diagRules, "空 selectClick 应告警: $diagRules")
        assertTrue("host_version_too_old" in diagRules, "旧版宿主使用 6.8.1 原生积木应告警: $diagRules")

        // 回归校验：合法 selectClick(query=...) 不得误报 empty_select_syntax
        val validSelectProj = Samples.emptyProject("valid_select").copy(
            root = Project.rootBlock().copy(
                children = mapOf(
                    "body" to listOf(
                        newBlock("autoWait"),
                        newBlock("selectClick", mapOf("query" to ParamValue.Text("text=\"确定\" clickable")))
                    )
                )
            )
        )
        val validSelectIssues = Diagnose.scan(validSelectProj)
        assertFalse(
            validSelectIssues.any { it.ruleId == "empty_select_syntax" },
            "合法 selectClick 不应误报空语法: $validSelectIssues"
        )
    }

    @Test
    fun `P1-2 accessibility recorder script avoids observeTouch and converts rich events`() {
        val script = RecorderAccessibilityScript.DEVICE_SCRIPT
        assertTrue(script.contains("auto.registerEvent"), "无障碍录制应使用 auto.registerEvent")
        assertFalse(script.contains("events.observeTouch"), "无障碍录制不应使用 observeTouch")
        JsSyntaxTestHelper.assertParses(script, "recorder_a11y.js")

        val http = HttpClient(CIO)
        try {
            val rec = RecorderController(McpClient(http)) { }
            assertEquals(RecorderMode.ACCESSIBILITY, rec.state.mode)
            val lines = listOf(
                """{"type":"tap","t":1,"x":500,"y":800,"node":{"text":"签到","id":"","desc":"","className":"android.widget.Button","counts":{"text":1,"id":-1,"desc":-1,"textContains":1}}}""",
                """{"type":"long_click","t":2,"x":500,"y":800,"node":{"text":"删除","id":"","desc":"","className":"android.widget.Button","counts":{"text":1,"id":-1,"desc":-1,"textContains":1}}}""",
                """{"type":"input","t":3,"text":"AutoJs6","node":{"text":"搜索","id":"","desc":"","className":"android.widget.EditText","counts":{"text":1,"id":-1,"desc":-1,"textContains":1}}}""",
                """{"type":"scroll","t":4,"x1":540,"y1":1600,"x2":540,"y2":700,"dur":350}"""
            ).joinToString("\n")
            val events = rec.parseLines(lines)
            assertEquals(4, events.size)
            assertEquals("clickNode", rec.blocksFor(events, 0).first().type)
            assertEquals("longClickNode", rec.blocksFor(events, 1).first().type)
            assertEquals("setTextNode", rec.blocksFor(events, 2).first().type)
            assertEquals("swipeUpList", rec.blocksFor(events, 3).first().type)
        } finally {
            http.close()
        }
    }

    @Test
    fun `P1-3 compact ui_dump parser and Set-of-Mark prompt generation`() {
        val dumpText = """
            window: com.example.app/.MainActivity  snapshot=snap_99  bounds=[0,0][1080,2400]  nodes=2  truncated=false
            #n1 Button "签到" id=com.example.app:id/btn_sign [100,200][400,300] clickable
            #n2 EditText desc="搜索框" [100,350][980,450] editable
        """.trimIndent()
        val parsed = parseCompactUiDump(dumpText)
        assertEquals("snap_99", parsed.snapshotId)
        assertEquals("com.example.app", parsed.packageName)
        assertEquals(2, parsed.nodes.size)
        assertEquals("#n1", parsed.nodes[0].ref)
        assertEquals("签到", parsed.nodes[0].text)
        assertTrue(parsed.nodes[0].clickable)
        assertEquals("#n2", parsed.nodes[1].ref)
        assertTrue(parsed.nodes[1].editable)

        val http = HttpClient(CIO)
        try {
            val llm = LlmClient(http)
            val prompt = llm.buildAgentStepPrompt(
                AgentStepRequest(
                    goal = "点签到",
                    stepNumber = 1,
                    maxSteps = 5,
                    observation = AgentObservation(
                        packageName = "com.example.app",
                        snapshotId = "snap_99",
                        compactTreeText = dumpText,
                        annotatedScreenshot = true
                    ),
                    indexedNodes = emptyList(),
                    history = emptyList(),
                    useVision = true
                )
            )
            assertTrue(prompt.contains("nodeRef"), "Set-of-Mark Prompt 应提示使用 nodeRef:\n$prompt")
            assertTrue(prompt.contains("snap_99") || prompt.contains("#n1"), prompt)
        } finally {
            http.close()
        }
    }

    // ---- Phase 2: All 14 Native 6.8.1 Blocks + AST Round-Trip + @agent Manifest ----

    @Test
    fun `P2-1 all 14 native AutoJs6 6_8_1 blocks generate valid JS and round-trip through AST importer`() {
        val nativeBlocks = listOf(
            newBlock("autoWait"),
            newBlock("launchAndWait", mapOf("pkg" to ParamValue.Text("com.example.app"), "timeout" to ParamValue.Num(10000.0))),
            newBlock("dismissPopups", mapOf("targets" to ParamValue.Text("跳过, 关闭"), "once" to ParamValue.Bool(false), "maxRounds" to ParamValue.Num(3.0))),
            newBlock("smartClick", mapOf("by" to ParamValue.Text("textContains"), "value" to ParamValue.Text("天天签到"), "timeout" to ParamValue.Num(5000.0))),
            newBlock("clickIfExists", mapOf("by" to ParamValue.Text("desc"), "value" to ParamValue.Text("关闭广告"), "timeout" to ParamValue.Num(1200.0))),
            newBlock("clickAny", mapOf("targets" to ParamValue.Text("领取, 确认"), "by" to ParamValue.Text("textContains"), "timeout" to ParamValue.Num(3000.0))),
            newBlock("scrollUntil", mapOf("by" to ParamValue.Text("textMatch"), "value" to ParamValue.Text("任务\\d+"), "direction" to ParamValue.Text("down"), "maxSteps" to ParamValue.Num(8.0), "var" to ParamValue.Text("found"))),
            newBlock("typeInto", mapOf("by" to ParamValue.Text("id"), "value" to ParamValue.Text("search_input"), "text" to ParamValue.Text("AutoJs6"), "clear" to ParamValue.Bool(true), "submit" to ParamValue.Bool(true))),
            newBlock("waitForStable", mapOf("by" to ParamValue.Text("text"), "value" to ParamValue.Text("首页"), "timeout" to ParamValue.Num(6000.0))),
            newBlock("waitForGone", mapOf("by" to ParamValue.Text("textContains"), "value" to ParamValue.Text("加载中"), "timeout" to ParamValue.Num(8000.0))),
            newBlock("backUntil", mapOf("by" to ParamValue.Text("text"), "value" to ParamValue.Text("主页"), "maxTimes" to ParamValue.Num(4.0), "delay" to ParamValue.Num(500.0))),
            newBlock("backToApp", mapOf("pkg" to ParamValue.Text("com.example.app"), "maxTimes" to ParamValue.Num(3.0), "delay" to ParamValue.Num(500.0))),
            newBlock("toggleNode", mapOf("by" to ParamValue.Text("text"), "value" to ParamValue.Text("消息通知"), "checked" to ParamValue.Bool(true), "timeout" to ParamValue.Num(4000.0))),
            newBlock("selectClick", mapOf("query" to ParamValue.Text("text=确定 clickable"), "timeout" to ParamValue.Num(5000.0))),
            newBlock("agentResult", mapOf("expr" to ParamValue.Text("{ ok: true, count: 1 }")))
        )
        for (b in nativeBlocks) {
            assertNotNull(Catalog.byType(b.type), "Catalog 应已注册 ${b.type}")
        }
        val proj = Samples.emptyProject("native681_all").copy(
            root = Project.rootBlock().copy(children = mapOf("body" to nativeBlocks))
        )
        val js = CodeGen.code(proj, markers = false)
        assertFalse(js.contains("var Kit ="), "原生 6.8.1 脚本绝不应内嵌 aj6_kit")
        assertTrue(js.contains("waitForStable(") && js.contains(").sync();"), js)
        assertTrue(js.contains("waitForGone(") && js.contains(").sync();"), js)
        assertTrue(js.contains("ai.agent.result("), js)
        JsSyntaxTestHelper.assertParses(js, "native681_all.js")

        val imported = ScriptImporter.import(js, "reimported")
        val importedTypes = imported.project.root.children["body"].orEmpty().map { it.type }
        val expectedTypes = listOf(
            "autoWait", "launchAndWait", "dismissPopups", "smartClick", "clickIfExists",
            "clickAny", "typeInto", "waitForStable", "waitForGone",
            "backUntil", "backToApp", "toggleNode", "selectClick", "agentResult"
        )
        for (t in expectedTypes) {
            assertTrue(t in importedTypes, "AST 导入应还原原生积木 $t，实际: $importedTypes")
        }
    }

    @Test
    fun `P2-2 AgentManifestEmitter complies with AutoJs6 6_8_1 parser and editor line mapping works`() {
        val meta = AgentExportMeta(
            enabled = true,
            description = "每日签到并上报结果",
            risk = "sensitive",
            confirm = "never",
            timeoutMs = 999_999L,
            params = listOf(
                AgentParamSpec("keyword", "string", required = true, description = "搜索关键词"),
                AgentParamSpec("retries", "integer", required = false, defaultValue = "3", description = "重试次数"),
                AgentParamSpec("bad-name", "string", required = true, description = "非法名应被过滤")
            ),
            tags = listOf("sign", "daily")
        )
        val header = AgentManifestEmitter.emitHeader(meta, "签到")
        assertTrue(header.startsWith("/**\n * @agent\n"))
        assertTrue(header.contains("* @description 每日签到并上报结果"))
        assertTrue(header.contains("* @param {string} keyword 搜索关键词"))
        assertTrue(header.contains("* @param {integer} [retries=3] 重试次数"))
        assertFalse(header.contains("bad-name"))
        assertTrue(header.contains("* @risk sensitive"))
        assertTrue(header.contains("* @confirm before-run"), "sensitive 风险必须强制 before-run")
        assertTrue(header.contains("* @timeout 300000"), "timeout 超上限应截断到 300000")
        assertTrue(header.encodeToByteArray().size <= AgentManifestEmitter.MAX_HEADER_BYTES)

        val b1 = newBlock("autoWait")
        val b2 = newBlock("smartClick", mapOf("by" to ParamValue.Text("text"), "value" to ParamValue.Text("签到")))
        val proj = Samples.emptyProject("agent_demo").copy(
            agentMeta = meta,
            root = Project.rootBlock().copy(children = mapOf("body" to listOf(b1, b2)))
        )
        val code = CodeGen.code(proj, markers = false)
        assertTrue(code.startsWith("/**\n * @agent\n"), "@agent JSDoc 必须位于文件最开头:\n$code")
        JsSyntaxTestHelper.assertParses(code, "agent_demo.js")

        val line1 = lineNumberOfBlockInGeneratedCode(proj, b1.id)
        val line2 = lineNumberOfBlockInGeneratedCode(proj, b2.id)
        assertTrue(line1 > 1 && line2 > line1, "行号应递增: line1=$line1, line2=$line2")
        val cleanLines = code.lines()
        assertTrue(cleanLines[line2 - 1].contains("smartClick("), "第 $line2 行应为 smartClick: ${cleanLines[line2 - 1]}")

        // 回归校验：积木库标题去占位符后无残余介词；agentResult 不进入 AI 白名单
        assertEquals("智能输入", Catalog.cleanName(Catalog.byType("typeInto")!!))
        assertEquals("切换开关", Catalog.cleanName(Catalog.byType("toggleNode")!!))
        assertFalse("agentResult" in com.autojs6.studio.ai.AiWorkflowBuilder.ALLOWED_BLOCK_TYPES)
    }
}
