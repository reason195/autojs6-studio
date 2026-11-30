package com.autojs6.studio.ui.panes

import com.autojs6.studio.ui.*

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.model.TreeOps
import com.autojs6.studio.ui.Palette as P
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.components.Badge
import com.autojs6.studio.ui.components.BadgeKind
import com.autojs6.studio.ui.components.Chip
import com.autojs6.studio.ui.components.EmptyHint
import com.autojs6.studio.ui.components.SectionTitle

@Composable
fun CodePane(state: StudioState, modifier: Modifier = Modifier) {
    val lines = state.codeMarkers
    val selected = state.repo.selectedId
    val project = state.repo.current

    // Which lines belong to the selected block (its own code plus every descendant's).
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
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(state.cleanCodeInfo.ifEmpty { "生成的 AutoJs6 脚本" }, fontSize = 11.sp, color = P.textDim)
            Spacer(Modifier.weight(1f))
            Text(
                "复制",
                fontSize = 11.sp,
                color = P.accent,
                modifier = Modifier.clip(RoundedCornerShape(4.dp))
                    .background(P.accent.copy(alpha = 0.12f))
                    .clickable { state.copyCode() }
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }
        // Code scrolls horizontally so lines keep their shape: wrapping would make the line
        // numbers line up with the wrong text.
        val hScroll = rememberScrollState()
        val widest = remember(lines) {
            // Row width is estimated from the text, so the estimate decides whether long lines
            // are cut off (`device.heigh…`). Count CJK/full-width chars as two columns, and
            // leave room for the desktop fontScale (1.08) plus the line-number gutter.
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
            state = listState
        ) {
            items(count = lines.size) { i ->
                val line = lines[i]
                if (line.isEmptyMarker) {
                    Box(Modifier.height(0.dp))
                } else {
                    val isHl = i in highlighted
                    Row(
                        Modifier.widthIn(min = 420.dp)
                            .width((widest * 7.8f + 64).dp.coerceAtLeast(420.dp))
                            .background(if (isHl) P.codeHl else androidx.compose.ui.graphics.Color.Transparent)
                            .padding(horizontal = 8.dp, vertical = 1.dp)
                    ) {
                        Text(
                            lineNumbers[i].toString().padStart(3, ' '),
                            fontSize = 10.sp,
                            color = P.textDim.copy(alpha = 0.45f),
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.width(30.dp)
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
    Column(modifier) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(8.dp)).background(P.panelAlt).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("快速生成", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = P.text)
            Text("连接真机、打开要自动化的 App，点两步自动生成并试跑。", fontSize = 9.5.sp, color = P.textDim)
            // 未连接时先给连接入口，避免用户点「①识别」空等 5 秒才失败。
            val deviceReady = state.deviceStatusLevel == "ok" || state.deviceInfo != null
            if (!deviceReady) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("还没连真机，这两步需要它。", fontSize = 9.5.sp, color = P.warn, modifier = Modifier.weight(1f))
                    SmallButton("去连接") { state.openDeviceConnection() }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallButton("① 识别当前 App") { state.autoDetectForeground() }
                SmallButton("② 生成并试跑", primary = true) { state.autoGenerateFlow(runAfter = true) }
            }
            if (state.autoStatus.isNotBlank()) Text(state.autoStatus, fontSize = 9.5.sp, color = P.info)
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Badge(
                if (beginner) com.autojs6.studio.ui.BeginnerCopy.runStatus(state.runStatus) else state.runStatus,
                com.autojs6.studio.ui.components.badgeKindOf(state.runStatusLevel)
            )
            Spacer(Modifier.weight(1f))
            val deviceReadyForRun = state.deviceStatusLevel == "ok" || state.deviceInfo != null
            // 勾了「发送到真机」但没连接时，在开关旁给警示——避免点了运行才失败。
            if (state.sendToDevice && !deviceReadyForRun) {
                Text(
                    "⚠ 未连接",
                    fontSize = 10.sp, color = P.warn,
                    modifier = Modifier.clickable { state.openDeviceConnection() }.padding(4.dp)
                )
            }
            TinyToggle("发送到真机", state.sendToDevice) { state.sendToDevice = it }
        }

        SimPhone(state)

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("运行日志", fontSize = 11.sp, color = P.textDim)
            Spacer(Modifier.weight(1f))
            Text(
                "清空",
                fontSize = 11.sp,
                color = P.textDim,
                modifier = Modifier
                    .height(32.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { state.clearActiveRunLogs() }
                    .padding(horizontal = 10.dp)
            )
        }
        LogList(if (state.sendToDevice) state.deviceLog else state.runLogs, Modifier.weight(1f), beginner = beginner)
    }
}

@Composable
private fun SimPhone(state: StudioState) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 300.dp).fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(P.panelAlt)
                .border(1.dp, P.border, RoundedCornerShape(16.dp))
                .padding(6.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    state.simView?.packageName ?: "com.jingdong.app.mall",
                    fontSize = 9.sp, color = P.textDim, maxLines = 1
                )
                Spacer(Modifier.weight(1f))
                Text("09:41", fontSize = 9.sp, color = P.textDim)
            }
            Column(
                Modifier.fillMaxWidth().height(300.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(P.panel)
                    .border(1.dp, P.borderSoft, RoundedCornerShape(10.dp))
                    .padding(6.dp)
            ) {
                if (state.simNodes.isEmpty()) {
                    Text("（未运行）", fontSize = 11.sp, color = P.textDim, modifier = Modifier.padding(12.dp))
                }
                state.simNodes.forEach { node ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 2.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (node.clickable) P.accent.copy(alpha = 0.10f) else androidx.compose.ui.graphics.Color.Transparent)
                            .padding(horizontal = 6.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            node.text.ifEmpty { "✕" },
                            fontSize = 11.5.sp,
                            color = if (node.clickable) P.text else P.textDim
                        )
                        if (node.desc.isNotEmpty()) {
                            Spacer(Modifier.width(5.dp))
                            Text(node.desc, fontSize = 9.sp, color = P.textDim, maxLines = 1)
                        }
                    }
                }
                state.simBubble?.let {
                    Text(
                        it,
                        fontSize = 9.5.sp,
                        color = P.text,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(P.warn.copy(alpha = 0.18f))
                            .padding(5.dp)
                    )
                }
            }
            Text(
                "模拟设备 · 由积木脚本驱动",
                fontSize = 8.5.sp,
                color = P.textDim.copy(alpha = 0.7f),
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp)
            )
        }
    }
}

