@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.autojs6.studio.ui.panes

import com.autojs6.studio.ui.*

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.diagnose.DiagSummary
import com.autojs6.studio.diagnose.Diagnose
import com.autojs6.studio.diagnose.Issue
import com.autojs6.studio.diagnose.Level
import com.autojs6.studio.store.ProjectRepo
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.ui.Palette as P
import com.autojs6.studio.ui.StudioState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.PaddingValues
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import com.autojs6.studio.ui.components.Badge
import com.autojs6.studio.ui.components.BadgeKind
import com.autojs6.studio.ui.components.Chip
import com.autojs6.studio.ui.components.CollapsibleCard
import com.autojs6.studio.ui.components.Divider
import com.autojs6.studio.ui.components.EmptyHint
import com.autojs6.studio.ui.components.EmptyStateCard
import com.autojs6.studio.ui.components.KV
import com.autojs6.studio.ui.components.SectionTabs
import com.autojs6.studio.ui.components.StudioCard
import com.autojs6.studio.ui.components.badgeKindOf
import com.autojs6.studio.ui.fields.EditableDropdownField
import com.autojs6.studio.ui.fields.InlineField
import com.autojs6.studio.ui.fields.SearchField

// 真机 MCP 工具分组选择器与工具模块管理（从 DevicePane.kt 拆出）。

internal fun toolGroupOf(tool: String): String? {
    val idx = tool.indexOf('_')
    return if (idx > 0) tool.substring(0, idx) else null
}

/** 分组标题的人话：script → 脚本、app → 应用、ui → UI、files → 文件、device → 设备、screen → 截屏。 */
internal fun toolGroupLabel(group: String): String = when (group) {
    "script" -> "脚本"
    "app" -> "应用"
    "ui" -> "UI / 无障碍"
    "files" -> "文件"
    "device" -> "设备"
    "screen" -> "截屏"
    "shell" -> "Shell"
    "console" -> "控制台"
    "clipboard" -> "剪贴板"
    "http" -> "网络"
    "image" -> "图像"
    // ProxyPin 工具按动词前缀分组
    "get" -> "查询/读取"
    "list" -> "列表"
    "create" -> "新建"
    "update" -> "修改"
    "remove" -> "删除"
    "add" -> "添加"
    "search" -> "搜索"
    "toggle" -> "开关"
    "enable" -> "启用"
    "set" -> "设置"
    "export" -> "导出"
    "replay" -> "重放"
    "send" -> "发送"
    "clear" -> "清空"
    "generate" -> "生成"
    else -> group
}
/**
 * 「插入积木」选择弹窗：像三点菜单展开的积木页面，按分类列出全部积木，可搜索。
 * 点一个积木即 `stepperInsertBlock` 插入到「已录步骤」并自动关闭。
 */
@Composable
internal fun StepBlockPickerDialog(state: StudioState) {
    var q by remember { mutableStateOf("") }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { state.closeStepBlockPicker() },
        title = { Text("插入积木（从积木库选）", fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SearchField(q, { q = it }, "搜索积木名…", Modifier.fillMaxWidth())
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    stepCatalogBlocksForPicker(q).forEach { (cat, defs) ->
                        item(key = "h_${cat.id}") {
                            Text(
                                cat.name, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = P.accent,
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp)
                            )
                        }
                        items(defs, key = { it.type }) { d ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(5.dp))
                                    .clickable { state.stepperInsertBlock(d.type) }
                                    .padding(horizontal = 8.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    Catalog.cleanName(d), fontSize = 11.5.sp, color = P.text,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Text(
                "关闭", fontSize = 12.sp, color = P.textDim,
                modifier = Modifier.clickable { state.closeStepBlockPicker() }.padding(8.dp)
            )
        }
    )
}

/** 工具「分类卡片」列表：按分类分组，点一行选中该工具（表单在下方）。 */
@Composable
internal fun ToolPickerCards(state: StudioState) {
    // 两个来源分标签：AutoJs6 工具 / ProxyPin 工具
    var tab by remember { mutableStateOf(if (state.deviceToolServer == "proxypin") "proxypin" else "autojs") }
    fun switchTo(key: String) {
        tab = key
        val first = if (key == "proxypin") state.proxyPinToolNames.firstOrNull() else state.deviceToolNames.firstOrNull()
        if (first != null) state.selectDeviceTool(first, preferredServer = key)
    }
    // 与「引导生成」页顶部子标签同族：统一分段样式（选中卡浮起）。
    com.autojs6.studio.ui.components.SectionTabs(
        tabs = listOf(
            "autojs" to "AutoJs6 工具（${state.deviceToolNames.size}）",
            "proxypin" to "ProxyPin 工具（${state.proxyPinToolNames.size}）"
        ),
        selected = tab,
        onSelect = ::switchTo
    )
    Spacer(Modifier.height(6.dp))
    var q by remember { mutableStateOf("") }
    SearchField(q, { q = it }, "搜索工具（中文名或英文名）", Modifier.fillMaxWidth())
    val query = q.trim().lowercase()
    fun match(tool: String) = query.isEmpty() ||
        com.autojs6.studio.bridge.McpToolLabels.name(tool).lowercase().contains(query) ||
        tool.lowercase().contains(query)
    val names = (if (tab == "proxypin") state.proxyPinToolNames else state.deviceToolNames).filter(::match)
    if (names.isEmpty()) {
        Text(
            if (tab == "proxypin") {
                if (state.proxyPinToolsError.isNotBlank()) "ProxyPin 工具没取到：${state.proxyPinToolsError}"
                else "该来源暂无工具：确认 ProxyPin 已在「连接」页配置且可达，再点「刷新工具」。"
            } else "没有匹配的工具",
            fontSize = 10.5.sp, color = if (tab == "proxypin" && state.proxyPinToolsError.isNotBlank()) P.warn else P.textDim
        )
        return
    }
    val schemas = if (tab == "proxypin") state.proxyPinToolSchemas else state.deviceToolSchemas
    Column(
        Modifier.fillMaxWidth().heightIn(max = 300.dp)
            .clip(RoundedCornerShape(6.dp)).background(P.codeBg).padding(6.dp)
            .verticalScroll(rememberScrollState())
    ) {
        names.groupBy { toolGroupOf(it) ?: "其他" }.forEach { (g, tools) ->
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 3.dp, start = 4.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    toolGroupLabel(g),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = P.textDim,
                    modifier = Modifier.weight(1f)
                )
                Text("${tools.size}", fontSize = 10.5.sp, color = P.textDim.copy(alpha = 0.7f))
            }
            tools.forEach { tool ->
                val requiredCount = (schemas[tool]?.get("required") as? kotlinx.serialization.json.JsonArray)?.size ?: 0
                ToolCardRow(
                    state = state,
                    tool = tool,
                    selected = state.deviceToolNameDraft == tool && state.deviceToolServer == tab,
                    canOneTapRun = requiredCount == 0,
                    onClick = { state.selectDeviceTool(tool, preferredServer = tab) },
                    onQuickRun = {
                        // 高危工具的确认统一由 runDeviceToolJson 拦截（全局对话框），
                        // 这里不重复弹窗，也不再有任何“直发”旁路。
                        state.selectDeviceTool(tool, preferredServer = tab)
                        state.runDeviceToolFromForm(tool)
                    }
                )
            }
        }
    }
}

