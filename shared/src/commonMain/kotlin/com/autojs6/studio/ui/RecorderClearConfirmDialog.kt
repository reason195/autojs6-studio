package com.autojs6.studio.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.autojs6.studio.ui.panes.SmallButton

/** 录制面板「清空」二次确认：不可撤销，先确认再 reset。独立文件，避免 Overlays.kt 超行。 */
@Composable
internal fun RecorderClearConfirmDialog(state: StudioState, count: Int) {
    AlertDialog(
        onDismissRequest = { state.confirmClearRecording = false },
        confirmButton = {
            SmallButton("清空", primary = true) {
                state.confirmClearRecording = false
                state.recorderClear()
            }
        },
        dismissButton = { SmallButton("取消") { state.confirmClearRecording = false } },
        title = { Text("清空录制事件？") },
        text = { Text("将删除当前 $count 条录制事件，此操作不可撤销。") }
    )
}
