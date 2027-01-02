package com.autojs6.studio.ui.panes

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.runtime.PartialRun
import com.autojs6.studio.runtime.RunRecord
import com.autojs6.studio.ui.Palette as P
import com.autojs6.studio.ui.StudioState
import com.autojs6.studio.ui.clearRunHistory
import com.autojs6.studio.ui.continueToNextBreakpoint
import com.autojs6.studio.ui.retryPickFailedBlock
import com.autojs6.studio.ui.restoreLatestSuccessful
import com.autojs6.studio.ui.run
import com.autojs6.studio.ui.runBlockOnly
import com.autojs6.studio.ui.runFromBlock
import com.autojs6.studio.ui.nextBreakpointPlan
import com.autojs6.studio.ui.openAiFixCurrentProject
import com.autojs6.studio.ui.openScreenEditor
import com.autojs6.studio.ui.canRepairSelector
import com.autojs6.studio.ui.setFollowRun
import com.autojs6.studio.ui.setRunTrace
import com.autojs6.studio.ui.toggleBreakpoint
import com.autojs6.studio.ui.viewRunRecordLogs
import com.autojs6.studio.ui.canvas.formatDurationMs
import com.autojs6.studio.ui.canvas.locateOnCanvas
import com.autojs6.studio.ui.components.Badge
import com.autojs6.studio.ui.components.BadgeKind
import com.autojs6.studio.ui.components.Divider
import com.autojs6.studio.ui.components.StudioCard

/** 失败现场：报错文字 + 失败积木 + 三个最常用的下一步动作。 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun RunFailureCard(state: StudioState) {
    if (state.running) return
    val text = state.runFailureText
    val blockLabel = state.runFailedBlockLabel
    if (text == null && blockLabel.isEmpty()) return
    StudioCard(
        accentBorder = P.err.copy(alpha = 0.35f),
        contentPadding = PaddingValues(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("失败现场", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = P.err)
            Spacer(Modifier.width(8.dp))
            Badge("本次未成功", BadgeKind.ERR)
        }
        if (text != null) {
            Text(
                text,
                fontSize = 11.5.sp,
                color = P.text,
                lineHeight = 17.sp,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (blockLabel.isNotEmpty()) {
            Text(
                "失败位置：$blockLabel" + if (state.runStepCount > 0) " · 已执行 ${state.runStepCount} 块" else "",
                fontSize = 11.sp,
                color = P.textDim,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        val id = state.runFailedBlockId
        val local = id != null && state.repo.scopeOfBlock(id) == com.autojs6.studio.model.Scope.Root
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (id != null) {
                SmallButton("定位积木") { state.locateOnCanvas(id) }
                if (state.canRepairSelector(id)) SmallButton("查找相似控件", primary = true) { state.openScreenEditor(id) }
                SmallButton("重新拾取") { state.retryPickFailedBlock() }
                if (local) {
                    SmallButton("仅试跑失败块") { state.runBlockOnly(id) }
                    SmallButton("从失败块开始") { state.runFromBlock(id) }
                }
            }
            SmallButton("AI 辅助修复") { state.openAiFixCurrentProject() }
            SmallButton("从头完整运行") { state.run() }
        }
        if (local) Text("局部试跑会跳过前置步骤，请先确认页面和变量。", fontSize = 11.sp, color = P.textDim)
    }
}

/** 已在断点前停下：说明"继续 = 从头重跑到下一个断点"，不假装脚本在手机上挂着。 */
@Composable
internal fun BreakpointStopCard(state: StudioState) {
    if (state.running) return
    val stopped = state.runStoppedAtBreakpointId ?: return
    if (state.breakpoints.isEmpty()) return
    StudioCard(
        accentBorder = P.warn.copy(alpha = 0.4f),
        contentPadding = PaddingValues(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("已在断点前停下", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = P.warn)
            Spacer(Modifier.width(8.dp))
            Badge("本次已结束", BadgeKind.WARN)
        }
        Text(
            "断点：${PartialRun.blockName(state.repo.current, stopped)}",
            fontSize = 11.5.sp,
            color = P.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            "继续会从开头重新下发、跑到下一个断点（前面的步骤会再执行一次）；真机脚本目前无法原地挂起。",
            fontSize = 10.5.sp,
            color = P.textDim,
            lineHeight = 16.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (state.nextBreakpointPlan() != null) {
                SmallButton("从头到下个断点", primary = true) { state.continueToNextBreakpoint() }
            }
            SmallButton("完整运行") { state.run() }
            SmallButton("取消这个断点") {
                state.toggleBreakpoint(stopped)
                state.runSession.runStoppedAtBreakpointId = null
            }
        }
    }
}

