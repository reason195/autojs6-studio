package com.autojs6.studio.ui

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 取消在途单步助手任务并安全复位状态锁（递增代次，阻止旧协程 finally 误解新任务锁）。 */
internal fun StudioState.cancelStepper() {
    stepperToken++
    stepperJob?.cancel()
    stepperJob = null
    stepBusy = false
    stepYoloBusy = false
    stepWaitInProgress = false
}

/** 单步助手的协程统一出入口：新任务先取消上一个，保证关闭面板能真正停手且旧任务 finally 不踩踏新任务锁。 */
internal fun StudioState.launchStepper(block: suspend CoroutineScope.() -> Unit) {
    val token = ++stepperToken
    stepperJob?.cancel()
    stepBusy = true
    stepperJob = scope.launch {
        try {
            block()
        } finally {
            // 只有仍是最新一代任务才复位锁，旧协程的 finally 不会击穿新任务的互斥。
            if (stepperToken == token) {
                stepBusy = false
                stepYoloBusy = false
                stepWaitInProgress = false
                stepperJob = null
            }
        }
    }
}

/** 协程安全的 runCatching：始终透传 CancellationException，避免取消失效或旧任务写回脏状态。 */
internal inline fun <T> runSuspendCatching(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    Result.failure(e)
}