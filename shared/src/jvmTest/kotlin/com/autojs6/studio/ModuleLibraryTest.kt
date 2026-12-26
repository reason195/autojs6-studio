package com.autojs6.studio

import com.autojs6.studio.model.Block
import com.autojs6.studio.model.LenientProject
import com.autojs6.studio.model.MemoryProjectStorage
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.StudioModule
import com.autojs6.studio.model.TreeOps
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.platform.HeadlessPlatform
import com.autojs6.studio.platform.Platform
import com.autojs6.studio.store.MODULE_LIBRARY_LIMIT
import com.autojs6.studio.store.ModuleLibraryStore
import com.autojs6.studio.store.SavedModule
import com.autojs6.studio.store.moduleLibraryEntry
import com.autojs6.studio.store.withSavedModule
import com.autojs6.studio.store.withoutSavedModule
import com.autojs6.studio.store.ProjectRepo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** v1.2.0 模块库：收藏条目、去重、导入时换 id、插入调用。 */
class ModuleLibraryTest {

    private class Files : Platform by HeadlessPlatform {
        val files = mutableMapOf<String, String>()
        override fun readTextFile(path: String) = files[path]
        override fun writeTextFile(path: String, content: String): Boolean {
            files[path] = content
            return true
        }
    }

    private fun log(text: String): Block = newBlock("log", mapOf("text" to ParamValue.Text(text)))

    private fun module(id: String = "mod_x", name: String = "过弹窗"): StudioModule = StudioModule(
        id = id,
        name = name,
        children = mapOf("body" to listOf(log("a"), log("b")))
    )

    @Test
    fun `saved entry keeps the module body and counts blocks`() {
        val entry = moduleLibraryEntry(module(), source = "签到项目", at = 100L)
        assertEquals("过弹窗", entry.name)
        assertEquals("签到项目", entry.source)
        assertEquals(2, entry.blocks().size)
        assertEquals(2, entry.blockCount)
    }

    @Test
    fun `saving the same module twice updates instead of duplicating`() {
        val first = moduleLibraryEntry(module(), "甲", 1)
        val second = moduleLibraryEntry(module(), "乙", 2)
        val list = listOf(first).withSavedModule(second)
        assertEquals(1, list.size)
        assertEquals(2L, list.first().savedAt)
        assertEquals("乙", list.first().source)
    }

    @Test
    fun `library is capped and delete removes only the matching snapshot`() {
        var list = emptyList<SavedModule>()
        (1..MODULE_LIBRARY_LIMIT + 5).forEach { i ->
            list = list.withSavedModule(moduleLibraryEntry(module(id = "mod_$i", name = "模块$i"), "p", i.toLong()))
        }
        assertEquals(MODULE_LIBRARY_LIMIT, list.size)

        val target = list.first()
        val after = list.withoutSavedModule(target.id, target.savedAt)
        assertEquals(MODULE_LIBRARY_LIMIT - 1, after.size)
        // 同名但不同快照（savedAt 不同）不会被误删
        assertTrue(list.withoutSavedModule(target.id, target.savedAt + 1).size == MODULE_LIBRARY_LIMIT)
    }

    @Test
    fun `store round-trips and tolerates broken files`() {
        val files = Files()
        val store = ModuleLibraryStore(files)
        val list = listOf(moduleLibraryEntry(module(), "p", 9))
        assertTrue(store.save(list))
        assertEquals(1, store.load().size)

        files.files[ModuleLibraryStore.PATH] = "[]"
        assertTrue(store.load().isEmpty())
        files.files[ModuleLibraryStore.PATH] = "{oops"
        assertTrue(store.load().isEmpty())
    }

    @Test
    fun `importing a module reassigns block ids to avoid collisions`() {
        val repo = ProjectRepo(MemoryProjectStorage(LenientProject.encode(Project(name = "目标"))))
        repo.load()
        val saved = moduleLibraryEntry(module(id = "mod_src"), "来源项目", 1)

        val imported = repo.importModule(saved.name, saved.blocks(), saved.args, saved.desc)
        val body = imported.children.getValue("body")
        assertEquals(2, body.size)
        // id 必须换掉：直接搬过来会和来源工程里的同名 id 撞车
        assertNotEquals("mod_src", imported.id)
        val originalIds = module(id = "mod_src").children.getValue("body").map { it.id }.toSet()
        assertTrue(body.none { it.id in originalIds })
        assertEquals(listOf(imported.id), repo.current.modules.map { it.id })
    }

    @Test
    fun `importing a same-named module gets a unique name`() {
        val repo = ProjectRepo(MemoryProjectStorage(LenientProject.encode(Project(name = "目标"))))
        repo.load()
        val first = repo.importModule("过弹窗", listOf(log("a")))
        val second = repo.importModule("过弹窗", listOf(log("b")))
        assertNotEquals(first.name, second.name)
    }

    @Test
    fun `inserting a module call appends a resolvable block`() {
        val repo = ProjectRepo(MemoryProjectStorage(LenientProject.encode(Project(name = "目标"))))
        repo.load()
        val imported = repo.importModule("过弹窗", listOf(log("a")))

        val block = repo.addModuleCall(imported.id)
        assertNotNull(block)
        assertEquals("moduleCall", block.type)
        assertEquals(imported.id, block.params.getValue("module").asText())
        assertEquals(block.id, repo.current.root.children.getValue("body").last().id)

        // 不存在的模块不插入死引用
        assertNull(repo.addModuleCall("mod_missing"))
        assertEquals(1, TreeOps.count(repo.current.root.children.getValue("body")))
    }
}
