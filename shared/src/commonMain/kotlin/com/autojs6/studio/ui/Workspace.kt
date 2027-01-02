package com.autojs6.studio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import com.autojs6.studio.platform.safeAreaInsets
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.ui.canvas.ParamRow
import com.autojs6.studio.ui.components.SectionTabs
import com.autojs6.studio.ui.panes.*
import kotlinx.serialization.json.*

internal val LocalEditor = staticCompositionLocalOf<StudioState> { error("缺少编辑器") }
internal val LocalSeparateInspector = compositionLocalOf { false }

fun isWideWorkspace(width: Dp) = width >= 900.dp

internal enum class Spacing(val title: String, val gap: Int) {
    DENSE("紧凑", 2), NORMAL("标准", 6), ROOMY("舒适", 12)
}

internal data class WorkspacePrefs(
    val left: Float = 248f,
    val right: Float = 412f,
    val dock: Float = 240f,
    val toolbar: Boolean = true,
    val spacing: Spacing = Spacing.NORMAL,
    val bottomTab: String = ""
) {
    // 给画布保留至少 400dp。中等窗口点击「积木」时改用抽屉，原宽度保留到窗口放大。
    fun leftFor(width: Float) = if (width - right - left >= 412f) left else 0f
    fun rightFor(width: Float) = right.coerceAtMost((width - 412f).coerceAtLeast(0f))

    fun store(out: JsonObjectBuilder) {
        out.put("left", left)
        out.put("right", right)
        out.put("dock", dock)
        out.put("toolbar", toolbar)
        out.put("spacing", spacing.name)
        out.put("bottomTab", bottomTab)
    }
    companion object {
        fun from(o: JsonObject): WorkspacePrefs {
            fun value(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
            fun width(k: String, default: Float, min: Float, max: Float): Float =
                value(k)?.toFloatOrNull()?.takeIf { it in min..max || (k != "dock" && it == 0f) } ?: default
            return WorkspacePrefs(
                width("left", 248f, 196f, 340f), width("right", 412f, 320f, 560f),
                width("dock", 240f, 150f, 600f), value("toolbar") != "false",
                Spacing.entries.firstOrNull { it.name == value("spacing") } ?: Spacing.NORMAL,
                value("bottomTab")?.takeIf { it in bottomTabs.map { t -> t.first } }.orEmpty()
            )
        }
    }
}

private val bottomTabs = listOf("log" to "运行日志", "diag" to "诊断", "code" to "代码", "test" to "本地测试")

@Composable
internal fun DesktopWorkspace(state: StudioState, modifier: Modifier) {
    val prefs = state.workspace
    BoxWithConstraints(modifier) {
        val left = prefs.leftFor(maxWidth.value)
        val right = prefs.rightFor(maxWidth.value)
        val maxDock = (maxHeight.value * 0.52f).coerceAtLeast(150f)
        val density = LocalDensity.current.density
        val openPalette = { state.openInsert() }
        LaunchedEffect(state.paletteSearchTick) {
            if (left == 0f && state.paletteSearchTick > 0 && state.overlay == Overlay.NONE) openPalette()
        }
        Column(Modifier.fillMaxSize()) {
            if (prefs.toolbar) {
                Row(
                    Modifier.fillMaxWidth().background(Palette.panel).padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                        SmallButton("搜索功能") { state.overlay = Overlay.COMMANDS }
                        QuietTextAction("＋ 积木") { openPalette() }
                        QuietTextAction("专注编辑") {
                            state.workspace = prefs.copy(left = 0f, right = 0f, bottomTab = "")
                            state.mobileSheet = MobileSheet.CANVAS
                        }
                        QuietTextAction("真机调试") {
                            state.workspace = prefs.copy(left = 0f, right = 412f, bottomTab = "log")
                            state.openScreenEditor()
                        }
                        QuietTextAction("代码查看") {
                            state.workspace = prefs.copy(left = 0f, right = 480f, bottomTab = "")
                            state.showPane(Pane.CODE)
                        }
                        QuietTextAction("标准布局") {
                            state.workspace = WorkspacePrefs(spacing = prefs.spacing)
                            state.showPane(Pane.RUN)
                        }
                        QuietTextAction("AI 助手") { state.openAiAssistant() }
                        QuietTextAction("流程图") { state.overlay = Overlay.FLOW }
                        QuietTextAction("运行前检查") { state.openReview() }
                    }
                    QuietTextAction("保存") { state.saveNow() }
                    RunStopButton(state, compact = true)
                }
                PracticeHint(state)
            }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                if (left > 0f) PaletteColumn(state, Modifier.width(left.dp).fillMaxHeight(), wideLayout = true)
                ResizeHandle { d -> state.workspace = state.workspace.copy(left = resizePanel(left, d, 196f, 340f)) }
                CompositionLocalProvider(LocalSeparateInspector provides (right > 0 && state.pane == Pane.PROPERTIES)) {
                    CanvasColumn(state, Modifier.weight(1f).fillMaxHeight(), wideLayout = true, onOpenPalette = openPalette)
                }
                ResizeHandle { d -> state.workspace = state.workspace.copy(right = resizePanel(right, -d, 320f, 560f)) }
                if (right > 0f) PaneColumn(state, Modifier.width(right.dp).fillMaxHeight())
            }
            if (prefs.bottomTab.isNotBlank()) {
                Box(Modifier.fillMaxWidth().height(6.dp).background(Palette.border).draggable(
                    orientation = Orientation.Vertical,
                    state = rememberDraggableState { delta ->
                        state.workspace = state.workspace.copy(dock = (state.workspace.dock - delta / density).coerceIn(150f, maxDock))
                    }
                ))
                Box(Modifier.fillMaxWidth().height(minOf(prefs.dock, maxDock).dp).background(Palette.panel)) {
                    when (prefs.bottomTab) {
                        "log" -> DockLogs(state)
                        "diag" -> DiagPane(state, Modifier.fillMaxSize())
                        "code" -> CodePane(state, Modifier.fillMaxSize())
                        "test" -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(10.dp)) {
                            AiTestEngineerCard(state)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().background(Palette.panelAlt), verticalAlignment = Alignment.CenterVertically) {
                bottomTabs.forEach { (k, label) ->
                    val selected = prefs.bottomTab == k
                    QuietTextAction(if (selected) "收起 $label" else label) {
                        state.workspace = prefs.copy(bottomTab = if (selected) "" else k)
                    }
                }
                Spacer(Modifier.weight(1f))
                DensityButton(state)
            }
        }
    }
}

@Composable
internal fun DensityButton(state: StudioState) {
    val spacing = state.workspace.spacing
    QuietTextAction("密度 · ${spacing.title}") {
        state.workspace = state.workspace.copy(spacing = Spacing.entries[(spacing.ordinal + 1) % Spacing.entries.size])
    }
}

@Composable
private fun DockLogs(state: StudioState) {
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val logs = state.deviceLog
    LaunchedEffect(logs) { if (logs.isNotEmpty()) list.scrollToItem(logs.lastIndex) }
    Column(Modifier.padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(state.runStatus, fontSize = 13.sp, color = Palette.text, modifier = Modifier.weight(1f))
            QuietTextAction("完整日志") { state.showPane(Pane.RUN) }
            QuietTextAction("清空") { state.clearActiveRunLogs() }
        }
        if (logs.isEmpty()) Text("启动脚本后可在这里查看手机日志", color = Palette.textDim, fontSize = 13.sp)
        androidx.compose.foundation.lazy.LazyColumn(state = list) {
            items(logs.size) { i ->
                val line = logs[i]
                Text(line.msg, fontSize = 12.sp, color = when (line.level) {
                    "error", "err" -> Palette.err
                    "warn" -> Palette.warn
                    else -> Palette.text
                })
            }
        }
    }
}

