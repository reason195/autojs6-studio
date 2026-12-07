@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.autojs6.studio.ui.panes

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.Color
import com.autojs6.studio.ui.components.Divider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.autojs6.studio.platform.BackHandler
import com.autojs6.studio.step.NodeTapStep
import com.autojs6.studio.step.RepeatedStepPattern
import com.autojs6.studio.step.SavedAnchorOption
import com.autojs6.studio.step.buildFallbackAnchorOptions
import com.autojs6.studio.step.detectRepeatedStepPatterns
import com.autojs6.studio.ui.*
import com.autojs6.studio.ui.components.LayoutBoundsInspector
import com.autojs6.studio.ui.components.SectionTabs
import com.autojs6.studio.ui.fields.InlineField
import com.autojs6.studio.ui.fields.SearchField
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
    var controlOpen by remember { mutableStateOf(false) }
    var actionOpen by remember { mutableStateOf(false) }
    var recordControlToScript by remember { mutableStateOf(true) }
    // 阶段 3 布局范围一键全屏放大模式：隐藏顶部导航和底栏，让布局范围图占据近 100% 屏幕
    var immersiveBounds by remember { mutableStateOf(false) }

    LaunchedEffect(state.stepWizardStage) {
        if (state.stepWizardStage != 2) immersiveBounds = false
    }

    LaunchedEffect(Unit) {
        if (!connected) state.connectDevice()
    }

    BackHandler(enabled = true) {
        when {
            actionOpen -> actionOpen = false
            controlOpen -> controlOpen = false
            immersiveBounds -> immersiveBounds = false
            else -> onExit()
        }
    }

    val compactMode = state.stepWizardStage == 2

    Box(modifier.fillMaxSize().background(P.bg)) {
        Column(Modifier.fillMaxSize().imePadding()) {
            if (!immersiveBounds) {
                StepGuideHeader(
                    state,
                    connected,
                    controlOpen = controlOpen,
                    actionOpen = actionOpen,
                    compact = compactMode,
                    onToggleControl = {
                        actionOpen = false
                        controlOpen = !controlOpen
                    },
                    onToggleAction = {
                        controlOpen = false
                        actionOpen = !actionOpen
                    },
                    onExit = onExit
                )
                Divider()
            }
            StepStageContent(
                state,
                connected,
                Modifier.fillMaxWidth().weight(1f),
                showInlineControls = false,
                showMismatch = false,
                immersiveBounds = immersiveBounds,
                onToggleImmersiveBounds = { immersiveBounds = !immersiveBounds },
                onOpenControlOverlay = if (connected && immersiveBounds) {
                    { actionOpen = false; controlOpen = true }
                } else null,
                onOpenActionOverlay = if (immersiveBounds) {
                    { controlOpen = false; actionOpen = true }
                } else null,
                contentPadding = if (compactMode) PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                else PaddingValues(horizontal = 14.dp, vertical = 12.dp)
            )
        }
        if (controlOpen && connected) {
            StepControlFloatingLayer(
                state = state,
                recordToScript = recordControlToScript,
                onRecordToScriptChange = { recordControlToScript = it },
                onDismiss = { controlOpen = false },
                topOffsetDp = if (immersiveBounds) 46 else 56
            )
        }
        if (actionOpen) {
            StepAddActionFloatingLayer(
                state = state,
                onDismiss = { actionOpen = false },
                topOffsetDp = if (immersiveBounds) 46 else 56
            )
        }
    }
}

