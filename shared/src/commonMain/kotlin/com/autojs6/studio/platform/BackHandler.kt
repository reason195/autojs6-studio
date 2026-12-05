package com.autojs6.studio.platform

import androidx.compose.runtime.Composable

/**
 * 拦截系统返回键。Android 上用于「全屏分步搭建时先退出全屏，而不是退出应用」；
 * 桌面端没有系统返回键，是空实现。
 */
@Composable
expect fun BackHandler(enabled: Boolean = true, onBack: () -> Unit)
