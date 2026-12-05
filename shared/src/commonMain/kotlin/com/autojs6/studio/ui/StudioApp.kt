package com.autojs6.studio.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.model.Scope
import com.autojs6.studio.platform.systemBarPadding
import com.autojs6.studio.ui.canvas.CanvasPanel
import com.autojs6.studio.ui.components.Badge
import com.autojs6.studio.ui.components.SectionTabs
import com.autojs6.studio.ui.components.badgeKindOf
import com.autojs6.studio.ui.fields.InlineField
import com.autojs6.studio.ui.fields.LocalTextFocusTracker
import com.autojs6.studio.ui.fields.trackTextFocus
import com.autojs6.studio.ui.palette.PalettePanel
import com.autojs6.studio.ui.currentStudioStyle
import com.autojs6.studio.ui.panes.CodePane
import com.autojs6.studio.ui.panes.DevicePane
import com.autojs6.studio.ui.panes.DiagPane
import com.autojs6.studio.ui.panes.HelpPane
import com.autojs6.studio.ui.panes.RunPane
import com.autojs6.studio.ui.panes.SmallButton
import com.autojs6.studio.ui.panes.StepGuideScreen
import com.autojs6.studio.ui.panes.StepStatusBar
import com.autojs6.studio.ui.panes.TestPane

@Composable
fun StudioApp(state: StudioState) {
    CompositionLocalProvider(LocalTextFocusTracker provides state.textFocusTracker) {
        StudioAppContent(state)
    }
}

@Composable
private fun StudioAppContent(state: StudioState) {
    val project = state.repo.current
    val selected = state.repo.selectedId
    val scope = state.repo.currentScope

    Column(
        Modifier.fillMaxSize().background(Palette.bg).systemBarPadding().studioShortcuts(state)
    ) {
        // 分步搭建全屏页：隐藏 TopBar、标签栏、画布和积木库，只保留搭建流程。
        if (state.stepFullscreen && state.deviceTab == "guide") {
            StepGuideScreen(
                state,
                Modifier.weight(1f).fillMaxWidth(),
                onExit = { state.exitStepFullscreen() }
            )
        } else {
        TopBar(state)

            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 900.dp
            if (wide) {
                Column(Modifier.fillMaxSize()) {
                    if (state.pane == Pane.DEVICE && state.deviceTab == "guide") GuideStatusBar(state)
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        PaletteColumn(state, Modifier.width(228.dp).fillMaxHeight(), wideLayout = true)
                        CanvasColumn(state, Modifier.weight(1f).fillMaxHeight(), wideLayout = true)
                        PaneColumn(state, Modifier.width(420.dp).fillMaxHeight())
                    }
                }
            } else {
                // Phone layout: the canvas is the primary view; palette and panes become
                // switchable sheets so nothing gets squeezed off-screen.
                Column(Modifier.fillMaxSize()) {
                    PhoneyTabs(state)
                    // 分步搭建的状态条固定在 TopBar 下方：阶段内容/候选列表再长也不会把反馈滑走。
                    if (state.mobileSheet == MobileSheet.DEVICE && state.deviceTab == "guide") GuideStatusBar(state)
                    when (state.mobileSheet) {
                        MobileSheet.DEVICE -> {
                            // 「引导生成」：直接展示真机/引导页（不再藏在「面板」的子标签里）
                            Box(Modifier.weight(1f)) {
                                DevicePane(state, Modifier.fillMaxSize())
                            }
                        }
                        MobileSheet.PANE -> {
                            Box(Modifier.weight(1f)) {
                                // 手机端「面板」不再重复出现「真机」子标签（已提升为同级「引导生成」）。
                                // 但 pane 可能仍停在 DEVICE（点过「引导生成」/「去真机页」后保留），
                                // 此时页签无高亮、内容区却渲染出带三个子标签的 DevicePane——残留。
                                // 进入「面板」分栏时把 pane 回落到「运行」，保持页签与内容一致。
                                if (state.pane == Pane.DEVICE) state.showPane(Pane.RUN)
                                PaneColumn(state, Modifier.fillMaxSize(), showDeviceTab = false)
                            }
                        }
                        else -> {
                            // 手机：画布 + 积木 上下分栏，同时可见，不再来回切
                            Column(Modifier.weight(1f)) {
                                CanvasColumn(state, Modifier.weight(0.55f).fillMaxWidth())
                                Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.border))
                                PaletteColumn(state, Modifier.weight(0.45f).fillMaxWidth())
                            }
                        }
                    }
                }
            }
        }
        }
    }

    // ---- overlays ----
    when (state.overlay) {
        Overlay.PICKER -> PickerOverlay(state)
        Overlay.AUDIT -> AuditOverlay(state)
        Overlay.RECORDER -> RecorderOverlay(state)
        Overlay.TEMPLATES -> TemplateOverlay(state)
        Overlay.GUIDE -> QuickStart(state)
        Overlay.NONE -> Unit
    }

    // These two are driven by their own flags so they can be reopened without going through
    // the tool overlay slot (the guide appears over everything on first run).
    if (state.showTemplatePicker) TemplateOverlay(state)
    if (state.showGuide) GuideOverlay(state)
    if (state.showNewProjectConfirm) NewProjectConfirm(state)
    if (state.stepDiscardConfirmOpen) StepDiscardConfirm(state)
    if (state.stepPreviewOpen) StepPreviewDialog(state)
    if (state.stepReplaceConfirmOpen) StepReplaceConfirm(state)
    if (state.stepErrorDialog.isNotBlank()) StepErrorDialog(state)

    DragGhost(state)
    ToastHost(state)
}

