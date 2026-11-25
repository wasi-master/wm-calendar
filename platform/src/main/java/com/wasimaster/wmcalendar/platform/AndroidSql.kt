package com.wasimaster.wmcalendar.platform

import android.content.Context
import android.database.Cursor
import android.database.CursorWindow
import android.database.sqlite.SQLiteException
import android.os.Build
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteStatement
import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.data.Row
import com.wasimaster.wmcalendar.data.Sql

/** [Sql] over the phone's SQLite. The schema itself is [com.wasimaster.wmcalendar.data.Schema]'s job. */
class AndroidSql(private val db: SQLiteDatabase) : Sql {

    private fun bind(st: SQLiteStatement, args: Array<out Any?>) {
        args.forEachIndexed { i, a ->
            val at = i + 1
            when (a) {
                null -> st.bindNull(at)
                is Boolean -> st.bindLong(at, if (a) 1 else 0)
                is Int -> st.bindLong(at, a.toLong())
                is Long -> st.bindLong(at, a)
                is Double -> st.bindDouble(at, a)
                is Float -> st.bindDouble(at, a.toDouble())
                else -> st.bindString(at, a.toString())
            }
        }
    }

    override fun exec(sql: String, vararg args: Any?) {
        if (args.isEmpty()) {
            db.execSQL(sql)
            return
        }
        db.compileStatement(sql).use { st ->
            bind(st, args)
            st.execute()
        }
    }

    override fun insert(sql: String, vararg args: Any?): Long = db.compileStatement(sql).use { st ->
        bind(st, args)
        st.executeInsert()
    }

    override fun <T> query(sql: String, vararg args: Any?, map: (Row) -> T): List<T> = try {
        query(sql, args, big = false, map)
    } catch (e: SQLiteException) {
        // A row past the 2 MB cursor window (an event file's inline attachment, kept as it came)
        // cannot be read at all, and would fail every view that touches it. A wider window reads it.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) throw e
        query(sql, args, big = true, map)
    }

    private fun <T> query(sql: String, args: Array<out Any?>, big: Boolean, map: (Row) -> T): List<T> {
        // rawQuery binds strings only, which breaks LIMIT ? and nulls; a factory binds each
        // argument with its own type before the cursor runs.
        val factory = SQLiteDatabase.CursorFactory { _, driver, editTable, query ->
            args.forEachIndexed { i, a ->
                val at = i + 1
                when (a) {
                    null -> query.bindNull(at)
                    is Boolean -> query.bindLong(at, if (a) 1 else 0)
                    is Int -> query.bindLong(at, a.toLong())
                    is Long -> query.bindLong(at, a)
                    is Double -> query.bindDouble(at, a)
                    is Float -> query.bindDouble(at, a.toDouble())
                    else -> query.bindString(at, a.toString())
                }
            }
            android.database.sqlite.SQLiteCursor(driver, editTable, query).also {
                if (big && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) it.window = CursorWindow(null, BIG_WINDOW)
            }
        }
        return db.rawQueryWithFactory(factory, sql, null, "").use { c ->
            val row = CursorRow(c)
            val out = ArrayList<T>(c.count)
            while (c.moveToNext()) out += map(row)
            out
        }
    }

    override fun <T> transaction(block: () -> T): T {
        db.beginTransaction()
        try {
            val r = block()
            db.setTransactionSuccessful()
            return r
        } finally {
            db.endTransaction()
        }
    }

    private companion object {
        /** Wide enough for any row the store writes; used only for the query that needed it. */
        const val BIG_WINDOW = 64L * 1024 * 1024
    }

    private class CursorRow(val c: Cursor) : Row {
        override fun long(i: Int): Long = c.getLong(i)
        override fun string(i: Int): String? = c.getString(i)
        override fun isNull(i: Int): Boolean = c.isNull(i)
    }
}

/** The app's one database, opened in WAL mode. */
class CalendarDb private constructor(context: Context) : SQLiteOpenHelper(context, "calendar.db", null, 1) {
    override fun onConfigure(db: SQLiteDatabase) {
        db.enableWriteAheadLogging()
        db.setForeignKeyConstraintsEnabled(false)
    }

    // The store migrates itself (Schema.migrate), so both callbacks are empty on purpose.
    override fun onCreate(db: SQLiteDatabase) = Unit
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    companion object {
        @Volatile private var store: CalendarStore? = null

        /** The process-wide store, opened on first use. */
        fun store(context: Context): CalendarStore = store ?: synchronized(this) {
            store ?: CalendarStore(AndroidSql(CalendarDb(context.applicationContext).writableDatabase)).also { store = it }
        }
    }
}
