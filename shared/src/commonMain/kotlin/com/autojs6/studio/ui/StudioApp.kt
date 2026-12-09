package com.autojs6.studio.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.diagnose.Level
import com.autojs6.studio.model.Scope
import com.autojs6.studio.platform.systemBarPadding
import com.autojs6.studio.ui.canvas.CanvasPanel
import com.autojs6.studio.ui.components.Badge
import com.autojs6.studio.ui.components.Divider
import com.autojs6.studio.ui.components.SectionTabs
import com.autojs6.studio.ui.components.badgeKindOf
import com.autojs6.studio.ui.fields.LocalTextFocusTracker
import com.autojs6.studio.ui.fields.trackTextFocus
import com.autojs6.studio.ui.palette.PalettePanel
import com.autojs6.studio.ui.panes.CodePane
import com.autojs6.studio.ui.panes.DevicePane
import com.autojs6.studio.ui.panes.DiagPane
import com.autojs6.studio.ui.panes.HelpPane
import com.autojs6.studio.ui.panes.RunPane
import com.autojs6.studio.ui.panes.SmallButton
import com.autojs6.studio.ui.panes.StepGuideScreen

@Composable
fun StudioApp(state: StudioState) {
    CompositionLocalProvider(LocalTextFocusTracker provides state.textFocusTracker) {
        StudioAppContent(state)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StudioAppContent(state: StudioState) {
    var mobilePaletteSheetOpen by remember { mutableStateOf(false) }

    // 兼容外部触发切换到 PALETTE（例如空画布引导卡「点下方的积木」）
    LaunchedEffect(state.mobileSheet) {
        if (state.mobileSheet == MobileSheet.PALETTE) {
            mobilePaletteSheetOpen = true
            state.mobileSheet = MobileSheet.CANVAS
        }
    }

    // 手机上「面板」分栏不含真机页签。若此前停在真机页，先归位到运行页；
    // 归一化放到副作用里，避免在组合期写状态触发额外重组（Compose“backwards write”）。
    LaunchedEffect(state.mobileSheet, state.pane) {
        if (state.mobileSheet == MobileSheet.PANE && state.pane == Pane.DEVICE) {
            state.showPane(Pane.RUN)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Palette.bg)
            .systemBarPadding()
            .studioShortcuts(state)
    ) {
        // 桌面端分步搭建全屏页：隐藏顶栏和主工作区，专注流程本身。
        // 手机端已把它提升为底部导航的独立分栏（MobileSheet.STEP），不再用全屏页盖住导航。
        if (state.stepFullscreen && state.deviceTab == "guide" && state.platformRef.name != "android") {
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
                    if (state.mobileSheet == MobileSheet.STEP) {
                        // 宽屏手机/平板也走独立分步搭建分栏；桌面因为 stepFullscreen 已在上面接管，不会到这里。
                        StepGuideScreen(
                            state,
                            Modifier.fillMaxSize(),
                            onExit = { state.mobileSheet = MobileSheet.DEVICE }
                        )
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            // 可拖拽三栏：左 196~340dp、右 320~560dp；拖到下限以下即折叠（画布专注），再往外拖即展开。
                            var leftW by remember { mutableStateOf(248f) }
                            var rightW by remember { mutableStateOf(412f) }
                            Row(Modifier.weight(1f).fillMaxWidth()) {
                                if (leftW > 0f) PaletteColumn(state, Modifier.width(leftW.dp).fillMaxHeight(), wideLayout = true)
                                ResizeHandle { d -> leftW = resizePanel(leftW, d, 196f, 340f) }
                                CanvasColumn(state, Modifier.weight(1f).fillMaxHeight(), wideLayout = true)
                                ResizeHandle { d -> rightW = resizePanel(rightW, -d, 320f, 560f) }
                                if (rightW > 0f) PaneColumn(state, Modifier.width(rightW.dp).fillMaxHeight())
                            }
                        }
                    }
                } else {
                    // 手机/窄屏布局：底部导航栏单手切换；画布占满全屏，右下角悬浮「+ 积木」唤起底部抽屉。
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            when (state.mobileSheet) {
                                MobileSheet.STEP -> {
                                    // 分步搭建已升为一级分栏：保留底部导航，随时可切走/切回。
                                    StepGuideScreen(state, Modifier.fillMaxSize())
                                }
                                MobileSheet.DEVICE -> {
                                    DevicePane(state, Modifier.fillMaxSize())
                                }
                                MobileSheet.PANE -> {
                                    PaneColumn(
                                        state,
                                        Modifier.fillMaxSize(),
                                        showDeviceTab = false,
                                        pane = if (state.pane == Pane.DEVICE) Pane.RUN else state.pane
                                    )
                                }
                                else -> {
                                    CanvasColumn(
                                        state,
                                        Modifier.fillMaxSize(),
                                        wideLayout = false,
                                        onOpenPalette = { mobilePaletteSheetOpen = true }
                                    )
                                    // 悬浮「+ 添加积木」按钮：画布全屏呼吸，需要加积木时随手呼出
                                    Surface(
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(end = 16.dp, bottom = 16.dp),
                                        shape = RoundedCornerShape(999.dp),
                                        color = Palette.accent,
                                        shadowElevation = 6.dp
                                    ) {
                                        Row(
                                            Modifier
                                                .clickable { mobilePaletteSheetOpen = true }
                                                .padding(horizontal = 16.dp, vertical = 11.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Add,
                                                contentDescription = null,
                                                tint = Palette.onAccent,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Text(
                                                "添加积木",
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Palette.onAccent
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        MobileBottomBar(state)
                    }

                    if (mobilePaletteSheetOpen) {
                        ModalBottomSheet(
                            onDismissRequest = { mobilePaletteSheetOpen = false },
                            containerColor = Palette.panel
                        ) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 380.dp, max = 560.dp)
                            ) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "添加积木",
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Palette.text,
                                        modifier = Modifier.weight(1f)
                                    )
                                    SmallButton("完成") { mobilePaletteSheetOpen = false }
                                }
                                PaletteColumn(
                                    state = state,
                                    modifier = Modifier.weight(1f).fillMaxWidth().padding(bottom = 44.dp),
                                    wideLayout = false,
                                    onBlockAdded = { state.toast("已添加积木到画布") }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // ---- 弹层与全局浮层 ----
    when (state.overlay) {
        Overlay.PICKER -> PickerOverlay(state)
        Overlay.AUDIT -> AuditOverlay(state)
        Overlay.RECORDER -> RecorderOverlay(state)
        Overlay.GUIDE -> QuickStart(state)
        Overlay.NONE -> Unit
    }

    if (state.showTemplatePicker) TemplateOverlay(state)
    if (state.showGuide) GuideOverlay(state)
    if (state.showNewProjectConfirm) NewProjectConfirm(state)
    if (state.stepDiscardConfirmOpen) StepDiscardConfirm(state)
    if (state.stepPreviewOpen) StepPreviewDialog(state)
    if (state.stepReplaceConfirmOpen) StepReplaceConfirm(state)
    if (state.stepErrorDialog.isNotBlank()) StepErrorDialog(state)
    if (state.deviceScriptsDialogOpen) com.autojs6.studio.ui.panes.DeviceScriptsDialog(state)
    state.pendingRiskyTool?.let { (tool, _) -> RiskyToolConfirm(state, tool) }

    DragGhost(state)
    ToastHost(state)
}

/** 高危 MCP 工具的全局确认：快捷按钮 / 工具卡片 / 手填表单共用同一道闸。 */
@Composable
private fun RiskyToolConfirm(state: StudioState, tool: String) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { state.cancelPendingRiskyTool() },
        containerColor = Palette.card,
        title = { Text("确认执行高危工具？", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Palette.text) },
        text = {
            Text(
                when (tool) {
                    "script_stop_all" -> "这会立即停止手机上所有正在运行的 AutoJs6 脚本，正在跑的自动化任务会中断。确定继续吗？"
                    else -> "「$tool」可能会修改手机上的文件、结束进程或执行命令，确定要运行吗？"
                },
                fontSize = 12.5.sp,
                color = Palette.text,
                lineHeight = 19.sp
            )
        },
        confirmButton = {
            com.autojs6.studio.ui.panes.SmallButton("仍然执行", com.autojs6.studio.ui.panes.ButtonVariant.Danger) {
                state.confirmPendingRiskyTool()
            }
        },
        dismissButton = {
            com.autojs6.studio.ui.panes.SmallButton("取消") { state.cancelPendingRiskyTool() }
        }
    )
}

/** 拖拽积木时的轻量跟随标签。 */
@Composable
private fun DragGhost(state: StudioState) {
    val drag = state.paletteDrag
    val type = drag.draggingType ?: return
    val def = com.autojs6.studio.catalog.Catalog.byType(type) ?: return
    val density = androidx.compose.ui.platform.LocalDensity.current
    val p = drag.pointer
    val ok = drag.target != null
    Surface(
        modifier = Modifier.offset(
            with(density) { (p.x + 12f).toDp() },
            with(density) { (p.y + 8f).toDp() }
        ),
        shape = RoundedCornerShape(8.dp),
        color = if (ok) Palette.accent else Palette.card,
        border = BorderStroke(1.dp, if (ok) Palette.accent else Palette.border),
        shadowElevation = 6.dp
    ) {
        Text(
            com.autojs6.studio.catalog.Catalog.cleanName(def) + if (ok) "" else " · 拖到画布",
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (ok) Palette.onAccent else Palette.text,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }
}

/**
 * 极简顶栏：
 * - 宽屏：品牌标 + 无边框内联项目名 | 留白 | 真机状态 + 分步搭建 + 撤销/保存/更多 + 唯一主按钮「运行」
 * - 窄屏：品牌标(带连接绿点) + 项目名 & 连接态 | 主按钮「运行」 + 撤销 + 更多
 */
@Composable
private fun TopBar(state: StudioState) {
    val project = state.repo.current
    var name by remember(project.name) { mutableStateOf(project.name) }

    Column(Modifier.fillMaxWidth().background(Palette.panel)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth < 820.dp) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box {
                        BrandMark()
                        StatusDot(state.deviceStatusLevel, Modifier.align(Alignment.BottomEnd))
                    }
                    Column(Modifier.weight(1f)) {
                        PlainNameField(name) { name = it; state.renameProject(it) }
                        Text(
                            state.deviceStatusText,
                            fontSize = 10.5.sp,
                            color = when (state.deviceStatusLevel) {
                                "ok" -> Palette.ok
                                "err" -> Palette.err
                                "warn", "run" -> Palette.accent
                                else -> Palette.textDim
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.clickable { state.openDeviceConnection() }
                        )
                    }
                    RunPrimaryButton(state, compact = true)
                    QuietTextAction("撤销") { state.undo() }
                    MoreMenu(state)
                }
            } else {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    BrandMark()
                    TitleNameField(
                        value = name,
                        onChange = { name = it; state.renameProject(it) },
                        modifier = Modifier.widthIn(min = 140.dp, max = 260.dp)
                    )
                    Spacer(Modifier.weight(1f))

                    // 真机状态胶囊（点击直达连接配置）
                    Box(
                        Modifier
                            .heightIn(min = 32.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { state.openDeviceConnection() }
                            .padding(horizontal = 2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Badge(state.deviceStatusText, badgeKindOf(state.deviceStatusLevel))
                    }

                    // 常用引导入口
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Palette.panelAlt,
                        border = BorderStroke(1.dp, Palette.borderSoft)
                    ) {
                        Row(
                            Modifier
                                .height(34.dp)
                                .clickable { state.openQuickStart() }
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Home,
                                contentDescription = null,
                                tint = Palette.accent,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                "快速开始",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = Palette.text
                            )
                        }
                    }

                    Box(Modifier.width(1.dp).height(20.dp).background(Palette.borderSoft))

                    QuietTextAction("撤销") { state.undo() }
                    QuietTextAction("保存") { state.saveNow() }
                    MoreMenu(state, wide = true)

                    // 唯一视觉焦点主按钮：运行 / 停止
                    RunPrimaryButton(state, compact = false)
                }
            }
        }
        Divider()
    }
}

@Composable
private fun RunPrimaryButton(state: StudioState, compact: Boolean) {
    val running = state.running
    val bg = if (running) Palette.err else Palette.accent
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = bg,
        shadowElevation = if (running) 0.dp else 2.dp
    ) {
        Row(
            Modifier
                .height(34.dp)
                .clickable { if (running) state.stopRun() else state.run() }
                .padding(horizontal = if (compact) 12.dp else 15.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (running) {
                // 运行中呼吸点：真机执行中的直观信号
                val pulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "run")
                val a by pulse.animateFloat(
                    0.35f, 1f,
                    androidx.compose.animation.core.infiniteRepeatable(
                        androidx.compose.animation.core.tween(800),
                        androidx.compose.animation.core.RepeatMode.Reverse
                    ),
                    label = "runDot"
                )
                Box(Modifier.size(7.dp).clip(CircleShape).background(Palette.onAccent.copy(alpha = a)))
            }
            Icon(
                imageVector = if (running) Icons.Filled.Close else Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = Palette.onAccent,
                modifier = Modifier.size(16.dp)
            )
            Text(
                if (running) "停止" else "运行",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = Palette.onAccent
            )
        }
    }
}

