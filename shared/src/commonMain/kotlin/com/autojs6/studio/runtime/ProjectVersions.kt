package com.autojs6.studio.runtime

import com.autojs6.studio.model.LenientProject
import com.autojs6.studio.model.Project
import com.autojs6.studio.platform.Platform
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 一个自动版本快照：真机跑成功那一刻的工程内容。
 *
 * 存的是**完整工程 JSON**（不是差异），因为回退要能把整份工程原样还回去；
 * 只在本机保存，不进 `.a6proj.json`，导出/分享项目时也不会带上。
 */
@Serializable
data class ProjectVersion(
    val at: Long,
    val label: String,
    val status: String = "ok",
    val steps: Int = 0,
    val projectJson: String = ""
) {
    fun project(): Project? = runCatching { LenientProject.parse(projectJson) }.getOrNull()
}

/** 每个项目保留几版。/ 总共保留几个项目的版本。 */
const val VERSION_LIMIT = 6
private const val VERSION_PROJECT_LIMIT = 12

@Serializable
private data class SavedVersions(
    val version: Int = 1,
    val projects: Map<String, List<ProjectVersion>> = emptyMap()
)

/** 版本库的本机存储：坏文件按"没有版本"处理，绝不影响启动。 */
class ProjectVersionStore(private val platform: Platform, private val path: String = PATH) {
    fun load(): Map<String, List<ProjectVersion>> {
        val raw = runCatching { platform.readTextFile(path) }.getOrNull() ?: return emptyMap()
        val saved = runCatching { Json.decodeFromString<SavedVersions>(raw) }.getOrNull() ?: return emptyMap()
        // 旧版没有记录执行范围，无法证明是完整运行。保留手动恢复能力。
        return saved.projects.filterValues { it.isNotEmpty() }.mapValues { (_, entries) ->
            if (saved.version != 1) entries else entries.map {
                it.copy(status = "legacy", label = "旧版存档（范围未知）")
            }
        }
    }

    fun save(projects: Map<String, List<ProjectVersion>>): Boolean = runCatching {
        platform.writeTextFile(path, Json.encodeToString(SavedVersions(version = 2, projects = projects)))
    }.getOrDefault(false)

    companion object {
        const val PATH = "a6studio.versions.v1"
    }
}

/**
 * 追加一版。
 *
 * 和上一版内容完全相同就不记——"连跑三次都成功、代码一行没改"不该把 6 个槽位占满，
 * 否则真正想回退的那一版会被挤掉。
 */
fun Map<String, List<ProjectVersion>>.withVersion(key: String, version: ProjectVersion): Map<String, List<ProjectVersion>> {
    val existing = this[key].orEmpty()
    val head = existing.firstOrNull()
    if (head?.projectJson == version.projectJson && (head.status == version.status || head.status == "ok")) return this
    val next = this + (key to (listOf(version) + existing).take(VERSION_LIMIT))
    if (next.size <= VERSION_PROJECT_LIMIT) return next
    val newest = next.mapValues { (_, versions) -> versions.maxOfOrNull { it.at } ?: 0L }
    val drop = next.keys.sortedBy { newest[it] ?: 0L }.take(next.size - VERSION_PROJECT_LIMIT).toSet()
    return next.filterKeys { it !in drop }
}

fun Map<String, List<ProjectVersion>>.withoutVersion(key: String, at: Long): Map<String, List<ProjectVersion>> =
    this[key]?.let { list -> this + (key to list.filterNot { it.at == at }) }?.filterValues { it.isNotEmpty() } ?: this

fun Map<String, List<ProjectVersion>>.withoutVersions(key: String): Map<String, List<ProjectVersion>> = this - key

/** 最近一次"运行成功"的版本；失败运行留下的版本不算，回退它等于把坏代码当好的。 */
fun Map<String, List<ProjectVersion>>.latestSuccess(key: String): ProjectVersion? =
    this[key].orEmpty().firstOrNull { it.status == "ok" && it.label != "手动存档" }
