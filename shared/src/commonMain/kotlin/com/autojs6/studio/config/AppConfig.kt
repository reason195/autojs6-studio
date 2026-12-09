package com.autojs6.studio.config

import com.autojs6.studio.model.DeviceEntry

/**
 * Frequently used device addresses, shipped as defaults so the device dropdown is populated on
 * first run. **Tokens are deliberately not in this file**: this repository is public, and a token
 * committed here is a token leaked to everyone (git history keeps it even after deletion).
 * Preset tokens live in the user's private config dir instead — see [PresetTokens.PATH].
 *
 * 预置四台真机地址（用户自己的设备，开箱即用）：
 *  - AutoJs6（MCP 自动化桥）一加 12 / 魅族 17 Pro，端口 9637
 *  - ProxyPin（抓包流量）一加 12 / 魅族 17 Pro，端口 9127
 * 令牌放本机 [PresetTokens.PATH]；内网 192.168.x 地址，仅在持局域网访问权的设备上有意义。
 */
object AppConfig {
    /** AutoJs6 真机桥设备（真机页「连接」→ AutoJs6 MCP 下拉）。 */
    val devices: List<DeviceEntry> = listOf(
        DeviceEntry("http://192.168.1.6:9637/mcp", "AutoJs6-Oneplus-12"),
        DeviceEntry("http://192.168.1.17:9637/mcp", "AutoJs6-Meizu-17-Pro")
    )

    /** ProxyPin 抓包设备（真机页「连接」→ ProxyPin MCP 下拉）。 */
    val proxyPinDevices: List<DeviceEntry> = listOf(
        DeviceEntry("http://192.168.1.6:9127/mcp", "ProxyPin-OnePlus-12"),
        DeviceEntry("http://192.168.1.17:9127/mcp", "ProxyPin-Meizu-17-Pro")
    )

    val defaultUrl: String get() = devices.firstOrNull()?.url ?: ""
}