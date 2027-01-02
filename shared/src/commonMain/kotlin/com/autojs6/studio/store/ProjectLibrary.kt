package com.autojs6.studio.store

import com.autojs6.studio.model.LenientProject
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.ProjectStorage
import com.autojs6.studio.platform.nowMillis
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** 项目库条目（列表展示用）。 */
data class LibraryEntry(val slot: String, val name: String, val blockCount: Int, val deviceScriptPath: String)

@Serializable
private data class IndexedSlot(
    val name: String,
    val blockCount: Int,
    val deviceScriptPath: String = "",
    val modifiedAt: Long = 0L
)

@Serializable
private data class LibraryIndexFile(
    val version: Int = 1,
    val slots: Map<String, IndexedSlot> = emptyMap()
)

/**
 * C5：极简本机多项目库。当前编辑的项目仍是原来的 project.json（零迁移、旧文件照常读）；
 * 其他项目存为 projects/<slot>.json。切换 = 把当前项目存回库里，再把目标载入当前。
 *
 * 使用轻量索引文件缓存每个槽位的项目名、积木数和修改时间戳，避免每次打开项目库都全量反序列化全部工程。
 */
class ProjectLibrary(private val storage: ProjectStorage, private val repo: ProjectRepo) {
    private val indexJson = Json { ignoreUnknownKeys = true }

    private fun loadIndex(): MutableMap<String, IndexedSlot> {
        val raw = runCatching { storage.libraryIndexRead() }.getOrNull() ?: return mutableMapOf()
        val parsed = runCatching { indexJson.decodeFromString<LibraryIndexFile>(raw) }.getOrNull() ?: return mutableMapOf()
        return parsed.slots.toMutableMap()
    }

    private fun saveIndex(index: Map<String, IndexedSlot>) {
        runCatching {
            storage.libraryIndexWrite(indexJson.encodeToString(LibraryIndexFile(slots = index)))
        }
    }
    /** 当前项目在库里的槽位：用 createdAt 作稳定 id，没有就补一个。 */
    private fun slotOf(p: Project): String = "p_" + (if (p.createdAt > 0) p.createdAt else 0L).toString(36)

    private fun ensureCreatedAt(): Project {
        val p = repo.current
        if (p.createdAt > 0) return p
        val fixed = p.copy(createdAt = nowMillis())
        repo.setProject(fixed, "项目库登记", snapshot = false)
        return fixed
    }

    /**
     * 槽位取 createdAt，但两个工程可能撞在同一毫秒（复制导出再导入等）。
     * 若槽位已被另一个工程占用，加随机后缀，避免静默覆盖。
     */
    private fun slotFor(p: Project): String {
        val base = slotOf(p)
        val existing = storage.libraryRead(base) ?: return base
        val same = LenientProject.read(existing)?.first?.createdAt == p.createdAt
        return if (same) base else base + "_" + nowMillis().toString(36) + kotlin.random.Random.nextInt(1, 4096).toString(36)
    }

    /** 复制永远分配一个空槽位，绝不覆盖库里已有工程（即使内容/时间戳完全相同）。 */
    private fun allocateNewSlot(p: Project): String {
        val base = slotOf(p)
        var slot = base
        while (storage.libraryRead(slot) != null) {
            slot = base + "_" + nowMillis().toString(36) + kotlin.random.Random.nextInt(1, 4096).toString(36)
        }
        return slot
    }

    private fun slots(): List<String> {
        val currentSlot = slotOf(repo.current)
        return runCatching { storage.librarySlots() }.getOrDefault(emptyList())
            .filter { it != currentSlot }
    }

    private fun entry(slot: String, index: MutableMap<String, IndexedSlot>? = null): LibraryEntry? {
        val mtime = runCatching { storage.libraryModifiedAt(slot) }.getOrDefault(0L)
        if (index != null && mtime > 0L) {
            val cached = index[slot]
            if (cached != null && cached.modifiedAt == mtime) {
                return LibraryEntry(slot, cached.name, cached.blockCount, cached.deviceScriptPath)
            }
        }
        return runCatching {
            val p = storage.libraryRead(slot)?.let { LenientProject.read(it)?.first } ?: return null
            val entry = LibraryEntry(slot, p.name, countBlocks(p), p.deviceScriptPath)
            if (index != null && mtime > 0L) {
                index[slot] = IndexedSlot(entry.name, entry.blockCount, entry.deviceScriptPath, mtime)
            }
            entry
        }.getOrNull()
    }

    fun list(): List<LibraryEntry> {
        val slotList = slots()
        val index = loadIndex()
        val before = index.toMap()
        val validSlots = slotList.toSet()
        index.keys.retainAll(validSlots)
        val entries = slotList.mapNotNull { entry(it, index) }.sortedBy { it.name }
        if (index != before) saveIndex(index)
        return entries
    }