@Composable
internal fun ToolCardRow(
    state: StudioState,
    tool: String,
    selected: Boolean,
    canOneTapRun: Boolean,
    onClick: () -> Unit,
    onQuickRun: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
            .background(if (selected) P.panelAlt else Color.Transparent)
            .clickable { onClick() }
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                com.autojs6.studio.bridge.McpToolLabels.name(tool), fontSize = 11.sp,
                color = if (selected) P.accent else P.text,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(tool, fontSize = 10.5.sp, color = P.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (canOneTapRun) {
            Text(
                "▶ 运行",
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                color = if (state.deviceToolRunning) P.textDim else P.accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(P.panelAlt)
                    .clickable(enabled = !state.deviceToolRunning) { onQuickRun() }
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            )
        }
    }
}

@Composable
internal fun ToolModulesSection(state: StudioState) {
    Spacer(Modifier.height(8.dp))
    androidx.compose.foundation.layout.FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            "我的工具模块（可复用 / 流程）",
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = P.textDim,
            modifier = Modifier.align(Alignment.CenterVertically)
        )
        SmallButton("＋ 保存当前工具") { state.openToolModuleSave() }
    }
    if (state.toolModules.isEmpty()) {
        Text("把常用「工具 + 参数」保存成模块：列表里一键运行；多个模块可「依次运行」当流程串起来。", fontSize = 10.5.sp, color = P.textDim)
    } else {
        state.toolModules.forEach { m ->
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(6.dp)).background(P.panelAlt).padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(m.name, fontSize = 11.sp, color = P.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${com.autojs6.studio.bridge.McpToolLabels.name(m.tool)} · ${m.argsJson.take(60)}",
                        fontSize = 10.5.sp, color = P.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                SmallButton("运行") { state.runToolModule(m) }
                SmallButton("删除") { state.deleteToolModule(m.id) }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            SmallButton(if (state.toolFlowRunning) "运行中…" else "▶ 依次运行全部（流程）", primary = true) { state.runAllToolModules() }
        }
        if (state.toolFlowResult.isNotBlank()) {
            Text(
                state.toolFlowResult, fontSize = 10.5.sp, color = P.textDim, fontFamily = FontFamily.Monospace,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(5.dp)).background(P.codeBg).padding(6.dp)
            )
        }
    }
    if (state.toolModuleSaveOpen) ToolModuleSaveDialog(state)
}

@Composable
internal fun ToolModuleSaveDialog(state: StudioState) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { state.closeToolModuleSave() },
        title = { Text("保存为工具模块", fontSize = 15.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("给这个「${com.autojs6.studio.bridge.McpToolLabels.name(state.deviceToolNameDraft)}」模块起个名字：", fontSize = 11.sp, color = P.textDim)
                InlineField(state.toolModuleNameDraft, { state.toolModuleNameDraft = it }, placeholder = "模块名", modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { SmallButton("保存", primary = true) { state.confirmSaveToolModule() } },
        dismissButton = {
            Text("取消", fontSize = 12.sp, color = P.textDim, modifier = Modifier.clickable { state.closeToolModuleSave() }.padding(8.dp))
        }
    )
}

// ---- 纯函数辅助（供真机连接摘要与手机脚本弹窗使用，同时覆盖单元测试） ----

internal data class DeviceConnectSummary(
    val headline: String,
    val subline: String,
    val installedPlugins: Int,
    val totalPlugins: Int
)

