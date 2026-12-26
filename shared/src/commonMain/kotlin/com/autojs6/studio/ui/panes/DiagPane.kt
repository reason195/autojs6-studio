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

@Composable
fun DiagPane(state: StudioState, modifier: Modifier = Modifier) {
    val issues = state.issues
    val summary = remember(issues) { Diagnose.summarize(issues) }
    val project = state.repo.current
    val emptyProject = project.root.children["body"].isNullOrEmpty() && project.modules.isEmpty()
    var onlyFixable by remember { mutableStateOf(false) }
    val shownIssues = remember(issues, onlyFixable) {
        if (onlyFixable) issues.filter { it.canAutoFix } else issues
    }

    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "静态诊断 + 运行后诊断",
                fontSize = 12.sp, fontWeight = FontWeight.Medium, color = P.textDim
            )
            Spacer(Modifier.weight(1f))
            Badge(
                when {
                    emptyProject -> "待添加积木"
                    summary.errors > 0 -> "${summary.errors} 错误 · ${summary.warns} 建议"
                    summary.warns > 0 -> "${summary.warns} 建议"
                    summary.infos > 0 -> "${summary.infos} 条提示"
                    else -> "健康"
                },
                when {
                    emptyProject -> BadgeKind.IDLE
                    summary.errors > 0 -> BadgeKind.ERR
                    summary.warns > 0 -> BadgeKind.WARN
                    summary.infos > 0 -> BadgeKind.IDLE
                    else -> BadgeKind.OK
                }
            )
        }
        DiagHealthSummaryCard(
            summary = summary,
            emptyProject = emptyProject,
            onlyFixable = onlyFixable,
            onToggleFilter = { onlyFixable = it },
            onFixAll = { state.applyAllDiagAutoFixes() },
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
        )
        LazyColumn(
            Modifier.weight(1f).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 12.dp)
        ) {
            if (issues.isEmpty()) {
                item {
                    EmptyStateCard(
                        title = if (emptyProject) "画布还是空的" else "暂未发现问题",
                        subtitle = if (emptyProject) "先在积木栏添加积木，或从「快速开始 / 浏览官方示例」载入流程后再诊断。"
                        else "静态检查未发现隐患。修改积木或运行后可随时回来复查。"
                    ) {
                        SmallButton(if (emptyProject) "去运行页" else "切到运行页", primary = true) { state.showPane(Pane.RUN) }
                    }
                }
            } else if (shownIssues.isEmpty()) {
                item {
                    EmptyStateCard(
                        title = "暂无可一键修复的问题",
                        subtitle = "剩下的问题需要按提示手动调整对应积木，点击「全部」即可查看。"
                    ) {
                        SmallButton("查看全部 (${issues.size})") { onlyFixable = false }
                    }
                }
            } else {
                items(
                    count = shownIssues.size,
                    // 过滤「只看可修复」时位置会整体前移：按内容给 key，避免卡片内部状态错位。
                    key = { i -> val it = shownIssues[i]; "${it.ruleId}|${it.blockId}|${it.loc}|${it.title}" }
                ) { i ->
                    val issue = shownIssues[i]
                    DiagIssueCard(
                        issue = issue,
                        onLocate = { blockId ->
                            state.repo.scopeOfBlock(blockId)?.let { targetScope ->
                                if (state.repo.currentScope != targetScope) state.repo.setScope(targetScope)
                            }
                            state.repo.select(blockId)
                            state.mobileSheet = com.autojs6.studio.ui.MobileSheet.CANVAS
                            state.toast("已跳到对应积木，改完可切回「工作台 → 诊断」复查")
                        },
                        onQuickFix = { state.applyDiagQuickFix(issue) }
                    )
                }
            }
        }
    }
}

