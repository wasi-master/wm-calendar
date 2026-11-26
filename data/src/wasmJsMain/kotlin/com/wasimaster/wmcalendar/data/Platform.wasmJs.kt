package com.wasimaster.wmcalendar.data

// One thread: a field is every thread's value.
actual class ThreadLocalValue<T : Any> actual constructor() {
    private var value: T? = null

    actual fun get(): T? = value

    actual fun set(value: T?) {
        this.value = value
    }
}
