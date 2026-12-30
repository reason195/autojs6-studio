package com.autojs6.studio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalDensity
import com.autojs6.studio.ui.panes.ButtonVariant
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

/** 预览与生成说明可以滚动，确认和放弃始终留在滚动区外。 */
@Composable
fun AiInlineCopilotBar(state: StudioState, modifier: Modifier = Modifier) {
    val selectedId = state.repo.selectedId
    val pending = state.pendingAiInlineCloudPreview
    val patch = state.aiInlinePreview
    val active = state.aiInlineBusy || pending != null || patch != null
    val targetId = state.aiInlineTargetBlockId.takeIf { active && it.isNotBlank() } ?: selectedId ?: return
    val block = BlockPatch.locateBlock(state.repo.current, targetId)
    val mismatch = block == null || selectedId != targetId
    val label = block?.let { Catalog.byType(it.type)?.let { def -> Catalog.cleanName(def) } ?: it.type } ?: "原积木已删除"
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
            Text("请重新选中原积木再确认，或取消本次操作。", fontSize = 11.sp, color = Palette.warn)
        }
        key(targetId, pending, patch, state.aiInlineBusy) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (pending != null || patch != null) InlinePreview(state)
                InlineActionButtons(state)
                Text("补护栏会为积木添加等待或重试条件。", color = Palette.textDim, fontSize = 11.sp)
                if (pending == null && patch == null) InlinePreview(state)
            }
        }
        if (pending != null || patch != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (pending != null) {
                    SmallButton("确认发送并生成", ButtonVariant.Primary,
                        enabled = !state.aiInlineBusy && !mismatch, modifier = Modifier.weight(1f)) {
                        state.confirmAiInlineCloudSend()
                    }
                    SmallButton("取消") { state.cancelAiInlineCloudSend() }
                } else if (patch != null) {
                    if (patch.canApply) {
                        SmallButton("应用补丁（可撤销）", ButtonVariant.Primary,
                            enabled = !mismatch && !state.anyAiBusy(), modifier = Modifier.weight(1f)) {
                            state.applyAiInlinePreview()
                        }
                    }
                    SmallButton(if (patch.canApply) "放弃" else "关闭") { state.dismissAiInlinePreview() }
                }
            }
        }
    }
}

@Composable
private fun InlinePreview(state: StudioState) {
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
    if (state.aiInlineOutboundSummary.isNotBlank() && state.aiInlinePreview == null && state.pendingAiInlineCloudPreview == null) {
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
                color = Palette.textDim
            )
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
                Text(change.text, fontSize = 10.5.sp, color = color)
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
        }
    }
}

@Composable
private fun InlineActionButtons(state: StudioState) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 380.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) 4 else 2
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            InlineCopilotAction.entries.chunked(columns).forEach { actions ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    actions.forEach { action ->
                        SmallButton(
                            if (action == InlineCopilotAction.ADD_GUARD) "补护栏" else action.label,
                            if (state.aiInlinePreview?.action == action) ButtonVariant.Primary else ButtonVariant.Secondary,
                            enabled = !state.anyAiBusy() && state.pendingAiInlineCloudPreview == null &&
                                state.aiInlinePreview == null && state.repo.selectedId != null,
                            modifier = Modifier.weight(1f)
                        ) { state.requestAiInlineCopilot(action) }
                    }
                }
            }
        }
    }
}
