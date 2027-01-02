package com.autojs6.studio.model

import com.autojs6.studio.platform.Platform
import java.io.File

/** Desktop storage: one JSON file under the user's home config dir. */
class DesktopProjectStorage(private val platform: Platform) : ProjectStorage {
    private val file = File(
        System.getProperty("user.home"),
        ".a6studio" + File.separator + "project.json"
    )

    /** Null only when there is no project yet; read errors are thrown (see ProjectRepo.load). */
    override fun loadRaw(): String? = AtomicFiles.readOrNull(file)

    override fun saveRaw(json: String) = AtomicFiles.write(file, json)

    /** Keeps unreadable content beside the project so a bad read cannot destroy the user's work. */
    override fun backupBroken(raw: String): String? = runCatching { AtomicFiles.backupBroken(file, raw) }.getOrNull()

    private val libDir get() = File(file.absoluteFile.parentFile, "projects")
    private fun slotFile(slot: String) = File(libDir, slot.filter { it.isLetterOrDigit() || it == '_' || it == '-' } + ".json")
    override fun librarySlots(): List<String> =
        libDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }?.map { it.name.removeSuffix(".json") }.orEmpty()
    override fun libraryModifiedAt(slot: String): Long = slotFile(slot).lastModified()
    private val libIndexFile get() = File(file.absoluteFile.parentFile, "library.index.v1.json")
    override fun libraryRead(slot: String): String? = AtomicFiles.readOrNull(slotFile(slot))
    override fun libraryWrite(slot: String, json: String) { libDir.mkdirs(); AtomicFiles.write(slotFile(slot), json) }
    override fun libraryDelete(slot: String) { slotFile(slot).delete() }
    override fun libraryIndexRead(): String? = AtomicFiles.readOrNull(libIndexFile)
    override fun libraryIndexWrite(json: String) { AtomicFiles.write(libIndexFile, json) }

    override fun loadBackupRaw(): String? =
        runCatching { File(file.absoluteFile.parentFile, "${file.name}.bak").takeIf { it.isFile }?.readText() }.getOrNull()
}
