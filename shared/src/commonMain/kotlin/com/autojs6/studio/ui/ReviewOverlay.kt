package com.autojs6.studio.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import kotlinx.coroutines.launch
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.ui.canvas.locateOnCanvas
import com.autojs6.studio.ui.components.CollapsibleCard
import com.autojs6.studio.ui.components.StudioCard
import com.autojs6.studio.ui.fields.InlineField
import com.autojs6.studio.ui.panes.SmallButton

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReviewOverlay(state: StudioState) {
    var variablesOpen by remember { mutableStateOf(state.watchEnabled) }
    var devicesOpen by remember { mutableStateOf(false) }
    var scheduleOpen by remember { mutableStateOf(state.schedule != null) }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var minutes by remember { mutableStateOf("10") }
    var confirm by remember { mutableStateOf(false) }
    var targets by remember(state.repo.current.bridge) { mutableStateOf(emptySet<String>()) }
    val close = { state.preflightJob?.cancel(); state.overlay = Overlay.NONE }
    OverlayFrame("运行前检查", state.repo.current.name, close) { mod ->
        Column(mod.verticalScroll(scroll).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            StudioCard {
                Text(state.preflight.ifBlank { "点击刷新检查，查看当前工程和设备状态" }, color = Palette.text, fontSize = 14.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallButton("刷新检查") { state.checkReadiness() }
                    SmallButton("真机设置") { close(); state.openDeviceConnection() }
                    SmallButton("查看诊断") { close(); state.showPane(Pane.DIAG) }
                    SmallButton("去运行", primary = true) { close(); state.showPane(Pane.RUN) }
                }
            }
            CollapsibleCard("变量 · ${state.repo.scopeLabel()}", variablesOpen, { variablesOpen = !variablesOpen }) {
                Text("按参数和表达式查找可能的引用。开启观察后，下一次运行会把数值和布尔值写入手机控制台。请避免观察敏感数据。", color = Palette.textDim, fontSize = 12.sp)
                SmallButton(if (state.watchEnabled) "停止观察并清空" else "观察数值和布尔值", enabled = !state.running) {
                    state.watchEnabled = !state.watchEnabled
                    state.watchValues = emptyMap()
                }
                val body = state.repo.scopeList()
                val vars = remember(body) { variablesOf(body) }
                if (vars.isEmpty()) Text("当前作用域没有变量", color = Palette.textDim, fontSize = 13.sp)
                vars.forEach { variable ->
                    val value = state.watchValues[variable.block]
                    Text("${variable.name} · ${variable.source}" + (value?.let { " = $it" } ?: ""), color = Palette.text, fontSize = 14.sp)
                    FlowRow {
                        QuietTextAction("定义位置") { close(); state.locateOnCanvas(variable.block) }
                        variable.references.forEachIndexed { i, id ->
                            QuietTextAction("引用 ${i+1}") { close(); state.locateOnCanvas(id) }
                        }
                    }
                }
            }
            CollapsibleCard("多设备兼容性检查", devicesOpen, { devicesOpen = !devicesOpen }) {
                Text("选择已保存的设备，逐台读取版本、分辨率、无障碍和目标应用。结果显示在本页顶部，不切换运行目标或执行脚本。", color = Palette.textDim, fontSize = 12.sp)
                val devices = state.repo.current.bridge.devices
                if (devices.isEmpty()) Text("连接成功后可在这里选择设备", color = Palette.textDim)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    devices.forEachIndexed { index, d ->
                        val selected = d.url in targets
                        SmallButton("${index + 1}. ${d.name.ifBlank { "设备" }}", primary = selected) {
                            targets = if (selected) targets - d.url else targets + d.url
                        }
                    }
                }
                SmallButton("检查所选设备（${targets.size}）", enabled = targets.isNotEmpty()) {
                    scope.launch { scroll.scrollTo(0) }
                    state.checkReadiness(devices.map { it.url }.filter { it in targets })
                }
                Text("多设备运行记录", color = Palette.text, fontWeight = FontWeight.SemiBold)
                Text("切换设备后手动运行同一工程，可在此对照最近的结果和耗时。", color = Palette.textDim, fontSize = 12.sp)
                state.runHistory.forEach { record ->
                    Text("${record.device.ifBlank { "未知设备" }} · ${record.mode} · ${record.statusLabel} · ${record.durationMs}ms", color = Palette.text, fontSize = 13.sp)
                }
                FlowRow {
                    state.repo.current.bridge.devices.forEach { d ->
                        QuietTextAction("切换到 ${d.name.ifBlank { "已保存设备" }}", enabled = !state.running) {
                            close(); state.openDeviceConnection(); state.switchDevice(d.url)
                        }
                    }
                }
            }
            CollapsibleCard("单次定时运行", scheduleOpen, { scheduleOpen = !scheduleOpen }) {
                Text("仅当前会话有效。保持 Studio 开启，修改工程、切换设备或另行运行都会取消本次计划。", color = Palette.textDim, fontSize = 12.sp)
                state.runHistory.filter { it.scheduled }.take(3).forEach { record ->
                    Text("${record.device} · ${record.statusLabel} · ${record.durationMs}ms" +
                        (record.error?.let { " · ${it.take(80)}" } ?: ""), color = if (record.ok) Palette.ok else Palette.warn, fontSize = 13.sp)
                }
                if (state.scheduleNote.isNotBlank()) Text(state.scheduleNote, color = Palette.accent, fontSize = 13.sp)
                if (state.schedule != null) SmallButton("取消计划") { state.cancelSchedule() }
                else {
                    Text("延迟分钟数（1–1440）", color = Palette.textDim, fontSize = 13.sp)
                    InlineField(minutes, { minutes = it; confirm = false }, Modifier.fillMaxWidth())
                    if (!state.canPlanRun()) Text("请连接设备并确保主程序有可执行步骤，无待审查的外部改动", fontSize = 12.sp, color = Palette.warn)
                    if (confirm) Text("${state.deviceInfo?.label.orEmpty()} 将执行整个工程，含所有已启用动作。", color = Palette.warn)
                    SmallButton(if (confirm) "确认 $minutes 分钟后完整运行" else "设置计划",
                        enabled = state.canPlanRun() &&
                            (minutes.toIntOrNull() ?: 0) in 1..1440) {
                        if (confirm) { state.planRun(minutes.toInt()); confirm = false } else confirm = true
                    }
                }
            }
        }
    }
}
