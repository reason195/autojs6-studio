@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.autojs6.studio.ui.panes

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.platform.BackHandler
import com.autojs6.studio.ui.*
import com.autojs6.studio.ui.fields.InlineField
import com.autojs6.studio.ui.Palette as P

/** 五个阶段的标题，导航和页头共用。 */
internal val STEP_STAGE_TITLES = listOf("目标 App", "识别页面", "选择节点", "添加动作", "审查生成")

/**
 * 分步搭建全屏页：固定页头（状态条 + 阶段导航）、固定底栏（上一步/下一步）、
 * 中间内容独立滚动。悬浮「← 返回」浮在内容之上，不占布局空间。
 */
@Composable
fun StepGuideScreen(state: StudioState, modifier: Modifier = Modifier, onExit: () -> Unit) {
    val connected = state.deviceStatusLevel == "ok" || state.deviceInfo != null
    // 控制条默认折叠，把高度让给候选/步骤；需要时从页头展开。
    var controlOpen by remember { mutableStateOf(false) }

    // 全屏页脱离了 DevicePane，自动探活要在这里补上。
    LaunchedEffect(Unit) {
        if (!connected) state.connectDevice()
    }

    // 系统返回键先退出全屏，而不是直接退出应用。
    BackHandler(enabled = true) { onExit() }

    Box(modifier.fillMaxSize().background(P.bg)) {
        Column(Modifier.fillMaxSize().imePadding()) {
            StepGuideHeader(
                state,
                connected,
                controlOpen = controlOpen,
                onToggleControl = { controlOpen = !controlOpen }
            )
            StepStageContent(
                state,
                connected,
                Modifier.fillMaxWidth().weight(1f),
                showInlineControls = controlOpen,
                // 全屏页头已经固定显示目标不一致警告，正文不再重复一条。
                showMismatch = false,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
            )
            StepGuideFooter(
                state,
                Modifier.fillMaxWidth().background(P.panel).padding(10.dp),
                showNav = false,
                generateOnFinal = true
            )
        }

        // 悬浮退出：盖在页头左上角，不参与页头排版。
        Surface(
            modifier = Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 8.dp),
            shape = RoundedCornerShape(8.dp),
            color = P.panelAlt,
            border = BorderStroke(1.dp, P.border),
            shadowElevation = 4.dp
        ) {
            Text(
                "← 返回",
                fontSize = 11.sp,
                color = P.text,
                modifier = Modifier.clickable { onExit() }.padding(horizontal = 10.dp, vertical = 7.dp)
            )
        }
    }
}

