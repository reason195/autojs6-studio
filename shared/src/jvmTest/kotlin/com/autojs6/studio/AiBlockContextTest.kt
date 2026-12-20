package com.autojs6.studio

import com.autojs6.studio.model.Block
import com.autojs6.studio.diagnose.Issue
import com.autojs6.studio.diagnose.Level
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Samples
import com.autojs6.studio.ai.AiWorkflowBuilder
import com.autojs6.studio.ui.aiBlockFocusPrompt
import com.autojs6.studio.ui.aiIssueFocusPrompt
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse

class AiBlockContextTest {
    @Test
    fun `focus prompt names target block but does not copy parameter values`() {
        val block = Block(
            id = "block-42",
            type = "clickNode",
            params = mapOf("value" to ParamValue.Text("private-screen-text"))
        )

        val prompt = aiBlockFocusPrompt(block)
        assertContains(prompt, "block-42")
        assertContains(prompt, "clickNode")
        assertFalse(prompt.contains("private-screen-text"))
    }

    @Test
    fun `block summary marks only the requested focus id`() {
        val first = Block(id = "focus-1", type = "clickNode")
        val second = Block(id = "other-2", type = "sleep")
        val empty = Samples.emptyProject()
        val project = empty.copy(root = empty.root.copy(children = mapOf("body" to listOf(first, second))))

        val summary = AiWorkflowBuilder.summarizeProjectBlocks(project, focusBlockId = first.id)
        assertContains(summary, "[AI_FOCUS id=focus-1]")
        assertFalse(summary.contains("[AI_FOCUS id=other-2]"))
    }

    @Test
    fun `diagnostic focus preserves rule and location for explanation`() {
        val prompt = aiIssueFocusPrompt(
            Issue(
                level = Level.WARN,
                title = "定位器可能不稳定",
                hint = "使用了容易变化的文本",
                loc = "第 3 步",
                blockId = "block-9",
                ruleId = "selector-fragile",
                plainReason = "按钮文案可能随版本变化"
            )
        )

        assertContains(prompt, "selector-fragile")
        assertContains(prompt, "第 3 步")
        assertContains(prompt, "block-9")
        assertContains(prompt, "按钮文案可能随版本变化")
    }
}