/** 全屏页头：返回按钮 + 标题 + 动作浮窗 + 控制浮窗 + 全局状态条 + 5 步进度条；compact=true 时极致压缩高度把空间让给布局范围图。 */
@Composable
internal fun StepGuideHeader(
    state: StudioState,
    connected: Boolean,
    controlOpen: Boolean = false,
    actionOpen: Boolean = false,
    compact: Boolean = false,
    onToggleControl: (() -> Unit)? = null,
    onToggleAction: (() -> Unit)? = null,
    onExit: (() -> Unit)? = null
) {
    Column(Modifier.fillMaxWidth().background(P.panel)) {
        Row(
            Modifier.fillMaxWidth().padding(
                horizontal = 10.dp,
                vertical = if (compact) 6.dp else 10.dp
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (onExit != null) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(P.panelAlt)
                        .clickable(onClick = onExit)
                        .padding(horizontal = 8.dp, vertical = if (compact) 5.dp else 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        tint = P.text,
                        modifier = Modifier.size(15.dp)
                    )
                    Text("返回", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = P.text)
                }
            }
            if (compact) {
                val targetLabel = state.stepTargetApp.ifBlank { state.stepTargetPkg }.ifBlank { "未选 App" }
                Text(
                    "分步搭建 · $targetLabel",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = P.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            } else {
                Column(Modifier.weight(1f)) {
                    Text("分步搭建", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = P.text)
                    Text(
                        when {
                            state.stepTargetApp.isNotBlank() || state.stepTargetPkg.isNotBlank() ->
                                "目标：${state.stepTargetApp.ifBlank { state.stepTargetPkg }}"
                            connected -> "选择目标 App 开始"
                            else -> "真机未连接"
                        },
                        fontSize = 11.sp, color = P.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (onToggleAction != null) {
                SmallButton(if (actionOpen) "收起动作" else "+ 动作", primary = actionOpen) { onToggleAction() }
            }
            if (connected && onToggleControl != null) {
                SmallButton(
                    when {
                        controlOpen -> "收起控制"
                        compact -> "控制"
                        else -> "真机控制"
                    }
                ) { onToggleControl() }
            }
            if (!connected) {
                SmallButton("去连接", primary = true) {
                    state.exitStepFullscreen()
                    state.deviceTab = "connect"
                }
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = if (compact) 6.dp else 10.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 8.dp)
        ) {
            if (!compact) StepStatusBar(state)
            StepStageNav(state, compact = compact)
            if (state.stepTargetMismatchPkg.isNotBlank()) StepTargetMismatchBar(state)
        }
    }
}

/**
 * 分步搭建的正文：
 *  - 阶段 3 的「布局范围」模式使用弹性 Column + weight(1f) 填满全部可用视口，解除 LazyColumn 高度约束；
 *  - 其余阶段与「节点列表」模式继续使用 LazyColumn 流畅滚动。
 */
@Composable
internal fun StepStageContent(
    state: StudioState,
    connected: Boolean,
    modifier: Modifier = Modifier,
    showInlineControls: Boolean = false,
    showMismatch: Boolean = true,
    immersiveBounds: Boolean = false,
    onToggleImmersiveBounds: (() -> Unit)? = null,
    onEnterFullscreen: (() -> Unit)? = null,
    onOpenControlOverlay: (() -> Unit)? = null,
    onOpenActionOverlay: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp)
) {
    var pickQuery by remember { mutableStateOf("") }
    var pickOnlyClickable by remember { mutableStateOf(false) }
    var pickViewMode by remember { mutableStateOf("bounds") } // "bounds" = 布局范围分析 | "list" = 列表
    var boundsOnlyLocatable by remember { mutableStateOf(false) }

    // 阶段 3 布局范围模式：吃满全部剩余高度，让一格一格画面尽可能大！
    if (state.stepWizardStage == 2 && pickViewMode == "bounds") {
        val boundsSource = state.stepAllBoundsNodes.ifEmpty { state.stepLayoutNodes }
        Column(
            modifier.fillMaxSize().padding(
                horizontal = if (immersiveBounds) 4.dp else 8.dp,
                vertical = if (immersiveBounds) 4.dp else 6.dp
            ),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (showInlineControls && connected) {
                InlineStepControlStrip(state)
            }
            if (showMismatch && state.stepTargetMismatchPkg.isNotBlank()) {
                StepTargetMismatchBar(state)
            }
            // 工具栏：
            //  - 嵌入子页同时含「+动作 / 控制 / 刷新 / 全屏」时用 FlowRow 自适应换行，手机窄屏绝不挤成 "..."；
            //  - 全屏分步搭建页（普通 / 沉浸模式）继续保持单行极致紧凑。
            val embeddedToolbar = !immersiveBounds && (onOpenActionOverlay != null || onOpenControlOverlay != null)
            if (embeddedToolbar) {
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SectionTabs(
                        tabs = listOf(
                            "bounds" to "布局框",
                            "list" to "列表"
                        ),
                        selected = pickViewMode,
                        onSelect = { pickViewMode = it },
                        fill = false
                    )
                    Box(Modifier.align(Alignment.CenterVertically)) {
                        TinyToggle("仅可定位", boundsOnlyLocatable) { boundsOnlyLocatable = it }
                    }
                    if (onOpenActionOverlay != null) {
                        SmallButton("+ 动作") { onOpenActionOverlay() }
                    }
                    if (onOpenControlOverlay != null) {
                        SmallButton("控制") { onOpenControlOverlay() }
                    }
                    SmallButton(if (state.stepBusy) "刷新中" else "刷新", enabled = !state.stepBusy) {
                        if (boundsSource.isEmpty()) state.stepperRecognize() else state.stepperRefreshBoundsShot()
                    }
                    if (onEnterFullscreen != null) {
                        SmallButton("全屏", primary = true) { onEnterFullscreen() }
                    }
                }
            } else {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!immersiveBounds) {
                        SectionTabs(
                            tabs = listOf(
                                "bounds" to "布局框",
                                "list" to "列表"
                            ),
                            selected = pickViewMode,
                            onSelect = { pickViewMode = it },
                            fill = false
                        )
                    } else {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = P.panelAlt,
                            border = BorderStroke(1.dp, P.borderSoft)
                        ) {
                            Text(
                                "${boundsSource.size} 框",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = P.textDim,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                            )
                        }
                    }
                    TinyToggle("仅可定位", boundsOnlyLocatable) { boundsOnlyLocatable = it }
                    if (onOpenActionOverlay != null) {
                        SmallButton("+动作") { onOpenActionOverlay() }
                    }
                    if (onOpenControlOverlay != null) {
                        SmallButton("控制") { onOpenControlOverlay() }
                    }
                    SmallButton(if (state.stepBusy) "刷新中" else "刷新", enabled = !state.stepBusy) {
                        if (boundsSource.isEmpty()) state.stepperRecognize() else state.stepperRefreshBoundsShot()
                    }
                    if (onToggleImmersiveBounds != null) {
                        SmallButton(if (immersiveBounds) "还原" else "全屏", primary = immersiveBounds) { onToggleImmersiveBounds() }
                    }
                }
            }

            if (state.stepWaitInProgress) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("等待翻页 ${state.stepWaitAttempt}/${state.stepWaitMaxAttempts}", fontSize = 10.5.sp, color = P.info)
                    Box(Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(4.dp)).background(P.codeBg)) {
                        Box(
                            Modifier.fillMaxWidth(
                                (state.stepWaitAttempt.toFloat() / state.stepWaitMaxAttempts.coerceAtLeast(1)).coerceIn(0f, 1f)
                            ).fillMaxHeight().background(P.accent)
                        )
                    }
                }
            }

            if (boundsSource.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            if (state.stepBusy) "正在读取真机截屏与布局范围…"
                            else "暂无当前页布局数据，请保持真机亮屏后点「重新识别」",
                            fontSize = 12.sp, color = P.textDim
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SmallButton("重新识别", primary = true, enabled = !state.stepBusy) { state.stepperRecognize() }
                            SmallButton("返回连接") {
                                state.exitStepFullscreen()
                                state.deviceTab = "connect"
                            }
                        }
                    }
                }
            } else {
                LayoutBoundsInspector(
                    nodes = boundsSource,
                    screenshotBase64 = state.stepScreenshotBase64,
                    screenWidth = state.stepScreenWidth,
                    screenHeight = state.stepScreenHeight,
                    busy = state.stepBusy,
                    onlyLocatable = boundsOnlyLocatable,
                    onClickNode = { node ->
                        val dup = node.locatable && state.stepLayoutNodes.count { it.rawSelectorValue == node.rawSelectorValue } > 1
                        state.stepperClickLayoutNode(node, usePoint = dup)
                    },
                    onClickProposal = { node, proposal ->
                        val dup = !proposal.uniqueOnScreen ||
                            (node.locatable && state.stepLayoutNodes.count { it.rawSelectorValue == node.rawSelectorValue } > 1)
                        state.stepperClickLayoutNode(node, usePoint = dup, proposal = proposal)
                    },
                    onCopySelector = { node -> state.stepperCopyNodeSelector(node) },
                    onRefresh = { state.stepperRefreshBoundsShot() },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    explainText = state.stepExplainResult,
                    onExplainNode = { node -> state.explainLayoutNode(node) },
                    onCopyCode = { code, label -> state.stepperCopyCode(code, label) }
                )
            }
        }
        return
    }

    var selectedReviewStepId by remember { mutableStateOf<String?>(null) }
    var dismissedStepRepeatSig by remember { mutableStateOf<String?>(null) }
    val repeatedStepPatterns = remember(state.stepEntries) { detectRepeatedStepPatterns(state.stepEntries) }
    val activeRepeatedStep = repeatedStepPatterns.firstOrNull { it.signature != dismissedStepRepeatSig }

    LazyColumn(
        modifier.fillMaxWidth(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (showInlineControls && connected) item(key = "inline-controls") { InlineStepControlStrip(state) }

        if (showMismatch && state.stepTargetMismatchPkg.isNotBlank()) {
            item(key = "target-mismatch") { StepTargetMismatchBar(state) }
        }

        when (state.stepWizardStage) {
            0 -> item(key = "stage-target") { StageTargetApp(state) }
            1 -> item(key = "stage-recognize") { StageRecognize(state) }
            2 -> stagePickNodes(
                state = state,
                viewMode = pickViewMode,
                onViewModeChange = { pickViewMode = it },
                boundsOnlyLocatable = boundsOnlyLocatable,
                onBoundsOnlyLocatableChange = { boundsOnlyLocatable = it },
                query = pickQuery,
                onQueryChange = { pickQuery = it },
                onlyClickable = pickOnlyClickable,
                onOnlyClickableChange = { pickOnlyClickable = it }
            )
            3 -> item(key = "stage-actions") { StageAddActions(state) }
            else -> stageReview(
                state = state,
                selectedStepId = selectedReviewStepId,
                onSelectStep = { id -> selectedReviewStepId = if (selectedReviewStepId == id) null else id },
                repeatedPattern = activeRepeatedStep,
                onDismissRepeated = { dismissedStepRepeatSig = it }
            )
        }
    }

    // 积木库选择与等待秒数弹窗放在阶段容器外层，确保阶段 4 与阶段 5（审查页定点插入）均能弹出
    if (state.stepBlockPickerOpen) {
        StepBlockPickerDialog(state)
    }
    if (state.stepWaitDialogOpen) {
        var secText by remember(state.stepWaitDialogOpen) { mutableStateOf(state.stepWaitSeconds.toString()) }
        AlertDialog(
            onDismissRequest = { state.stepperCloseWaitDialog() },
            title = { Text("等待几秒？", fontSize = 15.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val afterIdx = state.stepInsertAfterIndex
                    Text(
                        if (afterIdx != null) "将在第 ${afterIdx + 1} 步后插一段「原地等待」。"
                        else "插一段「原地等待」，之后脚本会先等这些秒数再继续。",
                        fontSize = 11.sp, color = P.textDim
                    )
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
            Text("① 选择目标 App", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = P.text)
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
            if (state.installedApps.isEmpty() && state.stepTargetPkg.isBlank() && !state.appsLoading) {
                Text(
                    "点「从已装应用选」加载列表，或直接点「下一步」自动识别当前前台 App。",
                    fontSize = 9.5.sp,
                    color = P.textDim
                )
            }
            if (state.installedApps.isNotEmpty()) {
                InlineField(
                    state.appQuery,
                    { state.appQuery = it },
                    placeholder = "搜索应用名（不用输包名）",
                    modifier = Modifier.fillMaxWidth()
                )
                val q = state.appQuery.trim().lowercase()
                val filteredApps = remember(state.installedApps, q) {
                    state.installedApps.filter { q.isBlank() || it.second.lowercase().contains(q) || it.first.lowercase().contains(q) }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    filteredApps
                        .take(12)
                        .forEach { (pkg, label) ->
                            SmallButton(label.ifBlank { pkg }) { state.stepperLaunchApp(pkg, label) }
                        }
                }
                if (filteredApps.size > 12) {
                    Text("（还有 ${filteredApps.size - 12} 个，搜关键词过滤）", fontSize = 8.5.sp, color = P.textDim)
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
                    Text("点选深链即可插入「打开深链」步骤：", fontSize = 9.sp, color = P.textDim)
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
                        "先在真机打开目标页并让 ProxyPin 抓到请求，再点击上方抓取深链。",
                        fontSize = 8.5.sp, color = P.textDim
                    )
                }
            }
            Divider()
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("已有脚本？", fontSize = 10.sp, color = P.textDim)
                StepImportMenuButton(state, label = "导入已有脚本 ▾")
            }
        }
    }
}

