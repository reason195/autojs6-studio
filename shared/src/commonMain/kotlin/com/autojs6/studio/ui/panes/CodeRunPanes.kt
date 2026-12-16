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
import com.autojs6.studio.ui.deviceSyncLabel
import com.autojs6.studio.ui.syncToDevice
import com.autojs6.studio.ui.locateBlockForLog
import androidx.compose.foundation.layout.fillMaxHeight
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
            val syncLabel = state.deviceSyncLabel
            if (syncLabel.isNotEmpty()) {
                SmallButton(syncLabel, primary = true) { state.syncToDevice() }
                Spacer(Modifier.width(6.dp))
                SmallButton("手机定位") { state.openSelectedBlockInDeviceEditor() }
                Spacer(Modifier.width(6.dp))
            }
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
        val syntax = if (P.isDark) com.autojs6.studio.ui.code.SyntaxColors.Dark else com.autojs6.studio.ui.code.SyntaxColors.Light
        val styled = remember(lines, syntax) {
            com.autojs6.studio.ui.code.JsSyntaxHighlighter.highlightLines(lines.map { it.text }, syntax)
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
                            // C2：点代码行反选产生它的积木（代码 → 画布）
                            .then(
                                line.blockId?.let { id -> Modifier.clickable { state.repo.select(id) } } ?: Modifier
                            )
                            .background(if (isHl) P.codeHl else Color.Transparent)
                            .height(androidx.compose.foundation.layout.IntrinsicSize.Min)
                    ) {
                        // 选中积木对应行：左侧 3dp accent 指示条
                        Box(Modifier.width(3.dp).fillMaxHeight().background(if (isHl) P.accent else Color.Transparent))
                        Spacer(Modifier.width(7.dp))
                        Text(
                            lineNumbers[i].toString().padStart(3, ' '),
                            fontSize = 10.5.sp,
                            color = P.textDim.copy(alpha = 0.45f),
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.width(32.dp).padding(vertical = 1.5.dp)
                        )
                        // gutter 分隔线
                        Box(Modifier.width(1.dp).fillMaxHeight().background(P.borderSoft))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (line.text.isEmpty()) androidx.compose.ui.text.AnnotatedString(" ") else styled[i],
                            fontSize = 11.5.sp,
                            color = P.text,
                            modifier = Modifier.padding(vertical = 1.5.dp),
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

enum class RunLogFilter {
    ALL,
    PROBLEMS
}

internal fun isProblemLog(entry: LogEntry): Boolean =
    entry.level == "error" ||
        entry.level == "warn" ||
        entry.msg.contains("失败") ||
        entry.msg.contains("未找到") ||
        entry.msg.contains("超时") ||
        entry.msg.contains("异常") ||
        entry.msg.contains("超限") ||
        entry.msg.contains("LIMIT_EXCEEDED", ignoreCase = true)

internal fun filterRunLogs(logs: List<LogEntry>, filter: RunLogFilter): List<LogEntry> =
    when (filter) {
        RunLogFilter.ALL -> logs
        RunLogFilter.PROBLEMS -> logs.filter(::isProblemLog)
    }

internal fun formatLogsForCopy(logs: List<LogEntry>): String =
    logs.joinToString("\n") { entry ->
        val levelTag = when (entry.level) {
            "error" -> "错误"
            "warn" -> "警告"
            "ok" -> "成功"
            "sys" -> "系统"
            "debug" -> "调试"
            else -> "信息"
        }
        val timePrefix = if (entry.t > 0) "[${entry.t}] " else ""
        "$timePrefix[$levelTag] ${entry.msg}"
    }

@Composable
fun RunPane(state: StudioState, modifier: Modifier = Modifier) {
    val deviceReady = state.deviceStatusLevel == "ok" || state.deviceInfo != null
    var logFilter by remember { mutableStateOf(RunLogFilter.ALL) }
    val activeLogs = state.deviceLog
    val problemCount = remember(activeLogs) { activeLogs.count(::isProblemLog) }
    val visibleLogs = remember(activeLogs, logFilter) { filterRunLogs(activeLogs, logFilter) }
    val hasProblem = problemCount > 0

    Column(modifier) {
        // 顶部真机运行状态栏
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Badge(state.runStatus, badgeKindOf(state.runStatusLevel))
                if (state.running) {
                    Text(
                        "正在真机执行并同步日志…",
                        fontSize = 11.sp,
                        color = P.textDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else if (deviceReady) {
                    val devLabel = state.deviceInfo?.let { info ->
                        listOf(info.manufacturer, info.model).filter { it.isNotBlank() }.joinToString(" ")
                    }.orEmpty().ifBlank { "真机已就绪" }
                    Text(
                        devLabel,
                        fontSize = 11.sp,
                        color = P.ok,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Text(
                        "未连接真机",
                        fontSize = 11.sp,
                        color = P.warn,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.weight(1f))
                if (!deviceReady) {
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
                    Spacer(Modifier.width(4.dp))
                }
                // 运行 / 停止就放在运行页：点完日志就在下面，不用再去顶栏（顶栏已取消）。
                RunStopButton(state)
            }
        }

        if (!deviceReady) {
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
                        "先在「真机 → 连接」填好 AutoJs6 地址并连上手机，再点本页右上角「▶ 运行」即可直接发到真机执行并查看实时日志。",
                        fontSize = 11.5.sp,
                        color = P.textDim,
                        lineHeight = 17.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallButton("去连接真机", primary = true) { state.openDeviceConnection() }
                    }
                }
            }
        }

        Divider()
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    "真机日志",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = P.textDim
                )
                LogFilterPill(
                    label = "全部",
                    selected = logFilter == RunLogFilter.ALL,
                    warn = false
                ) { logFilter = RunLogFilter.ALL }
                LogFilterPill(
                    label = if (problemCount > 0) "仅问题 $problemCount" else "仅问题",
                    selected = logFilter == RunLogFilter.PROBLEMS,
                    warn = problemCount > 0
                ) { logFilter = RunLogFilter.PROBLEMS }
                Spacer(Modifier.weight(1f))
                Text(
                    "复制",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (visibleLogs.isNotEmpty()) P.accent else P.textDim.copy(alpha = 0.55f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable {
                            if (visibleLogs.isEmpty()) {
                                state.toast("当前没有可复制的日志")
                            } else {
                                state.platformRef.copyToClipboard(formatLogsForCopy(visibleLogs))
                                state.toast("已复制 ${visibleLogs.size} 条日志")
                            }
                        }
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                )
                Text(
                    "清空",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = P.textDim,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { state.clearActiveRunLogs() }
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                )
            }

            if (hasProblem) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(P.err.copy(alpha = 0.06f))
                        .border(1.dp, P.err.copy(alpha = 0.22f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "发现 $problemCount 条问题",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = P.err,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "🤖 AI 修复",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = P.accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { state.openAiFixCurrentProject() }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                    if (state.bridgeUrl.isNotBlank() && !state.aiAgentRunning) {
                        Text(
                            "🔁 自动修错",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = P.ok,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { state.requestAiAutoVerifyRepair() }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
        LogList(
            logs = visibleLogs,
            modifier = Modifier.weight(1f),
            locate = { msg -> state.locateBlockForLog(msg) },
            onLocate = { id -> state.repo.select(id) },
            emptyHintText = when {
                logFilter == RunLogFilter.PROBLEMS && activeLogs.isNotEmpty() ->
                    "当前没有错误或警告日志，运行一切正常。"
                else ->
                    "暂无真机日志，连上真机后点右上角「▶ 运行」将实时显示手机端执行输出。"
            }
        )
    }
}

@Composable
private fun LogFilterPill(
    label: String,
    selected: Boolean,
    warn: Boolean,
    onClick: () -> Unit
) {
    val activeColor = if (warn) P.err else P.accent
    val bg = when {
        selected -> activeColor.copy(alpha = 0.14f)
        else -> P.panelAlt
    }
    val borderColor = when {
        selected -> activeColor.copy(alpha = 0.45f)
        else -> P.borderSoft
    }
    val textColor = when {
        selected -> activeColor
        warn -> P.err.copy(alpha = 0.85f)
        else -> P.textDim
    }
    Text(
        label,
        fontSize = 10.5.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        color = textColor,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    )
}

@Composable
fun LogList(
    logs: List<LogEntry>,
    modifier: Modifier = Modifier,
    emptyHintText: String = "暂无日志",
    /** C4：日志 → 积木定位；返回 blockId 或 null。 */
    locate: ((String) -> String?)? = null,
    onLocate: (String) -> Unit = {}
) {
    val listState = rememberLazyListState()
    // 日志到上限后条数不再变，必须同时看最后一条的序号，否则跟随底部会失效。
    LaunchedEffect(logs.size, logs.lastOrNull()?.seq) {
        if (logs.isEmpty()) return@LaunchedEffect
        // 只在用户本来就在底部附近时跟随新日志。向上翻看旧日志/报错时，
        // 新日志到达不应把人拽回底部（布局信息还是上一帧的，正好代表“追加前”的位置）。
        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
        if (lastVisible == -1 || lastVisible >= logs.size - 2) {
            listState.animateScrollToItem(logs.size - 1)
        }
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
        items(count = logs.size, key = { i -> logs[i].seq.takeIf { it > 0 } ?: "i$i" }) { i ->
            val l = logs[i]
            val color = when (l.level) {
                "error" -> P.err
                "warn" -> P.warn
                "ok" -> P.ok
                "debug" -> P.textDim
                else -> P.text
            }
            val soft = when (l.level) {
                "error" -> P.errSoft
                "warn" -> P.warnSoft
                else -> Color.Transparent
            }
            // 结构化日志行：左侧 2.5dp 级别条 + 错误/警告极淡底色 + 格式化时间
            Row(
                Modifier.fillMaxWidth()
                    .height(androidx.compose.foundation.layout.IntrinsicSize.Min)
                    .clip(RoundedCornerShape(4.dp))
                    .background(soft)
            ) {
                Box(Modifier.width(2.5.dp).fillMaxHeight().background(if (l.level == "info" || l.level.isBlank()) P.borderSoft else color))
                Spacer(Modifier.width(6.dp))
                if (l.t > 0) {
                    Text(
                        formatLogTime(l.t),
                        modifier = Modifier.padding(vertical = 1.5.dp),
                        fontSize = 10.5.sp,
                        lineHeight = 16.sp,
                        color = P.textDim.copy(alpha = 0.6f),
                        fontFamily = FontFamily.Monospace
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    l.msg,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    color = color,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f).padding(vertical = 1.5.dp)
                )
                val target = remember(l.msg) { locate?.invoke(l.msg) }
                if (target != null) {
                    Text(
                        "定位 →",
                        fontSize = 10.5.sp,
                        color = P.accent,
                        modifier = Modifier.clickable { onLocate(target) }.padding(horizontal = 6.dp, vertical = 1.5.dp)
                    )
                }
            }
        }
    }
}

/** 时间戳格式化：≥1e12 视为 epoch 毫秒，显示 UTC 日内 HH:mm:ss；否则视为相对毫秒，显示 +1.2s。 */
internal fun formatLogTime(t: Long): String {
    if (t < 1_000_000_000_000L) {
        val s = t / 1000.0
        return "+" + ((s * 10).toLong() / 10.0).toString() + "s"
    }
    val day = (t % 86_400_000L) / 1000
    fun two(v: Long) = v.toString().padStart(2, '0')
    return "${two(day / 3600)}:${two(day / 60 % 60)}:${two(day % 60)}"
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
