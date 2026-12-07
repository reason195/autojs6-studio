package com.autojs6.studio.runtime

data class LogEntry(val level: String, val msg: String, val t: Long)

data class RunResult(
    val status: String,          // finished | exited | error
    val error: String?,
    val logs: List<LogEntry>,
    val code: String
) {
    val ok: Boolean get() = status == "finished" || status == "exited"
}