/** 5 合 1 导入悬浮菜单按钮：点击弹出悬浮菜单选择画布 / 模板 / 示例 / 本地 JS / 手机脚本。 */
@Composable
private fun StepImportMenuButton(state: StudioState, label: String = "导入 ▾") {
    var menuOpen by remember { mutableStateOf(false) }
    val canvasBlockCount = state.repo.current.root.children["body"].orEmpty().size
    Box {
        SmallButton(label, enabled = !state.stepBusy) { menuOpen = true }
        DropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false }
        ) {
            DropdownMenuItem(
                text = {
                    Column {
                        Text(
                            if (canvasBlockCount > 0) "导入当前画布（$canvasBlockCount 块积木）" else "导入当前画布（画布为空）",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (canvasBlockCount > 0) P.text else P.textDim
                        )
                        Text("把当前画布流程拆成可换锚点的步骤", fontSize = 10.sp, color = P.textDim)
                    }
                },
                enabled = canvasBlockCount > 0,
                onClick = {
                    menuOpen = false
                    state.stepperImportFromCurrentCanvas()
                }
            )
            DropdownMenuItem(
                text = {
                    Column {
                        Text("从模板库导入", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = P.text)
                        Text("打开模板库，点「进分步编辑」导入", fontSize = 10.sp, color = P.textDim)
                    }
                },
                onClick = {
                    menuOpen = false
                    state.openTemplates()
                }
            )
            DropdownMenuItem(
                text = {
                    Column {
                        Text("从示例导入", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = P.text)
                        Text("载入「京东领券中心」实战示例", fontSize = 10.sp, color = P.textDim)
                    }
                },
                onClick = {
                    menuOpen = false
                    state.stepperImportExample()
                }
            )
            DropdownMenuItem(
                text = {
                    Column {
                        Text("导入本地 JS / 工程文件", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = P.text)
                        Text("选择手机/电脑里的 .js 或 .a6proj.json", fontSize = 10.sp, color = P.textDim)
                    }
                },
                onClick = {
                    menuOpen = false
                    state.stepperImportFromLocalScript()
                }
            )
            DropdownMenuItem(
                text = {
                    Column {
                        Text("从手机脚本导入", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = P.text)
                        Text("打开手机工作区，点「分步编辑」拉取", fontSize = 10.sp, color = P.textDim)
                    }
                },
                onClick = {
                    menuOpen = false
                    state.openDeviceScriptsDialog()
                }
            )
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
                Text("高级识别（OCR 文字 / YOLO 视觉框）", fontSize = 10.sp, color = P.textDim, modifier = Modifier.weight(1f))
                Text(if (advancedRecognitionOpen) "▴ 收起" else "▾ 展开", fontSize = 9.sp, color = P.accent)
            }
            if (advancedRecognitionOpen) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SmallButton("OCR 文字识别（不可点击）") { state.stepperOcrRecognize() }
                    }
                    val hasYolo = state.deviceInfo?.plugins?.any { it.id.equals("yolo", true) && it.available } == true
                    if (hasYolo || state.deviceToolNames.contains("yolo_detect")) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            InlineField(
                                value = state.stepYoloModelDir,
                                onValueChange = { state.stepYoloModelDir = it },
                                placeholder = "YOLO 模型目录（如 models/yolo11n）",
                                mono = true,
                                modifier = Modifier.weight(1f)
                            )
                            SmallButton(if (state.stepYoloBusy) "YOLO 检测中…" else "YOLO 视觉框识别", enabled = !state.stepYoloBusy) {
                                state.stepperRunYoloDetect()
                            }
                        }
                    }
                }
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
                        Text("去「③ 选择节点」点布局框即可真机点击并记步", fontSize = 8.5.sp, color = P.textDim)
                    }
                    SmallButton("去选节点 →", primary = true) { state.stepperGoToStage(2) }
                }
            } else if (!state.stepBusy) {
                Text("点「界面树识别」读取当前真机画面与控件树。", fontSize = 9.5.sp, color = P.textDim)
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

/** 阶段 3：选择并记录节点。支持「布局范围（AutoJs6 风格一格一格）」与「节点列表」两种模式。 */
private fun LazyListScope.stagePickNodes(
    state: StudioState,
    viewMode: String,
    onViewModeChange: (String) -> Unit,
    boundsOnlyLocatable: Boolean,
    onBoundsOnlyLocatableChange: (Boolean) -> Unit,
    query: String,
    onQueryChange: (String) -> Unit,
    onlyClickable: Boolean,
    onOnlyClickableChange: (Boolean) -> Unit
) {
    item(key = "pick-header") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionTabs(
                tabs = listOf(
                    "bounds" to "布局范围（一格一格）",
                    "list" to "节点列表（${state.stepLayoutNodes.count { it.locatable }}）"
                ),
                selected = viewMode,
                onSelect = onViewModeChange
            )
            if (state.stepWaitInProgress) {
                Text("等待真机页面刷新… ${state.stepWaitAttempt}/${state.stepWaitMaxAttempts}", fontSize = 11.sp, color = P.info)
                Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)).background(P.codeBg)) {
                    Box(
                        Modifier.fillMaxWidth(
                            (state.stepWaitAttempt.toFloat() / state.stepWaitMaxAttempts.coerceAtLeast(1)).coerceIn(0f, 1f)
                        ).fillMaxHeight().background(P.accent)
                    )
                }
            }
            if (viewMode == "bounds") {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("点任意布局框查看属性并点击", fontSize = 11.sp, color = P.textDim)
                    TinyToggle("仅可定位", boundsOnlyLocatable, onBoundsOnlyLocatableChange)
                }
            } else {
                SearchField(
                    value = query,
                    onValueChange = onQueryChange,
                    placeholder = "搜索节点文案 / desc / id（如 补贴、领取）",
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("● 可点 · ↑pN 父可点 · ↓ 子可点 · ○ 文本", fontSize = 10.sp, color = P.textDim)
                    TinyToggle("仅看可点", onlyClickable, onOnlyClickableChange)
                }
            }
        }
    }

    if (viewMode == "bounds") {
        val boundsSource = state.stepAllBoundsNodes.ifEmpty { state.stepLayoutNodes }
        if (boundsSource.isEmpty()) {
            item(key = "bounds-empty") {
                Text(
                    if (state.stepBusy) "正在读取当前屏幕布局范围与截屏…"
                    else "还没有布局数据：点下方「重新识别」读取真机屏幕。",
                    fontSize = 11.5.sp, color = P.textDim
                )
            }
        } else {
            item(key = "bounds-inspector") {
                LayoutBoundsInspector(
                    nodes = boundsSource,
                    screenshotBase64 = state.stepScreenshotBase64,
                    screenWidth = state.stepScreenWidth,
                    screenHeight = state.stepScreenHeight,
                    busy = state.stepBusy,
                    onlyLocatable = boundsOnlyLocatable,
                    onClickNode = { node ->
                        // 同文案多个节点时用坐标点当前这一格，避免误点第一个
                        val dup = node.locatable && state.stepLayoutNodes.count { it.rawSelectorValue == node.rawSelectorValue } > 1
                        state.stepperClickLayoutNode(node, usePoint = dup)
                    },
                    onClickProposal = { node, proposal ->
                        val dup = !proposal.uniqueOnScreen ||
                            (node.locatable && state.stepLayoutNodes.count { it.rawSelectorValue == node.rawSelectorValue } > 1)
                        state.stepperClickLayoutNode(node, usePoint = dup, proposal = proposal)
                    },
                    onCopySelector = { node -> state.stepperCopyNodeSelector(node) },
                    onRefresh = { state.stepperRefreshBoundsShot() },
                    explainText = state.stepExplainResult,
                    onExplainNode = { node -> state.explainLayoutNode(node) },
                    onCopyCode = { code, label -> state.stepperCopyCode(code, label) }
                )
            }
        }
    } else {
        val kw = query.trim().lowercase()
        val allCandidates = stepCandidateNodes(state.stepLayoutNodes)
        val nodes = allCandidates
            .filter { n ->
                (!onlyClickable || n.effectiveClickable) &&
                    (kw.isEmpty() ||
                        n.text.lowercase().contains(kw) ||
                        n.desc.lowercase().contains(kw) ||
                        n.id.lowercase().contains(kw) ||
                        n.shortClass.lowercase().contains(kw))
            }
            .take(400)

        if (nodes.isEmpty()) {
            item(key = "pick-empty") {
                Text(
                    when {
                        state.stepBusy -> "正在识别当前页…"
                        allCandidates.isNotEmpty() -> "没有匹配「$query」的节点，清空搜索或取消「仅看可点」试试。"
                        else -> "还没有节点：点「重新识别」读取当前屏幕上的按钮；也可以回阶段 2「识别页面」再识别。"
                    },
                    fontSize = 11.5.sp, color = P.textDim
                )
            }
        } else {
            val labelCounts = nodes.groupingBy { it.rawSelectorValue }.eachCount()
            val seen = mutableMapOf<String, Int>()
            val rows = nodes.map { node ->
                val rawVal = node.rawSelectorValue
                val nth = (seen[rawVal] ?: 0) + 1
                seen[rawVal] = nth
                val mark = when {
                    node.clickable -> "●"
                    node.compassPath.isNotEmpty() -> "↑${node.compassPath}"
                    node.clickableDescendant -> "↓"
                    else -> "○"
                }
                CandidateRow(
                    node = node,
                    label = node.label,
                    nth = nth,
                    duplicate = (labelCounts[rawVal] ?: 0) > 1,
                    mark = mark
                )
            }
            itemsIndexed(rows, key = { index, _ -> "pick-node-$index" }) { _, row ->
                CandidateNodeRow(state, row)
            }
        }
    }

    item(key = "pick-actions") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallButton("重新识别", primary = state.stepAllBoundsNodes.isEmpty() && state.stepLayoutNodes.isEmpty()) {
                state.stepperRecognize()
            }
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
    val badgeColor = when {
        row.node.clickable -> P.ok
        row.node.compassPath.isNotEmpty() -> P.accent
        row.node.clickableDescendant -> P.info
        else -> P.textDim
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(9.dp),
        color = P.card,
        border = BorderStroke(1.dp, P.borderSoft)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = !state.stepBusy) {
                    state.stepperClickLayoutNode(row.node, usePoint = row.duplicate)
                }
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                row.mark,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = badgeColor,
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(badgeColor.copy(alpha = 0.12f))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
            Column(Modifier.weight(1f)) {
                Text(
                    "${row.label}$dupSuffix",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = P.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${row.node.selectorBy} · ${row.node.shortClass} · y=${row.node.top}",
                    fontSize = 10.sp,
                    color = P.textDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** 阶段 4：插入可选动作（与「+ 动作」浮窗共用统一去重面板）。 */
@Composable
private fun StageAddActions(state: StudioState) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "④ 插入等待、弹窗防护等动作（选节点时也可点右上角「+ 动作」）",
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            color = P.textDim
        )
        StepActionPanelContent(
            state = state,
            defaultCatalogExpanded = true,
            catalogMaxHeightDp = 320,
            onActionInserted = null
        )
    }
}

