package com.autojs6.studio

import com.autojs6.studio.model.LenientProject
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.ProjectStorage
import com.autojs6.studio.model.TreeOps
import com.autojs6.studio.store.ProjectLibrary
import com.autojs6.studio.store.ProjectRepo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 第七轮（2026-12-10）：工程文件的写出格式统一到 [LenientProject.encode]，
 * 读入入口按嵌套深度挡掉超深文件（以前项目库列表 / 切换 / 重命名会被 StackOverflowError 打穿）。
 */
class ProjectFileFormatTest {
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

    /** [levels] 层嵌套的 if 链；每层积木占 3 层 JSON。 */
    private fun nested(levels: Int): String {
        val sb = StringBuilder("""{"name":"深","root":{"id":"root","type":"program","children":{"body":[""")
        repeat(levels) { sb.append("""{"id":"b$it","type":"if","children":{"body":[""") }
        repeat(levels) { sb.append("]}}") }
        sb.append("]}}}")
        return sb.toString()
    }

    @Test
    fun currentProjectAndLibraryWriteIdenticalText() {
        val store = Store()
        val repo = ProjectRepo(store)
        repo.load()
        repo.setProject(Project(name = "甲", createdAt = 123), "测试", snapshot = false)
        assertTrue(repo.save())
        assertTrue(ProjectLibrary(store, repo).stashCurrent())
        val stored = store.lib.values.single()
        assertEquals(store.raw, stored, "project.json 与项目库槽位必须是同一种写法")
        assertEquals(LenientProject.encode(repo.current), stored)
    }

    @Test
    fun encodedFileReadsBackStrictly() {
        val p = Project(name = "乙", createdAt = 7)
        val read = assertNotNull(LenientProject.read(LenientProject.encode(p)))
        assertFalse(read.second, "自己写出的文件不应走宽松修补")
        assertEquals(p, read.first)
    }

    @Test
    fun tooDeepFileIsRejectedWithoutStackOverflow() {
        val deep = nested(5000)
        assertTrue(LenientProject.nestingExceeds(deep))
        assertNull(LenientProject.read(deep))
        assertNull(LenientProject.parse(deep))
        assertNull(LenientProject.strictOrLenientProject(deep))
    }

    @Test
    fun realisticNestingStillLoads() {
        val p = assertNotNull(LenientProject.read(nested(150))).first
        var n = 0
        TreeOps.walk(p.root.children["body"].orEmpty()) { n++ }
        assertEquals(150, n)
    }

    @Test
    fun libraryOperationsSkipTooDeepSlot() {
        val store = Store()
        store.lib["p_bad"] = nested(5000)
        store.lib["p_ok"] = LenientProject.encode(Project(name = "好", createdAt = 99))
        val repo = ProjectRepo(store)
        repo.load()
        val lib = ProjectLibrary(store, repo)
        assertEquals(listOf("好"), lib.list().map { it.name })
        assertEquals("项目文件损坏，无法切换", lib.switchTo("p_bad"))
        assertFalse(lib.rename("p_bad", "新名字"))
        assertTrue("p_bad" in store.lib, "读不出的槽位原样保留，不删不改")
    }

    @Test
    fun bracketsInsideStringsDoNotCount() {
        val s = "{\"name\":\"" + "[".repeat(1000) + "\",\"x\":\"q\\\"{{{\"}"
        assertFalse(LenientProject.nestingExceeds(s, 10))
        assertTrue(LenientProject.nestingExceeds("[".repeat(11), 10))
        assertFalse(LenientProject.nestingExceeds("[".repeat(10) + "]".repeat(10), 10))
    }
}
