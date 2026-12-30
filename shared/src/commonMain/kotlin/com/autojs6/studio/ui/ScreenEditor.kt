package com.autojs6.studio.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.model.Scope
import com.autojs6.studio.picker.*
import com.autojs6.studio.ui.panes.SmallButton
import kotlinx.coroutines.delay

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ScreenEditor(state: StudioState) {
    val s = state.pickerState
    val repair = state.repairTarget
    var live by remember { mutableStateOf(false) }
    val ready = state.bridgeUrl.isNotBlank() && state.screenSource == state.normUrl(state.bridgeUrl) &&
        s.target?.blockId == ""
    val old = repair?.original?.params?.get("value")?.asText().orEmpty()
    val suggestions = remember(old, s.nodes) { similarControls(old, s.nodes) }
    var chosen by remember(s.selected, s.nodes) { mutableStateOf<Candidate?>(null) }
    val candidate = chosen?.takeIf { it in s.candidates } ?: s.chosen
    val canPoll = live && ready && s.selected == null && s.region == null && !state.drawSwipe &&
        state.overlay == Overlay.NONE && s.error == null && !state.running
    LaunchedEffect(canPoll) {
        while (canPoll) {
            delay(4000)
            if (state.pickerJob?.isActive != true) state.pickerRefresh()
        }
    }
    Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            SmallButton(when {
                state.bridgeUrl.isBlank() -> "连接真机"
                ready -> "刷新画面"
                else -> "读取画面"
            }, primary = true, enabled = !s.busy) {
                if (state.bridgeUrl.isBlank()) state.openDeviceConnection() else state.readScreen()
            }
            if (ready) {
                QuietTextAction(if (s.view == PickerView.LIST) "截图" else "控件树") {
                    state.pickerSetView(if (s.view == PickerView.LIST) PickerView.SHOT else PickerView.LIST)
                }
                QuietTextAction(if (live) "停止刷新" else "每 4 秒刷新") { live = !live }
                if (repair == null) QuietTextAction(if (state.drawSwipe) "结束画滑动" else "画滑动") {
                    state.drawSwipe = !state.drawSwipe
                    state.pickerClearSwipePoints()
                }
            }
        }
        if (!ready) {
            Text(if (state.bridgeUrl.isBlank()) "请先连接 AutoJs6 真机" else "读取当前截图，点选要添加或修复的控件。", color = Palette.textDim)
            if (state.bridgeUrl.isNotBlank()) QuietTextAction("更换设备") { state.openDeviceConnection() }
            return@Column
        }
        Text(s.error ?: when {
            s.busy -> "正在读取控件…"
            state.drawSwipe -> "在截图上拖动选择起点和终点"
            s.region != null -> "已框选区域"
            live && !canPoll -> "已暂停刷新，重新读取画面可继续"
            s.view == PickerView.SHOT && s.shotBase64 == null -> s.hint
            else -> "点选控件或框选区域 · 仅查看，不操作手机"
        }, fontSize = 12.sp, color = if (s.error != null) Palette.err else Palette.textDim)
        if (s.region != null) QuietTextAction("退出框选") { state.pickerClearRegion() }
        if (s.view == PickerView.SHOT) PickerShot(state, Modifier.weight(1f).fillMaxWidth())
        else PickerTree(state, Modifier.weight(1f).fillMaxWidth())
        val details = key(s.selected, state.repairResult) { rememberScrollState() }
        Column(Modifier.fillMaxWidth().heightIn(max = 236.dp).verticalScroll(details),
            verticalArrangement = Arrangement.spacedBy(5.dp)) {
            if (state.drawSwipe) {
                val (a, b) = s.swipePoints
                if (a != null && b != null) SmallButton("添加滑动  $a → $b", primary = true) { state.addScreenSwipe() }
                return@Column
            }
            state.repairResult?.let { id ->
                Text("已修改定位 · 尚未试跑", color = Palette.ok, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (state.repo.scopeOfBlock(id) == Scope.Root) {
                        SmallButton("在真机试跑此块") { state.showPane(Pane.RUN); state.runBlockOnly(id) }
                    }
                    SmallButton("从头完整运行") { state.run() }
                    QuietTextAction("完成") { state.repairResult = null }
                }
                return@Column
            }
            if (repair != null) {
                Text("原定位  $old", color = Palette.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                if (suggestions.isNotEmpty()) {
                    Text("相似控件 · 选中后验证", color = Palette.textDim, fontSize = 12.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        suggestions.forEach { node ->
                            QuietTextAction(PickToBlock.label(node)) { state.pickerSelect(node) }
                        }
                    }
                } else if (!s.busy) Text("可在画面或控件树里手动选择", color = Palette.textDim, fontSize = 12.sp)
                QuietTextAction("取消修复") { state.repairTarget = null }
            }
            if (s.selected != null) {
                Text("${s.selected.label.take(48)} · ${if (candidate == null) "还没有唯一匹配" else "唯一匹配"}",
                    color = Palette.text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    s.candidates.filter { it.unique }.forEach { c ->
                        QuietTextAction((if (candidate == c) "✓ " else "") + c.label) { chosen = c }
                    }
                }
                if (candidate != null) {
                    Text("${candidate.by} = ${candidate.value} ${candidate.compass}", fontSize = 12.sp, color = Palette.textDim)
                    if (repair == null) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf("clickNode" to "点击", "waitText" to "等待", "expectText" to "确认成功",
                                "existsVar" to "判断存在", "nodeTextVar" to "读取文本").forEach { (type, label) ->
                                SmallButton("＋ $label", primary = type == "clickNode") { state.confirmScreenAction(type, candidate) }
                            }
                        }
                    }
                }
            }
        }
        if (!state.drawSwipe && state.repairResult == null && s.selected != null && candidate?.unique == true) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallButton("仅验证", enabled = !s.busy) { state.confirmScreenAction(null, candidate) }
                if (repair != null) {
                    SmallButton("仅替换此块定位", primary = true, enabled = !s.busy) {
                        state.confirmScreenAction(repair.original.type, candidate)
                    }
                }
            }
        }
    }
}
