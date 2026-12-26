package com.autojs6.studio

import com.autojs6.studio.model.LenientProject
import com.autojs6.studio.model.MemoryProjectStorage
import com.autojs6.studio.model.Project
import com.autojs6.studio.platform.HeadlessPlatform
import com.autojs6.studio.platform.Platform
import com.autojs6.studio.runtime.ProjectVersion
import com.autojs6.studio.runtime.ProjectVersionStore
import com.autojs6.studio.runtime.VERSION_LIMIT
import com.autojs6.studio.runtime.latestSuccess
import com.autojs6.studio.runtime.withoutVersion
import com.autojs6.studio.runtime.withoutVersions
import com.autojs6.studio.runtime.withVersion
import com.autojs6.studio.store.ProjectRepo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** v1.2.0 项目版本：快照去重、上限、最近成功版、存取与回退解析。 */
class ProjectVersionTest {

    private class Files : Platform by HeadlessPlatform {
        val files = mutableMapOf<String, String>()
        override fun readTextFile(path: String) = files[path]
        override fun writeTextFile(path: String, content: String): Boolean {
            files[path] = content
            return true
        }
    }

    private fun version(at: Long, json: String = "{}", status: String = "ok") =
        ProjectVersion(at = at, label = "运行成功", status = status, steps = 3, projectJson = json)

    @Test
    fun `newest version comes first and identical content is not stored twice`() {
        val key = "p_a"
        var map = mapOf<String, List<ProjectVersion>>()
        map = map.withVersion(key, version(1, "{\"n\":1}"))
        map = map.withVersion(key, version(2, "{\"n\":2}"))
        assertEquals(listOf(2L, 1L), map.getValue(key).map { it.at })

        // 连跑两次、代码没改：不重复记
        val same = map.withVersion(key, version(3, "{\"n\":2}"))
        assertSame(map, same)
    }

    @Test
    fun `version list is capped at the limit`() {
        val key = "p_a"
        var map = mapOf<String, List<ProjectVersion>>()
        (1..VERSION_LIMIT + 3).forEach { i -> map = map.withVersion(key, version(i.toLong(), "{\"n\":$i}")) }
        assertEquals(VERSION_LIMIT, map.getValue(key).size)
        assertEquals((VERSION_LIMIT + 3).toLong(), map.getValue(key).first().at)
    }

    @Test
    fun `latestSuccess skips failed versions`() {
        val key = "p_a"
        var map = mapOf<String, List<ProjectVersion>>()
        map = map.withVersion(key, version(1))
        map = map.withVersion(key, version(2, "{\"n\":2}", status = "fail"))
        assertEquals(1L, map.latestSuccess(key)?.at)
        assertNull(map.latestSuccess("p_other"))
    }

    @Test
    fun `deleting versions keeps the map tidy`() {
        val key = "p_a"
        var versions = emptyMap<String, List<ProjectVersion>>()
        versions = versions.withVersion(key, version(1))
        versions = versions.withVersion(key, version(2, "{\"n\":2}"))
        versions = versions.withoutVersion(key, 2)
        assertEquals(listOf(1L), versions.getValue(key).map { it.at })

        // 删到空的项目不留下空列表
        versions = versions.withoutVersion(key, 1)
        assertTrue(versions.isEmpty())
        versions = versions.withVersion(key, version(5))
        assertTrue(versions.withoutVersions(key).isEmpty())
    }

    @Test
    fun `store round-trips through the platform`() {
        val files = Files()
        val store = ProjectVersionStore(files)
        val key = "p_a"
        val map = mapOf<String, List<ProjectVersion>>(
            key to listOf(version(7, "{\"n\":7}"), version(6, "{\"n\":6}"))
        )
        assertTrue(store.save(map))
        assertEquals(map, store.load())

        // 坏文件按"没有版本"处理，不影响启动
        files.files[ProjectVersionStore.PATH] = "not json"
        assertTrue(store.load().isEmpty())
    }

    @Test
    fun `version json restores a usable project`() {
        val project = Project(name = "回退测试")
        val saved = version(1, LenientProject.encode(project))
        val restored = saved.project()
        assertNotNull(restored)
        assertEquals("回退测试", restored.name)

        assertNull(version(2, "{ broken").project())
    }

    @Test
    fun `restoring happens through the repo so it stays undoable`() {
        val repo = ProjectRepo(MemoryProjectStorage(LenientProject.encode(Project(name = "原始"))))
        repo.load()
        val original = repo.current

        repo.setProjectDirect(Project(name = "改坏了"))
        assertEquals("改坏了", repo.current.name)

        repo.snapshot("回退到 运行成功")
        repo.setProjectDirect(original)
        assertEquals("原始", repo.current.name)

        repo.undo()
        assertEquals("改坏了", repo.current.name)
    }
}
