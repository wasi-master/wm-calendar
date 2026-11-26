package com.wasimaster.wmcalendar.sqlite

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.wasimaster.wmcalendar.data.Row
import com.wasimaster.wmcalendar.data.Sql
import com.wasimaster.wmcalendar.data.ThreadLocalValue
import com.wasimaster.wmcalendar.engine.platform.ReentrantLock
import com.wasimaster.wmcalendar.engine.platform.withLock

/**
 * [Sql] over the SQLite file at [path], with the SQLite androidx.sqlite bundles, for the desktop
 * app and the terminal app's core. It is used the way the phone uses its database:
 *
 * - WAL mode with a busy timeout, so the desktop app and the terminal app can both have the
 *   file open; a write waits up to five seconds for the other's to finish.
 * - One write connection, held by one thread at a time for a whole transaction (androidx's
 *   connections are not thread-safe). Every statement on the thread that holds it goes to it,
 *   so a transaction reads what it has written.
 * - Reads outside a transaction run on reader connections of their own and see what was last
 *   committed, never what a transaction under way has written. They do not wait for a
 *   transaction on another thread: the store reads under its own lock while a change on
 *   another thread, holding the write connection, waits for that lock, and one connection
 *   for both would never let either go on.
 * - Nested transactions join the outer one. One that fails rolls back the whole of the outer
 *   one when it ends, even if the outer one caught the failure, as Android's SQLite does.
 * - Foreign keys are off, as on the phone. The store brings the schema up to date itself
 *   ([com.wasimaster.wmcalendar.data.Schema.migrate] in CalendarStore's constructor).
 *
 * Rows are read out whole before [query] maps them, so nothing a mapping calls can wait on
 * the connection while it is held.
 */
class SqliteSql(private val path: String) : Sql {
    private val driver = BundledSQLiteDriver()

    /** Guards [writer], [depth] and [childFailed]; held for a whole transaction. */
    private val writeLock = ReentrantLock()

    /** How many times this thread holds [writeLock]: more than none means its statements go to [writer]. */
    private val held = ThreadLocalValue<Int>()

    private val writer: SQLiteConnection = driver.open(path).also { c ->
        try {
            // Before anything else: a new file is made in WAL mode, and the mode stays with the file.
            runSql(c, "PRAGMA journal_mode = WAL")
            runSql(c, "PRAGMA busy_timeout = $BUSY_TIMEOUT_MS")
            runSql(c, "PRAGMA foreign_keys = OFF")
        } catch (t: Throwable) {
            c.close()
            throw t
        }
    }

    private var depth = 0
    private var childFailed = false

    /** Reader connections not in use, guarded by [poolLock]. */
    private val idle = ArrayList<SQLiteConnection>()
    private val poolLock = ReentrantLock()
    private var closed = false

    // ---- connections ----

    private fun openReader(): SQLiteConnection = driver.open(path).also { c ->
        try {
            runSql(c, "PRAGMA busy_timeout = $BUSY_TIMEOUT_MS")
            runSql(c, "PRAGMA foreign_keys = OFF")
        } catch (t: Throwable) {
            c.close()
            throw t
        }
    }

    /** Runs [block] holding the write connection: within this thread's transaction, or alone. */
    private inline fun <T> onWriter(block: (SQLiteConnection) -> T): T {
        writeLock.lock()
        held.set((held.get() ?: 0) + 1)
        try {
            return block(writer)
        } finally {
            val n = (held.get() ?: 1) - 1
            held.set(if (n > 0) n else null)
            writeLock.unlock()
        }
    }

    private fun holdsWriter(): Boolean = (held.get() ?: 0) > 0

    /** Runs [block] on a reader connection of its own, made when none is free. */
    private inline fun <T> onReader(block: (SQLiteConnection) -> T): T {
        val c = poolLock.withLock { check(!closed) { "The database is closed" }; idle.removeLastOrNull() } ?: openReader()
        try {
            return block(c)
        } finally {
            val keep = poolLock.withLock { (!closed && idle.size < MAX_IDLE_READERS).also { if (it) idle += c } }
            if (!keep) c.close()
        }
    }

    // ---- statements ----

    private fun bind(st: SQLiteStatement, args: Array<out Any?>) {
        args.forEachIndexed { i, a ->
            val at = i + 1
            when (a) {
                null -> st.bindNull(at)
                is Boolean -> st.bindLong(at, if (a) 1L else 0L)
                is Int -> st.bindLong(at, a.toLong())
                is Long -> st.bindLong(at, a)
                is Double -> st.bindDouble(at, a)
                is Float -> st.bindDouble(at, a.toDouble())
                is ByteArray -> st.bindBlob(at, a)
                is String -> st.bindText(at, a)
                else -> st.bindText(at, a.toString())
            }
        }
    }

    /** Prepares [sql] with [args] bound, runs [block] on it, and closes it whatever happens. */
    private inline fun <T> statement(c: SQLiteConnection, sql: String, args: Array<out Any?>, block: (SQLiteStatement) -> T): T {
        val st = c.prepare(sql)
        try {
            bind(st, args)
            return block(st)
        } finally {
            st.close()
        }
    }

