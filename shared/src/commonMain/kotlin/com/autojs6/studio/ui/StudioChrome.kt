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

// 底栏、项目库弹窗、作用域/页签切换与 Toast（从 StudioApp.kt 拆出）。

/** C5 项目库：当前项目置顶，其余可切换 / 删除（二次确认）。 */
@Composable
internal fun ProjectLibraryDialog(state: StudioState) {
    var confirmDelete by remember { mutableStateOf<String?>(null) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { state.closeProjectLibrary() },
        containerColor = Palette.card,
        title = { Text("项目库", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Palette.text) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("正在编辑 · ${state.repo.current.name}", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = Palette.accent)
                SmallButton("复制当前项目") { state.duplicateCurrentProject() }
                HorizontalDivider(color = Palette.borderSoft)
                Text(if (LibraryUi.entries.isEmpty()) "库里还没有其他项目。" else "切换到已保存项目",
                    fontSize = 11.5.sp, color = Palette.textDim)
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
                com.autojs6.studio.ui.panes.SmallButton("关闭") { state.closeProjectLibrary() }
            }
        }
    )
}

/**
 * 统一底栏。顶栏取消后，全局入口都在这里：
 * - 窄屏：画布 / 工作台 / 真机 / 分步搭建 + 最右「⋯」；真机图标左灯 = AutoJs6、右灯 = ProxyPin。
 * - 宽屏：项目名（内联可改）+ 双连接灯 + 撤销/重做 + 保存 + 「⋯」。
 */
@Composable
internal fun StudioBottomBar(
    state: StudioState,
    wide: Boolean,
    onEnsureRightPane: () -> Unit = {}
) {
    val issueErrors = state.issues.count { it.level == Level.ERROR }
    Column(Modifier.fillMaxWidth().background(Palette.panel)) {
        Divider()
        if (wide) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                var name by remember { mutableStateOf(state.repo.current.name) }
                // 外部改名（切换项目、撤销）时同步回输入框；不要用 remember(project.name) 当 key，
                // 否则每敲一个字符都会重建一次 MutableState，光标会跳。
                LaunchedEffect(state.repo.current.name) {
                    if (state.repo.current.name != name) name = state.repo.current.name
                }
                TitleNameField(
                    value = name,
                    onChange = { name = it; state.renameProject(it) },
                    modifier = Modifier.widthIn(min = 100.dp, max = 190.dp)
                )
                Spacer(Modifier.weight(1f))
                UndoRedoActions(state)
                ConnectionBadges(state, onEnsureRightPane = onEnsureRightPane)
                QuietTextAction("保存") { state.saveNow() }
                if (!state.workspace.toolbar) com.autojs6.studio.ui.panes.RunStopButton(state, compact = true)
                QuietTextAction(if (state.workspace.toolbar) "收起工具栏" else "工具栏") {
                    state.workspace = state.workspace.copy(toolbar = !state.workspace.toolbar)
                }
                MoreMenu(state, wide = true)
            }
        } else {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .padding(horizontal = 4.dp),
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

                // 真机：左灯 = AutoJs6(MCP)，右灯 = ProxyPin。两路各自独立，互不影响。
                BottomNavItem(
                    label = "真机",
                    icon = Icons.Filled.Build,
                    selected = state.mobileSheet == MobileSheet.DEVICE,
                    leftDotColor = connDotColor(state.autojs6Conn),
                    rightDotColor = connDotColor(state.proxyPinConn),
                    modifier = Modifier.weight(1f)
                ) { state.mobileSheet = MobileSheet.DEVICE }

                BottomNavItem(
                    label = "分步搭建",
                    icon = Icons.AutoMirrored.Filled.List,
                    selected = state.mobileSheet == MobileSheet.STEP,
                    badgeDotColor = if (state.stepEntries.isNotEmpty()) Palette.accent else null,
                    modifier = Modifier.weight(1f)
                ) { state.openStepBuilder() }

                Box(Modifier.width(46.dp), contentAlignment = Alignment.Center) { MoreMenu(state) }
            }
        }
    }
}

/** 连接状态 → 灯的颜色（idle 灰、连接中蓝、成功绿、失败红）。 */
/** 连接灯的中文状态：读屏只念"AutoJs6"不够，还要知道它当前是连上还是断了。 */
internal fun connStateText(level: String): String = when (level) {
    "ok" -> "已连接"
    "run" -> "连接中"
    "err" -> "连接失败"
    else -> "未连接"
}

