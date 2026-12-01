package com.autojs6.studio

import com.autojs6.studio.bridge.SseAccumulator
import com.autojs6.studio.bridge.SseFrames
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.model.MemoryProjectStorage
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.recorder.RecorderState
import com.autojs6.studio.recorder.RecorderStatus
import com.autojs6.studio.security.Redaction
import com.autojs6.studio.store.ProjectRepo
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.runBlocking
import org.mozilla.javascript.Context
import org.mozilla.javascript.EvaluatorException
import org.mozilla.javascript.ScriptableObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 针对 2026-11-30 代码审查报告的回归测试。每条对应报告中的一个具体问题。
 */
class ReviewFixTest {

    /** 只测语法：运行时符号缺失不算失败（与 GeneratedSyntaxTest 同策略）。 */
    private fun parses(source: String): String? {
        val cx = Context.enter()
        return try {
            cx.isInterpretedMode = true
            cx.languageVersion = Context.VERSION_ES6
            val scope = cx.initSafeStandardObjects(null, false) as ScriptableObject
            cx.evaluateString(scope, source, "generated", 1, null)
            null
        } catch (e: EvaluatorException) {
            "${e.details()}（行 ${e.lineNumber()}）"
        } catch (e: Throwable) {
            null // 运行时符号未定义 => 语法解析成功
        } finally {
            Context.exit()
        }
    }

    // ---- 1. 数据丢失：root.type 为空必须备份并进入只读保护 ----
    @Test
    fun `empty root type backs up and blocks saving`() {
        // 构造一个结构完整、仅 root.type 为空的工程 JSON，精确命中 load() 的该分支。
        val broken = Samples.emptyProject().let { p ->
            p.copy(root = p.root.copy(type = ""))
        }
        val json = kotlinx.serialization.json.Json { encodeDefaults = true }
        val raw = json.encodeToString(com.autojs6.studio.model.Project.serializer(), broken)
        val storage = MemoryProjectStorage(raw)
        val repo = ProjectRepo(storage)
        val msg = repo.load()
        assertNotNull(msg, "结构不完整的工程必须给出提示")
        assertTrue(storage.backups.isNotEmpty(), "原内容必须被备份")
        assertFalse(repo.save(), "只读保护期间不得写盘")
        assertEquals(1, storage.backups.size)
    }

    // ---- 2. SSE 通知帧：先收到 notifications/progress，仍要读到真正的 result ----
    @Test
    fun `sse skips notification frames and keeps the answer`() {
        val acc = SseAccumulator()
        val notification = "event: message\ndata: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\",\"params\":{}}\n\n"
        val answer = "event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":8,\"result\":{\"ok\":true}}\n\n"
        val combined = (notification + answer).toByteArray(Charsets.UTF_8)
        // 一次性喂入两帧：feedAnswer 必须跳过通知帧、返回带 result 的应答帧。
        val out = acc.feedAnswer(combined, combined.size)
        assertNotNull(out, "必须跳过通知帧并读到带 result 的应答帧")
        assertTrue(out.contains("\"id\":8"), "返回的是结果帧而不是通知帧")
        assertNull(SseFrames.extractAnswer(notification), "只有通知帧时应返回 null 继续等待")
    }

    // ---- 4. 录制状态：starting / pendingStop 字段可用 ----
    @Test
    fun `recorder state tracks starting and pending stop`() {
        val s = RecorderState()
        assertFalse(s.starting)
        assertFalse(s.pendingStop)
        assertTrue(s.copy(starting = true).starting)
        assertTrue(s.copy(starting = true, pendingStop = true).pendingStop)
        assertEquals(RecorderStatus.IDLE, s.status)
    }

    // ---- 9. studio_get_project 超长字符串不截断（Redaction 层） ----
    @Test
    fun `redaction preserves long content when truncation disabled`() {
        val long = "a".repeat(70_000)
        val res = Redaction.redactTextPatterns(long, allowTruncate = false)
        assertEquals(long, res.text, "关闭截断后必须原样返回超长内容")
        assertFalse(res.truncated)
        assertTrue(Redaction.redactTextPatterns(long).truncated, "默认仍应截断")
    }

    // ---- 9b. studio_get_project 返回完整内容（不被 64KB 截断） ----
    @Test
    fun `local mcp get project returns full long content`() = runBlocking {
        val server = com.autojs6.studio.bridge.DesktopMcpServer(
            getProject = {
                val base = Samples.emptyProject()
                val big = newBlock("rawJs", mapOf("code" to ParamValue.Text("x".repeat(70_000))))
                base.copy(root = base.root.copy(children = mapOf("body" to listOf(big))))
            },
            setProject = {},
            port = 0
        )
        server.start()
        val http = HttpClient(CIO)
        try {
            val client = com.autojs6.studio.bridge.McpClient(http)
            client.setUrl(server.endpointUrl)
            client.setAuth(server.authToken)
            val res = client.callTool("studio_get_project")
            assertFalse(res.text.contains("[TRUNCATED"), "返回给 AI 的工程内容不得被截断")
            assertTrue(res.text.length > 70_000, "超长 rawJs 必须完整返回")
        } finally {
            http.close()
            server.stop()
        }
    }

    // ---- 10. 用户命名重复 let 变量：整段代码仍能解析 ----
    @Test
    fun `duplicate user named let variables still parse`() {
        val base = Samples.emptyProject()
        val body = listOf(
            newBlock("varSet", mapOf("name" to ParamValue.Text("v"), "expr" to ParamValue.Text("1"))),
            newBlock("varSet", mapOf("name" to ParamValue.Text("v"), "expr" to ParamValue.Text("2")))
        )
        val proj = base.copy(root = base.root.copy(children = mapOf("body" to body)))
        val code = CodeGen.code(proj, markers = false)
        assertNull(parses(code), "同作用域两个同名 let 必须被隔离")
    }
}
