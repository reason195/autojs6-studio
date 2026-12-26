package com.autojs6.studio.config

import com.autojs6.studio.model.DeviceEntry

/**
 * Default endpoint settings. **Neither addresses nor tokens of a developer's LAN devices are
 * hardcoded in this public repository.** Preset devices and their tokens are read from the user's
 * own private [PresetTokens.PATH] file on this machine; saved devices live in project/user config.
 */
object AppConfig {
    /** 预留预置位（默认空表，不再内置作者内网 IP）；预置设备来自本机私有 [PresetTokens.PATH]。 */
    val devices: List<DeviceEntry> = emptyList()

    /** 预留预置位（默认空表）；ProxyPin 预置设备同样来自本机私有 [PresetTokens.PATH]。 */
    val proxyPinDevices: List<DeviceEntry> = emptyList()

    /**
     * 首次启动的默认桥接地址：故意留空，不自动连接任何内置 IP。
     * 预置设备只作为下拉候选（由用户主动选择后才连接），避免把内网地址写死进默认配置，
     * 也避免首次打开就拿一个不属于当前网络的地址反复探活。
     */
    const val defaultUrl: String = ""
}