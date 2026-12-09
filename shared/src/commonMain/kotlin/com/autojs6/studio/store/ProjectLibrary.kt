package com.autojs6.studio.store

import com.autojs6.studio.model.Project
import com.autojs6.studio.model.ProjectStorage
import com.autojs6.studio.platform.nowMillis
import kotlinx.serialization.json.Json

/** 项目库条目（列表展示用）。 */
data class LibraryEntry(val slot: String, val name: String, val blockCount: Int, val deviceScriptPath: String)

/**
 * C5：极简本机多项目库。当前编辑的项目仍是原来的 project.json（零迁移、旧文件照常读）；
 * 其他项目存为 projects/<slot>.json。切换 = 把当前项目存回库里，再把目标载入当前。
 */
class ProjectLibrary(private val storage: ProjectStorage, private val repo: ProjectRepo) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }

    /** 当前项目在库里的槽位：用 createdAt 作稳定 id，没有就补一个。 */
    private fun slotOf(p: Project): String = "p_" + (if (p.createdAt > 0) p.createdAt else 0L).toString(36)

    private fun ensureCreatedAt(): Project {
        val p = repo.current
        if (p.createdAt > 0) return p
        val fixed = p.copy(createdAt = nowMillis())
        repo.setProject(fixed, "项目库登记", snapshot = false)
        return fixed
    }

    fun list(): List<LibraryEntry> {
        val currentSlot = slotOf(repo.current)
        return storage.librarySlots().filter { it != currentSlot }.mapNotNull { slot ->
            val p = storage.libraryRead(slot)?.let { runCatching { json.decodeFromString(Project.serializer(), it) }.getOrNull() }
                ?: return@mapNotNull null
            LibraryEntry(slot, p.name, countBlocks(p), p.deviceScriptPath)
        }.sortedBy { it.name }
    }

    private fun countBlocks(p: Project): Int {
        fun n(l: List<com.autojs6.studio.model.Block>): Int = l.sumOf { 1 + it.children.values.sumOf(::n) }
        return n(p.root.children["body"].orEmpty()) + p.modules.sumOf { n(it.children["body"].orEmpty()) }
    }

    /** 把当前项目存入库（调用前请先 flushSave）。 */
    fun stashCurrent(): Boolean {
        if (repo.saveBlockedReason != null) return false
        val p = ensureCreatedAt()
        storage.libraryWrite(slotOf(p), json.encodeToString(Project.serializer(), p))
        return true
    }

    /** 切换到库里的项目；返回错误文案或 null。 */
    fun switchTo(slot: String): String? {
        val raw = storage.libraryRead(slot) ?: return "找不到该项目"
        val target = runCatching { json.decodeFromString(Project.serializer(), raw) }.getOrNull()
            ?.takeIf { it.root.type.isNotEmpty() } ?: return "项目文件损坏，无法切换"
        if (!stashCurrent()) return "当前项目处于只读保护，请先恢复或导出"
        repo.setProject(target, "切换项目", snapshot = false)
        repo.clearHistory()
        storage.libraryDelete(slot)
        return if (repo.save()) null else (repo.lastSaveError ?: "保存失败")
    }

    /** 新建空白项目（当前项目先入库）。 */
    fun createNew(name: String): String? {
        if (!stashCurrent()) return "当前项目处于只读保护，请先恢复或导出"
        repo.setProject(Project(name = name.ifBlank { "未命名项目" }, createdAt = nowMillis() + 1), "新建项目", snapshot = false)
        repo.clearHistory()
        return if (repo.save()) null else (repo.lastSaveError ?: "保存失败")
    }

    /** 复制当前项目为库里的新副本。 */
    fun duplicateCurrent() {
        val p = repo.current.copy(name = repo.current.name + " 副本", createdAt = nowMillis() + 2)
        storage.libraryWrite(slotOf(p), json.encodeToString(Project.serializer(), p))
    }

    /** 只删库里的其他项目；当前项目不在库中，因此天然至少保留一个。 */
    fun delete(slot: String) = storage.libraryDelete(slot)

    fun rename(slot: String, newName: String): Boolean {
        val raw = storage.libraryRead(slot) ?: return false
        val p = runCatching { json.decodeFromString(Project.serializer(), raw) }.getOrNull() ?: return false
        storage.libraryWrite(slot, json.encodeToString(Project.serializer(), p.copy(name = newName.ifBlank { p.name })))
        return true
    }
}
