package com.autojs6.studio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.ai.BlockPatch
import com.autojs6.studio.ai.InlineCopilotAction
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.ui.components.Badge
import com.autojs6.studio.ui.components.BadgeKind
import com.autojs6.studio.ui.panes.SmallButton

/**
 * P1：画布内联副驾条。选中积木后直接出现「解释 / 改写 / 补护栏 / 生成注释」，
 * 模型目标、外发摘要与脱敏状态、before/after 与影响范围都在这里展示，用户确认后才应用。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiInlineCopilotBar(state: StudioState, modifier: Modifier = Modifier) {
    val selectedId = state.repo.selectedId
    val targetId = state.aiInlineTargetBlockId.ifBlank { selectedId.orEmpty() }
    if (targetId.isBlank()) return
    val block = BlockPatch.locateBlock(state.repo.current, targetId) ?: return
    val mismatch = !selectedId.isNullOrBlank() && selectedId != targetId
    val label = Catalog.byType(block.type)?.let { Catalog.cleanName(it) } ?: block.type
    val hasActive = state.aiInlineBusy || state.pendingAiInlineCloudPreview != null ||
        state.aiInlinePreview != null || state.aiInlineStatus.isNotBlank()
    if (!hasActive) {
        FlowRow(
            modifier.fillMaxWidth().background(Palette.panelAlt).padding(horizontal = 12.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                "AI 副驾 · $label",
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = Palette.textDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            InlineActionButtons(state)
        }
        return
    }
    Column(
        modifier
            .fillMaxWidth()
            .background(Palette.panelAlt)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "AI 副驾 · $label",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = Palette.text,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (state.aiInlineBusy) Badge("生成中", BadgeKind.RUN)
            if (mismatch) Badge("已切到其他积木", BadgeKind.WARN)
        }
        if (mismatch) {
            Text("下方补丁/确认仍对应积木 ${targetId.take(18)}…；请重新选中该积木后再应用，或点「放弃/取消」。", fontSize = 10.sp, color = Palette.warn)
        }
        InlineActionButtons(state)
        if (state.aiInlineStatus.isNotBlank()) {
            Text(
                state.aiInlineStatus,
                fontSize = 10.5.sp,
                color = when {
                    state.aiInlineStatus.startsWith("⚠") || state.aiInlineStatus.contains("拦截") -> Palette.warn
                    state.aiInlineStatus.startsWith("✓") -> Palette.ok
                    else -> Palette.info
                }
            )
        }
        if (state.aiInlineOutboundSummary.isNotBlank()) {
            Text(state.aiInlineOutboundSummary, fontSize = 10.sp, color = Palette.textDim)
        }
        state.pendingAiInlineCloudPreview?.let { preview ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Palette.codeBg)
                    .border(1.dp, Palette.accent.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text("云端外发前确认（内联副驾）", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                Text(
                    preview,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = Palette.textDim,
                    maxLines = 10,
                    overflow = TextOverflow.Ellipsis
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallButton("确认发送并生成", primary = true, enabled = !state.aiInlineBusy && !mismatch) {
                        state.confirmAiInlineCloudSend()
                    }
                    SmallButton("取消") { state.cancelAiInlineCloudSend() }
                }
            }
        }
        state.aiInlinePreview?.let { p ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Palette.card)
                    .border(
                        1.dp,
                        if (p.accepted) Palette.ok.copy(alpha = 0.45f) else Palette.warn.copy(alpha = 0.55f),
                        RoundedCornerShape(8.dp)
                    )
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "内联${p.action.label} · 补丁预览",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Palette.text,
                        modifier = Modifier.weight(1f)
                    )
                    Badge(
                        p.providerUsed.label.substringBefore("（") + if (p.modelUsed.isNotBlank()) " · ${p.modelUsed.take(24)}" else "",
                        if (p.accepted) BadgeKind.OK else BadgeKind.WARN
                    )
                }
                if (p.outboundSummary.isNotBlank()) {
                    Text(p.outboundSummary, fontSize = 10.sp, color = Palette.textDim)
                }
                if (p.explanation.isNotBlank()) {
                    Text(p.explanation, fontSize = 11.sp, color = Palette.text)
                }
                if (p.comment.isNotBlank()) {
                    Text("注释：${p.comment}", fontSize = 10.5.sp, color = Palette.info)
                }
                p.changes.forEach { change ->
                    val color = when (change.kind) {
                        "add" -> Palette.ok
                        "remove" -> Palette.err
                        "update" -> Palette.warn
                        else -> Palette.info
                    }
                    Text(change.text, fontSize = 10.5.sp, color = color, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (p.diffBadge.isNotBlank()) {
                    Text("步骤差异：${p.diffBadge}", fontSize = 10.5.sp, color = Palette.textDim)
                }
                if (p.impactSummary.isNotBlank()) {
                    Text("影响范围：${p.impactSummary}", fontSize = 10.5.sp, color = Palette.info)
                }
                if (p.warnings.isNotEmpty()) {
                    Text("提示：${p.warnings.joinToString("；")}", fontSize = 10.sp, color = Palette.warn)
                }
                if (p.errors.isNotEmpty()) {
                    Text("拦截：${p.errors.joinToString("；")}", fontSize = 10.5.sp, color = Palette.err)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (p.canApply) {
                        SmallButton("应用该积木补丁（可撤销）", primary = true, enabled = !mismatch) { state.applyAiInlinePreview() }
                    }
                    SmallButton(if (p.canApply) "放弃" else "关闭") { state.dismissAiInlinePreview() }
                }
            }
        }
    }
}

@Composable
private fun InlineActionButtons(state: StudioState) {
    InlineCopilotAction.entries.forEach { action ->
        SmallButton(
            action.label,
            primary = state.aiInlinePreview?.action == action && state.aiInlinePreview?.canApply == true,
            enabled = !state.aiInlineBusy && !state.aiWorkflowBusy && !state.aiAgentRunning
        ) {
            state.requestAiInlineCopilot(action)
        }
    }
}
