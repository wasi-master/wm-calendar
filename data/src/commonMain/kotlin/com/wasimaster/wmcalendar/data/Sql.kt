package com.wasimaster.wmcalendar.data

/** One result row, read by column position. */
interface Row {
    fun long(i: Int): Long
    fun int(i: Int): Int = long(i).toInt()
    fun string(i: Int): String?
    fun isNull(i: Int): Boolean
    fun longOrNull(i: Int): Long? = if (isNull(i)) null else long(i)
    fun intOrNull(i: Int): Int? = if (isNull(i)) null else int(i)
    fun bool(i: Int): Boolean = long(i) != 0L
}

/**
 * The little of SQL the store needs, so it runs over Android's SQLite on the phone, the bundled
 * SQLite on the desktop and in the terminal, sql.js in a browser, and JDBC in a JVM test.
 * Arguments are bound, never spliced: Long, Int, Boolean, String, Double, ByteArray or null.
 */
interface Sql {
    fun exec(sql: String, vararg args: Any?)

    /** Runs an INSERT and returns the new row's id. */
    fun insert(sql: String, vararg args: Any?): Long

    fun <T> query(sql: String, vararg args: Any?, map: (Row) -> T): List<T>

    /** Runs [block] in one transaction; nested calls join the outer one. */
    fun <T> transaction(block: () -> T): T

    fun <T> one(sql: String, vararg args: Any?, map: (Row) -> T): T? = query(sql, *args, map = map).firstOrNull()

    fun long(sql: String, vararg args: Any?): Long? = one(sql, *args) { it.longOrNull(0) }

    /**
     * SQLite's `PRAGMA data_version` as this connection sees it: it changes when another
     * connection or process commits to the same file, so an app sharing the file with another
     * (the desktop app and the terminal app) knows to reload. 0 where no one else can write.
     */
    fun dataVersion(): Long = 0
}