/** 全屏页头：标题/目标、全局状态条、5 阶段导航、目标不一致警告。整体固定，不随内容滚动。 */
@Composable
internal fun StepGuideHeader(
    state: StudioState,
    connected: Boolean,
    controlOpen: Boolean = false,
    onToggleControl: (() -> Unit)? = null
) {
    Column(Modifier.fillMaxWidth().background(P.panel)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 96.dp, end = 10.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("分步搭建", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = P.text)
                Text(
                    when {
                        state.stepTargetApp.isNotBlank() || state.stepTargetPkg.isNotBlank() ->
                            "目标：${state.stepTargetApp.ifBlank { state.stepTargetPkg }}"
                        connected -> "未选择目标 App"
                        else -> "真机未连接"
                    },
                    fontSize = 9.5.sp, color = P.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            if (connected && onToggleControl != null) {
                SmallButton(if (controlOpen) "控制 ▴" else "控制 ▾") { onToggleControl() }
                Spacer(Modifier.width(6.dp))
            }
            if (!connected) {
                SmallButton("去连接", primary = true) {
                    state.exitStepFullscreen()
                    state.deviceTab = "connect"
                }
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            StepStatusBar(state)
            StepStageNav(state)
            if (state.stepTargetMismatchPkg.isNotBlank()) StepTargetMismatchBar(state)
        }
    }
}

/**
 * 分步搭建的正文：只负责当前阶段的内容，不包含阶段导航和上一步/下一步。
 * 嵌入模式和全屏模式复用同一份内容，避免两套 UI 走偏。
 */
@Composable
internal fun StepStageContent(
    state: StudioState,
    connected: Boolean,
    modifier: Modifier = Modifier,
    showInlineControls: Boolean = true,
    showMismatch: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(0.dp)
) {
    LazyColumn(
        modifier.fillMaxWidth(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 控制条留在搭建流程内：识别、点击和记录步骤时，不必离开这个页面。
        if (showInlineControls && connected) item(key = "inline-controls") { InlineStepControlStrip(state) }

        // 状态条在主界面 TopBar 下方固定显示（见 StudioApp），这里只放目标不一致警告。
        if (showMismatch && state.stepTargetMismatchPkg.isNotBlank()) {
            item(key = "target-mismatch") { StepTargetMismatchBar(state) }
        }

        when (state.stepWizardStage) {
            0 -> item(key = "stage-target") { StageTargetApp(state) }
            1 -> item(key = "stage-recognize") { StageRecognize(state) }
            2 -> stagePickNodes(state)
            3 -> item(key = "stage-actions") { StageAddActions(state) }
            else -> stageReview(state)
        }
    }
}

/** 阶段 1：目标 App。 */
@Composable
private fun StageTargetApp(state: StudioState) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = P.panel),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp, pressedElevation = 0.dp),
        border = BorderStroke(1.dp, P.accent.copy(alpha = 0.35f))
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            var advancedTargetOpen by remember { mutableStateOf(false) }
            Text("① 目标 App：从已装应用启动", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = P.text)
            // 当前目标
            if (state.stepTargetApp.isNotBlank() || state.stepTargetPkg.isNotBlank()) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(P.codeBg).padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("当前：", fontSize = 10.sp, color = P.textDim)
                    Text(
                        state.stepTargetApp.ifBlank { state.stepTargetPkg },
                        fontSize = 10.5.sp, fontWeight = FontWeight.Medium, color = P.text,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                    )
                    Text(state.stepTargetPkg, fontSize = 8.5.sp, color = P.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            // 从已装应用选
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                SmallButton("从已装应用选", primary = true) { state.loadInstalledApps() }
                if (state.appsLoading) Text("读取中…", fontSize = 9.5.sp, color = P.textDim)
            }
            if (state.installedApps.isNotEmpty()) {
                InlineField(
                    state.appQuery,
                    { state.appQuery = it },
                    placeholder = "搜索应用名（不用输包名）",
                    modifier = Modifier.fillMaxWidth()
                )
                val q = state.appQuery.trim().lowercase()
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    state.installedApps
                        .filter { q.isBlank() || it.second.lowercase().contains(q) || it.first.lowercase().contains(q) }
                        .take(12)
                        .forEach { (pkg, label) ->
                            SmallButton(label.ifBlank { pkg }) { state.stepperLaunchApp(pkg, label) }
                        }
                }
                if (state.installedApps.size > 12) {
                    Text("（还有 ${state.installedApps.size - 12} 个，搜关键词过滤）", fontSize = 8.5.sp, color = P.textDim)
                }
            }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(P.codeBg)
                    .clickable { advancedTargetOpen = !advancedTargetOpen }.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("高级：ProxyPin 深链", fontSize = 10.sp, color = P.textDim, modifier = Modifier.weight(1f))
                Text(if (advancedTargetOpen) "▴ 收起" else "▾ 展开", fontSize = 9.sp, color = P.accent)
            }
            if (advancedTargetOpen) {
                // 深链来自 ProxyPin 抓到的当前页面；点候选即插入打开深链积木。
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallButton(if (state.stepDeepLinkBusy) "抓取中…" else "从 ProxyPin 抓当前页深链", primary = true) {
                        state.stepperFetchDeepLinksFromProxyPin()
                    }
                }
                if (state.stepDeepLinkStatus.isNotBlank()) {
                    Text(
                        state.stepDeepLinkStatus, fontSize = 9.sp,
                        color = if (state.stepDeepLinkStatus.startsWith("✓")) P.ok else P.info
                    )
                }
                if (state.stepDeepLinks.isNotEmpty()) {
                    Text("抓到候选（点一下 = 作为「打开深链」积木插入脚本，生成时先直达该页）：", fontSize = 9.sp, color = P.textDim)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        state.stepDeepLinks.take(6).forEach { link ->
                            val short = if (link.length > 34) link.take(32) + "…" else link
                            SmallButton("插入：$short") { state.stepperInsertDeepLink(link) }
                        }
                    }
                } else if (state.stepDeepLinkStatus.isBlank()) {
                    Text(
                        "先在手机打开目标页、让 ProxyPin 抓到它，再点上面按钮——深链会自动从抓包筛出并作为一步插入脚本。",
                        fontSize = 8.5.sp, color = P.textDim
                    )
                }
            }
        }
    }
}

