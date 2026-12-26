package com.autojs6.studio.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.picker.PickToBlock
import com.autojs6.studio.ui.panes.SmallButton

/**
 * 拾取器「画面直接生成」模式的详情区。
 *
 * 单独一个文件是为了不把 Overlays.kt 顶过行数棘轮：这一块只依赖"当前选中的控件"，
 * 和参数回填的详情完全无关，拆开也不影响那边的逻辑。
 */
@Composable
internal fun PickerNewBlockDetail(state: StudioState) {
    val selected = state.pickerState.selected
    Column {
        Text("画面直接生成积木", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
        Spacer(Modifier.height(6.dp))
        Text(
            if (selected == null) "在左边截图上点一下要操作的地方（可先拖出一块区域下钻）"
            else "已选中：${PickToBlock.label(selected)}",
            fontSize = 10.5.sp,
            color = Palette.textDim
        )
        Spacer(Modifier.height(8.dp))
        SmallButton("生成点击积木", primary = selected != null, enabled = selected != null) {
            state.createClickBlockFromPicked()
        }
        Spacer(Modifier.height(4.dp))
        SmallButton("生成等待积木", enabled = selected != null) { state.createWaitBlockFromPicked() }
        Spacer(Modifier.height(8.dp))
        Text(
            "生成的积木会加到当前画布末尾；没有文字 / 描述 / id 的控件会提示改用坐标点击。",
            fontSize = 10.5.sp,
            color = Palette.textDim
        )
    }
}
