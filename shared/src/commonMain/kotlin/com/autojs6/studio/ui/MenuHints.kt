package com.autojs6.studio.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

private val SHORTCUT_LEADING_RE = Regex("^快捷键\\s+\\S+\\s*")
private val SHORTCUT_PAREN_RE = Regex("\\s*[（(][^（）()]*\\b(Ctrl|Shift|Alt|F\\d{1,2})\\b[^（）()]*[）)]")

/** 「⋯」菜单所在平台有没有键盘；由 [ProvideMenuHints] 提供，默认按有键盘处理。 */
internal val LocalMenuKeyboard = staticCompositionLocalOf { true }

@Composable
internal fun ProvideMenuHints(hasKeyboard: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalMenuKeyboard provides hasKeyboard, content = content)
}

/**
 * 菜单副标题里的快捷键提示只对有键盘的平台有意义。
 * 手机上原样显示「快捷键 Ctrl+S」「（F6）」只会让人去找并不存在的按键，这里把它们去掉；
 * 其余说明文字（「生成 AutoJs6 脚本」「逐条核验真机控件定位」）照常保留。
 */
internal fun menuHint(subtitle: String, hasKeyboard: Boolean): String {
    if (hasKeyboard) return subtitle
    return SHORTCUT_PAREN_RE.replace(SHORTCUT_LEADING_RE.replace(subtitle, ""), "").trim()
}