@Composable
private fun BrandMark() {
    Box(
        Modifier
            .size(30.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Palette.accent),
        contentAlignment = Alignment.Center
    ) {
        Text("A6", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Palette.onAccent)
    }
}

/** 桌面顶栏无框文档标题：平时干净如标题，聚焦时才显轻底色和细边框。 */
@Composable
private fun TitleNameField(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier
            .clip(shape)
            .background(if (focused) Palette.codeBg else Color.Transparent)
            .border(
                width = if (focused) 1.dp else 0.dp,
                color = if (focused) Palette.accent else Color.Transparent,
                shape = shape
            )
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        if (value.isEmpty()) {
            Text("未命名项目", fontSize = 14.sp, color = Palette.textDim)
        }
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = Palette.text
            ),
            cursorBrush = SolidColor(Palette.accent),
            modifier = Modifier
                .fillMaxWidth()
                .trackTextFocus()
                .onFocusChanged { focused = it.isFocused }
        )
    }
}

@Composable
private fun QuietTextAction(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .height(34.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = Palette.textDim)
    }
}

@Composable
private fun StatusDot(level: String, modifier: Modifier = Modifier) {
    val c = when (level) {
        "ok" -> Palette.ok
        "err" -> Palette.err
        "warn", "run" -> Palette.warn
        else -> Palette.textDim
    }
    Box(
        modifier
            .size(11.dp)
            .clip(CircleShape)
            .background(Palette.panel)
            .padding(2.dp)
            .clip(CircleShape)
            .background(c)
    )
}

