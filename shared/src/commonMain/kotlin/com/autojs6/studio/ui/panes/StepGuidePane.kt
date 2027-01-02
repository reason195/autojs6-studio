@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.autojs6.studio.ui.panes

import com.autojs6.studio.ui.verifyStepAnchor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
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
import androidx.compose.foundation.layout.ColumnScope

/** 五个阶段的标题，导航和页头共用。 */
internal val STEP_STAGE_TITLES = listOf("目标 App", "识别页面", "选择节点", "添加动作", "审查生成")

/**
 * 统一的阶段头部卡片：五个阶段 + 选节点头部统一用同一种圆角 / 底色 / 边框 / 内边距，
 * 只负责包裹"标题 + 工具栏"这一小段，阶段主体（可滚动列表、布局范围图）仍在卡片外单独渲染，
 * 避免嵌套滚动，也不影响「选择节点」全屏模式。目的是减少在各阶段之间切换时的 UI 跳变感。
 */
/**
 * 阶段 3 工具栏专用的小胶囊按钮：28dp 高、8dp 横向内边距、11sp 字号。
 *
 * 用常规 `SmallButton`（32dp 高、12dp 内边距）时，360dp 屏幕上「仅可定位/刷新/全屏/+动作/控制」
 * 五个控件加间距会超出卡片，"控制"被挤到屏幕外，看着像按钮丢了。
 */
@Composable
internal fun TinyToolButton(
    label: String,
    enabled: Boolean = true,
    active: Boolean = false,
    onClick: () -> Unit
) {
    val bg = when {
        !enabled -> P.panelAlt.copy(alpha = 0.6f)
        active -> P.accent
        else -> P.card
    }
    val fg = when {
        !enabled -> P.textDim.copy(alpha = 0.65f)
        active -> P.onAccent
        else -> P.text
    }
    Row(
        Modifier
            .height(28.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .then(if (active) Modifier else Modifier.border(1.dp, P.border, RoundedCornerShape(999.dp)))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = fg, maxLines = 1)
    }
}

@Composable
internal fun StageSectionCard(
    modifier: Modifier = Modifier,
    accentColor: Color = P.accent,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = P.panel,
        shadowElevation = 2.dp,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f))
    ) {
        Column(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content
        )
    }
}

/**
 * 分步搭建主界面：手机端是底部导航的一级分栏（保留底栏，随时切走），桌面端是全屏页。
 * 头部把「目标 App / 五步进度 / 状态 / 目标不一致」收进同一张卡片，避免多块横幅层层堆叠；
 * 中间内容独立滚动，阶段③的布局范围仍可一键沉浸铺满。
 */
