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
import com.autojs6.studio.ui.BeginnerCopy
import com.autojs6.studio.ui.Palette as P
import com.autojs6.studio.ui.StudioState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import com.autojs6.studio.ui.fields.DropdownField
import com.autojs6.studio.ui.fields.EditableDropdownField
import com.autojs6.studio.ui.fields.InlineField
import com.autojs6.studio.ui.fields.SearchField

@Composable
fun TestPane(state: StudioState, modifier: Modifier = Modifier) {
    val project = state.repo.current
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("测试用例", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = P.textDim)
            Spacer(Modifier.weight(1f))
            SmallButton("+ 用例") { state.repo.addTest(); state.commit() }
            Spacer(Modifier.width(6.dp))
            if (state.testsRunning) SmallButton("■ 停止", primary = true) { state.stopRun() }
            else SmallButton("运行全部", primary = true) { state.runTests() }
        }

        LazyColumn(
            Modifier.weight(1f).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 12.dp)
        ) {
            if (project.tests.isEmpty()) {
                item {
                    EmptyStateCard(
                        title = "还没有测试用例",
                        subtitle = "用内置断言（\$setScreen / \$run / assert）验证脚本分支逻辑，改完积木一键回归。"
                    ) {
                        SmallButton("+ 新建用例", primary = true) { state.repo.addTest(); state.commit() }
                    }
                }
            }
            if (project.tests.isNotEmpty()) {
                item {
                    Text(
                        "可用：\$setScreen / \$state / \$run / \$log / assert",
                        fontSize = 10.5.sp, color = P.textDim,
                        modifier = Modifier.padding(top = 2.dp, bottom = 2.dp)
                    )
                }
            }
            items(count = project.tests.size, key = { i -> project.tests[i].id }) { i ->
                val t = project.tests[i]
                var name by remember(t.id, t.name) { mutableStateOf(t.name) }
                var code by remember(t.id, t.code) { mutableStateOf(t.code) }
                val result = state.testResults.firstOrNull { it.id == t.id }

                StudioCard(contentPadding = PaddingValues(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Chip("T${i + 1}", P.accent)
                        Spacer(Modifier.width(6.dp))
                        InlineField(
                            value = name,
                            onValueChange = { name = it; state.repo.updateTest(t.id, name = it) },
                            placeholder = "用例名",
                            modifier = Modifier.weight(1f),
                            onEditingFinished = { state.repo.endParamEdit() }
                        )
                        // 结果放在标题行：一列用例扫一眼就知道哪个挂了，不用逐张卡片找底部徽标。
                        result?.let {
                            Spacer(Modifier.width(6.dp))
                            Badge(if (it.ok) "通过" else "失败", if (it.ok) BadgeKind.OK else BadgeKind.ERR)
                        }
                        Spacer(Modifier.width(5.dp))
                        Text(
                            "✕", fontSize = 11.sp, color = P.err.copy(alpha = 0.8f),
                            // 删用例是没确认步骤的（跟积木卡片一致），但至少要立刻说清楚能撤销，
                            // 否则手机上误触一次就以为代码没了。
                            modifier = Modifier.clickable {
                                state.repo.removeTest(t.id)
                                state.commit()
                                state.toast("已删除用例，点顶栏「撤销」可恢复")
                            }.padding(3.dp)
                        )
                    }
                    Spacer(Modifier.height(5.dp))
                    InlineField(
                        value = code,
                        onValueChange = { code = it; state.repo.updateTest(t.id, code = it) },
                        placeholder = "断言代码",
                        mono = true,
                        singleLine = false,
                        minLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                        onEditingFinished = { state.repo.endParamEdit() }
                    )
                    Spacer(Modifier.height(5.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SmallButton("运行此用例") { state.runTests(listOf(t.id)) }
                    }
                    result?.takeIf { !it.ok && it.error.isNotEmpty() }?.let {
                        Text(
                            it.error, fontSize = 10.5.sp, color = P.err,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
            }
        }

        if (state.testSummary.isNotEmpty()) {
            Text(
                state.testSummary,
                fontSize = 11.sp,
                color = when {
                    state.testSummary.startsWith("运行") -> P.textDim
                    state.testResults.all { it.ok } -> P.ok
                    else -> P.err
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
    }
}

@Composable
fun DiagPane(state: StudioState, modifier: Modifier = Modifier, beginner: Boolean = false) {
    val issues = state.issues
    val summary = remember(issues) { Diagnose.summarize(issues) }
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
                if (beginner) "脚本健康检查" else "静态诊断 + 运行后诊断",
                fontSize = 12.sp, fontWeight = FontWeight.Medium, color = P.textDim
            )
            Spacer(Modifier.weight(1f))
            Badge(
                if (summary.errors > 0) "${summary.errors} 错误 · ${summary.warns} 建议"
                else if (summary.warns > 0) "${summary.warns} 建议"
                else "健康",
                if (summary.errors > 0) BadgeKind.ERR else if (summary.warns > 0) BadgeKind.WARN else BadgeKind.OK
            )
        }
        DiagHealthSummaryCard(
            summary = summary,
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
                        title = "检查通过，暂未发现问题",
                        subtitle = if (beginner) {
                            "当前积木配置完整，可以直接点「运行」试试；修改积木后再回来检查一次即可。"
                        } else {
                            "静态检查未发现隐患。修改积木或运行后可随时回来复查。"
                        }
                    ) {
                        SmallButton("切到运行页", primary = true) { state.showPane(Pane.RUN) }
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
                items(count = shownIssues.size) { i ->
                    val issue = shownIssues[i]
                    DiagIssueCard(
                        issue = issue,
                        beginner = beginner,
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
private fun DiagHealthSummaryCard(
    summary: DiagSummary,
    onlyFixable: Boolean,
    onToggleFilter: (Boolean) -> Unit,
    onFixAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accentColor = when {
        summary.errors > 0 -> P.err
        summary.warns > 0 -> P.warn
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
                    if (summary.healthy) "✓ 通过 · 脚本状态良好" else "健康检查：${summary.headline}",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = P.text
                )
                Text(
                    when {
                        summary.fixable > 0 -> "共 ${summary.fixable} 项支持一键自动修好，修复前会自动保留撤销记录。"
                        summary.total > 0 -> "点击下方问题卡片的「定位积木 →」可直接跳到画布修改。"
                        else -> "未检测到阻断错误或隐患，可以放心运行。"
                    },
                    fontSize = 11.sp,
                    color = P.textDim
                )
            }
            if (summary.fixable > 0) {
                SmallButton(
                    label = "✨ 一键修复全部 (${summary.fixable})",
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
private fun DiagFilterChip(text: String, selected: Boolean, onClick: () -> Unit) {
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
private fun DiagIssueCard(
    issue: Issue,
    beginner: Boolean,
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
    val titleText = if (beginner) BeginnerCopy.issueTitle(issue.title) else issue.title
    val detailText = when {
        beginner -> BeginnerCopy.issueHint(issue.title, issue.plainReason.ifBlank { issue.hint })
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
                fontSize = 10.sp,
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
                    Text(issue.loc, fontSize = 10.sp, color = P.textDim.copy(alpha = 0.7f))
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
                    SmallButton("✨ ${fix.label}", primary = true, onClick = onQuickFix)
                }
            }
        }
    }
}

/** 分步搭建的全局状态条：不管当前在哪个阶段，都显示最近一次操作的结果。 */
@Composable
internal fun StepStatusBar(state: StudioState) {
    val text = state.stepStatus
    if (text.isBlank() && !state.stepBusy) return
    val shown = text.ifBlank { "正在处理…" }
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
        Text(shown, fontSize = 10.sp, color = color, modifier = Modifier.weight(1f))
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun DevicePane(state: StudioState, modifier: Modifier = Modifier) {
    val project = state.repo.current
    // 标签页放在 State 里：外面（「快速开始」首页）可以直接切到指定标签。
    // 快捷控制已整合到分步搭建浮窗与悬浮条中，旧的 "control" 入口自动回落到连接页。
    val tab = if (state.deviceTab == "control") "connect" else state.deviceTab
    val connected = state.deviceStatusLevel == "ok" || state.deviceInfo != null

    // 进入任一子页先自动探活：连上了就直接展示内容，不再让用户先看一条「未连接」横幅。
    // 顶栏左上角已经常驻连接状态，这里只负责「进来就能用」。
    LaunchedEffect(tab) {
        if (tab != "connect" && !connected) state.connectDevice()
    }

    // 分步搭建在嵌入模式下也用 LazyColumn 承载长列表，因此不能再套一层 verticalScroll
    // （嵌套滚动会让 LazyColumn 拿到无限高度）。其余子页保持原有滚动容器。
    val scrollState = rememberScrollState()
    Column(
        modifier
            .then(if (tab == "guide") Modifier else Modifier.verticalScroll(scrollState))
            .padding(10.dp)
    ) {
        // 按使用逻辑排序：连接 → 分步搭建 → 工具。
        SectionTabs(
            tabs = listOf(
                "connect" to "连接",
                "guide" to "分步搭建",
                "tools" to "工具"
            ),
            selected = tab,
            onSelect = { id ->
                // 「分步搭建」进入独立全屏页；其余子页保持原布局。
                if (id == "guide") state.enterStepFullscreen() else state.deviceTab = id
            }
        )
        Spacer(Modifier.height(10.dp))

        // 自动探活失败才提示，且只占一行；连接状态本身由顶栏负责，这里不重复占地方。
        if (tab != "connect" && !connected && state.deviceStatusLevel == "err") {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "真机未连上，内容不可用",
                    fontSize = 10.sp, color = P.warn, modifier = Modifier.weight(1f)
                )
                SmallButton("去连接", primary = true) { state.deviceTab = "connect" }
            }
        }

        when (tab) {
            "guide" -> {
                var guideControlOpen by remember { mutableStateOf(false) }
                var guideActionOpen by remember { mutableStateOf(false) }
                var guideRecordControl by remember { mutableStateOf(true) }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    Column(Modifier.fillMaxHeight().fillMaxWidth()) {
                        StepStageContent(
                            state = state,
                            connected = connected,
                            modifier = Modifier.weight(1f),
                            showInlineControls = false,
                            onEnterFullscreen = { state.enterStepFullscreen() },
                            onOpenControlOverlay = if (connected) {
                                { guideActionOpen = false; guideControlOpen = true }
                            } else null,
                            onOpenActionOverlay = {
                                guideControlOpen = false
                                guideActionOpen = true
                            }
                        )
                    }
                    if (guideControlOpen && connected) {
                        StepControlFloatingLayer(
                            state = state,
                            recordToScript = guideRecordControl,
                            onRecordToScriptChange = { guideRecordControl = it },
                            onDismiss = { guideControlOpen = false }
                        )
                    }
                    if (guideActionOpen) {
                        StepAddActionFloatingLayer(
                            state = state,
                            onDismiss = { guideActionOpen = false }
                        )
                    }
                }
            }
            "connect" -> {
            // AutoJs6 连接主卡：高频动作（选设备 → 连接 / 剪贴板导入）一眼直达，
            // 已连接后设备参数与插件清单默认折叠为一行紧凑摘要，让下方 ProxyPin 卡片一屏可见。
            var ajConfigOpen by remember(project.bridge.url) {
                mutableStateOf(!connected && (state.bridgeUrl.isBlank() || project.bridge.devices.isEmpty()))
            }
            var deviceDetailOpen by remember(state.deviceInfo) { mutableStateOf(false) }
            var ppCardOpen by remember { mutableStateOf(false) }
            var ppConfigOpen by remember { mutableStateOf(false) }

            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                StudioCard(contentPadding = PaddingValues(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("AutoJs6 真机", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = P.text, modifier = Modifier.weight(1f))
                        Badge(state.deviceStatusText.removePrefix("真机："), badgeKindOf(state.deviceStatusLevel))
                    }

                    // 已保存设备下拉
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        var expanded by remember { mutableStateOf(false) }
                        androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                    .background(P.codeBg)
                                    .border(1.dp, P.border, RoundedCornerShape(8.dp))
                                    .clickable { expanded = true }
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    project.bridge.devices.firstOrNull { it.url == project.bridge.url }?.let {
                                        val host = it.url.removePrefix("http://").removePrefix("https://").removeSuffix("/mcp")
                                        "${it.name} · $host"
                                    } ?: if (state.bridgeUrl.isNotBlank()) state.bridgeUrl.removePrefix("http://").removeSuffix("/mcp")
                                    else "选择已保存设备（${project.bridge.devices.size}）",
                                    fontSize = 12.sp, color = P.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                                )
                                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = P.textDim, modifier = Modifier.size(16.dp))
                            }
                            androidx.compose.material3.DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                if (project.bridge.devices.isEmpty()) {
                                    androidx.compose.material3.DropdownMenuItem(
                                        text = { Text("暂无已保存设备", fontSize = 12.sp, color = P.textDim) },
                                        onClick = { expanded = false }
                                    )
                                }
                                project.bridge.devices.forEach { d ->
                                    androidx.compose.material3.DropdownMenuItem(
                                        text = {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text("${d.name} · ${d.url}", fontSize = 12.sp, modifier = Modifier.weight(1f))
                                                Text(
                                                    "✕",
                                                    fontSize = 11.sp,
                                                    color = P.err.copy(alpha = 0.8f),
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(4.dp))
                                                        .clickable {
                                                            expanded = false
                                                            state.deleteSavedDevice(d.url)
                                                        }
                                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        },
                                        onClick = { expanded = false; state.switchDevice(d.url) }
                                    )
                                }
                            }
                        }
                    }

                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SmallButton("连接设备", primary = true) { state.connectDevice() }
                        if (!connected) {
                            SmallButton("从剪贴板导入 MCP 配置", primary = state.bridgeUrl.isBlank()) {
                                state.importMcpFromClipboard()
                            }
                        } else {
                            SmallButton("从剪贴板导入") { state.importMcpFromClipboard() }
                        }
                        SmallButton("Ping") { state.pingDevice() }
                        SmallButton("📱 手机脚本") { state.openDeviceScriptsDialog() }
                        if (state.onFloatingBarToggle != null) {
                            SmallButton(
                                if (state.floatingBarOn) "悬浮条 ✓" else "悬浮条",
                                primary = state.floatingBarOn
                            ) { state.setFloatingBar(!state.floatingBarOn) }
                        }
                    }

                    state.deviceInfo?.let { info ->
                        val summary = remember(info) { buildDeviceConnectSummary(info) }
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(P.codeBg)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { deviceDetailOpen = !deviceDetailOpen },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        summary.headline,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = P.text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        summary.subline,
                                        fontSize = 10.sp,
                                        color = if (info.accessibilityReady) P.textDim else P.warn,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    if (deviceDetailOpen) "收起详情" else "设备与插件详情",
                                    fontSize = 10.sp,
                                    color = P.accent
                                )
                                Icon(
                                    if (deviceDetailOpen) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                                    contentDescription = if (deviceDetailOpen) "收起详情" else "展开详情",
                                    tint = P.textDim,
                                    modifier = Modifier.size(16.dp)
                                )
                            }

                            if (!info.accessibilityReady) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        "无障碍未开启，控件选择器将不可用",
                                        fontSize = 10.sp,
                                        color = P.warn,
                                        modifier = Modifier.weight(1f)
                                    )
                                    SmallButton(
                                        if (state.accessibilityFixBusy) "开启中…" else "一键自动开启",
                                        primary = true,
                                        enabled = !state.accessibilityFixBusy
                                    ) { state.ensureDeviceAccessibility() }
                                }
                            }

                            if (deviceDetailOpen) {
                                Divider(Modifier.padding(vertical = 2.dp))
                                KV("型号", "${info.manufacturer.ifBlank { "-" }} ${info.model.ifBlank { "-" }}")
                                KV("系统", "Android ${info.androidRelease.ifBlank { "-" }} (API ${info.androidApi.ifBlank { "-" }})")
                                KV("无障碍", if (info.accessibilityReady) "已开启" else "未开启（找不到控件）")
                                if (info.batteryPercent.isNotBlank()) KV("电量", "${info.batteryPercent}%")
                                KV("AutoJs6", "${info.versionName.ifBlank { "-" }} (${info.versionCode.ifBlank { "-" }})")
                                if (info.plugins.isNotEmpty()) {
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        "插件状态（${summary.installedPlugins}/${summary.totalPlugins} 已就绪）：",
                                        fontSize = 9.5.sp,
                                        color = P.textDim
                                    )
                                    androidx.compose.foundation.layout.FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        verticalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        info.plugins.forEach { p ->
                                            val label = devicePluginLabel(p.id)
                                            Chip(
                                                text = if (p.available) "$label ✓" else "$label 未装",
                                                color = if (p.available) P.ok else P.textDim
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 折叠区：手动改地址/令牌、批量粘贴/文件导入、保存当前设备
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(P.panelAlt)
                            .clickable { ajConfigOpen = !ajConfigOpen }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "地址、令牌与导入设置",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = P.textDim,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            if (ajConfigOpen) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                            contentDescription = null,
                            tint = P.textDim,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    if (ajConfigOpen) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            InlineField(
                                state.bridgeUrl, { state.updateBridgeUrl(it) },
                                placeholder = "MCP 地址，如 http://手机IP:9637/mcp",
                                mono = true, modifier = Modifier.fillMaxWidth()
                            )

                            var showToken by remember { mutableStateOf(false) }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                InlineField(
                                    state.bridgeToken,
                                    { state.updateBridgeToken(it) },
                                    placeholder = "Bearer Token（没有就留空）",
                                    mono = true,
                                    visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                                    modifier = Modifier.weight(1f)
                                )
                                SmallButton(if (showToken) "隐藏" else "显示") { showToken = !showToken }
                            }

                            TinyToggle("在本机记住令牌与密钥（不写入项目文件）", state.rememberToken) {
                                state.changeRememberToken(it)
                            }

                            androidx.compose.foundation.layout.FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                SmallButton("保存为常用设备") { state.saveCurrentDevice() }
                                if (state.platformRef.supportsFileDialogs) SmallButton("从文件导入") { state.importMcpFromFile() }
                                SmallButton("复制全部配置") { state.exportMcpConfig() }
                            }

                            InlineField(
                                state.mcpImportText, { state.mcpImportText = it },
                                placeholder = "粘贴配置文本：mcpServers JSON / http://IP:9637/mcp 令牌 / IP",
                                mono = true, singleLine = false, minLines = 2, maxLines = 4,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (state.mcpImportText.isNotBlank()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SmallButton("解析并导入", primary = true) { state.importMcpFromText() }
                                    SmallButton("清空") { state.mcpImportText = "" }
                                }
                            }
                        }
                    }
                }

                // ---------- ProxyPin MCP（默认折叠，保持真机页清爽） ----------
                val currentPpLabel = project.bridge.proxyPinDevices.firstOrNull { it.url == state.proxyPinUrl }?.let {
                    val host = it.url.removePrefix("http://").removePrefix("https://").removeSuffix("/mcp")
                    "${it.name} · $host"
                } ?: state.proxyPinUrl.removePrefix("http://").removeSuffix("/mcp").ifBlank { "未配置" }

                CollapsibleCard(
                    title = "ProxyPin 抓包服务",
                    subtitle = currentPpLabel,
                    expanded = ppCardOpen,
                    onToggle = { ppCardOpen = !ppCardOpen },
                    badge = if (state.proxyPinTestStatus.isNotBlank()) {
                        {
                            Badge(
                                when (state.proxyPinTestLevel) {
                                    "ok" -> "已连接"
                                    "err" -> "未连通"
                                    "run" -> "连接中"
                                    else -> "未测试"
                                },
                                badgeKindOf(state.proxyPinTestLevel)
                            )
                        }
                    } else null
                ) {
                    // 已保存 ProxyPin 设备切换
                    var ppExpanded by remember { mutableStateOf(false) }
                    androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                .background(P.codeBg)
                                .border(1.dp, P.border, RoundedCornerShape(8.dp))
                                .clickable { ppExpanded = true }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                currentPpLabel,
                                fontSize = 12.sp, color = P.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                            )
                            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = P.textDim, modifier = Modifier.size(16.dp))
                        }
                        androidx.compose.material3.DropdownMenu(expanded = ppExpanded, onDismissRequest = { ppExpanded = false }) {
                            project.bridge.proxyPinDevices.forEach { d ->
                                androidx.compose.material3.DropdownMenuItem(
                                    text = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text("${d.name} · ${d.url}", fontSize = 12.sp, modifier = Modifier.weight(1f))
                                            Text(
                                                "✕",
                                                fontSize = 11.sp,
                                                color = P.err.copy(alpha = 0.8f),
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .clickable {
                                                        ppExpanded = false
                                                        state.deleteSavedProxyPinDevice(d.url)
                                                    }
                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    },
                                    onClick = { ppExpanded = false; state.switchProxyPinDevice(d.url) }
                                )
                            }
                        }
                    }

                    Text("抓包域名过滤（可选）", fontSize = 11.5.sp, color = P.textDim)
                    InlineField(
                        state.proxyPinDomainFilter, { state.updateProxyPinDomainFilter(it) },
                        placeholder = "例如 ms.jr.jd.com，留空抓全部",
                        mono = true, modifier = Modifier.fillMaxWidth()
                    )

                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SmallButton("测试连接", primary = true) { state.testProxyPinConnection() }
                        SmallButton("从剪贴板导入") { state.importProxyPinFromClipboard() }
                        SmallButton(if (ppConfigOpen) "收起详细配置" else "编辑地址/令牌") { ppConfigOpen = !ppConfigOpen }
                    }

                    if (state.proxyPinTestStatus.isNotBlank()) {
                        Text(
                            state.proxyPinTestStatus,
                            fontSize = 11.sp,
                            color = when (state.proxyPinTestLevel) {
                                "ok" -> P.ok
                                "err" -> P.err
                                "run" -> P.info
                                else -> P.textDim
                            }
                        )
                    }

                    if (state.trafficDomains.isNotEmpty()) {
                        Text("抓到的域名（点选过滤）：", fontSize = 11.sp, color = P.textDim)
                        androidx.compose.foundation.layout.FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            state.trafficDomains.forEach { d ->
                                SmallButton(d) { state.updateProxyPinDomainFilter(d) }
                            }
                        }
                    }

                    if (ppConfigOpen) {
                        Divider(Modifier.padding(vertical = 2.dp))
                        InlineField(
                            state.proxyPinUrl, { state.updateProxyPinUrl(it) },
                            placeholder = "http://127.0.0.1:9127/mcp",
                            mono = true, modifier = Modifier.fillMaxWidth()
                        )
                        var showProxyToken by remember { mutableStateOf(false) }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            InlineField(
                                state.proxyPinToken,
                                { state.updateProxyPinToken(it) },
                                placeholder = "ProxyPin 鉴权 Token",
                                mono = true,
                                visualTransformation = if (showProxyToken) VisualTransformation.None else PasswordVisualTransformation(),
                                modifier = Modifier.weight(1f)
                            )
                            SmallButton(if (showProxyToken) "隐藏" else "显示") { showProxyToken = !showProxyToken }
                        }
                        androidx.compose.foundation.layout.FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            SmallButton("保存当前") { state.saveCurrentProxyPinDevice() }
                            if (state.platformRef.supportsFileDialogs) SmallButton("从文件导入") { state.importProxyPinFromFile() }
                            SmallButton("复制全部配置") { state.exportProxyPinConfig() }
                        }
                        InlineField(
                            state.proxyPinImportText, { state.proxyPinImportText = it },
                            placeholder = "粘贴配置文本：mcpServers JSON / http://IP:9127/mcp 令牌",
                            mono = true, singleLine = false, minLines = 2, maxLines = 5,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (state.proxyPinImportText.isNotBlank()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SmallButton("解析并导入", primary = true) { state.importProxyPinFromText() }
                                SmallButton("清空") { state.proxyPinImportText = "" }
                            }
                        }
                    }
                }
            }
            }
                "tools" -> {
                    androidx.compose.runtime.LaunchedEffect(Unit) { state.loadToolModules() }
                    // 已连接就自动拉工具清单：不用再点一次「工具清单」才看到列表。
                    androidx.compose.runtime.LaunchedEffect(connected) {
                        if (connected && state.deviceToolNames.isEmpty() && !state.deviceToolRunning) {
                            state.listDeviceTools()
                        }
                    }
                    var rawJsonOpen by remember(state.deviceToolNameDraft) { mutableStateOf(false) }
                    Spacer(Modifier.height(2.dp))
                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SmallButton(if (state.deviceToolRunning) "加载中…" else "刷新工具", primary = state.deviceToolNames.isEmpty()) { state.listDeviceTools() }
                        SmallButton("📱 手机脚本（拉取/写回）") { state.openDeviceScriptsDialog() }
                    }
                    // 合并为单行简明状态；仅在异常时才额外显示警告，去掉冗余重复的绿色提示。
                    if (state.deviceToolNames.isNotEmpty() || state.proxyPinToolNames.isNotEmpty()) {
                        val summary = buildList {
                            if (state.deviceToolNames.isNotEmpty()) add("AutoJs6 ${state.deviceToolNames.size} 项")
                            if (state.proxyPinToolNames.isNotEmpty()) add("ProxyPin ${state.proxyPinToolNames.size} 项")
                        }.joinToString(" · ")
                        Text("✓ 已就绪：$summary", fontSize = 10.sp, color = P.ok, modifier = Modifier.padding(top = 4.dp))
                    }
                    if (state.proxyPinTestLevel == "err" && state.proxyPinTestStatus.isNotBlank()) {
                        Text("ProxyPin：${state.proxyPinTestStatus}", fontSize = 9.5.sp, color = P.warn)
                    } else if (state.proxyPinToolsError.isNotBlank()) {
                        Text("ProxyPin：${state.proxyPinToolsError}", fontSize = 9.5.sp, color = P.warn)
                    }
                    if (state.deviceToolsText.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(state.deviceToolsText, fontSize = 9.5.sp, color = P.textDim)
                    }
                    if (state.deviceToolNames.isEmpty() && state.proxyPinToolNames.isEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        EmptyStateCard(
                            title = "还没有工具列表",
                            subtitle = if (connected) {
                                "点击「刷新工具」即可拉取真机 AutoJs6 与 ProxyPin 的可用工具。"
                            } else {
                                "需先在「连接」页连上 AutoJs6 真机或 ProxyPin 抓包服务，才能使用真机工具。"
                            }
                        ) {
                            SmallButton(
                                if (state.deviceToolRunning) "加载中…" else "刷新工具",
                                primary = connected,
                                enabled = !state.deviceToolRunning
                            ) { state.listDeviceTools() }
                            if (!connected) {
                                SmallButton("去连接真机", primary = true) { state.deviceTab = "connect" }
                            }
                        }
                    }
                    if (state.deviceToolNames.isNotEmpty() || state.proxyPinToolNames.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        // 傻瓜式一键常用快捷区：窄屏下保持分组整齐、按钮紧凑直达。
                        StudioCard(contentPadding = PaddingValues(10.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("⚡ 一键常用", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = P.text, modifier = Modifier.weight(1f))
                                Text("点按直接执行", fontSize = 9.5.sp, color = P.textDim)
                            }
                            if (state.deviceToolNames.isNotEmpty()) {
                                Text("AutoJs6 真机", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = P.textDim)
                                androidx.compose.foundation.layout.FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    SmallButton("当前窗口", enabled = !state.deviceToolRunning) {
                                        state.runQuickMcpTool("autojs", "ui_current_window")
                                    }
                                    SmallButton("读界面树", enabled = !state.deviceToolRunning) {
                                        state.runQuickMcpTool("autojs", "ui_dump", buildJsonObject {
                                            put("maxNodes", 120)
                                            put("visibleOnly", true)
                                        })
                                    }
                                    SmallButton("读剪贴板", enabled = !state.deviceToolRunning) {
                                        state.runQuickMcpTool("autojs", "clipboard_get")
                                    }
                                    SmallButton("设备信息", enabled = !state.deviceToolRunning) {
                                        state.runQuickMcpTool("autojs", "device_info")
                                    }
                                    SmallButton("运行脚本", enabled = !state.deviceToolRunning) {
                                        state.runQuickMcpTool("autojs", "script_list")
                                    }
                                    SmallButton("看日志", enabled = !state.deviceToolRunning) {
                                        state.runQuickMcpTool("autojs", "console_tail", buildJsonObject { put("lines", 30) })
                                    }
                                    SmallButton("OCR 识屏", enabled = !state.deviceToolRunning) {
                                        state.runQuickMcpTool("autojs", "ocr_recognize", buildJsonObject { put("image", "screen") })
                                    }
                                    SmallButton("停全部脚本", enabled = !state.deviceToolRunning) {
                                        state.runQuickMcpTool("autojs", "script_stop_all")
                                    }
                                }
                            }
                            if (state.proxyPinToolNames.isNotEmpty() || state.proxyPinUrl.isNotBlank()) {
                                if (state.deviceToolNames.isNotEmpty()) Divider(Modifier.padding(vertical = 2.dp))
                                Text("ProxyPin 抓包", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = P.textDim)
                                androidx.compose.foundation.layout.FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    SmallButton("🔍 一键抓深链", primary = true, enabled = !state.stepDeepLinkBusy) {
                                        state.showPane(Pane.AI)
                                        state.mobileSheet = MobileSheet.PANE
                                        state.stepperFetchDeepLinksFromProxyPin()
                                    }
                                    SmallButton("最近20条流量", enabled = !state.deviceToolRunning) {
                                        state.runQuickMcpTool("proxypin", "list_flows", buildJsonObject { put("limit", 20) })
                                    }
                                    SmallButton("代理状态", enabled = !state.deviceToolRunning) {
                                        state.runQuickMcpTool("proxypin", "get_proxy_status")
                                    }
                                    SmallButton("历史会话", enabled = !state.deviceToolRunning) {
                                        state.runQuickMcpTool("proxypin", "list_histories")
                                    }
                                    SmallButton("证书状态", enabled = !state.deviceToolRunning) {
                                        state.runQuickMcpTool("proxypin", "get_certificate_status")
                                    }
                                }
                            }
                        }

                        if (state.deviceToolResult.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    "执行结果 · ${com.autojs6.studio.bridge.McpToolLabels.name(state.deviceToolNameDraft)}",
                                    fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = P.text, modifier = Modifier.weight(1f),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                SmallButton("复制") {
                                    state.platformRef.copyToClipboard(state.deviceToolResult)
                                    state.toast("已复制结果")
                                }
                                SmallButton("清空") { state.deviceToolResult = "" }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                state.deviceToolResult,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = P.text,
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(P.codeBg).padding(8.dp)
                            )
                        }

                        Spacer(Modifier.height(10.dp))
                        Text("全部工具（无必填参数可直接点右侧 ▶ 立即运行）", fontSize = 10.5.sp, fontWeight = FontWeight.Medium, color = P.textDim)
                        Spacer(Modifier.height(4.dp))
            ToolPickerCards(state)
            run {
                val tool = state.deviceToolNameDraft
                val td = com.autojs6.studio.bridge.McpToolLabels.desc(tool, state.currentToolDescription(tool))
                if (td.isNotBlank()) Text("说明：$td", fontSize = 9.5.sp, color = P.info, modifier = Modifier.padding(top = 4.dp))
            }
            Spacer(Modifier.height(4.dp))
            val params = state.toolParamsFor(state.deviceToolNameDraft)
            if (params.isNotEmpty()) {
                Text("已自动预填推荐参数，直接点执行即可（需要时可点 ▾ 切换）：", fontSize = 9.5.sp, color = P.textDim)
                params.forEach { p ->
                    val cur = state.deviceToolParamValues[p.name].orEmpty()
                    Text(
                        com.autojs6.studio.bridge.McpToolLabels.paramLabel(p.name) +
                            (if (p.required) " *" else "") +
                            (if (p.type != "string") " · ${p.type}" else ""),
                        fontSize = 10.sp, color = P.text
                    )
                    EditableDropdownField(
                        value = cur,
                        onValueChange = { v ->
                            state.setToolParam(p.name, v)
                            state.rememberToolParamValue(state.deviceToolNameDraft, p, v)
                        },
                        items = state.toolParamPresets(state.deviceToolNameDraft, p),
                        placeholder = "输入或点「预置」选择",
                        mono = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    run {
                        val pdesc = com.autojs6.studio.bridge.McpToolLabels.paramDesc(p.name, p.desc)
                        if (pdesc.isNotBlank()) Text(pdesc, fontSize = 9.sp, color = P.textDim)
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallButton(if (state.deviceToolRunning) "执行中…" else "▶ 执行工具", primary = true) {
                        if (!state.deviceToolRunning) state.runDeviceToolFromForm(state.deviceToolNameDraft)
                    }
                    SmallButton("清空参数") { params.forEach { state.setToolParam(it.name, "") } }
                }
            } else if (state.deviceToolNameDraft.isNotBlank()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    SmallButton(if (state.deviceToolRunning) "执行中…" else "▶ 立即运行（无需参数）", primary = true) {
                        if (!state.deviceToolRunning) state.runDeviceTool(state.deviceToolNameDraft, state.deviceToolArgsDraft)
                    }
                    SmallButton(if (rawJsonOpen) "收起 JSON" else "高级 JSON ▾") { rawJsonOpen = !rawJsonOpen }
                }
                if (rawJsonOpen) {
                    Spacer(Modifier.height(4.dp))
                    InlineField(
                        state.deviceToolArgsDraft,
                        { state.deviceToolArgsDraft = it },
                        placeholder = "可选 JSON 参数，例如 {\"lines\": 20}",
                        mono = true,
                        singleLine = false,
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            ToolModulesSection(state)
        }
            }


        }
    }
}