@Composable
private fun PlainNameField(value: String, onChange: (String) -> Unit) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
        if (value.isEmpty()) {
            Text(
                "未命名项目",
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = Palette.textDim
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = Palette.text
            ),
            cursorBrush = SolidColor(Palette.accent),
            modifier = Modifier.fillMaxWidth().trackTextFocus()
        )
    }
}

/** 分组清晰的操作菜单抽屉（避免 DropdownMenu 在窄屏和滚动容器中崩溃）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MoreMenu(state: StudioState, wide: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    if (LibraryUi.open) ProjectLibraryDialog(state)

    Box(
        Modifier
            .size(34.dp)
            .clip(CircleShape)
            .clickable { open = true },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Filled.MoreVert,
            contentDescription = "更多操作",
            tint = Palette.textDim,
            modifier = Modifier.size(20.dp)
        )
    }

    if (open) {
        MenuContainer(wide = wide, onDismiss = { open = false }) {
            LazyColumn(
                Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 64.dp)
            ) {
                item {
                    MenuGroupTitle("常用脚本操作")
                    MenuActionRow("保存项目", "快捷键 Ctrl+S", Icons.Filled.Done) {
                        open = false; state.saveNow()
                    }
                    MenuActionRow("导出为 JS 脚本", "生成 AutoJs6 脚本（Ctrl+E）", Icons.Filled.Share) {
                        open = false; state.exportJs()
                    }
                    MenuActionRow("导入 JS 脚本", "自动转为可视化积木", Icons.Filled.Add) {
                        open = false; state.importScript()
                    }
                    MenuActionRow("导入脚本到分步编辑", "把本地 .js / .json 拆成可换锚点的步骤", Icons.Filled.Edit) {
                        open = false; state.stepperImportFromLocalScript()
                    }
                    MenuActionRow("手机端脚本同步", "从手机拉取或推送保存", Icons.Filled.Share) {
                        open = false; state.openDeviceScriptsDialog()
                    }
                    MenuActionRow("新建空项目", "清空画布重新开始", Icons.Filled.AddCircle) {
                        open = false; state.showNewProjectConfirm = true
                    }
                }
                item {
                    Divider(Modifier.padding(vertical = 6.dp, horizontal = 16.dp))
                    MenuGroupTitle("真机与调试")
                    if (state.beginnerMode) {
                        MenuActionRow("检查问题", "排查脚本中可能的隐患", Icons.Filled.Warning) {
                            open = false; state.showPane(Pane.DIAG)
                        }
                    } else {
                        MenuActionRow("选择器体检", "逐条核验真机控件定位（F8）", Icons.Filled.Search) {
                            open = false; state.openAudit()
                        }
                        MenuActionRow("脚本诊断", "静态检查与运行排错（F7）", Icons.Filled.Warning) {
                            open = false; state.showPane(Pane.DIAG)
                        }
                        MenuActionRow("真机操作录制", "把手机点击转成积木（F9）", Icons.Filled.PlayArrow) {
                            open = false; state.openRecorder()
                        }
                        if (state.onFloatingBarToggle != null) {
                            MenuActionRow(
                                if (state.floatingBarOn) "关闭悬浮控制条" else "开启悬浮控制条",
                                "切到目标 App 时浮窗遥控与记步",
                                Icons.Filled.PlayArrow
                            ) {
                                open = false; state.setFloatingBar(!state.floatingBarOn)
                            }
                        }
                    }
                }
                item {
                    Divider(Modifier.padding(vertical = 6.dp, horizontal = 16.dp))
                    MenuGroupTitle("模板与工程文件")
                    MenuActionRow("模板库", "套用现成脚本快速上手", Icons.AutoMirrored.Filled.List) {
                        open = false; state.openTemplates()
                    }
                    MenuActionRow("项目库", "切换 / 新建 / 复制 / 删除本机项目", Icons.AutoMirrored.Filled.List) {
                        open = false; state.openProjectLibrary()
                    }
                    MenuActionRow("快速开始主页", "选模板、真机搭建或空画布", Icons.Filled.Home) {
                        open = false; state.openQuickStart()
                    }
                    if (!state.beginnerMode) {
                        MenuActionRow("导出项目 JSON", "保存为可再编辑的工程文件", Icons.Filled.Share) {
                            open = false; state.exportProject()
                        }
                        MenuActionRow("导入项目 JSON", "从工程文件恢复项目", Icons.Filled.Add) {
                            open = false; state.importProject()
                        }
                    }
                }
                item {
                    Divider(Modifier.padding(vertical = 6.dp, horizontal = 16.dp))
                    MenuGroupTitle("偏好与帮助")
                    MenuActionRow(
                        "主题：${state.themeMode.label}",
                        "点击切换为「${state.themeMode.next().label}」（跟随系统 → 浅色 → 暗色）",
                        Icons.Filled.Settings
                    ) {
                        state.cycleThemeMode()
                    }
                    MenuActionRow(
                        if (state.beginnerMode) "切换到完整模式" else "切换到简单模式",
                        if (state.beginnerMode) "显示代码、真机与全部积木" else "隐藏高级项，只保留入门常用功能",
                        Icons.Filled.Settings
                    ) {
                        open = false; state.changeBeginnerMode(!state.beginnerMode)
                    }
                    MenuActionRow("使用帮助与 5 步教程", "快速了解使用技巧与离线文档", Icons.Filled.Info) {
                        open = false; state.showGuide = true
                    }
                }
            }
        }
    }
}

/** 拖拽调宽：折叠态（0）向外拖超过 40dp 即恢复到下限；低于下限 - 60dp 则折叠。 */
internal fun resizePanel(cur: Float, deltaDp: Float, min: Float, max: Float): Float {
    val next = cur + deltaDp
    return when {
        cur == 0f -> if (next >= 40f) min else 0f
        next < min - 60f -> 0f
        else -> next.coerceIn(min, max)
    }
}