internal fun connDotColor(level: String): Color? = when (level) {
    "ok" -> Palette.ok
    "run" -> Palette.accent
    "err" -> Palette.err
    else -> null
}

/** 宽屏底栏的两个连接灯：点 AutoJs6 去设备连接页，点 ProxyPin 去抓包页。 */
@Composable
private fun ConnectionBadges(state: StudioState, onEnsureRightPane: () -> Unit = {}) {
    ConnectionBadge("AutoJs6", state.autojs6Conn) {
        onEnsureRightPane()
        state.openDeviceConnection()
    }
    Spacer(Modifier.width(2.dp))
    ConnectionBadge("ProxyPin", state.proxyPinConn) {
        onEnsureRightPane()
        state.showPane(Pane.AI)
        state.aiPaneSubTab = "traffic"
    }
}

@Composable
private fun ConnectionBadge(label: String, level: String, onClick: () -> Unit) {
    val dot = connDotColor(level) ?: Palette.textDim
    Row(
        Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                stateDescription = "$label ${connStateText(level)}"
            }
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(dot))
        Text(label, fontSize = 11.sp, color = Palette.textDim)
    }
}

/** 撤销 / 重做：宽屏放在底栏，窄屏放在画布头部——都挨着"它生效的地方"。 */
@Composable
internal fun UndoRedoActions(state: StudioState) {
    // repo 的 historyVersion 让这两个判断在快照里可观察；没有可撤销/重做的操作时就置灰。
    QuietTextAction("撤销", enabled = state.repo.canUndo()) { state.undo() }
    QuietTextAction("重做", enabled = state.repo.canRedo()) { state.redo() }
}

@Composable
private fun BottomNavItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    modifier: Modifier = Modifier,
    badgeDotColor: Color? = null,
    /** 图标左侧灯（真机项 = AutoJs6 连接状态）。 */
    leftDotColor: Color? = null,
    /** 图标右侧灯（真机项 = ProxyPin 连接状态）。 */
    rightDotColor: Color? = null,
    onClick: () -> Unit
) {
    val tint = if (selected) Palette.accent else Palette.textDim
    Column(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            // 图标 contentDescription 已置空、下方有 Text(label)：合并成一个 Tab 节点后由子文本朗读一次。
            // 不要再在父节点设 contentDescription = label，否则 TalkBack 会念两遍「画布 画布」。
            .semantics(mergeDescendants = true) {
                role = Role.Tab
                this.selected = selected
            }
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
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
            }
            // 两盏连接灯对角排：左灯在**左下角**、右灯在**右上角**（% 的走向），都压在图标胶囊的角上。
            if (leftDotColor != null) {
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .offset(x = 6.dp, y = (-1).dp)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(leftDotColor)
                )
            }
            val cornerDot = rightDotColor ?: badgeDotColor
            if (cornerDot != null) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = (-6).dp, y = 1.dp)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(cornerDot)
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
internal fun ScopeTabs(state: StudioState) {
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
                    state.toast("已删除模块：${m.name}（画布顶部「撤销」可恢复）")
                }
            }
        }
    )
}

@Composable
internal fun PaneTabs(state: StudioState, showDeviceTab: Boolean = true, selected: Pane = state.pane) {
    val tabs = listOf(
        Pane.RUN to "运行",
        Pane.CODE to "代码",
        Pane.SCREEN to "画面",
        Pane.PROPERTIES to "属性",
        Pane.DEVICE to "真机",
        Pane.DIAG to "诊断",
        Pane.AI to "AI·抓包",
        Pane.HELP to "帮助"
    )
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
                // 必须用 shown：LaunchedEffect 在提交后才执行，首帧 last 还是 ""，
                // 用 last 会让胶囊先以 0 宽淡入、下一帧文字才撑开，是最显眼的视觉抖动。
                shown,
                fontSize = 12.sp,
                color = Palette.bg,
                // 状态反馈对读屏用户原本是静默的：加 liveRegion 才会被主动播报。
                modifier = Modifier
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .padding(horizontal = 16.dp, vertical = 9.dp)
            )
        }
      }
    }
}