/** 分步搭建浮窗层：半透明遮罩 + 居中悬浮控制卡片，不挤占底层布局范围窗口，操作完成后自动收回。 */
@Composable
internal fun StepControlFloatingLayer(
    state: StudioState,
    recordToScript: Boolean,
    onRecordToScriptChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    topOffsetDp: Int = 56
) {
    val dismissInteraction = remember { MutableInteractionSource() }
    val cardInteraction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .fillMaxWidth()
            .fillMaxHeight()
            .background(Color.Black.copy(alpha = 0.28f))
            .clickable(
                interactionSource = dismissInteraction,
                indication = null,
                onClick = onDismiss
            ),
        contentAlignment = Alignment.TopCenter
    ) {
        Box(
            Modifier
                .padding(top = topOffsetDp.dp, start = 12.dp, end = 12.dp, bottom = 12.dp)
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .clickable(
                    interactionSource = cardInteraction,
                    indication = null,
                    onClick = {}
                )
        ) {
            StepControlOverlayCard(
                state = state,
                recordToScript = recordToScript,
                onRecordToScriptChange = onRecordToScriptChange,
                onDismiss = onDismiss
            )
        }
    }
}

/** 分步搭建真机控制浮窗卡片：点击控制动作后执行、默认记入脚本、并立即收回浮窗。 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun StepControlOverlayCard(
    state: StudioState,
    recordToScript: Boolean,
    onRecordToScriptChange: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val active = state.quickControlBusy
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = P.card),
        elevation = CardDefaults.cardElevation(defaultElevation = 10.dp),
        border = BorderStroke(1.dp, P.accent.copy(alpha = 0.35f))
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text("真机控制", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = P.text)
                    Text(
                        state.quickControlForeground.ifBlank { "执行动作后自动收回并刷新布局范围" },
                        fontSize = 10.sp,
                        color = P.textDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                SmallButton(if (active) "处理中…" else "刷新", enabled = !active) {
                    state.refreshQuickControlForeground()
                }
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(P.panelAlt)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "关闭浮窗",
                        tint = P.textDim,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(P.panelAlt)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TinyToggle("动作记入脚本", recordToScript, onRecordToScriptChange)
                Spacer(Modifier.weight(1f))
                Text(
                    "已录 ${state.stepEntries.size} 步 · 操作后自动收回",
                    fontSize = 9.5.sp,
                    color = P.textDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SmallButton("← 返回", primary = true, enabled = !active) {
                    state.quickRecentsOpen = false
                    state.stepperQuickPressKey("back", "按返回键", recordToScript)
                    onDismiss()
                }
                SmallButton("⌂ 主页", enabled = !active) {
                    state.quickRecentsOpen = false
                    state.stepperQuickPressKey("home", "回到桌面", recordToScript)
                    onDismiss()
                }
                SmallButton(if (state.quickRecentsOpen) "▣ 最近任务 ✓" else "▣ 最近任务", enabled = !active) {
                    state.openQuickRecents()
                }
                SmallButton("⌄ 下滑", enabled = !active) {
                    state.stepperQuickScroll(true, "页面下滑", recordToScript)
                    onDismiss()
                }
                SmallButton("⌃ 上滑", enabled = !active) {
                    state.stepperQuickScroll(false, "页面上滑", recordToScript)
                    onDismiss()
                }
                SmallButton("通知", enabled = !active) {
                    state.stepperQuickPressKey("notifications", "打开通知栏", recordToScript)
                    onDismiss()
                }
                SmallButton(if (state.floatingBarOn) "悬浮条 ✓" else "悬浮条") {
                    state.setFloatingBar(!state.floatingBarOn)
                    onDismiss()
                }
            }

            // 最近任务面板打开后：左右滑动选卡片，点名称直接切回该应用并自动收回浮窗。
            if (state.quickRecentsOpen) {
                androidx.compose.foundation.layout.FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    SmallButton("◀ 上一屏", enabled = !active) { state.scrollQuickRecents("left") }
                    SmallButton("▶ 下一屏", enabled = !active) { state.scrollQuickRecents("right") }
                    state.quickRecentTasks.forEach { title ->
                        SmallButton(title, enabled = !active) {
                            state.stepperPickQuickRecentTask(title, recordToScript)
                            onDismiss()
                        }
                    }
                }
                if (state.quickRecentTasks.isEmpty()) {
                    Text("没读到任务卡片：点「◀」「▶」滑动后再试，或直接在屏幕上选择。", fontSize = 9.sp, color = P.warn)
                }
            }

            if (state.quickControlStatus.isNotBlank()) {
                Text(
                    state.quickControlStatus,
                    fontSize = 9.5.sp,
                    color = if (state.quickControlStatus.contains("失败")) P.warn else P.info,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** 分步搭建页内联手势条（兼容保留）。 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun InlineStepControlStrip(state: StudioState) {
    StepControlOverlayCard(
        state = state,
        recordToScript = true,
        onRecordToScriptChange = {},
        onDismiss = {}
    )
}

/** 分步搭建「添加动作」浮窗层：在选择节点过程中随时呼出，插入动作后自动收回继续选节点。 */
@Composable
internal fun StepAddActionFloatingLayer(
    state: StudioState,
    onDismiss: () -> Unit,
    topOffsetDp: Int = 56
) {
    val dismissInteraction = remember { MutableInteractionSource() }
    val cardInteraction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .fillMaxWidth()
            .fillMaxHeight()
            .background(Color.Black.copy(alpha = 0.28f))
            .clickable(
                interactionSource = dismissInteraction,
                indication = null,
                onClick = onDismiss
            ),
        contentAlignment = Alignment.TopCenter
    ) {
        Box(
            Modifier
                .padding(top = topOffsetDp.dp, start = 12.dp, end = 12.dp, bottom = 12.dp)
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .clickable(
                    interactionSource = cardInteraction,
                    indication = null,
                    onClick = {}
                )
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = P.card),
                elevation = CardDefaults.cardElevation(defaultElevation = 10.dp),
                border = BorderStroke(1.dp, P.accent.copy(alpha = 0.35f))
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("添加动作到脚本", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = P.text)
                            Text(
                                "已录 ${state.stepEntries.size} 步 · 插入后自动收回，继续选节点",
                                fontSize = 10.sp,
                                color = P.textDim,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Box(
                            Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(P.panelAlt)
                                .clickable(onClick = onDismiss),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "关闭浮窗",
                                tint = P.textDim,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                    StepActionPanelContent(
                        state = state,
                        defaultCatalogExpanded = false,
                        catalogMaxHeightDp = 240,
                        onActionInserted = onDismiss
                    )
                }
            }
        }
    }
}