/** 6dp 隐形热区的分隔条：静止 1dp 细线，悬停/拖动时高亮为 2dp accent 线。 */
@Composable
private fun ResizeHandle(onDragDp: (Float) -> Unit) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    val active = hovered || dragging
    Box(
        Modifier
            .width(6.dp)
            .fillMaxHeight()
            .hoverable(interaction)
            .draggable(
                orientation = androidx.compose.foundation.gestures.Orientation.Horizontal,
                state = androidx.compose.foundation.gestures.rememberDraggableState { px ->
                    onDragDp(with(density) { px.toDp().value })
                },
                onDragStarted = { dragging = true },
                onDragStopped = { dragging = false }
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.width(if (active) 2.dp else 1.dp).fillMaxHeight()
                .background(if (active) Palette.accent else Palette.borderSoft)
        )
    }
}

/** C5 项目库：当前项目置顶，其余可切换 / 删除（二次确认）。 */
@Composable
private fun ProjectLibraryDialog(state: StudioState) {
    var confirmDelete by remember { mutableStateOf<String?>(null) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { state.closeProjectLibrary() },
        containerColor = Palette.card,
        title = { Text("项目库", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Palette.text) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("当前：${state.repo.current.name}", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = Palette.accent)
                if (LibraryUi.entries.isEmpty()) Text("库里还没有其他项目。", fontSize = 11.5.sp, color = Palette.textDim)
                LibraryUi.entries.forEach { e ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("${e.name} · ${e.blockCount} 块", fontSize = 12.sp, color = Palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (e.deviceScriptPath.isNotBlank()) Text(e.deviceScriptPath, fontSize = 10.5.sp, color = Palette.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (confirmDelete == e.slot) {
                            com.autojs6.studio.ui.panes.SmallButton("确认删除", com.autojs6.studio.ui.panes.ButtonVariant.Danger) {
                                state.deleteLibraryProject(e.slot); confirmDelete = null
                            }
                            com.autojs6.studio.ui.panes.SmallButton("取消") { confirmDelete = null }
                        } else {
                            com.autojs6.studio.ui.panes.SmallButton("切换", primary = true) { state.switchProject(e.slot) }
                            com.autojs6.studio.ui.panes.SmallButton("删除", com.autojs6.studio.ui.panes.ButtonVariant.Ghost) { confirmDelete = e.slot }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                com.autojs6.studio.ui.panes.SmallButton("新建项目", primary = true) { state.newLibraryProject() }
                com.autojs6.studio.ui.panes.SmallButton("复制当前") { state.duplicateCurrentProject() }
                com.autojs6.studio.ui.panes.SmallButton("关闭") { state.closeProjectLibrary() }
            }
        }
    )
}

/** 宽屏：锚定右上角的悬浮面板（鼠标动线）；窄屏/手机：底部抽屉。 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun MenuContainer(wide: Boolean, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    if (wide) {
        androidx.compose.ui.window.Popup(
            alignment = Alignment.TopEnd,
            offset = androidx.compose.ui.unit.IntOffset(0, 40),
            onDismissRequest = onDismiss,
            properties = androidx.compose.ui.window.PopupProperties(focusable = true)
        ) {
            Surface(
                modifier = Modifier.width(340.dp).heightIn(max = 560.dp),
                shape = RoundedCornerShape(currentStudioStyle.shapeLg),
                color = Palette.card,
                shadowElevation = 12.dp,
                border = androidx.compose.foundation.BorderStroke(1.dp, Palette.borderSoft)
            ) { content() }
        }
    } else {
        ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Palette.panel) { content() }
    }
}

@Composable
private fun MenuGroupTitle(title: String) {
    Text(
        title,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        color = Palette.textDim,
        modifier = Modifier.padding(start = 20.dp, top = 8.dp, bottom = 4.dp)
    )
}

@Composable
private fun MenuActionRow(title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(Palette.panelAlt),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = Palette.text, modifier = Modifier.size(18.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = Palette.text)
            if (subtitle.isNotBlank()) {
                Text(subtitle, fontSize = 11.sp, color = Palette.textDim)
            }
        }
    }
}

/** 手机端底部导航栏：4 个一级入口（画布/工作台/真机/分步搭建），单手直达。 */
@Composable
private fun MobileBottomBar(state: StudioState) {
    val issueErrors = state.issues.count { it.level == Level.ERROR }
    val connected = state.deviceStatusLevel == "ok" || state.deviceInfo != null
    Column(Modifier.fillMaxWidth().background(Palette.panel)) {
        Divider()
        Row(
            Modifier
                .fillMaxWidth()
                .height(50.dp)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BottomNavItem(
                label = "画布",
                icon = Icons.Filled.Edit,
                selected = state.mobileSheet == MobileSheet.CANVAS || state.mobileSheet == MobileSheet.PALETTE,
                modifier = Modifier.weight(1f)
            ) { state.mobileSheet = MobileSheet.CANVAS }

            BottomNavItem(
                label = "工作台",
                icon = Icons.Filled.PlayArrow,
                selected = state.mobileSheet == MobileSheet.PANE,
                badgeDotColor = if (issueErrors > 0) Palette.err else null,
                modifier = Modifier.weight(1f)
            ) { state.mobileSheet = MobileSheet.PANE }

            BottomNavItem(
                label = "真机",
                icon = Icons.Filled.Build,
                selected = state.mobileSheet == MobileSheet.DEVICE,
                badgeDotColor = if (connected) Palette.ok else null,
                modifier = Modifier.weight(1f)
            ) { state.mobileSheet = MobileSheet.DEVICE }

            BottomNavItem(
                label = "分步搭建",
                icon = Icons.AutoMirrored.Filled.List,
                selected = state.mobileSheet == MobileSheet.STEP,
                badgeDotColor = if (state.stepEntries.isNotEmpty()) Palette.accent else null,
                modifier = Modifier.weight(1f)
            ) { state.openStepBuilder() }
        }
    }
}

@Composable
private fun BottomNavItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    modifier: Modifier = Modifier,
    badgeDotColor: Color? = null,
    onClick: () -> Unit
) {
    val tint = if (selected) Palette.accent else Palette.textDim
    Column(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        Box {
            Box(
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (selected) Palette.accent.copy(alpha = 0.12f) else Color.Transparent)
                    .padding(horizontal = 12.dp, vertical = 2.dp)
            ) {
                Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(18.dp))
            }
            if (badgeDotColor != null) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = (-7).dp, y = 1.dp)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(badgeDotColor)
                )
            }
        }
        Text(
            label,
            fontSize = 10.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = tint
        )
    }
}

