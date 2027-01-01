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
import com.autojs6.studio.ai.AiDiagnosisCandidate
import com.autojs6.studio.ai.TestCoverageReport
import com.autojs6.studio.ui.components.Badge
import com.autojs6.studio.ui.components.BadgeKind
import com.autojs6.studio.ui.components.CollapsibleCard
import com.autojs6.studio.ui.fields.InlineField
import com.autojs6.studio.ui.panes.SmallButton
import com.autojs6.studio.ui.panes.TinyToggle

private fun statusColor(text: String) = when {
    text.startsWith("⚠") || text.contains("失败") || text.contains("拦截") || text.contains("未通过") -> Palette.warn
    text.startsWith("✓") -> Palette.ok
    else -> Palette.info
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiDiagnosisPlansCard(state: StudioState) {
    var open by remember(state.aiDiagIssue, state.pendingAiDiagCloudPreview, state.aiDiagReview) {
        mutableStateOf(state.aiDiagIssue != null || state.pendingAiDiagCloudPreview != null || state.aiDiagReview != null)
    }
    val review = state.aiDiagReview
    CollapsibleCard(
        title = "诊断 → 多方案修复 → 真机验证",
        subtitle = state.aiDiagIssue?.let { "当前问题：${it.title.take(40)}" }
            ?: "映射诊断/行号/日志到积木，本地校验后由你手动触发真机运行",
        expanded = open,
        onToggle = { open = !open },
        badge = review?.let {
            {
                val ok = it.candidates.count { c -> c.accepted }
                Badge("$ok/${it.candidates.size} 通过", if (ok > 0) BadgeKind.OK else BadgeKind.WARN)
            }
        }
    ) {
        Text(
            "流程：从诊断页选问题 → 生成候选方案 → 本地护栏/语法/静态诊断校验 → 审阅 before/after → 应用（自动快照，可撤销）→ 由你手动点「去真机验证」。",
            fontSize = 10.5.sp,
            color = Palette.textDim
        )
        if (state.aiDiagStatus.isNotBlank()) {
            Text(state.aiDiagStatus, fontSize = 11.sp, color = statusColor(state.aiDiagStatus))
        }
        state.aiDiagTarget?.let { target ->
            Text(
                "关联积木：${target.block.type}（${target.block.id}）· ${target.scope} 第 ${target.stepIndex} 块 · 定位：${target.source}",
                fontSize = 10.5.sp,
                color = Palette.info
            )
            if (target.logExcerpt.isNotBlank()) {
                Text("相关日志：${target.logExcerpt.take(160)}", fontSize = 10.sp, color = Palette.textDim, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallButton(
                if (state.aiDiagBusy) "正在生成方案…" else "AI 生成多方案",
                primary = true,
                enabled = !state.anyAiBusy() && state.aiDiagIssue != null
            ) { state.requestAiDiagnosisPlans() }
            if (state.aiDiagAppliedCandidateId.isNotBlank()) {
                SmallButton("▶ 去真机验证", enabled = !state.aiDiagBusy) { state.verifyAiDiagnosisOnDevice() }
            }
        }
        if (state.aiDiagIssue == null) {
            Text("提示：到「诊断」页任意问题卡片点「修复方案」即可把该问题带入这里。", fontSize = 10.5.sp, color = Palette.textDim)
        }
        state.pendingAiDiagCloudPreview?.let { preview ->
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.codeBg)
                    .border(1.dp, Palette.accent.copy(alpha = 0.5f), RoundedCornerShape(8.dp)).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text("云端外发前确认（诊断多方案）", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                Text(preview, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = Palette.textDim, maxLines = 10, overflow = TextOverflow.Ellipsis)
                AiCloudActions(
                    state, "确认发送并生成",
                    state::confirmAiDiagnosisCloudSend, state::cancelAiDiagnosisCloudSend
                )
            }
        }
        review?.let { r ->
            if (r.outboundSummary.isNotBlank()) {
                Text(r.outboundSummary, fontSize = 10.sp, color = Palette.textDim)
            }
            if (r.explanation.isNotBlank()) {
                Text(r.explanation, fontSize = 11.sp, color = Palette.text)
            }
            r.candidates.forEach { cand -> AiDiagnosisCandidateCard(state, cand) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiDiagnosisCandidateCard(state: StudioState, cand: AiDiagnosisCandidate) {
    val applied = state.aiDiagAppliedCandidateId == cand.id
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.card)
            .border(
                1.dp,
                if (applied) Palette.ok.copy(alpha = 0.55f) else if (cand.accepted) Palette.borderSoft else Palette.warn.copy(alpha = 0.45f),
                RoundedCornerShape(8.dp)
            ).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(cand.title, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Palette.text, modifier = Modifier.weight(1f))
            if (applied) Badge("已应用", BadgeKind.OK)
            Badge(if (cand.accepted) "本地校验通过" else "未通过", if (cand.accepted) BadgeKind.OK else BadgeKind.WARN)
        }
        if (cand.rationale.isNotBlank()) Text(cand.rationale, fontSize = 10.5.sp, color = Palette.textDim)
        if (cand.diffBadge.isNotBlank()) Text("步骤差异：${cand.diffBadge}", fontSize = 10.5.sp, color = Palette.info)
        cand.changes.take(10).forEach { c ->
            Text(
                c.text,
                fontSize = 10.5.sp,
                color = when (c.kind) { "add" -> Palette.ok; "remove" -> Palette.err; "update" -> Palette.warn; else -> Palette.info },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (cand.impactSummary.isNotBlank()) Text("影响范围：${cand.impactSummary}", fontSize = 10.sp, color = Palette.textDim)
        if (cand.validationNote.isNotBlank()) Text(cand.validationNote, fontSize = 10.5.sp, color = if (cand.accepted) Palette.ok else Palette.warn)
        if (cand.diagnosticDelta.isNotBlank()) Text(cand.diagnosticDelta, fontSize = 10.5.sp, color = Palette.textDim)
        if (cand.errors.isNotEmpty()) {
            Text("未通过原因：${cand.errors.joinToString("；")}", fontSize = 10.5.sp, color = Palette.err)
        }
        if (cand.warnings.isNotEmpty()) {
            Text("提示：${cand.warnings.joinToString("；")}", fontSize = 10.sp, color = Palette.warn)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (cand.accepted) {
                SmallButton(
                    if (applied) "重新应用此方案" else "应用此方案（可撤销）",
                    primary = !applied,
                    enabled = !state.anyAiBusy() && state.repo.current == cand.before
                ) {
                    state.applyAiDiagnosisCandidate(cand)
                }
            }
            if (applied) {
                SmallButton("▶ 去真机验证", enabled = !state.aiDiagBusy) { state.verifyAiDiagnosisOnDevice() }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiTestEngineerCard(state: StudioState) {
    var open by remember(state.aiTestDraft, state.pendingAiTestCloudPreview) {
        mutableStateOf(state.aiTestDraft != null || state.pendingAiTestCloudPreview != null)
    }
    val draft = state.aiTestDraft
    val runResult = state.aiTestRunResult
    CollapsibleCard(
        title = "AI 测试工程师（本地可执行断言 DSL）",
        subtitle = "模型起草测试 → 结构校验 → 本地断言求值 → 步骤/分支/异常覆盖映射",
        expanded = open,
        onToggle = { open = !open },
        badge = runResult?.let {
            {
                Badge(
                    "${it.passed}/${it.total} 通过",
                    if (it.total > 0 && it.failed == 0) BadgeKind.OK else BadgeKind.WARN
                )
            }
        }
    ) {
        Text(
            "说明：测试草案由模型起草，但必须通过结构校验；通过/失败只由本地断言对工程模型、静态诊断与生成代码语法的确定性求值得出，模型自述不算结果。",
            fontSize = 10.5.sp,
            color = Palette.textDim
        )
        InlineField(
            value = state.aiTestRequirement,
            onValueChange = { state.aiTestRequirement = it },
            placeholder = "描述测试需求（可留空，默认覆盖关键步骤、分支与异常路径）",
            modifier = Modifier.fillMaxWidth(),
            singleLine = false,
            minLines = 2
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallButton(
                if (state.aiTestBusy) "正在起草测试…" else "生成测试草案",
                primary = true,
                enabled = !state.anyAiBusy()
            ) { state.requestAiTestDraft() }
            SmallButton("载入工程已存 DSL", enabled = !state.aiTestBusy) { state.loadSavedAiTestSuite() }
            if (draft != null) {
                SmallButton("清除草案", enabled = !state.aiTestBusy) { state.clearAiTestDraft() }
            }
        }
        if (state.aiTestStatus.isNotBlank()) {
            Text(state.aiTestStatus, fontSize = 11.sp, color = statusColor(state.aiTestStatus))
        }
        state.pendingAiTestCloudPreview?.let { preview ->
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.codeBg)
                    .border(1.dp, Palette.accent.copy(alpha = 0.5f), RoundedCornerShape(8.dp)).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text("云端外发前确认（测试草案）", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                Text(preview, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = Palette.textDim, maxLines = 10, overflow = TextOverflow.Ellipsis)
                AiCloudActions(
                    state, "确认发送并生成",
                    state::confirmAiTestCloudSend, state::cancelAiTestCloudSend
                )
            }
        }
        draft?.let { d ->
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.card)
                    .border(1.dp, if (d.structurallyValid) Palette.ok.copy(alpha = 0.4f) else Palette.warn.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    "草案：${d.suite.name} · ${d.suite.cases.size} 个用例 · 结构校验 ${if (d.structurallyValid) "✓ 通过" else "✗ 未通过"}",
                    fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Palette.text
                )
                if (d.outboundSummary.isNotBlank()) {
                    Text(d.outboundSummary, fontSize = 10.sp, color = Palette.textDim)
                }
                d.validationErrors.forEach { Text("✗ $it", fontSize = 10.5.sp, color = Palette.err) }
                d.validationWarnings.take(4).forEach { Text("提示：$it", fontSize = 10.sp, color = Palette.warn) }
                if (d.suite.cases.size > com.autojs6.studio.ai.AiTestEngineer.MAX_CASES) {
                    Text("另有 ${d.suite.cases.size - com.autojs6.studio.ai.AiTestEngineer.MAX_CASES} 个用例超出上限，仅执行/展示前 ${com.autojs6.studio.ai.AiTestEngineer.MAX_CASES} 个", fontSize = 10.sp, color = Palette.warn)
                }
                d.suite.cases.take(com.autojs6.studio.ai.AiTestEngineer.MAX_CASES).forEach { c ->
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(Palette.panelAlt).padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text("${c.name}（${c.id}）", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Palette.text)
                        if (c.requirement.isNotBlank()) Text("需求：${c.requirement.take(100)}", fontSize = 10.sp, color = Palette.textDim)
                        if (c.preconditions.isNotEmpty()) Text("前置：${c.preconditions.joinToString("；").take(120)}", fontSize = 10.sp, color = Palette.textDim)
                        c.actions.take(12).forEach { a ->
                            Text("动作：${a.kind}${if (a.blockType.isNotBlank()) " ${a.blockType}" else ""}${if (a.blockId.isNotBlank()) " (${a.blockId})" else ""}${if (a.note.isNotBlank()) " — ${a.note.take(60)}" else ""}", fontSize = 10.sp, color = Palette.textDim)
                        }
                        c.assertions.take(com.autojs6.studio.ai.AiTestEngineer.MAX_ASSERTIONS).forEach { a ->
                            Text(
                                "断言：${a.kind}${if (a.blockType.isNotBlank()) " ${a.blockType}" else ""}${if (a.blockId.isNotBlank()) " (${a.blockId})" else ""}" +
                                    (if (a.paramKey.isNotBlank()) ".${a.paramKey}=${a.expected.take(30)}" else if (a.expected.isNotBlank()) " = ${a.expected.take(30)}" else ""),
                                fontSize = 10.sp,
                                color = Palette.info
                            )
                        }
                        if (c.cleanup.isNotEmpty()) Text("清理：${c.cleanup.joinToString("；").take(100)}", fontSize = 10.sp, color = Palette.textDim)
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallButton("运行本地测试", primary = true, enabled = d.structurallyValid && !state.anyAiBusy()) { state.runAiTestSuiteAsync() }
                    SmallButton("写入工程测试 DSL（可撤销）", enabled = d.structurallyValid && !state.anyAiBusy()) { state.saveAiTestSuiteToProject() }
                }
                CoverageBlock(runResult?.coverage ?: d.coverage)
            }
        }
        runResult?.let { r ->
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.codeBg).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text("本地执行结果", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                if (state.aiTestResultStale()) {
                    Text("⚠ 工程已修改：以下为上一次执行结果，已过期，请重新运行本地测试", fontSize = 10.5.sp, color = Palette.warn)
                }
                Text(r.headline, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = if (r.total > 0 && r.failed == 0) Palette.ok else Palette.warn)
                Text(r.verificationNote, fontSize = 10.sp, color = Palette.textDim)
                r.results.forEach { cr ->
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(Palette.panelAlt).padding(5.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            "${if (cr.passed) "✓" else "✗"} ${cr.caseName}${if (cr.executed) "" else "（未执行）"}",
                            fontSize = 10.5.sp, fontWeight = FontWeight.Medium,
                            color = if (cr.passed) Palette.ok else Palette.warn
                        )
                        if (cr.error.isNotBlank()) Text(cr.error, fontSize = 10.sp, color = Palette.warn)
                        cr.assertions.forEach { ar ->
                            Text("${if (ar.passed) "✓" else "✗"} ${ar.kind}：${ar.detail.take(140)}", fontSize = 10.sp, color = if (ar.passed) Palette.textDim else Palette.warn)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CoverageBlock(coverage: TestCoverageReport) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(Palette.panelAlt).padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(coverage.headline, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, color = Palette.text)
        Text(
            "覆盖仅表示有测试用例声明关联到这些步骤/分支/异常路径，不代表已证明无缺陷或形式化正确。",
            fontSize = 10.sp,
            color = Palette.textDim
        )
        coverage.suiteGaps.forEach { Text("• $it", fontSize = 10.sp, color = Palette.warn) }
        coverage.gaps.take(8).forEach { gap ->
            Text(
                "缺口 · [${gap.category}] ${gap.label}（${gap.blockType} ${gap.blockId}）：${gap.reason}",
                fontSize = 10.sp,
                color = Palette.textDim,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (coverage.gaps.size > 8) {
            Text("…另有 ${coverage.gaps.size - 8} 处覆盖缺口", fontSize = 10.sp, color = Palette.textDim)
        }
    }
}

@Composable
fun AiSessionLogCard(state: StudioState) {
    var open by remember { mutableStateOf(false) }
    val entries = state.recentAiSessions()
    CollapsibleCard(
        title = "AI 会话与来源追踪（本机）",
        subtitle = "已记录 ${state.aiSessionEntries.size} 条 · 可关闭/清除",
        expanded = open,
        onToggle = { open = !open }
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TinyToggle("记录 AI 会话", state.aiSessionLogEnabled) { state.setAiSessionLogEnabled(it) }
            SmallButton("清除记录", enabled = state.aiSessionEntries.isNotEmpty()) { state.clearAiSessionLog() }
        }
        Text(
            "记录仅保存在本机应用私有文件 ${StudioState.AI_SESSIONS_PATH}：时间、Provider/模型、脱敏后的请求摘要、来源引用、应用补丁 ID 与本地验证结果；" +
                "默认不保存原始密钥、完整工程、抓包原文或完整敏感上下文。云端模型的请求会发往对应云端服务；本地模型只发往你配置的本地服务地址。",
            fontSize = 10.5.sp,
            color = Palette.textDim
        )
        if (entries.isEmpty()) {
            Text("暂无会话记录。", fontSize = 10.5.sp, color = Palette.textDim)
        }
        entries.take(20).forEach { e ->
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(Palette.panelAlt).padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(e.atText.ifBlank { "#${e.at}" }, fontSize = 10.sp, color = Palette.textDim)
                    Text(e.title, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, color = Palette.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Badge(
                        when (e.status) {
                            "passed", "completed" -> "成功"
                            "applied" -> "已应用"
                            "failed", "rejected", "not_applied" -> "未通过/未应用"
                            else -> e.status
                        },
                        when (e.status) {
                            "passed", "completed" -> BadgeKind.OK
                            "applied" -> BadgeKind.OK
                            "failed", "rejected", "not_applied" -> BadgeKind.WARN
                            else -> BadgeKind.IDLE
                        }
                    )
                }
                Text(
                    "通道：${e.provider.ifBlank { "(未知)" }}${if (e.model.isNotBlank()) " / ${e.model}" else ""} · 记录位置：${e.storage}（本机文件）" +
                        (if (e.dataBoundary.isNotBlank()) " · 请求数据位置：${e.dataBoundary}" else ""),
                    fontSize = 10.sp,
                    color = Palette.textDim
                )
                if (e.requestSummary.isNotBlank()) Text("请求摘要：${e.requestSummary}", fontSize = 10.sp, color = Palette.textDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (e.references.isNotEmpty()) Text("来源：${e.references.joinToString(", ")}", fontSize = 10.sp, color = Palette.info, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (e.appliedPatchIds.isNotEmpty()) Text("补丁 ID：${e.appliedPatchIds.joinToString(", ")}", fontSize = 10.sp, color = Palette.ok)
                if (e.verification.isNotBlank()) Text("验证：${e.verification}", fontSize = 10.sp, color = Palette.textDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}


@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AiCloudActions(state: StudioState, label: String, confirm: () -> Unit, cancel: () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SmallButton(label, primary = true, enabled = !state.anyAiBusy(), onClick = confirm)
        SmallButton("取消", onClick = cancel)
    }
}