/**
 * 统一优化后的「添加动作」面板（浮窗与阶段 4 共用）：
 *  1) 原地等待：秒选胶囊（1/3/5/10/15s）+ 自定义秒数，一步插入，无需二级弹窗；
 *  2) 高频护栏动作：检测弹窗并关闭 / 等倒计时归零 / 防跳出拉回 App（与下方积木库彻底去重）；
 *  3) 更多积木：内置搜索 + 按需展开，自动剔除重复项与脚本脚手架积木，一步插入。
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun StepActionPanelContent(
    state: StudioState,
    defaultCatalogExpanded: Boolean = false,
    catalogMaxHeightDp: Int = 300,
    onActionInserted: (() -> Unit)? = null
) {
    var customSec by remember { mutableStateOf("3") }
    var catalogExpanded by remember { mutableStateOf(defaultCatalogExpanded) }
    var catalogQuery by remember { mutableStateOf("") }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // 1. 原地等待（常用秒选 + 自定义）
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(P.panelAlt)
                .padding(9.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("原地等待", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = P.text)
                Text("等动画/页面加载（替代 sleep 积木）", fontSize = 9.5.sp, color = P.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(1, 3, 5, 10, 15).forEach { sec ->
                    SmallButton("${sec}秒", primary = sec == 3, enabled = !state.stepBusy) {
                        state.stepperInsertWaitSeconds(sec)
                        onActionInserted?.invoke()
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                InlineField(
                    value = customSec,
                    onValueChange = { v -> customSec = v.filter { it.isDigit() }.take(3) },
                    placeholder = "自定义秒数（1-600）",
                    mono = true,
                    modifier = Modifier.weight(1f)
                )
                SmallButton("插入等待", enabled = !state.stepBusy) {
                    state.stepperInsertWaitSeconds(customSec.toIntOrNull() ?: 3)
                    onActionInserted?.invoke()
                }
            }
        }

        // 2. 高频护栏动作（直接对应 kitGuard / kitWaitCountdown / kitEnsureForeground，下方积木库已去重）
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("常用护栏动作（点一下即插入）", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = P.textDim)
            val quickTemplates = com.autojs6.studio.step.StepTemplates.menu.filter { it.id != "wait" }
            quickTemplates.forEach { action ->
                val shortTitle = when (action.id) {
                    "closeDialogs" -> "检测弹窗并关闭"
                    "waitCountdown" -> "等倒计时归零（+2s）"
                    "ensureForeground" -> "防跳出并拉回 App"
                    else -> action.title
                }
                val blockHint = when (action.id) {
                    "closeDialogs" -> "kitGuard"
                    "waitCountdown" -> "kitWaitCountdown"
                    "ensureForeground" -> "kitEnsureForeground"
                    else -> action.id
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(9.dp),
                    color = P.panelAlt,
                    border = BorderStroke(1.dp, P.borderSoft)
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !state.stepBusy) {
                                state.stepperInsertTemplate(action)
                                onActionInserted?.invoke()
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(shortTitle, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = P.text)
                            Text(action.desc, fontSize = 9.5.sp, color = P.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(
                            blockHint,
                            fontSize = 9.sp,
                            fontFamily = FontFamily.Monospace,
                            color = P.accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(P.accent.copy(alpha = 0.1f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }

        // 3. 更多积木（内置搜索与展开，已去重且滤除脚手架积木，告别二级套娃弹窗）
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(P.panelAlt)
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { catalogExpanded = !catalogExpanded }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    "更多积木（已去重、过滤脚手架）",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = P.text,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    if (catalogExpanded) "▴ 收起" else "▾ 展开选择",
                    fontSize = 10.sp,
                    color = P.accent
                )
            }
            if (catalogExpanded) {
                SearchField(catalogQuery, { catalogQuery = it }, "搜索积木（如：截图、OCR、滑动、日志…）", Modifier.fillMaxWidth())
                val groups = remember(catalogQuery) { stepCatalogBlocksForPicker(catalogQuery) }
                if (groups.isEmpty()) {
                    Text("没有匹配的积木", fontSize = 10.5.sp, color = P.textDim, modifier = Modifier.padding(vertical = 8.dp))
                } else {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = catalogMaxHeightDp.dp)) {
                        groups.forEach { (cat, defs) ->
                            item(key = "act_cat_${cat.id}") {
                                Text(
                                    cat.name,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = P.accent,
                                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp)
                                )
                            }
                            items(defs, key = { "act_blk_${it.type}" }) { d ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable(enabled = !state.stepBusy) {
                                            state.stepperInsertBlock(d.type)
                                            onActionInserted?.invoke()
                                        }
                                        .padding(horizontal = 8.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        Catalog.cleanName(d),
                                        fontSize = 11.5.sp,
                                        color = P.text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        d.type,
                                        fontSize = 9.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = P.textDim
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 已连接真机的日常操作面板：所有动作均走 AutoJs6 MCP，不依赖坐标脚本。 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun DeviceQuickControlPane(state: StudioState) {
    val active = state.quickControlBusy
    val foreground = state.quickControlForeground
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = P.card),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            border = BorderStroke(1.dp, P.borderSoft)
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("当前设备前台", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = P.text)
                        Text(
                            foreground.ifBlank { "尚未读取；点击刷新确认当前前台 App" },
                            fontSize = 11.sp, color = P.textDim, maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                    }
                    SmallButton(if (active) "处理中…" else "刷新") {
                        if (!active) state.refreshQuickControlForeground()
                    }
                }
                if (state.quickControlStatus.isNotBlank()) {
                    Text(state.quickControlStatus, fontSize = 11.sp, color = if (state.quickControlStatus.contains("失败")) P.warn else P.info)
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = P.card),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            border = BorderStroke(1.dp, P.borderSoft)
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("常用按键与手势", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = P.text)
                Text("通过 AutoJs6 MCP 控制真机，执行后自动刷新前台应用。", fontSize = 11.sp, color = P.textDim)
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SmallButton("返回", primary = true) { if (!active) state.quickPressKey("back", "返回") }
                    SmallButton("主页") { if (!active) state.quickPressKey("home", "主页") }
                    SmallButton("最近任务") { if (!active) state.quickPressKey("recents", "最近任务") }
                    SmallButton("页面下滑") { if (!active) state.quickScroll(true, "页面下滑") }
                    SmallButton("页面上滑") { if (!active) state.quickScroll(false, "页面上滑") }
                    SmallButton("通知栏") { if (!active) state.quickPressKey("notifications", "打开通知栏") }
                    SmallButton(if (state.floatingBarOn) "关闭悬浮条" else "开启悬浮条") {
                        state.setFloatingBar(!state.floatingBarOn)
                    }
                }
                if (state.floatingBarStatus.isNotBlank()) {
                    Text(
                        state.floatingBarStatus, fontSize = 11.sp,
                        color = if (state.floatingBarStatus.contains("失败") || state.floatingBarStatus.contains("需要")) P.warn else P.info
                    )
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = P.card),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            border = BorderStroke(1.dp, P.borderSoft)
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("切换已打开应用", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = P.text)
                        Text("打开系统最近任务面板并选择要切回的 App。", fontSize = 11.sp, color = P.textDim)
                    }
                    SmallButton(if (active) "处理中…" else if (state.quickRecentsOpen) "重新读取" else "读取任务", primary = true) {
                        if (!active) state.openQuickRecents()
                    }
                }
                if (state.quickRecentsOpen) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallButton("上一屏") { if (!active) state.scrollQuickRecents("left") }
                        SmallButton("下一屏") { if (!active) state.scrollQuickRecents("right") }
                    }
                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        state.quickRecentTasks.forEach { title ->
                            SmallButton(title) { if (!active) state.pickQuickRecentTask(title) }
                        }
                    }
                    if (state.quickRecentTasks.isEmpty()) {
                        Text("未读到任务卡片，可滑动后再试。", fontSize = 11.sp, color = P.warn)
                    }
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun HelpPane(
    modifier: Modifier = Modifier,
    beginner: Boolean = false,
    state: StudioState? = null,
    onGuide: () -> Unit = {},
    onTemplates: () -> Unit = {}
) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (beginner) {
            StudioCard {
                HelpSection("三步做出第一个脚本")
                HelpItem("1. 点顶栏「⋯」→「模板库」，选一个最接近你想法的现成脚本。")
                HelpItem("2. 点蓝色「▶ 运行」，在内置模拟手机里看效果——不会碰你真实的手机。")
                HelpItem("3. 想改成你自己的：点画布上的积木卡片，把里面的文字改成屏幕上真实看到的字。")
                Spacer(Modifier.height(4.dp))
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SmallButton("5 步图文教程", primary = true) { onGuide() }
                    SmallButton("打开模板库") { onTemplates() }
                }
            }

            StudioCard {
                HelpSection("积木与找控件小贴士")
                HelpItem("积木 = 一个个动作。宽屏在左侧、手机在右下角「+ 添加积木」，点一下加到画布。")
                HelpItem("「点击控件 立即领取」= 找到屏幕上写着「立即领取」的按钮并点它。")
                HelpItem("连着手机时，点积木上的「拾取」可直接从屏幕上点选控件，不用自己打字。")
                HelpItem("跑不通时点「检查问题」或看日志最后一行，常见原因是字写错或没等加载完。")
            }

            Text(
                "想查看代码、连接真机、录制操作？点顶栏「⋯」→「切换到完整模式」。",
                fontSize = 11.sp, color = P.textDim,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            return@Column
        }

        StudioCard {
            HelpSection("快速上手")
            HelpItem("1. 点积木（宽屏在左侧、手机在右下角）追加到画布；选中积木可在「代码」页高亮对应行。")
            HelpItem("2. 点「运行」默认在内置模拟手机执行；切换「发送到真机」则调用 AutoJs6。")
            HelpItem("3. 积木参数旁的「拾取」可从真机界面树点选控件，验唯一后写回选择器或坐标。")
            HelpItem("4. 「⋯」→「选择器体检」(F8) 批量校验选择器；「真机操作录制」(F9) 把点击转成积木。")
            Spacer(Modifier.height(2.dp))
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SmallButton("5 步图文教程") { onGuide() }
                SmallButton("打开模板库") { onTemplates() }
            }
        }

        StudioCard {
            HelpSection("快捷键")
            HelpItem("F5 运行 · Shift+F5 停止 · F6 测试 · F7 诊断 · F8 体检 · F9 录制")
            HelpItem("Ctrl+S 保存 · Ctrl+Z 撤销 · Ctrl+E 导出 JS · Ctrl+K 搜索积木")
            HelpItem("Delete 删除选中积木 · Esc 关闭面板/取消选中")
        }

        var boundaryOpen by remember { mutableStateOf(false) }
        CollapsibleCard(
            title = "模拟器边界与真机录制说明",
            subtitle = "Rhino 模拟引擎差异与无障碍监听限制",
            expanded = boundaryOpen,
            onToggle = { boundaryOpen = !boundaryOpen }
        ) {
            HelpItem("内置模拟器用 Rhino 执行脚本，覆盖常用 API；H5 渲染时机、厂商弹窗等需在真机验证。")
            HelpItem("生成的是标准 AutoJs6（Rhino）脚本，可直接导出并导入 AutoJs6 运行。")
            HelpItem("真机录制期间脚本常驻触摸监听时 MCP 暂不应答：操作完请在手机停止脚本再点「读取并生成」。")
            HelpItem("部分机型不向无障碍服务分发触摸事件，若录不到请改用「拾取」或「导入 JS 脚本」。")
        }

        if (state != null) {
            StudioCard {
                HelpSection("AutoJs6 6.8+ 离线文档速查（MCP Resource）")
                HelpItem("官方 6.8.1 已归档，文档主站：https://supermonster003.github.io/AutoJs6-Documentation/")
                HelpItem("若手机已启用「离线文档」插件，可直接通过 autojs6://docs/{+path} 查询真机本地文档：")
                Spacer(Modifier.height(4.dp))
                InlineField(
                    value = state.deviceDocsQuery,
                    onValueChange = { state.deviceDocsQuery = it },
                    placeholder = "模块路径，如 uiSelectorType / image / ocr / flow / pangu / yolo",
                    mono = true,
                    modifier = Modifier.fillMaxWidth()
                )
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SmallButton(if (state.deviceDocsLoading) "读取中…" else "查询文档", primary = true, enabled = !state.deviceDocsLoading) {
                        state.readDeviceDoc(state.deviceDocsQuery)
                    }
                    SmallButton("刷新索引", enabled = !state.deviceDocsLoading) {
                        state.loadDeviceDocsIndex()
                    }
                    if (state.deviceDocContent.isNotBlank()) {
                        SmallButton("复制正文") {
                            state.platformRef.copyToClipboard(state.deviceDocContent)
                            state.toast("已复制离线文档正文")
                        }
                    }
                }
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    listOf("uiSelectorType", "image", "ocr", "flow", "pangu", "yolo", "barcode", "upgradeTo68").forEach { topic ->
                        SmallButton(topic, enabled = !state.deviceDocsLoading) {
                            state.deviceDocsQuery = topic
                            state.readDeviceDoc(topic)
                        }
                    }
                }
                val indexedDocItems = remember(state.deviceDocsList) {
                    state.deviceDocsList
                        .filter { it.uri.startsWith("autojs6://docs/") && !it.uri.contains("{") }
                        .take(24)
                }
                if (indexedDocItems.isNotEmpty()) {
                    Text("真机离线文档索引（前 ${indexedDocItems.size} 项，点选即查）：", fontSize = 10.5.sp, color = P.textDim)
                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        indexedDocItems.forEach { item ->
                            val shortLabel = item.uri.removePrefix("autojs6://docs/").removeSuffix(".html").removeSuffix(".md")
                            SmallButton(shortLabel, enabled = !state.deviceDocsLoading) {
                                state.deviceDocsQuery = shortLabel
                                state.readDeviceDoc(item.uri)
                            }
                        }
                    }
                }
                if (state.deviceDocStatus.isNotBlank()) {
                    val isErr = state.deviceDocStatus.contains("失败") || state.deviceDocStatus.contains("未暴露") || state.deviceDocStatus.contains("为空")
                    Text(
                        state.deviceDocStatus,
                        fontSize = 10.5.sp,
                        color = when {
                            state.deviceDocStatus.startsWith("✓") -> P.ok
                            isErr -> P.warn
                            else -> P.info
                        }
                    )
                }
                if (state.deviceDocContent.isNotBlank()) {
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(
                            state.deviceDocContent,
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            color = P.text,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 360.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(P.codeBg)
                                .verticalScroll(rememberScrollState())
                                .padding(10.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * 设备工作区脚本浏览器弹窗：
 *  - 读取真机 AutoJs6 工作区 `.js` 文件（files_list）；
 *  - 一键拉取并走 Rhino AST 转成可视化积木/模块（files_read + ScriptImporter）；
 *  - 一键在手机端运行（script_run_file），或把当前画布生成脚本写回手机（files_write）。
 */
