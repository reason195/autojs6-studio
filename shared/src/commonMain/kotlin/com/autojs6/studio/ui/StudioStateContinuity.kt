package com.autojs6.studio.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.bridge.McpClient
import com.autojs6.studio.model.Project
import com.autojs6.studio.runtime.projectKey
import com.autojs6.studio.security.Redaction
import com.autojs6.studio.step.StepEntry
import com.autojs6.studio.ui.panes.SmallButton
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

internal data class ScriptBaseline(val device: String, val path: String, val content: String)
internal data class SyncConflict(val remote: ScriptBaseline, val origin: Project, val local: String)

internal fun StudioState.boundDevice(target: String = bridgeUrl): McpClient {
    val url = target.trim()
    val auth = bridge.authMap()[normUrl(url)] ?: bridge.currentAuthHeader()?.takeIf { normUrl(bridge.currentUrl) == normUrl(url) }
    return McpClient(http, label = "AutoJs6").also { c ->
        c.setUrl(url)
        if (!auth.isNullOrBlank()) c.setAuthFor(url, auth)
    }
}

internal fun firstChange(a: String, b: String): String {
    val left = a.lineSequence().iterator()
    val right = b.lineSequence().iterator()
    var line = 0
    while (left.hasNext() || right.hasNext()) {
        line++
        val old = if (left.hasNext()) left.next() else null
        val new = if (right.hasNext()) right.next() else null
        if (old != new) {
            fun clean(value: String?) = value?.let { Redaction.redactAndTruncate(it, 150) } ?: "（无）"
            return "首处差异在第 $line 行\n手机  ${clean(old)}\n画布  ${clean(new)}"
        }
    }
    return "文件换行格式不同"
}

@Composable
internal fun SyncConflictDialog(state: StudioState, diff: SyncConflict) {
    val cancel = { state.syncConflict = null; state.deviceScriptsStatus = "已取消同步，手机文件未更改" }
    AlertDialog(onDismissRequest = cancel, containerColor = Palette.card,
        title = { Text("手机上已有同名脚本", color = Palette.text) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("${diff.remote.path}\n手机内容已经变化，或尚未建立同步记录。覆盖会替换整个手机文件。", color = Palette.text)
                Text(firstChange(diff.remote.content, diff.local), color = Palette.textDim, fontSize = 13.sp)
            }
        },
        confirmButton = {
            SmallButton("确认覆盖手机文件") {
                state.syncConflict = null
                if (state.repo.current === diff.origin && state.normUrl(state.bridgeUrl) == diff.remote.device)
                    state.pushScript(diff.remote.path, diff)
                else state.toast("设备或画布已改变，请重新发起同步")
            }
        },
        dismissButton = { SmallButton("保留手机文件", primary = true, onClick = cancel) }
    )
}

@Serializable
internal data class StepDraft(val pkg: String, val app: String, val stage: Int, val entries: List<StepEntry>)
private const val DRAFTS = "a6studio.stepdrafts.v1"

private fun StudioState.currentDraft() = StepDraft(stepTargetPkg, stepTargetApp, stepWizardStage, stepEntries)

internal fun StudioState.saveStepDraft() {
    val key = activeDraftKey
    if (key.isEmpty()) return
    val draft = currentDraft()
    if (stepDrafts[key] == draft || (draft.entries.isEmpty() && key !in stepDrafts)) return
    val next = stepDrafts.toMutableMap()
    next.remove(key)
    if (draft.entries.isNotEmpty()) next[key] = draft
    while (next.size > 12) next.remove(next.keys.first())
    val data = lenientJson.encodeToString(next)
    if (Redaction.assertNoPlaintextSecrets(data).isNotEmpty()) {
        toast("步骤草稿含敏感内容，未自动保存")
        return
    }
    if (platform.writeTextFile(DRAFTS, data)) stepDrafts = next
    else toast("保存步骤草稿失败")
}

internal fun StudioState.observeStepDrafts() {
    stepDrafts = runCatching {
        lenientJson.decodeFromString<Map<String, StepDraft>>(platform.readTextFile(DRAFTS) ?: "{}")
    }.getOrDefault(emptyMap())
    switchStepDraft()
    scope.launch {
        snapshotFlow { currentDraft() }.collect {
            draftJob?.cancel()
            draftJob = scope.launch { delay(400); saveStepDraft() }
        }
    }
}

/** 与工程切换同步执行。异步恢复会清掉用户在新工程里刚录入的步骤。 */
internal fun StudioState.switchStepDraft() {
    val key = projectKey(repo.current)
    if (key == activeDraftKey) return
    draftJob?.cancel()
    if (activeDraftKey.isNotEmpty()) {
        saveStepDraft()
        cancelStepper()
        stepperCancelPreview()
        stepperCancelDiscard()
        stepReplaceConfirmOpen = false
        stepWaitDialogOpen = false
        stepBlockPickerOpen = false
        stepErrorDialog = ""
        watchEnabled = false
        watchValues = emptyMap()
        runSession.runStoppedAtBreakpointId = null
        runSession.runFailedBlockId = null
        runSession.runFailedBlockLabel = ""
        runSession.runFailureText = null
        repairTarget = null
        repairResult = null
        syncConflict = null
        syncBaseline = null
    }
    activeDraftKey = key
    val draft = stepDrafts[key]
    stepTargetApp = draft?.app.orEmpty()
    stepTargetPkg = draft?.pkg.orEmpty()
    stepEntries = draft?.entries.orEmpty()
    stepWizardStage = draft?.stage?.coerceIn(0, 4) ?: 0
    stepInsertAfterIndex = null
    stepCandidates = emptyList()
    stepTargetMismatchPkg = ""
    stepTargetMismatchLabel = ""
    stepLastClickedSelector = null
    stepWaitNeedsRetry = false
    stepLayoutsText = ""
    stepAllBoundsNodes = emptyList()
    stepLayoutNodes = emptyList()
    stepScreenshotBase64 = null
    stepStatus = if (draft == null) "" else "已恢复 ${draft.entries.size} 步草稿，请重新识别当前页面"
}
