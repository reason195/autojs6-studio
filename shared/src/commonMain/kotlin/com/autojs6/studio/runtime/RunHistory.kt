package com.autojs6.studio.runtime

import com.autojs6.studio.model.Project
import com.autojs6.studio.platform.Platform
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** 单块耗时：由脚本写回的进度标记时间戳相减得到（手机上测，不受网络延迟影响）。 */
@Serializable
data class RunStepTiming(val blockId: String, val ms: Long)

/** 运行记录里保留的一行日志（只留级别和文字，不存时间戳以控制文件体积）。 */
@Serializable
data class RunLogLine(val level: String, val msg: String)

/**
 * 一次真机运行的记录。
 *
 * 只存在本机的运行历史文件里，**不进项目文件**（.a6proj.json 的格式与旧版本完全一致）。
 * [failedBlockId] 是报错行号反查出来的积木，用来做「失败现场」与「连续失败」提示。
 */
@Serializable
data class RunRecord(
    val at: Long,
    val status: String,
    val mode: String = RunScopeKind.FULL.label,
    val durationMs: Long = 0L,
    val steps: Int = 0,
    val failedBlockId: String? = null,
    val failedBlockLabel: String = "",
    val failedStep: Int = 0,
    val error: String? = null,
    val timings: List<RunStepTiming> = emptyList(),
    val logs: List<RunLogLine> = emptyList(),
    val device: String = "",
    val scheduled: Boolean = false
) {
    val ok: Boolean get() = status == "finished" || status == "exited"

    val statusLabel: String
        get() = when {
            ok -> "成功"
            status == "cancelled" -> "已停止"
            status == "skipped" -> "未执行"
            status == "unknown" -> "未确认"
            else -> "失败"
        }
}

/** 每个项目保留的记录数 / 总共保留的项目数 / 单条记录里的日志与耗时上限。 */
const val RUN_RECORD_LIMIT = 8
const val RUN_PROJECT_LIMIT = 12
private const val RUN_LOG_LIMIT = 40
private const val RUN_TIMING_LIMIT = 60

/**
 * 项目在运行历史/断点设置里的键：优先用 createdAt（和项目库槽位同源），
 * 没写过盘的旧工程退回名字。只在本机使用，不参与任何真机调用。
 */
fun projectKey(project: Project): String =
    if (project.createdAt > 0) "p_" + project.createdAt.toString(36)
    else "n_" + project.name.trim().lowercase().ifEmpty { "未命名项目" }

@Serializable
private data class SavedRunHistory(
    val version: Int = 1,
    val projects: Map<String, List<RunRecord>> = emptyMap()
)

/** 运行历史的本机存储：坏文件按"没有历史"处理，绝不让它影响启动与运行。 */
class RunHistoryStore(private val platform: Platform, private val path: String = PATH) {
    fun load(): Map<String, List<RunRecord>> {
        val raw = runCatching { platform.readTextFile(path) }.getOrNull() ?: return emptyMap()
        val saved = runCatching { Json.decodeFromString<SavedRunHistory>(raw) }.getOrNull() ?: return emptyMap()
        return saved.projects.mapValues { (_, records) -> records.take(RUN_RECORD_LIMIT).map(::trimRecord) }
            .filterValues { it.isNotEmpty() }
    }

    fun save(projects: Map<String, List<RunRecord>>): Boolean = runCatching {
        platform.writeTextFile(path, Json.encodeToString(SavedRunHistory(projects = projects)))
    }.getOrDefault(false)

    companion object {
        const val PATH = "a6studio.runhistory.v1"
    }
}

/** 追加一条记录：同一项目只留最近 [RUN_RECORD_LIMIT] 条，总项目数超限时丢掉最旧的项目。 */
fun Map<String, List<RunRecord>>.withRunRecord(key: String, record: RunRecord): Map<String, List<RunRecord>> {
    val next = this + (key to (listOf(trimRecord(record)) + (this[key].orEmpty())).take(RUN_RECORD_LIMIT))
    if (next.size <= RUN_PROJECT_LIMIT) return next
    val newest = next.mapValues { (_, records) -> records.maxOfOrNull { it.at } ?: 0L }
    val drop = next.keys.sortedBy { newest[it] ?: 0L }.take(next.size - RUN_PROJECT_LIMIT).toSet()
    return next.filterKeys { it !in drop }
}

fun Map<String, List<RunRecord>>.withoutRunRecords(key: String): Map<String, List<RunRecord>> = this - key

private fun trimRecord(record: RunRecord): RunRecord =
    record.copy(
        timings = record.timings.takeLast(RUN_TIMING_LIMIT),
        logs = record.logs.takeLast(RUN_LOG_LIMIT)
    )

/** 运行调试偏好：跟随高亮、进度上报、按项目记的断点。断点只存在本机，不写进项目文件。 */
@Serializable
data class RunDebugSettings(
    val follow: Boolean = true,
    val trace: Boolean = true,
    val breakpoints: Map<String, List<String>> = emptyMap()
) {
    fun breakpointsOf(key: String): Set<String> = breakpoints[key].orEmpty().toSet()
}

class RunDebugPrefs(private val platform: Platform, private val path: String = PATH) {
    fun load(): RunDebugSettings {
        val raw = runCatching { platform.readTextFile(path) }.getOrNull() ?: return RunDebugSettings()
        return runCatching { Json.decodeFromString<RunDebugSettings>(raw) }.getOrElse { RunDebugSettings() }
    }

    fun save(settings: RunDebugSettings): Boolean =
        runCatching { platform.writeTextFile(path, Json.encodeToString(settings)) }.getOrDefault(false)

    companion object {
        const val PATH = "a6studio.rundebug.v1"
    }
}