/** 阶段 5：审查已录步骤与生成。步骤行直接进入 LazyColumn，避免嵌套滚动。 */
private fun LazyListScope.stageReview(
    state: StudioState,
    selectedStepId: String?,
    onSelectStep: (String) -> Unit,
    repeatedPattern: RepeatedStepPattern? = null,
    onDismissRepeated: (String) -> Unit = {}
) {
    item(key = "review-header") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "⑤ 已录步骤（共 ${state.stepEntries.size} 步）",
                        fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = P.text
                    )
                    val target = state.stepTargetApp.ifBlank { state.stepTargetPkg }
                    Text(
                        if (target.isNotBlank()) "目标：$target · 按住右侧 ⋮⋮ 可拖动排序，点卡片可后插动作/积木/模块"
                        else "按住右侧 ⋮⋮ 可拖动排序，点击卡片可换锚点或后插动作/积木/模块",
                        fontSize = 9.5.sp, color = P.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StepImportMenuButton(state, label = "导入 ▾")
                if (state.stepEntries.isNotEmpty()) {
                    SmallButton("撤销一步") { state.stepperUndoLast() }
                    SmallButton("清空步骤") { state.stepperClear() }
                }
            }
            if (repeatedPattern != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = P.accent.copy(alpha = 0.09f),
                    border = BorderStroke(1.dp, P.accent.copy(alpha = 0.45f))
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            "🔁 监测到重复动作（出现 ${repeatedPattern.occurrences.size} 次，可精简 ${repeatedPattern.savedSteps} 步）",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = P.text
                        )
                        Text(
                            repeatedPattern.previewSummary,
                            fontSize = 9.5.sp,
                            color = P.textDim,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SmallButton("✨ 生成模块并替换", primary = true) {
                                state.stepperExtractRepeatedToModule(repeatedPattern)
                            }
                            SmallButton("忽略") {
                                onDismissRepeated(repeatedPattern.signature)
                            }
                        }
                    }
                }
            }
        }
    }
    if (state.stepEntries.isEmpty()) {
        item(key = "review-empty") {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(P.panelAlt)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("还没有已录步骤：先去选节点点击，或点上方「导入 ▾」从画布/脚本/模板/示例导入。", fontSize = 10.5.sp, color = P.textDim)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallButton("去选节点", primary = true) { state.stepperGoToStage(2) }
                    SmallButton("+ 插入动作") { state.stepperGoToStage(3) }
                }
            }
        }
    } else {
        itemsIndexed(state.stepEntries, key = { _, entry -> entry.id }) { index, entry ->
            StepEntryRow(
                state = state,
                index = index,
                entry = entry,
                selected = selectedStepId == entry.id,
                onSelect = { onSelectStep(entry.id) }
            )
        }
    }
    item(key = "review-note") {
        Text(
            "选中任意步骤可在其后插入动作、积木或模块；点「换锚点」可重选记忆锚点。审查完毕后在下方生成脚本。",
            fontSize = 9.sp, color = P.textDim
        )
    }
    item(key = "review-bottom-actions") {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SmallButton("✨ 生成脚本", primary = true, enabled = !state.stepBusy) {
                    state.stepperGenerateAndClose()
                }
                SmallButton("🎬 录制我的操作") { state.recorderStart() }
            }
            if (state.recorderState.note.isNotBlank()) Text(state.recorderState.note, fontSize = 9.5.sp, color = P.info)
        }
    }
}

