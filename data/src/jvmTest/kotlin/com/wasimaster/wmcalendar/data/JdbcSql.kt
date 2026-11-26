package com.wasimaster.wmcalendar.data

import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Statement

/** [Sql] over SQLite through JDBC, for tests: the same engine the phone runs, in memory. */
class JdbcSql(url: String = "jdbc:sqlite::memory:") : Sql {
    private val conn: Connection = DriverManager.getConnection(url)
    private var depth = 0

    private fun prepare(sql: String, args: Array<out Any?>, keys: Boolean = false): PreparedStatement {
        val st = if (keys) conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS) else conn.prepareStatement(sql)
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

    override fun exec(sql: String, vararg args: Any?) {
        prepare(sql, args).use { it.execute() }
    }

    override fun insert(sql: String, vararg args: Any?): Long = prepare(sql, args).use { st ->
        st.executeUpdate()
        conn.createStatement().use { s -> s.executeQuery("SELECT last_insert_rowid()").use { it.next(); it.getLong(1) } }
    }

    override fun <T> query(sql: String, vararg args: Any?, map: (Row) -> T): List<T> = prepare(sql, args).use { st ->
        st.executeQuery().use { rs ->
            val row = RsRow(rs)
            val out = ArrayList<T>()
            while (rs.next()) out += map(row)
            out
        }
    }

    /** Whether a nested transaction failed: as on the phone, the outer one then rolls back even if it carries on. */
    private var childFailed = false

    override fun <T> transaction(block: () -> T): T {
        if (depth > 0) {
            depth++
            try { return block() } catch (e: Throwable) { childFailed = true; throw e } finally { depth-- }
        }
        conn.autoCommit = false
        depth = 1
        childFailed = false
        try {
            val r = block()
            if (childFailed) conn.rollback() else conn.commit()
            return r
        } catch (e: Throwable) {
            conn.rollback()
            throw e
        } finally {
            depth = 0
            conn.autoCommit = true
        }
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
