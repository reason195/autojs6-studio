package com.autojs6.studio.ui.panes

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.ui.Palette as P
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.connectLoopbackAutoJs6
import com.autojs6.studio.ui.connectViaUsb

/**
 * 真机页连接按钮旁、按平台才有的两种「不用手填地址」的入口：
 *
 * - **连接本机 AutoJs6**（Android）：Studio 和 AutoJs6 装在同一台手机上时连回环地址，
 *   不用查手机 IP，也不依赖「允许局域网连接」。
 * - **通过 USB 连接**（桌面）：`adb forward` 把本机端口接到手机，不依赖 Wi-Fi。
 *
 * 直接放进连接按钮那一行（FlowRow），哪个平台就显示哪个。
 */
@Composable
internal fun DeviceConnectExtras(state: StudioState) {
    if (state.platformRef.name == "android") {
        SmallButton("连接本机 AutoJs6") { state.connectLoopbackAutoJs6() }
    }
    if (state.platformRef.usbBridge != null) {
        SmallButton(if (state.usbBusy) "USB 连接中…" else "通过 USB 连接", enabled = !state.usbBusy) {
            state.connectViaUsb()
        }
    }
    if (state.usbNote.isNotBlank()) {
        Text(
            state.usbNote,
            fontSize = 10.5.sp,
            lineHeight = 13.sp,
            color = P.textDim,
            modifier = Modifier.padding(top = 2.dp)
        )
    }
}
