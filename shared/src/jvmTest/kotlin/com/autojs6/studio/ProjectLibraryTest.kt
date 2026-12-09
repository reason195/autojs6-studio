package com.autojs6.studio

import com.autojs6.studio.model.Project
import com.autojs6.studio.model.ProjectStorage
import com.autojs6.studio.store.ProjectLibrary
import com.autojs6.studio.store.ProjectRepo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProjectLibraryTest {
    private class Store : ProjectStorage {
        var raw: String? = null
        var failSaves = false
        val lib = mutableMapOf<String, String>()
        override fun loadRaw() = raw
        override fun saveRaw(json: String) {
            if (failSaves) throw java.io.IOException("disk full")
            raw = json
        }
        override fun librarySlots() = lib.keys.toList()
        override fun libraryRead(slot: String) = lib[slot]
        override fun libraryWrite(slot: String, json: String) { lib[slot] = json }
        override fun libraryDelete(slot: String) { lib.remove(slot) }
    }

    @Test fun createSwitchRoundTrip() {
        val s = Store()
        val repo = ProjectRepo(s)
        repo.load()
        repo.setProject(Project(name = "A", createdAt = 10), "t")
        val lib = ProjectLibrary(s, repo)
        assertNull(lib.createNew("B"))
        assertEquals("B", repo.current.name)
        val a = lib.list().single()
        assertEquals("A", a.name)
        assertNull(lib.switchTo(a.slot))
        assertEquals("A", repo.current.name)
        assertEquals(listOf("B"), lib.list().map { it.name })
        assertEquals(false, repo.canRedo())
    }

    @Test fun duplicateRenameDelete() {
        val s = Store()
        val repo = ProjectRepo(s)
        repo.load()
        repo.setProject(Project(name = "A", createdAt = 10), "t")
        val lib = ProjectLibrary(s, repo)
        lib.duplicateCurrent()
        val copy = lib.list().single()
        assertEquals("A 副本", copy.name)
        lib.rename(copy.slot, "C")
        assertEquals("C", lib.list().single().name)
        lib.delete(copy.slot)
        assertEquals(0, lib.list().size)
        assertEquals("A", repo.current.name)
    }

    @Test fun legacyProjectJsonUntouched() {
        val s = Store()
        s.raw = """{"name":"旧","root":{"id":"root","type":"program"}}"""
        val repo = ProjectRepo(s)
        assertNull(repo.load())
        assertEquals("旧", repo.current.name)
        assertEquals(0, ProjectLibrary(s, repo).list().size)
    }

    /** 切换失败时不能先把库里的源文件删掉：否则目标项目会永久丢失。 */
    @Test fun failedSwitchKeepsLibrarySlotAndOldProject() {
        val s = Store()
        val repo = ProjectRepo(s)
        repo.load()
        repo.setProject(Project(name = "A", createdAt = 10), "t")
        val lib = ProjectLibrary(s, repo)
        assertNull(lib.createNew("B"))
        val a = lib.list().single()
        assertEquals("A", a.name)

        s.failSaves = true
        val err = lib.switchTo(a.slot)
        assertNotNull(err, "保存失败必须报错")
        // 目标项目文件仍在库里，当前项目回到切换前的 B（撤销栈丢了也不能丢数据）。
        assertTrue(lib.list().any { it.name == "A" })
        assertEquals("B", repo.current.name)
    }

    /** 同毫秒 createdAt 的两个工程不能互相覆盖库槽位。 */
    @Test fun duplicateWithSameTimestampDoesNotOverwrite() {
        val s = Store()
        val repo = ProjectRepo(s)
        repo.load()
        repo.setProject(Project(name = "A", createdAt = 10), "t")
        val lib = ProjectLibrary(s, repo)
        assertNull(lib.duplicateCurrent())
        // 人为制造同 createdAt 的第二次复制
        assertNull(lib.duplicateCurrent())
        assertEquals(2, lib.list().size)
    }
}
