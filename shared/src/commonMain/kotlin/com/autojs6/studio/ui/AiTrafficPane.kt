package com.autojs6.studio.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.ai.LlmProviderId
import com.autojs6.studio.bridge.McpTransport
import com.autojs6.studio.ui.components.SectionTabs
import com.autojs6.studio.ui.fields.InlineField
import com.autojs6.studio.ui.fields.trackTextFocus
import com.autojs6.studio.ui.panes.SmallButton
import com.autojs6.studio.ui.panes.TinyToggle

/**
 * 「AI 分析」面板精简版：只保留「流量采集」（ProxyPin 抓包 → 自动解析接口 → 生成请求积木）。
 * 原「连接模型 / AI 分析 / 提炼结果」UI 及入口已移除（由拾取器 / 界面树识别 / 可点击 layouts 取代）；
 * 备注：`StudioStateAi` / `StudioStateProject` 里的后端提炼函数暂留未清理（无 UI 入口）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiTrafficPane(state: StudioState, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AiGatewayTab(state)
    }
}

// ===================== 流量采集（AutoJs6 状态 + ProxyPin 抓包） =====================
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiGatewayTab(state: StudioState) {
    Surface(
        color = Palette.panelAlt,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, Palette.border)
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("流量采集（AutoJs6 状态 + ProxyPin 抓包，自动脱敏）", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val visibleTransports = if (state.devMode) {
                    McpTransport.entries
                } else {
                    listOf(McpTransport.HTTP_JSONRPC)
                }
                visibleTransports.forEach { tr ->
                    FilterChip(
                        selected = state.mcpTransport == tr,
                        onClick = { state.updateMcpTransport(tr) },
                        label = { Text(tr.label, fontSize = 11.sp) }
                    )
                }
                FilterChip(
                    selected = state.devMode,
                    onClick = { state.toggleDevMode(!state.devMode) },
                    label = { Text("开发者合成调测", fontSize = 11.sp) }
                )
            }

            // 连接配置已在「真机」页完成，这里只做采集与解析
            Text(
                "抓不到目标 App 的包？在 ProxyPin 里开启 VPN/透明代理（或给目标 App 单独配代理）——系统代理对部分 App 无效。",
                fontSize = 9.sp, color = Palette.textDim
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(
                    onClick = { state.fetchAutoJsDeviceState() },
                    enabled = !state.aiBusy
                ) {
                    Text("采集 AutoJs6 状态", fontSize = 12.sp)
                }
                Button(
                    onClick = { state.fetchProxyPinTraffic() },
                    enabled = !state.aiBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.accent, contentColor = Palette.onAccent)
                ) {
                    Text("拉取并脱敏流量", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = { state.autoAnalyzeProxyPin() },
                    enabled = !state.aiBusy
                ) {
                    Text("自动解析接口", fontSize = 12.sp)
                }
            }

            state.lastAutoJsStateReport?.let { devRep ->
                val synTag = if (state.lastAutoJsIsSynthetic) "【合成数据】" else ""
                Text(
                    "${synTag}AutoJs6 状态已就绪（脱敏键 ${devRep.stats.redactedKeyCount} / 掩码 ${devRep.stats.maskedPatternCount}）",
                    fontSize = 11.sp,
                    color = if (state.lastAutoJsIsSynthetic) Palette.warn else Palette.ok
                )
            }
            state.lastTrafficReport?.let { rep ->
                val synTag = if (state.lastTrafficIsSynthetic) "【合成数据】" else ""
                Text(
                    "${synTag}ProxyPin 流量已就绪（脱敏键 ${rep.stats.redactedKeyCount} / 掩码 ${rep.stats.maskedPatternCount}）",
                    fontSize = 11.sp,
                    color = if (state.lastTrafficIsSynthetic) Palette.warn else Palette.ok
                )
            }
            if (state.trafficStatus.isNotBlank()) {
                Text(state.trafficStatus, fontSize = 10.5.sp, color = Palette.info)
            }
            if (state.trafficDomains.isNotEmpty()) {
                Text("抓到的域名（点一个自动填入过滤）：", fontSize = 9.5.sp, color = Palette.textDim)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    state.trafficDomains.forEach { d ->
                        SmallButton(d) { state.updateProxyPinDomainFilter(d) }
                    }
                }
            }
            if (state.trafficEndpoints.isNotEmpty()) {
                Text("抓到的主要接口：", fontSize = 9.5.sp, color = Palette.textDim)
                state.trafficEndpoints.take(10).forEach { e ->
                    Text("· $e", fontSize = 10.sp, color = Palette.text, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                }
                if (state.trafficParamValues.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text("抓到的请求参数（已自动填入，可直接改值）：", fontSize = 9.5.sp, color = Palette.textDim)
                    state.trafficParamValues.forEach { (k, v) ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(k, fontSize = 9.5.sp, color = Palette.textDim, modifier = Modifier.weight(0.4f))
                            InlineField(
                                v,
                                { state.setTrafficParam(k, it) },
                                placeholder = k,
                                mono = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                SmallButton("用第一条接口生成请求积木", primary = true) { state.autoGenerateRequestFromTraffic() }
            }
        }
    }
}
