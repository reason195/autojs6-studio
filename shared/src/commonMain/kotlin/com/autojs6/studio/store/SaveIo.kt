package com.autojs6.studio.store

import kotlinx.coroutines.CoroutineDispatcher

/**
 * 项目文件写入锁。主线程的同步保存（切项目、导出、dispose）与 IO 线程的防抖保存共用一把锁，
 * 同一时刻只有一个写入在落盘。用阻塞锁而不是协程 Mutex：同步调用方都不是 suspend，
 * Mutex 只能靠 runBlocking 在主线程上等，效果一样还多一层死锁风险。
 */
internal expect fun <T> withSaveLock(lock: Any, block: () -> T): T

/** 防抖保存的编码与写盘所用调度器（commonMain 里拿不到 Dispatchers.IO）。 */
internal expect val saveDispatcher: CoroutineDispatcher
