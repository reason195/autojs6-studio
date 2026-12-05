package com.autojs6.studio.platform

import androidx.compose.runtime.Composable

/** Desktop windows have no system back key. */
@Composable
actual fun BackHandler(enabled: Boolean, onBack: () -> Unit) = Unit