@Composable
private fun ScopeTabs(state: StudioState) {
    val project = state.repo.current
    val scope = state.repo.currentScope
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
                val dangling = state.repo.removeModule(m.id)
                state.commit()
                if (dangling > 0) {
                    state.toast("已删除模块：${m.name}；仍有 $dangling 处「调用模块」指向它，需手动改掉（撤销可恢复）")
                } else {
                    state.toast("已删除模块：${m.name}（点顶栏「撤销」可恢复）")
                }
            }
        }
    )
}

@Composable
private fun PaneTabs(state: StudioState, showDeviceTab: Boolean = true, selected: Pane = state.pane) {
    val tabs = if (state.beginnerMode) {
        listOf(
            Pane.RUN to "运行",
            Pane.AI to "AI 生成",
            Pane.DIAG to "检查问题",
            Pane.HELP to "帮助"
        )
    } else {
        listOf(
            Pane.RUN to "运行",
            Pane.CODE to "代码",
            Pane.DEVICE to "真机",
            Pane.DIAG to "诊断",
            Pane.AI to "AI·抓包",
            Pane.HELP to "帮助"
        )
    }
    val visibleTabs = if (showDeviceTab) tabs else tabs.filter { it.first != Pane.DEVICE }
    val errorCount = state.issues.count { it.level == Level.ERROR }
    val badges = if (errorCount > 0) mapOf(Pane.DIAG.name to errorCount) else emptyMap()

    Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
        SectionTabs(
            tabs = visibleTabs.map { (pane, label) -> pane.name to label },
            selected = selected.name,
            onSelect = { name ->
                Pane.entries.firstOrNull { it.name == name }?.let { state.showPane(it) }
            },
            fill = visibleTabs.size <= 4,
            scrollable = visibleTabs.size > 4,
            badges = badges
        )
    }
}

