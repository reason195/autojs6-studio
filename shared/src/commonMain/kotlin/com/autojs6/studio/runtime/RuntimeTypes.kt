package com.autojs6.studio.runtime

/** [seq] 是追加序号，供 Lazy 列表作稳定 key；0 表示外部构造的条目（测试、运行记录）。 */
data class LogEntry(val level: String, val msg: String, val t: Long, val seq: Long = 0)

/** 真机日志保留条数上限：脚本每秒能打几十行，不设上限时列表无限增长，每次追加还要整份复制。 */
const val DEVICE_LOG_CAP = 2000

/** 追加一条：序号接着上一条递增，超出 [cap] 时丢掉最旧的。 */
fun List<LogEntry>.appendCapped(level: String, msg: String, cap: Int = DEVICE_LOG_CAP): List<LogEntry> {
    val next = LogEntry(level, msg, 0, seq = (lastOrNull()?.seq ?: 0) + 1)
    return if (size < cap) this + next else takeLast(cap - 1) + next
}

data class RunResult(
    val status: String,          // finished | exited | error | cancelled | unknown
    val error: String?,
    val logs: List<LogEntry>,
    val code: String
) {
    val ok: Boolean get() = status == "finished" || status == "exited"
}

/**
 * 本次运行产生的日志：[mark] 是开跑前的最后一条。真机日志面板跨运行累积，直接 takeLast
 * 会把上一次运行的报错算到这一次头上。按对象身份找（内容相同的新条目不算）；找不到说明途中被清空
 * 或被 [DEVICE_LOG_CAP] 挤掉了更早的条目，剩下的全属于本次。
 */
fun List<LogEntry>.after(mark: LogEntry?): List<LogEntry> {
    val i = if (mark == null) -1 else indexOfLast { it === mark }
    return if (i < 0) this else drop(i + 1)
}
