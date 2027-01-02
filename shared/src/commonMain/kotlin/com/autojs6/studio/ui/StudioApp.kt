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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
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
import com.autojs6.studio.ui.components.Divider
import com.autojs6.studio.ui.components.SectionTabs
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
    CompositionLocalProvider(LocalTextFocusTracker provides state.textFocusTracker, LocalEditor provides state) {
        StudioAppContent(state)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StudioAppContent(state: StudioState) {
    var mobilePaletteSheetOpen by remember { mutableStateOf(false) }
    val ensureRightPane = { if (state.workspace.right == 0f) state.workspace = state.workspace.copy(right = 412f) }

    LaunchedEffect(state.mobileSheet, state.pane, state.deviceTab, state.afterConnect) {
        if (state.mobileSheet != MobileSheet.DEVICE || state.pane != Pane.DEVICE || state.deviceTab != "connect") {
            state.afterConnect = null
        } else if (state.afterConnect != null) {
            ensureRightPane()
        }
    }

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
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val wide = isWideWorkspace(maxWidth)
                if (wide) {
                    // 底栏在宽屏也保留：顶栏去掉后，项目名 / 双连接灯 / 三点菜单都在这里。
                    Column(Modifier.fillMaxSize()) {
                        if (state.mobileSheet == MobileSheet.STEP) {
                            // 宽屏手机/平板也走独立分步搭建分栏；桌面因为 stepFullscreen 已在上面接管，不会到这里。
                            StepGuideScreen(
                                state,
                                Modifier.weight(1f).fillMaxWidth(),
                                onExit = { state.mobileSheet = MobileSheet.DEVICE }
                            )
                        } else {
                            DesktopWorkspace(state, Modifier.weight(1f).fillMaxWidth())
                        }
                        StudioBottomBar(state, wide = true, onEnsureRightPane = ensureRightPane)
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
                                    // 多选时收起：它会压住底部的批量操作条，而批量模式本来也不加积木。
                                    if (!state.multiEdit) Surface(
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
                        val onCanvas = state.mobileSheet == MobileSheet.CANVAS
                        val onRunPage = state.mobileSheet == MobileSheet.PANE && state.pane == Pane.RUN
                        if (onCanvas || (state.running && !onRunPage)) {
                            com.autojs6.studio.ui.panes.MobileRunBar(state)
                        }
                        StudioBottomBar(state, wide = false)
                    }

                    if (mobilePaletteSheetOpen) {
                        ModalBottomSheet(
                            onDismissRequest = { mobilePaletteSheetOpen = false },
                            containerColor = Palette.panel
                        ) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .imePadding()
                                    .heightIn(min = 260.dp, max = 560.dp)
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
                                Text(
                                    "上下滑动浏览全部分类，点积木即可加入画布",
                                    fontSize = 11.sp,
                                    color = Palette.textDim,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                                )
                                PaletteColumn(
                                    state = state,
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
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

    // ---- 全局浮层 ----
    // Toast 先画、弹层后画：它只是状态反馈，不该压住对话框卡片底部的按钮区
    // （OverlayFrame 的卡片占 90% 高，其下缘正好和 bottom=72dp 的 toast 重叠）。
    ToastHost(state)

    // ---- 弹层 ----
    when (state.overlay) {
        Overlay.PICKER -> PickerOverlay(state)
        Overlay.AUDIT -> AuditOverlay(state)
        Overlay.RECORDER -> RecorderOverlay(state)
        Overlay.GUIDE -> QuickStart(state)
        Overlay.OUTLINE -> OutlineOverlay(state)
        Overlay.VERSIONS -> VersionOverlay(state)
        Overlay.MODULES -> ModuleLibraryOverlay(state)
        Overlay.INSERT -> InsertOverlay(state)
        Overlay.COMMANDS -> CommandOverlay(state)
        Overlay.FLOW -> FlowOverlay(state)
        Overlay.STARTERS -> StarterOverlay(state)
        Overlay.REVIEW -> ReviewOverlay(state)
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
    state.pendingRiskyToolModule?.let { pending -> RiskyToolModuleConfirm(state, pending) }
    state.pendingExportConfig?.let { pending -> ExportTokenConfirm(state, pending) }

    state.syncConflict?.let { SyncConflictDialog(state, it) }
    InspectorSheet(state)
    ScheduleAlert(state)
    DragGhost(state)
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

/** 桌面顶栏无框文档标题：平时干净如标题，聚焦时才显轻底色和细边框。 */
@Composable
internal fun TitleNameField(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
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
internal fun QuietTextAction(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = if (LocalEditor.current.platformRef.name == "android") 44.dp else 34.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        // 禁用时文字也变淡：只说"没反应"会让用户以为点了没生效，而不是本来就不能点。
        Text(
            label,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = if (enabled) Palette.textDim else Palette.textDim.copy(alpha = 0.4f)
        )
    }
}

@Composable
internal fun StatusDot(level: String, modifier: Modifier = Modifier) {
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
internal fun PlainNameField(value: String, onChange: (String) -> Unit) {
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


/**
 * 拖拽调宽（纯函数，便于单测）。
 *
 * [deltaDp] 是 `draggable` 的单帧位移，通常 1~5dp；所以判定必须看"当前是否贴在下限"，
 * 不能看"单帧攒够多少"。旧写法 `cur == 0f -> if (next >= 40f) min else 0f` 在折叠态下
 * 恒为 0（next 永远是个位数），`next < min - 60f` 又要求单帧拖 60dp，结果**折叠与展开
 * 两条路径都不可达**：面板一旦收起就再也拖不出来，而拖到下限也不会折叠。
 *
 * 现在：贴下限还继续内拖 → 折叠；折叠态任意外拖一帧 → 恢复下限；其余按帧累加并夹在区间内。
 */
internal fun resizePanel(cur: Float, deltaDp: Float, min: Float, max: Float): Float = when {
    cur <= 0f -> if (deltaDp > 0f) min else 0f
    cur <= min && deltaDp < 0f -> 0f
    else -> (cur + deltaDp).coerceIn(min, max)
}

/** 6dp 隐形热区的分隔条：静止 1dp 细线，悬停/拖动时高亮为 2dp accent 线。 */
@Composable
internal fun ResizeHandle(onDragDp: (Float) -> Unit) {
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

// ProjectLibraryDialog / StudioBottomBar / ScopeTabs / PaneTabs / ToastHost 已拆至 StudioChrome.kt。

@Composable
internal fun PaletteColumn(
    state: StudioState,
    modifier: Modifier,
    wideLayout: Boolean = false,
    onBlockAdded: (() -> Unit)? = null
) {
    val project = state.repo.current
    Column(modifier.background(Palette.panel)) {
        PalettePanel(
            preferences = state.palettePreferences,
            onToggleFavorite = {
                if (!state.palettePreferences.toggle(it)) state.toast("收藏变更仅在本次打开期间有效，无法写入本机")
            },
            onAdd = {
                state.addBlock(it)
                onBlockAdded?.invoke()
            },
            modifier = Modifier.weight(1f),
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
internal fun CanvasColumn(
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
        // 项目名 + 撤销/重做：顶栏去掉后，编辑相关的动作留在"它生效的地方"——画布。
        // 宽屏这两样已经常驻底栏，画布头部就不再重复一遍。
        if (!wideLayout) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 10.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                var projectName by remember { mutableStateOf(project.name) }
                LaunchedEffect(project.name) {
                    if (project.name != projectName) projectName = project.name
                }
                TitleNameField(
                    value = projectName,
                    onChange = { projectName = it; state.renameProject(it) },
                    modifier = Modifier.weight(1f)
                )
                UndoRedoActions(state)
            }
        }

        if (!wideLayout) PracticeHint(state)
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
            // v1.2.0 多选：勾一批积木做批量操作（删除/复制/跳过/调序/合成模块）
            Text(
                if (state.multiEdit) "退出多选" else "多选",
                fontSize = 11.sp,
                fontWeight = if (state.multiEdit) FontWeight.SemiBold else FontWeight.Normal,
                color = if (state.multiEdit) Palette.accent else Palette.textDim,
                maxLines = 1,
                modifier = Modifier
                    .clickable { state.toggleMultiEdit() }
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            )
            // 宽屏：流程大纲 / 模块库 / 历史版本 / 项目库从「⋯」菜单提到画布头部（QuickAccessActions.kt）。
            QuickAccessActions(state, visible = wideLayout && state.workspace.toolbar)
            // 「分步编辑」「+ 模块」收进 ⋯ 菜单：画布头部只留"我现在在哪个作用域"和撤销/重做。
        }
        // P1：选中积木后的编辑器内联副驾（解释 / 改写 / 补护栏 / 注释 → 受限补丁预览 → 确认应用）
        InspectorShortcut(state, wideLayout)
        Box(Modifier.weight(1f)) {
            CanvasPanel(
                navigation = state.canvasNavigation,
                repo = state.repo,
                project = project,
                selectedId = selected,
                onAdd = { state.addBlock(it) },
                onPick = { blockId, key, kind -> state.openPicker(blockId, key, kind) },
                onCommit = { state.commit() },
                modifier = Modifier.fillMaxSize(),
                onTemplates = { state.openTemplates() },
                onShowPalette = onOpenPalette,
                onShowGuide = { state.openQuickStart() },
                drag = if (wideLayout) state.paletteDrag else null,
                onExtractRepeated = { state.extractCanvasRepeatedToModule(it) },
                runBlockId = state.runTraceBlockId,
                breakpoints = state.breakpoints,
                onToggleBreakpoint = { state.toggleBreakpoint(it) },
                onRunBlock = { id, action ->
                    when (action) {
                        com.autojs6.studio.ui.canvas.RunBlockAction.ONLY -> state.runBlockOnly(id)
                        com.autojs6.studio.ui.canvas.RunBlockAction.FROM -> state.runFromBlock(id)
                        com.autojs6.studio.ui.canvas.RunBlockAction.UNTIL -> state.runUntilBlock(id)
                    }
                },
                multiSelected = if (state.multiEdit) state.repo.multiSelectedIds else emptySet(),
                onToggleMulti = if (state.multiEdit) ({ id: String -> state.batchToggleSelect(id) }) else null,
                onAskAiAboutBlock = { state.openAiAssistantForBlock(it) }
            )
            if (state.multiEdit) {
                com.autojs6.studio.ui.canvas.BatchBar(
                    state,
                    Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp, vertical = 10.dp)
                )
            }
        }
    }
}

@Composable
internal fun PaneColumn(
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
                Pane.SCREEN -> ScreenEditor(state)
                Pane.PROPERTIES -> Inspector(state)
                Pane.CODE -> CodePane(state, Modifier.fillMaxSize())
                Pane.RUN -> RunPane(state, Modifier.fillMaxSize())
                Pane.DIAG -> DiagPane(state, Modifier.fillMaxSize())
                Pane.DEVICE -> DevicePane(state, Modifier.fillMaxSize())
                Pane.AI -> AiTrafficPane(state, Modifier.fillMaxSize())
                Pane.HELP -> HelpPane(
                    Modifier.fillMaxSize(),
                    state = state,
                    onGuide = { state.showGuide = true },
                    onTemplates = { state.openTemplates() }
                )
            }
        }
    }
}