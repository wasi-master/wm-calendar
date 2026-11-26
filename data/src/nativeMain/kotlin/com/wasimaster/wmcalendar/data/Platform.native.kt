package com.wasimaster.wmcalendar.data

import kotlin.native.concurrent.ThreadLocal

/** Each thread's values, by the [ThreadLocalValue] that set them. */
@ThreadLocal
private object ThreadSlots {
    val values = HashMap<ThreadLocalValue<*>, Any>()
}

actual class ThreadLocalValue<T : Any> actual constructor() {
    @Suppress("UNCHECKED_CAST")
    actual fun get(): T? = ThreadSlots.values[this] as T?

    actual fun set(value: T?) {
        if (value == null) ThreadSlots.values.remove(this) else ThreadSlots.values[this] = value
    }
}