/** Chip that follows the pointer while a palette block is dragged onto the canvas. */
@Composable
private fun DragGhost(state: StudioState) {
    val drag = state.paletteDrag
    val type = drag.draggingType ?: return
    val def = com.autojs6.studio.catalog.Catalog.byType(type) ?: return
    val density = androidx.compose.ui.platform.LocalDensity.current
    val p = drag.pointer
    val ok = drag.target != null
    Text(
        com.autojs6.studio.catalog.Catalog.cleanName(def) + if (ok) "" else "  （拖到画布上）",
        fontSize = 11.5.sp,
        color = if (ok) Palette.onAccent else Palette.text,
        modifier = Modifier
            .offset(with(density) { (p.x + 12f).toDp() }, with(density) { (p.y + 8f).toDp() })
            .clip(RoundedCornerShape(7.dp))
            .background(if (ok) Palette.accent else Palette.panelAlt)
            .border(1.dp, if (ok) Palette.accent else Palette.border, RoundedCornerShape(7.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp)
    )
}

/** 分步搭建的常驻状态条：固定在 TopBar 下方，不随阶段内容滚动。 */
@Composable
private fun GuideStatusBar(state: StudioState) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)) {
        StepStatusBar(state)
    }
}

@Composable
private fun TopBar(state: StudioState) {
    val project = state.repo.current
    var name by remember(project.name) { mutableStateOf(project.name) }

    BoxWithConstraints(
        Modifier.fillMaxWidth()
            .background(Palette.panel)
            .border(width = 1.dp, color = Palette.borderSoft)
    ) {
        // 一屏只有一个主按钮。以前这里塞了 15 个同等权重的按钮，宽屏要横向滚动、窄屏要两行，
        // 用户每次都得在按钮堆里找目标；其余动作全收进「更多」菜单（键盘快捷键不变）。
        if (maxWidth < 820.dp) {
            // 窄屏只留一行：标识（右下角小圆点表示真机状态）、项目名、撤销、更多、运行。
            // 所有控件统一 36dp 高；撤销/更多是无边框图标按钮，不再是一排描边方块。
            Row(
                Modifier.fillMaxWidth().height(52.dp).padding(start = 10.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box {
                    BrandMark()
                    StatusDot(state.deviceStatusLevel, Modifier.align(Alignment.BottomEnd))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    PlainNameField(name) { name = it; state.renameProject(it) }
                    // 真机状态做成可点快捷入口：点一下直达「引导生成 → 连接」页，
                    // 免去用户看到「未连接」后自己去翻菜单找连接入口。
                    Text(
                        state.deviceStatusText,
                        fontSize = 10.sp,
                        color = Palette.accent,
                        maxLines = 1,
                        modifier = Modifier.clickable { state.openDeviceConnection() }
                            .padding(vertical = 1.dp)
                    )
                }
                HomeRound(state)
                QuietTextAction("撤销") { state.undo() }
                MoreMenu(state)
            }
        } else {
            Row(
                Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BrandMark()
                Spacer(Modifier.width(9.dp))
                Column {
                    Text("AutoJs6 Studio", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                    Text("可视化积木脚本", fontSize = 9.5.sp, color = Palette.textDim)
                }
                Spacer(Modifier.width(14.dp))
                InlineField(
                    value = name,
                    onValueChange = { name = it; state.renameProject(it) },
                    placeholder = "项目名称",
                    modifier = Modifier.width(200.dp)
                )
                Spacer(Modifier.width(12.dp))
                // 一键上手主页常驻入口：icon+文字，回到快速开始整页（随时可再进，不藏进 ⋯）
                HomeEntry(state)
                Spacer(Modifier.width(14.dp))
                // 宽屏：常用动作直接摆在顶栏，按「文件 | 检查 | 项目」分组，组间一条细竖线。
                // 只在 ≥ 1200dp 时全部展开；中等宽度只放文件组，其余仍在 ⋯ 里。
                if (this@BoxWithConstraints.maxWidth >= 1200.dp) {
                    ToolbarGroup {
                        ToolbarText("保存") { state.saveNow() }
                        ToolbarText("导入") { if (state.beginnerMode) state.importProject() else state.importScript() }
                        ToolbarText("导出 JS") { state.exportJs() }
                    }
                    ToolbarDivider()
                    ToolbarGroup {
                        if (state.beginnerMode) {
                            ToolbarText("检查问题") { state.showPane(Pane.DIAG) }
                        } else {
                            ToolbarText("测试") { state.runTests() }
                            ToolbarText("诊断") { state.showPane(Pane.DIAG) }
                            ToolbarText("体检") { state.openAudit() }
                            ToolbarText("录制") { state.openRecorder() }
                        }
                    }
                    ToolbarDivider()
                    ToolbarGroup {
                        ToolbarText("模板") { state.openTemplates() }
                        ToolbarText("示例") { state.loadExample() }
                    }
                } else {
                    ToolbarGroup {
                        ToolbarText("保存") { state.saveNow() }
                        ToolbarText("导出 JS") { state.exportJs() }
                    }
                }
                Spacer(Modifier.weight(1f))
                Box(Modifier.clickable { state.openDeviceConnection() }) {
                    Badge(state.deviceStatusText, badgeKindOf(state.deviceStatusLevel))
                }
                Spacer(Modifier.width(10.dp))
                QuietTextAction("撤销") { state.undo() }
                MoreMenu(state)
            }
        }
    }
}

@Composable
private fun BrandMark() {
    Box(
        Modifier.size(26.dp).clip(RoundedCornerShape(6.dp)).background(Palette.accent),
        contentAlignment = Alignment.Center
    ) { Text("A6", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Palette.onAccent) }
}

/**
 * 顶栏常驻的「一键上手主页」入口（宽屏用文字版）：回到快速开始整页。
 * 用主题色描边胶囊，和「更多」形成一主一次。
 */
@Composable
private fun HomeEntry(state: StudioState) {
    Box(
        Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(18.dp))
            .border(1.dp, Palette.accent.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
            .clickable { state.openQuickStart() }
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("⌂", fontSize = 15.sp, color = Palette.accent)
            Text("分步搭建", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Palette.accent)
        }
    }
}

/** 窄屏 / 手机的圆形主页图标按钮，同 36dp 高。 */
@Composable
private fun HomeRound(state: StudioState) {
    Box(
        Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(18.dp))
            .border(1.dp, Palette.accent.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
            .clickable { state.openQuickStart() },
        contentAlignment = Alignment.Center
    ) {
        Text("⌂", fontSize = 18.sp, color = Palette.accent)
    }
}

/**
 * Toolbar action in the same style as the pane tabs (代码 / 运行 / 测试 …): small rounded box with a
 * 1dp border, so every secondary button in the window reads as one family.
 */
@Composable
fun OutlinedChip(label: String, active: Boolean = false, large: Boolean = false, onClick: () -> Unit) {
    Text(
        label,
        fontSize = if (large) 13.sp else 11.sp,
        // The top bar is 56dp tall: there the label is darker so it stays readable at a glance.
        color = if (active || large) Palette.text else Palette.textDim,
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier
            .clip(RoundedCornerShape(if (large) 7.dp else 5.dp))
            .background(if (active) Palette.panelAlt else Palette.panel)
            .border(1.dp, Palette.border, RoundedCornerShape(if (large) 7.dp else 5.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = if (large) 13.dp else 9.dp, vertical = if (large) 7.dp else 4.dp)
    )
}

@Composable
private fun ToolbarText(label: String, onClick: () -> Unit) = OutlinedChip(label, large = true, onClick = onClick)

@Composable
private fun ToolbarGroup(content: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

@Composable
private fun ToolbarDivider() {
    Box(Modifier.padding(horizontal = 10.dp).width(1.dp).height(22.dp).background(Palette.border))
}

/** 顶栏的轻量文字按钮（撤销等）：不用图标，直接写中文，小白也认得出。 */
@Composable
private fun QuietTextAction(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 13.sp, color = Palette.text)
    }
}

/** Borderless round icon button, same 36dp height as the run button. */
@Composable
private fun QuietAction(glyph: String, hint: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(glyph, fontSize = 17.sp, color = Palette.text)
    }
}

