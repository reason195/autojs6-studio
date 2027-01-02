package com.autojs6.studio.ui

import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import com.autojs6.studio.platform.nowMillis
import kotlinx.coroutines.launch

// 连接探活。原先和 StudioState 的字段混在一起，现在单独成文件；行为不变，只多了一件事：
// AutoJs6 那一路断开 / 恢复时会写一条日志并更新状态文字（见 StudioStateConnect.kt），
// 不再只把连接灯涂红。

/**
 * 30s 一轮的双通道探活：只判断"连得上/连不上"，不碰会话、不改运行状态。
 *
 * - AutoJs6：`McpClient.ping()` 内部走 `ensureReady()`（已握手就复用，不会二次 initialize
 *   把正在用的 session 作废）；正在跑真机脚本（[StudioState.running]）时直接跳过，避免抢通道。
 * - ProxyPin：`listTools` 是最轻的可用调用，成功即视为在线；失败置灰。
 */
internal fun StudioState.startConnectionHeartbeat() {
    connJob?.cancel()
    connJob = scope.launch {
        while (isActive) {
            probeAutoJs6()
            probeProxyPin()
            delay(30_000)
        }
    }
}

private suspend fun StudioState.probeAutoJs6() {
    if (bridgeUrl.isBlank()) {
        autojs6Conn = "idle"
        return
    }
    if (running) return
    val previous = autojs6Conn
    runSuspendCatching { bridge.ping() }
        .onSuccess {
            autojs6Conn = "ok"
            noteConnectionRestored(previous)
        }
        .onFailure { e ->
            if (autojs6Conn != "run") autojs6Conn = "err"
            noteConnectionLost(previous, e)
        }
}

private suspend fun StudioState.probeProxyPin() {
    val url = proxyPinUrl
    if (url.isBlank()) {
        proxyPinState.conn = "idle"
        return
    }
    // 手动测试进行中时让测试独占客户端与灯色，避免心跳抢先改回 ok/err。
    if (proxyPinTestLevel == "run") return
    val token = proxyPinToken
    // 心跳只做连通性轻量探测，不再每周期 configure（连接/测试路径已配置好客户端）。
    runSuspendCatching {
        proxyPin.listTools(timeoutMs = 8_000)
    }.onSuccess {
        if (proxyPinUrl == url && proxyPinToken == token && proxyPinTestLevel != "run") {
            proxyPinState.conn = "ok"
            proxyPinState.lastOkAt = nowMillis()
        }
    }.onFailure {
        if (proxyPinUrl == url && proxyPinToken == token && proxyPinTestLevel != "run") {
            proxyPinState.conn = "err"
        }
    }
}