fun StudioState.openInspector(wide: Boolean) {
    val id = repo.selectedId ?: return
    if (wide) showPane(Pane.PROPERTIES) else inspectingId = id
}

@Composable
internal fun InspectorShortcut(state: StudioState, wide: Boolean) {
    val id = state.repo.selectedId
    var aiOpen by remember(id) { mutableStateOf(false) }
    if (id != null && !state.multiEdit && !state.paletteDrag.active) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).background(Palette.panelAlt)) {
            QuietTextAction("编辑属性") { state.openInspector(wide) }
            QuietTextAction(if (aiOpen) "收起 AI" else "AI 副驾") { aiOpen = !aiOpen }
            if (state.platformRef.name == "android") {
                QuietTextAction("前插") { state.openInsertBefore(id) }
                QuietTextAction("后插") { state.openInsertAfter(id) }
            } else {
                QuietTextAction("＋ 下一步") { state.openInsertAfter(id) }
            }
            if (state.canRepairSelector(id)) QuietTextAction("查找控件") { state.openScreenEditor(id) }
        }
    }
    if (aiOpen || state.pendingAiInlineCloudPreview != null || state.aiInlinePreview != null || state.aiInlineBusy) {
        AiInlineCopilotBar(state, Modifier.heightIn(max = 240.dp))
    }
}

@Composable
internal fun Inspector(state: StudioState) {
    val block = state.repo.selectedId?.let { state.repo.blockById(it) }
    val def = block?.let { Catalog.byType(it.type) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (block == null || def == null) {
            Text("选中一块积木后可在这里编辑参数", color = Palette.textDim)
        } else {
            Text(Catalog.cleanName(def), color = Palette.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            key(block.id) {
                ParamRow(block, def.params, state.repo, { id, k, kind ->
                    state.inspectingId = null
                    state.openPicker(id, k, kind)
                }, { state.commit() })
            }
            HorizontalDivider(color = Palette.borderSoft)
            Text("推荐下一步", color = Palette.textDim, fontSize = 12.sp)
            SuggestionRow(state, block)
        }
        HorizontalDivider(color = Palette.borderSoft)
        SmallButton("查看变量与运行检查") { state.inspectingId = null; state.openReview() }
        DensityButton(state)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InspectorSheet(state: StudioState) {
    val id = state.inspectingId ?: return
    if (state.repo.selectedId != id) {
        LaunchedEffect(id) { state.inspectingId = null }
        return
    }
    val bottomInset = safeAreaInsets().bottom
    val density = LocalDensity.current
    val minSafeBottom = with(density) { bottomInset.toDp() }
    var hidden by remember(id, bottomInset) { mutableStateOf(minSafeBottom) }
    ModalBottomSheet(onDismissRequest = { state.inspectingId = null }, containerColor = Palette.panel) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("编辑属性", color = Palette.text, modifier = Modifier.weight(1f))
            SmallButton("完成", primary = true) { state.inspectingId = null }
        }
        // 半展开时抽屉整体向下平移。保持外框与锚点不变，裁剪并缩短内部滚动区，防止触控区侵入系统手势区。
        Box(Modifier.fillMaxWidth().height(460.dp).imePadding().onGloballyPositioned { coords ->
            val safeEnd = coords.findRootCoordinates().size.height - bottomInset
            val overflow = coords.positionInRoot().y + coords.size.height - safeEnd
            hidden = with(density) {
                overflow.coerceIn(bottomInset.toFloat(), coords.size.height.toFloat()).toDp()
            }
        }.padding(bottom = hidden).clipToBounds()) {
            Inspector(state)
        }
    }
}
