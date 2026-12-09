package com.autojs6.studio

import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.ProjectStorage
import com.autojs6.studio.store.ProjectRepo
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackupRestoreTest {
    private class Store(var raw: String?, val bak: String?) : ProjectStorage {
        override fun loadRaw() = raw
        override fun saveRaw(json: String) { raw = json }
        override fun loadBackupRaw() = bak
    }

    @Test fun restoresFromBakAndUnblocksSave() {
        val good = Json.encodeToString(Project.serializer(), Project(name = "好工程"))
        val store = Store("{broken", good)
        val repo = ProjectRepo(store)
        repo.load()
        assertTrue(repo.canRestoreFromBackup())
        assertNull(repo.restoreFromBackup())
        assertNull(repo.saveBlockedReason)
        assertEquals("好工程", repo.current.name)
    }

    /** 空文件不是“首次运行”：它多半是上次写盘被中断，必须备份并进入只读保护。 */
    @Test fun blankFileIsTreatedAsCorruptNotFirstRun() {
        val store = Store("   ", null)
        val repo = ProjectRepo(store)
        val warning = repo.load()
        assertNotNull(warning)
        assertNotNull(repo.saveBlockedReason)
        assertFalse(repo.save(), "只读保护下不应覆盖空文件")
        assertEquals("   ", store.raw)
    }

    @Test fun noBakMeansNoRestore() {
        val repo = ProjectRepo(Store("{broken", null))
        repo.load()
        assertFalse(repo.canRestoreFromBackup())
    }

    @Test fun oldJsonWithoutNewFieldsStillLoads() {
        val p = Json { ignoreUnknownKeys = true }.decodeFromString(Project.serializer(), """{"name":"旧","root":{"id":"root","type":"program"}}""")
        assertEquals("", p.deviceScriptPath)
        assertFalse(p.root.disabled)
    }

    @Test fun disabledBlockIsSkippedInCode() {
        val b = Block("b1", "toast", mapOf("text" to com.autojs6.studio.model.ParamValue.Text("xyz_marker")), disabled = true)
        val p = Project(root = Project.rootBlock().copy(children = mapOf("body" to listOf(b))))
        val code = CodeGen.code(p, includeKit = false)
        assertFalse(code.contains("xyz_marker"))
        assertTrue(code.contains("[已跳过]"))
    }
}
