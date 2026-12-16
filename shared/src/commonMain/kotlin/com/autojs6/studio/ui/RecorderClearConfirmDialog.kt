package com.autojs6.studio.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.recorder.RecEvent
import com.autojs6.studio.recorder.RecorderMode
import com.autojs6.studio.recorder.RecorderStatus
import com.autojs6.studio.ui.components.Chip
import com.autojs6.studio.ui.panes.SmallButton

@Composable
internal fun RecorderEventKindChip(state: StudioState, e: RecEvent) {
    when (e.type) {
        "start" -> Chip("开始", Palette.ok)
        "error" -> Chip("报错", Palette.err)
        "key" -> Chip("按键", Palette.textDim)
        "swipe" -> Chip("滑动", Palette.info)
        "scroll" -> Chip("滚动", Palette.info)
        "input" -> Chip("输入", Palette.accent)
        "long_click" -> Chip("长按", Palette.ok)
        else -> if (state.recorderController.pickSelector(e) != null) Chip("点击", Palette.ok)
        else Chip("点击", Palette.warn)
    }
}

/** 录制模式切换栏（无障碍事件 vs 触摸坐标），独立放置以控制 Overlays.kt 行数。 */
@Composable
internal fun RecorderModeBar(state: StudioState) {
    val s = state.recorderState
    val locked = s.status == RecorderStatus.RECORDING || s.starting
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("录制模式：", fontSize = 11.sp, color = Palette.textDim)
        SmallButton(
            label = "无障碍事件（推荐）",
            primary = s.mode == RecorderMode.ACCESSIBILITY,
            enabled = !locked
        ) { state.recorderSetMode(RecorderMode.ACCESSIBILITY) }
        SmallButton(
            label = "触摸坐标",
            primary = s.mode == RecorderMode.TOUCH,
            enabled = !locked
        ) { state.recorderSetMode(RecorderMode.TOUCH) }
    }
}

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
