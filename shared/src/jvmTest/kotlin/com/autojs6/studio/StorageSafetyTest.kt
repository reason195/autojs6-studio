package com.autojs6.studio

import com.autojs6.studio.model.AtomicFiles
import com.autojs6.studio.model.ProjectStorage
import com.autojs6.studio.store.ProjectRepo
import java.io.File
import java.io.IOException
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StorageSafetyTest {

    private class CountingStorage(var raw: String? = null, val failRead: Boolean = false) : ProjectStorage {
        var writes = 0
        var brokenBackup: String? = null
        override fun loadRaw(): String? = if (failRead) throw IOException("locked") else raw
        override fun saveRaw(json: String) { writes++; raw = json }
        override fun backupBroken(raw: String): String {
            brokenBackup = raw
            return "memory://project.broken.json"
        }
    }

    @Test
    fun `unreadable project file is never overwritten`() {
        val storage = CountingStorage(raw = "user work", failRead = true)
        val repo = ProjectRepo(storage)
        val msg = repo.load()
        assertNotNull(msg)
        assertFalse(repo.save())
        assertEquals(0, storage.writes)
        assertEquals("user work", storage.raw)
    }

    @Test
    fun `malformed project is backed up and cannot be overwritten after fallback`() {
        val corrupt = "{ invalid project json"
        val storage = CountingStorage(raw = corrupt)
        val repo = ProjectRepo(storage)

        val warning = repo.load()

        assertNotNull(warning)
        assertContains(warning, "自动保存已暂停")
        assertNotNull(repo.saveBlockedReason)
        assertEquals(corrupt, storage.brokenBackup)
        assertEquals(corrupt, storage.raw)

        // Editing the fallback project invokes save() internally; neither it nor a later manual
        // save may replace the unreadable source file before the user has recovered it.
        repo.addBlock("sleep")
        assertFalse(repo.save())
        assertEquals(0, storage.writes)
        assertEquals(corrupt, storage.raw)
    }

    @Test
    fun `missing file is first run and saving works`() {
        val storage = CountingStorage(raw = null)
        val repo = ProjectRepo(storage)
        assertNull(repo.load())
        assertTrue(repo.save())
        assertEquals(1, storage.writes)
    }

    @Test
    fun `identical saves are written once`() {
        val storage = CountingStorage(raw = null)
        val repo = ProjectRepo(storage)
        repo.load()
        repo.save(); repo.save(); repo.save()
        assertEquals(1, storage.writes)
    }

    @Test
    fun `atomic write replaces content and keeps a backup`() {
        val dir = createTempDirectory("a6store").toFile()
        val f = File(dir, "project.json")
        AtomicFiles.write(f, "v1")
        AtomicFiles.write(f, "v2")
        assertEquals("v2", f.readText())
        assertEquals("v1", File(dir, "project.json.bak").readText())
        assertFalse(File(dir, "project.json.tmp").exists())
    }

    @Test
    fun `atomic write without backup leaves no bak behind`() {
        // 凭据文件走 keepBackup = false：关闭「记住令牌」写入 `{}` 时，旧令牌不能被备份进 `.bak`。
        val dir = createTempDirectory("a6store").toFile()
        val f = File(dir, "secret.tokens.v1")
        AtomicFiles.write(f, "token", keepBackup = false)
        AtomicFiles.write(f, "{}", keepBackup = false)
        assertEquals("{}", f.readText())
        assertFalse(File(dir, "secret.tokens.v1.bak").exists())
        assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    @Test
    fun `deleting the project does not resurrect it from the backup`() {
        val dir = createTempDirectory("a6store").toFile()
        val f = File(dir, "project.json")
        AtomicFiles.write(f, "v1")
        AtomicFiles.write(f, "v2")
        f.delete()
        // 备份还在，但没有任何"写入被打断"的证据：用户删掉的就是删掉了。
        assertTrue(File(dir, "project.json.bak").exists())
        assertNull(AtomicFiles.readOrNull(f))
        assertNull(AtomicFiles.readOrNull(File(dir, "other.json")))
    }

    @Test
    fun `an interrupted write still recovers from the backup`() {
        val dir = createTempDirectory("a6store").toFile()
        val f = File(dir, "project.json")
        AtomicFiles.write(f, "v1")
        AtomicFiles.write(f, "v2")
        f.delete()
        // 模拟"写到一半被杀"：同目录残留分片临时文件。
        File(dir, "project.json.123456.tmp").writeText("half")
        assertEquals("v1", AtomicFiles.readOrNull(f))
    }

    @Test
    fun `saving right after load does not rewrite the file`() {
        val storage = CountingStorage()
        val repo = ProjectRepo(storage)
        assertNull(repo.load())
        repo.save()
        val writesAfterFirst = storage.writes
        repo.save()
        assertEquals(writesAfterFirst, storage.writes, "identical content must not be written twice")
    }

    @Test
    fun `saving after a real load writes nothing when the model is unchanged`() {
        val storage = CountingStorage()
        val seed = ProjectRepo(storage)
        seed.load()
        seed.addBlock("sleep")
        val writesAfterSeed = storage.writes

        val reopened = ProjectRepo(storage)
        reopened.load()
        reopened.save()

        assertEquals(writesAfterSeed, storage.writes, "重新打开后未改动就保存，不应再写盘")
    }
}
