package com.wasimaster.wmcalendar.engine.platform

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

actual val IoDispatcher: CoroutineDispatcher get() = Dispatchers.Default

// One thread: nothing to guard against.
actual class ReentrantLock actual constructor() {
    actual fun lock() {}
    actual fun unlock() {}
}
