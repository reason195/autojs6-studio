package com.autojs6.studio.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.Modifier
import androidx.compose.foundation.focusable

/**
 * 当前是否有任何模态层打开。
 *
 * 之前这个判定只列了 3 个开关，而实际同时存在的模态有 9 个；桌面端 `BackHandler` 是空实现，
 * 于是 Esc 在"新建项目确认""分步预览""错误详情"这些对话框上既关不掉对话框，又会走到
 * `repo.select(null)` 把画布上选中的积木取消掉——用户以为在关弹窗，实际改的是编辑状态。
 * 任何新增弹层都必须登记到这里，Esc 才能关得掉。
 */
internal fun StudioState.anyModalOpen(ignoreReview: Boolean = false): Boolean =
    scheduleAlert != null || inspectingId != null || syncConflict != null ||
        (overlay != Overlay.NONE && !(ignoreReview && overlay == Overlay.REVIEW)) || showTemplatePicker || showGuide ||
        showNewProjectConfirm || stepPreviewOpen || stepReplaceConfirmOpen ||
        stepDiscardConfirmOpen || stepErrorDialog.isNotBlank() ||
        deviceScriptsDialogOpen || pendingRiskyTool != null || pendingRiskyToolModule != null ||
        pendingExportConfig != null || LibraryUi.open

/**
 * Keyboard shortcuts matching the web build: F5 run on device, F7 diagnose, F8 audit,
 * F9 recorder, Ctrl+S save, Ctrl+Z undo, Ctrl+E export, Delete removes the selected block.
 */
@Composable
fun Modifier.studioShortcuts(state: StudioState): Modifier {
    return this
        .focusable()
        .onKeyEvent { ev ->
            if (ev.type != KeyEventType.KeyDown) return@onKeyEvent false
            val ctrl = ev.isCtrlPressed || ev.isMetaPressed
            val editingText = state.textFocusTracker.hasFocus
            val hasModal = state.anyModalOpen()
            when {
                ev.key == Key.F5 && ev.isShiftPressed -> { state.stopRun(); true }
                hasModal && ev.key != Key.Escape -> false
                ctrl && ev.isShiftPressed && ev.key == Key.P -> { state.overlay = Overlay.COMMANDS; true }
                ctrl && ev.isShiftPressed && ev.key == Key.Z && !editingText -> { state.redo(); true }
                ev.key == Key.F5 -> { state.run(); true }
                ev.key == Key.F6 -> { state.openOutline(); true }
                ev.key == Key.F7 -> { state.showPane(Pane.DIAG); true }
                ev.key == Key.F8 -> { state.openAudit(); true }
                ev.key == Key.F9 -> { state.openRecorder(); true }
                ctrl && ev.key == Key.S -> { state.saveNow(); true }
                ctrl && ev.key == Key.Z -> {
                    if (editingText || hasModal) false else { state.undo(); true }
                }
                ctrl && ev.key == Key.E -> { state.exportJs(); true }
                ctrl && ev.key == Key.K -> {
                    // Ctrl+K：聚焦积木搜索框。手机端顺带切到「积木」分栏；宽屏本就常显。
                    state.paletteSearchTick += 1
                    if (state.mobileSheet == MobileSheet.CANVAS || state.mobileSheet == MobileSheet.PALETTE) {
                        state.mobileSheet = MobileSheet.PALETTE
                    }
                    true
                }
                ev.key == Key.Escape -> {
                    if (hasModal) {
                        // 从最上层往下关一层：一个 Esc 只关一个弹层，不要把整摞弹窗一起清掉。
                        when {
                            state.scheduleAlert != null -> state.scheduleAlert = null
                            state.syncConflict != null -> state.syncConflict = null
                            state.inspectingId != null -> state.inspectingId = null
                            state.pendingExportConfig != null -> state.cancelPendingExportConfig()
                            state.pendingRiskyToolModule != null -> state.cancelPendingRiskyToolModule()
                            state.pendingRiskyTool != null -> state.cancelPendingRiskyTool()
                            state.stepErrorDialog.isNotBlank() -> state.stepperDismissError()
                            state.stepPreviewOpen -> state.stepperCancelPreview()
                            state.stepReplaceConfirmOpen -> state.stepReplaceConfirmOpen = false
                            state.stepDiscardConfirmOpen -> state.stepperCancelDiscard()
                            state.showNewProjectConfirm -> state.showNewProjectConfirm = false
                            state.deviceScriptsDialogOpen -> state.closeDeviceScriptsDialog()
                            LibraryUi.open -> state.closeProjectLibrary()
                            // 快速开始整页入口：Esc 也当成「看过了」，不再每次启动都弹
                            state.overlay == Overlay.GUIDE -> state.dismissGuide()
                            state.overlay != Overlay.NONE -> state.closeOverlay()
                            else -> {
                                state.showTemplatePicker = false
                                state.showGuide = false
                            }
                        }
                        true
                    } else if (state.repo.selectedId != null) {
                        state.repo.select(null)
                        true
                    } else false
                }
                ev.key == Key.Delete -> {
                    if (!editingText && !hasModal && state.repo.selectedId != null) {
                        state.removeSelected(); true
                    } else false
                }
                else -> false
            }
        }
}