@Composable
fun DeviceScriptsDialog(state: StudioState) {
    var searchQuery by remember { mutableStateOf("") }
    var scopeFilter by remember { mutableStateOf(DeviceScriptScopeFilter.ALL) }
    val counts = remember(state.deviceScripts) { countDeviceScriptScopes(state.deviceScripts) }
    val filteredScripts = remember(state.deviceScripts, searchQuery, scopeFilter) {
        filterDeviceScriptsForDialog(state.deviceScripts, searchQuery, scopeFilter)
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { state.closeDeviceScriptsDialog() },
        containerColor = P.card,
        title = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("📱 手机脚本工作区", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = P.text, modifier = Modifier.weight(1f))
                if (counts.total > 0) {
                    Badge("${filteredScripts.size}/${counts.total}", BadgeKind.IDLE)
                }
            }
        },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallButton(if (state.deviceScriptsLoading) "读取中…" else "刷新列表", enabled = !state.deviceScriptsLoading) {
                        state.refreshDeviceScripts()
                    }
                    Text(
                        state.deviceScriptsStatus.ifBlank { "将手机 .js 拉取转为积木，或把当前脚本推送到手机" },
                        fontSize = 10.sp,
                        color = when {
                            state.deviceScriptsStatus.startsWith("✓") -> P.ok
                            state.deviceScriptsStatus.contains("失败") || state.deviceScriptsStatus.contains("拦截") || state.deviceScriptsStatus.contains("无效") -> P.warn
                            else -> P.textDim
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }

                // 推送当前画布到手机
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    InlineField(
                        value = state.devicePushPath,
                        onValueChange = { state.devicePushPath = it },
                        placeholder = "保存到手机路径，如 my_task.js",
                        mono = true,
                        modifier = Modifier.weight(1f)
                    )
                    SmallButton("推送保存", primary = true, enabled = !state.deviceScriptsLoading) {
                        state.pushCurrentProjectToDevice(state.devicePushPath)
                    }
                }

                if (state.deviceScripts.isNotEmpty()) {
                    SearchField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = "按脚本名或路径筛选…",
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        DeviceScriptScopePill("全部 (${counts.total})", scopeFilter == DeviceScriptScopeFilter.ALL) {
                            scopeFilter = DeviceScriptScopeFilter.ALL
                        }
                        DeviceScriptScopePill("根目录 (${counts.root})", scopeFilter == DeviceScriptScopeFilter.ROOT) {
                            scopeFilter = DeviceScriptScopeFilter.ROOT
                        }
                        DeviceScriptScopePill("子目录 (${counts.subdir})", scopeFilter == DeviceScriptScopeFilter.SUBDIR) {
                            scopeFilter = DeviceScriptScopeFilter.SUBDIR
                        }
                    }
                }

                Divider()
                if (state.deviceScripts.isEmpty()) {
                    EmptyHint(if (state.deviceScriptsLoading) "正在扫描手机工作区…" else "未读到 .js 脚本文件；先点上方「刷新列表」或直接推送当前脚本。")
                } else if (filteredScripts.isEmpty()) {
                    EmptyHint("没有匹配当前筛选条件的 .js 脚本")
                } else {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 290.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(filteredScripts, key = { it.path }) { item ->
                            val isRoot = !item.path.contains('/')
                            val dirLabel = scriptDirectoryLabel(item.path)
                            val sizeLabel = formatScriptSize(item.size)
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(P.panelAlt)
                                    .padding(horizontal = 9.dp, vertical = 7.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        item.name,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = P.text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (sizeLabel.isNotEmpty()) {
                                        Text(
                                            sizeLabel,
                                            fontSize = 9.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = P.textDim
                                        )
                                    }
                                    Chip(
                                        text = if (isRoot) "根目录" else "📁 $dirLabel",
                                        color = if (isRoot) P.accent else P.textDim
                                    )
                                }
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        item.path,
                                        fontSize = 9.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = P.textDim,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    SmallButton("转积木", primary = true, enabled = !state.deviceScriptsLoading) {
                                        state.importDeviceScript(item.path)
                                    }
                                    SmallButton("分步编辑", enabled = !state.deviceScriptsLoading) {
                                        state.importDeviceScriptToStepper(item.path)
                                    }
                                    SmallButton("运行", enabled = !state.deviceScriptsLoading) {
                                        state.runDeviceScript(item.path)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Text(
                "关闭",
                fontSize = 12.5.sp,
                color = P.textDim,
                modifier = Modifier.clickable { state.closeDeviceScriptsDialog() }.padding(8.dp)
            )
        }
    )
}