/** 阶段 2：识别页面。只给汇总和入口，节点列表统一放到阶段 3。 */
@Composable
private fun StageRecognize(state: StudioState) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = P.panel),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp, pressedElevation = 0.dp),
        border = BorderStroke(1.dp, P.info.copy(alpha = 0.35f))
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            var advancedRecognitionOpen by remember { mutableStateOf(false) }
            Text("② 识别当前页节点", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = P.text)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SmallButton(if (state.stepBusy) "识别中…" else "界面树识别", primary = true) { state.stepperRecognize() }
                SmallButton("抓取 layouts") { state.stepperFetchLayouts() }
            }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(P.codeBg)
                    .clickable { advancedRecognitionOpen = !advancedRecognitionOpen }.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("高级识别（OCR 文字 / 原始布局）", fontSize = 10.sp, color = P.textDim, modifier = Modifier.weight(1f))
                Text(if (advancedRecognitionOpen) "▴ 收起" else "▾ 展开", fontSize = 9.sp, color = P.accent)
            }
            if (advancedRecognitionOpen) {
                SmallButton("OCR 文字识别（不可点击）") { state.stepperOcrRecognize() }
            }
            val locatableCount = state.stepLayoutNodes.count { it.locatable }
            val clickableCount = state.stepLayoutNodes.count { it.clickable }
            if (locatableCount > 0) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(P.codeBg).padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "已识别 $locatableCount 个可定位节点（$clickableCount 个可点）",
                            fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = P.text
                        )
                        Text("去「③ 选择节点」点一行 = 真机点击 + 记一步", fontSize = 8.5.sp, color = P.textDim)
                    }
                    SmallButton("查看全部节点 →", primary = true) { state.stepperGoToStage(2) }
                }
            } else if (!state.stepBusy) {
                Text("还没有节点：点上面的「界面树识别」读取当前屏幕上的按钮。", fontSize = 9.5.sp, color = P.textDim)
            }
            // 原始界面树属于高级调试信息。
            if (advancedRecognitionOpen && state.stepLayoutsText.isNotBlank()) {
                var layoutsOpen by remember { mutableStateOf(false) }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(P.codeBg)
                        .clickable { layoutsOpen = !layoutsOpen }.padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("界面树（${state.stepLayoutsText.lines().size} 行）", fontSize = 10.sp, color = P.textDim, modifier = Modifier.weight(1f))
                    Text(if (layoutsOpen) "▴ 收起" else "▾ 展开", fontSize = 9.sp, color = P.accent)
                }
                if (layoutsOpen) {
                    Text(
                        state.stepLayoutsText.take(6000),
                        fontSize = 8.sp, color = P.textDim, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        maxLines = 300, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(P.codeBg).padding(8.dp)
                    )
                }
            }
        }
    }
}

/** 阶段 3：选择并记录节点（与阶段 2 共用 stepLayoutNodes）。候选行直接进入 LazyColumn，避免嵌套滚动。 */
private fun LazyListScope.stagePickNodes(state: StudioState) {
    item(key = "pick-header") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "③ 选择节点（点一行 = 真机点击 → 记一步 → 自动识别下一屏）",
                fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = P.textDim
            )
            Text("● 可点　○ 仅文本定位；同名节点用 #序号 区分。", fontSize = 8.5.sp, color = P.textDim)
            if (state.stepWaitInProgress) {
                Text("等待真机页面刷新… ${state.stepWaitAttempt}/${state.stepWaitMaxAttempts}", fontSize = 10.sp, color = P.info)
                Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)).background(P.codeBg)) {
                    Box(
                        Modifier.fillMaxWidth(
                            (state.stepWaitAttempt.toFloat() / state.stepWaitMaxAttempts.coerceAtLeast(1)).coerceIn(0f, 1f)
                        ).fillMaxHeight().background(P.accent)
                    )
                }
            }
        }
    }

    val nodes = stepCandidateNodes(state.stepLayoutNodes).take(400)
    if (nodes.isEmpty()) {
        item(key = "pick-empty") {
            Text(
                if (state.stepBusy) "正在识别当前页…"
                else "还没有节点：点「重新识别」读取当前屏幕上的按钮；也可以回阶段 2「识别页面」再识别。",
                fontSize = 10.sp, color = P.textDim
            )
        }
    } else {
        val labelCounts = nodes.groupingBy { it.text.ifBlank { it.desc } }.eachCount()
        val seen = mutableMapOf<String, Int>()
        val rows = nodes.map { node ->
            val label = node.text.ifBlank { node.desc }
            val nth = (seen[label] ?: 0) + 1
            seen[label] = nth
            CandidateRow(
                node = node,
                label = label,
                nth = nth,
                duplicate = (labelCounts[label] ?: 0) > 1,
                mark = if (node.clickable) "●" else "○"
            )
        }
        itemsIndexed(rows, key = { index, _ -> "pick-node-$index" }) { _, row ->
            CandidateNodeRow(state, row)
        }
    }

    item(key = "pick-actions") {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SmallButton("重新识别", primary = nodes.isEmpty()) { state.stepperRecognize() }
            if (state.stepWaitNeedsRetry) SmallButton("重试等待") { state.stepperRetryWait() }
            SmallButton("返回连接") {
                state.exitStepFullscreen()
                state.deviceTab = "connect"
            }
        }
    }
}

