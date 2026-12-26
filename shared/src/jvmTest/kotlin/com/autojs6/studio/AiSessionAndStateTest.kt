package com.autojs6.studio

import com.autojs6.studio.ai.AiInlineCopilot
import com.autojs6.studio.ai.AiSessionLog
import com.autojs6.studio.ai.AiTestDraftPreview
import com.autojs6.studio.ai.AiTestEngineer
import com.autojs6.studio.ai.InlineCopilotAction
import com.autojs6.studio.ai.LlmProviderId
import com.autojs6.studio.ai.LlmConfig
import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.model.MemoryProjectStorage
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.platform.Platform
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.applyAiInlinePreview
import com.autojs6.studio.ui.aiTestResultStale
import com.autojs6.studio.ui.cancelAiDiagnosisCloudSend
import com.autojs6.studio.ui.cancelAiInlineCloudSend
import com.autojs6.studio.ui.cancelAiTestCloudSend
import com.autojs6.studio.ui.clearAiSessionLog
import com.autojs6.studio.ui.openAiDiagnosisReview
import com.autojs6.studio.ui.recordAiSession
import com.autojs6.studio.ui.requestAiDiagnosisPlans
import com.autojs6.studio.ui.requestAiInlineCopilot
import com.autojs6.studio.ui.requestAiTestDraft
import com.autojs6.studio.ui.runAiTestSuite
import com.autojs6.studio.ui.saveAiTestSuiteToProject
import com.autojs6.studio.ui.setAiSessionLogEnabled
import io.ktor.client.engine.cio.CIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AiSessionAndStateTest {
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

    private fun testProject(): Project = Samples.emptyProject("状态测试").let { p ->
        val click = newBlock("clickNode", mapOf("by" to ParamValue.Text("text"), "value" to ParamValue.Text("去签到")))
        val branch = newBlock("if", mapOf("cond" to ParamValue.Text("true"))).copy(
            children = mapOf("body" to listOf(newBlock("toast", mapOf("text" to ParamValue.Text("ok")))), "else" to emptyList())
        )
        val guard = newBlock("tryCatch").copy(
            children = mapOf("body" to listOf(newBlock("toast", mapOf("text" to ParamValue.Text("done")))), "catch" to emptyList())
        )
        p.copy(root = p.root.copy(children = p.root.children + ("body" to listOf(click, branch, guard))))
    }

    private fun newState(platform: MemPlatform): StudioState {
        val s = StudioState(platform, MemoryProjectStorage(), CIO)
        s.aiDisableNetworkForTest = true
        return s
    }

    @Test
    fun `session log masks secrets caps entries and roundtrips`() {
        val entry = AiSessionLog.newEntry(
            kind = "inline_rewrite",
            title = "内联改写",
            provider = "Google Gemini",
            model = "gemini-2.5-flash",
            requestSummary = "value=sk-fakekey1234567890abcdefghij token=abc123 13800138000",
            references = listOf("block:b_1"),
            projectName = "项目",
            status = "previewed",
            verification = "本地护栏校验通过，未应用",
            at = 123456789L
        )
        assertFalse(entry.requestSummary.contains("sk-fakekey1234567890abcdefghij"))
        assertFalse(entry.requestSummary.contains("13800138000"))
        assertTrue(entry.requestSummary.contains("[REDACTED"))
        assertTrue(entry.atText.isNotBlank())

        val encoded = AiSessionLog.encode(listOf(entry))
        assertFalse(encoded.contains("sk-fakekey1234567890abcdefghij"))
        val decoded = AiSessionLog.decodeAny(encoded)
        assertEquals(1, decoded.size)
        assertEquals(entry.id, decoded.first().id)
        assertEquals(entry.requestSummary, decoded.first().requestSummary)

        val many = (1..250).map { entry.copy(id = "s_$it") }
        assertEquals(AiSessionLog.MAX_ENTRIES, AiSessionLog.decode(AiSessionLog.encode(many)).size)

        val attached = AiSessionLog.attachPatchResult(listOf(entry), entry.id, "p_123_1", "已应用，可撤销")
        assertEquals("applied", attached.first().status)
        assertEquals(listOf("p_123_1"), attached.first().appliedPatchIds)
    }

    @Test
    fun `cloud entries require confirmation and cancellation leaves project untouched`() {
        val platform = MemPlatform()
        val s = newState(platform)
        try {
            val p = testProject()
            s.repo.setProjectDirect(p)
            val clickId = p.root.children["body"]!![0].id
            s.repo.select(clickId)
            val geminiSecret = "sk-fakekey1234567890abcdefghij"
            s.aiDisableNetworkForTest = false
            s.llmProvider = LlmProviderId.GEMINI
            s.llmConfig = LlmConfig(geminiApiKey = geminiSecret)

            s.requestAiInlineCopilot(InlineCopilotAction.REWRITE)
            assertNotNull(s.pendingAiInlineCloudPreview, "云端 Provider 必须先弹出脱敏外发确认")
            assertNull(s.aiInlinePreview)
            assertFalse(s.aiInlineBusy)
            assertTrue(s.pendingAiInlineCloudPreview!!.contains("Google Gemini"))
            assertFalse(s.pendingAiInlineCloudPreview!!.contains(geminiSecret))
            s.cancelAiInlineCloudSend()
            assertNull(s.pendingAiInlineCloudPreview)
            assertEquals(p, s.repo.current)

            val issue = Diagnose.scan(p).firstOrNull() ?: com.autojs6.studio.diagnose.Issue(
                level = com.autojs6.studio.diagnose.Level.WARN,
                title = "测试诊断",
                blockId = clickId,
                ruleId = "test-rule"
            )
            s.openAiDiagnosisReview(issue)
            s.requestAiDiagnosisPlans()
            assertNotNull(s.pendingAiDiagCloudPreview)
            assertTrue(s.aiDiagReview?.candidates?.all { it.id == "local-quickfix" } == true)
            s.cancelAiDiagnosisCloudSend()
            assertNull(s.pendingAiDiagCloudPreview)
            assertEquals(p, s.repo.current)

            s.aiTestRequirement = "验证 13800138000"
            s.requestAiTestDraft()
            assertNotNull(s.pendingAiTestCloudPreview)
            assertNull(s.aiTestDraft)
            assertFalse(s.pendingAiTestCloudPreview!!.contains("13800138000"))
            s.cancelAiTestCloudSend()
            assertEquals(p, s.repo.current)
        } finally {
            s.dispose()
        }
    }

    @Test
    fun `local provider skips cloud confirmation and offline failure degrades clearly`() {
        val platform = MemPlatform()
        val s = newState(platform)
        try {
            val p = testProject()
            s.repo.setProjectDirect(p)
            s.repo.select(p.root.children["body"]!![0].id)
            s.llmProvider = LlmProviderId.OLLAMA
            s.requestAiInlineCopilot(InlineCopilotAction.REWRITE)
            assertNull(s.pendingAiInlineCloudPreview, "本地 Provider 不走云端外发确认")
            assertTrue(s.aiInlineStatus.contains("失败"))
            assertNull(s.aiInlinePreview)
            assertEquals(p, s.repo.current)

            s.aiDisableNetworkForTest = false
            s.llmProvider = LlmProviderId.GEMINI
            s.llmConfig = LlmConfig(geminiApiKey = "sk-fakekey1234567890abcdefghij")
            s.requestAiTestDraft()
            assertNotNull(s.pendingAiTestCloudPreview)
            s.cancelAiTestCloudSend()
        } finally {
            s.dispose()
        }
    }

    @Test
    fun `apply inline preview snapshots project records patch and can undo`() {
        val platform = MemPlatform()
        val s = newState(platform)
        try {
            val p = testProject()
            s.repo.setProjectDirect(p)
            val clickId = p.root.children["body"]!![0].id
            s.repo.select(clickId)
            val raw = """{"explanation":"改文案","ops":[{"op":"update","blockId":"$clickId","key":"value","value":"立即签到"}]}"""
            val preview = AiInlineCopilot.parseDraft(
                rawText = raw,
                action = InlineCopilotAction.REWRITE,
                baseProject = p,
                selectedBlockId = clickId,
                provider = LlmProviderId.GEMINI,
                model = "m",
                routingNote = "note"
            )
            assertTrue(preview.canApply)
            s.aiInlinePreview = preview
            s.aiInlineSessionEntryId = s.recordAiSession(
                kind = "inline_rewrite",
                title = "内联改写",
                provider = LlmProviderId.GEMINI,
                model = "m",
                requestSummary = "改写 clickNode",
                references = listOf("block:$clickId"),
                status = "previewed",
                verification = "本地护栏校验通过，未应用"
            )
            assertNotNull(s.aiInlineSessionEntryId)
            s.applyAiInlinePreview()
            assertEquals("立即签到", s.repo.current.root.children["body"]!![0].params["value"]!!.asText())
            val session = s.aiSessionEntries.last()
            assertEquals("applied", session.status)
            assertTrue(session.appliedPatchIds.isNotEmpty())
            assertTrue(platform.files[StudioState.AI_SESSIONS_PATH].orEmpty().contains(session.appliedPatchIds.first()))
            // 撤销恢复原工程
            val label = s.repo.undo()
            assertNotNull(label)
            assertTrue(label.contains("AI 内联"))
            assertEquals("去签到", s.repo.current.root.children["body"]!![0].params["value"]!!.asText())
        } finally {
            s.dispose()
        }
    }

    @Test
    fun `test engineer state validates runs saves and tracks stale results`() {
        val platform = MemPlatform()
        val s = newState(platform)
        try {
            val p = testProject()
            s.repo.setProjectDirect(p)
            val clickId = p.root.children["body"]!![0].id
            val branchId = p.root.children["body"]!![1].id
            val raw = """
              {"name":"本地套件","cases":[
                {"id":"t1","name":"按钮文案","targetBlockIds":["$clickId"],
                 "actions":[{"kind":"step","blockId":"$clickId"}],
                 "assertions":[
                   {"kind":"block_param_equals","blockId":"$clickId","paramKey":"value","expected":"去签到"},
                   {"kind":"script_syntax_ok"}
                 ]},
                {"id":"t2","name":"分支存在","targetBlockIds":["$branchId"],
                 "assertions":[{"kind":"project_has_block_type","blockType":"if"}]}
              ]}
            """.trimIndent()
            val draft = AiTestEngineer.parseSuiteText(raw, s.repo.current, LlmProviderId.GEMINI, "m", "note")
            assertTrue(draft.structurallyValid, draft.validationErrors.joinToString())
            s.aiTestDraft = draft
            s.runAiTestSuite()
            val run = s.aiTestRunResult
            assertNotNull(run)
            assertEquals(2, run.total)
            assertEquals(2, run.passed)
            assertFalse(s.aiTestResultStale())

            s.saveAiTestSuiteToProject()
            assertNotNull(s.repo.current.testSuite)
            assertEquals(2, s.repo.current.testSuite!!.cases.size)
            assertNull(s.aiTestRunResult, "工程写入后旧执行结果必须失效")

            s.runAiTestSuite()
            assertNotNull(s.aiTestRunResult)
            // 改动工程后结果过期
            s.repo.updateParam(clickId, "value", ParamValue.Text("改过的按钮"))
            assertTrue(s.aiTestResultStale())
        } finally {
            s.dispose()
        }
    }

    @Test
    fun `session toggle and clear control persistence and no secret is stored`() {
        val platform = MemPlatform()
        val s = newState(platform)
        try {
            s.repo.setProjectDirect(testProject())
            val openAiSecret = "sk-fakekey1234567890abcdefghij"
            s.llmProvider = LlmProviderId.OPENAI_COMPATIBLE
            s.llmConfig = LlmConfig(openAiApiKey = openAiSecret)
            val id = s.recordAiSession(
                kind = "test_run",
                title = "本地测试执行",
                provider = LlmProviderId.OPENAI_COMPATIBLE,
                model = "gpt-4o-mini",
                requestSummary = "api key sk-fakekey1234567890abcdefghij phone 13800138000",
                references = listOf("case:t1"),
                status = "passed",
                verification = "1/1 通过"
            )
            assertNotNull(id)
            val raw = platform.files[StudioState.AI_SESSIONS_PATH].orEmpty()
            assertTrue(raw.contains(id!!))
            assertFalse(raw.contains("sk-fakekey1234567890abcdefghij"))
            assertFalse(raw.contains("13800138000"))
            assertFalse(raw.contains(openAiSecret))

            s.setAiSessionLogEnabled(false)
            assertNull(s.recordAiSession(kind = "x", title = "y"))
            assertTrue(platform.files[StudioState.AI_CONFIG_PATH].orEmpty().contains("\"sessionLogEnabled\":false"))
            assertEquals(1, s.aiSessionEntries.size)

            s.clearAiSessionLog()
            assertTrue(s.aiSessionEntries.isEmpty())
            assertEquals("[]", platform.files[StudioState.AI_SESSIONS_PATH])
        } finally {
            s.dispose()
        }
    }
}
