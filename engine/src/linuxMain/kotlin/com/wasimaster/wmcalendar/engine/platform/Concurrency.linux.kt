package com.wasimaster.wmcalendar.engine.platform

internal actual val mutexRecursive: Int = platform.posix.PTHREAD_MUTEX_RECURSIVE.toInt()