@Composable
fun ToastHost(state: StudioState) {
    val current = state.toastText.value
    // 保留最后一条文案，让淡出动画期间文字不闪空。写入放在副作用里，
    // 不在组合期改状态（否则每显示一条 toast 都会多触发一次重组）。
    var last by remember { mutableStateOf("") }
    LaunchedEffect(current) {
        if (current != null) last = current
    }
    val shown = current ?: last
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
      androidx.compose.animation.AnimatedVisibility(
        visible = current != null,
        enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(180)) +
            androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(220)) { it / 2 },
        exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150))
      ) {
        // 反色胶囊：随主题自适应（浅色下深底白字，暗色下浅底深字）
        Surface(
            modifier = Modifier.padding(bottom = 72.dp, start = 20.dp, end = 20.dp),
            shape = RoundedCornerShape(999.dp),
            color = Palette.text.copy(alpha = 0.92f),
            shadowElevation = 6.dp
        ) {
            Text(
                last,
                fontSize = 12.sp,
                color = Palette.bg,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
            )
        }
      }
    }
}

@Composable
private fun PaletteColumn(
    state: StudioState,
    modifier: Modifier,
    wideLayout: Boolean = false,
    onBlockAdded: (() -> Unit)? = null
) {
    val project = state.repo.current
    Column(modifier.background(Palette.panel)) {
        PalettePanel(
            onAdd = {
                state.addBlock(it)
                onBlockAdded?.invoke()
            },
            modifier = Modifier.weight(1f),
            beginner = state.beginnerMode,
            onSwitchToAdvanced = { state.changeBeginnerMode(false) },
            drag = if (wideLayout) state.paletteDrag else null,
            longPressDrag = state.platformRef.name == "android",
            onDrop = { type, target -> state.dropBlock(type, target) },
            searchFocusTick = state.paletteSearchTick
        )
        Divider()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 只在工程变化时遍历一次：搜索/分类切换导致的重组不该反复数整棵树。
            val totalBlocks = remember(project) {
                com.autojs6.studio.model.TreeOps.count(project.root.children["body"].orEmpty()) +
                    project.modules.sumOf { com.autojs6.studio.model.TreeOps.count(it.children["body"].orEmpty()) }
            }
            Text("$totalBlocks 积木", fontSize = 11.sp, color = Palette.textDim)
            Text("·", fontSize = 11.sp, color = Palette.border)
            Text("${project.modules.size} 模块", fontSize = 11.sp, color = Palette.textDim)
        }
    }
}

