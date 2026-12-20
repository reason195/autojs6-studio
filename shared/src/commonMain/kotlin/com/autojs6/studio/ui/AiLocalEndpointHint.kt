package com.autojs6.studio.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.sp

/** Explain localhost semantics consistently for local model endpoints on desktop and Android. */
@Composable
internal fun AiLocalEndpointHint() {
    Text(
        "桌面端 127.0.0.1 指运行 Studio 的电脑；Android 端指手机本身。若模型运行在电脑上，请在手机端填电脑的局域网 IP，并允许服务监听局域网及通过防火墙。",
        fontSize = 10.5.sp,
        color = Palette.textDim
    )
}