@Composable
fun LogList(
    logs: List<com.autojs6.studio.runtime.LogEntry>,
    modifier: Modifier = Modifier,
    beginner: Boolean = false
) {
    val listState = rememberLazyListState()
    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) listState.animateScrollToItem(logs.size - 1)
    }
    // LazyColumn 不写 fillMaxWidth 时会按内容宽度收缩，空日志时「暂无日志」就变成一块
    // 贴着左边的窄方块，右边露出面板底色。
    LazyColumn(modifier.fillMaxWidth().background(P.codeBg).padding(horizontal = 8.dp), state = listState) {
        if (logs.isEmpty()) {
            item { EmptyHint("暂无日志") }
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
            Row(Modifier.padding(vertical = 1.dp)) {
                if (l.t > 0) {
                    Text("[${l.t}]", fontSize = 9.5.sp, color = P.textDim.copy(alpha = 0.6f), fontFamily = FontFamily.Monospace)
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    if (beginner) com.autojs6.studio.ui.BeginnerCopy.logLine(l.msg)
                    else l.msg,
                    fontSize = 11.sp, color = color, fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

@Composable
fun TinyToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    // 「发送到真机」是重要开关（切换模拟/真实运行），32dp 触摸目标 + 按下态，避免误触。
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Row(
        Modifier
            .height(32.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (pressed) P.panelAlt else Color.Transparent)
            .clickable(interactionSource = interaction, indication = null) { onChange(!checked) }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(if (checked) "☑" else "☐", fontSize = 13.sp, color = if (checked) P.accent else P.textDim)
        Spacer(Modifier.width(5.dp))
        Text(label, fontSize = 11.sp, color = P.text)
    }
}