@Composable
private fun CanvasColumn(
    state: StudioState,
    modifier: Modifier,
    wideLayout: Boolean = false,
    onOpenPalette: () -> Unit = { state.mobileSheet = MobileSheet.PALETTE }
) {
    val project = state.repo.current
    val selected = state.repo.selectedId
    Column(modifier.background(Palette.bg)) {
        // C4/B4：坏文件只读保护时常驻的「从 .bak 恢复」横幅
        val banner = state.saveBlockedBanner
        if (banner.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().background(Palette.errSoft).padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(banner, fontSize = 11.5.sp, color = Palette.err, modifier = Modifier.weight(1f))
                if (state.canRestoreBackup) {
                    com.autojs6.studio.ui.panes.SmallButton("从 .bak 恢复", primary = true) { state.restoreProjectFromBackup() }
                }
            }
        }
        // 顶部精简作用域条：无自定义模块时只显示一行简洁标题，避免「主程序」重复出现两次
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (project.modules.isEmpty()) {
                Row(
                    Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "主程序",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Palette.text,
                        maxLines = 1
                    )
                    Text(
                        "自上而下依次执行",
                        fontSize = 11.5.sp,
                        color = Palette.textDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else {
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ScopeTabs(state)
                }
            }
            Spacer(Modifier.width(8.dp))
            if (state.statusHint.isNotEmpty()) {
                Text(
                    state.statusHint,
                    fontSize = 11.sp,
                    color = Palette.textDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 160.dp)
                )
                Spacer(Modifier.width(8.dp))
            }
            val hasCanvasBlocks = project.root.children["body"].orEmpty().isNotEmpty()
            SmallButton("分步编辑", enabled = hasCanvasBlocks) {
                state.stepperImportFromCurrentCanvas()
            }
            Spacer(Modifier.width(6.dp))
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
                onShowPalette = onOpenPalette,
                onShowGuide = { state.showGuide = true },
                drag = if (wideLayout) state.paletteDrag else null,
                onExtractRepeated = { state.extractCanvasRepeatedToModule(it) }
            )
        }
    }
}

