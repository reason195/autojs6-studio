package com.autojs6.studio

import com.autojs6.studio.model.LenientProject
import com.autojs6.studio.model.MemoryProjectStorage
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.ProjectStorage
import com.autojs6.studio.store.ProjectLibrary
import com.autojs6.studio.store.ProjectRepo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 第七轮审查（2026-12-10）：解析 / 诊断。
 * 工程文件的宽松读取（缺 id、null 字段、数组参数……）与 rawJs 扫描器对正则字面量的识别。
 */
class SeventhRoundFixesTest {
    private class Store : ProjectStorage {
        var raw: String? = null
        var backup: String? = null
        val lib = mutableMapOf<String, String>()
        override fun loadRaw() = raw
        override fun saveRaw(json: String) { raw = json }
        override fun loadBackupRaw() = backup
        override fun librarySlots() = lib.keys.toList()
        override fun libraryRead(slot: String) = lib[slot]
        override fun libraryWrite(slot: String, json: String) { lib[slot] = json }
        override fun libraryDelete(slot: String) { lib.remove(slot) }
    }

    private fun projectWith(blockJson: String): String =
        """{"root":{"id":"r","type":"program","children":{"body":[$blockJson]}}}"""

    private fun bodyOf(p: Project) = p.root.children["body"].orEmpty()

    // ---- 宽松读取：结构不规范的工程文件 ------------------------------------------------

    @Test
    fun lenientReadRepairsMissingId() {
        val p = LenientProject.read(projectWith("""{"type":"sleep","params":{"ms":500}}"""))
        assertNotNull(p)
        assertTrue(p.second, "缺 id 的文件必须标记为已修补")
        val b = bodyOf(p.first).single()
        assertTrue(b.id.isNotBlank(), "缺 id 时要补一个新 id")
        assertEquals(ParamValue.Num(500.0), b.params["ms"])
    }

    @Test
    fun lenientReadAssignsDistinctIdsWhenSeveralAreMissing() {
        val p = LenientProject.read(projectWith("""{"type":"sleep"},{"id":null,"type":"sleep"}"""))
        assertNotNull(p)
        val ids = bodyOf(p.first).map { it.id }
        assertEquals(2, ids.size)
        assertEquals(2, ids.toSet().size, "两块缺 id 的积木不能拿到同一个 id")
        assertTrue(ids.all { it.isNotBlank() })
    }

    @Test
    fun lenientReadTreatsNullParamsAndChildrenAsEmpty() {
        val p = LenientProject.read(projectWith("""{"id":"b1","type":"if","params":null,"children":null}"""))
        assertNotNull(p)
        assertTrue(p.second)
        val b = bodyOf(p.first).single()
        assertEquals("b1", b.id)
        assertTrue(b.params.isEmpty())
        assertTrue(b.children.isEmpty())
    }

    @Test
    fun lenientReadDropsJunkChildrenAndEmptyTypes() {
        val p = LenientProject.read(projectWith("""5,null,{"id":"b1","type":"sleep"},{"id":"b2","type":null}"""))
        assertNotNull(p)
        val body = bodyOf(p.first)
        assertEquals(listOf("b1"), body.map { it.id }, "非对象子项和空 type 的积木丢弃，其余保留")
    }

    @Test
    fun lenientReadKeepsArrayParamAsJsonText() {
        val p = LenientProject.read(projectWith("""{"id":"b1","type":"sleep","params":{"ms":[1,2]}}"""))
        assertNotNull(p)
        assertEquals(ParamValue.Text("[1,2]"), bodyOf(p.first).single().params["ms"])
    }

    @Test
    fun lenientReadKeepsValidFileUntouched() {
        val raw = projectWith("""{"id":"b1","type":"sleep","params":{"ms":5}}""")
        val p = LenientProject.read(raw)
        assertNotNull(p)
        assertFalse(p.second, "格式规范的文件不应被标记为修补过")
        assertEquals("b1", bodyOf(p.first).single().id)
        assertEquals(ParamValue.Num(5.0), bodyOf(p.first).single().params["ms"])
    }

    @Test
    fun lenientReadReturnsNullForNonProjectJson() {
        assertNull(LenientProject.read("not json at all"))
        assertNull(LenientProject.read("[]"), "顶层不是对象的 JSON 不是工程")
        assertNull(LenientProject.read("""{"root":{"type":""}}"""), "root 没有 type 的不是工程")
    }

