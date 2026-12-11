package com.autojs6.studio

import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.StudioModule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 第七轮审查（2026-12-10）：`missing_auto_wait` 按作用域和顺序判断。
 * 旧实现在全工程里找到任意一块等待就不再提示：写在别的模块、嵌在 if 里、排在 UI 操作之后都算数；
 * 而快速修复只看主程序顶层，于是出现「有告警、点修复没反应」。
 */
class AutoWaitScopeTest {
    private fun b(id: String, type: String, vararg kids: Block) =
        Block(id, type, children = if (kids.isEmpty()) emptyMap() else mapOf("body" to kids.toList()))

    private fun project(main: List<Block>, modules: List<StudioModule> = emptyList()) =
        Project(root = Project.rootBlock().copy(children = mapOf("body" to main)), modules = modules)

    private fun warned(p: Project) = Diagnose.scan(p).any { it.ruleId == "missing_auto_wait" }

    @Test
    fun waitBeforeUiAtTopLevelIsEnough() {
        assertFalse(warned(project(listOf(b("w", "autoWait"), b("u", "clickNode")))))
        // UI 操作嵌在容器里时，按它所在的顶层块比较先后
        assertFalse(warned(project(listOf(b("w", "autoWait"), b("i", "if", b("u", "clickNode"))))))
    }

    @Test
    fun waitAfterUiDoesNotCount() {
        assertTrue(warned(project(listOf(b("u", "clickNode"), b("w", "autoWait")))))
    }

    @Test
    fun waitNestedInIfDoesNotCount() {
        assertTrue(warned(project(listOf(b("i", "if", b("w", "autoWait")), b("u", "clickNode")))))
    }

    @Test
    fun waitInsideAModuleDoesNotCoverMainProgram() {
        val m = StudioModule("m1", "M", children = mapOf("body" to listOf(b("w", "autoWait"))))
        assertTrue(warned(project(listOf(b("u", "clickNode")), listOf(m))))
    }

    @Test
    fun mainProgramWaitCoversUiInModules() {
        val m = StudioModule("m1", "M", children = mapOf("body" to listOf(b("u", "clickNode"))))
        assertFalse(warned(project(listOf(b("w", "autoWait")), listOf(m))))
        // 模块自己开头等待也行
        val m2 = StudioModule("m2", "M", children = mapOf("body" to listOf(b("w", "autoWait"), b("u", "clickNode"))))
        assertFalse(warned(project(emptyList(), listOf(m2))))
    }

    @Test
    fun quickFixMovesLateWaitToFrontInsteadOfDoingNothing() {
        val p = project(listOf(b("u", "clickNode"), b("w", "autoWait")))
        val issue = Diagnose.scan(p).single { it.ruleId == "missing_auto_wait" }
        val fixed = assertNotNull(Diagnose.applyQuickFix(p, issue), "排在后面的等待块要能被修复")
        val body = fixed.root.children["body"].orEmpty()
        assertEquals(listOf("w", "u"), body.map { it.id }, "挪动原有等待块，不新增第二块")
        assertFalse(warned(fixed))
        assertNull(Diagnose.applyQuickFix(fixed, issue), "修好之后再点不应改动")
    }

    @Test
    fun quickFixPrependsWhenWaitIsOnlyNested() {
        val p = project(listOf(b("i", "if", b("w", "autoWait")), b("u", "clickNode")))
        val issue = Diagnose.scan(p).single { it.ruleId == "missing_auto_wait" }
        val fixed = assertNotNull(Diagnose.applyQuickFix(p, issue))
        val body = fixed.root.children["body"].orEmpty()
        assertEquals("autoWait", body.first().type)
        assertEquals(3, body.size)
        assertFalse(warned(fixed))
    }
}