private data class CandidateRow(
    val node: LayoutNode,
    val label: String,
    val nth: Int,
    val duplicate: Boolean,
    val mark: String
)

@Composable
private fun CandidateNodeRow(state: StudioState, row: CandidateRow) {
    val dupSuffix = if (row.duplicate) " #${row.nth}" else ""
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
            .clickable(enabled = !state.stepBusy) {
                // 同名节点文本选择器只能命中第一个，改用坐标点当前这一行。
                state.stepperClickLayoutNode(row.node, usePoint = row.duplicate)
            }
            .background(P.panelAlt)
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            "${row.mark} ${row.label}$dupSuffix · ${row.node.shortClass}",
            fontSize = 10.sp, color = P.text, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
        )
        Text("y=${row.node.top}", fontSize = 8.sp, color = P.textDim)
    }
}

/** 阶段 4：插入可选动作。 */
@Composable
private fun StageAddActions(state: StudioState) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("④ 插入模块动作（带参数）", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = P.textDim)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            com.autojs6.studio.step.StepTemplates.menu.forEach { action ->
                SmallButton(if (action.id == "wait") "${action.title}（选秒数）" else action.title) {
                    state.stepperInsertTemplate(action)
                }
            }
            SmallButton("插入积木（从积木库选）", primary = true) { state.openStepBlockPicker() }
        }
        // 「插入积木」：像三点菜单展开的积木页面，选一个积木即插入已录步骤并关闭
        if (state.stepBlockPickerOpen) {
            StepBlockPickerDialog(state)
        }
        // 等待秒数弹窗
        if (state.stepWaitDialogOpen) {
            var secText by remember(state.stepWaitDialogOpen) { mutableStateOf(state.stepWaitSeconds.toString()) }
            AlertDialog(
                onDismissRequest = { state.stepperCloseWaitDialog() },
                title = { Text("等待几秒？", fontSize = 15.sp) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("插一段「原地等待」，之后脚本会先等这些秒数再继续。", fontSize = 11.sp, color = P.textDim)
                        InlineField(
                            secText,
                            { v -> secText = v.filter { it.isDigit() }.take(3) },
                            placeholder = "秒数（1-600）",
                            mono = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    SmallButton("插入") { state.confirmInsertWait(secText.toIntOrNull() ?: 3) }
                },
                dismissButton = {
                    Text(
                        "取消", fontSize = 12.sp, color = P.textDim,
                        modifier = Modifier.clickable { state.stepperCloseWaitDialog() }.padding(8.dp)
                    )
                }
            )
        }
    }
}

/** 阶段 5：审查已录步骤与生成。步骤行直接进入 LazyColumn，避免嵌套滚动。 */
private fun LazyListScope.stageReview(state: StudioState) {
    item(key = "review-header") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "⑤ 已录步骤（自上而下执行）",
                fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = P.textDim, modifier = Modifier.weight(1f)
            )
            if (state.stepEntries.isNotEmpty()) {
                Text("${state.stepEntries.size} 步", fontSize = 9.5.sp, color = P.ok)
                Spacer(Modifier.width(8.dp))
                SmallButton("撤销一步") { state.stepperUndoLast() }
                SmallButton("清空") { state.stepperClear() }
            }
        }
    }
    if (state.stepEntries.isEmpty()) {
        item(key = "review-empty") {
            Text("还没录步骤：点上面的可点节点（真机翻页+记录），或插模块动作。", fontSize = 9.5.sp, color = P.textDim)
        }
    } else {
        itemsIndexed(state.stepEntries, key = { index, _ -> "step-entry-$index" }) { index, entry ->
            StepEntryRow(state, index, entry)
        }
    }
    item(key = "review-note") {
        Text(
            "底部「生成脚本」会先打开预览：可「保存为新 JS」（不改当前工程），或确认后「替换当前工程」。没有目标 App 时会先提示补识别。",
            fontSize = 8.5.sp, color = P.textDim
        )
    }
    item(key = "recorder") {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallButton("🎬 录制我的操作") { state.recorderStart() }
            }
            if (state.autoStatus.isNotBlank()) Text(state.autoStatus, fontSize = 9.5.sp, color = P.info)
            if (state.recorderState.note.isNotBlank()) Text(state.recorderState.note, fontSize = 9.5.sp, color = P.info)
        }
    }
}

