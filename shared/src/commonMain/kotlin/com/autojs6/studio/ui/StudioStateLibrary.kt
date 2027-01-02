package com.autojs6.studio.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.autojs6.studio.store.LibraryEntry
import com.autojs6.studio.store.ProjectLibrary
import kotlinx.coroutines.launch

/** C5：项目库 UI 状态（抽屉开关 + 列表快照）。 */
object LibraryUi {
    var open by mutableStateOf(false)
    var entries by mutableStateOf<List<LibraryEntry>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    private var generation = 0

    /** 直接给出最新列表，并作废还在路上的后台读取。 */
    fun show(latest: List<LibraryEntry>) {
        generation++
        loading = false
        entries = latest
    }

    /** 后台读取列表。期间列表若被 [show] 或另一次读取更新过，这次的结果就是旧的，丢掉。 */
    suspend fun load(read: suspend () -> List<LibraryEntry>) {
        val mine = ++generation
        loading = true
        try {
            val result = read()
            if (mine == generation) entries = result
        } finally {
            if (mine == generation) loading = false
        }
    }
}

private val StudioState.library get() = ProjectLibrary(repo.storageForLibrary, repo)

internal suspend fun StudioState.recentProjects(): List<LibraryEntry> = library.recentAsync()

internal fun StudioState.openRecentProject(slot: String) {
    if (!flushSave()) return
    val err = library.switchTo(slot)
    if (err != null) {
        toast(err)
        return
    }
    cancelProjectScopedWork()
    refreshAll()
    mobileSheet = MobileSheet.CANVAS
    toast("已打开「${repo.current.name}」")
}

private fun StudioState.refreshLibraryEntriesAsync() {
    scope.launch { LibraryUi.load { library.listAsync() } }
}

fun StudioState.openProjectLibrary() {
    LibraryUi.open = true
    refreshLibraryEntriesAsync()
}
fun StudioState.closeProjectLibrary() { LibraryUi.open = false }

/** 顶栏「新建空项目」前把当前项目存进库里，避免它被下一个空项目直接覆盖掉。 */
internal fun StudioState.stashCurrentToLibrary(): Boolean = library.stashCurrent()

/** [projectChanged]：当前项目已被换掉（切换/新建成功）。复制只写库、删除只删库里的其他项目，都不算。 */
private fun StudioState.afterLibraryOp(err: String?, ok: String, projectChanged: Boolean = false) {
    if (err != null) toast(err) else { if (projectChanged) cancelProjectScopedWork(); refreshAll(); toast(ok) }
    // 变更后立即用磁盘索引刷新列表（命中索引时零工程反序列化，同时保证调用后立即可见）。
    LibraryUi.show(library.list())
}

/**
 * 停掉仍在为旧项目工作的 AI / 拾取任务，清掉绑定旧项目的待审内容。否则迟到的生成结果会写进新项目的
 * aiWorkflowPlan，用户一点「写入画布」就落到了别的项目上；拾取器按 blockId 回填，也会写错项目。
 */
internal fun StudioState.cancelProjectScopedWork() {
    afterConnect = null
    stepFullscreen = false
    canvasNavigation.reset()
    if (schedule != null) cancelSchedule("已切换项目，计划已取消")
    scheduleNote = ""
    watchEnabled = false
    watchValues = emptyMap()
    inspectingId = null
    insertPoint = null
    syncConflict = null
    syncBaseline = null
    repairTarget = null
    repairResult = null
    screenSource = ""
    runSession.runStoppedAtBreakpointId = null
    runSession.runFailedBlockId = null
    runSession.runFailedBlockLabel = ""
    runSession.runFailureText = null
    preflightJob?.cancel()
    preflight = ""
    if (aiAgentRunning || aiAgentJob != null) stopAiDeviceAgent()
    cancelAgentToolsJobs()
    aiWorkflowJob?.cancel()
    aiWorkflowJob = null
    aiWorkflowBusy = false
    aiWorkflowStatus = ""
    aiWorkflowPlan = null
    aiWorkflowPlanBaseline = null
    aiLastFixErrorLog = ""
    pendingAiWorkflowPreview = null
    pendingAiWorkflowRequest = null
    pendingAiWorkflowConfig = null
    pendingAiWorkflowProvider = null
    aiWorkflowSessionEntryId = null
    cancelAiInlineWork()
    aiDiagJob?.cancel()
    aiDiagJob = null
    aiDiagBusy = false
    aiDiagIssue = null
    aiDiagTarget = null
    aiDiagReview = null
    aiDiagStatus = ""
    aiDiagAppliedCandidateId = ""
    pendingAiDiagIssue = null
    pendingAiDiagTarget = null
    pendingAiDiagConfig = null
    pendingAiDiagCloudPreview = null
    aiDiagSessionEntryId = null
    cancelAiTestWork()
    pendingAiAgentAction = null
    pendingAiAgentCloudConfirm = null
    aiAgentRepairLogs = emptyList()
    closeOverlay()
}

fun StudioState.switchProject(slot: String) { flushSave(); afterLibraryOp(library.switchTo(slot), "已切换项目", projectChanged = true) }
fun StudioState.newLibraryProject(name: String = "") { flushSave(); afterLibraryOp(library.createNew(name), "已新建项目，原项目已存入项目库", projectChanged = true) }
fun StudioState.duplicateCurrentProject() { flushSave(); afterLibraryOp(library.duplicateCurrent(), "已复制为副本") }
fun StudioState.deleteLibraryProject(slot: String) {
    flushSave()
    val err = runCatching { library.delete(slot) }.exceptionOrNull()?.let { it.message ?: "删除失败" }
    afterLibraryOp(err, "已删除项目")
}
fun StudioState.renameLibraryProject(slot: String, name: String) {
    val ok = runCatching { library.rename(slot, name) }.getOrDefault(false)
    if (!ok) toast("重命名失败：项目可能已被删除或磁盘不可写")
    LibraryUi.show(library.list())
}
