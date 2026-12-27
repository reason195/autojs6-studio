package com.autojs6.studio.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.diagnose.Level
import com.autojs6.studio.model.Scope
import com.autojs6.studio.platform.systemBarPadding
import com.autojs6.studio.ui.canvas.CanvasPanel
import com.autojs6.studio.ui.components.Divider
import com.autojs6.studio.ui.components.SectionTabs
import com.autojs6.studio.ui.fields.LocalTextFocusTracker
import com.autojs6.studio.ui.fields.trackTextFocus
import com.autojs6.studio.ui.palette.PalettePanel
import com.autojs6.studio.ui.panes.CodePane
import com.autojs6.studio.ui.panes.DevicePane
import com.autojs6.studio.ui.panes.DiagPane
import com.autojs6.studio.ui.panes.HelpPane
import com.autojs6.studio.ui.panes.RunPane
import com.autojs6.studio.ui.panes.SmallButton
import com.autojs6.studio.ui.panes.StepGuideScreen

/** 生成结果的摘要与代码预览；新脚本导出为默认操作。 */
@Composable
internal fun StepPreviewDialog(state: StudioState) {
    var runtimeOpen by remember(state.stepPreviewOpen) { mutableStateOf(false) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { state.stepperCancelPreview() },
        title = { Text("脚本预览", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Palette.text) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())
            ) {
                Text(state.stepPreviewSummary, fontSize = 12.sp, color = Palette.textDim)

                if (state.stepEntries.isNotEmpty()) {
                    Text("步骤清单", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        state.stepEntries.forEachIndexed { index, entry ->
                            val kind = if (entry is com.autojs6.studio.step.NodeTapStep) "点击" else "模板"
                            Text(
                                "#${index + 1} [$kind] ${entry.label}",
                                fontSize = 11.sp, color = Palette.textDim
                            )
                        }
                    }
                }

                Text("生成的流程代码", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                val flowCode = state.stepPreviewFlowCode
                Text(
                    flowCode.take(8000) + if (flowCode.length > 8000) "\n…（流程代码已截断，保存时会写完整脚本）" else "",
                    fontSize = 10.5.sp, color = Palette.text, fontFamily = FontFamily.Monospace,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.codeBg).padding(10.dp)
                )

                if (state.stepPreviewRuntimeLines > 0) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.panelAlt)
                            .clickable { runtimeOpen = !runtimeOpen }.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "运行时库（${state.stepPreviewRuntimeLines} 行，已折叠）",
                            fontSize = 11.sp, color = Palette.textDim, modifier = Modifier.weight(1f)
                        )
                        Text(if (runtimeOpen) "收起" else "展开", fontSize = 11.sp, color = Palette.accent, fontWeight = FontWeight.Medium)
                    }
                    if (runtimeOpen) {
                        val runtime = state.stepPreviewRuntimeCode
                        Text(
                            runtime.take(20000) + if (runtime.length > 20000) "\n…（运行时库预览已截断）" else "",
                            fontSize = 10.5.sp, color = Palette.textDim,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.codeBg).padding(10.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            SmallButton("保存为新 JS", primary = true) { state.stepperSaveNewScript() }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "复制", fontSize = 12.5.sp, color = Palette.accent,
                    modifier = Modifier.clickable { state.stepperCopyPreviewCode() }.padding(8.dp)
                )
                Text(
                    "替换工程", fontSize = 12.5.sp, color = Palette.warn,
                    modifier = Modifier.clickable { state.stepperRequestReplaceCurrent() }.padding(8.dp)
                )
                Text(
                    "取消", fontSize = 12.5.sp, color = Palette.textDim,
                    modifier = Modifier.clickable { state.stepperCancelPreview() }.padding(8.dp)
                )
            }
        },
        containerColor = Palette.card
    )
}

@Composable
internal fun StepErrorDialog(state: StudioState) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { state.stepperDismissError() },
        title = { Text("还不能生成脚本", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Palette.text) },
        text = { Text(state.stepErrorDialog, fontSize = 13.sp, color = Palette.textDim) },
        confirmButton = {
            SmallButton("知道了", primary = true) { state.stepperDismissError() }
        },
        containerColor = Palette.card
    )
}

@Composable
internal fun StepReplaceConfirm(state: StudioState) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { state.stepReplaceConfirmOpen = false },
        title = { Text("替换当前工程？", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Palette.text) },
        text = { Text("当前工程将被交互脚本替换。替换后可使用撤销恢复。", fontSize = 13.sp, color = Palette.textDim) },
        confirmButton = {
            Text(
                "确认替换", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Palette.warn,
                modifier = Modifier.clickable { state.stepperConfirmReplaceCurrent() }.padding(8.dp)
            )
        },
        dismissButton = {
            Text(
                "返回预览", fontSize = 13.sp, color = Palette.textDim,
                modifier = Modifier.clickable { state.stepReplaceConfirmOpen = false }.padding(8.dp)
            )
        },
        containerColor = Palette.card
    )
}

@Composable
internal fun StepDiscardConfirm(state: StudioState) {
    val switchingApp = state.stepDiscardConfirmForApp
    val sameApp = switchingApp && state.stepPendingAppPkg == state.stepTargetPkg
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { state.stepperCancelDiscard() },
        title = {
            Text(
                when {
                    !switchingApp -> "清空已录步骤？"
                    sameApp -> "重新启动并清空步骤？"
                    else -> "切换目标 App？"
                },
                fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Palette.text
            )
        },
        text = {
            Text(
                when {
                    !switchingApp -> "这会删除当前 ${state.stepEntries.size} 个步骤，无法从此流程恢复。"
                    sameApp -> "重新启动 ${state.stepPendingAppLabel.ifBlank { state.stepPendingAppPkg }} 会丢弃当前 ${state.stepEntries.size} 步。"
                    else -> "切换到 ${state.stepPendingAppLabel.ifBlank { state.stepPendingAppPkg }} 会丢弃当前 ${state.stepEntries.size} 步。"
                },
                fontSize = 13.sp, color = Palette.textDim
            )
        },
        confirmButton = {
            SmallButton(
                when {
                    !switchingApp -> "清空"
                    sameApp -> "丢弃并重启"
                    else -> "丢弃并切换"
                },
                primary = true
            ) { state.stepperConfirmDiscard() }
        },
        dismissButton = {
            Text(
                "保留步骤", fontSize = 13.sp, color = Palette.textDim,
                modifier = Modifier.clickable { state.stepperCancelDiscard() }.padding(8.dp)
            )
        },
        containerColor = Palette.card
    )
}

@Composable
internal fun NewProjectConfirm(state: StudioState) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { state.showNewProjectConfirm = false },
        title = { Text("新建空项目？", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Palette.text) },
        text = {
            Text(
                "当前画布会被清空。误触了可以点画布顶部「撤销」找回。",
                fontSize = 13.sp, color = Palette.textDim
            )
        },
        confirmButton = {
            SmallButton("新建", primary = true) {
                state.showNewProjectConfirm = false
                state.newProject()
            }
        },
        dismissButton = {
            Text(
                "取消", fontSize = 13.sp, color = Palette.textDim,
                modifier = Modifier.clickable { state.showNewProjectConfirm = false }.padding(8.dp)
            )
        },
        containerColor = Palette.card
    )
}
