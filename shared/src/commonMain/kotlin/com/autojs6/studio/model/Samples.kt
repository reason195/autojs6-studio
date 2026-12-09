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
            url = AppConfig.devices.firstOrNull()?.url ?: "",
            devices = AppConfig.devices
        ),
        createdAt = nowMillis()
    )
}