@Composable
private fun PaneColumn(
    state: StudioState,
    modifier: Modifier,
    showDeviceTab: Boolean = true,
    pane: Pane = state.pane
) {
    Column(modifier.background(Palette.panel)) {
        PaneTabs(state, showDeviceTab, selected = pane)
        Divider()
        Box(Modifier.weight(1f)) {
            when (pane) {
                Pane.CODE -> CodePane(state, Modifier.fillMaxSize())
                Pane.RUN -> RunPane(state, Modifier.fillMaxSize(), beginner = state.beginnerMode)
                Pane.DIAG -> DiagPane(state, Modifier.fillMaxSize(), beginner = state.beginnerMode)
                Pane.DEVICE -> DevicePane(state, Modifier.fillMaxSize())
                Pane.AI -> AiTrafficPane(state, Modifier.fillMaxSize())
                Pane.HELP -> HelpPane(
                    Modifier.fillMaxSize(),
                    beginner = state.beginnerMode,
                    state = state,
                    onGuide = { state.showGuide = true },
                    onTemplates = { state.openTemplates() }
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
        title = { Text("脚本预览", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Palette.text) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())
            ) {
                Text(state.stepPreviewSummary, fontSize = 12.sp, color = Palette.textDim)

                if (state.stepEntries.isNotEmpty()) {
                    Text("步骤清单", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        state.stepEntries.forEachIndexed { index, entry ->
                            val kind = if (entry is com.autojs6.studio.step.NodeTapStep) "点击" else "模板"
                            Text(
                                "#${index + 1} [$kind] ${entry.label}",
                                fontSize = 11.sp, color = Palette.textDim
                            )
                        }
                    }
                }

                Text("生成的流程代码", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                val flowCode = state.stepPreviewFlowCode
                Text(
                    flowCode.take(8000) + if (flowCode.length > 8000) "\n…（流程代码已截断，保存时会写完整脚本）" else "",
                    fontSize = 10.5.sp, color = Palette.text, fontFamily = FontFamily.Monospace,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.codeBg).padding(10.dp)
                )

                if (state.stepPreviewRuntimeLines > 0) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.panelAlt)
                            .clickable { runtimeOpen = !runtimeOpen }.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "运行时库（${state.stepPreviewRuntimeLines} 行，已折叠）",
                            fontSize = 11.sp, color = Palette.textDim, modifier = Modifier.weight(1f)
                        )
                        Text(if (runtimeOpen) "收起" else "展开", fontSize = 11.sp, color = Palette.accent, fontWeight = FontWeight.Medium)
                    }
                    if (runtimeOpen) {
                        val runtime = state.stepPreviewRuntimeCode
                        Text(
                            runtime.take(20000) + if (runtime.length > 20000) "\n…（运行时库预览已截断）" else "",
                            fontSize = 10.5.sp, color = Palette.textDim,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.codeBg).padding(10.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            SmallButton("保存为新 JS", primary = true) { state.stepperSaveNewScript() }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "复制", fontSize = 12.5.sp, color = Palette.accent,
                    modifier = Modifier.clickable { state.stepperCopyPreviewCode() }.padding(8.dp)
                )
                Text(
                    "替换工程", fontSize = 12.5.sp, color = Palette.warn,
                    modifier = Modifier.clickable { state.stepperRequestReplaceCurrent() }.padding(8.dp)
                )
                Text(
                    "取消", fontSize = 12.5.sp, color = Palette.textDim,
                    modifier = Modifier.clickable { state.stepperCancelPreview() }.padding(8.dp)
                )
            }
        },
        containerColor = Palette.card
    )
}

@Composable
private fun StepErrorDialog(state: StudioState) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { state.stepperDismissError() },
        title = { Text("还不能生成脚本", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Palette.text) },
        text = { Text(state.stepErrorDialog, fontSize = 13.sp, color = Palette.textDim) },
        confirmButton = {
            SmallButton("知道了", primary = true) { state.stepperDismissError() }
        },
        containerColor = Palette.card
    )
}

@Composable
private fun StepReplaceConfirm(state: StudioState) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { state.stepReplaceConfirmOpen = false },
        title = { Text("替换当前工程？", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Palette.text) },
        text = { Text("当前工程将被交互脚本替换。替换后可使用撤销恢复。", fontSize = 13.sp, color = Palette.textDim) },
        confirmButton = {
            Text(
                "确认替换", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Palette.warn,
                modifier = Modifier.clickable { state.stepperConfirmReplaceCurrent() }.padding(8.dp)
            )
        },
        dismissButton = {
            Text(
                "返回预览", fontSize = 13.sp, color = Palette.textDim,
                modifier = Modifier.clickable { state.stepReplaceConfirmOpen = false }.padding(8.dp)
            )
        },
        containerColor = Palette.card
    )
}

@Composable
private fun StepDiscardConfirm(state: StudioState) {
    val switchingApp = state.stepDiscardConfirmForApp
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
                fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Palette.text
            )
        },
        text = {
            Text(
                when {
                    !switchingApp -> "这会删除当前 ${state.stepEntries.size} 个步骤，无法从此流程恢复。"
                    sameApp -> "重新启动 ${state.stepPendingAppLabel.ifBlank { state.stepPendingAppPkg }} 会丢弃当前 ${state.stepEntries.size} 步。"
                    else -> "切换到 ${state.stepPendingAppLabel.ifBlank { state.stepPendingAppPkg }} 会丢弃当前 ${state.stepEntries.size} 步。"
                },
                fontSize = 13.sp, color = Palette.textDim
            )
        },
        confirmButton = {
            SmallButton(
                when {
                    !switchingApp -> "清空"
                    sameApp -> "丢弃并重启"
                    else -> "丢弃并切换"
                },
                primary = true
            ) { state.stepperConfirmDiscard() }
        },
        dismissButton = {
            Text(
                "保留步骤", fontSize = 13.sp, color = Palette.textDim,
                modifier = Modifier.clickable { state.stepperCancelDiscard() }.padding(8.dp)
            )
        },
        containerColor = Palette.card
    )
}

@Composable
private fun NewProjectConfirm(state: StudioState) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { state.showNewProjectConfirm = false },
        title = { Text("新建空项目？", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Palette.text) },
        text = {
            Text(
                "当前画布会被清空。误触了可以点顶栏「撤销」找回。",
                fontSize = 13.sp, color = Palette.textDim
            )
        },
        confirmButton = {
            SmallButton("新建", primary = true) {
                state.showNewProjectConfirm = false
                state.newProject()
            }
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
