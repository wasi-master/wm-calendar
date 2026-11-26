package com.wasimaster.wmcalendar.engine.platform

import kotlinx.cinterop.Arena
import kotlinx.cinterop.alloc
import kotlinx.cinterop.ptr
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import platform.posix.pthread_mutex_init
import platform.posix.pthread_mutex_lock
import platform.posix.pthread_mutex_t
import platform.posix.pthread_mutex_unlock
import platform.posix.pthread_mutexattr_init
import platform.posix.pthread_mutexattr_settype
import platform.posix.pthread_mutexattr_t

/**
 * PTHREAD_MUTEX_RECURSIVE, which is an Int on macOS and a UInt on Linux, so the shared native
 * code cannot name it: appleMain and linuxMain each give it as an Int.
 */
internal expect val mutexRecursive: Int

actual val IoDispatcher: CoroutineDispatcher get() = Dispatchers.IO

/** A recursive pthread mutex. Made once per store and kept for the life of the process. */
actual class ReentrantLock actual constructor() {
    private val arena = Arena()
    private val mutex = arena.alloc<pthread_mutex_t>()

    init {
        val attr = arena.alloc<pthread_mutexattr_t>()
        pthread_mutexattr_init(attr.ptr)
        pthread_mutexattr_settype(attr.ptr, mutexRecursive)
        pthread_mutex_init(mutex.ptr, attr.ptr)
    }

    actual fun lock() {
        pthread_mutex_lock(mutex.ptr)
    }

    actual fun unlock() {
        pthread_mutex_unlock(mutex.ptr)
    }
}
