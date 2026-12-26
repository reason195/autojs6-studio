package com.autojs6.studio

import com.autojs6.studio.ai.AiDiagnosisReviewer
import com.autojs6.studio.ai.LlmProviderId
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.diagnose.Issue
import com.autojs6.studio.diagnose.Level
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.newBlock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AiDiagnosisReviewTest {
    private var clickId = ""

    private fun project() = Samples.emptyProject("诊断方案测试").let { p ->
        val click = newBlock("clickNode", mapOf("by" to ParamValue.Text("text"), "value" to ParamValue.Text("去签到")))
        clickId = click.id
        val toast = newBlock("toast", mapOf("text" to ParamValue.Text("完成")))
        p.copy(root = p.root.copy(children = p.root.children + ("body" to listOf(click, toast))))
    }

    @Test
    fun `issue maps to block by id then generated line then log text`() {
        val p = project()
        val body = p.root.children["body"]!!
        val clickId = body[0].id
        val byId = AiDiagnosisReviewer.mapIssueToBlocks(p, Issue(Level.WARN, "t", blockId = clickId))
        assertEquals(clickId, byId?.block?.id)

        // 生成代码行号映射：找 clickNode 对应行号，用带标记代码换算干净行号
        val marked = CodeGen.code(p, markers = true, includeKit = false)
        val lines = marked.lines()
        val markerIdx = lines.indexOfFirst { it == "//@$clickId" }
        assertTrue(markerIdx >= 0)
        val cleanLine = lines.take(markerIdx + 1).count { !it.startsWith("//@") } + 1
        val byLine = AiDiagnosisReviewer.mapIssueToBlocks(
            p,
            Issue(Level.ERROR, "syntax", loc = "生成代码 · 第 $cleanLine 行")
        )
        assertEquals(clickId, byLine?.block?.id)
        assertTrue(byLine?.source?.contains("第 $cleanLine 行") == true, byLine?.source)

        // 日志中的引号文案反查
        val byLog = AiDiagnosisReviewer.mapIssueToBlocks(
            p,
            Issue(Level.ERROR, "操作失败", loc = "项目"),
            logs = listOf("找不到节点「去签到」，等待超时")
        )
        assertEquals(clickId, byLog?.block?.id)
        assertTrue(byLog!!.source.contains("日志"))
    }

    @Test
    fun `review validates each candidate and reports before after and diagnostic delta`() {
        val p = project()
        val body = p.root.children["body"]!!
        val click = body[0]
        val issue = Issue(Level.WARN, "按钮可能不稳定", blockId = click.id, ruleId = "selector-fragile")
        val target = AiDiagnosisReviewer.mapIssueToBlocks(p, issue)!!
        val raw = """
            {
              "explanation": "给出两个方案",
              "candidates": [
                {"title":"补等待","rationale":"更稳","ops":[
                  {"op":"add","slot":"body","block":{"type":"waitForStable","params":{"by":"text","value":"去签到","timeout":5000}}},
                  {"op":"update","blockId":"${click.id}","key":"value","value":"立即签到"}
                ]},
                {"title":"写成 rawJs","rationale":"危险","ops":[
                  {"op":"add","block":{"type":"rawJs","params":{"code":"while(true){}"}}}
                ]},
                {"title":"改动不存在积木","rationale":"无效","ops":[
                  {"op":"update","blockId":"nope","key":"value","value":"x"}
                ]}
              ]
            }
        """.trimIndent()
        val review = AiDiagnosisReviewer.buildReview(
            rawText = raw, issue = issue, baseProject = p, target = target,
            provider = LlmProviderId.GEMINI, model = "gemini-2.5-flash", routingNote = "note"
        )
        assertEquals(3, review.candidates.size)
        val ok = review.candidates[0]
        assertTrue(ok.accepted, ok.errors.joinToString())
        assertNotNull(ok.after)
        assertTrue(ok.changes.any { it.kind == "add" && it.text.contains("waitForStable") })
        assertTrue(ok.changes.any { it.kind == "update" && it.text.contains("立即签到") })
        assertEquals("立即签到", ok.after!!.root.children["body"]!![0].params["value"]!!.asText())
        assertTrue(ok.validationNote.contains("本地校验通过"))
        assertTrue(ok.diagnosticDelta.contains("诊断"))
        val rawJs = review.candidates[1]
        assertFalse(rawJs.accepted)
        assertTrue(rawJs.errors.any { it.contains("rawJs") || it.contains("白名单") || it.contains("未给出") })
        val bad = review.candidates[2]
        assertFalse(bad.accepted)
        assertTrue(bad.errors.any { it.contains("目标积木不存在") })
    }

    @Test
    fun `prompt masks secrets and logs and includes related block context`() {
        val p = project()
        val click = p.root.children["body"]!![0]
        val issue = Issue(Level.WARN, "按钮不稳定", blockId = click.id, ruleId = "selector-fragile", plainReason = "13800138000 可能变")
        val target = AiDiagnosisReviewer.mapIssueToBlocks(p, issue, logs = listOf("err sk-fakekey1234567890abcdefghij"))!!
        val bundle = AiDiagnosisReviewer.buildPrompt(issue, p, target, logs = listOf("err sk-fakekey1234567890abcdefghij", "phone 13800138000"))
        assertFalse(bundle.prompt.contains("13800138000"))
        assertFalse(bundle.prompt.contains("sk-fakekey1234567890abcdefghij"))
        assertTrue(bundle.prompt.contains(click.id))
        assertTrue(bundle.prompt.contains("waitForStable") || bundle.prompt.contains("siblingIds"))
        val outbound = AiDiagnosisReviewer.describeOutbound(issue, bundle, LlmProviderId.OLLAMA, com.autojs6.studio.ai.LlmConfig())
        assertTrue(outbound.contains("Ollama"))
        assertTrue(outbound.contains("本地 Provider"))
        assertTrue(outbound.contains("脱敏"))
    }
}