/** Device connection state as a dot on the logo, instead of a separate badge row. */
@Composable
private fun StatusDot(level: String, modifier: Modifier = Modifier) {
    val c = when (level) {
        "ok" -> Palette.ok
        "err" -> Palette.err
        "warn", "run" -> Palette.warn
        else -> Palette.textDim
    }
    Box(
        modifier.size(11.dp).clip(RoundedCornerShape(6.dp))
            .background(Palette.panel).padding(2.dp)
            .clip(RoundedCornerShape(4.dp)).background(c)
    )
}

/**
 * Project name that reads as a title until tapped (no box around it on the phone).
 * 改名走实时 save：实测失焦保存（onFocusChanged）在 Compose 焦点转移时不可靠，
 * 试过失焦+DisposableEffect 兜底仍丢数据；项目名很短，每字写盘的开销可忽略，可靠性优先。
 */
@Composable
private fun PlainNameField(value: String, onChange: (String) -> Unit) {
    androidx.compose.foundation.text.BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        textStyle = androidx.compose.ui.text.TextStyle(
            fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Palette.text
        ),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(Palette.accent),
        modifier = Modifier.fillMaxWidth().trackTextFocus()
    )
}

/**
 * Everything that used to sit in the toolbar, grouped so the menu reads like a table of contents
 * instead of a button dump.
 *
 * 用 ModalBottomSheet 而非 DropdownMenu：DropdownMenu 是 SubcomposeLayout，内容不能加滚动容器
 * （放 LazyColumn 崩 intrinsic measurement，放 Column+verticalScroll 崩 infinity constraints，
 * 真机两次实测）。底部抽屉自带滚动区与高度约束，菜单项再多也不会被屏幕截断且能滑动。
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun MoreMenu(state: StudioState) {
    var open by remember { mutableStateOf(false) }

    Box {
        QuietAction("⋯", "更多") { open = true }
        if (open) {
            androidx.compose.material3.ModalBottomSheet(
                onDismissRequest = { open = false },
                containerColor = Palette.panel
            ) {
                LazyColumn(
                    Modifier.fillMaxWidth().padding(bottom = 24.dp),
                    contentPadding = PaddingValues(bottom = 8.dp)
                ) {
                    item {
                        groupTitle("常用")
                        // 运行/停止从顶栏移到这里：顶栏不再常驻一个「随便跑跑」的按钮，
                        // 但能力保留，脚本改完仍能一键跑。
                        menuItem(
                            if (state.running) "停止运行" else "运行脚本",
                            Icons.Filled.PlayArrow
                        ) { open = false; if (state.running) state.stopRun() else state.run() }
                        menuItem("快速开始（选一条路）", Icons.Filled.PlayArrow) { open = false; state.openQuickStart() }
                        menuItem("保存", Icons.Filled.Done) { open = false; state.saveNow() }
                        menuItem("导出 JS", Icons.Filled.Share) { open = false; state.exportJs() }
                        menuItem("导出项目", Icons.Filled.Share) { open = false; state.exportProject() }
                        menuItem("载入示例", Icons.Filled.Star) { open = false; state.loadExample() }
                    }
                    item {
                        groupTitle("检查")
                        if (state.beginnerMode) {
                            menuItem("检查问题", Icons.Filled.Warning) { open = false; state.showPane(Pane.DIAG) }
                        } else {
                            menuItem("跑一遍测试", Icons.Filled.Check) { open = false; state.runTests() }
                            menuItem("诊断", Icons.Filled.Warning) { open = false; state.showPane(Pane.DIAG) }
                            menuItem("选择器体检", Icons.Filled.Search) { open = false; state.openAudit() }
                            menuItem("录制操作", Icons.Filled.PlayArrow) { open = false; state.openRecorder() }
                        }
                    }
                    item {
                        groupTitle("视图 / 项目")
                        menuItem(if (state.beginnerMode) "切换到完整模式" else "切换到简单模式", Icons.Filled.Settings) { open = false; state.changeBeginnerMode(!state.beginnerMode) }
                        menuItem("模板库", Icons.AutoMirrored.Filled.List) { open = false; state.openTemplates() }
                        menuItem("5 步图文教程", Icons.Filled.Info) { open = false; state.showGuide = true }
                        if (!state.beginnerMode) {
                            menuItem("导入 JS 脚本", Icons.Filled.Add) { open = false; state.importScript() }
                            menuItem("导入项目", Icons.Filled.Add) { open = false; state.importProject() }
                        }
                        menuItem("新建项目", Icons.Filled.AddCircle) { open = false; state.showNewProjectConfirm = true }
                    }
                }
            }
        }
    }
}

/** 底部菜单里的一个条目：图标 + 文案，触摸整行触发。 */
@Composable
private fun menuItem(label: String, icon: ImageVector, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label, fontSize = 11.5.sp, color = Palette.text) },
        leadingIcon = {
            Icon(
                icon,
                contentDescription = null,
                tint = Palette.textDim,
                modifier = Modifier.size(14.dp)
            )
        },
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 5.dp)
    )
}

