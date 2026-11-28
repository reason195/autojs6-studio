package cn.dumate.a6studio.config

import cn.dumate.a6studio.model.DeviceEntry

/**
 * Frequently used devices, shipped as defaults so the device dropdown is populated on first run.
 * Addresses are committed; tokens live in [defaultTokens] when present, otherwise in memory or
 * (if the user opts in) in platform storage.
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
        "http://192.168.1.17:9127/mcp" to "3243b65e6f3ee38c739e79c11c34df20f180c6a8368b782d"
    )

    val defaultUrl: String get() = devices.firstOrNull()?.url ?: ""
}