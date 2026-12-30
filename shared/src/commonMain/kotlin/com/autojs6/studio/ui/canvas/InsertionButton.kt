package com.autojs6.studio.ui.canvas

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.ui.*

@Composable
internal fun useInspector() = LocalSeparateInspector.current || LocalEditor.current.platformRef.name == "android"

@Composable
internal fun InsertionButton(parent: String, slot: String, index: Int) {
    val state = LocalEditor.current
    if (state.multiEdit || state.paletteDrag.active) return
    val spacing = state.workspace.spacing
    val touch = state.platformRef.name == "android"
    if (touch) {
        // 主程序和模块共用画布空态。只给空分支留一个明确的入口。
        if (index == 0 && parent != state.repo.scopeRootId() && state.repo.containerList(parent, slot).isNullOrEmpty()) {
            com.autojs6.studio.ui.panes.SmallButton("＋ 添加积木") { state.openInsert(parent, slot, 0) }
        }
        return
    }
    if (spacing == Spacing.DENSE && index == 0 && !state.repo.containerList(parent, slot).isNullOrEmpty()) return
    Box(Modifier.fillMaxWidth().height((18 + spacing.gap).dp), contentAlignment = Alignment.Center) {
        Box(Modifier.width(1.dp).fillMaxHeight().background(Palette.border))
        Box(
            Modifier.fillMaxHeight().width(48.dp).clip(CircleShape)
                .background(Palette.panelAlt)
                .clickable(role = Role.Button, onClickLabel = "在第 ${index + 1} 个位置插入积木") {
                    state.openInsert(parent, slot, index)
                },
            contentAlignment = Alignment.Center
        ) { Text("＋", color = Palette.accent, fontSize = 15.sp) }
    }
}
