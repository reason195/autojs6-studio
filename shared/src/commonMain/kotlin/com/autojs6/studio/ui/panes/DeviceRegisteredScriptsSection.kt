@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.autojs6.studio.ui.panes

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.ui.Palette as P
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.cancelRunRegisteredScript
import com.autojs6.studio.ui.components.Chip
import com.autojs6.studio.ui.components.CollapsibleCard
import com.autojs6.studio.ui.confirmRunRegisteredScript
import com.autojs6.studio.ui.fields.InlineField
import com.autojs6.studio.ui.loadRegisteredScripts
import com.autojs6.studio.ui.requestRunRegisteredScript
import com.autojs6.studio.ui.updateProjectAgentMeta

/**
 * AutoJs6 6.8.1 `@agent` 已登记脚本发布与执行面板（独立文件，避免 DevicePane.kt 超行）。
 */
@Composable
internal fun DeviceRegisteredScriptsSection(state: StudioState) {
    val at = state.agentTools
    var expanded by remember { mutableStateOf(false) }
    var argsDraft by remember { mutableStateOf("{}") }
    val curMeta = state.repo.current.agentMeta

    CollapsibleCard(
        title = "@agent 已登记脚本（6.8.1）",
        subtitle = if (curMeta?.enabled == true) "当前工程已启用 @agent 头" else "发布/调用手机端受控脚本",
        expanded = expanded,
        onToggle = { expanded = !expanded }
    ) {
        Text("当前工程 @agent 发布设置（自动在脚本首部输出标准 JSDoc 清单）：", fontSize = 11.sp, color = P.textDim)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val enabled = curMeta?.enabled == true
            SmallButton(if (enabled) "✓ 已开启 @agent 头" else "开启 @agent 头", primary = enabled) {
                state.updateProjectAgentMeta(enabled = !enabled)
            }
            if (enabled) {
                listOf("readonly" to "只读", "normal" to "常规", "sensitive" to "敏感(必确认)").forEach { (r, label) ->
                    SmallButton(label, primary = (curMeta?.risk ?: "normal") == r) {
                        state.updateProjectAgentMeta(enabled = true, risk = r)
                    }
                }
            }
        }
        if (curMeta?.enabled == true) {
            InlineField(
                value = curMeta.description,
                onValueChange = { state.updateProjectAgentMeta(enabled = true, description = it) },
                placeholder = "@description 用一句话说明该脚本做什么",
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("手机工作区已登记脚本", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = P.text, modifier = Modifier.weight(1f))
            SmallButton(
                if (at.registeredScriptsLoading) "刷新中…" else "拉取目录",
                primary = true,
                enabled = (state.deviceInfo != null || state.deviceStatusLevel == "ok") && !at.registeredScriptsLoading
            ) { state.loadRegisteredScripts() }
        }

        if (at.registeredScripts.isNotEmpty()) {
            InlineField(
                value = argsDraft,
                onValueChange = { argsDraft = it },
                placeholder = "运行参数 JSON，如 {\"keyword\":\"AutoJs6\"}",
                mono = true,
                modifier = Modifier.fillMaxWidth()
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                at.registeredScripts.take(20).forEach { script ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(P.codeBg)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(script.id, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = P.text)
                            if (script.description.isNotBlank()) {
                                Text(script.description, fontSize = 10.5.sp, color = P.textDim)
                            }
                        }
                        val riskColor = when (script.risk) {
                            "sensitive" -> P.err
                            "readonly" -> P.ok
                            else -> P.info
                        }
                        Chip(script.risk, riskColor)
                        SmallButton("运行", primary = true, enabled = !at.registeredScriptsLoading) {
                            state.requestRunRegisteredScript(script, argsDraft)
                        }
                    }
                }
            }
        }

        if (at.registeredScriptsStatus.isNotBlank()) {
            Text(
                at.registeredScriptsStatus,
                fontSize = 10.5.sp,
                color = if (at.registeredScriptsStatus.startsWith("✓")) P.ok else P.textDim
            )
        }
        if (at.registeredRunOutput.isNotBlank()) {
            Text(
                at.registeredRunOutput,
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
                color = P.text,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 160.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(P.codeBg)
                    .verticalScroll(rememberScrollState())
                    .padding(8.dp)
            )
        }
    }

    val pending = at.pendingConfirmScript
    if (pending != null) {
        AlertDialog(
            onDismissRequest = { state.cancelRunRegisteredScript() },
            title = { Text("确认执行受控 @agent 脚本？") },
            text = {
                Text(
                    "脚本：${pending.id}\n风险等级：${pending.risk}（需要人工确认）\n" +
                        "说明：${pending.description.ifBlank { "无" }}\n参数：${at.pendingConfirmArgsJson}"
                )
            },
            confirmButton = {
                SmallButton("确认执行", primary = true) { state.confirmRunRegisteredScript() }
            },
            dismissButton = {
                SmallButton("取消") { state.cancelRunRegisteredScript() }
            }
        )
    }
}
