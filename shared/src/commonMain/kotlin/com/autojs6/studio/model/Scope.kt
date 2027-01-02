package com.autojs6.studio.model

/** Where edits go: the main program or one of the user's modules. */
sealed interface Scope {
    data object Root : Scope
    data class Module(val id: String) : Scope
}

/** Project persistence. Desktop uses a file, Android uses app-private storage. */
interface ProjectStorage {
    fun loadRaw(): String?
    fun saveRaw(json: String)

    /**
     * Keeps a copy of content that could not be parsed and returns where it went (for the
     * message shown to the user). Without this, a corrupt read is followed by the sample project
     * and the next edit overwrites the user's file — silent work loss.
     *
     * Returns null when the host cannot write a backup.
     */
    fun backupBroken(raw: String): String? = null

    /** C1/恢复：读取上一份正常版本的 `.bak`（AtomicFiles 写入时保留）；没有则返回 null。 */
    fun loadBackupRaw(): String? = null

    // ---- C5：本机多项目库（projects/<slot>.json）；不支持的宿主保持默认空实现 ----
    fun librarySlots(): List<String> = emptyList()
    fun libraryModifiedAt(slot: String): Long = 0L
    fun libraryRead(slot: String): String? = null
    fun libraryWrite(slot: String, json: String) {}
    fun libraryDelete(slot: String) {}
    /** 项目库轻量元数据索引（放在 projects 目录外，不计入 librarySlots）。 */
    fun libraryIndexRead(): String? = null
    fun libraryIndexWrite(json: String) {}
}

/** In-memory fallback for tests and first-run scenarios. */
class MemoryProjectStorage(private var raw: String? = null) : ProjectStorage {
    val backups = mutableListOf<String>()

    override fun loadRaw(): String? = raw
    override fun saveRaw(json: String) { raw = json }
    override fun backupBroken(raw: String): String {
        backups += raw
        return "memory://project.broken-${backups.size}.json"
    }
}
