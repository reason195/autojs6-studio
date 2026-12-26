package com.autojs6.studio.ui

import androidx.compose.runtime.Composable

/**
 * 画布头部的快捷入口（只在宽屏布局出现）：流程大纲 / 模块库 / 历史版本 / 项目库。
 *
 * 这四样以前只藏在「⋯」菜单里（一共 23 项），桌面上有空间，就放到它们起作用的地方。
 * 手机上画布头部只留作用域标签、撤销 / 重做和多选，这里不显示。
 */
@Composable
internal fun QuickAccessActions(state: StudioState, visible: Boolean) {
    if (!visible) return
    QuietTextAction("大纲") { state.openOutline() }
    QuietTextAction("模块库") { state.openModuleLibrary() }
    QuietTextAction("历史版本") { state.openVersions() }
    QuietTextAction("项目库") { state.openProjectLibrary() }
}
