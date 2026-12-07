package com.autojs6.studio

import com.autojs6.studio.ui.*

import com.autojs6.studio.ai.BlockPatch
import com.autojs6.studio.ai.BlockPatchOp
import com.autojs6.studio.ai.LlmProviderId
import com.autojs6.studio.bridge.BridgeException
import com.autojs6.studio.bridge.McpClient
import com.autojs6.studio.bridge.McpConfigParser
import com.autojs6.studio.bridge.McpImportCheck
import com.autojs6.studio.bridge.SseAccumulator
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.diagnose.Level
import com.autojs6.studio.importer.ScriptImporter
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.MemoryProjectStorage
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.ParamValueSerializer
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.StudioModule
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.platform.Platform
import com.autojs6.studio.runtime.Aj6KitRuntime
import com.autojs6.studio.runtime.RhinoRunEngine
import com.autojs6.studio.runtime.SimRuntime
import com.autojs6.studio.security.Redaction
import com.autojs6.studio.security.UrlSecurity
import com.autojs6.studio.ui.BeginnerCopy
import com.autojs6.studio.ui.StudioState
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class P2FixesTest {

    @Test
    fun nonFiniteNumbersDoNotBreakProjectSave() {
        val json = Json { encodeDefaults = true }
        assertEquals("\"Infinity\"", json.encodeToString(ParamValueSerializer, ParamValue.Num(Double.POSITIVE_INFINITY)))
        assertEquals("\"NaN\"", json.encodeToString(ParamValueSerializer, ParamValue.Num(Double.NaN)))
        // Finite numbers keep their existing encoding.
        assertEquals("1500.0", json.encodeToString(ParamValueSerializer, ParamValue.Num(1500.0)))

        val project = ScriptImporter.import("sleep(1/0);\nsleep(0/0);\nsleep(2*500);", "t").project
        // Must not throw; before the fix this was "Unexpected special floating-point value Infinity".
        val raw = json.encodeToString(Project.serializer(), project)
        json.decodeFromString(Project.serializer(), raw)
    }

    @Test
    fun mcpImportRejectsMetadataAddressesAndHeaderInjection() {
        assertNotNull(McpImportCheck.reject("http://169.254.169.254/mcp", ""))
        assertNotNull(McpImportCheck.reject("http://metadata.google.internal/mcp", ""))
        assertNotNull(McpImportCheck.reject("http://192.168.1.5:9637/mcp", "abc\r\nX-Evil: 1"))
        assertNull(McpImportCheck.reject("http://192.168.1.5:9637/mcp", "abc"))
        assertNull(McpImportCheck.reject("http://127.0.0.1:9637/mcp", ""))
    }

    @Test
    fun mcpClientRefusesMetadataUrlAndOversizedBodies() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/mcp") { ex ->
            ex.requestBody.readBytes()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, 0) // chunked: no Content-Length to short-circuit on
            val chunk = ByteArray(64 * 1024) { ' '.code.toByte() }
            runCatching { ex.responseBody.use { out -> repeat(160) { out.write(chunk) } } } // 10MB
        }
        server.start()
        val http = HttpClient(CIO) { install(HttpTimeout) }
        try {
            val client = McpClient(http)
            client.setUrl("http://169.254.169.254/mcp")
            val blocked = runBlocking { runCatching { client.ping() } }.exceptionOrNull()
            assertContains(blocked?.message.orEmpty(), "元数据")

            client.setUrl("http://127.0.0.1:${server.address.port}/mcp")
            val big = runBlocking { runCatching { client.ping() } }.exceptionOrNull()
            assertContains(big?.message.orEmpty(), "上限")
        } finally {
            http.close()
            server.stop(0)
        }
    }

    @Test
    fun mcpNegotiatesProtocolVersionAndSendsItOnLaterRequests() {
        val requests = Collections.synchronizedList(mutableListOf<Triple<String, String?, String?>>())
        val json = Json { ignoreUnknownKeys = true }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/mcp") { ex ->
            try {
                val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
                val req = json.parseToJsonElement(body).jsonObject
                val method = (req["method"] as? JsonPrimitive)?.content.orEmpty()
                requests.add(
                    Triple(
                        method,
                        ex.requestHeaders.getFirst("MCP-Protocol-Version"),
                        ex.requestHeaders.getFirst("mcp-session-id")
                    )
                )

                fun send(obj: JsonObject, status: Int = 200, session: String? = null) {
                    val bytes = obj.toString().toByteArray(Charsets.UTF_8)
                    ex.responseHeaders.set("Content-Type", "application/json")
                    session?.let { ex.responseHeaders.set("mcp-session-id", it) }
                    ex.sendResponseHeaders(status, bytes.size.toLong())
                    ex.responseBody.use { it.write(bytes) }
                }

                val id = req["id"] ?: JsonPrimitive(1)
                when (method) {
                    "initialize" -> send(
                        buildJsonObject {
                            put("jsonrpc", "2.0")
                            put("id", id)
                            put("result", buildJsonObject {
                                put("protocolVersion", "2025-03-26")
                                put("capabilities", buildJsonObject { })
                            })
                        },
                        session = "sess-1"
                    )
                    "notifications/initialized" -> ex.sendResponseHeaders(202, -1)
                    "tools/list" -> send(buildJsonObject {
                        put("jsonrpc", "2.0")
                        put("id", id)
                        put("result", buildJsonObject { })
                    })
                    else -> send(buildJsonObject {
                        put("jsonrpc", "2.0")
                        put("id", id)
                        put("error", buildJsonObject {
                            put("code", -32601)
                            put("message", "unknown method")
                        })
                    })
                }
            } finally {
                ex.close()
            }
        }
        server.start()
        val http = HttpClient(CIO) { install(HttpTimeout) }
        try {
            val client = McpClient(http)
            val endpoint = "http://127.0.0.1:${server.address.port}/mcp"
            client.setUrl(endpoint)
            runBlocking { client.initialize() }
            assertEquals("2025-03-26", client.protocolVersion)
            assertTrue(client.isReady)
            runBlocking { client.listTools() }

            val byMethod = requests.toList()
            assertNull(
                byMethod.first { it.first == "initialize" }.second,
                "initialize 用 body 协商版本，不应提前带 MCP-Protocol-Version 头"
            )
            assertEquals("2025-03-26", byMethod.first { it.first == "notifications/initialized" }.second)
            assertEquals("2025-03-26", byMethod.first { it.first == "tools/list" }.second)
            assertEquals("sess-1", byMethod.first { it.first == "tools/list" }.third)
        } finally {
            http.close()
            server.stop(0)
        }
    }

    @Test
    fun mcp401DiscardsFailedSessionAndTokenChangeReinitializes() {
        val initCount = AtomicInteger()
        val unauthorized = AtomicBoolean(false)
        val requestLog = Collections.synchronizedList(mutableListOf<Pair<String, String?>>())
        val json = Json { ignoreUnknownKeys = true }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/mcp") { ex ->
            try {
                val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
                val req = json.parseToJsonElement(body).jsonObject
                val method = (req["method"] as? JsonPrimitive)?.content.orEmpty()
                requestLog.add(method to ex.requestHeaders.getFirst("mcp-session-id"))

                fun send(obj: JsonObject, status: Int = 200, session: String? = null) {
                    val bytes = obj.toString().toByteArray(Charsets.UTF_8)
                    ex.responseHeaders.set("Content-Type", "application/json")
                    session?.let { ex.responseHeaders.set("mcp-session-id", it) }
                    ex.sendResponseHeaders(status, bytes.size.toLong())
                    ex.responseBody.use { it.write(bytes) }
                }

                val id = req["id"] ?: JsonPrimitive(1)
                when (method) {
                    "initialize" -> {
                        val n = initCount.incrementAndGet()
                        send(
                            buildJsonObject {
                                put("jsonrpc", "2.0")
                                put("id", id)
                                put("result", buildJsonObject {
                                    put("protocolVersion", McpClient.DEFAULT_PROTOCOL_VERSION)
                                    put("capabilities", buildJsonObject { })
                                })
                            },
                            session = "sess-$n"
                        )
                    }
                    "notifications/initialized" -> ex.sendResponseHeaders(202, -1)
                    "tools/list" -> if (unauthorized.get()) {
                        send(
                            buildJsonObject {
                                put("jsonrpc", "2.0")
                                put("id", id)
                                put("error", buildJsonObject {
                                    put("code", -32001)
                                    put("message", "unauthorized")
                                })
                            },
                            status = 401,
                            session = "evil-session"
                        )
                    } else {
                        send(buildJsonObject {
                            put("jsonrpc", "2.0")
                            put("id", id)
                            put("result", buildJsonObject { })
                        })
                    }
                    else -> send(buildJsonObject {
                        put("jsonrpc", "2.0")
                        put("id", id)
                        put("result", buildJsonObject { })
                    })
                }
            } finally {
                ex.close()
            }
        }
        server.start()
        val http = HttpClient(CIO) { install(HttpTimeout) }
        try {
            val client = McpClient(http)
            val endpoint = "http://127.0.0.1:${server.address.port}/mcp"
            client.setUrl(endpoint)
            client.setAuth("tok-1")
            runBlocking { client.initialize() }
            assertEquals(1, initCount.get())

            unauthorized.set(true)
            val err = runCatching { runBlocking { client.listTools() } }.exceptionOrNull()
            assertTrue(err is BridgeException)
            assertEquals("UNAUTHORIZED", (err as BridgeException).code)
            assertFalse(client.isReady, "401 后必须丢弃就绪状态")

            unauthorized.set(false)
            client.setAuthFor(endpoint, "tok-2")
            runBlocking { client.listTools() }
            assertEquals(2, initCount.get(), "401 后应重新 initialize")
            val secondInit = requestLog.filter { it.first == "initialize" }.last()
            assertNull(secondInit.second, "重新 initialize 不得携带 401 响应里的 session")

            client.setAuthFor(endpoint, "tok-3")
            runBlocking { client.listTools() }
            assertEquals(3, initCount.get(), "令牌变化必须使旧会话失效并重新握手")
        } finally {
            http.close()
            server.stop(0)
        }
    }

    @Test
    fun simulatorFileSystemAndStorageAreBounded() {
        val simFiles = SimRuntime()
        val files = try {
            simFiles.execute(
                """
                var s = 'x';
                for (var i = 0; i < 20; i++) s = s + s;   // 1M chars
                for (var j = 0; j < 20; j++) files.write('/sdcard/f' + j + '.txt', s);
                """.trimIndent()
            )
        } finally {
            simFiles.close()
        }
        assertEquals("error", files.first, files.toString())
        assertContains(files.second.orEmpty(), "上限")

        val simStorage = SimRuntime()
        val storage = try {
            simStorage.execute(
                """
                var st = storages.create('t');
                for (var i = 0; i < 10001; i++) st.put('k' + i, i);
                """.trimIndent()
            )
        } finally {
            simStorage.close()
        }
        assertEquals("error", storage.first, storage.toString())
        assertContains(storage.second.orEmpty(), "上限")

        // Normal use is untouched.
        val simOk = SimRuntime()
        val ok = try {
            simOk.execute("files.write('/sdcard/a.txt', 'hi'); files.append('/sdcard/a.txt', '!');")
        } finally {
            simOk.close()
        }
        assertNotEquals("error", ok.first, ok.toString())
    }

    @Test
    fun funcNameAndCommentsCannotEscapeIntoCode() {
        val proj = Samples.emptyProject("p */ evil(); /*").copy(
            modules = listOf(StudioModule(id = "m1", name = "m", desc = "d */ evil2(); /*"))
        )
        val fn = CodeGen.blockCode(
            newBlock("funcDef", mapOf("name" to ParamValue.Text("f() {} evil(); function g"))), proj
        )
        assertContains(fn, "// 非法标识符已跳过")
        assertFalse(fn.contains('\n'), fn)

        val code = CodeGen.code(proj)
        assertFalse(code.contains("*/ evil"), code)
        assertContains(code, "* / evil();")
        assertContains(code, "* / evil2();")
    }

    @Test
    fun blockPatchRejectsDuplicateIdGuardHijackAndExcessRuntime() {
        val boot = newBlock("kitBoot", mapOf("maxRuntimeMs" to ParamValue.Num(600_000.0)))
        val guard = newBlock("kitGuard")
        val finish = newBlock("kitFinish")
        val mod = StudioModule(id = "m_unused", name = "unused", children = mapOf("body" to emptyList()))
        val proj = Samples.emptyProject("kit").copy(
            root = Project.rootBlock().copy(children = mapOf("body" to listOf(boot, guard, finish))),
            modules = listOf(mod)
        )

        // 1. 禁止重复 ID / 空 ID
        val dupRes = BlockPatch.guardAndApply(
            proj,
            listOf(BlockPatchOp.AddBlock(newBlock("log").copy(id = boot.id)))
        )
        assertFalse(dupRes.accepted, "重复 ID 必须被拒绝")
        val emptyIdRes = BlockPatch.guardAndApply(
            proj,
            listOf(BlockPatchOp.AddBlock(newBlock("log").copy(id = "   ")))
        )
        assertFalse(emptyIdRes.accepted, "空白 ID 必须被拒绝")

        // 2. 禁止将主程序 kitBoot 移花接木到未调用模块后删除主程序 kitBoot
        val hijackRes = BlockPatch.guardAndApply(
            proj,
            listOf(
                BlockPatchOp.AddBlock(newBlock("kitBoot"), parentId = mod.id, slot = "body"),
                BlockPatchOp.RemoveBlock(boot.id)
            )
        )
        assertFalse(hijackRes.accepted, "删除主程序中的 kitBoot 必须被拒绝")

        // 3. 禁止将 kitBoot 超时拉到超过 1 小时硬上限
        val hugeRuntimeRes = BlockPatch.guardAndApply(
            proj,
            listOf(
                BlockPatchOp.AddBlock(newBlock("kitBoot", mapOf("maxRuntimeMs" to ParamValue.Num(999_999_999.0))))
            )
        )
        assertFalse(hugeRuntimeRes.accepted, "超出硬上限的 kitBoot 超时必须被拒绝")

        // 4. 同批先新增再修改新增积木参数应允许
        val added = newBlock("kitClick", mapOf("value" to ParamValue.Text("旧文案")))
        val seqRes = BlockPatch.guardAndApply(
            proj,
            listOf(
                BlockPatchOp.AddBlock(added),
                BlockPatchOp.UpdateParam(added.id, "value", ParamValue.Text("新文案"))
            )
        )
        assertTrue(seqRes.accepted, "同批先增后改应被允许: ${seqRes.errors}")
        assertEquals("新文案", BlockPatch.locateBlock(seqRes.project, added.id)?.params?.get("value")?.asText())

        // 5. 已有 1 个凭据时，新增第 2 个同类型凭据应因频次增加被拦截
        val withSecret = Samples.emptyProject("sec").copy(
            root = Project.rootBlock().copy(
                children = mapOf(
                    "body" to listOf(
                        newBlock("log", mapOf("text" to ParamValue.Text("AKIA1234567890ABCDEF")))
                    )
                )
            )
        )
        val addSecondSecret = BlockPatch.guardAndApply(
            withSecret,
            listOf(BlockPatchOp.AddBlock(newBlock("log", mapOf("text" to ParamValue.Text("AKIA0987654321FEDCBA")))))
        )
        assertFalse(addSecondSecret.accepted, "新增同类明文凭据应被频次差值拦截")
    }

    @Test
    fun diagnoseValidatesKitRegexAndCatalogUsesCorrectSignatures() {
        val proj = Samples.emptyProject("diag").copy(
            root = Project.rootBlock().copy(
                children = mapOf(
                    "body" to listOf(
                        newBlock("kitBoot"),
                        newBlock(
                            "kitWaitFor",
                            mapOf(
                                "by" to ParamValue.Text("text"),
                                "match" to ParamValue.Text("regex"),
                                "value" to ParamValue.Text("[unclosed")
                            )
                        ),
                        newBlock("kitFinish")
                    )
                )
            )
        )
        val issues = Diagnose.scan(proj)
        assertTrue(
            issues.any { it.level == Level.ERROR && it.title.contains("正则表达式无效") },
            "非法 kitWaitFor 正则应被静态诊断拦截: $issues"
        )

        val empty = Samples.emptyProject()
        assertEquals(
            "gesture(320, [2, device.height * 0.5], [device.width * 0.65, device.height * 0.5]);",
            CodeGen.blockCode(newBlock("edgeBackGesture"), empty)
        )
        assertContains(
            CodeGen.blockCode(newBlock("jdCrossApp"), empty),
            "gesture(320, [2, device.height * 0.5], [device.width * 0.65, device.height * 0.5]);"
        )
        assertEquals("back();", CodeGen.blockCode(newBlock("pressKey", mapOf("key" to ParamValue.Text("back"))), empty))
        assertEquals("home();", CodeGen.blockCode(newBlock("pressKey", mapOf("key" to ParamValue.Text("home"))), empty))
        assertEquals("recents();", CodeGen.blockCode(newBlock("pressKey", mapOf("key" to ParamValue.Text("recents"))), empty))
        assertEquals("KeyCode(\"KEYCODE_MENU\");", CodeGen.blockCode(newBlock("pressKey", mapOf("key" to ParamValue.Text("menu"))), empty))

        // launchPackage 导入时不再平白多出 sleep(1500)
        val imp = ScriptImporter.import("app.launchPackage(\"com.jd.jrapp\");", "imp")
        val impCode = CodeGen.code(imp.project, markers = false)
        assertContains(impCode, "app.launchPackage(\"com.jd.jrapp\");")
        assertFalse(impCode.contains("sleep(1500)"), "导入 launchPackage 不应凭空增加 sleep(1500): $impCode")

        // 跨行反引号模板字符串内嵌的语句不应被拆成独立积木
        val tplSrc = "let s = `line1\nsleep(100);\nline3`;"
        val tplImp = ScriptImporter.import(tplSrc, "tpl")
        assertEquals(0, tplImp.mappedCount, "模板字符串内的 sleep 不应被提取为独立积木")
    }

    @Test
    fun simulatorTruthyNegativeSleepAndStorageCharCap() {
        val sim1 = SimRuntime()
        try {
            val rUndef = sim1.execute("assert(undefined, 'undef');")
            assertEquals("error", rUndef.first, "assert(undefined) 必须失败")
            val rNan = sim1.execute("assert(NaN, 'nan');")
            assertEquals("error", rNan.first, "assert(NaN) 必须失败")
            val rSleep = sim1.execute("sleep(100); sleep(-5000);")
            assertEquals("finished", rSleep.first, rSleep.toString())
            assertEquals(100L, sim1.state.clock, "负数 sleep 不得倒扣虚拟时钟")
            val rFindOnce = sim1.execute("assert(text('首页').findOnce() != null, 'findOnce');")
            assertEquals("finished", rFindOnce.first, rFindOnce.toString())
        } finally {
            sim1.close()
        }

        val simCap = SimRuntime()
        try {
            val rCap = simCap.execute(
                """
                var s = 'a';
                for (var i = 0; i < 20; i++) s = s + s;   // 1M chars
                var st = storages.create('big');
                for (var j = 0; j < 20; j++) st.put('k' + j, s);
                """.trimIndent()
            )
            assertEquals("error", rCap.first, rCap.toString())
            assertContains(rCap.second.orEmpty(), "上限")
        } finally {
            simCap.close()
        }
    }

    @Test
    fun sseSplitCrlfBoundaryAndUrlBlockCode() {
        val acc = SseAccumulator()
        val part1 = "data: {\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}\r\n\r".toByteArray()
        val part2 = "\n".toByteArray()
        assertNull(acc.feed(part1, part1.size))
        val payload = acc.feed(part2, part2.size)
        assertNotNull(payload, "跨 chunk 的 \\r\\n\\r + \\n 帧边界必须能被识别")
        assertContains(payload, "\"id\":1")

        val http = HttpClient(CIO) { install(HttpTimeout) }
        try {
            val client = McpClient(http)
            client.setUrl("http://169.254.169.254/mcp")
            val err = runBlocking { runCatching { client.ping() } }.exceptionOrNull() as? BridgeException
            assertNotNull(err)
            assertEquals("INVALID_URL", err.code)
        } finally {
            http.close()
        }
    }

    @Test
    fun redactionSuffixHarKeyAndMcpConfigParserFixes() {
        val txt = Redaction.redactTextPatterns("{\"passwordHash\":\"abc123\",\"secretKey\":\"xyz789\"}").text
        assertFalse(txt.contains("abc123"), txt)
        assertFalse(txt.contains("xyz789"), txt)

        val har = buildJsonObject {
            put("key", "Authorization")
            put("value", "Bearer secret-token-123")
        }
        val rep = Redaction.redactTrafficPayload(har).redactedPayload as JsonObject
        assertEquals("Authorization", (rep["key"] as? JsonPrimitive)?.contentOrNull)
        assertEquals("[REDACTED]", (rep["value"] as? JsonPrimitive)?.contentOrNull)

        val leaked = Redaction.assertNoPlaintextSecrets("Bearer abc+/=1234567890 and AKIA1234567890ABCDEF")
        assertTrue(leaked.any { it.contains("Bearer") }, leaked.toString())
        assertTrue(leaked.any { it.contains("AWS") }, leaked.toString())

        val parsed = McpConfigParser.parse(
            """
            http://192.168.1.9:9637/mcp YWJjZGVmMTIzNDU2==
            http://192.168.1.10:9637/mcp
            token=abc:def=ghi
            """.trimIndent()
        )
        assertEquals(2, parsed.size, parsed.toString())
        assertEquals("YWJjZGVmMTIzNDU2==", parsed[0].token)
        assertEquals("abc:def=ghi", parsed[1].token)

        val httpCheck = UrlSecurity.validateEndpointUrl(
            "http://api.example.com/v1",
            allowLocal = false,
            requireHttpsForPublic = true
        )
        assertFalse(httpCheck.valid, "公网带 Key 请求必须拒绝明文 http://")
    }

    @Test
    fun beginnerCopyEmptyModuleAndAj6KitOcrAndRiskyGuard() {
        val title = BeginnerCopy.issueTitle("模块「测试」是空的")
        assertEquals("有一个模块是空的，调用它什么也不会发生", title)

        val sim = SimRuntime()
        try {
            val script = Aj6KitRuntime.SOURCE + "\n" + """
                var k = Kit.boot({
                    id: 't', name: 't', pkg: 'com.jingdong.app.mall',
                    policy: { riskyActivityRe: 'PayActivity' }
                });
                // 1. OCR 结果仅提供 label（与 SimRuntime / AutoJs6 一致）也能被 ocrFind 命中
                var hit = k.ocrFind('首页');
                assert(hit != null && hit.t === '首页', 'ocrFind 应支持 label 字段');

                // 2. 危险页连续 4 次 back 仍未退出时 guard() 必须返回 false
                currentActivity = function () { return 'com.jingdong.app.mall.PayActivity'; };
                back = function () { return true; };
                assert(k.guard() === false, '无法退出危险页时 guard() 必须返回 false');
            """.trimIndent()
            val (status, err) = sim.execute(script)
            assertEquals("finished", status, "Aj6Kit 测试失败: $err")
        } finally {
            sim.close()
        }
    }

    /**
     * 锁定 OCR 坐标 schema。AutoJs6 的 `ocr.detect()` 返回 `OcrResult[]`，每项是
     * `{ text/label, confidence, bounds: Rect{left,top,right,bottom} }`，bounds 相对
     * **传给 detect 的那张图**（裁剪图从 0,0 开始），因此按 band 裁剪时必须把 band
     * 起点加回 top/bottom。结构来源：AutoJs6 `OcrResult.kt`（text/label/bounds）与
     * MCP Server 插件 `OcrTools.kt`（bounds 为图片像素，screen 为屏幕像素）。
     */
    @Test
    fun ocrBoundsAreImageRelativeAndBandOffsetIsApplied() {
        val sim = SimRuntime()
        try {
            val script = Aj6KitRuntime.SOURCE + "\n" + """
                var k = Kit.boot({ id: 't', name: 't', pkg: 'com.jingdong.app.mall' });
                images.clip = function () { return { width: 1080, height: 300 }; };
                ocr.detect = function () {
                    return [{
                        label: '去签到', text: '去签到', confidence: 0.98,
                        bounds: { left: 40, top: 30, right: 240, bottom: 90 }
                    }];
                };
                var hit = k.ocrFind('去签到', [500, 800]);
                assert(hit != null, '应命中 OCR 行');
                assert(hit.left === 40 && hit.right === 240, 'x 不应被 band 偏移: ' + JSON.stringify(hit));
                assert(hit.top === 530 && hit.bottom === 590, 'y 应加回 band 起点 500: ' + JSON.stringify(hit));
                assert(hit.cy === 560, 'cy 应为屏幕坐标中心: ' + hit.cy);
                assert(hit.w === 200 && hit.h === 60, '宽高应来自 bounds: ' + hit.w + 'x' + hit.h);
            """.trimIndent()
            val (status, err) = sim.execute(script)
            assertEquals("finished", status, "OCR 坐标 schema 测试失败: $err")
        } finally {
            sim.close()
        }
    }

    private class MemPlatform : Platform {
        override val name = "test"
        override val supportsFileDialogs = false
        val files = mutableMapOf<String, String>()
        override fun readTextFile(path: String): String? = files[path]
        override fun writeTextFile(path: String, content: String): Boolean {
            files[path] = content
            return true
        }
        override suspend fun saveTextAs(suggestedName: String, content: String, mimeType: String): String? = null
        override suspend fun openTextFile(extensions: List<String>): Pair<String, String>? = null
        override fun copyToClipboard(text: String) {}
        override fun setWindowTitle(title: String) {}
    }

    @Test
    fun bridgeAndAiConfigsPersistAcrossRestartAndProjectSwitch() {
        val platform = MemPlatform()
        val storage = MemoryProjectStorage()
        val s1 = StudioState(platform, storage, CIO, RhinoRunEngine)
        try {
            s1.init()
            assertTrue(s1.rememberToken, "首次运行应默认开启记住令牌")
            s1.updateBridgeUrl("http://192.168.1.55:9637/mcp")
            s1.updateBridgeToken("tok-autojs-001")
            // 换主机必须清掉旧主机令牌，避免把 .55 的 Bearer 发给 .66
            s1.updateBridgeUrl("http://192.168.1.66:9637/mcp")
            assertEquals("", s1.bridgeToken)
            s1.updateBridgeToken("tok-autojs-001")

            // 切空项目/模板不得冲掉已保存的真机地址
            s1.newProject()
            assertEquals("http://192.168.1.66:9637/mcp", s1.bridgeUrl)

            // AI 抓包与 LLM 配置实时保存
            s1.updateProxyPinUrl("http://192.168.1.66:9127/mcp")
            s1.updateProxyPinToken("tok-proxypin-002")
            s1.updateProxyPinDomainFilter("api.jd.com")
            s1.updateLlmProvider(LlmProviderId.OPENAI_COMPATIBLE)
            s1.updateLlmConfig(
                s1.llmConfig.copy(
                    openAiBaseUrl = "https://api.example.com/v1",
                    openAiApiKey = "sk-test-openai-key",
                    openAiModel = "test-model"
                )
            )
            // 凭据绝不写入非敏感配置文件或工程文件
            assertFalse(platform.files["a6studio.ai.v1"].orEmpty().contains("tok-proxypin-002"))
            assertFalse(platform.files["a6studio.ai.v1"].orEmpty().contains("sk-test-openai-key"))
            assertFalse(storage.loadRaw().orEmpty().contains("tok-autojs-001"))

            // 关闭再重新开启「记住令牌」不得清空刚填的令牌
            s1.changeRememberToken(false)
            assertEquals("tok-autojs-001", s1.bridgeToken)
            assertEquals("{}", platform.files["a6studio.tokens.v1"])
            assertEquals("{}", platform.files["a6studio.tokens.ai.v1"])
            s1.changeRememberToken(true)
            assertEquals("tok-autojs-001", s1.bridgeToken)
            assertContains(platform.files["a6studio.tokens.v1"].orEmpty(), "tok-autojs-001")
            assertContains(platform.files["a6studio.tokens.ai.v1"].orEmpty(), "tok-proxypin-002")
        } finally {
            s1.dispose()
        }

        // 模拟杀进程重启：重建 StudioState 全部字段应完整恢复
        val s2 = StudioState(platform, storage, CIO, RhinoRunEngine)
        try {
            s2.init()
            assertEquals("http://192.168.1.66:9637/mcp", s2.bridgeUrl)
            assertEquals("tok-autojs-001", s2.bridgeToken)
            assertEquals("http://192.168.1.66:9127/mcp", s2.proxyPinUrl)
            assertEquals("tok-proxypin-002", s2.proxyPinToken)
            assertEquals("api.jd.com", s2.proxyPinDomainFilter)
            assertEquals(LlmProviderId.OPENAI_COMPATIBLE, s2.llmProvider)
            assertEquals("https://api.example.com/v1", s2.llmConfig.openAiBaseUrl)
            assertEquals("sk-test-openai-key", s2.llmConfig.openAiApiKey)
            assertEquals("test-model", s2.llmConfig.openAiModel)
        } finally {
            s2.dispose()
        }
    }

    @Test
    fun legacyAiConfigFileWithInlineSecretsMigratesCleanly() {
        val platform = MemPlatform()
        platform.files["a6studio.ai.v1"] = """
            {
              "version": 1,
              "mcpTransport": "http-jsonrpc",
              "proxyPinUrl": "http://192.168.1.17:9127/mcp",
              "proxyPinToken": "legacy-proxypin-token",
              "proxyPinDomainFilter": "ms.jr.jd.com",
              "llmProvider": "openai_compatible",
              "llmConfig": {
                "openAiBaseUrl": "http://192.168.1.12:3425/v1",
                "openAiApiKey": "sk-legacy-key",
                "openAiModel": "aws-quick/smart"
              }
            }
        """.trimIndent()
        val storage = MemoryProjectStorage()
        val state = StudioState(platform, storage, CIO, RhinoRunEngine)
        try {
            state.init()
            assertEquals("http://192.168.1.17:9127/mcp", state.proxyPinUrl)
            assertEquals("legacy-proxypin-token", state.proxyPinToken)
            assertEquals("ms.jr.jd.com", state.proxyPinDomainFilter)
            assertEquals(LlmProviderId.OPENAI_COMPATIBLE, state.llmProvider)
            assertEquals("http://192.168.1.12:3425/v1", state.llmConfig.openAiBaseUrl)
            assertEquals("sk-legacy-key", state.llmConfig.openAiApiKey)
            assertEquals("aws-quick/smart", state.llmConfig.openAiModel)
            // 迁移后旧文件中的明文凭据应被剥离并转入独立凭据文件
            assertFalse(platform.files["a6studio.ai.v1"].orEmpty().contains("legacy-proxypin-token"))
            assertFalse(platform.files["a6studio.ai.v1"].orEmpty().contains("sk-legacy-key"))
            assertContains(platform.files["a6studio.tokens.ai.v1"].orEmpty(), "legacy-proxypin-token")
            assertContains(platform.files["a6studio.tokens.ai.v1"].orEmpty(), "sk-legacy-key")
        } finally {
            state.dispose()
        }
    }

    @Test
    fun proxyPinTokensFollowDeviceSwitches() {
        val platform = MemPlatform()
        val storage = MemoryProjectStorage()
        val state = StudioState(platform, storage, CIO, RhinoRunEngine)
        try {
            state.init()
            val firstUrl = state.proxyPinUrl
            val firstToken = state.proxyPinToken
            assertTrue(firstToken.isNotBlank(), "预置设备应带令牌")

            val meizuUrl = "http://192.168.1.17:9127/mcp"
            state.switchProxyPinDevice(meizuUrl)
            val meizuToken = state.proxyPinToken
            assertTrue(meizuToken.isNotBlank(), "切到第二台应取回它自己的令牌")
            assertNotEquals(firstToken, meizuToken, "不同设备不能复用同一令牌")

            // 令牌按 URL 绑定：切回第一台必须拿回第一台的令牌，而不是上一台残留
            state.switchProxyPinDevice(firstUrl)
            assertEquals(firstUrl, state.proxyPinUrl)
            assertEquals(firstToken, state.proxyPinToken)

            // 删除当前设备时连带删除它的令牌，并回退到剩余设备
            state.switchProxyPinDevice(meizuUrl)
            state.deleteSavedProxyPinDevice(meizuUrl)
            assertNotEquals(meizuUrl, state.proxyPinUrl)
            assertEquals(firstToken, state.proxyPinToken)
            assertFalse(
                platform.files["a6studio.tokens.v1"].orEmpty().contains(meizuToken),
                "删除设备后不应继续保留它的 Bearer"
            )
        } finally {
            state.dispose()
        }
    }

    @Test
    fun presetProxyPinTokenSurvivesRestart() {
        val platform = MemPlatform()
        val storage = MemoryProjectStorage()
        val first = StudioState(platform, storage, CIO, RhinoRunEngine)
        val url: String
        val token: String
        try {
            first.init()
            url = first.proxyPinUrl
            token = first.proxyPinToken
            assertTrue(url.isNotBlank())
            assertTrue(token.isNotBlank(), "首次启动应带入预置 ProxyPin 令牌")
        } finally {
            first.dispose()
        }

        // 第二次启动 AI 配置里没有 proxyPinToken 时，必须从按 URL 保存的令牌表兜底
        val second = StudioState(platform, storage, CIO, RhinoRunEngine)
        try {
            second.init()
            assertEquals(url, second.proxyPinUrl)
            assertEquals(token, second.proxyPinToken)
        } finally {
            second.dispose()
        }
    }

    /**
     * 最近任务卡片标题解析：真机 ui_find 返回的 nodes 每项都带 text，卡片 FrameLayout 的
     * desc 即应用名。验证只取非空标题、顺序保持，并且 clickRecentTask 走 desc 选择器。
     */
    @Test
    fun recentTaskTitlesParseLiveUiFindShapeAndClickUsesDescSelector() {
        val calls = Collections.synchronizedList(mutableListOf<Pair<String, JsonObject>>())
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/mcp") { ex ->
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val req = Json.parseToJsonElement(body).jsonObject
            val method = (req["method"] as? JsonPrimitive)?.content.orEmpty()
            val id = req["id"] ?: JsonPrimitive(1)
            fun send(obj: JsonObject) {
                val bytes = obj.toString().toByteArray(Charsets.UTF_8)
                ex.responseHeaders.set("Content-Type", "application/json")
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
            when (method) {
                "initialize" -> send(buildJsonObject {
                    put("jsonrpc", "2.0"); put("id", id)
                    put("result", buildJsonObject {
                        put("protocolVersion", "2024-11-05")
                        put("capabilities", buildJsonObject { })
                    })
                })
                "notifications/initialized" -> ex.sendResponseHeaders(202, -1)
                "tools/call" -> {
                    val params = req["params"]!!.jsonObject
                    val name = (params["name"] as? JsonPrimitive)?.content.orEmpty()
                    val args = (params["arguments"] as? JsonObject) ?: JsonObject(emptyMap())
                    calls.add(name to args)
                    val text = when (name) {
                        "ui_find" -> buildJsonObject {
                            put("selector", args["selector"] ?: JsonObject(emptyMap()))
                            put("count", 3); put("returned", 3); put("truncated", false)
                            put("nodes", kotlinx.serialization.json.JsonArray(listOf(
                                buildJsonObject {
                                    put("className", "android.widget.TextView")
                                    put("text", "京东金融")
                                    put("id", McpClient.RECENT_TASK_TITLE_VIEW_ID)
                                },
                                buildJsonObject {
                                    put("className", "android.widget.TextView")
                                    put("text", "")
                                },
                                buildJsonObject { put("text", "Edge") },
                                buildJsonObject { put("text", "   ") },
                                buildJsonObject { put("text", "aShell You") }
                            )))
                        }
                        "ui_click" -> buildJsonObject { put("action", "click"); put("performed", true); put("via", "selector") }
                        else -> buildJsonObject { put("ok", true) }
                    }
                    send(buildJsonObject {
                        put("jsonrpc", "2.0"); put("id", id)
                        put("result", buildJsonObject {
                            put("content", kotlinx.serialization.json.JsonArray(listOf(
                                buildJsonObject { put("type", "text"); put("text", text.toString()) }
                            )))
                        })
                    })
                }
                else -> send(buildJsonObject {
                    put("jsonrpc", "2.0"); put("id", id)
                    put("error", buildJsonObject { put("code", -32601); put("message", "unknown method") })
                })
            }
            ex.close()
        }
        server.start()
        val http = HttpClient(CIO) { install(HttpTimeout) }
        try {
            val client = McpClient(http)
            client.setUrl("http://127.0.0.1:${server.address.port}/mcp")
            runBlocking {
                client.initialize()
                val titles = client.recentTaskTitles()
                assertEquals(listOf("京东金融", "Edge", "aShell You"), titles)
                client.clickRecentTask("Edge")
            }
            val find = calls.first { it.first == "ui_find" }.second
            assertEquals(McpClient.RECENT_TASK_TITLE_VIEW_ID, (find["selector"] as JsonObject)["id"].let { (it as JsonPrimitive).content })
            val click = calls.first { it.first == "ui_click" }.second
            assertEquals("Edge", (click["selector"] as JsonObject)["desc"].let { (it as JsonPrimitive).content })
        } finally {
            http.close()
            server.stop(0)
        }
    }

    /**
     * 纵向滚动走真实手势，而不是 ui_scroll。
     *
     * 真机上 ui_scroll 有两个坑：不指定节点时挑到顶部横向标签条/ViewPager，纵向指令变成
     * 左右切标签；指定 WebView 又常常回报成功但页面不动。这里锁定手势方案：坐标来自目标
     * 设备真实分辨率，落点在内容区中部，下滑从下往上、上滑从上往下。
     */
    @Test
    fun verticalScrollUsesGestureInContentAreaWithTargetScreenSize() {
        val calls = Collections.synchronizedList(mutableListOf<Pair<String, JsonObject>>())
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/mcp") { ex ->
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val req = Json.parseToJsonElement(body).jsonObject
            val method = (req["method"] as? JsonPrimitive)?.content.orEmpty()
            val id = req["id"] ?: JsonPrimitive(1)
            fun send(obj: JsonObject) {
                val bytes = obj.toString().toByteArray(Charsets.UTF_8)
                ex.responseHeaders.set("Content-Type", "application/json")
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
            when (method) {
                "initialize" -> send(buildJsonObject {
                    put("jsonrpc", "2.0"); put("id", id)
                    put("result", buildJsonObject {
                        put("protocolVersion", "2024-11-05")
                        put("capabilities", buildJsonObject { })
                    })
                })
                "notifications/initialized" -> ex.sendResponseHeaders(202, -1)
                "tools/call" -> {
                    val params = req["params"]!!.jsonObject
                    val name = (params["name"] as? JsonPrimitive)?.content.orEmpty()
                    val args = (params["arguments"] as? JsonObject) ?: JsonObject(emptyMap())
                    calls.add(name to args)
                    val text = when (name) {
                        // 目标设备：1080x2400 竖屏
                        "screen_state" -> buildJsonObject {
                            put("screenOn", true); put("width", 1080); put("height", 2400)
                            put("orientation", "portrait")
                        }
                        "ui_swipe" -> buildJsonObject { put("action", "swipe"); put("performed", true) }
                        else -> buildJsonObject { put("ok", true) }
                    }
                    send(buildJsonObject {
                        put("jsonrpc", "2.0"); put("id", id)
                        put("result", buildJsonObject {
                            put("content", kotlinx.serialization.json.JsonArray(listOf(
                                buildJsonObject { put("type", "text"); put("text", text.toString()) }
                            )))
                        })
                    })
                }
                else -> send(buildJsonObject {
                    put("jsonrpc", "2.0"); put("id", id)
                    put("error", buildJsonObject { put("code", -32601); put("message", "unknown method") })
                })
            }
            ex.close()
        }
        server.start()
        val http = HttpClient(CIO) { install(HttpTimeout) }
        try {
            val client = McpClient(http)
            client.setUrl("http://127.0.0.1:${server.address.port}/mcp")
            runBlocking {
                client.initialize()
                client.scrollPageVertically(scrollDown = true)
                client.scrollPageVertically(scrollDown = false)
            }
            val swipes = calls.filter { it.first == "ui_swipe" }.map { it.second }
            assertEquals(2, swipes.size, "上下滑都应走手势，不应调用 ui_scroll")
            assertEquals(0, calls.count { it.first == "ui_scroll" }, "手势方案不应再调 ui_scroll")

            fun int(o: JsonObject, k: String) = (o[k] as JsonPrimitive).content.toInt()
            val down = swipes[0]
            val up = swipes[1]
            // 下滑：手指从下往上，页面内容向上走
            assertTrue(int(down, "y1") > int(down, "y2"), "下滑应从下往上滑")
            // 上滑：反过来
            assertTrue(int(up, "y1") < int(up, "y2"), "上滑应从上往下滑")
            // 横向坐标固定在屏幕中线，纵向落在内容区 42%~64%（防甩过头），慢速 620ms 稳停
            assertEquals(540, int(down, "x1"))
            assertEquals(540, int(down, "x2"))
            assertEquals((2400 * 0.42).toInt(), int(down, "y2"))
            assertEquals((2400 * 0.64).toInt(), int(down, "y1"))
            assertEquals(620, int(down, "durationMs"))
        } finally {
            http.close()
            server.stop(0)
        }
    }
}
