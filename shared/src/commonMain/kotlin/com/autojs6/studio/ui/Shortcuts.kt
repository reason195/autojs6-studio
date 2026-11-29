package com.autojs6.studio.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
 * Keyboard shortcuts matching the web build: F5 run, F6 tests, F7 diagnose, F8 audit,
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
            val hasModal = state.overlay != Overlay.NONE || state.showTemplatePicker || state.showGuide
            when {
                ev.key == Key.F5 && ev.isShiftPressed -> { state.stopRun(); true }
                ev.key == Key.F5 -> { state.run(); true }
                ev.key == Key.F6 -> { state.runTests(); true }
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
                        // 快速开始整页入口：Esc 也当成「看过了」，不再每次启动都弹
                        if (state.overlay == Overlay.GUIDE) state.dismissGuide() else state.closeOverlay()
                        state.showTemplatePicker = false
                        state.showGuide = false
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

/** Requests focus once so shortcuts work without clicking first. */
@Composable
fun Modifier.requestStudioFocus() = this