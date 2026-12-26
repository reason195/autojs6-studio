package com.autojs6.studio.model

import com.autojs6.studio.config.AppConfig
import com.autojs6.studio.platform.nowMillis

/** Factory for creating blank projects wired with configured device defaults. */
object Samples {

    /** 可离线编辑的练习，只在用户主动运行后显示提示和日志。 */
    fun practiceProject(): Project {
        val blocks = listOf(
            newBlock("toast", mapOf("text" to ParamValue.Text("你好，AutoJs6！"))),
            newBlock("sleep"),
            newBlock("log", mapOf("text" to ParamValue.Text("我的第一个脚本运行完成")))
        )
        return emptyProject("我的第一个脚本").copy(root = Project.rootBlock().copy(children = mapOf("body" to blocks)))
    }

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