/** 底部菜单的分组小标题。 */
@Composable
private fun groupTitle(title: String) {
    Text(
        title,
        fontSize = 9.sp,
        color = Palette.textDim,
        modifier = Modifier.padding(start = 18.dp, top = 8.dp, bottom = 2.dp)
    )
}

@Composable
private fun ScopeTabs(state: StudioState) {
    val project = state.repo.current
    val scope = state.repo.currentScope
    // 与「面板」「引导生成」分栏统一走 SectionTabs 分段样式：浅底条 + 选中卡浮起。
    // 模块可增删、数量不固定 → fill=false 紧凑排列，外层横向滚动。
    val tabs = buildList {
        add("root" to "主程序")
        project.modules.forEach { add(it.id to it.name.ifBlank { "未命名模块" }) }
    }
    val selectedId = when (scope) {
        is Scope.Module -> scope.id
        else -> "root"
    }
    SectionTabs(
        tabs = tabs,
        selected = selectedId,
        onSelect = { id ->
            if (id == "root") {
                state.repo.setScope(Scope.Root)
                state.setHint("")
            } else {
                state.repo.setScope(Scope.Module(id))
            }
        },
        fill = false,
        onDelete = { id ->
            project.modules.firstOrNull { it.id == id }?.let { m ->
                state.repo.removeModule(m.id)
                state.commit()
                state.toast("已删除模块：${m.name}（点顶栏「撤销」可恢复）")
            }
        }
    )
}

