package com.wasimaster.wmcalendar.data

/** The store's tables. Every version's steps are kept, so any old database climbs to the newest. */
object Schema {
    const val VERSION = 6

    /**
     * Index rows longer than this (a series held as one row, a trip of weeks) are kept apart, so a
     * window reads the rest from a slice of the index bounded on both sides, not from the year dot.
     */
    const val SHORT_SPAN = 10L * 86_400_000

    private val V1 = listOf(
        """CREATE TABLE IF NOT EXISTS meta(key TEXT PRIMARY KEY, value TEXT)""",
        """CREATE TABLE IF NOT EXISTS account(
            id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT NOT NULL, label TEXT NOT NULL, user TEXT NOT NULL DEFAULT '',
            base_url TEXT NOT NULL DEFAULT '', state TEXT NOT NULL DEFAULT 'OK', last_success INTEGER, last_error TEXT,
            extra TEXT NOT NULL DEFAULT '{}')""",
        """CREATE TABLE IF NOT EXISTS collection(
            id INTEGER PRIMARY KEY AUTOINCREMENT, account_id INTEGER NOT NULL, source TEXT NOT NULL, name TEXT NOT NULL,
            name_override TEXT, color INTEGER NOT NULL, color_override INTEGER, type TEXT NOT NULL DEFAULT 'EVENTS',
            read_only INTEGER NOT NULL DEFAULT 0, visible INTEGER NOT NULL DEFAULT 1, sync_enabled INTEGER NOT NULL DEFAULT 1,
            route TEXT NOT NULL DEFAULT 'ACTIVE', ckey TEXT, remote_id TEXT, alert_owner TEXT NOT NULL DEFAULT 'WM',
            default_alarms TEXT NOT NULL DEFAULT '10', default_allday_alarms TEXT NOT NULL DEFAULT '-540',
            ord INTEGER NOT NULL DEFAULT 0, is_holidays INTEGER NOT NULL DEFAULT 0, zone TEXT,
            ctag TEXT, sync_token TEXT, last_success INTEGER, last_error TEXT, extra TEXT NOT NULL DEFAULT '{}')""",
        """CREATE UNIQUE INDEX IF NOT EXISTS collection_one_route ON collection(ckey) WHERE route = 'ACTIVE' AND ckey IS NOT NULL""",
        """CREATE TABLE IF NOT EXISTS item(
            id INTEGER PRIMARY KEY AUTOINCREMENT, collection_id INTEGER NOT NULL, uid TEXT NOT NULL, type TEXT NOT NULL,
            master_id INTEGER, recurrence_id TEXT, json TEXT NOT NULL, summary TEXT NOT NULL DEFAULT '',
            start_local TEXT NOT NULL, recurring INTEGER NOT NULL DEFAULT 0, remote_id TEXT, etag TEXT,
            dirty INTEGER NOT NULL DEFAULT 0, deleted INTEGER NOT NULL DEFAULT 0, modified INTEGER NOT NULL DEFAULT 0)""",
        """CREATE INDEX IF NOT EXISTS item_coll_uid ON item(collection_id, uid, recurrence_id)""",
        """CREATE INDEX IF NOT EXISTS item_master ON item(master_id)""",
        """CREATE INDEX IF NOT EXISTS item_recurring ON item(recurring) WHERE recurring = 1""",
        // Which items touch which span of time: a timed row holds instants, a floating or
        // whole-day row holds wall times read as UTC, so a change of zone rewrites nothing.
        """CREATE TABLE IF NOT EXISTS instance(
            item_id INTEGER NOT NULL, master_id INTEGER NOT NULL, collection_id INTEGER NOT NULL,
            timed INTEGER NOT NULL, t0 INTEGER NOT NULL, t1 INTEGER NOT NULL)""",
        """CREATE INDEX IF NOT EXISTS instance_t0 ON instance(timed, t0)""",
        """CREATE INDEX IF NOT EXISTS instance_master ON instance(master_id)""",
        """CREATE TABLE IF NOT EXISTS journal(
            id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, actor TEXT NOT NULL, grp INTEGER NOT NULL,
            label TEXT NOT NULL DEFAULT '', entity TEXT NOT NULL, entity_id INTEGER NOT NULL, uid TEXT, op TEXT NOT NULL,
            before TEXT, after TEXT, undone_by INTEGER)""",
        """CREATE INDEX IF NOT EXISTS journal_uid ON journal(uid, ts)""",
        """CREATE INDEX IF NOT EXISTS journal_grp ON journal(grp)""",
        """CREATE VIRTUAL TABLE IF NOT EXISTS item_fts USING fts4(summary, location, description, people, tags, tokenize=unicode61)""",
    )

