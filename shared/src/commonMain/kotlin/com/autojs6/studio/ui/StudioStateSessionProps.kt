package com.autojs6.studio.ui

import com.autojs6.studio.bridge.McpClient
import com.autojs6.studio.runtime.RunStepTiming
import kotlinx.coroutines.Job

/**
 * 仅供 `com.autojs6.studio.ui` 包内使用的子容器转发属性（运行会话 / 诊断落盘 / ProxyPin），
 * 减少 [StudioState] 顶层样板属性并保持所有现有扩展文件零改动。
 */
internal var StudioState.stopPending: Boolean
    get() = runSession.stopPending
    set(v) { runSession.stopPending = v }
internal var StudioState.runSubmitted: Boolean
    get() = runSession.runSubmitted
    set(v) { runSession.runSubmitted = v }
internal var StudioState.scheduledRunPending: Boolean
    get() = runSession.scheduledRunPending
    set(v) { runSession.scheduledRunPending = v }
internal var StudioState.runName: String
    get() = runSession.runName
    set(v) { runSession.runName = v }
internal var StudioState.activeExecutionId: Long?
    get() = runSession.activeExecutionId
    set(v) { runSession.activeExecutionId = v }
internal var StudioState.runStartedAt: Long
    get() = runSession.runStartedAt
    set(v) { runSession.runStartedAt = v }
internal var StudioState.runLastTraceAt: Long
    get() = runSession.runLastTraceAt
    set(v) { runSession.runLastTraceAt = v }
internal val StudioState.runTraceTimings: MutableList<RunStepTiming>
    get() = runSession.runTraceTimings
internal var StudioState.runToken: Long
    get() = runSession.runToken
    set(v) { runSession.runToken = v }
internal var StudioState.runTargetUrl: String
    get() = runSession.runTargetUrl
    set(v) { runSession.runTargetUrl = v }
internal var StudioState.runAuthHeader: String?
    get() = runSession.runAuthHeader
    set(v) { runSession.runAuthHeader = v }
internal var StudioState.runClient: McpClient?
    get() = runSession.runClient
    set(v) { runSession.runClient = v }
internal var StudioState.runTargetLockToastAt: Long
    get() = runSession.runTargetLockToastAt
    set(v) { runSession.runTargetLockToastAt = v }
internal var StudioState.diagJob: Job?
    get() = codeDiag.diagJob
    set(v) { codeDiag.diagJob = v }
internal var StudioState.lastSaveFailShown: String?
    get() = codeDiag.lastSaveFailShown
    set(v) { codeDiag.lastSaveFailShown = v }
internal var StudioState.proxyPinTestJob: Job?
    get() = proxyPinState.testJob
    set(v) { proxyPinState.testJob = v }
internal var StudioState.proxyPinLastOkAt: Long
    get() = proxyPinState.lastOkAt
    set(v) { proxyPinState.lastOkAt = v }
