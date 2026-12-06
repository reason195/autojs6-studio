package com.autojs6.studio.ui.panes

import com.autojs6.studio.ui.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.model.TreeOps
import com.autojs6.studio.runtime.LogEntry
import com.autojs6.studio.ui.BeginnerCopy
import com.autojs6.studio.ui.Palette as P
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.components.Badge
import com.autojs6.studio.ui.components.CollapsibleCard
import com.autojs6.studio.ui.components.Divider
import com.autojs6.studio.ui.components.EmptyHint
import com.autojs6.studio.ui.components.EmptyStateCard
import com.autojs6.studio.ui.components.SectionTabs
import com.autojs6.studio.ui.components.StudioCard
import com.autojs6.studio.ui.components.badgeKindOf

@Composable
fun CodePane(state: StudioState, modifier: Modifier = Modifier) {
    val lines = state.codeMarkers
    val selected = state.repo.selectedId
    val project = state.repo.current

    val highlighted = remember(selected, lines, project) {
        if (selected == null) emptySet<Int>()
        else {
            val root = TreeOps.find(project.root.children["body"].orEmpty(), selected)
                ?: project.modules.firstNotNullOfOrNull { TreeOps.find(it.children["body"].orEmpty(), selected) }
            val ids = root?.let { TreeOps.subtreeIds(it) } ?: setOf(selected)
            val set = mutableSetOf<Int>()
            var inside = false
            lines.forEachIndexed { i, line ->
                if (line.isEmptyMarker) {
                    inside = line.blockId in ids
                } else if (inside) {
                    set += i
                }
            }
            set
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(selected) {
        val first = highlighted.minOrNull()
        if (first != null) listState.animateScrollToItem(first)
    }

    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                state.cleanCodeInfo.ifEmpty { "生成的 AutoJs6 脚本" },
                fontSize = 11.5.sp,
                color = P.textDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            SmallButton("复制代码") { state.copyCode() }
        }
        Divider()
        val hScroll = rememberScrollState()
        val widest = remember(lines) {
            var widestCols = 0
            for (l in lines) {
                var cols = 0
                for (ch in l.text) cols += if (ch.code >= 0x2E80) 2 else 1
                if (cols > widestCols) widestCols = cols
            }
            widestCols
        }
        val lineNumbers = remember(lines) {
            var n = 0
            IntArray(lines.size) { idx -> if (lines[idx].isEmptyMarker) 0 else ++n }
        }
        LazyColumn(
            Modifier.weight(1f).background(P.codeBg).horizontalScroll(hScroll),
            state = listState,
            contentPadding = PaddingValues(vertical = 8.dp)
        ) {
            items(count = lines.size) { i ->
                val line = lines[i]
                if (line.isEmptyMarker) {
                    Box(Modifier.height(0.dp))
                } else {
                    val isHl = i in highlighted
                    Row(
                        Modifier
                            .widthIn(min = 420.dp)
                            .width((widest * 7.8f + 68).dp.coerceAtLeast(420.dp))
                            .background(if (isHl) P.codeHl else Color.Transparent)
                            .padding(horizontal = 10.dp, vertical = 1.5.dp)
                    ) {
                        Text(
                            lineNumbers[i].toString().padStart(3, ' '),
                            fontSize = 10.5.sp,
                            color = P.textDim.copy(alpha = 0.45f),
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.width(32.dp)
                        )
                        Text(
                            line.text.ifEmpty { " " },
                            fontSize = 11.5.sp,
                            color = P.text,
                            fontFamily = FontFamily.Monospace,
                            softWrap = false,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun RunPane(state: StudioState, modifier: Modifier = Modifier, beginner: Boolean = false) {
    val deviceReady = state.deviceStatusLevel == "ok" || state.deviceInfo != null

    Column(modifier) {
        // 顶部清爽状态与运行目标切换
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Badge(
                    if (beginner) BeginnerCopy.runStatus(state.runStatus) else state.runStatus,
                    badgeKindOf(state.runStatusLevel)
                )
                Spacer(Modifier.weight(1f))
                if (state.sendToDevice && !deviceReady) {
                    Text(
                        "去连接真机 →",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = P.warn,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { state.openDeviceConnection() }
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    )
                }
            }

            SectionTabs(
                tabs = listOf(
                    "sim" to "内置模拟手机",
                    "device" to if (deviceReady) "发送到真机" else "发送到真机（未连）"
                ),
                selected = if (state.sendToDevice) "device" else "sim",
                onSelect = { state.sendToDevice = (it == "device") }
            )
        }

        if (!state.sendToDevice) {
            SimPhone(state)
        } else if (!deviceReady) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                StudioCard(
                    accentBorder = P.warn.copy(alpha = 0.45f),
                    contentPadding = PaddingValues(12.dp)
                ) {
                    Text(
                        "真机尚未连接",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = P.text
                    )
                    Text(
                        "需先在「真机 → 连接」配置 AutoJs6 MCP 地址并连上手机，才能将脚本直接发送到真机执行。",
                        fontSize = 11.5.sp,
                        color = P.textDim,
                        lineHeight = 17.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallButton("去连接真机", primary = true) { state.openDeviceConnection() }
                        SmallButton("切回模拟手机") { state.sendToDevice = false }
                    }
                }
            }
        }

        Divider()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                if (state.sendToDevice) "真机日志" else "运行日志",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = P.textDim
            )
            Spacer(Modifier.weight(1f))
            val activeLogs = if (state.sendToDevice) state.deviceLog else state.runLogs
            val hasProblem = activeLogs.any {
                it.level == "error" || it.level == "warn" ||
                    it.msg.contains("失败") || it.msg.contains("未找到") || it.msg.contains("超时")
            }
            if (hasProblem) {
                Text(
                    "🤖 AI 修复",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = P.accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { state.openAiFixCurrentProject() }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
                if (state.bridgeUrl.isNotBlank() && !state.aiAgentRunning) {
                    Text(
                        "🔁 自动试跑修错",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = P.ok,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { state.requestAiAutoVerifyRepair() }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
            Text(
                "清空",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                color = P.textDim,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { state.clearActiveRunLogs() }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
        LogList(
            logs = if (state.sendToDevice) state.deviceLog else state.runLogs,
            modifier = Modifier.weight(1f),
            beginner = beginner,
            emptyHintText = if (state.sendToDevice) {
                "暂无真机日志，发送运行后将在此实时显示手机端输出。"
            } else {
                "暂无运行日志，点顶栏「▶ 运行」即可在模拟手机中试跑并查看输出。"
            }
        )
    }
}

@Composable
private fun SimPhone(state: StudioState) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
        Surface(
            modifier = Modifier.widthIn(max = 310.dp).fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = P.panelAlt,
            border = BorderStroke(1.dp, P.border),
            shadowElevation = 1.dp
        ) {
            Column(Modifier.padding(8.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        state.simView?.packageName ?: "模拟手机",
                        fontSize = 10.sp,
                        color = P.textDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text("09:41", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = P.textDim)
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .height(236.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(P.card)
                        .border(1.dp, P.borderSoft, RoundedCornerShape(12.dp))
                        .padding(10.dp)
                ) {
                    if (state.simNodes.isEmpty()) {
                        Box(Modifier.weight(1f).fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    "内置模拟手机就绪",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = P.text
                                )
                                Text(
                                    "点顶栏「▶ 运行」即可在沙盒中模拟点击与流程，不会操作真机。",
                                    fontSize = 11.sp,
                                    color = P.textDim,
                                    lineHeight = 16.sp
                                )
                            }
                        }
                    } else {
                        state.simNodes.forEach { node ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp)
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(if (node.clickable) P.accent.copy(alpha = 0.08f) else Color.Transparent)
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    node.text.ifEmpty { "✕" },
                                    fontSize = 12.sp,
                                    fontWeight = if (node.clickable) FontWeight.Medium else FontWeight.Normal,
                                    color = if (node.clickable) P.accent else P.textDim
                                )
                                if (node.desc.isNotEmpty()) {
                                    Spacer(Modifier.width(6.dp))
                                    Text(node.desc, fontSize = 10.sp, color = P.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    state.simBubble?.let {
                        Text(
                            it,
                            fontSize = 10.5.sp,
                            color = P.text,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(P.warn.copy(alpha = 0.14f))
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun LogList(
    logs: List<LogEntry>,
    modifier: Modifier = Modifier,
    beginner: Boolean = false,
    emptyHintText: String = "暂无日志"
) {
    val listState = rememberLazyListState()
    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) listState.animateScrollToItem(logs.size - 1)
    }
    LazyColumn(
        modifier.fillMaxWidth().background(P.codeBg).padding(horizontal = 10.dp),
        state = listState,
        contentPadding = PaddingValues(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        if (logs.isEmpty()) {
            item { EmptyHint(emptyHintText) }
        }
        items(count = logs.size) { i ->
            val l = logs[i]
            val color = when (l.level) {
                "error" -> P.err
                "warn" -> P.warn
                "ok" -> P.ok
                "debug" -> P.textDim
                else -> P.text
            }
            Row(Modifier.padding(vertical = 1.5.dp)) {
                if (l.t > 0) {
                    Text(
                        "[${l.t}]",
                        fontSize = 10.sp,
                        lineHeight = 16.sp,
                        color = P.textDim.copy(alpha = 0.6f),
                        fontFamily = FontFamily.Monospace
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    if (beginner) BeginnerCopy.logLine(l.msg) else l.msg,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    color = color,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

@Composable
fun TinyToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Row(
        Modifier
            .heightIn(min = 32.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (pressed) P.panelAlt else Color.Transparent)
            .clickable(interactionSource = interaction, indication = null) { onChange(!checked) }
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Box(
            Modifier
                .size(18.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(if (checked) P.accent else P.card)
                .border(1.5.dp, if (checked) P.accent else P.border, RoundedCornerShape(5.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (checked) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    tint = P.onAccent,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
        Text(label, fontSize = 12.sp, color = P.text)
    }
}
