package com.wasimaster.wmcalendar.engine.platform

import kotlinx.coroutines.CoroutineDispatcher

/**
 * Where blocking work goes: Dispatchers.IO on the JVM and in native code; the browser has one
 * thread and no blocking calls, so there it is Dispatchers.Default.
 */
expect val IoDispatcher: CoroutineDispatcher

/**
 * A lock one thread may take again while holding it, for the few places the store guards plain
 * state across threads (java's `synchronized`). A no-op in the browser, which has one thread.
 */
expect class ReentrantLock() {
    fun lock()
    fun unlock()
}

inline fun <T> ReentrantLock.withLock(block: () -> T): T {
    lock()
    try {
        return block()
    } finally {
        unlock()
    }
}
