package com.autojs6.studio.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** 高危 MCP 工具的全局确认：快捷按钮 / 工具卡片 / 手填表单共用同一道闸。 */
@Composable
internal fun RiskyToolConfirm(state: StudioState, tool: String) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { state.cancelPendingRiskyTool() },
        containerColor = Palette.card,
        title = { Text("确认执行高危工具？", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Palette.text) },
        text = {
            Text(
                when (tool) {
                    "script_stop_all" -> "这会立即停止手机上所有正在运行的 AutoJs6 脚本，正在跑的自动化任务会中断。确定继续吗？"
                    else -> "「$tool」可能会修改手机上的文件、结束进程或执行命令，确定要运行吗？"
                },
                fontSize = 12.5.sp,
                color = Palette.text,
                lineHeight = 19.sp
            )
        },
        confirmButton = {
            com.autojs6.studio.ui.panes.SmallButton("仍然执行", com.autojs6.studio.ui.panes.ButtonVariant.Danger) {
                state.confirmPendingRiskyTool()
            }
        },
        dismissButton = {
            com.autojs6.studio.ui.panes.SmallButton("取消") { state.cancelPendingRiskyTool() }
        }
    )
}

/** 高危工具模块 / 流程的确认框：一次列出所有高风险工具，避免逐个弹窗。 */
@Composable
internal fun RiskyToolModuleConfirm(state: StudioState, pending: PendingRiskyToolModule) {
    val risky = pending.modules.filter { isRiskyDeviceTool(it.tool) }
    val summary = risky.joinToString("、") { "${it.name}（${it.tool}）" }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { state.cancelPendingRiskyToolModule() },
        containerColor = Palette.card,
        title = { Text("确认执行高危工具模块？", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Palette.text) },
        text = {
            Text(
                if (pending.single) {
                    "工具模块「$summary」会调用高危 MCP 工具，可能修改手机文件、结束进程或执行命令。确定继续吗？"
                } else {
                    "这个流程包含 ${risky.size} 个高危工具模块：$summary。\n继续后会按顺序依次执行全部 ${pending.modules.size} 个模块，确定继续吗？"
                },
                fontSize = 12.5.sp,
                color = Palette.text,
                lineHeight = 19.sp
            )
        },
        confirmButton = {
            com.autojs6.studio.ui.panes.SmallButton("仍然执行", com.autojs6.studio.ui.panes.ButtonVariant.Danger) {
                state.confirmPendingRiskyToolModule()
            }
        },
        dismissButton = {
            com.autojs6.studio.ui.panes.SmallButton("取消") { state.cancelPendingRiskyToolModule() }
        }
    )
}

/** 导出含令牌的 MCP 配置前二次确认，避免一键把明文 Bearer 令牌写进剪贴板。 */
@Composable
internal fun ExportTokenConfirm(state: StudioState, pending: PendingExportConfig) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { state.cancelPendingExportConfig() },
        containerColor = Palette.card,
        title = { Text("复制含令牌的配置？", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Palette.text) },
        text = {
            Text(
                "将为 ${pending.deviceCount} 台${pending.sourceLabel}生成 MCP 配置，其中 ${pending.tokenCount} 台包含明文令牌。\n" +
                    "复制后请勿粘贴到聊天、仓库或公开文档；不需要令牌时可在设备页单独复制地址。",
                fontSize = 12.5.sp,
                color = Palette.text,
                lineHeight = 19.sp
            )
        },
        confirmButton = {
            com.autojs6.studio.ui.panes.SmallButton("仍要复制", com.autojs6.studio.ui.panes.ButtonVariant.Danger) {
                state.confirmPendingExportConfig()
            }
        },
        dismissButton = {
            com.autojs6.studio.ui.panes.SmallButton("取消") { state.cancelPendingExportConfig() }
        }
    )
}
