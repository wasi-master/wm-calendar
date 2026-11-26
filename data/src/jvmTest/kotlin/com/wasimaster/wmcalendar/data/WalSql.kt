package com.wasimaster.wmcalendar.data

import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/**
 * [Sql] over a SQLite file in WAL mode, used the way the phone uses its database from many
 * threads: one writer at a time, holding the one write connection for a whole transaction
 * (others wait for it), and readers outside a transaction each on a connection of their own,
 * seeing what was last committed, not what a transaction under way has written.
 * [JdbcSql] is one connection for one thread; this is for tests that run the store from several.
 */
class WalSql(file: File, private val beforeWrite: (String) -> Unit = {}) : Sql, AutoCloseable {
    private val url = "jdbc:sqlite:${file.path}"
    private val opened = ConcurrentLinkedQueue<Connection>()
    private val writer: Connection = open().also { c -> c.createStatement().use { it.execute("PRAGMA journal_mode = WAL") } }
    private val lock = ReentrantLock()
    private val readers = ThreadLocal<Connection>()
    private var depth = 0
    private var childFailed = false

    private fun open(): Connection = DriverManager.getConnection(url).also { c ->
        c.createStatement().use { it.execute("PRAGMA busy_timeout = 30000") }
        opened += c
    }

    private fun reader(): Connection = readers.get() ?: open().also { readers.set(it) }

    /** Waits for the writer as the phone does, but not for ever: a test that deadlocks fails instead. */
    private fun lock() {
        check(lock.tryLock(60, TimeUnit.SECONDS)) { "Waited a minute for the database: a deadlock" }
    }

    /** Runs [block] on the write connection: in the transaction this thread holds, or alone in one of its own. */
    private fun <T> write(sql: String, block: (Connection) -> T): T {
        if (lock.isHeldByCurrentThread) {
            beforeWrite(sql)
            return block(writer)
        }
        lock()
        try {
            beforeWrite(sql)
            return block(writer)
        } finally {
            lock.unlock()
        }
    }

    private fun prepare(conn: Connection, sql: String, args: Array<out Any?>): PreparedStatement {
        val st = conn.prepareStatement(sql)
        args.forEachIndexed { i, a ->
            when (a) {
                null -> st.setObject(i + 1, null)
                is Boolean -> st.setLong(i + 1, if (a) 1 else 0)
                is Int -> st.setLong(i + 1, a.toLong())
                is Long -> st.setLong(i + 1, a)
                is Double -> st.setDouble(i + 1, a)
                is String -> st.setString(i + 1, a)
                is ByteArray -> st.setBytes(i + 1, a)
                else -> st.setString(i + 1, a.toString())
            }
        }
        return st
    }

    override fun exec(sql: String, vararg args: Any?) = write(sql) { c -> prepare(c, sql, args).use { it.execute() }; Unit }

    override fun insert(sql: String, vararg args: Any?): Long = write(sql) { c ->
        prepare(c, sql, args).use { it.executeUpdate() }
        c.createStatement().use { s -> s.executeQuery("SELECT last_insert_rowid()").use { it.next(); it.getLong(1) } }
    }

    override fun <T> query(sql: String, vararg args: Any?, map: (Row) -> T): List<T> {
        val conn = if (lock.isHeldByCurrentThread) writer else reader()
        return prepare(conn, sql, args).use { st ->
            st.executeQuery().use { rs ->
                val row = RsRow(rs)
                val out = ArrayList<T>()
                while (rs.next()) out += map(row)
                out
            }
        }
    }

    override fun <T> transaction(block: () -> T): T {
        lock()
        try {
            if (depth > 0) {
                depth++
                try { return block() } catch (e: Throwable) { childFailed = true; throw e } finally { depth-- }
            }
            writer.autoCommit = false
            depth = 1
            childFailed = false
            try {
                val r = block()
                if (childFailed) writer.rollback() else writer.commit()
                return r
            } catch (e: Throwable) {
                writer.rollback()
                throw e
            } finally {
                depth = 0
                writer.autoCommit = true
            }
        } finally {
            lock.unlock()
        }
    }

    override fun close() {
        opened.forEach { runCatching { it.close() } }
    }

    private class RsRow(val rs: ResultSet) : Row {
        override fun long(i: Int): Long = rs.getLong(i + 1)
        override fun string(i: Int): String? = rs.getString(i + 1)
        override fun isNull(i: Int): Boolean {
            rs.getObject(i + 1)
            return rs.wasNull()
        }
    }
}