    /** Runs [sql] to its end, stepping past any rows it returns (a PRAGMA answers with one). */
    private fun runSql(c: SQLiteConnection, sql: String, args: Array<out Any?> = NO_ARGS) {
        statement(c, sql, args) { st -> while (st.step()) { } }
    }

    /** Every row [sql] returns, read out whole. */
    private fun read(c: SQLiteConnection, sql: String, args: Array<out Any?>): List<Row> = statement(c, sql, args) { st ->
        val out = ArrayList<Row>()
        while (st.step()) {
            val n = st.getColumnCount()
            val values = arrayOfNulls<Any>(n)
            for (i in 0 until n) {
                values[i] = when (st.getColumnType(i)) {
                    TYPE_INTEGER -> st.getLong(i)
                    TYPE_FLOAT -> st.getDouble(i)
                    TYPE_BLOB -> st.getBlob(i)
                    TYPE_NULL -> null
                    else -> st.getText(i)
                }
            }
            out += ValuesRow(values)
        }
        out
    }

    override fun exec(sql: String, vararg args: Any?) {
        onWriter { runSql(it, sql, args) }
    }

    override fun insert(sql: String, vararg args: Any?): Long = onWriter { c ->
        runSql(c, sql, args)
        // Under the same hold, so no other insert comes between.
        statement(c, "SELECT last_insert_rowid()", NO_ARGS) { st -> if (st.step()) st.getLong(0) else -1L }
    }

    override fun <T> query(sql: String, vararg args: Any?, map: (Row) -> T): List<T> {
        val rows = if (holdsWriter()) onWriter { read(it, sql, args) } else onReader { read(it, sql, args) }
        val out = ArrayList<T>(rows.size)
        for (r in rows) out += map(r)
        return out
    }

    override fun <T> transaction(block: () -> T): T = onWriter { c ->
        if (depth > 0) {
            depth++
            try {
                block()
            } catch (e: Throwable) {
                childFailed = true
                throw e
            } finally {
                depth--
            }
        } else {
            // IMMEDIATE takes the file's write lock at the start, waiting out the other app's
            // transaction (busy_timeout); a deferred one that wrote after reading could fail at
            // once instead, its snapshot stale. Android begins its transactions EXCLUSIVE, which
            // in WAL mode is the same.
            runSql(c, "BEGIN IMMEDIATE")
            depth = 1
            childFailed = false
            try {
                val r = block()
                if (childFailed) runSql(c, "ROLLBACK") else runSql(c, "COMMIT")
                r
            } catch (e: Throwable) {
                // A failed COMMIT has already ended the transaction in some cases; a second ending is harmless.
                runCatching { runSql(c, "ROLLBACK") }
                throw e
            } finally {
                depth = 0
                childFailed = false
            }
        }
    }

    /**
     * PRAGMA data_version on the write connection: it changes only when another connection
     * commits, and the readers here never write, so a change means another process wrote.
     */
    override fun dataVersion(): Long = onWriter { c ->
        statement(c, "PRAGMA data_version", NO_ARGS) { st -> if (st.step()) st.getLong(0) else 0L }
    }

    /** Closes every connection. A reader in use when this is called is closed when it is given back. */
    fun close() {
        val readers = poolLock.withLock {
            closed = true
            idle.toList().also { idle.clear() }
        }
        readers.forEach { runCatching { it.close() } }
        onWriter { it.close() }
    }

    /** One row, its values copied out of the statement: INTEGER as Long, REAL as Double, TEXT as String, BLOB as ByteArray. */
    private class ValuesRow(private val values: Array<Any?>) : Row {
        override fun long(i: Int): Long = when (val v = values[i]) {
            null -> 0L
            is Long -> v
            is Double -> v.toLong()
            is String -> v.trim().let { t -> t.toLongOrNull() ?: t.toDoubleOrNull()?.toLong() ?: 0L }
            is ByteArray -> v.decodeToString().trim().toLongOrNull() ?: 0L
            else -> 0L
        }

        override fun string(i: Int): String? = when (val v = values[i]) {
            null -> null
            is String -> v
            is ByteArray -> v.decodeToString()
            else -> v.toString()
        }

        override fun isNull(i: Int): Boolean = values[i] == null
    }

    private companion object {
        const val BUSY_TIMEOUT_MS = 5000

        /** Readers kept open between reads; more are made while more threads read at once, then closed. */
        const val MAX_IDLE_READERS = 4

        // sqlite3_column_type's answers, as androidx.sqlite's SQLITE_DATA_INTEGER and the rest.
        const val TYPE_INTEGER = 1
        const val TYPE_FLOAT = 2
        const val TYPE_BLOB = 4
        const val TYPE_NULL = 5

        val NO_ARGS = emptyArray<Any?>()
    }
}

/**
 * The calendar's database at [path], opened as the phone opens its own: WAL mode, a busy
 * timeout, foreign keys off. The folder must exist; the file is made if it does not. The schema
 * is brought up to date by the store that opens over it, as on the phone (CalendarStore's
 * constructor runs [com.wasimaster.wmcalendar.data.Schema.migrate]): migrating here would hide
 * from it the version an old file had, and it re-indexes every file older than version 5.
 */
fun openCalendarDatabase(path: String): SqliteSql = SqliteSql(path)
