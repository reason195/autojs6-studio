package com.autojs6.studio.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.autojs6.studio.bridge.DeviceInfo
import com.autojs6.studio.model.Project
import com.autojs6.studio.platform.nowMillis
import com.autojs6.studio.runtime.PartialRun
import com.autojs6.studio.runtime.RunRecord
import com.autojs6.studio.runtime.projectKey
import com.autojs6.studio.runtime.withRunRecord
import com.autojs6.studio.ui.panes.SmallButton
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal data class PlannedRun(
    val project: Project, val device: String, val info: DeviceInfo,
    val due: Long, val runToken: Long, val connection: Long
)

internal fun StudioState.canPlanRun() = !running && schedule == null && bridgeUrl.isNotBlank() &&
    deviceStatusLevel == "ok" && deviceInfo != null && autojs6Conn != "err" &&
    !repo.current.externalPatchPending && repo.current.root.children["body"].orEmpty().any { !it.disabled }

internal fun StudioState.recordSkippedSchedule(project: Project, device: String, reason: String) {
    val record = RunRecord(at = nowMillis(), status = "skipped", mode = "定时 · 完整运行",
        device = device, error = reason, scheduled = true)
    runHistoryMap = runHistoryMap.withRunRecord(projectKey(project), record)
    runHistoryStore.save(runHistoryMap)
    scheduleNote = reason
}

internal fun StudioState.cancelSchedule(reason: String = "已取消定时任务") {
    val planned = schedule ?: return
    scheduleJob?.cancel()
    scheduleJob = null
    schedule = null
    recordSkippedSchedule(planned.project, planned.info.label, reason)
    toast(reason)
}

internal fun StudioState.planRun(minutes: Int) {
    if (minutes !in 1..1440 || !canPlanRun()) return
    val wait = minutes * 60_000L
    val planned = PlannedRun(repo.current, normUrl(bridgeUrl), deviceInfo ?: return, nowMillis() + wait, runSession.runToken, connectSeq)
    schedule = planned
    scheduleNote = "将在 $minutes 分钟后运行一次 · 请保持 Studio 开启"
    scheduleJob = scope.launch {
        delay(wait)
        executeSchedule(planned)
    }
}

private fun StudioState.scheduleBlocked(plan: PlannedRun) =
    plan.project !== repo.current || normUrl(bridgeUrl) != plan.device ||
        plan.connection != connectSeq || plan.info != deviceInfo || deviceStatusLevel != "ok" || autojs6Conn == "err" ||
        running || runSession.runToken != plan.runToken || anyModalOpen(ignoreReview = true) || anyAiBusy() ||
        stepBusy || stepFullscreen || mobileSheet == MobileSheet.STEP || deviceToolRunning || toolFlowRunning ||
        quickControlBusy || recorderState.status == com.autojs6.studio.recorder.RecorderStatus.RECORDING

/** 到期前后都核对目标。拒绝补跑，连接失败时不发送脚本。 */
internal suspend fun StudioState.executeSchedule(plan: PlannedRun, clock: () -> Long = ::nowMillis) {
    if (schedule !== plan || clock() < plan.due) return
    val fresh = if (scheduleBlocked(plan) || clock() - plan.due > 60_000L) null else
        runSuspendCatching { boundDevice().deviceInfo(timeoutMs = 5_000) }.getOrNull()
    if (schedule !== plan) return
    schedule = null
    scheduleJob = null
    // 手机时间和电量会变化，比较机型、系统与应用标识。
    if (fresh == null || fresh.model.isBlank() || fresh.label != plan.info.label ||
        fresh.androidApi != plan.info.androidApi || fresh.pluginId != plan.info.pluginId ||
        scheduleBlocked(plan) || clock() - plan.due !in 0..60_000L) {
        recordSkippedSchedule(plan.project, plan.info.label, "设备、画布或运行状态有变化，或计划已超时，定时任务未执行")
        scheduleAlert = scheduleNote
        return
    }
    preflightJob?.cancel()
    overlay = Overlay.NONE
    scheduleNote = "定时任务已启动"
    showPane(Pane.RUN)
    startRun(PartialRun.full(plan.project), scheduled = true)
}

@Composable
internal fun ScheduleAlert(state: StudioState) {
    val text = state.scheduleAlert ?: return
    val close = { state.scheduleAlert = null }
    AlertDialog(onDismissRequest = close, containerColor = Palette.card,
        title = { Text("定时运行提醒", color = Palette.text) },
        text = { Text(text, color = Palette.text) },
        confirmButton = { SmallButton("知道了", primary = true, onClick = close) })
}