@Composable
private fun DeviceScriptScopePill(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text = label,
        fontSize = 10.5.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = if (selected) P.onAccent else P.textDim,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) P.accent else P.panelAlt)
            .border(1.dp, if (selected) P.accent else P.borderSoft, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp)
    )
}

@Composable
private fun HelpSection(title: String) {
    Text(title, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = P.text, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
}

@Composable
private fun HelpItem(text: String) {
    Text("· $text", fontSize = 11.sp, color = P.textDim, modifier = Modifier.padding(vertical = 1.5.dp))
}

@Composable
fun SmallButton(label: String, primary: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val shape = RoundedCornerShape(currentStudioStyle.shapeSm)
    val bg = when {
        primary && !enabled -> P.accent.copy(alpha = 0.42f)
        primary && pressed -> P.accent.copy(alpha = 0.85f)
        primary -> P.accent
        !enabled -> P.panelAlt.copy(alpha = 0.6f)
        pressed -> P.panelAlt
        else -> P.card
    }
    val fg = when {
        !enabled -> P.textDim.copy(alpha = 0.65f)
        primary -> P.onAccent
        else -> P.text
    }
    Box(
        Modifier
            .heightIn(min = 32.dp)
            .clip(shape)
            .background(bg)
            .then(
                if (primary) Modifier else Modifier.border(1.dp, P.border, shape)
            )
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * 一键上手的步骤指示器：自检 → 识别 → 生成并试跑，三段胶囊。
 * 依据 state.autoStep（check/detect/generate/done/fail）给每段配色：
 *   · 已完成段 → 绿底对勾
 *   · 正在进行的段 → 强调色描边 + 实心点（配合细进度条）
 *   · 未开始的段 → 灰底
 *   · fail → 整条转红，状态行换成错误色
 * 手动单步（"① 只识别"/"② 仅生成"）没走上三步链（autoStep 为空）时，只画
 * 进度条 + 状态文字，不出现三段胶囊，避免误导。
 * 不用 material3 LinearProgressIndicator，纯 Box 绘制在两端渲染一致。
 */
@Composable
private fun AutoStepIndicator(step: String, status: String, busy: Boolean) {
    val segLabels = listOf("自检", "识别 5 秒", "生成并试跑")
    val fail = step == "fail"
    val done = step == "done"
    // 走上三步链时才画胶囊：check/detect/generate/done/fail 都属于链内
    val chain = step in listOf("check", "detect", "generate", "done", "fail")
    // 当前所处段序：check→0、detect→1、generate→2、done→3（全覆盖）
    val currentIdx = when (step) {
        "check" -> 0
        "detect" -> 1
        "generate" -> 2
        else -> 3
    }
    val accent = if (fail) P.err else P.accent

    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (chain) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                segLabels.forEachIndexed { i, label ->
                    if (i > 0) {
                        // 段间连接线：左侧段完成才点绿
                        val lineDone = !fail && i < currentIdx
                        Box(
                            Modifier
                                .width(12.dp)
                                .height(2.dp)
                                .background(if (lineDone) P.ok else P.borderSoft)
                        )
                    }
                    val segDone = !fail && (i < currentIdx)
                    val segActive = !fail && !done && busy && i == currentIdx
                    val segColor = when {
                        fail -> P.err
                        segDone -> P.ok
                        segActive -> P.accent
                        else -> P.textDim
                    }
                    val segBg = when {
                        fail -> P.err.copy(alpha = 0.12f)
                        segDone -> P.ok.copy(alpha = 0.14f)
                        segActive -> P.accent.copy(alpha = 0.10f)
                        else -> P.panel
                    }
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(segBg)
                            .border(1.dp, segColor.copy(alpha = if (segActive || segDone || fail) 0.55f else 0.35f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            Modifier.size(if (segActive) 6.dp else 5.dp).clip(RoundedCornerShape(50)).background(
                                when {
                                    fail -> P.err
                                    segActive -> P.accent
                                    segDone -> P.ok
                                    else -> P.textDim
                                }
                            )
                        )
                        Text(label, fontSize = 9.sp, color = segColor, fontWeight = if (segActive) FontWeight.SemiBold else FontWeight.Medium)
                    }
                }
            }
        }
        // 底部状态区：失败红条 / 成功绿条 / 进行中进度条 / 普通文字
        when {
            fail -> Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(P.err.copy(alpha = 0.10f)).padding(horizontal = 8.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("✕", fontSize = 10.sp, color = P.err, fontWeight = FontWeight.Bold)
                Text(status, fontSize = 9.5.sp, color = P.err, modifier = Modifier.weight(1f))
            }

            done -> Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(P.ok.copy(alpha = 0.10f)).padding(horizontal = 8.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("✓", fontSize = 10.sp, color = P.ok, fontWeight = FontWeight.Bold)
                Text(status, fontSize = 9.5.sp, color = P.ok, modifier = Modifier.weight(1f))
            }

            busy -> {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(3.dp))
                        .background(P.panel)
                        .height(4.dp)
                ) {
                    val progress = remember { mutableStateOf(0.25f) }
                    // 轻量往返动画：协程驱动，避免依赖 compose-animation 的具体 API
                    androidx.compose.runtime.LaunchedEffect(busy) {
                        var f = 0.25f
                        var dir = 1
                        while (true) {
                            f += dir * 0.06f
                            if (f >= 1f || f <= 0.15f) dir = -dir
                            progress.value = f.coerceIn(0.15f, 1f)
                            kotlinx.coroutines.delay(120)
                        }
                    }
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(progress.value)
                            .clip(RoundedCornerShape(3.dp))
                            .background(accent)
                    )
                }
                Text(status, fontSize = 9.5.sp, color = P.textDim)
            }

            else -> Text(status, fontSize = 9.5.sp, color = P.info)
        }
    }
}

