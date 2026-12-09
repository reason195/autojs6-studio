package com.autojs6.studio.bridge

data class TrafficFlow(
    val flowId: String,
    val method: String,
    val url: String,
    val domain: String,
    val path: String,
    val status: Int = 0,
    val durationMs: Int = -1,
    val responseSize: Int = 0,
    val isWebSocket: Boolean = false
)

/** ProxyPin 已保存的历史抓包会话条目（来自 `list_histories`）。 */
data class ProxyPinHistorySession(
    val id: Long,
    val name: String,
    val requestCount: Int = 0
)
