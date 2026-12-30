package com.autojs6.studio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.catalog.BlockSearch
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.outline.Outline
import com.autojs6.studio.store.LibraryEntry
import com.autojs6.studio.store.ProjectLibrary
import com.autojs6.studio.ui.canvas.locateOnCanvas
import com.autojs6.studio.ui.fields.SearchField
import com.autojs6.studio.ui.panes.SmallButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class Command(val group: String, val title: String, val action: () -> Unit)

@Composable
internal fun CommandOverlay(state: StudioState) {
    var query by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    var projects by remember { mutableStateOf(emptyList<LibraryEntry>()) }
    val project = state.repo.current
    LaunchedEffect(Unit) {
        runCatching { focus.requestFocus() }
        projects = withContext(Dispatchers.Default) { ProjectLibrary(state.repo.storageForLibrary, state.repo).list() }
    }
    val matches = remember(query, project, projects, state.workspace) {
        val term = query.trim().lowercase()
        buildList {
            fun entry(title: String, group: String = "功能", action: () -> Unit) {
                if ("$group $title".lowercase().contains(term)) add(Command(group, title, action))
            }
            entry("真机画面编程 · 拾取与修复") { state.openScreenEditor() }
            entry("运行前检查 · 变量 · 设备对比 · 定时任务") { state.openReview() }
            entry("场景模板与练习") { state.overlay = Overlay.STARTERS }
            entry("流程图") { state.overlay = Overlay.FLOW }
            entry("流程大纲") { state.openOutline() }
            entry("连接真机 · USB") { state.openDeviceConnection() }
            entry("分步搭建") { state.openStepBuilder() }
            entry("AI 助手 · 生成 / 修复 / 测试") { state.openAiAssistant() }
            entry("ProxyPin 抓包") { state.aiPaneSubTab = "traffic"; state.showPane(Pane.AI) }
            entry("脚本诊断") { state.showPane(Pane.DIAG) }
            entry("选择器体检") { state.openAudit() }
            entry("录制操作") { state.openRecorder() }
            entry("查看代码") { state.showPane(Pane.CODE) }
            entry("运行日志") { state.showPane(Pane.RUN) }
            entry("手机脚本同步") { state.openDeviceScriptsDialog() }
            entry("历史版本 · 比较") { state.openVersions() }
            entry("打开项目库") { state.openProjectLibrary() }
            entry("模块库") { state.openModuleLibrary() }
            entry("导入 JS") { state.importScript() }
            entry("导出 JS") { state.exportJs() }
            entry("官方示例") { state.openTemplates() }
            entry("切换主题", "设置") { state.cycleThemeMode() }
            Spacing.entries.forEach { style ->
                entry("显示密度 · ${style.title}", "设置") { state.workspace = state.workspace.copy(spacing = style) }
            }
            project.modules.forEach { module ->
                entry(module.name, "模块") {
                    state.repo.setScope(com.autojs6.studio.model.Scope.Module(module.id))
                    state.mobileSheet = MobileSheet.CANVAS
                }
            }
            projects.forEach { p -> entry(p.name, "项目") { state.openRecentProject(p.slot) } }
            if (term.isNotEmpty()) {
                Outline.scopes(project).forEach { (scope, name) ->
                    Outline.rows(project, scope, emptySet()).forEach { row ->
                        entry("${row.title}  ${row.detail}", name) { state.locateOnCanvas(row.id) }
                    }
                }
                Catalog.all().filter { BlockSearch.matches(it, term) }.forEach { def ->
                    add(Command("添加积木", Catalog.cleanName(def)) {
                        state.addBlock(def.type)
                        state.mobileSheet = MobileSheet.CANVAS
                    })
                }
            }
        }
    }
    val close = { state.overlay = Overlay.NONE }
    OverlayFrame("搜索功能", "${matches.size} 项", close) { mod ->
        Column(mod.padding(horizontal = 16.dp)) {
            SearchField(query, { query = it }, "搜功能、项目、模块或积木", Modifier.fillMaxWidth(), focusRequester = focus)
            if (matches.isEmpty()) Text("没有匹配项，换个关键词试试", color = Palette.textDim)
            key(query) {
                val groups = remember(matches) { matches.groupBy { it.group } }
                LazyColumn(Modifier.fillMaxSize()) {
                    groups.forEach { (group, commands) ->
                        item {
                            Text(group, fontSize = 12.sp, color = Palette.accent, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                        }
                        items(commands) { cmd ->
                            Text(cmd.title, fontSize = 14.sp, color = Palette.text, maxLines = 2,
                                modifier = Modifier.fillMaxWidth().clickable { close(); cmd.action() }.padding(vertical = 12.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun FlowOverlay(state: StudioState) {
    val project = state.repo.current
    var scope by remember(project) { mutableStateOf(state.repo.currentScope) }
    var folded by remember(scope) { mutableStateOf(emptySet<String>()) }
    val rows = remember(project, scope, folded) { Outline.rows(project, scope, folded) }
    OverlayFrame("流程图", "点节点定位到画布", { state.overlay = Overlay.NONE }) { mod ->
        Column(mod.padding(horizontal = 12.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                Outline.scopes(project).forEach { (value, label) ->
                    QuietTextAction(if (value == scope) "✓ $label" else label) { scope = value }
                }
            }
            if (rows.isEmpty()) {
                Text("此处还没有积木", color = Palette.textDim, modifier = Modifier.padding(vertical = 12.dp))
                SmallButton("回画布添加积木", primary = true) {
                    state.repo.setScope(scope)
                    state.mobileSheet = MobileSheet.CANVAS
                    state.openInsert()
                }
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(rows, key = { it.id }) { row ->
                    val indent = (row.depth.coerceAtMost(7) * 20).dp
                    val branch = row.index == 0 && row.depth > 0
                    Column(Modifier.fillMaxWidth().padding(start = indent), horizontalAlignment = Alignment.CenterHorizontally) {
                        val arrow = when {
                            branch -> "↳  " + row.slotLabel.ifEmpty { "执行" }
                            row.index == 0 -> "开始"
                            else -> "↓"
                        }
                        Text(arrow, color = Palette.textDim, fontSize = 13.sp)
                        Row(Modifier.fillMaxWidth().background(if (row.container) Palette.accentSoft else Palette.panelAlt, RoundedCornerShape(10.dp))
                            .clickable { state.overlay = Overlay.NONE; state.locateOnCanvas(row.id) }
                            .padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text((if (row.disabled) "跳过 · " else "") + row.title, fontWeight = FontWeight.Medium, fontSize = 14.sp,
                                color = if (row.disabled) Palette.textDim else Palette.text, modifier = Modifier.weight(1f))
                            if (row.container) QuietTextAction(if (row.folded) "展开" else "收起") {
                                folded = if (row.folded) folded - row.id else folded + row.id
                            }
                        }
                    }
                }
            }
        }
    }
}
