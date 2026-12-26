package com.autojs6.studio

import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.model.MemoryProjectStorage
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Samples
import com.autojs6.studio.model.Templates
import com.autojs6.studio.model.TreeOps
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.store.ProjectRepo
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CodeGenTest {

    @Test
    fun `header and marker comments are emitted`() {
        val p = Samples.emptyProject("T")
        val plain = CodeGen.code(p, markers = false)
        assertContains(plain, "\"auto\";")
        assertTrue(plain.contains("主程序为空"))

        val repo = ProjectRepo(MemoryProjectStorage())
        repo.load()
        repo.setProjectDirect(Samples.emptyProject("MarkerTest").let {
            it.copy(root = it.root.copy(children = mapOf("body" to listOf(
                newBlock("toast", mapOf("text" to ParamValue.Text("hi"))),
                newBlock("sleep", mapOf("ms" to ParamValue.Num(1000.0)))
            ))))
        })
        val marked = CodeGen.code(repo.current, markers = true)
        assertTrue(marked.lines().any { it.matches(Regex("""//@b_[a-z0-9_]+""")) })
    }

    @Test
    fun `selector prefers explicit expression and wraps it`() {
        val exprBlock = newBlock("clickNode", mapOf("expr" to ParamValue.Text("desc(\"更多任务\")")))
        val code = CodeGen.blockCode(exprBlock, Samples.emptyProject())
        assertContains(code, "(desc(\"更多任务\")).findOne(3000)")

        val byBlock = newBlock("clickNode")
        assertContains(CodeGen.blockCode(byBlock, Samples.emptyProject()), "text(\"立即领奖\").findOne(3000)")
    }

    @Test
    fun `string literal quoting matches json`() {
        val b = newBlock("log", mapOf("text" to ParamValue.Text("he said \"hi\"\nand left")))
        assertContains(CodeGen.blockCode(b, Samples.emptyProject()), "log(\"he said \\\"hi\\\"\\nand left\");")
    }

    @Test
    fun `container slots nest with indentation`() {
        val inner = newBlock("log", mapOf("text" to ParamValue.Text("x")))
        val ifBlock = newBlock("if", mapOf("cond" to ParamValue.Text("1 === 1")))
            .copy(children = mapOf("body" to listOf(inner), "else" to emptyList()))
        val code = CodeGen.blockCode(ifBlock, Samples.emptyProject())
        assertEquals(
            "if (1 === 1) {\n  log(\"x\");\n}",
            code
        )
    }

    @Test
    fun `every catalogue block generates without throwing`() {
        val p = Samples.emptyProject()
        val failures = Catalog.all().mapNotNull { def ->
            val b = newBlock(def.type)
            val out = runCatching { CodeGen.blockCode(b, p) }.getOrNull()
            if (out == null || out.isEmpty()) def.type else null
        }
        assertEquals(emptyList(), failures)
    }
}

class StoreTest {

    @Test
    fun `add insert move remove round trip`() {
        val repo = ProjectRepo(MemoryProjectStorage())
        repo.load()
        repo.setProject(Samples.emptyProject("空"), "reset")

        val a = repo.addBlock("comment")
        val b = repo.addBlock("log")
        assertEquals(listOf(a.id, b.id), repo.current.root.children["body"]!!.map { it.id })

        repo.shiftBlock(b.id, -1)
        assertEquals(listOf(b.id, a.id), repo.current.root.children["body"]!!.map { it.id })

        repo.duplicateBlock(a.id)
        assertEquals(3, repo.current.root.children["body"]!!.size)

        repo.removeBlock(a.id)
        assertEquals(2, repo.current.root.children["body"]!!.size)
    }

    @Test
    fun `adding to a selected container goes into its first slot`() {
        val repo = ProjectRepo(MemoryProjectStorage())
        repo.load()
        repo.setProject(Samples.emptyProject("空"), "reset")
        val ifBlock = repo.addBlock("if")
        // ifBlock is selected after add; a new block should land in its "body" slot.
        val inner = repo.addBlock("toast")
        val stored = repo.current.root.children["body"]!!.first()
        assertEquals(ifBlock.id, stored.id)
        assertEquals(listOf(inner.id), stored.children["body"]!!.map { it.id })
    }

    @Test
    fun `undo restores the previous tree`() {
        val repo = ProjectRepo(MemoryProjectStorage())
        repo.load()
        repo.setProject(Samples.emptyProject("空"), "reset")
        repo.addBlock("comment")
        repo.addBlock("log")
        repo.undo()
        assertEquals(1, repo.current.root.children["body"]!!.size)
        repo.undo()
        assertEquals(0, repo.current.root.children["body"]!!.size)
    }

    @Test
    fun `module scope edits stay inside the module`() {
        val repo = ProjectRepo(MemoryProjectStorage())
        repo.load()
        repo.setProject(Samples.emptyProject("空"), "reset")
        repo.addModule("测试模块")
        repo.addBlock("log")
        val fresh = repo.current.modules.single()
        assertEquals("测试模块", fresh.name)
        assertEquals(1, fresh.children["body"]!!.size)
        // The main program is untouched by module-scope edits.
        assertEquals(0, repo.current.root.children["body"]!!.size)
    }

    @Test
    fun `blocks cannot be moved into their own subtree`() {
        val repo = ProjectRepo(MemoryProjectStorage())
        repo.load()
        repo.setProject(Samples.emptyProject("空"), "reset")
        val ifBlock = repo.addBlock("if")
        repo.addBlock("log") // child inside if
        assertTrue(!repo.moveBlock(ifBlock.id, ifBlock.id, "body", 0))
    }

    @Test
    fun `project json round trips`() {
        val storage = MemoryProjectStorage()
        val repo = ProjectRepo(storage)
        repo.load()
        repo.setProjectDirect(Samples.emptyProject("MarkerTest").let {
            it.copy(root = it.root.copy(children = mapOf("body" to listOf(
                newBlock("toast", mapOf("text" to ParamValue.Text("hi"))),
                newBlock("sleep", mapOf("ms" to ParamValue.Num(1000.0)))
            ))))
        })
        repo.addModule("示例子流程")
        repo.addBlock("log")
        val before = repo.current
        repo.save()
        val repo2 = ProjectRepo(storage)
        repo2.load()
        assertEquals(TreeOps.count(before.root.children["body"]!!), TreeOps.count(repo2.current.root.children["body"]!!))
        assertEquals(before.modules.size, repo2.current.modules.size)
        assertTrue(TreeOps.count(repo2.current.root.children["body"]!!) > 0)
        assertEquals(1, repo2.current.modules.size)
    }
}