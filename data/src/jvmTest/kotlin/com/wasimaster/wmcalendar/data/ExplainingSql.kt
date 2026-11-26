package com.wasimaster.wmcalendar.data

/**
 * [JdbcSql] that asks SQLite how it runs every statement and keeps the plans that read a
 * whole big table, for tests that a hot path never does on a big calendar.
 */
class ExplainingSql(private val inner: JdbcSql = JdbcSql()) : Sql by inner {
    @Volatile var watching = false
    val scans = ArrayList<Pair<String, String>>()

    /** Tables a full read of is a bug at scale. */
    private val big = Regex("""\bSCAN (item|instance|journal)\b(?! VIRTUAL)""")

    private fun explain(sql: String, args: Array<out Any?>) {
        if (!watching) return
        val s = sql.trimStart()
        if (!(s.startsWith("SELECT", true) || s.startsWith("DELETE", true) || s.startsWith("UPDATE", true))) return
        val plan = inner.query("EXPLAIN QUERY PLAN $sql", *args) { it.string(3) ?: "" }
        plan.filter { big.containsMatchIn(it) }.forEach { scans += sql to it }
    }

    override fun exec(sql: String, vararg args: Any?) { explain(sql, args); inner.exec(sql, *args) }

    override fun <T> query(sql: String, vararg args: Any?, map: (Row) -> T): List<T> { explain(sql, args); return inner.query(sql, *args, map = map) }

    override fun <T> one(sql: String, vararg args: Any?, map: (Row) -> T): T? = query(sql, *args, map = map).firstOrNull()

    override fun long(sql: String, vararg args: Any?): Long? = one(sql, *args) { it.longOrNull(0) }
}
