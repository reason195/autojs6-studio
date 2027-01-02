package com.autojs6.studio.ui

import com.autojs6.studio.config.PresetTokens
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 启动时恢复桥接 / ProxyPin 地址与预置设备，并决定是否做首启探活。
 *
 * 拆到独立文件以控制 StudioState.kt 行数；预置设备和预置令牌只读用户本机私有文件
 * [PresetTokens.PATH]，源码与默认工程不内置任何内网 IP，也不会首启就探测陌生地址。
 */
internal fun StudioState.restoreStartupBridgeAndProxyConfig(
    defaultUrl: String,
    savedBridgeUrl: String?,
    savedBridgeDevices: List<Pair<String, String>>?,
    loadWarning: String?
) {
    val projectUrl = repo.current.bridge.url
    bridgeUrl = when {
        savedBridgeUrl != null -> savedBridgeUrl
        projectUrl.isNotBlank() && projectUrl != defaultUrl -> projectUrl
        // 兼容旧版本：若尚未有独立桥接配置文件且仅记住了一台设备令牌，优先恢复该设备地址
        rememberToken && bridge.authMap().size == 1 -> bridge.authMap().keys.first()
        else -> projectUrl.ifBlank { defaultUrl }
    }
    if (bridgeUrl.isNotBlank() && repo.current.bridge.url != bridgeUrl) {
        repo.updateBridgeUrl(bridgeUrl)
    }
    savedBridgeDevices?.forEach { (u, n) ->
        if (u.isNotBlank() && repo.current.bridge.devices.none { normUrl(it.url) == normUrl(u) }) {
            repo.saveDevice(u, n)
        }
    }

    // 预置设备与预置令牌只从用户本机私有文件 PresetTokens 读取，源码不内置任何内网 IP。
    val presetMap = PresetTokens.parse(platform.readTextFile(PresetTokens.PATH))
    presetMap.forEach { (u, t) ->
        if (bridge.authMap()[normUrl(u)].isNullOrEmpty()) {
            bridge.setAuthFor(u, t)
        }
    }
    // 先持久化令牌，确保 loadAiConfig / proxyPinTokenFor 能从 authMap 取回预置令牌。
    persistTokens()
    bridge.setUrl(bridgeUrl)
    bridgeToken = bridge.authMap()[normUrl(bridgeUrl)]?.removePrefix("Bearer ").orEmpty()
    val hadSavedProxyUrl = platform.readTextFile(StudioState.AI_CONFIG_PATH)?.let { raw ->
        runCatching {
            (Json.parseToJsonElement(raw) as? JsonObject)?.get("proxyPinUrl")
                ?.let { (it as? JsonPrimitive)?.contentOrNull }
        }.getOrNull()
    }?.isNotBlank() == true
    loadAiConfig()
    loadAiSessionLog()

    // 预置地址进入对应下拉：端口 9127 为 ProxyPin，其余归入 AutoJs6。
    presetMap.keys.forEach { u ->
        val authority = u.removePrefix("http://").removePrefix("https://").substringBefore("/")
        val port = authority.substringAfterLast(':', "").toIntOrNull()
        if (port == 9127) {
            if (repo.current.bridge.proxyPinDevices.none { normUrl(it.url) == normUrl(u) }) {
                repo.saveProxyPinDevice(u, "ProxyPin-${authority.substringBefore(':')}")
            }
        } else {
            if (repo.current.bridge.devices.none { normUrl(it.url) == normUrl(u) }) {
                repo.saveDevice(u, "AutoJs6-${authority.substringBefore(':')}")
            }
        }
    }

    // 占位地址修正：旧版默认/示例地址（192.168.1.100）只是安装占位，不是用户主动选的真机。
    val autoPlaceholderHost = "192.168.1.100"
    val currentHost = bridgeUrl.removePrefix("http://").removePrefix("https://").substringBefore(":")
    if (currentHost == autoPlaceholderHost) {
        bridgeUrl = ""
        repo.updateBridgeUrl("")
        bridge.setUrl("")
    }
    val proxyDefault = "http://127.0.0.1:9127/mcp"
    val proxyIsDefault = proxyPinUrl.isBlank() || normUrl(proxyPinUrl) == normUrl(proxyDefault)
    val presetProxyUrl = presetMap.keys.firstOrNull {
        it.removePrefix("http://").removePrefix("https://").substringBefore("/").substringAfterLast(':', "") == "9127"
    }
    if (proxyIsDefault && presetProxyUrl != null) {
        proxyPinState.url = presetProxyUrl
        proxyPinState.token = proxyPinTokenFor(presetProxyUrl)
        persistAiConfig()
        persistAiTokens()
    }
    bridgeToken = bridge.authMap()[normUrl(bridgeUrl)]?.removePrefix("Bearer ").orEmpty()
    persistBridgeConfig()

    val seenGuide = platform.readTextFile(StudioState.GUIDE_MARKER) == "1"
    themeMode = ThemeMode.parse(platform.readTextFile(StudioState.THEME_PATH))
    restoreUiState()
    if (!seenGuide) {
        overlay = Overlay.GUIDE
    }

    refreshCode()
    recomputeDiag()
    loadWarning?.let {
        statusHint = it
        toast(it)
    }

    if (bridgeUrl.isNotBlank() && !bridgeUrl.contains(autoPlaceholderHost)) connectDevice()
    val isLocalLoopbackProxy = proxyPinUrl.substringAfter("://").substringBefore(":") in setOf("127.0.0.1", "localhost")
    if (proxyPinUrl.isNotBlank() && (hadSavedProxyUrl || !isLocalLoopbackProxy || presetProxyUrl != null)) {
        testProxyPinConnection()
    }
}
