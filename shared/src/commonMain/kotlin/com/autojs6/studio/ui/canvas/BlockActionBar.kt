package com.autojs6.studio.ui.canvas

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.model.Block
import com.autojs6.studio.store.ProjectRepo
import com.autojs6.studio.ui.Palette as P

/** 画布上的「试跑」入口：只跑一块 / 从这块开始 / 跑到这块之前。 */
internal enum class RunBlockAction(val label: String) {
    ONLY("单独运行这一块"),
    FROM("从这一块开始运行"),
    UNTIL("运行到这一块之前")
}

/**
 * 选中积木后底部展开的操作栏。
 *
 * 从 CanvasPanel 拆出来：画布文件有行数棘轮，且这段只依赖 block/repo，
 * 单步试跑与断点入口加在这里不会继续撑大画布渲染代码。
 */
@Composable
internal fun BlockActionBar(
    block: Block,
    repo: ProjectRepo,
    onCommit: () -> Unit,
    isBreakpoint: Boolean = false,
    onToggleBreakpoint: ((String) -> Unit)? = null,
    onRunBlock: ((String, RunBlockAction) -> Unit)? = null,
    onAskAiAboutBlock: ((Block) -> Unit)? = null
) {
    var runMenu by remember(block.id) { mutableStateOf(false) }
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        ActionPill(Icons.Filled.KeyboardArrowUp, "上移") { repo.shiftBlock(block.id, -1); onCommit() }
        ActionPill(Icons.Filled.KeyboardArrowDown, "下移") { repo.shiftBlock(block.id, 1); onCommit() }
        ActionPill(Icons.Filled.AddCircle, "复制") { repo.duplicateBlock(block.id); onCommit() }
        ActionPill(Icons.Filled.Clear, if (block.disabled) "启用" else "跳过") { repo.toggleDisabled(block.id); onCommit() }
        if (onToggleBreakpoint != null) {
            TextPill(
                label = if (isBreakpoint) "断点 ✓" else "断点",
                active = isBreakpoint,
                onClick = { onToggleBreakpoint(block.id) }
            )
        }
        if (onRunBlock != null) {
            Box {
                TextPill(label = "▶ 试跑", onClick = { runMenu = true })
                DropdownMenu(expanded = runMenu, onDismissRequest = { runMenu = false }) {
                    RunBlockAction.entries.forEach { action ->
                        DropdownMenuItem(
                            text = { Text(action.label, fontSize = 12.sp, color = P.text) },
                            onClick = {
                                runMenu = false
                                onRunBlock(block.id, action)
                            }
                        )
                    }
                }
            }
        }
        if (onAskAiAboutBlock != null) {
            ActionPill(Icons.Filled.Search, "AI建议") { onAskAiAboutBlock(block) }
        }
        ActionPill(Icons.Filled.Delete, "删除", danger = true) { repo.removeBlock(block.id); onCommit() }
    }
}

@Composable
private fun ActionPill(icon: ImageVector, label: String, danger: Boolean = false, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val tint = if (danger) P.err else P.textDim
    Row(
        Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(
                when {
                    pressed -> tint.copy(alpha = 0.14f)
                    danger -> P.err.copy(alpha = 0.06f)
                    else -> P.panelAlt
                }
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
        Text(label, fontSize = 11.sp, color = tint, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun TextPill(label: String, active: Boolean = false, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val tint = if (active) P.err else P.textDim
    Row(
        Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(if (pressed) tint.copy(alpha = 0.14f) else P.panelAlt)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 11.sp, color = tint, maxLines = 1, softWrap = false)
    }
}
