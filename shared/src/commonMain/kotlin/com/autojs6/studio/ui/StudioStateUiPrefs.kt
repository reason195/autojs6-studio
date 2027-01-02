package com.autojs6.studio.ui

import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * 界面偏好持久化（当前页签 / 手机分栏 / 分隔条宽度 / 更新检查开关）与连接后接续跳转。
 * 从 [StudioState] 拆出以缩减核心状态类体积。
 */
internal fun StudioState.restoreUiState() {
    val raw = platform.readTextFile(StudioState.UI_STATE_PATH) ?: return
    runCatching {
        val obj = Json.parseToJsonElement(raw) as? JsonObject ?: return
        (obj["pane"] as? JsonPrimitive)?.contentOrNull?.let { p ->
            Pane.entries.firstOrNull { it.name == p }?.let { showPane(it) }
        }
        workspace = WorkspacePrefs.from(obj)
        (obj["sheet"] as? JsonPrimitive)?.contentOrNull?.let { s ->
            MobileSheet.entries.firstOrNull { it.name == s }?.let { mobileSheet = it }
        }
        (obj["checkUpdates"] as? JsonPrimitive)?.contentOrNull?.let { c -> checkUpdatesOnStart = c != "false" }
    }
}

private fun StudioState.uiStateJson(): String = buildJsonObject {
    put("pane", pane.name)
    workspace.store(this)
    put("sheet", mobileSheet.name)
    put("checkUpdates", checkUpdatesOnStart)
}.toString()

internal fun StudioState.persistUiState() {
    platform.writeTextFile(StudioState.UI_STATE_PATH, uiStateJson())
}

internal fun StudioState.persistUiStateInBackground() {
    val raw = uiStateJson()
    scope.launch(com.autojs6.studio.store.saveDispatcher) {
        platform.writeTextFile(StudioState.UI_STATE_PATH, raw)
    }
}

/** 连接成功后要自动进入的下一步（快速开始里「先连接再去做事」的那两条路）。 */
internal fun StudioState.connectThen(target: AfterConnect) {
    openDeviceConnection()
    afterConnect = target
}

internal fun StudioState.resumeAfterConnect() {
    val target = afterConnect ?: return
    afterConnect = null
    if (pane != Pane.DEVICE || deviceTab != "connect" || mobileSheet != MobileSheet.DEVICE ||
        overlay != Overlay.NONE || LibraryUi.open || showGuide || showTemplatePicker) return
    when (target) {
        AfterConnect.STEPS -> openStepBuilder()
        AfterConnect.SAMPLES -> openTemplates()
        AfterConnect.CANVAS -> mobileSheet = MobileSheet.CANVAS
    }
}