    // Reminders: one row per occurrence and alarm, so a reminder is raised once, whatever re-arms it.
    private val V2 = listOf(
        """CREATE TABLE IF NOT EXISTS reminder(
            rkey TEXT PRIMARY KEY, item_id INTEGER NOT NULL, fire_at INTEGER NOT NULL, state TEXT NOT NULL DEFAULT 'PENDING',
            armed_at INTEGER, fired_at INTEGER, snooze_until INTEGER, latency_ms INTEGER, title TEXT NOT NULL DEFAULT '')""",
        """CREATE INDEX IF NOT EXISTS reminder_fire ON reminder(fire_at)""",
    )

    // Sync: one row per run of one account, for Sync Health.
    private val V3 = listOf(
        """CREATE TABLE IF NOT EXISTS sync_log(
            id INTEGER PRIMARY KEY AUTOINCREMENT, account_id INTEGER NOT NULL, ts INTEGER NOT NULL, ok INTEGER NOT NULL,
            message TEXT, added INTEGER NOT NULL DEFAULT 0, updated INTEGER NOT NULL DEFAULT 0, removed INTEGER NOT NULL DEFAULT 0,
            duration_ms INTEGER NOT NULL DEFAULT 0)""",
        """CREATE INDEX IF NOT EXISTS sync_log_account ON sync_log(account_id, ts)""",
    )

    // Habits and their check-ins; countdowns.
    private val V4 = listOf(
        """CREATE TABLE IF NOT EXISTS habit(
            id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, icon TEXT, color INTEGER NOT NULL, schedule TEXT NOT NULL DEFAULT 'daily',
            target INTEGER NOT NULL DEFAULT 1, remind_at TEXT, archived INTEGER NOT NULL DEFAULT 0, ord INTEGER NOT NULL DEFAULT 0, created TEXT NOT NULL)""",
        """CREATE TABLE IF NOT EXISTS habit_log(habit_id INTEGER NOT NULL, day TEXT NOT NULL, count INTEGER NOT NULL, PRIMARY KEY(habit_id, day))""",
        """CREATE TABLE IF NOT EXISTS countdown(
            id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, target TEXT NOT NULL, all_day INTEGER NOT NULL DEFAULT 1, color INTEGER NOT NULL,
            icon TEXT, yearly INTEGER NOT NULL DEFAULT 0, item_uid TEXT, ord INTEGER NOT NULL DEFAULT 0, on_widget INTEGER NOT NULL DEFAULT 1)""",
    )

    // Scale: a UID looked up alone (every imported or synced series) was a full scan, so a big
    // import was quadratic; a window read the index from its first row; a task list read every
    // item; "while you were away" read the whole journal.
    private val V5 = listOf(
        """CREATE INDEX IF NOT EXISTS item_uid ON item(uid)""",
        """CREATE INDEX IF NOT EXISTS item_task ON item(master_id) WHERE type = 'TASK'""",
        """DROP INDEX IF EXISTS instance_t0""",
        """CREATE INDEX IF NOT EXISTS instance_span ON instance(timed, t0, t1, master_id)""",
        """CREATE INDEX IF NOT EXISTS instance_long ON instance(timed, t0, t1, master_id) WHERE t1 - t0 > $SHORT_SPAN""",
        """CREATE INDEX IF NOT EXISTS journal_ts ON journal(ts)""",
    )

    // Each reminder's level (NOTIFY, ALARM, FULLSCREEN), kept beside the ledger: a snoozed alarm
    // whose first time had passed out of the plan was re-armed, and mirrored for a reboot, at the
    // default level, with no alarm clock.
    private val V6 = listOf(
        """CREATE TABLE IF NOT EXISTS reminder_level(rkey TEXT PRIMARY KEY, level TEXT NOT NULL)""",
    )

    val steps: List<List<String>> = listOf(V1, V2, V3, V4, V5, V6)

    /** Brings [sql] up to [VERSION], one version at a time. Returns the version it found: 0 for a new database. */
    fun migrate(sql: Sql): Int {
        sql.exec("CREATE TABLE IF NOT EXISTS meta(key TEXT PRIMARY KEY, value TEXT)")
        val current = sql.one("SELECT value FROM meta WHERE key = 'schema'") { it.string(0) }?.toIntOrNull() ?: 0
        if (current >= VERSION) return current
        sql.transaction {
            for (v in current until VERSION) steps[v].forEach { sql.exec(it) }
            sql.exec("INSERT OR REPLACE INTO meta(key, value) VALUES('schema', ?)", VERSION.toString())
        }
        return current
    }
}
