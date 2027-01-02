package com.autojs6.studio.model

import android.content.Context

/** Android storage: app-private files dir, so projects survive restarts without permissions. */
class AndroidProjectStorage(private val context: Context) : ProjectStorage {
    private val file get() = java.io.File(context.filesDir, "project.json")

    /** Null only when there is no project yet; read errors are thrown (see ProjectRepo.load). */
    override fun loadRaw(): String? = AtomicFiles.readOrNull(file)

    // Throws on failure so directory-full / revoked-storage cases reach the user instead of
    // looking like a successful save.
    override fun saveRaw(json: String) = AtomicFiles.write(file, json)

    override fun backupBroken(raw: String): String? = runCatching { AtomicFiles.backupBroken(file, raw) }.getOrNull()

    private val libDir get() = java.io.File(context.filesDir, "projects")
    private fun slotFile(slot: String) = java.io.File(libDir, slot.filter { it.isLetterOrDigit() || it == '_' || it == '-' } + ".json")
    override fun librarySlots(): List<String> =
        libDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }?.map { it.name.removeSuffix(".json") }.orEmpty()
    override fun libraryModifiedAt(slot: String): Long = slotFile(slot).lastModified()
    private val libIndexFile get() = java.io.File(context.filesDir, "library.index.v1.json")
    override fun libraryRead(slot: String): String? = AtomicFiles.readOrNull(slotFile(slot))
    override fun libraryWrite(slot: String, json: String) { libDir.mkdirs(); AtomicFiles.write(slotFile(slot), json) }
    override fun libraryDelete(slot: String) { slotFile(slot).delete() }
    override fun libraryIndexRead(): String? = AtomicFiles.readOrNull(libIndexFile)
    override fun libraryIndexWrite(json: String) { AtomicFiles.write(libIndexFile, json) }

    override fun loadBackupRaw(): String? =
        runCatching { java.io.File(context.filesDir, "project.json.bak").takeIf { it.isFile }?.readText() }.getOrNull()
}