@Composable
private fun PaneTabs(state: StudioState, showDeviceTab: Boolean = true) {
    // Beginners get three panes with plain names; experts get the full toolbar.
    val tabs = if (state.beginnerMode) {
        listOf(
            Pane.RUN to "运行",
            Pane.DIAG to "检查问题",
            Pane.HELP to "帮助"
        )
    } else {
        listOf(
            Pane.CODE to "代码",
            Pane.RUN to "运行",
            Pane.TEST to "测试",
            Pane.DIAG to "诊断",
            Pane.DEVICE to "真机",
            Pane.AI to "抓包",
            Pane.HELP to "帮助"
        )
    }
    val visibleTabs = if (showDeviceTab) tabs else tabs.filter { it.first != Pane.DEVICE }
    // 统一走 SectionTabs（与「编辑」「引导生成」分栏同一套分段样式）。
    Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)) {
        SectionTabs(
            tabs = visibleTabs.map { (pane, label) -> pane.name to label },
            selected = state.pane.name,
            onSelect = { name ->
                Pane.entries.firstOrNull { it.name == name }?.let { state.showPane(it) }
            }
        )
    }
}

@Composable
fun ToastHost(state: StudioState) {
    val msg = state.toastText.value ?: return
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Text(
            msg,
            fontSize = 11.5.sp,
            color = Palette.text,
            modifier = Modifier.padding(bottom = 40.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Palette.panelAlt)
                .border(1.dp, Palette.border, RoundedCornerShape(6.dp))
                .padding(horizontal = 12.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun PaletteColumn(state: StudioState, modifier: Modifier, wideLayout: Boolean = false) {
    val project = state.repo.current
    Column(modifier.border(width = 1.dp, color = Palette.borderSoft).background(Palette.panel)) {
        PalettePanel(
            onAdd = { state.addBlock(it) },
            modifier = Modifier.weight(1f),
            beginner = state.beginnerMode,
            onSwitchToAdvanced = { state.changeBeginnerMode(false) },
            // Drag only when palette and canvas are on screen together (wide layout). On the
            // phone layout they are separate sheets, so there is nothing to drop onto.
            drag = if (wideLayout) state.paletteDrag else null,
            longPressDrag = state.platformRef.name == "android",
            onDrop = { type, target -> state.dropBlock(type, target) },
            searchFocusTick = state.paletteSearchTick
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val totalBlocks = com.autojs6.studio.model.TreeOps.count(project.root.children["body"].orEmpty()) +
                project.modules.sumOf { com.autojs6.studio.model.TreeOps.count(it.children["body"].orEmpty()) }
            Text("$totalBlocks 块", fontSize = 10.sp, color = Palette.textDim)
            Text("${project.modules.size} 模块", fontSize = 10.sp, color = Palette.textDim)
            Text("${project.tests.size} 测试", fontSize = 10.sp, color = Palette.textDim)
        }
    }
}

@Composable
private fun CanvasColumn(state: StudioState, modifier: Modifier, wideLayout: Boolean = false) {
    val project = state.repo.current
    val selected = state.repo.selectedId
    Column(modifier.background(Palette.bg)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 标签区占剩余宽度并在内部横向滚动。以前它没有 weight，horizontalScroll 会吃掉整行宽度，
            // 把右侧的「+ 模块」挤出屏幕，模块多一点或手机上就看不到按钮了。
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ScopeTabs(state)
            }
            Spacer(Modifier.width(8.dp))
            if (state.statusHint.isNotEmpty()) {
                Text(state.statusHint, fontSize = 10.sp, color = Palette.textDim, maxLines = 1, modifier = Modifier.widthIn(max = 160.dp))
                Spacer(Modifier.width(8.dp))
            }
            SmallButton("+ 模块") {
                state.repo.addModule(state.repo.nextModuleName())
                state.commit()
            }
        }
        Box(Modifier.weight(1f)) {
            CanvasPanel(
                repo = state.repo,
                project = project,
                selectedId = selected,
                onAdd = { state.addBlock(it) },
                onPick = { blockId, key, kind -> state.openPicker(blockId, key, kind) },
                onCommit = { state.commit() },
                modifier = Modifier.fillMaxSize(),
                beginner = state.beginnerMode,
                onTemplates = { state.openTemplates() },
                onShowPalette = { state.mobileSheet = MobileSheet.PALETTE },
                onShowGuide = { state.showGuide = true },
                drag = if (wideLayout) state.paletteDrag else null
            )
        }
    }
}

@Composable
private fun PaneColumn(state: StudioState, modifier: Modifier, showDeviceTab: Boolean = true) {
    Column(modifier.border(width = 1.dp, color = Palette.borderSoft).background(Palette.panel)) {
        PaneTabs(state, showDeviceTab)
        Box(Modifier.weight(1f)) {
            when (state.pane) {
                Pane.CODE -> CodePane(state, Modifier.fillMaxSize())
                Pane.RUN -> RunPane(state, Modifier.fillMaxSize(), beginner = state.beginnerMode)
                Pane.TEST -> TestPane(state, Modifier.fillMaxSize())
                Pane.DIAG -> DiagPane(state, Modifier.fillMaxSize(), beginner = state.beginnerMode)
                Pane.DEVICE -> DevicePane(state, Modifier.fillMaxSize())
                Pane.AI -> AiTrafficPane(state, Modifier.fillMaxSize())
                Pane.HELP -> HelpPane(
                    Modifier.fillMaxSize(),
                    beginner = state.beginnerMode,
                    onGuide = { state.showGuide = true },
                    onTemplates = { state.openTemplates() }
                )
            }
        }
    }
}

@Composable
private fun PhoneyTabs(state: StudioState) {
    // 顶部三个主分栏。选中态与各分栏子标签同一套观感：强调色淡填充 + 细描边 + 强调色文字。
    Row(
        Modifier.fillMaxWidth().background(Palette.panel).padding(horizontal = 10.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(10.dp)).background(Palette.panelAlt).padding(3.dp)
    ) {
        listOf(
            MobileSheet.CANVAS to "编辑（画布 + 积木）",
            MobileSheet.PANE to "面板",
            MobileSheet.DEVICE to "引导生成"
        ).forEach { (sheet, label) ->
            // 编辑模式下画布与积木同屏；CANVAS/PALETTE 都算「编辑」
            val active = when (sheet) {
                MobileSheet.CANVAS -> state.mobileSheet == MobileSheet.CANVAS || state.mobileSheet == MobileSheet.PALETTE
                else -> state.mobileSheet == sheet
            }
            Box(
                Modifier.weight(1f).height(32.dp).clip(RoundedCornerShape(8.dp))
                    .background(if (active) Palette.accent.copy(alpha = 0.16f) else Color.Transparent)
                    .border(
                        width = if (active) 1.dp else 0.dp,
                        color = if (active) Palette.accent.copy(alpha = 0.55f) else Color.Transparent,
                        shape = RoundedCornerShape(8.dp)
                    )
                    .clickable { state.mobileSheet = sheet },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label,
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    color = if (active) Palette.accent else Palette.textDim
                )
            }
        }
    }
}

