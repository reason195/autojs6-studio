package com.autojs6.studio.config

import com.autojs6.studio.model.DeviceEntry

/**
 * Frequently used devices, shipped as defaults so the device dropdown is populated on first run.
 * Addresses are committed as defaults; the four preset devices ship with their own tokens in
 * [defaultTokens] (LAN-only, only meaningful to a device on the same network). Tokens are kept in
 * the platform's private storage while the "记住令牌" switch is on (default).
 *
 * 预置四台真机（用户自己的设备，开箱即用）：
 *  - AutoJs6（MCP 自动化桥）一加 12 / 魅族 17 Pro，端口 9637
 *  - ProxyPin（抓包流量）一加 12 / 魅族 17 Pro，端口 9127
 * 令牌见 [defaultTokens]：内网 192.168.x 地址，仅在持局域网访问权的设备上有意义。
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

    /** 预置令牌：与 [devices] / [proxyPinDevices] 一一对应，首次安装自动写入本机记忆。 */
    val defaultTokens: Map<String, String> = mapOf(
        "http://192.168.1.6:9637/mcp" to "5L0FuZdPCANealYm3MHmIzrW27NhbkkWpKgmpz0kAm0",
        "http://192.168.1.17:9637/mcp" to "I5OYbvCLFTIqMcUpYLoNDLJbYmWpHtpmOFfJ5mBICtY",
        "http://192.168.1.6:9127/mcp" to "462eeee1aeab1af237eeca1b216ad85221740e89e27244d7",
        "http://192.168.1.17:9127/mcp" to "e88ce8f990f533240b0afcc473a22579cecb75a70b577098"
    )

    val defaultUrl: String get() = devices.firstOrNull()?.url ?: ""
}