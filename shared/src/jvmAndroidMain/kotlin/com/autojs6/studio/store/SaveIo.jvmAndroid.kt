package com.autojs6.studio.store

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

internal actual fun <T> withSaveLock(lock: Any, block: () -> T): T = synchronized(lock, block)

internal actual val saveDispatcher: CoroutineDispatcher get() = Dispatchers.IO
