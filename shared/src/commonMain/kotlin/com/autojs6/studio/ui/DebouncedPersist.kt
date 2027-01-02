package com.autojs6.studio.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 把「每敲一个字就写一次盘」收拢成「停手一小会儿再写」。
 *
 * 地址栏和令牌框以前是每个按键都整份重写配置文件；现在只在用户停下来之后写一次，
 * 连接 / 运行 / 退出之前调用 [flush] 立即落盘，崩溃或被杀最多丢最后这一小段输入。
 */
internal class DebouncedPersist(
    private val scope: CoroutineScope,
    private val delayMs: Long = 400,
    private val write: () -> Unit
) {
    private var job: Job? = null

    fun schedule() {
        job?.cancel()
        job = scope.launch {
            delay(delayMs)
            job = null
            write()
        }
    }

    /** 有还没落盘的改动就立刻写；没有就什么都不做。 */
    fun flush() {
        val pending = job ?: return
        if (!pending.isActive) return
        pending.cancel()
        job = null
        write()
    }

    /** 取消在途的防抖任务（用于退出前改走同步落盘）。 */
    fun cancel() {
        job?.cancel()
        job = null
    }
}