/**
 * 把真机 MCP 工具名按第一个下划线之前的前缀分组（app_launch → "app"、script_run → "script"）。
 * 不带下划线的工具（如 device_info、ui_dump、screen_capture 这类单段名）归到 null，
 * 在下拉里显示在「其他」组之后且不带头。
 */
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
private fun ToolPickerCards(state: StudioState) {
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
            fontSize = 9.5.sp, color = if (tab == "proxypin" && state.proxyPinToolsError.isNotBlank()) P.warn else P.textDim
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
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = P.textDim,
                    modifier = Modifier.weight(1f)
                )
                Text("${tools.size}", fontSize = 9.5.sp, color = P.textDim.copy(alpha = 0.7f))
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
                        state.selectDeviceTool(tool, preferredServer = tab)
                        state.runDeviceToolFromForm(tool)
                    }
                )
            }
        }
    }
}

@Composable
private fun ToolCardRow(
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
            Text(tool, fontSize = 8.sp, color = P.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (canOneTapRun) {
            Text(
                "▶ 运行",
                fontSize = 9.5.sp,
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

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ToolModulesSection(state: StudioState) {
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
        Text("把常用「工具 + 参数」保存成模块：列表里一键运行；多个模块可「依次运行」当流程串起来。", fontSize = 9.sp, color = P.textDim)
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
                        fontSize = 8.5.sp, color = P.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis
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
                state.toolFlowResult, fontSize = 9.sp, color = P.textDim, fontFamily = FontFamily.Monospace,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(5.dp)).background(P.codeBg).padding(6.dp)
            )
        }
    }
    if (state.toolModuleSaveOpen) ToolModuleSaveDialog(state)
}

