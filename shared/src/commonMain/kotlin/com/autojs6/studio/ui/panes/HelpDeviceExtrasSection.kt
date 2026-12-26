@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.autojs6.studio.ui.panes

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.ui.Palette as P
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.components.StudioCard
import com.autojs6.studio.ui.fetchMcpPrompt
import com.autojs6.studio.ui.loadDeviceSamples
import com.autojs6.studio.ui.loadMcpPrompts
import com.autojs6.studio.ui.openOfficialSampleDetail
import com.autojs6.studio.ui.openTemplates

/**
 * AutoJs6 MCP v1.4.0 扩展资源与提示词卡片（`autojs6://samples/` + `prompts/list`）。
 */
@Composable
internal fun HelpDeviceExtrasSection(state: StudioState) {
    val at = state.agentTools

    StudioCard {
        HelpSection("AutoJs6 官方示例脚本（autojs6://samples/）")
        HelpItem("直连真机读取官方内置示例并通过 Rhino AST 一键转为可视化积木：")
        Spacer(Modifier.height(4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SmallButton("打开官方示例面板", primary = true) {
                state.openTemplates()
            }
            SmallButton(
                if (at.deviceSamplesLoading) "读取中…" else "刷新真机示例",
                enabled = (state.deviceInfo != null || state.deviceStatusLevel == "ok") && !at.deviceSamplesLoading
            ) { state.loadDeviceSamples() }
        }
        if (at.deviceSamplesFromCache && at.deviceSamples.isNotEmpty()) {
            Text(
                "已离线缓存 ${at.deviceSamples.size} 个示例（${at.sampleSources.size} 份源码），未连接手机也可预览和导入已缓存源码。",
                fontSize = 10.5.sp,
                color = P.textDim
            )
        }
        if (at.deviceSamples.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                at.deviceSamples.take(12).forEach { sample ->
                    val label = sample.name.ifBlank { sample.uri.removePrefix("autojs6://samples/") }
                    SmallButton(label, enabled = !at.deviceSamplesLoading) {
                        state.openTemplates()
                        state.openOfficialSampleDetail(sample)
                    }
                }
            }
        }
        if (at.deviceSamplesStatus.isNotBlank()) {
            Text(
                at.deviceSamplesStatus,
                fontSize = 10.5.sp,
                color = if (at.deviceSamplesStatus.startsWith("✓")) P.ok else P.textDim
            )
        }
    }

    StudioCard {
        HelpSection("MCP 内置提示词模板（prompts/list）")
        HelpItem("读取 AutoJs6 MCP 服务器内置的脚本编写、选择器排障与自动化提示词模板：")
        Spacer(Modifier.height(4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SmallButton(
                if (at.mcpPromptsLoading) "加载中…" else "拉取提示词列表",
                primary = true,
                enabled = (state.deviceInfo != null || state.deviceStatusLevel == "ok") && !at.mcpPromptsLoading
            ) { state.loadMcpPrompts() }
            if (at.mcpPromptPreview.isNotBlank()) {
                SmallButton("复制提示词") {
                    state.platformRef.copyToClipboard(at.mcpPromptPreview)
                    state.toast("已复制 MCP 提示词")
                }
            }
        }
        if (at.mcpPrompts.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                at.mcpPrompts.take(16).forEach { p ->
                    SmallButton(p.name, enabled = !at.mcpPromptsLoading) {
                        state.fetchMcpPrompt(p.name)
                    }
                }
            }
        }
        if (at.mcpPromptStatus.isNotBlank()) {
            Text(
                at.mcpPromptStatus,
                fontSize = 10.5.sp,
                color = if (at.mcpPromptStatus.startsWith("✓")) P.ok else P.textDim
            )
        }
        if (at.mcpPromptPreview.isNotBlank()) {
            androidx.compose.foundation.text.selection.SelectionContainer {
                Text(
                    at.mcpPromptPreview,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = P.text,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(P.codeBg)
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp)
                )
            }
        }
    }
}
