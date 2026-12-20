package com.autojs6.studio

import com.autojs6.studio.ai.AiTestEngineer
import com.autojs6.studio.ai.LlmProviderId
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.ProjectTestCase
import com.autojs6.studio.model.ProjectTestSuite
import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.TestAction
import com.autojs6.studio.model.TestAssertion
import com.autojs6.studio.model.newBlock
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AiTestEngineerTest {
    private fun project(): Project = Samples.emptyProject("测试工程师测试").let { p ->
        val autoWait = newBlock("autoWait")
        val cond = newBlock("if", mapOf("cond" to ParamValue.Text("true")))
        val click = newBlock("clickNode", mapOf("by" to ParamValue.Text("text"), "value" to ParamValue.Text("去签到")))
        val withBranch = cond.copy(children = mapOf("body" to listOf(click), "else" to emptyList()))
        val tryCatch = newBlock("tryCatch").copy(children = mapOf("body" to listOf(newBlock("toast", mapOf("text" to ParamValue.Text("ok")))), "catch" to emptyList()))
        val finish = newBlock("toast", mapOf("text" to ParamValue.Text("完成")))
        p.copy(root = p.root.copy(children = p.root.children + ("body" to listOf(autoWait, withBranch, tryCatch, finish))))
    }

    @Test
    fun `parse requires known assertion kinds and existing blocks`() {
        val p = project()
        val clickId = p.root.children["body"]!![1].children["body"]!![0].id
        val raw = """
          {"name":"草案","cases":[
            {"id":"t1","name":"点签到","actions":[{"kind":"step","blockId":"$clickId","blockType":"clickNode"}],
             "assertions":[
               {"kind":"block_param_equals","blockId":"$clickId","paramKey":"value","expected":"去签到"},
               {"kind":"script_syntax_ok"}
             ]},
            {"id":"t2","name":"坏断言","assertions":[{"kind":"ai_says_pass"}]},
            {"id":"t3","name":"空断言","assertions":[]}
          ]}
        """.trimIndent()
        val draft = AiTestEngineer.parseSuiteText(raw, p, LlmProviderId.GEMINI, "m", "note")
        assertFalse(draft.structurallyValid)
        assertEquals(3, draft.suite.cases.size)
        assertTrue(draft.validationErrors.any { it.contains("ai_says_pass") })
        assertTrue(draft.validationErrors.any { it.contains("没有可执行断言") })
        // 未保存套件时，草案上的覆盖映射仍会列出步骤/分支/异常缺口
        assertEquals(1, draft.coverage.branchTotal)
        assertEquals(1, draft.coverage.exceptionTotal)
        assertTrue(draft.coverage.stepTotal >= 2)
    }

    @Test
    fun `runSuite uses local evaluations only and never treats model text as oracle`() {
        val p = project()
        val body = p.root.children["body"]!!
        val clickId = body[1].children["body"]!![0].id
        val suite = ProjectTestSuite(
            name = "套件",
            cases = listOf(
                ProjectTestCase(
                    id = "ok", name = "通过用例",
                    actions = listOf(TestAction("step", clickId, "clickNode")),
                    assertions = listOf(
                        TestAssertion("block_param_equals", blockId = clickId, paramKey = "value", expected = "去签到"),
                        TestAssertion("project_has_block_type", blockType = "tryCatch"),
                        TestAssertion("script_syntax_ok")
                    )
                ),
                ProjectTestCase(
                    id = "bad", name = "失败用例",
                    assertions = listOf(
                        TestAssertion("block_param_equals", blockId = clickId, paramKey = "value", expected = "不存在"),
                        TestAssertion("static_diag_max", expected = "-1")
                    )
                ),
                ProjectTestCase(
                    id = "unknown", name = "未知断言",
                    assertions = listOf(TestAssertion("model_judged_pass"))
                )
            )
        )
        val r = AiTestEngineer.runSuite(suite, p)
        assertEquals(3, r.total)
        assertEquals(1, r.passed)
        assertTrue(r.results[0].passed && r.results[0].executed)
        assertFalse(r.results[1].passed)
        assertTrue(r.results[1].assertions.all { !it.passed })
        assertFalse(r.results[2].executed)
        assertFalse(r.results[2].passed)
        assertTrue(r.verificationNote.contains("不是真机运行"))
        assertEquals(1, r.coverage.branchTotal)
        assertTrue(r.coverage.items.any { it.category == "异常路径" && it.blockType == "tryCatch" })
    }

    @Test
    fun `project_has_suite assertion is a gap until suite is saved and coverage counts declarations`() {
        val p = project()
        val body = p.root.children["body"]!!
        val clickId = body[1].children["body"]!![0].id
        val finishId = body[3].id
        val suite = ProjectTestSuite(
            cases = listOf(
                ProjectTestCase(
                    id = "c1", name = "检查已存套件",
                    targetBlockIds = listOf(clickId),
                    assertions = listOf(TestAssertion("project_has_suite"))
                ),
                ProjectTestCase(
                    id = "c2", name = "检查收尾",
                    targetBlockIds = listOf(finishId),
                    assertions = listOf(TestAssertion("block_exists", blockId = finishId))
                )
            )
        )
        val before = AiTestEngineer.runSuite(suite, p)
        assertFalse(before.results[0].passed)
        assertTrue(before.coverage.gaps.any { it.blockId == clickId && it.reason.contains("未保存套件") })
        assertTrue(before.coverage.items.any { it.blockId == finishId && it.covered })

        val saved = p.copy(testSuite = suite)
        val after = AiTestEngineer.runSuite(suite, saved)
        assertTrue(after.results[0].passed)
        assertTrue(after.coverage.items.any { it.blockId == clickId && it.covered })
        assertTrue(after.coverage.headline.contains("基于声明关联"))

        // 序列化往返：DSL 进入工程文件可保存/读取
        val enc = com.autojs6.studio.model.LenientProject.encode(saved)
        val decoded = com.autojs6.studio.model.LenientProject.read(enc)
        assertNotNull(decoded)
        assertEquals(suite, decoded.first.testSuite)
        // 旧工程无 testSuite 字段仍可读取（默认 null）
        assertNull(Json { ignoreUnknownKeys = true }.decodeFromString(
            Project.serializer(),
            """{"name":"旧","root":{"id":"root","type":"program"}}"""
        ).testSuite)
    }

    @Test
    fun `suite validation rejects plaintext credentials in generated tests`() {
        val p = project()
        val suite = ProjectTestSuite(
            cases = listOf(
                ProjectTestCase(
                    id = "leak",
                    name = "含密钥断言",
                    assertions = listOf(
                        TestAssertion(
                            kind = "block_param_equals",
                            blockId = p.root.children["body"]!![1].children["body"]!![0].id,
                            paramKey = "value",
                            expected = "sk-" + "fake" + "A".repeat(24)
                        )
                    )
                )
            )
        )
        val (errors, _) = AiTestEngineer.validateSuite(suite, p)
        assertTrue(errors.any { it.contains("疑似明文凭据") }, errors.joinToString())
    }

    @Test
    fun `prompt masks secret values and describe announces provider boundary`() {
        val p = Samples.emptyProject("P").let { base ->
            base.copy(root = base.root.copy(children = base.root.children + (
                "body" to listOf(newBlock("clickNode", mapOf("by" to ParamValue.Text("text"), "value" to ParamValue.Text("token=sk-fakekey1234567890abcdefghij"))))
            )))
        }
        val bundle = AiTestEngineer.buildPrompt(p, "验证 13800138000 登录流程")
        assertFalse(bundle.prompt.contains("sk-fakekey1234567890abcdefghij"))
        assertFalse(bundle.prompt.contains("13800138000"))
        val outbound = AiTestEngineer.describeOutbound("验证", bundle, LlmProviderId.LMSTUDIO, com.autojs6.studio.ai.LlmConfig())
        assertTrue(outbound.contains("LM Studio"))
        assertTrue(outbound.contains("本地 Provider"))
        assertTrue(outbound.contains("脱敏"))
    }
}