@Composable
fun StepGuideScreen(state: StudioState, modifier: Modifier = Modifier, onExit: (() -> Unit)? = null) {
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
            onExit != null -> onExit()
            // 手机端分步搭建是主分栏：返回键先回画布，而不是把整个应用退掉。
            else -> state.mobileSheet = MobileSheet.CANVAS
        }
    }

    Box(modifier.fillMaxSize().background(P.bg)) {
        Column(Modifier.fillMaxSize().imePadding()) {
            if (!immersiveBounds) {
                StepGuideHeader(state, onExit = onExit)
                Spacer(Modifier.height(2.dp))
            }
            StepStageContent(
                state,
                Modifier.fillMaxWidth().weight(1f),
                // 目标不一致的提示改为在阶段内容里显示（头部已经瘦成一行，放不下第二块横幅）。
                showMismatch = true,
                immersiveBounds = immersiveBounds,
                onToggleImmersiveBounds = { immersiveBounds = !immersiveBounds },
                // 「控制 / + 动作」挪到布局框那一行：**始终**提供。
                // 没连真机时「控制」不是隐藏（那会让人以为按钮丢了），而是点了直接去连接页。
                onOpenControlOverlay = {
                    if (connected) {
                        actionOpen = false
                        controlOpen = true
                    } else {
                        state.toast("先连接真机，再用「控制」遥控")
                        state.openDeviceConnection()
                    }
                },
                onOpenActionOverlay = { controlOpen = false; actionOpen = true },
                // 五个阶段用同一套留白，切换阶段时内容不会忽然「贴边」或「缩进」。
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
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

/**
 * 分步搭建页头：只留一行——可选「返回」+ 五阶段分段导航。
 *
 * 原来上面还有一整行「分步搭建 / 目标…·第 N 步 / 真机未连接」，下面还有一条状态栏；
 * 手机屏幕上这两块把真正要操作的区域挤掉了，而且切换阶段时文字长度还会让整卡高度跳一下。
 * 目标 App 与当前阶段在阶段导航的高亮里已经看得出来，状态在看日志/连接页时更合适。
 */
@Composable
internal fun StepGuideHeader(
    state: StudioState,
    onExit: (() -> Unit)? = null
) {
    Box(
        Modifier
            .fillMaxWidth()
            .background(P.bg)
            .padding(start = 8.dp, end = 8.dp, top = 6.dp)
            .clip(RoundedCornerShape(12.dp))
    ) {
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(P.panel)
                .border(1.dp, P.borderSoft, RoundedCornerShape(12.dp))
                .padding(horizontal = 5.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (onExit != null) {
                // 桌面全屏时没有底部导航，必须留一个出口；手机上它只是阶段条左侧一个小箭头。
                Box(
                    Modifier
                        .size(if (state.platformRef.name == "android") 48.dp else 28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(P.panelAlt)
                        .clickable(onClick = onExit),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        tint = P.text,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            StepStageNav(state, Modifier.weight(1f), compact = true)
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
    modifier: Modifier = Modifier,
    showMismatch: Boolean = true,
    immersiveBounds: Boolean = false,
    onToggleImmersiveBounds: (() -> Unit)? = null,
    onEnterFullscreen: (() -> Unit)? = null,
    onOpenControlOverlay: (() -> Unit)? = null,
    onOpenActionOverlay: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp)
) {
    var boundsOnlyLocatable by remember { mutableStateOf(false) }

    // 阶段 3：只有「布局框」一种视图，吃满全部剩余高度，让一格一格画面尽可能大。
    if (state.stepWizardStage == 2) {
        val boundsSource = state.stepAllBoundsNodes.ifEmpty { state.stepLayoutNodes }
        Column(
            modifier.fillMaxSize().padding(
                horizontal = if (immersiveBounds) 2.dp else 8.dp,
                vertical = if (immersiveBounds) 2.dp else 2.dp
            ),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (showMismatch && state.stepTargetMismatchPkg.isNotBlank()) {
                StepTargetMismatchBar(state)
            }
            // 一行工具栏：仅可定位 / 刷新 / 全屏 / +动作 / 控制。
            // 去掉了「布局框·节点列表」段控（现在只有布局框）和「N 框」胶囊；放不下时横向滑动，
            // 既不会换行把卡片撑高，也不会把按钮顶出屏幕。
            val toolbarContent: @Composable () -> Unit = {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.align(Alignment.CenterVertically)) {
                        TinyToggle("仅可定位", boundsOnlyLocatable) { boundsOnlyLocatable = it }
                    }
                    TinyToolButton(if (state.stepBusy) "刷新中" else "刷新", enabled = !state.stepBusy) {
                        if (boundsSource.isEmpty()) state.stepperRecognize() else state.stepperRefreshBoundsShot()
                    }
                    if (onToggleImmersiveBounds != null) {
                        TinyToolButton(if (immersiveBounds) "还原" else "全屏", active = immersiveBounds) { onToggleImmersiveBounds() }
                    } else if (onEnterFullscreen != null) {
                        TinyToolButton("全屏", active = true) { onEnterFullscreen() }
                    }
                    if (onOpenActionOverlay != null) {
                        TinyToolButton("+ 动作") { onOpenActionOverlay() }
                    }
                    if (onOpenControlOverlay != null) {
                        TinyToolButton("控制") { onOpenControlOverlay() }
                    }
                }
            }
            // 和其它四个阶段用的是同一张 StageSectionCard（12dp 圆角 / 2dp 阴影 / accent 35% 描边 /
            // 12dp 内边距），这样在「布局框 ↔ 节点列表 ↔ 其它阶段」之间切换时，卡片框体不跳。
            // 沉浸全屏模式不要外框，只留一行工具栏，保证画面真的铺满。
            if (!immersiveBounds) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = P.panel,
                    border = BorderStroke(1.dp, P.accent.copy(alpha = 0.35f))
                ) {
                    // 只留 4dp 竖向内边距：卡片高度 = 28dp 按钮 + 8dp，比原来矮 18dp，
                    // 省下来的都给下面的布局框。
                    Box(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp)) { toolbarContent() }
                }
            } else {
                toolbarContent()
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
        if (showMismatch && state.stepTargetMismatchPkg.isNotBlank()) {
            item(key = "target-mismatch") { StepTargetMismatchBar(state) }
        }

        when (state.stepWizardStage) {
            0 -> item(key = "stage-target") { StageTargetApp(state) }
            1 -> item(key = "stage-recognize") { StageRecognize(state) }
            // 阶段 2 在上面的「布局框」分支里整块渲染（要占满视口），不会进这个列表。
            2 -> Unit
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

// 阶段 1–2（目标 App / 识别页面）已拆至 StepSetupStages.kt。

/** 阶段 4：插入可选动作（与「+ 动作」浮窗共用统一去重面板）。 */
@Composable
private fun StageAddActions(state: StudioState) {
    StageSectionCard {
        Text(
            "④ 插入等待、弹窗防护等动作（也可以在「选择节点」页点工具栏的「+ 动作」）",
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

// 阶段 5（审查生成与锚点选择行）已拆至 StepReviewSection.kt。

/** 阶段导航：现代 5 步横向进度条；compact=true 时压缩为单行胶囊，把高度让给布局范围图。 */
@Composable
internal fun StepStageNav(state: StudioState, modifier: Modifier = Modifier, compact: Boolean = false) {
    StepStageChoices(
        current = state.stepWizardStage,
        compact = compact,
        isAndroid = state.platformRef.name == "android",
        modifier = modifier,
        onSelect = { index -> state.stepperGoToStage(index) },
    )
}

@Composable
internal fun StepStageChoices(
    current: Int,
    compact: Boolean,
    isAndroid: Boolean,
    modifier: Modifier = Modifier,
    onSelect: (Int) -> Unit,
) {
    StageChoiceRow(
        modifier
            .fillMaxWidth()
            .selectableGroup()
            .clip(RoundedCornerShape(if (compact) 8.dp else 10.dp))
            .background(P.panelAlt)
            .padding(if (compact) 3.dp else 4.dp),
    ) {
        STEP_STAGE_TITLES.forEachIndexed { index, title ->
            val active = index == current
            val done = index < current
            val choiceModifier = Modifier
                .fillMaxHeight()
                .heightIn(min = if (isAndroid) 48.dp else 0.dp)
                .selectable(selected = active, role = Role.Tab) { onSelect(index) }
            Surface(
                shape = RoundedCornerShape(if (compact) 6.dp else 7.dp),
                color = if (active) P.card else Color.Transparent,
                shadowElevation = if (active) 1.dp else 0.dp
            ) {
                if (compact) {
                    Row(
                        choiceModifier
                            .padding(horizontal = 2.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "${index + 1}.$title",
                            modifier = Modifier.fillMaxWidth(),
                            fontSize = 10.5.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = when {
                                active -> P.accent
                                done -> P.ok
                                else -> P.textDim
                            },
                            textAlign = TextAlign.Center,
                        )
                    }
                } else {
                    Column(
                        choiceModifier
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
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (active) P.onAccent else P.textDim
                                )
                            }
                        }
                        Text(
                            title,
                            modifier = Modifier.fillMaxWidth(),
                            fontSize = 10.5.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (active) P.text else P.textDim,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StageChoiceRow(modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content = content, modifier = modifier) { choices, constraints ->
        val gap = 3.dp.roundToPx()
        val width = constraints.maxWidth
        val available = (width - gap * (choices.size - 1)).coerceAtLeast(0)
        val cell = available / choices.size
        // 用实际分配的像素宽度测行高，避免余数导致部分标题比预估多换一行。
        val height = constraints.constrainHeight(choices.maxOf { it.minIntrinsicHeight(cell) })
        val size = Constraints.fixed(cell, height)
        val tabs = choices.map { it.measure(size) }
        val start = (available % choices.size) / 2
        layout(width, height) {
            tabs.forEachIndexed { index, tab -> tab.placeRelative(start + index * (cell + gap), 0) }
        }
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
            Text("当前目标仍是「$current」。请切回目标 App 后重新识别，或切换目标。", fontSize = 10.5.sp, color = P.textDim)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallButton("切换为 ${label.take(12)}", primary = true) { state.stepperSwitchToForegroundTarget() }
                SmallButton("重新识别") { state.stepperRecheckTarget() }
            }
        }
    }
}