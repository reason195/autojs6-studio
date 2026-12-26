package com.autojs6.studio

import com.autojs6.studio.model.Block
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.Scope
import com.autojs6.studio.model.StudioModule
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.outline.Outline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** v1.2.0 流程大纲：树展开、折叠、槽位标签、同级顺序。 */
class OutlineTest {

    private fun log(text: String): Block = newBlock("log", mapOf("text" to ParamValue.Text(text)))

    /** a → if{ b1, else: e1 } → c */
    private fun project(): Triple<Project, Block, Block> {
        val a = log("a")
        val b1 = log("b1")
        val e1 = log("e1")
        val cond = newBlock("if").copy(children = mapOf("body" to listOf(b1), "else" to listOf(e1)))
        val c = log("c")
        return Triple(
            Project(
                name = "大纲",
                root = Project.rootBlock().copy(children = mapOf("body" to listOf(a, cond, c))),
                modules = listOf(
                    StudioModule(
                        id = "mod_1",
                        name = "收菜",
                        children = mapOf("body" to listOf(log("m1"), log("m2")))
                    )
                )
            ),
            cond,
            b1
        )
    }

    @Test
    fun `rows follow execution order with depth and slot label`() {
        val (p, cond, b1) = project()
        val body = p.root.children.getValue("body")
        val rows = Outline.rows(p, Scope.Root, emptySet())

        val expected = listOf(
            body[0].id, cond.id, b1.id,
            cond.children.getValue("else").single().id,
            body[2].id
        )
        assertEquals(expected, rows.map { it.id })
    }

    @Test
    fun `nested children are indented and tagged with their slot`() {
        val (p, cond, b1) = project()
        val rows = Outline.rows(p, Scope.Root, emptySet())

        val ifRow = rows.first { it.id == cond.id }
        assertEquals(0, ifRow.depth)
        assertTrue(ifRow.container)
        assertEquals(2, ifRow.childCount)

        val bodyRow = rows.first { it.id == b1.id }
        assertEquals(1, bodyRow.depth)
        assertEquals("", bodyRow.slotLabel)

        val elseRow = rows.first { it.slotLabel == "否则" }
        assertEquals(1, elseRow.depth)
    }

    @Test
    fun `folding a container hides its whole subtree`() {
        val (p, cond, b1) = project()
        val rows = Outline.rows(p, Scope.Root, setOf(cond.id))

        assertTrue(rows.none { it.id == b1.id })
        assertTrue(rows.none { it.slotLabel == "否则" })
        assertEquals(3, rows.size)
        assertTrue(rows.first { it.id == cond.id }.folded)
        // 折叠只影响可见行，块数统计仍是整棵树
        assertEquals(5, Outline.stepCount(p, Scope.Root))
    }

    @Test
    fun `containerIds covers every container in the scope only`() {
        val (p, cond, _) = project()
        assertEquals(setOf(cond.id), Outline.containerIds(p, Scope.Root))
        // 模块里的两块日志都不是容器
        assertTrue(Outline.containerIds(p, Scope.Module("mod_1")).isEmpty())
        assertEquals(2, Outline.stepCount(p, Scope.Module("mod_1")))
    }

    @Test
    fun `sibling movement boundaries are exposed per row`() {
        val (p, cond, _) = project()
        val rows = Outline.rows(p, Scope.Root, emptySet())
        val first = rows[0]
        val middle = rows.first { it.id == cond.id }
        val last = rows.last()

        assertFalse(first.canMoveUp)
        assertTrue(first.canMoveDown)
        assertTrue(middle.canMoveUp)
        assertTrue(middle.canMoveDown)
        assertTrue(last.canMoveUp)
        assertFalse(last.canMoveDown)
    }

    @Test
    fun `scopes list starts with the main program`() {
        val (p, _, _) = project()
        val scopes = Outline.scopes(p)
        assertEquals(Scope.Root, scopes.first().first)
        assertEquals("主程序", scopes.first().second)
        assertEquals(listOf("收菜"), scopes.drop(1).map { it.second })
        assertEquals("模块：收菜", Outline.scopeLabel(p, Scope.Module("mod_1")))
    }

    @Test
    fun `unknown module scope renders empty instead of throwing`() {
        val (p, _, _) = project()
        assertEquals(emptyList(), Outline.rows(p, Scope.Module("mod_gone"), emptySet()))
        assertEquals("已删除的模块", Outline.scopeLabel(p, Scope.Module("mod_gone")))
    }
}