/** 生成结果的摘要与代码预览；新脚本导出为默认操作。 */
@Composable
private fun StepPreviewDialog(state: StudioState) {
    var runtimeOpen by remember(state.stepPreviewOpen) { mutableStateOf(false) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { state.stepperCancelPreview() },
        title = { Text("脚本预览", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Palette.text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text(state.stepPreviewSummary, fontSize = 11.sp, color = Palette.textDim)

                // 先给用户看自己录了什么，再看生成代码；运行时库放最后并默认折叠。
                if (state.stepEntries.isNotEmpty()) {
                    Text("步骤清单", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        state.stepEntries.forEachIndexed { index, entry ->
                            val kind = if (entry is com.autojs6.studio.step.NodeTapStep) "点击" else "模板"
                            Text(
                                "#${index + 1} [$kind] ${entry.label}",
                                fontSize = 9.5.sp, color = Palette.textDim
                            )
                        }
                    }
                }

                Text("生成的流程代码", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                val flowCode = state.stepPreviewFlowCode
                Text(
                    flowCode.take(8000) + if (flowCode.length > 8000) "\n…（流程代码已截断，保存时会写完整脚本）" else "",
                    fontSize = 9.sp, color = Palette.text, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    modifier = Modifier.fillMaxWidth().background(Palette.codeBg).padding(8.dp)
                )

                if (state.stepPreviewRuntimeLines > 0) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(Palette.codeBg)
                            .clickable { runtimeOpen = !runtimeOpen }.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "运行时库（${state.stepPreviewRuntimeLines} 行，已折叠）",
                            fontSize = 10.sp, color = Palette.textDim, modifier = Modifier.weight(1f)
                        )
                        Text(if (runtimeOpen) "▴ 收起" else "▾ 展开", fontSize = 9.sp, color = Palette.accent)
                    }
                    if (runtimeOpen) {
                        val runtime = state.stepPreviewRuntimeCode
                        Text(
                            runtime.take(20000) + if (runtime.length > 20000) "\n…（运行时库预览已截断）" else "",
                            fontSize = 8.sp, color = Palette.textDim,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            modifier = Modifier.fillMaxWidth().background(Palette.codeBg).padding(8.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Text("保存为新 JS", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Palette.accent,
                modifier = Modifier.clickable { state.stepperSaveNewScript() }.padding(8.dp))
        },
        dismissButton = {
            Row {
                Text("复制代码", fontSize = 12.sp, color = Palette.accent,
                    modifier = Modifier.clickable { state.stepperCopyPreviewCode() }.padding(8.dp))
                Text("替换当前工程…", fontSize = 12.sp, color = Palette.warn,
                    modifier = Modifier.clickable { state.stepperRequestReplaceCurrent() }.padding(8.dp))
                Text("取消", fontSize = 12.sp, color = Palette.textDim,
                    modifier = Modifier.clickable { state.stepperCancelPreview() }.padding(8.dp))
            }
        },
        containerColor = Palette.card
    )
}

/** 生成失败等必须可见的错误：独立弹窗，不受当前滚动位置影响。 */
@Composable
private fun StepErrorDialog(state: StudioState) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { state.stepperDismissError() },
        title = { Text("还不能生成脚本", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Palette.text) },
        text = { Text(state.stepErrorDialog, fontSize = 12.sp, color = Palette.textDim) },
        confirmButton = {
            Text("知道了", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Palette.accent,
                modifier = Modifier.clickable { state.stepperDismissError() }.padding(8.dp))
        },
        containerColor = Palette.card
    )
}

@Composable
private fun StepReplaceConfirm(state: StudioState) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { state.stepReplaceConfirmOpen = false },
        title = { Text("替换当前工程？", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Palette.text) },
        text = { Text("当前工程将被交互脚本替换。替换后可使用撤销恢复。", fontSize = 12.sp, color = Palette.textDim) },
        confirmButton = {
            Text("确认替换", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Palette.warn,
                modifier = Modifier.clickable { state.stepperConfirmReplaceCurrent() }.padding(8.dp))
        },
        dismissButton = {
            Text("返回预览", fontSize = 13.sp, color = Palette.textDim,
                modifier = Modifier.clickable { state.stepReplaceConfirmOpen = false }.padding(8.dp))
        },
        containerColor = Palette.card
    )
}

