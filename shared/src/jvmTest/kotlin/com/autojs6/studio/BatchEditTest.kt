package com.autojs6.studio

import com.autojs6.studio.model.Block
import com.autojs6.studio.model.LenientProject
import com.autojs6.studio.model.MemoryProjectStorage
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.TreeOps
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.store.ProjectRepo
import com.autojs6.studio.store.batchTargets
import com.autojs6.studio.store.duplicateSelectedBlocks
import com.autojs6.studio.store.extractSelectionToModule
import com.autojs6.studio.store.removeSelectedBlocks
import com.autojs6.studio.store.shiftSelectedBlocks
import com.autojs6.studio.store.toggleDisabledSelected
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** v1.2.0 多选与批量编辑：删除、复制、跳过、调序、合成模块。 */
class BatchEditTest {

    private fun log(text: String): Block = newBlock("log", mapOf("text" to ParamValue.Text(text)))

    /** a → if{ b1, b2 } → c */
    private fun repo(): Pair<ProjectRepo, Block> {
        val a = log("a")
        val b1 = log("b1")
        val b2 = log("b2")
        val cond = newBlock("if").copy(children = mapOf("body" to listOf(b1, b2)))
        val c = log("c")
        val project = Project(
            name = "批量",
            root = Project.rootBlock().copy(children = mapOf("body" to listOf(a, cond, c)))
        )
        val repo = ProjectRepo(MemoryProjectStorage(LenientProject.encode(project)))
        repo.load()
        return repo to cond
    }

    private fun body(repo: ProjectRepo) = repo.current.root.children.getValue("body")

    @Test
    fun `batch delete removes every selected block and clears the selection`() {
        val (repo, _) = repo()
        val ids = body(repo).map { it.id }.toSet()
        repo.setMultiSelection(ids)

        assertEquals(3, repo.removeSelectedBlocks())
        assertTrue(body(repo).isEmpty())
        assertTrue(repo.multiSelectedIds.isEmpty())
    }

    @Test
    fun `selecting a parent and its child only deletes the parent`() {
        val (repo, cond) = repo()
        val childId = cond.children.getValue("body").first().id
        repo.setMultiSelection(setOf(cond.id, childId))
        assertEquals(listOf(cond.id), repo.batchTargets().map { it.block.id })

        assertEquals(1, repo.removeSelectedBlocks())
        assertEquals(2, body(repo).size)
        assertTrue(TreeOps.find(body(repo), childId) == null)
    }

    @Test
    fun `duplicate inserts copies right after the originals and selects them`() {
        val (repo, cond) = repo()
        val original = body(repo).first().id
        repo.setMultiSelection(setOf(original))

        assertEquals(1, repo.duplicateSelectedBlocks())
        val now = body(repo)
        assertEquals(4, now.size)
        assertEquals(original, now[0].id)
        // 副本紧跟在原块后面，且 id 不一样
        assertTrue(now[1].id != original)
        assertEquals(setOf(now[1].id), repo.multiSelectedIds)

        // 父块（含两个子块）复制时子树一起复制，且新子树换了 id
        repo.setMultiSelection(setOf(cond.id))
        assertEquals(1, repo.duplicateSelectedBlocks())
        val parents = body(repo).filter { it.type == "if" }
        assertEquals(2, parents.size)
        val childIds = parents.flatMap { it.children.getValue("body").map { b -> b.id } }.toSet()
        assertEquals(4, childIds.size)
    }

    @Test
    fun `toggle disabled flips each selected block`() {
        val (repo, cond) = repo()
        repo.setMultiSelection(body(repo).filter { it.type == "log" }.map { it.id }.toSet())
        assertEquals(2, repo.toggleDisabledSelected())
        assertTrue(body(repo).filter { it.type == "log" }.all { it.disabled })
        assertTrue(body(repo).filter { it.type == "if" }.none { it.disabled })

        assertEquals(2, repo.toggleDisabledSelected())
        assertTrue(body(repo).filter { it.type == "log" }.none { it.disabled })
        assertNotNull(TreeOps.find(body(repo), cond.id))
    }

    @Test
    fun `shift moves selected blocks within their sibling list only`() {
        val (repo, _) = repo()
        val first = body(repo).first().id
        repo.setMultiSelection(setOf(first))

        // 第一块不能再上移
        assertEquals(0, repo.shiftSelectedBlocks(-1))
        assertEquals(1, repo.shiftSelectedBlocks(1))
        assertEquals(1, body(repo).indexOfFirst { it.id == first })
    }

    @Test
    fun `contiguous selection turns into a module call`() {
        val (repo, _) = repo()
        val first = body(repo).first()
        val second = body(repo)[1]
        repo.setMultiSelection(setOf(first.id, second.id))

        val module = repo.extractSelectionToModule("选中片段")
        assertNotNull(module)
        val modules = repo.current.modules
        assertEquals(1, modules.size)
        assertEquals(2, modules.first().children.getValue("body").size)

        val now = body(repo)
        assertEquals(2, now.size)
        assertEquals("moduleCall", now[0].type)
        assertEquals(module.id, now[0].params.getValue("module").asText())
    }

    @Test
    fun `non-contiguous or nested selection is refused`() {
        val (repo, cond) = repo()
        val first = body(repo).first().id
        val last = body(repo).last().id
        // 中间隔着一块，合成会改变执行顺序
        repo.setMultiSelection(setOf(first, last))
        assertNull(repo.extractSelectionToModule())

        // 跨层级同理
        repo.setMultiSelection(setOf(body(repo)[1].id, cond.children.getValue("body").first().id))
        assertNull(repo.extractSelectionToModule())
        assertTrue(repo.current.modules.isEmpty())
    }
}
