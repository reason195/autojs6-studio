package com.autojs6.studio.store

import com.autojs6.studio.model.Block
import com.autojs6.studio.model.StudioModule
import com.autojs6.studio.model.TreeOps
import com.autojs6.studio.platform.Platform
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 收进「模块库」的模块：把某个工程里的模块抽出来，存在本机，之后可以导入任何项目。
 *
 * 存的是模块体的积木 JSON（不是生成后的 JS）：导入时能重新分配积木 id、还能继续在画布上改参数。
 */
@Serializable
data class SavedModule(
    val id: String,
    val name: String,
    val args: String = "",
    val desc: String = "",
    val blocksJson: String = "",
    val savedAt: Long = 0L,
    /** 来源项目名，只用于在列表里让人认出"这是从哪个工程攒下来的"。 */
    val source: String = ""
) {
    fun blocks(): List<Block> = runCatching {
        Json.decodeFromString<List<Block>>(blocksJson)
    }.getOrDefault(emptyList())

    val blockCount: Int get() = runCatching { TreeOps.count(blocks()) }.getOrDefault(0)
}

/** 模块库上限：只留最近 [MODULE_LIBRARY_LIMIT] 个，避免文件无限长。 */
const val MODULE_LIBRARY_LIMIT = 60

class ModuleLibraryStore(private val platform: Platform, private val path: String = PATH) {
    fun load(): List<SavedModule> {
        val raw = runCatching { platform.readTextFile(path) }.getOrNull() ?: return emptyList()
        return runCatching { Json.decodeFromString<List<SavedModule>>(raw) }.getOrDefault(emptyList())
    }

    fun save(modules: List<SavedModule>): Boolean = runCatching {
        platform.writeTextFile(path, Json.encodeToString(modules.take(MODULE_LIBRARY_LIMIT)))
    }.getOrDefault(false)

    companion object {
        const val PATH = "a6studio.modules.v1"
    }
}

/** 从一个模块生成库条目；同名同内容不重复收（重复点「存入模块库」不会刷出一堆一样的）。 */
fun moduleLibraryEntry(module: StudioModule, source: String, at: Long): SavedModule = SavedModule(
    id = module.id,
    name = module.name,
    args = module.args,
    desc = module.desc,
    blocksJson = Json.encodeToString(module.children["body"].orEmpty()),
    savedAt = at,
    source = source
)

fun List<SavedModule>.withSavedModule(entry: SavedModule): List<SavedModule> {
    val signature = entry.signature()
    val existing = indexOfFirst { it.name == entry.name && it.signature() == signature }
    val next = if (existing >= 0) this.toMutableList().also { it[existing] = entry } else listOf(entry) + this
    return next.take(MODULE_LIBRARY_LIMIT)
}

/**
 * 内容指纹：同一次收藏重复点两下不该各留一条。
 *
 * 比对时把积木 id 抹掉——同一个模块存两次，唯一变的只有自动生成的 id，
 * 直接比 JSON 会永远"不相等"，结果就是库里堆满一模一样的条目。
 */
private fun SavedModule.signature(): String =
    runCatching { Json.encodeToString(stripIds(blocks())) }.getOrDefault(blocksJson)

private fun stripIds(blocks: List<Block>): List<Block> = blocks.map { block ->
    block.copy(id = "", children = block.children.mapValues { (_, kids) -> stripIds(kids) })
}

fun List<SavedModule>.withoutSavedModule(id: String, savedAt: Long): List<SavedModule> =
    filterNot { it.id == id && it.savedAt == savedAt }