@Composable
private fun StepEntryRow(
    state: StudioState,
    index: Int,
    entry: com.autojs6.studio.step.StepEntry,
    selected: Boolean,
    onSelect: () -> Unit
) {
    val tapEntry = entry as? NodeTapStep
    val anchorOptions = remember(tapEntry) {
        if (tapEntry == null) emptyList()
        else tapEntry.anchorOptions.ifEmpty {
            buildFallbackAnchorOptions(tapEntry.by, tapEntry.match, tapEntry.value, tapEntry.compass)
        }
    }
    var anchorEditorOpen by remember(entry.id) { mutableStateOf(false) }
    var manualOpen by remember(entry.id) { mutableStateOf(false) }
    var actionMenuOpen by remember(entry.id) { mutableStateOf(false) }
    var moduleMenuOpen by remember(entry.id) { mutableStateOf(false) }
    var draftBy by remember(entry.id, tapEntry?.by) { mutableStateOf(tapEntry?.by ?: "text") }
    var draftMatch by remember(entry.id, tapEntry?.match) { mutableStateOf(tapEntry?.match ?: "contains") }
    var draftValue by remember(entry.id, tapEntry?.value) { mutableStateOf(tapEntry?.value ?: "") }
    var draftCompass by remember(entry.id, tapEntry?.compass) { mutableStateOf(tapEntry?.compass ?: "") }
    var isDragging by remember(entry.id) { mutableStateOf(false) }
    var dragOffsetY by remember(entry.id) { mutableStateOf(0f) }

    val expandedBorder = selected || anchorEditorOpen || isDragging
    val dragDensity = LocalDensity.current
    val dragStepPx = with(dragDensity) { 46.dp.toPx() }

    Column(
        Modifier
            .fillMaxWidth()
            .zIndex(if (isDragging) 10f else 0f)
            .graphicsLayer {
                translationY = dragOffsetY
                if (isDragging) {
                    scaleX = 1.015f
                    scaleY = 1.015f
                }
            }
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    isDragging -> P.accent.copy(alpha = 0.14f)
                    selected -> P.accent.copy(alpha = 0.08f)
                    else -> P.panelAlt
                }
            )
            .border(
                width = if (expandedBorder) 1.5.dp else 1.dp,
                color = if (expandedBorder) P.accent.copy(alpha = if (isDragging) 0.95f else 0.7f) else P.borderSoft,
                shape = RoundedCornerShape(8.dp)
            )
            .clickable { onSelect() }
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("#${index + 1}", fontSize = 9.5.sp, color = if (selected || isDragging) P.accent else P.textDim, fontWeight = if (selected || isDragging) FontWeight.Bold else FontWeight.Normal)
            Text(
                if (tapEntry != null) "点击" else "动作",
                fontSize = 8.5.sp, fontWeight = FontWeight.Medium,
                color = if (tapEntry != null) P.ok else P.info
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    entry.label,
                    fontSize = 10.5.sp,
                    color = P.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (tapEntry != null) {
                    val byLabel = if (tapEntry.by == "desc") "desc" else "text"
                    val matchLabel = when (tapEntry.match) {
                        "eq" -> "精确"
                        "regex" -> "正则"
                        else -> "包含"
                    }
                    val compassLabel = if (tapEntry.compass.isBlank()) "直点" else "寻父:${tapEntry.compass}"
                    Text(
                        "$byLabel · $matchLabel · $compassLabel · 记忆 ${anchorOptions.size} 个锚点",
                        fontSize = 8.5.sp,
                        color = P.textDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (selected) {
                Text("已选中", fontSize = 8.5.sp, fontWeight = FontWeight.SemiBold, color = P.accent)
            }
            // 按住直接上下拖动排序手柄（稳定绑定 entry.id，换位重组不断手势）
            Box(
                Modifier
                    .size(width = 34.dp, height = 32.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (isDragging) P.accent.copy(alpha = 0.24f) else P.codeBg.copy(alpha = 0.7f))
                    .pointerInput(entry.id, dragStepPx) {
                        var accY = 0f
                        detectVerticalDragGestures(
                            onDragStart = {
                                isDragging = true
                                dragOffsetY = 0f
                                accY = 0f
                            },
                            onDragEnd = {
                                isDragging = false
                                dragOffsetY = 0f
                                accY = 0f
                            },
                            onDragCancel = {
                                isDragging = false
                                dragOffsetY = 0f
                                accY = 0f
                            },
                            onVerticalDrag = { change, dragAmount ->
                                change.consume()
                                accY += dragAmount
                                dragOffsetY = accY.coerceIn(-dragStepPx * 0.7f, dragStepPx * 0.7f)
                                while (accY >= dragStepPx) {
                                    if (state.stepperShiftById(entry.id, 1)) {
                                        accY -= dragStepPx
                                        dragOffsetY = accY.coerceIn(-dragStepPx * 0.7f, dragStepPx * 0.7f)
                                    } else {
                                        accY = dragStepPx * 0.4f
                                        break
                                    }
                                }
                                while (accY <= -dragStepPx) {
                                    if (state.stepperShiftById(entry.id, -1)) {
                                        accY += dragStepPx
                                        dragOffsetY = accY.coerceIn(-dragStepPx * 0.7f, dragStepPx * 0.7f)
                                    } else {
                                        accY = -dragStepPx * 0.4f
                                        break
                                    }
                                }
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "⋮⋮",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isDragging) P.accent else P.textDim
                )
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (tapEntry != null) {
                SmallButton(
                    if (anchorEditorOpen) "收起锚点 ▴" else "换锚点(${anchorOptions.size})",
                    primary = anchorEditorOpen
                ) {
                    if (!selected) onSelect()
                    anchorEditorOpen = !anchorEditorOpen
                }
            }
            SmallButton("↑") { state.stepperMove(index, -1) }
            SmallButton("↓") { state.stepperMove(index, 1) }
            SmallButton("删除") { state.stepperRemoveAt(index) }
        }

        // 选中当前步骤（或展开锚点）时，允许直接在本步后面插入动作、积木或模块
        if (selected || anchorEditorOpen) {
            val modules = state.repo.current.modules
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(P.codeBg)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    "在第 ${index + 1} 步后插入",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = P.accent
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box {
                        SmallButton("+ 动作 ▾") { actionMenuOpen = true }
                        DropdownMenu(
                            expanded = actionMenuOpen,
                            onDismissRequest = { actionMenuOpen = false }
                        ) {
                            listOf(2, 3, 5).forEach { sec ->
                                DropdownMenuItem(
                                    text = { Text("等待 $sec 秒", fontSize = 12.sp, color = P.text) },
                                    onClick = {
                                        actionMenuOpen = false
                                        state.stepperInsertWaitSeconds(sec, afterIndex = index)
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("等待自定义秒数…", fontSize = 12.sp, color = P.text) },
                                onClick = {
                                    actionMenuOpen = false
                                    state.stepperOpenWaitDialogAfter(index)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("检测弹窗并关闭", fontSize = 12.sp, color = P.text) },
                                onClick = {
                                    actionMenuOpen = false
                                    state.stepperInsertQuickAction("closeDialogs", afterIndex = index)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("等倒计时归零", fontSize = 12.sp, color = P.text) },
                                onClick = {
                                    actionMenuOpen = false
                                    state.stepperInsertQuickAction("waitCountdown", afterIndex = index)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("检测跳转并拉回 App", fontSize = 12.sp, color = P.text) },
                                onClick = {
                                    actionMenuOpen = false
                                    state.stepperInsertQuickAction("ensureForeground", afterIndex = index)
                                }
                            )
                        }
                    }

                    SmallButton("+ 积木") {
                        state.openStepBlockPickerAfter(index)
                    }

                    Box {
                        SmallButton(if (modules.isNotEmpty()) "+ 模块(${modules.size}) ▾" else "+ 模块 ▾") {
                            moduleMenuOpen = true
                        }
                        DropdownMenu(
                            expanded = moduleMenuOpen,
                            onDismissRequest = { moduleMenuOpen = false }
                        ) {
                            if (modules.isEmpty()) {
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text("当前画布暂无自定义模块", fontSize = 12.sp, color = P.textDim)
                                            Text("在画布顶栏点「+ 模块」创建子流程后即可插入", fontSize = 9.5.sp, color = P.textDim)
                                        }
                                    },
                                    enabled = false,
                                    onClick = { moduleMenuOpen = false }
                                )
                            } else {
                                modules.forEach { mod ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(mod.name, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = P.text)
                                                val sub = mod.desc.ifBlank {
                                                    "含 ${mod.children["body"].orEmpty().size} 块积木" +
                                                        if (mod.args.isNotBlank()) " · 参数 ${mod.args}" else ""
                                                }
                                                Text(sub, fontSize = 9.5.sp, color = P.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        },
                                        onClick = {
                                            moduleMenuOpen = false
                                            state.stepperInsertModule(mod.id, afterIndex = index)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (tapEntry != null && anchorEditorOpen) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(P.panel)
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        "重选记忆锚点（点击即替换本步）",
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = P.accent,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        if (manualOpen) "收起微调 ▴" else "✎ 手动微调",
                        fontSize = 9.sp,
                        color = P.info,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable { manualOpen = !manualOpen }
                            .padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    anchorOptions.forEach { option ->
                        val active = option.matchesStep(tapEntry)
                        StepAnchorOptionRow(
                            option = option,
                            active = active,
                            onSelect = { state.stepperSelectStepAnchor(index, option) }
                        )
                    }
                }

                if (manualOpen) {
                    Divider()
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("手动微调定位参数", fontSize = 9.5.sp, fontWeight = FontWeight.Medium, color = P.text)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            StepMiniToggle("文本 text", draftBy == "text") { draftBy = "text" }
                            StepMiniToggle("描述 desc", draftBy == "desc") { draftBy = "desc" }
                            StepMiniToggle("包含", draftMatch == "contains") { draftMatch = "contains" }
                            StepMiniToggle("精确", draftMatch == "eq") { draftMatch = "eq" }
                            StepMiniToggle("正则", draftMatch == "regex") { draftMatch = "regex" }
                        }
                        InlineField(
                            value = draftValue,
                            onValueChange = { draftValue = it },
                            placeholder = "目标文案（如 去完成）",
                            modifier = Modifier.fillMaxWidth()
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            listOf("" to "直点(无)", "k4" to "抗改版 k4", "k5" to "抗改版 k5", "p1" to "p1", "p2" to "p2", "p3" to "p3", "p4" to "p4")
                                .forEach { (cVal, cLabel) ->
                                    StepMiniToggle(cLabel, draftCompass == cVal) { draftCompass = cVal }
                                }
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            InlineField(
                                value = draftCompass,
                                onValueChange = { draftCompass = it },
                                placeholder = "自定义寻父路径（如 p2 / k，留空直点）",
                                modifier = Modifier.weight(1f)
                            )
                            SmallButton("保存修改", primary = true) {
                                state.stepperUpdateNodeTapStep(index, draftBy, draftMatch, draftValue, draftCompass)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StepAnchorOptionRow(
    option: SavedAnchorOption,
    active: Boolean,
    onSelect: () -> Unit
) {
    val bg = if (active) P.ok.copy(alpha = 0.14f) else P.codeBg
    val border = if (active) P.ok.copy(alpha = 0.65f) else P.borderSoft
    val badge = buildList {
        if (option.compass.startsWith("k")) add("抗改版 ↑${option.compass}")
        else if (option.compass.isNotBlank()) add("↑${option.compass}")
        if (option.by == "desc") add("desc")
        if (option.match == "eq") add("精确")
        else if (option.match == "regex") add("正则")
        if (!option.uniqueOnScreen) add("同名")
    }.joinToString(" · ").ifBlank { "直点" }

    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(6.dp))
            .clickable(onClick = onSelect)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            if (active) "✓" else "○",
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = if (active) P.ok else P.textDim
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                option.title.ifBlank { "「${option.value.trim()}」" },
                fontSize = 10.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                color = if (active) P.ok else P.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val sub = buildString {
                append("「")
                append(option.value.trim().ifEmpty { option.value })
                append("」")
                if (option.description.isNotBlank()) {
                    append(" · ")
                    append(option.description)
                }
            }
            Text(
                sub,
                fontSize = 8.5.sp,
                color = P.textDim,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            badge,
            fontSize = 8.5.sp,
            fontWeight = FontWeight.Medium,
            color = if (active) P.ok else P.accent,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background((if (active) P.ok else P.accent).copy(alpha = 0.14f))
                .padding(horizontal = 5.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun StepMiniToggle(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        fontSize = 9.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = if (selected) P.bg else P.text,
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(if (selected) P.accent else P.codeBg)
            .border(1.dp, if (selected) P.accent else P.borderSoft, RoundedCornerShape(5.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 3.dp)
    )
}

/** 阶段导航：现代 5 步横向进度条；compact=true 时压缩为单行胶囊，把高度让给布局范围图。 */
@Composable
internal fun StepStageNav(state: StudioState, modifier: Modifier = Modifier, compact: Boolean = false) {
    val cur = state.stepWizardStage
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(if (compact) 8.dp else 10.dp))
            .background(P.panelAlt)
            .padding(if (compact) 3.dp else 4.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        STEP_STAGE_TITLES.forEachIndexed { index, title ->
            val active = index == cur
            val done = index < cur
            Surface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(if (compact) 6.dp else 7.dp),
                color = if (active) P.card else Color.Transparent,
                shadowElevation = if (active) 1.dp else 0.dp
            ) {
                if (compact) {
                    Row(
                        Modifier
                            .clickable { state.stepperGoToStage(index) }
                            .padding(horizontal = 4.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "${index + 1}.$title",
                            fontSize = 10.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = when {
                                active -> P.accent
                                done -> P.ok
                                else -> P.textDim
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    Column(
                        Modifier
                            .clickable { state.stepperGoToStage(index) }
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Box(
                            Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        active -> P.accent
                                        done -> P.ok
                                        else -> P.border
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (done) {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(11.dp)
                                )
                            } else {
                                Text(
                                    "${index + 1}",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (active) P.onAccent else P.textDim
                                )
                            }
                        }
                        Text(
                            title,
                            fontSize = 10.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (active) P.text else P.textDim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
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
        Spacer(Modifier.weight(1f))
        if (state.stepWizardStage < 4) {
            SmallButton("跳过此步", enabled = !state.stepBusy) { state.stepperSkipOptionalStage() }
            SmallButton("下一步", primary = true, enabled = !state.stepBusy) { state.stepperNextStage() }
        } else if (generateOnFinal) {
            SmallButton("生成脚本", primary = true, enabled = !state.stepBusy) { state.stepperGenerateAndClose() }
        }
    }
}

/** 嵌入模式底栏：阶段导航 + 操作按钮；compactNav=true 时将 5 步导航压成单行胶囊省出高度。 */
@Composable
internal fun StepGuideFooter(
    state: StudioState,
    modifier: Modifier = Modifier,
    showNav: Boolean = true,
    compactNav: Boolean = false,
    generateOnFinal: Boolean = false
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (compactNav) 5.dp else 8.dp)) {
        if (showNav) StepStageNav(state, compact = compactNav)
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
