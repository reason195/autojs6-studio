package com.autojs6.studio.model

import com.autojs6.studio.config.AppConfig
import com.autojs6.studio.platform.nowMillis

/** Factory for creating blank projects wired with configured device defaults. */
object Samples {

    fun emptyProject(name: String = "未命名项目"): Project = Project(
        name = name,
        root = Project.rootBlock(),
        modules = emptyList(),
        bridge = BridgeSettings(
            // 新项目不绑定任何硬编码设备地址；预置设备只作为下拉候选。
            url = "",
            devices = AppConfig.devices
        ),
        createdAt = nowMillis()
    )
}