    @Test
    fun lenientReadRepairsModulesAndBridge() {
        val raw = """{"name":"x","root":{"id":"r","type":"program"},"modules":[{"name":"M","children":{"body":[{"type":"sleep"}]}}],"bridge":{"url":"u","devices":[{"url":"d"}]}}"""
        val p = LenientProject.read(raw) ?: fail("应当读出工程")
        assertTrue(p.second)
        val m = p.first.modules.single()
        assertTrue(m.id.isNotBlank(), "模块缺 id 时补一个")
        assertEquals(1, m.children["body"].orEmpty().size)
        assertEquals("u", p.first.bridge.url)
        assertEquals("d", p.first.bridge.devices.single().url)
    }

    @Test
    fun lenientResultCanBeResaved() {
        val raw = projectWith("""{"type":"sleep","params":{"ms":500}}""")
        val p = LenientProject.read(raw) ?: fail("应当读出工程")
        val text = kotlinx.serialization.json.Json.encodeToString(Project.serializer(), p.first)
        val again = LenientProject.read(text)
        assertNotNull(again)
        assertFalse(again.second, "重新保存后的文件应当能严格解析")
        assertEquals(p.first, again.first)
    }

    // ---- 各个读入口都走宽松读取 ------------------------------------------------------

    @Test
    fun repoLoadRepairsFileInsteadOfReadonlyMode() {
        val storage = MemoryProjectStorage(projectWith("""{"type":"sleep","params":{"ms":500}}"""))
        val repo = ProjectRepo(storage)
        val toasts = mutableListOf<String>()
        repo.onToast = { toasts += it }
        assertNull(repo.load())
        assertEquals("sleep", bodyOf(repo.current).single().type)
        assertNull(repo.saveBlockedReason, "能修补的文件不应进入只读保护")
        assertTrue(storage.backups.isEmpty(), "能修补的文件不应被当成损坏文件备份")
        assertTrue(toasts.any { it.contains("已自动修正") })
    }

    @Test
    fun repoSavePersistsRepairOnFirstSave() {
        val storage = MemoryProjectStorage(projectWith("""{"type":"sleep","params":{"ms":500}}"""))
        val repo = ProjectRepo(storage)
        repo.load()
        assertTrue(repo.save(), "没有编辑也要能直接保存，把修补结果落盘")
        val saved = LenientProject.read(storage.loadRaw() ?: fail("应当已落盘"))
        assertNotNull(saved)
        assertFalse(saved.second, "落盘后的文件必须能严格解析")
    }

    @Test
    fun repoStillProtectsUnreadableFile() {
        val storage = MemoryProjectStorage("""{"root":{"id":"r","type":"program"},"truncated""")
        val repo = ProjectRepo(storage)
        assertNotNull(repo.load())
        assertNotNull(repo.saveBlockedReason, "读不出来的文件仍要进入只读保护")
        assertEquals(1, storage.backups.size, "原内容必须备份")
    }

    @Test
    fun backupWithMissingIdsCanBeRestored() {
        val storage = Store()
        storage.raw = "{broken"
        storage.backup = projectWith("""{"type":"sleep","params":{"ms":500}}""")
        val repo = ProjectRepo(storage)
        assertNotNull(repo.load())
        assertNotNull(repo.saveBlockedReason)
        assertTrue(repo.canRestoreFromBackup(), "缺 id 的备份以前被判为不可恢复")
        assertNull(repo.restoreFromBackup())
        assertNull(repo.saveBlockedReason)
        assertEquals("sleep", bodyOf(repo.current).single().type)
    }

    @Test
    fun libraryListAndSwitchSurviveRepairedFiles() {
        val s = Store()
        val repo = ProjectRepo(s)
        repo.load()
        s.lib["a"] = """{"name":"A","root":{"id":"r","type":"program","children":{"body":[{"type":"sleep"}]}}}"""
        val lib = ProjectLibrary(s, repo)
        assertEquals("A", lib.list().single().name)
        assertNull(lib.switchTo("a"))
        assertEquals("A", repo.current.name)
        assertEquals("sleep", bodyOf(repo.current).single().type)
    }

    @Test
    fun libraryRenameKeepsRepairedBlocks() {
        val s = Store()
        val repo = ProjectRepo(s)
        repo.load()
        s.lib["a"] = """{"name":"A","root":{"id":"r","type":"program","children":{"body":[{"type":"sleep"}]}}}"""
        assertTrue(ProjectLibrary(s, repo).rename("a", "B"))
        val p = LenientProject.read(s.lib.getValue("a")) ?: fail("改名后文件应当还能读出")
        assertEquals("B", p.first.name)
        assertEquals(1, bodyOf(p.first).size)
    }
}
