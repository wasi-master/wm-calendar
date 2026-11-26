package com.wasimaster.wmcalendar.data

/**
 * A value each thread holds its own copy of, as java's ThreadLocal: null on a thread that has
 * set none. ThreadLocal on the JVM, a thread-local table in native code, a plain field in the
 * browser, which has one thread. The store marks the thread making a change with one; the
 * bundled SQLite's [Sql] marks the thread holding its write connection.
 */
expect class ThreadLocalValue<T : Any>() {
    fun get(): T?

    /** Sets this thread's value; null forgets it. */
    fun set(value: T?)
}

/**
 * The most recently used [max] entries, the least recently used dropped first: java's
 * LinkedHashMap in access order with removeEldestEntry, which common Kotlin lacks. Not
 * thread-safe; the store guards it with its lock.
 */
internal class LruCache<K : Any, V : Any>(private val max: Int) {
    // Insertion order; a read moves its entry to the end, so the first is the eldest.
    private val map = LinkedHashMap<K, V>()

    val size: Int get() = map.size

    operator fun get(key: K): V? {
        val v = map.remove(key) ?: return null
        map[key] = v
        return v
    }

    operator fun set(key: K, value: V) {
        map.remove(key)
        map[key] = value
        if (map.size > max) map.remove(map.keys.first())
    }

    fun remove(key: K): V? = map.remove(key)

    fun clear() = map.clear()
}