@Composable
private fun StepEntryRow(state: StudioState, index: Int, entry: com.autojs6.studio.step.StepEntry) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(P.panelAlt).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("#${index + 1}", fontSize = 9.5.sp, color = P.textDim)
        Text(
            if (entry is com.autojs6.studio.step.NodeTapStep) "点击" else "模板",
            fontSize = 8.5.sp, fontWeight = FontWeight.Medium,
            color = if (entry is com.autojs6.studio.step.NodeTapStep) P.ok else P.info
        )
        Text(entry.label, fontSize = 10.5.sp, color = P.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        SmallButton("↑") { state.stepperMove(index, -1) }
        SmallButton("↓") { state.stepperMove(index, 1) }
        SmallButton("删除") { state.stepperRemoveAt(index) }
    }
}

/** 阶段导航：5 个阶段胶囊 + 当前阶段标题。全屏模式放页头，嵌入模式放底部。 */
@Composable
internal fun StepStageNav(state: StudioState, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "阶段 ${state.stepWizardStage + 1}/5 · ${STEP_STAGE_TITLES[state.stepWizardStage]}",
            fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = P.text
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            STEP_STAGE_TITLES.forEachIndexed { index, title ->
                SmallButton("${if (index == state.stepWizardStage) "● " else ""}${index + 1} $title") {
                    state.stepperGoToStage(index)
                }
            }
        }
    }
}

/** 底部固定操作：上一步 / 跳过此步 / 下一步；阶段 5 可切换为主按钮「生成脚本」。 */
@Composable
internal fun StepStageActions(
    state: StudioState,
    modifier: Modifier = Modifier,
    generateOnFinal: Boolean = false
) {
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SmallButton("上一步", enabled = state.stepWizardStage > 0) { state.stepperPreviousStage() }
        if (state.stepWizardStage < 4) {
            SmallButton("跳过此步", enabled = !state.stepBusy) { state.stepperSkipOptionalStage() }
            SmallButton("下一步", primary = true, enabled = !state.stepBusy) { state.stepperNextStage() }
        } else if (generateOnFinal) {
            SmallButton("生成脚本", primary = true, enabled = !state.stepBusy) { state.stepperGenerateAndClose() }
        }
    }
}

/** 嵌入模式底栏：阶段导航 + 操作按钮。 */
@Composable
internal fun StepGuideFooter(
    state: StudioState,
    modifier: Modifier = Modifier,
    showNav: Boolean = true,
    generateOnFinal: Boolean = false
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showNav) StepStageNav(state)
        StepStageActions(state, generateOnFinal = generateOnFinal)
    }
}

/** 前台 App 与已选目标不一致：先让用户决定，绝不静默改写目标包名。 */
@Composable
internal fun StepTargetMismatchBar(state: StudioState) {
    val pkg = state.stepTargetMismatchPkg
    if (pkg.isBlank()) return
    val label = state.stepTargetMismatchLabel.ifBlank { pkg }
    val current = state.stepTargetApp.ifBlank { state.stepTargetPkg }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = P.panelAlt),
        border = BorderStroke(1.dp, P.warn.copy(alpha = 0.5f))
    ) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("检测到前台是「$label」", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = P.warn)
            Text("当前目标仍是「$current」。请切回目标 App 后重新识别，或切换目标。", fontSize = 9.sp, color = P.textDim)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallButton("切换为 ${label.take(12)}", primary = true) { state.stepperSwitchToForegroundTarget() }
                SmallButton("重新识别") { state.stepperRecheckTarget() }
            }
        }
    }
}