/** 丢弃分步搭建中的步骤前显式确认。 */
@Composable
private fun StepDiscardConfirm(state: StudioState) {
    val switchingApp = state.stepDiscardConfirmForApp
    // 重复选同一个 App 也会清空步骤：文案要说清是「重新启动」而不是「切换」。
    val sameApp = switchingApp && state.stepPendingAppPkg == state.stepTargetPkg
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { state.stepperCancelDiscard() },
        title = {
            Text(
                when {
                    !switchingApp -> "清空已录步骤？"
                    sameApp -> "重新启动并清空步骤？"
                    else -> "切换目标 App？"
                },
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Palette.text
            )
        },
        text = {
            Text(
                when {
                    !switchingApp -> "这会删除当前 ${state.stepEntries.size} 个步骤，无法从此流程恢复。"
                    sameApp -> "重新启动 ${state.stepPendingAppLabel.ifBlank { state.stepPendingAppPkg }} 会丢弃当前 ${state.stepEntries.size} 步。"
                    else -> "切换到 ${state.stepPendingAppLabel.ifBlank { state.stepPendingAppPkg }} 会丢弃当前 ${state.stepEntries.size} 步。"
                },
                fontSize = 12.sp, color = Palette.textDim
            )
        },
        confirmButton = {
            Text(
                when {
                    !switchingApp -> "清空"
                    sameApp -> "丢弃并重新启动"
                    else -> "丢弃并切换"
                },
                fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Palette.accent,
                modifier = Modifier.clickable { state.stepperConfirmDiscard() }.padding(8.dp)
            )
        },
        dismissButton = {
            Text("保留步骤", fontSize = 13.sp, color = Palette.textDim,
                modifier = Modifier.clickable { state.stepperCancelDiscard() }.padding(8.dp))
        },
        containerColor = Palette.card
    )
}

/** 「新建项目」确认：清空画布前显式确认，防误触丢工作。 */
@Composable
private fun NewProjectConfirm(state: StudioState) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { state.showNewProjectConfirm = false },
        title = { Text("新建空项目？", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Palette.text) },
        text = {
            Text(
                "当前画布会被清空。误触了可以点顶栏「撤销」找回。",
                fontSize = 12.sp, color = Palette.textDim
            )
        },
        confirmButton = {
            Text(
                "新建",
                fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Palette.accent,
                modifier = Modifier.clickable {
                    state.showNewProjectConfirm = false
                    state.newProject()
                }.padding(8.dp)
            )
        },
        dismissButton = {
            Text(
                "取消", fontSize = 13.sp, color = Palette.textDim,
                modifier = Modifier.clickable { state.showNewProjectConfirm = false }.padding(8.dp)
            )
        },
        containerColor = Palette.card
    )
}
