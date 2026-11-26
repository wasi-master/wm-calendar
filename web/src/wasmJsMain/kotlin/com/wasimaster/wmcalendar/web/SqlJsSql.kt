package com.wasimaster.wmcalendar.web

import com.wasimaster.wmcalendar.data.Row
import com.wasimaster.wmcalendar.data.Sql
import kotlin.js.JsAny

/**
 * [Sql] over sql.js, SQLite compiled to WebAssembly, running in this tab's memory. The database
 * object itself lives in wmcal.js, which also loads it from the browser's storage and saves it;
 * this class binds arguments, reads rows and keeps transactions, and tells wmcal.js after each
 * committed write ([bridgeDbChanged]) so it saves soon after.
 *
 * sql.js is synchronous and the page has one thread, so every call here runs to its end before
 * anything else can touch the database, a save included.
 *
 * Arguments: Long goes as a JS number when it fits in 32 bits and otherwise as a BigInt, which
 * sql.js binds as SQLite's 64-bit integer (a JS number past 2^31 would be bound as a REAL);
 * Int and Boolean as numbers, Double as a number, String as text. Integers come back as BigInt
 * and reach [Row] as numbers when a JS number holds them exactly, as their digits otherwise, so a
 * Long such as the store's "forever" survives the round trip.
 */
internal class SqlJsSql : Sql {
    private var depth = 0

    /** Whether a nested transaction failed: as on the phone, the outer one then rolls back even if it carries on. */
    private var childFailed = false

    /** Whether the open transaction wrote anything, so its commit is worth saving. */
    private var wrote = false

    private var version = 0L

    /** The database was replaced by another tab's save. */
    fun reloaded() {
        version++
    }

    /** Bumps each time another tab's save replaced the database here. */
    override fun dataVersion(): Long = version

    override fun exec(sql: String, vararg args: Any?) {
        bridgeSqlExec(sql, bind(args))?.let { throw SqlJsException(it, sql) }
        changed()
    }

    override fun insert(sql: String, vararg args: Any?): Long {
        val result = bridgeSqlInsert(sql, bind(args))
        jsTextOrNull(result, "err")?.let { throw SqlJsException(it, sql) }
        changed()
        return jsText(result, "id").toLongOrNull() ?: throw SqlJsException("no row id", sql)
    }

    override fun <T> query(sql: String, vararg args: Any?, map: (Row) -> T): List<T> {
        val result = bridgeSqlQuery(sql, bind(args))
        jsTextOrNull(result, "err")?.let { throw SqlJsException(it, sql) }
        val rows = jsProp(result, "rows") ?: return emptyList()
        val n = jsLength(rows)
        // One Row per query: [map] may run a query of its own.
        val row = CellRow()
        val out = ArrayList<T>(n)
        for (i in 0 until n) {
            row.cells = jsAt(rows, i) ?: continue
            out += map(row)
        }
        return out
    }

    override fun <T> transaction(block: () -> T): T {
        if (depth > 0) {
            depth++
            try {
                return block()
            } catch (e: Throwable) {
                childFailed = true
                throw e
            } finally {
                depth--
            }
        }
        control("BEGIN")
        depth = 1
        childFailed = false
        wrote = false
        try {
            val r = block()
            if (childFailed) {
                control("ROLLBACK")
            } else {
                control("COMMIT")
                if (wrote) bridgeDbChanged()
            }
            return r
        } catch (e: Throwable) {
            runCatching { control("ROLLBACK") }
            throw e
        } finally {
            depth = 0
            wrote = false
        }
    }

    private fun control(sql: String) {
        bridgeSqlExec(sql, jsNewArray())?.let { throw SqlJsException(it, sql) }
    }

    private fun changed() {
        if (depth > 0) wrote = true else bridgeDbChanged()
    }

    private fun bind(args: Array<out Any?>): JsAny {
        val a = jsNewArray()
        for (v in args) {
            when (v) {
                null -> jsPushNull(a)
                is Boolean -> jsPushInt(a, if (v) 1 else 0)
                is Int -> jsPushInt(a, v)
                is Long -> if (v >= Int.MIN_VALUE && v <= Int.MAX_VALUE) jsPushInt(a, v.toInt()) else jsPushBigInt(a, v.toString())
                is Short -> jsPushInt(a, v.toInt())
                is Byte -> jsPushInt(a, v.toInt())
                is Double -> jsPushDouble(a, v)
                is Float -> jsPushDouble(a, v.toDouble())
                is String -> jsPushString(a, v)
                else -> jsPushString(a, v.toString())
            }
        }
        return a
    }

    /** A row as wmcal.js hands it over: an array of null, number or text. */
    private class CellRow : Row {
        var cells: JsAny? = null

        private fun at(): JsAny = cells ?: error("No row")

        override fun isNull(i: Int): Boolean = jsCellKind(at(), i) == 0

        override fun long(i: Int): Long {
            val r = at()
            return when (jsCellKind(r, i)) {
                0 -> 0L
                1 -> jsCellNumber(r, i).toLong()
                // Digits of a large integer, or text read as a number the way SQLite would.
                else -> jsCellText(r, i).trim().let { it.toLongOrNull() ?: it.toDoubleOrNull()?.toLong() ?: 0L }
            }
        }

        override fun string(i: Int): String? {
            val r = at()
            return if (jsCellKind(r, i) == 0) null else jsCellText(r, i)
        }
    }
}

/** An error from SQLite, with the statement that raised it. */
class SqlJsException(message: String, sql: String) : RuntimeException("$message (in: ${sql.take(200)})")
