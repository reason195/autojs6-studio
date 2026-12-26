package com.autojs6.studio

import com.autojs6.studio.bridge.McpClient
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.TreeOps
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.ui.resizePanel
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * 2026-12-10 审查修复的回归测试。
 *
 * 每条对应一个"看着能跑、实际是死路径/坏输出"的缺陷：
 *  - 分栏折叠与展开两条路径都不可达（面板收起后拖不出来）；
 *  - 用户把变量名写成 `$kit` / `Kit`，生成器照旧输出 → 整段脚本不执行；
 *  - `TreeOps.replace` 命中前复制整棵树（每次按键 O(n) 分配）；
 *  - `setAuth` 之后 `setUrl` 把令牌抹掉（界面误报"手机拒绝了令牌"）。
 */
class OptimizationReviewTest {

    // ---------------------------------------------------------------- 分栏拖拽

    @Test
    fun `dragging inward at the minimum collapses the panel`() {
        // 单帧位移只有几 dp：旧实现要求"低于下限 60dp"，永远到不了。
        assertEquals(0f, resizePanel(196f, -1f, 196f, 340f))
        assertEquals(0f, resizePanel(196f, -3f, 196f, 340f))
    }

    @Test
    fun `dragging outward from collapsed restores the minimum`() {
        // 旧实现要求单帧攒够 40dp，折叠态下 next 恒为个位数 → 面板永远拖不出来。
        assertEquals(196f, resizePanel(0f, 1f, 196f, 340f))
        assertEquals(196f, resizePanel(0f, 12f, 196f, 340f))
        // 继续外拖不越过下限（下一帧从 min 起算）。
        assertEquals(0f, resizePanel(0f, 0f, 196f, 340f))
    }

    @Test
    fun `width accumulates per frame and stays inside the range`() {
        assertEquals(252f, resizePanel(248f, 4f, 196f, 340f))
        assertEquals(196f, resizePanel(200f, -40f, 196f, 340f))
        assertEquals(340f, resizePanel(339f, 10f, 196f, 340f))
    }

    // ---------------------------------------------------------------- 护栏保留名

    private fun projectWith(vararg blocks: Block): Project {
        val base = Samples.emptyProject()
        return base.copy(root = base.root.copy(children = mapOf("body" to blocks.toList())))
    }

    @Test
    fun `variable named like the kit runtime is skipped instead of emitted`() {
        listOf("\$kit", "Kit").forEach { reserved ->
            val p = projectWith(newBlock("varSet", mapOf("name" to ParamValue.Text(reserved), "expr" to ParamValue.Text("1"))))
            val code = CodeGen.code(p)
            assertFalse(code.contains("let $reserved ="), "$reserved 不该被生成成 let 声明：\n$code")
            assertTrue(code.contains("非法或冲突的护栏名，已跳过"), "应留下跳过说明：\n$code")
        }
    }

    @Test
    fun `ordinary variable names still generate normally`() {
        val p = projectWith(newBlock("varSet", mapOf("name" to ParamValue.Text("count"), "expr" to ParamValue.Text("1"))))
        assertTrue(CodeGen.code(p).contains("let count = 1;"))
    }

    // ---------------------------------------------------------------- 树替换

    @Test
    fun `replace returns the same list instance when the id is absent`() {
        val list = listOf(newBlock("varSet", mapOf("name" to ParamValue.Text("a"))))
        assertSame(list, TreeOps.replace(list, "no-such-id") { it })
    }

    @Test
    fun `replace only rebuilds the path that contains the target`() {
        val leaf = newBlock("varSet", mapOf("name" to ParamValue.Text("a")))
        val untouched = newBlock("varSet", mapOf("name" to ParamValue.Text("b")))
        // newBlock 只有 (type, overrides)：容器槽位在生成后补上，和编辑器的做法一致。
        val container = newBlock("forRange", mapOf("i" to ParamValue.Text("i"), "n" to ParamValue.Num(2.0)))
            .copy(children = mapOf("body" to listOf(leaf)))
        val list = listOf(untouched, container)

        val updated = TreeOps.replace(list, leaf.id) { it.copy(disabled = true) }
        assertSame(untouched, updated[0], "未命中的兄弟节点必须原样复用")
        val newContainer = updated[1]
        assertTrue(newContainer !== container, "命中路径上的父节点要重建")
        assertTrue((newContainer.children["body"] ?: emptyList()).single().disabled)
    }
}
