package com.autojs6.studio

import com.autojs6.studio.model.Project
import com.autojs6.studio.model.ProjectStorage
import com.autojs6.studio.store.ProjectLibrary
import com.autojs6.studio.store.ProjectRepo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ProjectLibraryTest {
    private class Store : ProjectStorage {
        var raw: String? = null
        val lib = mutableMapOf<String, String>()
        override fun loadRaw() = raw
        override fun saveRaw(json: String) { raw = json }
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
}
