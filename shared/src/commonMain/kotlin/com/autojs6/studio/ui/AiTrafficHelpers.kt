package com.autojs6.studio.ui

/** 从 AiTrafficPane 拆出的纯文本辅助函数，保持该文件在行数棘轮上限内。 */
internal fun truncateWithEllipsis(text: String, maxLen: Int): String =
    if (text.length <= maxLen) text else text.take((maxLen - 1).coerceAtLeast(1)) + "…"

internal fun formatDurationMsHuman(raw: String): String {
    val ms = raw.toLongOrNull() ?: return "等待 ${raw}ms"
    if (ms < 1000L) return "等待 ${ms}ms"
    val tenths = (ms + 50L) / 100L
    return if (tenths % 10L == 0L) "等待 ${tenths / 10L}秒" else "等待 ${tenths / 10L}.${tenths % 10L}秒"
}