@Composable
private fun ToolModuleSaveDialog(state: StudioState) {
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

internal fun devicePluginLabel(id: String): String = when (id.lowercase()) {
    "ocr" -> "OCR"
    "opencv" -> "OpenCV"
    "yolo" -> "YOLO"
    "mediainfo" -> "MediaInfo"
    "docs" -> "离线文档"
    "barcode" -> "条码"
    "pinyin" -> "Pinyin"
    "pinyin4j" -> "Pinyin4j"
    "opencc" -> "OpenCC"
    else -> id
}

/** 从 [DeviceInfo] 生成紧凑两行头部摘要，避免大块参数表挤占首屏。 */
internal fun buildDeviceConnectSummary(info: com.autojs6.studio.bridge.DeviceInfo): DeviceConnectSummary {
    val headParts = buildList {
        add(info.label)
        if (info.androidRelease.isNotBlank()) add("Android ${info.androidRelease}")
        if (info.batteryPercent.isNotBlank()) add("电量 ${info.batteryPercent}%")
    }
    val installed = info.plugins.count { it.available }
    val total = info.plugins.size
    val subParts = buildList {
        add(if (info.accessibilityReady) "无障碍 ✓" else "无障碍未开启")
        if (info.versionName.isNotBlank()) add("AutoJs6 ${info.versionName}")
        if (total > 0) add("插件 $installed/$total")
    }
    return DeviceConnectSummary(
        headline = headParts.joinToString(" · "),
        subline = subParts.joinToString(" · "),
        installedPlugins = installed,
        totalPlugins = total
    )
}

internal enum class DeviceScriptScopeFilter { ALL, ROOT, SUBDIR }

internal data class DeviceScriptScopeCounts(
    val total: Int,
    val root: Int,
    val subdir: Int
)

internal fun countDeviceScriptScopes(
    scripts: List<com.autojs6.studio.bridge.DeviceScriptEntry>
): DeviceScriptScopeCounts {
    val root = scripts.count { !it.path.contains('/') }
    return DeviceScriptScopeCounts(total = scripts.size, root = root, subdir = scripts.size - root)
}

internal fun filterDeviceScriptsForDialog(
    scripts: List<com.autojs6.studio.bridge.DeviceScriptEntry>,
    query: String,
    scope: DeviceScriptScopeFilter
): List<com.autojs6.studio.bridge.DeviceScriptEntry> {
    val q = query.trim()
    return scripts.filter { item ->
        val isRoot = !item.path.contains('/')
        val matchScope = when (scope) {
            DeviceScriptScopeFilter.ALL -> true
            DeviceScriptScopeFilter.ROOT -> isRoot
            DeviceScriptScopeFilter.SUBDIR -> !isRoot
        }
        val matchQuery = q.isEmpty() ||
            item.name.contains(q, ignoreCase = true) ||
            item.path.contains(q, ignoreCase = true)
        matchScope && matchQuery
    }
}

internal fun scriptDirectoryLabel(path: String): String {
    val idx = path.lastIndexOf('/')
    return if (idx <= 0) "根目录" else path.substring(0, idx)
}

internal fun formatScriptSize(bytes: Long): String {
    if (bytes <= 0L) return ""
    if (bytes < 1024L) return "$bytes B"
    if (bytes < 1024L * 1024L) {
        val tenths = (bytes * 10L / 1024L)
        return "${tenths / 10}.${tenths % 10} KB"
    }
    val tenths = (bytes * 10L / (1024L * 1024L))
    return "${tenths / 10}.${tenths % 10} MB"
}