/** 执行进度：已执行块数 + 最近几块耗时 + 跟随高亮/进度记录开关。 */
@Composable
internal fun RunProgressCard(state: StudioState) {
    val timings = state.runTimings
    if (!state.running && timings.isEmpty() && state.runStepCount == 0) return
    val current = state.runTraceBlockId?.let { PartialRun.blockName(state.repo.current, it) }
    StudioCard(contentPadding = PaddingValues(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("执行进度", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = P.text)
            Spacer(Modifier.width(8.dp))
            Badge(
                if (state.running) "执行中" else "已结束",
                if (state.running) BadgeKind.RUN else BadgeKind.IDLE
            )
            Spacer(Modifier.weight(1f))
            Text(
                "已执行 ${state.runStepCount} 块",
                fontSize = 11.sp,
                color = P.textDim,
                maxLines = 1
            )
        }
        if (state.running) {
            Text(
                if (current.isNullOrEmpty()) "等待第一块回报进度…" else "正在执行：$current",
                fontSize = 11.5.sp,
                color = P.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (timings.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().heightIn(max = 132.dp).verticalScroll(rememberScrollState())) {
                timings.takeLast(6).reversed().forEach { step ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 1.5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            PartialRun.blockName(state.repo.current, step.blockId),
                            fontSize = 11.sp,
                            color = P.textDim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            formatDurationMs(step.ms.toDouble()),
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            color = P.textDim.copy(alpha = 0.8f)
                        )
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TinyToggle("跟随高亮", state.runDebug.follow) { state.setFollowRun(it) }
            TinyToggle("记录执行进度", state.runDebug.trace) { state.setRunTrace(it) }
        }
    }
}

/**
 * 运行历史：本项目最近几次执行；同一积木连续两次失败时，直接提示"多半是页面变了"。
 * 记录只存本机，点「查看日志」会把那一次的日志铺到下面的日志面板。
 */
@Composable
internal fun RunHistoryCard(state: StudioState) {
    val history = state.runHistory
    if (history.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    val repeated = consecutiveFailure(history)
    StudioCard(contentPadding = PaddingValues(12.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("运行历史", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = P.text)
            Spacer(Modifier.width(8.dp))
            Text("${history.size} 次", fontSize = 11.sp, color = P.textDim)
            Spacer(Modifier.weight(1f))
            Text(if (expanded) "收起" else "展开", fontSize = 11.sp, color = P.accent)
            Spacer(Modifier.width(10.dp))
            Text(
                "清空",
                fontSize = 11.sp,
                color = P.textDim,
                modifier = Modifier.clickable { state.clearRunHistory() }.padding(horizontal = 4.dp)
            )
        }
        if (repeated != null) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(P.err.copy(alpha = 0.07f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    "第 ${repeated.failedStep} 步最近连续失败两次，可能是页面文字或控件发生了变化",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = P.err
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallButton("重新拾取") { state.retryPickFailedBlock(repeated.failedBlockId) }
                    SmallButton("定位积木") { repeated.failedBlockId?.let { state.locateOnCanvas(it) } }
                    SmallButton("查看日志") { state.viewRunRecordLogs(repeated) }
                    if (state.latestSuccessfulVersion != null) {
                        SmallButton("回退到上次成功版本") { state.restoreLatestSuccessful() }
                    }
                }
            }
        }
        if (expanded) {
            history.forEachIndexed { i, record ->
                if (i > 0) Divider()
                RunHistoryRow(record, onLocate = {
                    record.failedBlockId?.let { state.locateOnCanvas(it) }
                }, onLogs = { state.viewRunRecordLogs(record) })
            }
        } else {
            history.firstOrNull()?.let { RunHistoryRow(it, onLocate = {
                it.failedBlockId?.let { state.locateOnCanvas(it) }
            }, onLogs = { state.viewRunRecordLogs(it) }) }
        }
    }
}

@Composable
private fun RunHistoryRow(record: RunRecord, onLocate: () -> Unit, onLogs: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                formatLogTime(record.at),
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
                color = P.textDim.copy(alpha = 0.8f)
            )
            Badge(
                record.statusLabel,
                when {
                    record.ok -> BadgeKind.OK
                    record.status == "cancelled" || record.status == "unknown" -> BadgeKind.WARN
                    else -> BadgeKind.ERR
                }
            )
            Text(
                buildString {
                    if (record.durationMs > 0) append(formatDurationMs(record.durationMs.toDouble()))
                    if (record.steps > 0) {
                        if (isNotEmpty()) append(" · ")
                        append("${record.steps} 块")
                    }
                },
                fontSize = 10.5.sp,
                color = P.textDim,
                maxLines = 1
            )
            Spacer(Modifier.weight(1f))
            Text(
                "日志",
                fontSize = 10.5.sp,
                color = P.accent,
                modifier = Modifier.clickable { onLogs() }.padding(horizontal = 4.dp, vertical = 2.dp)
            )
        }
        Text(listOf(record.device, record.mode).filter { it.isNotBlank() }.joinToString(" · "),
            fontSize = 11.sp, color = P.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (record.failedBlockLabel.isNotEmpty()) {
            Text(
                "失败：${record.failedBlockLabel}" + if (record.failedStep > 0) "（第 ${record.failedStep} 块）" else "",
                fontSize = 10.5.sp,
                color = P.textDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable { onLocate() }
            )
        }
        record.error?.takeIf { it.isNotBlank() }?.let {
            Text(it, fontSize = 10.5.sp, color = P.err.copy(alpha = 0.85f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 最近两次都失败在同一块积木上时返回最新那条；否则返回 null。 */
internal fun consecutiveFailure(history: List<RunRecord>): RunRecord? {
    val latest = history.getOrNull(0) ?: return null
    val previous = history.getOrNull(1) ?: return null
    if (latest.ok || previous.ok) return null
    val id = latest.failedBlockId ?: return null
    return latest.takeIf { it.failedBlockId == previous.failedBlockId && id.isNotEmpty() }
}
