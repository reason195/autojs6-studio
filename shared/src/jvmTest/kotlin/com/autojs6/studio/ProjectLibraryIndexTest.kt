package com.autojs6.studio

import com.autojs6.studio.model.LenientProject
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.ProjectStorage
import com.autojs6.studio.model.Samples
import com.autojs6.studio.store.ProjectLibrary
import com.autojs6.studio.store.ProjectRepo
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 项目库轻量元数据索引缓存与异步读取测试。 */
class ProjectLibraryIndexTest {

    private class CountingStorage : ProjectStorage {
        private var currentRaw: String? = null
        private val lib = LinkedHashMap<String, Pair<String, Long>>()
        private var indexRaw: String? = null
        var readCalls: Int = 0

        fun putSlot(slot: String, project: Project, mtime: Long) {
            lib[slot] = LenientProject.encode(project) to mtime
        }

        override fun loadRaw(): String? = currentRaw
        override fun saveRaw(json: String) { currentRaw = json }
        override fun librarySlots(): List<String> = lib.keys.toList()
        override fun libraryModifiedAt(slot: String): Long = lib[slot]?.second ?: 0L
        override fun libraryRead(slot: String): String? {
            readCalls++
            return lib[slot]?.first
        }
        override fun libraryWrite(slot: String, json: String) {
            val prev = lib[slot]?.second ?: 1000L
            lib[slot] = json to (prev + 10L)
        }
        override fun libraryDelete(slot: String) { lib.remove(slot) }
        override fun libraryIndexRead(): String? = indexRaw
        override fun libraryIndexWrite(json: String) { indexRaw = json }
    }

    @Test
    fun indexCacheSkipsReParsingUnchangedSlotsAndInvalidatesOnChange() = runBlocking {
        val storage = CountingStorage()
        val repo = ProjectRepo(storage)
        repo.setProjectDirect(Samples.emptyProject().copy(name = "当前", createdAt = 1L))
        storage.putSlot("p_a", Samples.practiceProject().copy(name = "甲工程", createdAt = 10L), 5_000L)
        storage.putSlot("p_b", Samples.emptyProject().copy(name = "乙工程", createdAt = 20L), 6_000L)

        val library = ProjectLibrary(storage, repo)
        val first = library.list()
        assertEquals(listOf("乙工程", "甲工程"), first.map { it.name })
        assertEquals(2, storage.readCalls, "首次列举需要解码两个槽位并建立索引")

        // 第二次读取 mtime 未变，应完全命中索引，不再读盘反序列化
        val second = library.listAsync()
        assertEquals(first, second)
        assertEquals(2, storage.readCalls, "命中索引时不得重复读取工程文件")

        // 槽位文件 mtime 变化后必须重新解析并刷新索引
        storage.putSlot("p_a", Samples.emptyProject().copy(name = "甲工程-新版", createdAt = 10L), 7_000L)
        val third = library.list()
        assertTrue(third.any { it.slot == "p_a" && it.name == "甲工程-新版" && it.blockCount == 0 })
        assertEquals(3, storage.readCalls, "仅变化槽位触发重读")

        // recentAsync 同样复用索引
        val rec = library.recentAsync(limit = 1)
        assertEquals(listOf("甲工程-新版"), rec.map { it.name })
        assertEquals(3, storage.readCalls)

        // 删除后索引同步移除
        library.delete("p_b")
        assertEquals(listOf("甲工程-新版"), library.list().map { it.name })
    }
}
