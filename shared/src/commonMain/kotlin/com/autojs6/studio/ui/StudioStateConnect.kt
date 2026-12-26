package com.autojs6.studio.ui

import com.autojs6.studio.bridge.BridgeException
import kotlinx.coroutines.launch

/** Studio 与 AutoJs6 装在同一台手机上时的本机回环地址。 */
const val LOOPBACK_AUTOJS6_URL = "http://127.0.0.1:9637/mcp"

private const val TOKEN_HINT = "还需要填一次令牌：手机 AutoJs6 → 插件 → MCP Server → 设置 → 复制令牌"

/**
 * Studio 和 AutoJs6 装在同一台手机上：直接连本机回环地址。
 *
 * 不用去设置里查手机 IP，也不依赖「允许局域网连接」那个默认关闭的开关
 * （那个开关只管别的设备连进来，本机回环不受影响）。以后在常用设备里也留一项，下拉就能切回。
 */
fun StudioState.connectLoopbackAutoJs6() {
    updateBridgeUrl(LOOPBACK_AUTOJS6_URL)
    flushConfigPersist()
    if (repo.current.bridge.devices.none { normUrl(it.url) == normUrl(LOOPBACK_AUTOJS6_URL) }) {
        repo.saveDevice(LOOPBACK_AUTOJS6_URL, "本机 AutoJs6")
    }
    if (bridgeToken.isBlank()) toast("已填入本机地址。$TOKEN_HINT")
    connectDevice()
}

/**
 * 桌面端：用 `adb forward` 把本机端口接到手机上的 MCP Server，再连这个本机地址。
 *
 * 不依赖 Wi-Fi，也不受手机上「允许局域网连接」开关影响。adb 的查找、设备选择、端口回退都在
 * 平台实现里（桌面上是 [com.autojs6.studio.platform.UsbBridge]），这里只管状态与衔接。
 */
fun StudioState.connectViaUsb() {
    val tunnel = platform.usbBridge ?: return
    if (usbBusy) return
    usbBusy = true
    usbNote = "正在通过 USB 连接…"
    scope.launch {
        val opened = runCatching { tunnel.open() }
        usbBusy = false
        opened.onSuccess { url ->
            usbNote = "USB 通道已建立：$url"
            usbTunnelUrl = url
            updateBridgeUrl(url)
            flushConfigPersist()
            if (bridgeToken.isBlank()) toast("USB 通道已建立。$TOKEN_HINT")
            connectDevice()
        }.onFailure { e ->
            usbNote = safeErrorMessage(e)
            toast(usbNote)
        }
    }
}

/** 连接 / 运行 / 退出之前调用：把地址栏、令牌框里还没落盘的输入立刻写盘。 */
fun StudioState.flushConfigPersist() {
    bridgeConfigPersist.flush()
    tokensPersist.flush()
}

/**
 * 心跳探活失败时把原因说出来。
 *
 * 以前探活失败只会把连接灯涂红，既不写日志也不改状态文字，用户得点进真机页才知道为什么。
 * 这里只在「刚断开」的那一刻（上一轮还是通的）记录一次，之后每 30 秒一轮不再刷屏。
 */
internal fun StudioState.noteConnectionLost(previous: String, e: Throwable) {
    if (previous != "ok") return
    appendDevice("err", describeBridgeFailure(e))
    deviceStatusText = "真机连接中断：${shortConnectionReason(e)}"
}

/** 探活重新连通：把上一轮写的「连接中断」撤掉，恢复成正常的设备文字。 */
internal fun StudioState.noteConnectionRestored(previous: String) {
    if (previous != "err") return
    if (deviceStatusText.startsWith("真机连接中断")) {
        deviceStatusText = deviceInfo?.let { "真机：${it.label}" } ?: "真机：已重新连上"
    }
    appendDevice("info", "真机连接已恢复")
}

/** 一句话版的原因，放在底栏状态文字里；完整提示见 [describeBridgeFailure]。 */
internal fun shortConnectionReason(e: Throwable): String = when ((e as? BridgeException)?.code) {
    "TIMEOUT" -> "手机不应答"
    "NETWORK" -> "网络连不上"
    "UNAUTHORIZED" -> "令牌被拒"
    "PAIRING_REQUIRED" -> "等手机上点允许"
    "BAD_ENDPOINT" -> "地址不是 MCP 端点"
    "EMPTY_BODY", "EMPTY_RESPONSE" -> "手机没返回内容"
    else -> e.message?.take(40)?.takeIf { it.isNotBlank() } ?: "连接断开"
}

/** 退出前关闭 USB 转发；没有建立过通道就什么都不做。 */
fun StudioState.closeUsbTunnel() {
    platform.usbBridge?.close()
    usbTunnelUrl = ""
}