@Composable
internal fun DiagHealthSummaryCard(
    summary: DiagSummary,
    onlyFixable: Boolean,
    onToggleFilter: (Boolean) -> Unit,
    onFixAll: () -> Unit,
    modifier: Modifier = Modifier,
    emptyProject: Boolean = false
) {
    val accentColor = when {
        emptyProject -> P.textDim
        summary.errors > 0 -> P.err
        summary.warns > 0 -> P.warn
        summary.infos > 0 -> P.accent
        else -> P.ok
    }
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(accentColor.copy(alpha = 0.08f))
            .border(1.dp, accentColor.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    when {
                        emptyProject -> "尚未开始搭建"
                        summary.errors > 0 || summary.warns > 0 -> "健康检查：${summary.headline}"
                        summary.infos > 0 -> "✓ 无错误 · ${summary.infos} 项提示"
                        else -> "✓ 通过 · 脚本状态良好"
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = P.text
                )
                Text(
                    when {
                        emptyProject -> "画布和模块都是空的。添加积木或载入官方示例后再做体检。"
                        summary.fixable > 0 -> "共 ${summary.fixable} 项支持一键自动修好，修复前会自动保留撤销记录。"
                        summary.total > 0 -> "点击下方提示/问题卡片的「定位积木 →」可直接跳到画布查看或修改。"
                        else -> "未检测到阻断错误或隐患，可以放心运行。"
                    },
                    fontSize = 11.sp,
                    color = P.textDim
                )
            }
            if (summary.fixable > 0) {
                SmallButton(
                    label = "一键修复全部 (${summary.fixable})",
                    primary = true,
                    onClick = onFixAll
                )
            }
        }
        if (summary.total > 0) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DiagFilterChip(
                    text = "全部 (${summary.total})",
                    selected = !onlyFixable,
                    onClick = { onToggleFilter(false) }
                )
                DiagFilterChip(
                    text = "仅可修复 (${summary.fixable})",
                    selected = onlyFixable,
                    onClick = { onToggleFilter(true) }
                )
            }
        }
    }
}

@Composable
internal fun DiagFilterChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val bg = if (selected) P.accent.copy(alpha = 0.16f) else P.panelAlt
    val border = if (selected) P.accent.copy(alpha = 0.5f) else P.border
    val fg = if (selected) P.accent else P.textDim
    Text(
        text = text,
        fontSize = 11.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = fg,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    )
}

@Composable
internal fun DiagIssueCard(
    issue: Issue,
    onLocate: (String) -> Unit,
    onQuickFix: () -> Unit
) {
    val color = when (issue.level) {
        Level.ERROR -> P.err
        Level.WARN -> P.warn
        Level.INFO -> P.info
    }
    val levelLabel = when (issue.level) {
        Level.ERROR -> "错误"
        Level.WARN -> "建议"
        Level.INFO -> "提示"
    }
    val titleText = issue.title
    val detailText = when {
        issue.plainReason.isNotBlank() && issue.hint.isNotBlank() -> "${issue.plainReason}\n${issue.hint}"
        issue.plainReason.isNotBlank() -> issue.plainReason
        else -> issue.hint
    }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(color.copy(alpha = 0.08f))
            .border(1.dp, color.copy(alpha = 0.22f), RoundedCornerShape(10.dp))
            .then(if (issue.blockId != null) Modifier.clickable { onLocate(issue.blockId) } else Modifier)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                levelLabel,
                fontSize = 10.5.sp,
                color = color,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(color.copy(alpha = 0.14f))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(titleText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = P.text)
                if (detailText.isNotBlank()) {
                    Text(detailText, fontSize = 11.sp, color = P.textDim, lineHeight = 16.sp)
                }
                if (issue.loc.isNotBlank()) {
                    Text(issue.loc, fontSize = 10.5.sp, color = P.textDim.copy(alpha = 0.7f))
                }
            }
        }
        val fix = issue.quickFix
        if (fix != null || issue.blockId != null) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (issue.blockId != null) {
                    SmallButton("定位积木 →") { onLocate(issue.blockId) }
                }
                if (fix != null) {
                    if (issue.blockId != null) Spacer(Modifier.width(8.dp))
                    SmallButton("${fix.label}", primary = true, onClick = onQuickFix)
                }
            }
        }
    }
}

/** 分步搭建的全局状态条：不管当前在哪个阶段，都显示最近一次操作的结果。 */
@Composable
internal fun StepStatusBar(state: StudioState, singleLine: Boolean = false) {
    val text = state.stepStatus
    // 空闲也保留一行「就绪」：状态在有/无之间切换时，页头高度不会来回跳。
    val shown = text.ifBlank { if (state.stepBusy) "正在处理…" else "就绪：按当前阶段操作，或点上方步骤切换。" }
    val color = when {
        shown.startsWith("✓") || shown.startsWith("已") -> P.ok
        shown.contains("失败") || shown.contains("没") || shown.contains("超时") || shown.contains("注意") -> P.warn
        else -> P.info
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(P.panelAlt).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(Modifier.width(6.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(color))
        Text(
            shown,
            fontSize = 10.5.sp,
            color = color,
            // 页头里的状态条限 2 行：既能读清长提示，又不会把下方内容顶得太远。
            maxLines = if (singleLine) 1 else 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}