    /** 在 IO 调度器上读取项目库列表，避免大项目库阻塞界面线程。 */
    suspend fun listAsync(): List<LibraryEntry> = withContext(saveDispatcher) { list() }

    /** 按最近写入项目库的时间排序，只解码首页需要的几个工程（命中索引时零反序列化）。 */
    fun recent(limit: Int = 3): List<LibraryEntry> {
        val index = loadIndex()
        val before = index.toMap()
        val entries = slots().map { it to runCatching { storage.libraryModifiedAt(it) }.getOrDefault(0L) }
            .sortedByDescending { it.second }.asSequence()
            .mapNotNull { entry(it.first, index) }.take(limit.coerceAtLeast(0)).toList()
        if (index != before) saveIndex(index)
        return entries
    }

    suspend fun recentAsync(limit: Int = 3): List<LibraryEntry> = withContext(saveDispatcher) { recent(limit) }

    private fun recordSlotInIndex(slot: String, project: Project) {
        val mtime = runCatching { storage.libraryModifiedAt(slot) }.getOrDefault(0L)
        if (mtime <= 0L) return
        val index = loadIndex()
        index[slot] = IndexedSlot(project.name, countBlocks(project), project.deviceScriptPath, mtime)
        saveIndex(index)
    }

    private fun removeSlotFromIndex(slot: String) {
        val index = loadIndex()
        if (index.remove(slot) != null) saveIndex(index)
    }

    private fun countBlocks(p: Project): Int {
        fun n(l: List<com.autojs6.studio.model.Block>): Int = l.sumOf { 1 + it.children.values.sumOf(::n) }
        return n(p.root.children["body"].orEmpty()) + p.modules.sumOf { n(it.children["body"].orEmpty()) }
    }

    /** 把当前项目存入库（调用前请先 flushSave）。 */
    fun stashCurrent(): Boolean {
        if (repo.saveBlockedReason != null) return false
        val p = ensureCreatedAt()
        val slot = slotFor(p)
        val ok = runCatching {
            storage.libraryWrite(slot, LenientProject.encode(p))
        }.isSuccess
        if (ok) recordSlotInIndex(slot, p)
        return ok
    }

    /** 切换到库里的项目；返回错误文案或 null。 */
    fun switchTo(slot: String): String? {
        val raw = storage.libraryRead(slot) ?: return "找不到该项目"
        val target = LenientProject.read(raw)?.first?.takeIf { it.root.type.isNotEmpty() }
            ?: return "项目文件损坏，无法切换"
        val previous = repo.current
        if (!stashCurrent()) return "当前项目处于只读保护，请先恢复或导出"
        repo.setProject(target, "切换项目", snapshot = false)
        repo.clearHistory()
        // 先确认目标项目已安全写到 project.json，再删库里的源槽位。
        // 反过来（先删后存）一旦磁盘满/权限失败，目标项目就永久丢了。
        return if (repo.save()) {
            repo.setScope(com.autojs6.studio.model.Scope.Root)
            storage.libraryDelete(slot)
            removeSlotFromIndex(slot)
            null
        } else {
            repo.setProject(previous, "切换失败，已回到原项目", snapshot = false)
            repo.lastSaveError ?: "保存失败，已保留库里的项目文件"
        }
    }

    /** 新建空白项目（当前项目先入库）。 */
    fun createNew(name: String): String? {
        if (!stashCurrent()) return "当前项目处于只读保护，请先恢复或导出"
        repo.setProject(Project(name = name.ifBlank { "未命名项目" }, createdAt = nowMillis() + 1), "新建项目", snapshot = false)
        repo.clearHistory()
        return if (repo.save()) null else (repo.lastSaveError ?: "保存失败")
    }

    /** 复制当前项目为库里的新副本；返回错误文案或 null。 */
    fun duplicateCurrent(): String? {
        if (repo.saveBlockedReason != null) return "当前项目处于只读保护，先恢复或导出再复制"
        val p = repo.current.copy(name = repo.current.name + " 副本", createdAt = nowMillis() + 2)
        val slot = allocateNewSlot(p)
        val err = runCatching {
            storage.libraryWrite(slot, LenientProject.encode(p))
        }.exceptionOrNull()?.let { it.message ?: "复制失败" }
        if (err == null) recordSlotInIndex(slot, p)
        return err
    }

    /** 只删库里的其他项目；当前项目不在库中，因此天然至少保留一个。 */
    fun delete(slot: String) {
        storage.libraryDelete(slot)
        removeSlotFromIndex(slot)
    }

    fun rename(slot: String, newName: String): Boolean {
        val raw = storage.libraryRead(slot) ?: return false
        val p = LenientProject.read(raw)?.first ?: return false
        val renamed = p.copy(name = newName.ifBlank { p.name })
        val ok = runCatching {
            storage.libraryWrite(slot, LenientProject.encode(renamed))
        }.isSuccess
        if (ok) recordSlotInIndex(slot, renamed)
        return ok
    }
}
