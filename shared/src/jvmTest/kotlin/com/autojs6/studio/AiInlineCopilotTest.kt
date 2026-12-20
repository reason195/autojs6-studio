package com.autojs6.studio

import com.autojs6.studio.ai.AiInlineCopilot
import com.autojs6.studio.ai.BlockPatch
import com.autojs6.studio.ai.BlockPatchOp
import com.autojs6.studio.ai.InlineCopilotAction
import com.autojs6.studio.ai.InlineCopilotRequest
import com.autojs6.studio.ai.LlmProviderId
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.TestAction
import com.autojs6.studio.model.TestAssertion
import com.autojs6.studio.model.ProjectTestCase
import com.autojs6.studio.model.ProjectTestSuite
import com.autojs6.studio.model.newBlock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AiInlineCopilotTest {
    private fun projectWith(vararg body: Block): Project =
        Samples.emptyProject("内联测试").let { p ->
            p.copy(root = p.root.copy(children = p.root.children + ("body" to body.toList())))
        }

    private fun draft(raw: String, action: InlineCopilotAction, project: Project, selectedId: String) =
        AiInlineCopilot.parseDraft(
            rawText = raw,
            action = action,
            baseProject = project,
            selectedBlockId = selectedId,
            provider = LlmProviderId.GEMINI,
            model = "m",
            routingNote = "note"
        )

    @Test
    fun `rewrite previews before after and applies only via guarded patch`() {
        val click = newBlock("clickNode", mapOf("by" to ParamValue.Text("text"), "value" to ParamValue.Text("旧按钮"), "timeout" to ParamValue.Num(3000.0)))
        val other = newBlock("toast", mapOf("text" to ParamValue.Text("不受影响")))
        val project = projectWith(click, other)
        val raw = """{"explanation":"改按钮文案","ops":[{"op":"update","blockId":"${click.id}","key":"value","value":"新按钮"}]}"""
        val preview = draft(raw, InlineCopilotAction.REWRITE, project, click.id)
        assertTrue(preview.accepted, preview.errors.joinToString())
        assertTrue(preview.canApply)
        assertEquals(1, preview.changes.size)
        assertTrue(preview.changes.first().text.contains("旧按钮"))
        assertTrue(preview.changes.first().text.contains("新按钮"))
        assertTrue(preview.impactSummary.contains("仅影响所选积木"))
        val after = preview.after!!
        assertEquals("新按钮", BlockPatch.locateBlock(after, click.id)!!.params["value"]!!.asText())
        // 其他步骤与 before 完全一致，且 before 本身未被修改
        assertEquals(other, after.root.children["body"]!![1])
        assertEquals("旧按钮", BlockPatch.locateBlock(project, click.id)!!.params["value"]!!.asText())
    }

    @Test
    fun `inline patch cannot modify another block or inject code`() {
        val click = newBlock("clickNode", mapOf("by" to ParamValue.Text("text"), "value" to ParamValue.Text("A")))
        val other = newBlock("toast", mapOf("text" to ParamValue.Text("B")))
        val project = projectWith(click, other)
        val rawOther = """{"ops":[{"op":"update","blockId":"${other.id}","key":"text","value":"X"}]}"""
        val p1 = draft(rawOther, InlineCopilotAction.REWRITE, project, click.id)
        assertFalse(p1.accepted)
        assertTrue(p1.errors.any { it.contains("只能修改所选积木") })
        assertNull(p1.after)

        val rawExpr = """{"ops":[{"op":"update","blockId":"${click.id}","key":"expr","value":"while(true){}"}]}"""
        val p2 = draft(rawExpr, InlineCopilotAction.REWRITE, project, click.id)
        assertFalse(p2.accepted)
        assertTrue(p2.errors.any { it.contains("表达式") || it.contains("禁止") || it.contains("无参数") })
    }

    @Test
    fun `guard action only inserts whitelisted guard next to selection`() {
        val click = newBlock("clickNode", mapOf("by" to ParamValue.Text("text"), "value" to ParamValue.Text("A")))
        val other = newBlock("toast", mapOf("text" to ParamValue.Text("B")))
        val project = projectWith(click, other)
        val rawBad = """{"ops":[{"op":"add","slot":"body","index":0,"block":{"type":"toast","params":{"text":"插到前面"}}}]}"""
        val bad = draft(rawBad, InlineCopilotAction.ADD_GUARD, project, click.id)
        assertFalse(bad.accepted)
        assertTrue(bad.errors.any { it.contains("补护栏只允许") })

        val rawGood = """{"ops":[{"op":"add","slot":"body","index":1,"block":{"type":"waitForStable","params":{"by":"text","value":"A","timeout":5000}}}]}"""
        val good = draft(rawGood, InlineCopilotAction.ADD_GUARD, project, click.id)
        assertTrue(good.accepted, good.errors.joinToString())
        val body = good.after!!.root.children["body"]!!
        assertEquals(3, body.size)
        assertEquals("waitForStable", body[1].type)
        assertEquals("toast", body[2].type)
    }

    @Test
    fun `explain never changes project and rejects leaked secrets`() {
        val click = newBlock("clickNode", mapOf("by" to ParamValue.Text("text"), "value" to ParamValue.Text("A")))
        val project = projectWith(click)
        val raw = """{"explanation":"这个积木点击 A","ops":[{"op":"update","blockId":"${click.id}","key":"value","value":"X"}]}"""
        val p = draft(raw, InlineCopilotAction.EXPLAIN, project, click.id)
        assertTrue(p.accepted)
        assertFalse(p.canApply)
        assertNull(p.after)
        assertTrue(p.warnings.any { it.contains("忽略") })

        var threw = false
        try {
            draft("""{"explanation":"key sk-fakekey1234567890abcdefghij","ops":[]}""", InlineCopilotAction.EXPLAIN, project, click.id)
        } catch (e: IllegalArgumentException) {
            threw = true
            assertTrue(e.message!!.contains("密钥"))
        }
        assertTrue(threw)
    }

    @Test
    fun `comment action produces client-built comment block`() {
        val click = newBlock("clickNode", mapOf("by" to ParamValue.Text("text"), "value" to ParamValue.Text("A")))
        val project = projectWith(click)
        val raw = """{"explanation":"点击签到按钮","comment":"点击签到\n按钮","ops":[{"op":"add","slot":"body","block":{"type":"rawJs","params":{"code":"x=1"}}}]}"""
        val p = draft(raw, InlineCopilotAction.COMMENT, project, click.id)
        assertTrue(p.accepted, p.errors.joinToString())
        val body = p.after!!.root.children["body"]!!
        assertEquals("comment", body[0].type)
        assertEquals("点击签到 按钮", body[0].params["text"]!!.asText())
        assertEquals(click.type, body[1].type)
    }

    @Test
    fun `prompt only sends selected block and masks secrets and describe mentions target`() {
        val click = newBlock(
            "clickNode",
            mapOf(
                "by" to ParamValue.Text("text"),
                "value" to ParamValue.Text("token=sk-fakekey1234567890abcdefghij phone=13800138000")
            )
        )
        val project = projectWith(click, newBlock("toast", mapOf("text" to ParamValue.Text("PRIVATE_OTHER_BLOCK"))))
        val req = AiInlineCopilot.buildRequest(
            action = InlineCopilotAction.EXPLAIN,
            block = click,
            project = project,
            provider = LlmProviderId.OPENAI_COMPATIBLE
        )
        val bundle = AiInlineCopilot.buildPrompt(req)
        assertFalse(bundle.prompt.contains("PRIVATE_OTHER_BLOCK"))
        assertFalse(bundle.prompt.contains("sk-fakekey1234567890abcdefghij"))
        assertFalse(bundle.prompt.contains("13800138000"))
        val outbound = AiInlineCopilot.describeOutbound(req, LlmProviderId.OPENAI_COMPATIBLE, com.autojs6.studio.ai.LlmConfig(), bundle)
        assertTrue(outbound.contains("OpenAI 兼容"))
        assertTrue(outbound.contains("脱敏"))
        assertTrue(outbound.contains("不含所选积木参数值"))
        // rewrite/guard 动作才携带脱敏后的值，且脱敏计数 > 0
        val rewriteReq = AiInlineCopilot.buildRequest(InlineCopilotAction.REWRITE, click, project)
        val rewriteBundle = AiInlineCopilot.buildPrompt(rewriteReq)
        assertTrue(rewriteBundle.maskedCount > 0)
        assertFalse(rewriteBundle.prompt.contains("13800138000"))
        assertFalse(rewriteBundle.prompt.contains("sk-fake"))
        assertFalse(rewriteBundle.prompt.contains("PRIVATE_OTHER_BLOCK"))
    }
}
