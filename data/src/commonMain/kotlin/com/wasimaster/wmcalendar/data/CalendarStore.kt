package com.wasimaster.wmcalendar.data

import com.wasimaster.wmcalendar.engine.Account
import com.wasimaster.wmcalendar.engine.CalendarRepository
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.DayDigest
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.EditPlanner
import com.wasimaster.wmcalendar.engine.EditPreview
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Expansion
import com.wasimaster.wmcalendar.engine.HistoryEntry
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.ItemOp
import com.wasimaster.wmcalendar.engine.Partstat
import com.wasimaster.wmcalendar.engine.Route
import com.wasimaster.wmcalendar.engine.SenderPolicy
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.engine.UndoToken
import com.wasimaster.wmcalendar.engine.ics.IcsSeries
import com.wasimaster.wmcalendar.engine.ics.ImportMode
import com.wasimaster.wmcalendar.engine.ics.ImportResult
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.engine.platform.ReentrantLock
import com.wasimaster.wmcalendar.engine.platform.withLock
import com.wasimaster.wmcalendar.engine.wallMillis
import com.wasimaster.wmsuite.time.atStartOfDay
import com.wasimaster.wmsuite.time.minus
import com.wasimaster.wmsuite.time.minusDays
import com.wasimaster.wmsuite.time.minusYears
import com.wasimaster.wmsuite.time.now
import com.wasimaster.wmsuite.time.plus
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.plusYears
import com.wasimaster.wmsuite.time.yearsBetween
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/**
 * The calendar's store. Every change goes through [mutate], which writes the change and its
 * journal entry in one transaction, keeps the time index and the search index in step, and
 * bumps [changes]. That one gate is why every change can be undone and shows in history.
 */
class CalendarStore(
    private val sql: Sql,
    private val clock: () -> Instant = { Clock.System.now() },
    /** Where the store's database work runs; [AccountStore] uses it too. */
    internal val io: CoroutineDispatcher = IoDispatcher,
    private val today: () -> LocalDate = { LocalDate.now() },
) : CalendarRepository {

    private val _accounts = MutableStateFlow<List<Account>>(emptyList())
    private val _collections = MutableStateFlow<List<Collection>>(emptyList())
    private val _changes = MutableStateFlow(0L)
    override val accounts: StateFlow<List<Account>> = _accounts.asStateFlow()
    override val collections: StateFlow<List<Collection>> = _collections.asStateFlow()
    override val changes: StateFlow<Long> = _changes.asStateFlow()

    // A month of a big calendar touches thousands of series; one that does not fit re-reads them all at every change.
    private val cache = LruCache<Long, Item>(10_000)
    private val lock = ReentrantLock()

    /**
     * Changes under way, counted under [lock]. A reader on another thread sees the database as it
     * was before them (the phone reads beside a write in WAL mode): what it reads then must not
     * be cached, or an item a change deletes is read back from before it and kept for good.
     */
    private var writing = 0

    /** Whether this thread is making a change: what it reads is what the change will commit. */
    private val changing = ThreadLocalValue<Boolean>()

    /** The span of days the time index covers for repeating events, as changes write it. */
    @Volatile private var horizon: DayRange

    /**
     * The span readers can trust: [horizon] once its rows are committed. A view read while the
     * index was being widened took the new span as indexed and missed what was not written yet.
     */
    @Volatile private var readable: DayRange

    /** Held while the index is widened, so two views opening at once do not both widen it. */
    private val widening = ReentrantLock()

    /** Held while the lists are read and set, so an older read cannot land after a newer one. */
    private val listsLock = ReentrantLock()

    init {
        val was = Schema.migrate(sql)
        horizon = storedHorizon() ?: DayRange(today().minusYears(2), today().plusYears(3)).also { saveHorizon(it) }
        readable = horizon
        // Index rows written before version 5 cover less than they must (an end in another zone,
        // a long series held over the old span only, a span grown to whatever was once viewed).
        if (was < 5) reindexEverything()
        reloadLists()
    }

    // ---- reading ----

    /** Re-reads the account list after its rows changed outside a mutation. */
    fun reloadAccounts() = reloadLists()

    /**
     * Forgets everything read before and reads it again, for when another process (the
     * terminal app beside the desktop app) wrote to the same database file: the cached items,
     * the time index's span as that process may have widened it, the accounts and calendars,
     * the habits and countdowns once opened. Then every view reads again, as after a change.
     */
    fun reloadFromDisk() {
        widening.withLock {
            // Its rows were committed with it, so the span the file holds is one readers can trust.
            storedHorizon()?.let { horizon = it; readable = it }
        }
        lock.withLock { cache.clear() }
        reloadLists()
        if (habitsLazy.isInitialized()) habits.reload()
        if (countdownsLazy.isInitialized()) countdowns.reload()
        bump()
    }

    /** Sources' settings and sync logs. */
    val accountStore: AccountStore by lazy { AccountStore(sql, this, clock) }

    private fun reloadLists() = listsLock.withLock {
        _accounts.value = sql.query("SELECT ${Rows.ACCOUNT_COLUMNS} FROM account ORDER BY id") { Rows.account(it) }
        _collections.value = sql.query("SELECT ${Rows.COLLECTION_COLUMNS} FROM collection ORDER BY ord, id") { Rows.collection(it) }
    }

    private fun loadItem(id: Long): Item? = lock.withLock {
        cache[id] ?: sql.one("SELECT json FROM item WHERE id = ? AND deleted = 0", id) { it.string(0) }?.let { ItemCodec.decode(it) }
            ?.also { if (writing == 0 || changing.get() == true) cache[id] = it }
    }

    /** Counts one more [change][changes]: atomically, as two changes at once each read the same count and bumped it once. */
    private fun bump() = _changes.update { it + 1 }

    private fun overridesOf(masterId: Long): List<Item> =
        sql.query("SELECT id FROM item WHERE master_id = ? AND deleted = 0", masterId) { it.long(0) }.mapNotNull { loadItem(it) }

    /** The changed occurrences of each of [masterIds], in a few queries rather than one per series. */
    private fun overridesOfAll(masterIds: List<Long>): Map<Long, List<Item>> {
        val out = HashMap<Long, MutableList<Item>>()
        // Under SQLite's old limit of 999 arguments.
        for (chunk in masterIds.chunked(500)) {
            sql.query("SELECT id FROM item WHERE deleted = 0 AND master_id IN (${chunk.joinToString(",") { "?" }})", *chunk.toTypedArray<Any?>()) { it.long(0) }
                .forEach { id -> loadItem(id)?.let { o -> out.getOrPut(o.masterId ?: return@let) { ArrayList() } += o } }
        }
        return out
    }

    override suspend fun item(id: Long): Item? = withContext(io) { loadItem(id) }

    /** An item now, on the calling thread: for receivers and workers that are already off the main thread. */
    fun itemNow(id: Long): Item? = loadItem(id)

    /** Whether one meeting found in two calendars is shown once. */
    @Volatile var foldDuplicates: Boolean = true

    /** The record of every reminder. */
    val ledger: ReminderLedger by lazy { ReminderLedger(sql, this, clock) }

    override suspend fun series(masterId: Long): Pair<Item, List<Item>>? = withContext(io) {
        loadItem(masterId)?.let { it to overridesOf(masterId) }
    }

    override suspend fun collection(id: Long): Collection? = _collections.value.firstOrNull { it.id == id }

    override fun instances(range: DayRange, zone: TimeZone): Flow<List<Instance>> =
        combine(_changes, _collections) { _, colls -> colls }
            .map { colls -> queryInstances(range, zone, colls) }
            .distinctUntilChanged()
            .flowOn(io)

    /** Whether dated tasks are drawn in the calendar, and ticked ones too. Set from settings. */
    var tasksInViews = true
        set(v) { if (field != v) { field = v; bump() } }
    var doneTasksInViews = true
        set(v) { if (field != v) { field = v; bump() } }

    /**
     * The person's addresses and which senders' invitations show. Held-back and blocked
     * invitations are left out of every view; the invitations screen still lists the held ones.
     */
    var senderPolicy = SenderPolicy()
        set(v) { if (field != v) { field = v; bump() } }

    /** The occurrences in [range] from shown calendars, whole days first, then by start. */
    fun queryInstances(range: DayRange, zone: TimeZone, colls: List<Collection> = _collections.value, policy: SenderPolicy? = senderPolicy): List<Instance> {
        val indexed = ensureHorizon(range)
        val shown = colls.filter { it.visible && it.route == Route.ACTIVE }.associateBy { it.id }
        if (shown.isEmpty()) return emptyList()
        val (a, b) = range.instants(zone)
        val wa = range.first.atStartOfDay().wallMillis()
        val wb = range.last.plusDays(1).atStartOfDay().wallMillis()
        // Short rows start at most SHORT_SPAN before the window, so the index is read from there;
        // the few long ones have an index of their own. Read from the year dot, a view of today
        // walked every row before it.
        val span = Schema.SHORT_SPAN
        val ids = LinkedHashSet<Long>()
        sql.query(
            "SELECT master_id FROM instance WHERE timed = 1 AND t0 < ? AND t0 >= ? AND t1 > ? " +
                "UNION SELECT master_id FROM instance WHERE timed = 1 AND t1 - t0 > $span AND t0 < ? AND t1 > ? " +
                "UNION SELECT master_id FROM instance WHERE timed = 0 AND t0 < ? AND t0 >= ? AND t1 > ? " +
                "UNION SELECT master_id FROM instance WHERE timed = 0 AND t1 - t0 > $span AND t0 < ? AND t1 > ?",
            b.toEpochMilliseconds(), a.toEpochMilliseconds() - span, a.toEpochMilliseconds(), b.toEpochMilliseconds(), a.toEpochMilliseconds(), wb, wa - span, wa, wb, wa,
        ) { ids += it.long(0) }
        // Far outside the index (a year long gone, 9999): every series is a candidate, expanded there alone.
        if (!indexed) sql.query("SELECT id FROM item WHERE recurring = 1 AND master_id IS NULL AND deleted = 0") { ids += it.long(0) }
        // Each item read once: sorting by a lookup read them twice, and past the cache's size twice from the database.
        val masters = ids.mapNotNull { loadItem(it) }.sortedBy { m -> shown[m.collectionId]?.let { if (it.readOnly) 1 else 0 } ?: 2 }
        val overrides = overridesOfAll(masters.filter { it.isRecurring && it.collectionId in shown }.map { it.id })
        val out = ArrayList<Instance>()
        // The same meeting in two calendars (an invite in work and personal) is drawn once.
        val seen = if (foldDuplicates) HashSet<Pair<String, LocalDateTime>>() else null
        for (master in masters) {
            if (master.masterId != null) continue
            val coll = shown[master.collectionId] ?: continue
            if (master.isTask && (!tasksInViews || (!doneTasksInViews && master.isDone))) continue
            val list = Expansion.occurrences(master, overrides[master.id].orEmpty(), range, zone, coll, senderPolicy.mine)
                .let { all -> if (policy == null) all else all.filter(policy::shows) }
            if (seen == null || master.uid.startsWith("device:")) out += list
            else for (i in list) if (seen.add(master.uid to i.startLocal)) out += i
        }
        out.sortWith(VIEW_ORDER)
        return out
    }

    override fun digests(range: DayRange, zone: TimeZone): Flow<List<DayDigest>> =
        // Counted off the collector's thread too: after [instances]' flowOn it ran on the main thread.
        instances(range, zone).map { list -> digestsOf(range, list, zone) }.flowOn(io)

    /**
     * Counts, busy minutes and colours per day of [range], for [list] seen from [zone]. Busy time
     * is measured in instants: when clocks go back an hour, wall times would lose it (01:30 to
     * 01:15 is 45 minutes, not none), and when they go forward they would count one that never was.
     */
    fun digestsOf(range: DayRange, list: List<Instance>, zone: TimeZone): List<DayDigest> {
        val byDay = HashMap<LocalDate, MutableList<Instance>>()
        for (i in list) {
            // Only its days in the range: a whole-day event over ten years walked all of them.
            val days = i.days
            if (!days.overlaps(range)) continue
            var d = maxOf(days.first, range.first)
            val last = minOf(days.last, range.last)
            while (d <= last) { byDay.getOrPut(d) { ArrayList() } += i; d = d.plusDays(1) }
        }
        return range.map { d ->
            val day = byDay[d].orEmpty()
            val dayStart = d.atStartOfDay(zone).toInstant()
            val dayEnd = d.plusDays(1).atStartOfDay(zone).toInstant()
            val busy = day.filter { !it.allDay && it.busy }.sumOf { i ->
                val s = maxOf(i.start, dayStart)
                val e = minOf(i.end, dayEnd)
                (e - s).inWholeMinutes.coerceAtLeast(0)
            }.toInt()
            DayDigest(d, day.size, busy, day.map { it.color }.distinct().take(3))
        }
    }

    override fun search(query: String, zone: TimeZone, limit: Int): Flow<List<Instance>> =
        _changes.map { runSearch(query, zone, limit) }.flowOn(io)

    /** Every event whose words start with the words of [query], next occurrence first, then the most recent. */
    fun runSearch(query: String, zone: TimeZone, limit: Int = 200): List<Instance> {
        val words = searchWords(query)
        if (words.isEmpty()) return emptyList()
        val match = words.joinToString(" ") { "\"$it*\"" }
        val ids = sql.query("SELECT rowid FROM item_fts WHERE item_fts MATCH ? LIMIT ?", match, limit * 2) { it.long(0) }
        val colls = _collections.value.filter { it.route == Route.ACTIVE }.associateBy { it.id }
        val now = clock().toLocalDateTime(zone)
        val seen = HashSet<Long>()
        val upcoming = ArrayList<Instance>()
        val past = ArrayList<Instance>()
        for (id in ids) {
            val item = loadItem(id) ?: continue
            val masterId = item.masterId ?: item.id
            if (!seen.add(masterId)) continue
            val master = loadItem(masterId) ?: continue
            val coll = colls[master.collectionId] ?: continue
            val overrides = if (master.isRecurring) overridesOf(masterId) else emptyList()
            val next = if (master.isRecurring) Expansion.recurrenceSet(master).occurrences(now.minusDays(1)).firstOrNull() else null
            // The series repeats in its own clock; the days to look in are the view's.
            val day = (next?.let { master.start.withLocal(it) } ?: master.start).localIn(zone).date
            val hit = Expansion.occurrences(master, overrides, DayRange(day, day.plusDays(1)), zone, coll).firstOrNull()
                ?: Expansion.occurrences(master, overrides, DayRange.of(master.start.localIn(zone).date), zone, coll).firstOrNull()
                ?: continue
            if (hit.end.toLocalDateTime(zone) >= now) upcoming += hit else past += hit
        }
        upcoming.sortBy { it.start }
        past.sortByDescending { it.start }
        return (upcoming + past).take(limit)
    }

    /**
     * The words of [query] to look up. Other characters part words, as they do in the index
     * ("O'Neil" is "O" and "Neil"); vowel signs are part of a word, as in Bengali.
     */
    private fun searchWords(query: String): List<String> =
        // A "word" of only joiners ("Lunch - Bob") is no word to the index; asked for, it would match nothing.
        query.split(Regex("[^\\p{L}\\p{M}\\p{N}@._-]+")).filter { w -> w.any { it.isLetterOrDigit() } }

    /**
     * [query] with the days it names read out ("dentist last year"): every occurrence in those
     * days of an event the other words find, soonest first. With no other words, everything then.
     */
    fun runSearch(read: com.wasimaster.wmcalendar.engine.SearchQuery.Read, zone: TimeZone, limit: Int = 200): List<Instance> {
        val range = read.range ?: return runSearch(read.words, zone, limit)
        val words = searchWords(read.words)
        if (words.isEmpty()) return queryInstances(range, zone, policy = null).filter { !it.isTask }.take(limit)
        val match = words.joinToString(" ") { "\"$it*\"" }
        val masters = sql.query("SELECT rowid FROM item_fts WHERE item_fts MATCH ? LIMIT ?", match, 2000) { it.long(0) }
            .mapNotNull { loadItem(it) }.map { it.masterId ?: it.id }.toSet()
        val colls = _collections.value.filter { it.route == Route.ACTIVE }.associateBy { it.id }
        val out = ArrayList<Instance>()
        for (id in masters) {
            val master = loadItem(id) ?: continue
            val coll = colls[master.collectionId] ?: continue
            out += Expansion.occurrences(master, if (master.isRecurring) overridesOf(id) else emptyList(), range, zone, coll, senderPolicy.mine)
        }
        return out.sortedBy { it.start }.take(limit)
    }

    // ---- looking back ----

    /** One change as the journal holds it, for stepping back through them: its group, when, and what it said. */
    data class Moment(val group: Long, val at: Instant, val label: String, val actor: String)

    /** The latest [limit] changes to events, newest first. Setting up or removing an account is not one. */
    fun moments(limit: Int = 400): List<Moment> = sql.query(
        "SELECT grp, MIN(ts), MAX(label), MAX(actor) FROM journal WHERE entity = 'item' AND actor != '$SETUP' GROUP BY grp ORDER BY grp DESC LIMIT ?", limit,
    ) { Moment(it.long(0), Instant.fromEpochMilliseconds(it.long(1)), it.string(2) ?: "", it.string(3) ?: "") }

    /**
     * The occurrences in [range] as they stood before change [group] and everything after it:
     * the calendar on an earlier day, read back from the journal, which holds each item as it
     * was. Calendars are as they are now; one deleted since is not brought back.
     */
    fun instancesBefore(group: Long, range: DayRange, zone: TimeZone): List<Instance> {
        val rows = sql.query(
            // Groups only grow, so the moment's first row bounds the read: by "grp >= ?" alone SQLite read the whole journal.
            "SELECT entity_id, op, before, after FROM journal WHERE id >= (SELECT MIN(id) FROM journal WHERE grp >= ?1) AND entity = 'item' AND grp >= ?1 ORDER BY id", group,
        ) { listOf(it.long(0).toString(), it.string(1), it.string(2), it.string(3)) }
        // The first entry for an item after the moment holds what it was then: nothing, if it was added later.
        val past = LinkedHashMap<Long, Item?>()
        val touched = HashSet<Long>()
        for ((id, op, before, after) in rows) {
            val itemId = id!!.toLong()
            val was = before?.let(ItemCodec::decode)
            if (itemId !in past) past[itemId] = if (op == "insert") null else was
            for (text in listOfNotNull(before, after)) ItemCodec.decode(text).let { touched += it.masterId ?: it.id }
        }
        val now = queryInstances(range, zone).filter { it.masterId !in touched }
        val shown = _collections.value.filter { it.visible && it.route == Route.ACTIVE }.associateBy { it.id }
        val out = ArrayList<Instance>(now)
        for (mid in touched) {
            val master = if (mid in past) past[mid] else loadItem(mid)
            if (master == null || master.masterId != null) continue
            val coll = shown[master.collectionId] ?: continue
            val current = overridesOf(mid).filter { it.id !in past }
            val former = past.values.filterNotNull().filter { it.masterId == mid }
            out += Expansion.occurrences(master, current + former, range, zone, coll, senderPolicy.mine).filter(senderPolicy::shows)
        }
        out.sortWith(VIEW_ORDER)
        return out
    }

    /**
     * Changes to events after [since], oldest first, for "while you were away". With [afterMark]
     * (a [changesMark] taken when the person last looked) the journal's own order decides
     * instead of the clock: a clock set back an hour stamps the next hour's changes before
     * [since], and they were never shown.
     */
    fun changesSince(since: Instant, limit: Int = 2000, afterMark: Long? = null): List<com.wasimaster.wmcalendar.engine.Changes.Row> = sql.query(
        // From the first row after [since] on, found by time: by "ts > ?" alone SQLite read the whole journal.
        "SELECT actor, ts, op, before, after FROM journal WHERE " +
            (if (afterMark != null) "id > ?" else "id >= (SELECT MIN(id) FROM journal WHERE ts > ?1) AND ts > ?1") +
            " AND entity = 'item' AND undone_by IS NULL AND actor != '$SETUP' ORDER BY id LIMIT ?2",
        afterMark ?: since.toEpochMilliseconds(), limit,
    ) {
        com.wasimaster.wmcalendar.engine.Changes.Row(
            it.string(0) ?: "", Instant.fromEpochMilliseconds(it.long(1)), it.string(2) ?: "",
            it.string(3)?.let(ItemCodec::decode), it.string(4)?.let(ItemCodec::decode),
        )
    }

    /** Where the journal stands now: kept with the moment the person looked, for [changesSince]. */
    fun changesMark(): Long = lastJournalId()

    /** A series and its changed occurrences, read on the calling thread. */
    fun seriesNowOf(masterId: Long): Pair<Item, List<Item>>? = loadItem(masterId)?.let { it to overridesOf(masterId) }

    // ---- the time index ----

    /** The span the time index covers, as the file holds it; null for a new database. */
    private fun storedHorizon(): DayRange? {
        val hs = sql.one("SELECT value FROM meta WHERE key = 'horizon_start'") { it.string(0) }?.let { LocalDate.parse(it) }
        val he = sql.one("SELECT value FROM meta WHERE key = 'horizon_end'") { it.string(0) }?.let { LocalDate.parse(it) }
        return if (hs != null && he != null) DayRange(hs, he) else null
    }

    private fun saveHorizon(h: DayRange) {
        sql.exec("INSERT OR REPLACE INTO meta(key, value) VALUES('horizon_start', ?)", h.first.toString())
        sql.exec("INSERT OR REPLACE INTO meta(key, value) VALUES('horizon_end', ?)", h.last.toString())
    }

    /**
     * Whether [range] can be read from the index. The index follows today, a couple of years
     * either side, widened by only the days it gains as today moves on; a range outside it is
     * read by looking at every series there, which costs about what the index saves. Widening
     * to whatever was viewed re-indexed every series and froze the view for seconds on a big
     * calendar, minutes for 9999.
     */
    private fun ensureHorizon(range: DayRange): Boolean {
        val t = today()
        if (!(t.minusYears(1) >= horizon.first && t.plusYears(2) <= horizon.last)) widening.withLock {
            val h = horizon
            if (!(t.minusYears(1) >= h.first && t.plusYears(2) <= h.last)) {
                val fresh = DayRange(t.minusYears(2), t.plusYears(3))
                val wide = DayRange(minOf(h.first, fresh.first), maxOf(h.last, fresh.last))
                // Years on, or with the clock far off once: start again around today.
                if (wide.first.yearsBetween(wide.last) < MAX_HORIZON_YEARS) reindexAll(wide, h) else reindexAll(fresh, null)
            }
        }
        val h = readable
        return range.first >= h.first && range.last <= h.last
    }

    /** Indexes the repeating events over [next]: only what it adds to [old], or all of it again without one. */
    private fun reindexAll(next: DayRange, old: DayRange?, everything: Boolean = false) {
        val prior = horizon
        val trusted = readable
        // Until it commits, readers trust only what the index holds both before and after.
        // Checked before building: a DayRange that ends before it starts throws (spans that don't overlap, years on).
        val a = maxOf(trusted.first, next.first)
        val b = minOf(trusted.last, next.last)
        readable = if (a <= b) DayRange(a, b) else DayRange.of(next.first)
        try {
            sql.transaction {
                horizon = next
                saveHorizon(next)
                if (everything) sql.exec("DELETE FROM instance")
                val which = if (everything) "master_id IS NULL AND deleted = 0" else "recurring = 1 AND deleted = 0 AND master_id IS NULL"
                for (id in sql.query("SELECT id FROM item WHERE $which") { it.long(0) }) {
                    if (old == null) reindex(id) else widen(id, old, next)
                }
            }
            readable = next
        } catch (t: Throwable) {
            // Rolled back: the index is as it was, and so is its span.
            horizon = prior
            readable = trusted
            throw t
        }
    }

    /** Every index row written again, around today: for a database whose rows an older version wrote. */
    private fun reindexEverything() = widening.withLock {
        reindexAll(DayRange(today().minusYears(2), today().plusYears(3)), null, everything = true)
    }

    /** The wall times a span of days of the index looks at, a day either side: the horizon is in the view's days, a series repeats in its own zone's. */
    private fun bounds(h: DayRange) = h.first.minusDays(1).atStartOfDay() to h.last.plusDays(2).atStartOfDay()

    /** Adds [masterId]'s rows for the days [next] has beyond [old]. */
    private fun widen(masterId: Long, old: DayRange, next: DayRange) {
        // Held as one row for its whole life already: nothing to add.
        if (sql.long("SELECT COUNT(*) FROM instance WHERE master_id = ? AND item_id = 0", masterId)!! > 0) return
        val master = loadItem(masterId) ?: return
        val (oldFrom, oldTo) = bounds(old)
        val (from, to) = bounds(next)
        val d = master.duration
        val set = Expansion.recurrenceSet(master)
        val had = sql.long("SELECT COUNT(*) FROM instance WHERE master_id = ? AND item_id = ?", masterId, masterId)!!.toInt()
        val room = (MAX_INDEXED - had).coerceAtLeast(0)
        val added = (set.occurrences(from.minus(d)).takeWhile { it < oldFrom.minus(d) } + set.occurrences(oldTo).takeWhile { it < to })
            .take(room + 1).toList()
        if (added.size > room) {
            reindex(masterId)
            return
        }
        val rows = IndexRows(master)
        for (t in added) {
            val s = master.start.withLocal(t)
            rows.add(master.id, s, s.plus(d))
        }
        rows.flush()
    }

    /** Index rows of [master]'s series, written many to a statement: one each was most of the time an import or a widening took. */
    private inner class IndexRows(private val master: Item) {
        private val args = ArrayList<Any?>()

        /** Occurrence or changed occurrence [itemId] (0: the whole series) from [start] to [end]. */
        fun add(itemId: Long, start: TimeSpec, end: TimeSpec) {
            if (start is TimeSpec.Zoned) {
                val s = start.instant(TimeZone.UTC).toEpochMilliseconds()
                // An end with no zone of its own falls anywhere within a day of its wall time read as UTC.
                val e = maxOf((if (end is TimeSpec.Zoned) end.instant(TimeZone.UTC) else end.instant(TimeZone.UTC) + 1.days).toEpochMilliseconds(), s + 1)
                add(itemId, true, s, e)
            } else {
                // Floating and whole-day times are kept as wall times; a day either side covers any zone.
                val s = start.local.minusDays(1).wallMillis()
                // A zoned end's wall time is its own zone's, up to 26 hours from the view's.
                // One that ends before it starts is shown on its first day.
                val e = maxOf(maxOf(start.local, end.local).plusDays(if (end is TimeSpec.Zoned) 2 else 1).wallMillis(), s + 1)
                add(itemId, false, s, e)
            }
        }

        fun add(itemId: Long, timed: Boolean, t0: Long, t1: Long) {
            args += itemId; args += master.id; args += master.collectionId; args += timed; args += t0; args += t1
            if (args.size >= BATCH * 6) flush()
        }

        fun flush() {
            if (args.isEmpty()) return
            val n = args.size / 6
            sql.exec("INSERT INTO instance(item_id, master_id, collection_id, timed, t0, t1) VALUES " + List(n) { "(?, ?, ?, ?, ?, ?)" }.joinToString(", "), *args.toTypedArray())
            args.clear()
        }
    }

    /** Rewrites the index rows of the series or one-off [masterId]. */
    private fun reindex(masterId: Long) {
        sql.exec("DELETE FROM instance WHERE master_id = ?", masterId)
        val master = loadItem(masterId) ?: return
        if (master.masterId != null) return
        val rows = IndexRows(master)
        if (!master.isRecurring) {
            rows.add(master.id, master.start, master.end)
            rows.flush()
            return
        }
        val (from, to) = bounds(horizon)
        val duration = master.duration
        // Counted before anything is written: writing thousands of rows to delete them again was most of a widening.
        val starts = Expansion.recurrenceSet(master).occurrences(from.minus(duration)).takeWhile { it < to }.take(MAX_INDEXED + 1).toList()
        if (starts.size > MAX_INDEXED) {
            // Too many to list: one row (item 0) over the series' whole life keeps it in every
            // query that could show it, whatever the horizon; it never needs widening.
            val first = master.start.local.minusDays(2).wallMillis()
            val last = Expansion.lastStart(master)?.takeIf { it.year < 100_000 }?.plus(duration)?.plusDays(2)?.wallMillis() ?: FOREVER
            rows.add(0, false, first, maxOf(last, first + 1))
        } else {
            for (t in starts) {
                val s = master.start.withLocal(t)
                rows.add(master.id, s, s.plus(duration))
            }
        }
        for (o in overridesOf(masterId)) rows.add(o.id, o.start, o.end)
        rows.flush()
    }

    // ---- changing ----

    /** One change, journalled as one undoable step. */
    private inner class Tx(val group: Long, val actor: String) {
        val masters = HashSet<Long>()
        var listsChanged = false

        private fun journal(entity: String, id: Long, uid: String?, op: String, before: String?, after: String?, label: String) {
            sql.exec(
                "INSERT INTO journal(ts, actor, grp, label, entity, entity_id, uid, op, before, after) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                clock().toEpochMilliseconds(), actor, group, label, entity, id, uid, op, before, after,
            )
        }

        var label = ""

        fun insert(item: Item, keepId: Boolean = false): Long {
            val now = clock()
            val stamped = item.copy(created = item.created ?: now, modified = now)
            val id = if (keepId && item.id != 0L) {
                sql.exec(
                    "INSERT INTO item(id, collection_id, uid, type, master_id, recurrence_id, json, summary, start_local, recurring, modified, dirty) VALUES(?, ?, ?, ?, ?, ?, '{}', ?, ?, ?, ?, 1)",
                    item.id, stamped.collectionId, stamped.uid, stamped.type.name, stamped.masterId, stamped.recurrenceId?.let(ItemCodec::spec),
                    stamped.title, stamped.start.local.toString(), stamped.isRecurring, now.toEpochMilliseconds(),
                )
                item.id
            } else {
                sql.insert(
                    "INSERT INTO item(collection_id, uid, type, master_id, recurrence_id, json, summary, start_local, recurring, modified, dirty) VALUES(?, ?, ?, ?, ?, '{}', ?, ?, ?, ?, 1)",
                    stamped.collectionId, stamped.uid, stamped.type.name, stamped.masterId, stamped.recurrenceId?.let(ItemCodec::spec),
                    stamped.title, stamped.start.local.toString(), stamped.isRecurring, now.toEpochMilliseconds(),
                )
            }
            val saved = stamped.copy(id = id)
            val text = ItemCodec.encode(saved)
            sql.exec("UPDATE item SET json = ? WHERE id = ?", text, id)
            lock.withLock { cache[id] = saved }
            indexText(saved)
            journal("item", id, saved.uid, "insert", null, text, label)
            masters += saved.masterId ?: id
            return id
        }

        fun update(item: Item) {
            val before = loadItem(item.id) ?: return
            val saved = item.copy(modified = clock(), created = before.created)
            val text = ItemCodec.encode(saved)
            sql.exec(
                "UPDATE item SET collection_id = ?, uid = ?, type = ?, master_id = ?, recurrence_id = ?, json = ?, summary = ?, start_local = ?, recurring = ?, modified = ?, dirty = 1 WHERE id = ?",
                saved.collectionId, saved.uid, saved.type.name, saved.masterId, saved.recurrenceId?.let(ItemCodec::spec), text, saved.title,
                saved.start.local.toString(), saved.isRecurring, clock().toEpochMilliseconds(), saved.id,
            )
            lock.withLock { cache[saved.id] = saved }
            indexText(saved)
            journal("item", saved.id, saved.uid, "update", ItemCodec.encode(before), text, label)
            masters += saved.masterId ?: saved.id
            before.masterId?.let { masters += it }
        }

        fun delete(id: Long) {
            val before = loadItem(id) ?: return
            sql.exec("DELETE FROM item WHERE id = ?", id)
            sql.exec("DELETE FROM item_fts WHERE rowid = ?", id)
            // By series, which is indexed: "item_id = ? OR" read the whole index for every item deleted.
            sql.exec("DELETE FROM instance WHERE master_id = ?", id)
            before.masterId?.let { sql.exec("DELETE FROM instance WHERE master_id = ? AND item_id = ?", it, id) }
            lock.withLock { cache.remove(id) }
            journal("item", id, before.uid, "delete", ItemCodec.encode(before), null, label)
            before.masterId?.let { masters += it }
        }

        fun saveCollection(c: Collection): Long {
            listsChanged = true
            return if (c.id == 0L) {
                val id = sql.insert("INSERT INTO collection(${Rows.COLLECTION_INSERT_COLUMNS}) VALUES(${List(19) { "?" }.joinToString(", ")})", *Rows.collectionArgs(c))
                journal("collection", id, null, "insert", null, Rows.collectionJson(c.copy(id = id)), label)
                id
            } else {
                val before = sql.one("SELECT ${Rows.COLLECTION_COLUMNS} FROM collection WHERE id = ?", c.id) { Rows.collection(it) }
                if (before == null) {
                    sql.exec("INSERT INTO collection(id, ${Rows.COLLECTION_INSERT_COLUMNS}) VALUES(?, ${List(19) { "?" }.joinToString(", ")})", c.id, *Rows.collectionArgs(c))
                    journal("collection", c.id, null, "insert", null, Rows.collectionJson(c), label)
                } else {
                    sql.exec("UPDATE collection SET ${Rows.COLLECTION_SET} WHERE id = ?", *Rows.collectionArgs(c), c.id)
                    journal("collection", c.id, null, "update", Rows.collectionJson(before), Rows.collectionJson(c), label)
                }
                c.id
            }
        }

        fun deleteCollection(id: Long) {
            val before = sql.one("SELECT ${Rows.COLLECTION_COLUMNS} FROM collection WHERE id = ?", id) { Rows.collection(it) } ?: return
            // Items first, each journalled, so undo brings the calendar back with everything in it.
            sql.query("SELECT id FROM item WHERE collection_id = ? AND master_id IS NOT NULL", id) { it.long(0) }.forEach { delete(it) }
            sql.query("SELECT id FROM item WHERE collection_id = ?", id) { it.long(0) }.forEach { delete(it) }
            sql.exec("DELETE FROM collection WHERE id = ?", id)
            journal("collection", id, null, "delete", Rows.collectionJson(before), null, label)
            listsChanged = true
        }
    }

    private fun indexText(item: Item) {
        sql.exec("DELETE FROM item_fts WHERE rowid = ?", item.id)
        sql.exec(
            "INSERT INTO item_fts(rowid, summary, location, description, people, tags) VALUES(?, ?, ?, ?, ?, ?)",
            item.id, item.title, item.location, item.description,
            item.attendees.joinToString(" ") { "${it.name} ${it.email}" }, item.categories.joinToString(" "),
        )
    }

    private fun <T> mutate(actor: String, label: String, block: Tx.() -> T): Pair<T, UndoToken> {
        val outer = changing.get()
        var counted = false
        val (result, group, lists) = try {
            sql.transaction {
                // Counted inside the transaction, so it is counted only while this change is the one under way.
                lock.withLock { writing++; counted = true; changing.set(true) }
                // A change that wrote nothing still used its number: the next one must not share it, or undoing one undoes both.
                val group = maxOf(sql.long("SELECT MAX(grp) FROM journal") ?: 0L, meta("last_grp")?.toLongOrNull() ?: 0L) + 1
                sql.exec("INSERT OR REPLACE INTO meta(key, value) VALUES('last_grp', ?)", group.toString())
                val tx = Tx(group, actor).also { it.label = label }
                val r = tx.block()
                for (m in tx.masters) reindex(m)
                Triple(r, group, tx.listsChanged)
            }
        } catch (t: Throwable) {
            // The database rolled the change back; the items it cached on the way must go too.
            lock.withLock { cache.clear() }
            throw t
        } finally {
            // Committed or rolled back: readers see what is there now, and may cache it again.
            if (counted) lock.withLock { writing--; changing.set(outer) }
        }
        if (lists) reloadLists()
        bump()
        return result to UndoToken(group, label)
    }

    private suspend fun <T> mutateIo(actor: String, label: String, block: Tx.() -> T): Pair<T, UndoToken> = withContext(io) { mutate(actor, label, block) }

    override suspend fun create(item: Item, actor: String): Pair<Long, UndoToken> = mutateIo(actor, "Add “${item.title.ifBlank { "event" }}”") {
        insert(item.copy(id = 0, uid = item.uid.ifBlank { EditPlanner.newUid() }))
    }

    /** Writes [item] as it is: a task ticked, a field changed outside the editor. Undoable like any change. */
    suspend fun put(item: Item, label: String, actor: String = "you"): UndoToken = mutateIo(actor, label) { update(item) }.second

    /** Writes several items as they are, as one change. */
    suspend fun putAll(items: List<Item>, label: String, actor: String = "you"): UndoToken = mutateIo(actor, label) { items.forEach { update(it) } }.second

    /** Deletes whole series [ids] (with their changed occurrences) as one change. */
    suspend fun deleteAll(ids: List<Long>, label: String, actor: String = "you"): UndoToken = mutateIo(actor, label) {
        for (id in ids) {
            overridesOf(id).forEach { delete(it.id) }
            delete(id)
        }
    }.second

    /** Every task's master (or one-off), in visible task lists unless [all]. */
    fun tasks(all: Boolean = false): List<Item> {
        val shown = _collections.value.filter { it.route == com.wasimaster.wmcalendar.engine.Route.ACTIVE && (all || it.visible) }.map { it.id }.toSet()
        return sql.query("SELECT id FROM item WHERE type = 'TASK' AND master_id IS NULL AND deleted = 0") { it.long(0) }
            .mapNotNull { loadItem(it) }.filter { it.collectionId in shown }
    }

    /** [tasks], again at every change. */
    fun tasksFlow(all: Boolean = false): kotlinx.coroutines.flow.Flow<List<Item>> = combine(_changes, _collections) { _, _ -> tasks(all) }.flowOn(io)

    private val habitsLazy = lazy { HabitStore(sql) }
    private val countdownsLazy = lazy { CountdownStore(sql) }
    val habits: HabitStore by habitsLazy
    val countdowns: CountdownStore by countdownsLazy

    private fun apply(tx: Tx, ops: List<ItemOp>) {
        val refs = HashMap<Int, Long>()
        for (op in ops) when (op) {
            is ItemOp.Insert -> refs[op.ref] = tx.insert(op.item)
            is ItemOp.Update -> tx.update(op.item)
            is ItemOp.Delete -> tx.delete(op.itemId)
            is ItemOp.Reparent -> {
                tx.delete(op.item.id)
                tx.insert(op.item.copy(id = 0, masterId = refs[op.masterRef]))
            }
        }
    }

    /** A series and its changed occurrences; null when [masterId] is gone (deleted by a sync while a sheet was open). */
    private fun seriesNow(masterId: Long): Pair<Item, List<Item>>? = seriesNowOf(masterId)

    /** What a change to an event that is no longer there does: nothing, and its undo nothing either. */
    private fun nothing(label: String) = UndoToken(0L, label)

    private fun nothingPreview(scope: EditScope) = EditPreview(scope, affected = 0, overridesLost = 0, overridesKept = 0, notified = 0)

    override suspend fun previewEdit(masterId: Long, occurrence: LocalDateTime, edited: Item, scope: EditScope): EditPreview = withContext(io) {
        val (m, o) = seriesNow(masterId) ?: return@withContext nothingPreview(scope)
        EditPlanner.planEdit(m, o, occurrence, edited, scope).preview
    }

    override suspend fun edit(masterId: Long, occurrence: LocalDateTime, edited: Item, scope: EditScope, actor: String): UndoToken = withContext(io) {
        val label = "Change “${edited.title.ifBlank { "event" }}”"
        seriesNow(masterId) ?: return@withContext nothing(label)
        mutate(actor, label) {
            // Planned from the series as the change finds it: read before it, a sync that deleted
            // the series in between left a changed occurrence behind with no series.
            val (m, o) = seriesNow(masterId) ?: return@mutate
            if (!m.isRecurring) update(edited.copy(id = m.id, uid = m.uid, sequence = m.sequence + 1))
            else apply(this, EditPlanner.planEdit(m, o, occurrence, edited, scope).ops)
        }.second
    }

    /**
     * Moves several occurrences by [by] as one change, so one Undo takes it all back: the run
     * of events a drag carries along, or what "Running late" pushes. Each moves alone: a series
     * gets a changed occurrence, not a new time for every meeting.
     */
    suspend fun shiftAll(occurrences: List<Pair<Long, LocalDateTime>>, by: Duration, label: String, actor: String = "you"): UndoToken? = withContext(io) {
        if (occurrences.isEmpty() || by == Duration.ZERO) return@withContext null
        mutate(actor, label) {
            for ((masterId, occurrence) in occurrences.distinct()) {
                // All or nothing: a run moved in part would leave the rest overlapping.
                val (m, o) = seriesNow(masterId) ?: throw NoSuchElementException("No event $masterId")
                if (!m.isRecurring) {
                    update(m.copy(start = m.start.plus(by), end = m.end.plus(by), sequence = m.sequence + 1))
                    continue
                }
                val existing = o.firstOrNull { Expansion.wallInSeries(m, it.recurrenceId!!) == occurrence }
                val base = existing ?: m.start.withLocal(occurrence).let { s -> m.copy(start = s, end = s.plus(m.duration)) }
                val edited = base.copy(start = base.start.plus(by), end = base.end.plus(by))
                apply(this, EditPlanner.planEdit(m, o, occurrence, edited, EditScope.THIS).ops)
            }
        }.second
    }

    override suspend fun previewDelete(masterId: Long, occurrence: LocalDateTime, scope: EditScope): EditPreview = withContext(io) {
        val (m, o) = seriesNow(masterId) ?: return@withContext nothingPreview(scope)
        EditPlanner.planDelete(m, o, occurrence, scope, senderPolicy.mine).preview
    }

    override suspend fun delete(masterId: Long, occurrence: LocalDateTime, scope: EditScope, actor: String): UndoToken = withContext(io) {
        val (seen, _) = seriesNow(masterId) ?: return@withContext nothing("Delete “event”")
        mutate(actor, "Delete “${seen.title.ifBlank { "event" }}”") {
            val (m, o) = seriesNow(masterId) ?: return@mutate
            apply(this, EditPlanner.planDelete(m, o, occurrence, scope, senderPolicy.mine).ops)
        }.second
    }

    override suspend fun duplicate(masterId: Long, collectionId: Long?, actor: String): Pair<Long, UndoToken> = withContext(io) {
        val (seen, _) = seriesNow(masterId) ?: return@withContext 0L to nothing("Duplicate “event”")
        mutate(actor, "Duplicate “${seen.title.ifBlank { "event" }}”") {
            val (m, o) = seriesNow(masterId) ?: return@mutate 0L
            val uid = EditPlanner.newUid()
            val target = collectionId ?: m.collectionId
            val id = insert(m.copy(id = 0, uid = uid, collectionId = target, sequence = 0, created = null, extra = unbound(m.extra) - "RELATED-TO"))
            o.forEach { insert(it.copy(id = 0, uid = uid, collectionId = target, masterId = id, created = null, extra = unbound(it.extra))) }
            id
        }
    }

    override suspend fun move(masterId: Long, collectionId: Long, actor: String): UndoToken = withContext(io) {
        val (seen, _) = seriesNow(masterId) ?: return@withContext nothing("Move “event”")
        mutate(actor, "Move “${seen.title.ifBlank { "event" }}”") {
            val (m, o) = seriesNow(masterId) ?: return@mutate
            // Where it lived on a server or in the phone stays behind; the journal keeps it for the source to delete.
            if (collectionId == m.collectionId) return@mutate
            update(m.copy(collectionId = collectionId, extra = unbound(m.extra)))
            o.forEach { update(it.copy(collectionId = collectionId, extra = unbound(it.extra))) }
        }.second
    }

    /** [extra] without the keys that tie an item to one server resource or phone row. */
    private fun unbound(extra: Map<String, String>) = com.wasimaster.wmcalendar.engine.CollectionKeys.unbound(extra)

    override suspend fun undo(token: UndoToken): UndoToken? = withContext(io) {
        // Setting up or removing an account is not undone here: its calendars would come back without it.
        fun rows() = sql.query(
            "SELECT entity, entity_id, op, before, after FROM journal WHERE grp = ? AND undone_by IS NULL AND actor != '$SETUP' ORDER BY id DESC", token.group,
        ) { listOf(it.string(0), it.long(1).toString(), it.string(2), it.string(3), it.string(4)) }
        if (token.group <= 0 || rows().isEmpty()) return@withContext null
        val label = token.label.removePrefix("Undo: ").let { if (token.label.startsWith("Undo: ")) it else "Undo: $it" }
        val (done, next) = mutate("undo", label) {
            // Read again inside the change: two Undos of one token at once both read it as not
            // undone, and the second put a deleted event back over itself and failed.
            val rows = rows()
            if (rows.isEmpty()) return@mutate false
            for ((entity, id, op, before, _) in rows) {
                val entityId = id!!.toLong()
                when (entity) {
                    "item" -> when (op) {
                        "insert" -> delete(entityId)
                        // A changed occurrence of a series deleted since (an older change undone from history) has nothing to belong to.
                        "delete" -> ItemCodec.decode(before!!).takeIf { it.masterId == null || loadItem(it.masterId!!) != null }?.let { insert(it, keepId = true) }
                        "update" -> update(ItemCodec.decode(before!!))
                    }
                    "collection" -> when (op) {
                        // With what was added to it since, each journalled, so undoing this brings it all back.
                        "insert" -> deleteCollection(entityId)
                        "delete", "update" -> saveCollection(Rows.collectionFromJson(before!!))
                    }
                }
            }
            sql.exec("UPDATE journal SET undone_by = ? WHERE grp = ?", group, token.group)
            true
        }
        next.takeIf { done }
    }

    /**
     * Whether undoing [token] would change anything: false for a change that wrote nothing (an
     * event moved to the calendar it was in, a change to an event already gone), one already
     * undone, and setup, so no Undo is offered that does nothing.
     */
    suspend fun canUndo(token: UndoToken): Boolean = withContext(io) {
        token.group > 0 && sql.long("SELECT 1 FROM journal WHERE grp = ? AND undone_by IS NULL AND actor != '$SETUP' LIMIT 1", token.group) != null
    }

    override suspend fun lastUndoable(): UndoToken? = withContext(io) {
        // Only the person's own changes: a phone or task-app mirror's, a sync's or setup's would come straight back.
        sql.one("SELECT grp, label FROM journal WHERE undone_by IS NULL AND actor IN ($UNDOABLE_ACTORS) ORDER BY id DESC LIMIT 1") { UndoToken(it.long(0), it.string(1) ?: "") }
    }

    override suspend fun history(uid: String): List<HistoryEntry> = withContext(io) {
        sql.query("SELECT ts, actor, op, before, after, grp, undone_by FROM journal WHERE uid = ? AND actor != '$SETUP' ORDER BY id DESC", uid) {
            HistoryEntry(
                at = Instant.fromEpochMilliseconds(it.long(0)), actor = it.string(1) ?: "", op = it.string(2) ?: "",
                before = it.string(3)?.let(ItemCodec::decode), after = it.string(4)?.let(ItemCodec::decode),
                group = it.long(5), undone = !it.isNull(6),
            )
        }
    }

    override suspend fun saveCollection(collection: Collection, actor: String): Long = withContext(io) {
        mutate(actor, if (collection.id == 0L) "Add calendar" else "Change calendar") { saveCollection(collection) }.first
    }

    override suspend fun deleteCollection(id: Long, actor: String): UndoToken = withContext(io) {
        val name = _collections.value.firstOrNull { it.id == id }?.title ?: "calendar"
        mutate(actor, "Delete calendar “$name”") { deleteCollection(id) }.second
    }

    override suspend fun setVisible(id: Long, visible: Boolean) = withContext(io) {
        // Showing or hiding is a view choice, not a change to the calendar: no journal entry.
        sql.exec("UPDATE collection SET visible = ? WHERE id = ?", visible, id)
        reloadLists()
    }

    // ---- sources' own bookkeeping ----

    /**
     * Sets [values] in an item's [Item.extra] without a journal entry or a change of its
     * own: a source noting the id the other side gave it.
     */
    fun annotate(itemId: Long, values: Map<String, String?>) {
        // The database first, then the cache, as in [mutate]: holding the cache while waiting
        // for a change under way to commit, which itself waits for the cache, never ends.
        sql.transaction {
            lock.withLock {
                val item = loadItem(itemId) ?: return@transaction
                val extra = item.extra.toMutableMap()
                for ((k, v) in values) if (v == null) extra.remove(k) else extra[k] = v
                val next = item.copy(extra = extra)
                sql.exec("UPDATE item SET json = ?, dirty = 0 WHERE id = ?", ItemCodec.encode(next), itemId)
                cache[itemId] = next
            }
        }
    }

    /** One change from the journal, for a source pushing local edits out. */
    data class JournalRow(val id: Long, val actor: String, val itemId: Long, val op: String, val before: Item?)

    /** Item changes after journal row [after], oldest first. */
    fun journalSince(after: Long, limit: Int = 5000): List<JournalRow> = sql.query(
        "SELECT id, actor, entity_id, op, before FROM journal WHERE id > ? AND entity = 'item' ORDER BY id LIMIT ?", after, limit,
    ) { JournalRow(it.long(0), it.string(1) ?: "", it.long(2), it.string(3) ?: "", it.string(4)?.let(ItemCodec::decode)) }

    fun lastJournalId(): Long = sql.long("SELECT MAX(id) FROM journal") ?: 0L

    /**
     * Forgets old changes, whole ones, oldest first, so the journal (some 2 KB an edit) does not
     * grow for ever. Kept: the last [keepDays] days and the last [keepChanges] changes (Undo,
     * history, stepping back), everything after [keepAfter] (the "while you were away" mark),
     * and everything a source has not pushed yet: after each `push_wm` watermark in the meta
     * table or an account's settings. A watermark whose next change is older than [staleDays]
     * (a source that has not pushed for a year: an app uninstalled, an account left broken)
     * no longer holds the journal back. Returns how many rows went. Meant for a daily job.
     */
    fun pruneJournal(keepDays: Long = 30, keepChanges: Int = 200, keepAfter: Long? = null, staleDays: Long = 365): Int = sql.transaction {
        val last = sql.long("SELECT MAX(id) FROM journal") ?: return@transaction 0
        val now = clock()
        val stale = (now - staleDays.days).toEpochMilliseconds()
        // The first row that must stay; everything from it on stays.
        var keep = last
        sql.long("SELECT MIN(id) FROM journal WHERE ts >= ?", (now - keepDays.days).toEpochMilliseconds())?.let { keep = minOf(keep, it) }
        sql.long("SELECT MIN(grp) FROM (SELECT DISTINCT grp FROM journal ORDER BY grp DESC LIMIT ?)", keepChanges.coerceAtLeast(1))
            ?.let { g -> sql.long("SELECT MIN(id) FROM journal WHERE grp >= ?", g) }?.let { keep = minOf(keep, it) }
        val marks = ArrayList<Long>()
        keepAfter?.let { marks += it }
        sql.query("SELECT key, value FROM meta") { (it.string(0) ?: "") to it.string(1) }
            .filter { (k, _) -> PUSH_MARK in k }.mapNotNullTo(marks) { it.second?.toLongOrNull() }
        sql.query("SELECT id FROM account") { it.long(0) }
            .flatMap { accountStore.extra(it).filterKeys { k -> PUSH_MARK in k }.values }.mapNotNullTo(marks) { it.toLongOrNull() }
        for (mark in marks) {
            // What it has yet to push starts after it; nothing there, nothing held.
            val (id, ts) = sql.one("SELECT id, ts FROM journal WHERE id > ? ORDER BY id LIMIT 1", mark) { it.long(0) to it.long(1) } ?: continue
            if (ts >= stale) keep = minOf(keep, id)
        }
        // Whole changes only: half an Undo would be worse than none. Groups grow with ids.
        val group = sql.long("SELECT grp FROM journal WHERE id >= ? ORDER BY id LIMIT 1", keep) ?: return@transaction 0
        val n = sql.long("SELECT COUNT(*) FROM journal WHERE grp < ?", group)!!.toInt()
        if (n > 0) sql.exec("DELETE FROM journal WHERE grp < ?", group)
        n
    }

    /** The item in [collectionId] that a source knows by [key] = [value] in its extra, if any. */
    fun itemsWithExtra(collectionId: Long, key: String): Map<String, Long> =
        sql.query("SELECT id FROM item WHERE collection_id = ? AND deleted = 0", collectionId) { it.long(0) }
            .mapNotNull { id -> loadItem(id)?.extra?.get(key)?.let { it to id } }.toMap()

    /**
     * The items in [collectionIds] whose [Item.extra] has [key] = [value], in the order of
     * [collectionIds]: one resource found without reading every item of every calendar. The
     * stored text narrows the search; each one found is checked.
     */
    fun itemsByExtra(collectionIds: List<Long>, key: String, value: String): List<Item> {
        if (collectionIds.isEmpty()) return emptyList()
        fun like(s: String) = kotlinx.serialization.json.JsonPrimitive(s).toString().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        val ids = collectionIds.chunked(500).flatMap { chunk ->
            sql.query(
                "SELECT id FROM item WHERE deleted = 0 AND collection_id IN (${chunk.joinToString(",") { "?" }}) AND json LIKE ? ESCAPE '\\'",
                *chunk.toTypedArray<Any?>(), "%${like(key)}%${like(value)}%",
            ) { it.long(0) }
        }
        val order = collectionIds.withIndex().associate { it.value to it.index }
        return ids.mapNotNull { loadItem(it) }.filter { it.extra[key] == value }.sortedBy { order[it.collectionId] ?: Int.MAX_VALUE }
    }

    /** A small value kept between runs. */
    fun meta(key: String): String? = sql.one("SELECT value FROM meta WHERE key = ?", key) { it.string(0) }

    fun setMeta(key: String, value: String?) {
        if (value == null) sql.exec("DELETE FROM meta WHERE key = ?", key) else sql.exec("INSERT OR REPLACE INTO meta(key, value) VALUES(?, ?)", key, value)
    }

    /**
     * Makes [shadowId] the copy of its calendar that is shown and rings, and [activeId] the
     * shadow: the switch between "Google's own sync" and "connect directly".
     */
    suspend fun swapRoute(activeId: Long, shadowId: Long) = withContext(io) {
        val a = _collections.value.firstOrNull { it.id == activeId } ?: return@withContext
        val b = _collections.value.firstOrNull { it.id == shadowId } ?: return@withContext
        mutate("you", "Use the other copy of “${a.title}”") {
            saveCollection(a.copy(route = Route.SHADOW))
            saveCollection(b.copy(route = Route.ACTIVE, visible = true))
        }
    }

    // ---- working days ----

    /** Days in [range] that a holiday calendar marks, shown or hidden. */
    fun holidayDays(range: DayRange, zone: TimeZone): Set<LocalDate> {
        val hol = _collections.value.filter { it.isHolidays && it.route == Route.ACTIVE }.map { it.copy(visible = true) }
        if (hol.isEmpty()) return emptySet()
        return queryInstances(range, zone, hol).filter { it.busy || it.allDay }.flatMap { it.days.toList() }.toSet()
    }

    /**
     * Re-applies [masterId]'s working-day rule (see [com.wasimaster.wmcalendar.engine.SkipRule]) with the
     * days off as [isOff] says now. One journal step; nothing written when nothing changes.
     */
    suspend fun applyWorkdays(masterId: Long, isOff: (LocalDate) -> Boolean, until: LocalDateTime, actor: String = "you"): UndoToken? = withContext(io) {
        /** What the rule makes of the series as it is now: the moved occurrences to drop, the master, the new ones; null when nothing changes. */
        fun plan(): Triple<List<Item>, Item, List<Item>>? {
            val (m, o) = seriesNow(masterId) ?: return null
            val (next, overrides) = com.wasimaster.wmcalendar.engine.Workdays.apply(m, o, isOff, until)
            val moved = o.filter { it.extra[com.wasimaster.wmcalendar.engine.SkipRule.MOVED] != null }
            val fresh = overrides.filter { it.id == 0L }
            if (normal(next) == normal(m) && moved.size == fresh.size && moved.map { normal(it) }.toSet() == fresh.map { normal(it) }.toSet()) return null
            return Triple(moved, next, fresh)
        }
        val (_, seen, _) = plan() ?: return@withContext null
        mutate(actor, "Working days for “${seen.title.ifBlank { "event" }}”") {
            // Again inside the change: a sync between the two would be written over with the series as it was.
            val (moved, next, fresh) = plan() ?: return@mutate
            moved.forEach { delete(it.id) }
            update(next)
            fresh.forEach { insert(it.copy(masterId = masterId)) }
        }.second
    }

    /** Every series with a working-day rule, for re-applying when holidays change. */
    fun seriesWithWorkdays(): List<Long> =
        sql.query("SELECT id FROM item WHERE recurring = 1 AND master_id IS NULL AND deleted = 0 AND json LIKE '%X-WM-SKIP%'") { it.long(0) }

    // ---- invitations ----

    /**
     * Unanswered invitations from [from] on, a year ahead, each with what [senderPolicy] makes
     * of its sender. Blocked senders' are left out.
     */
    fun invitations(from: LocalDate, zone: TimeZone): List<Pair<Instance, SenderPolicy.Verdict>> =
        queryInstances(DayRange(from, from.plusYears(1)), zone, policy = null)
            .filter { it.organizer != null && it.selfPartstat == Partstat.NEEDS_ACTION && it.organizer !in senderPolicy.mine && !it.readOnly }
            .map { it to senderPolicy.verdict(it.organizer, it.selfPartstat) }
            .filter { it.second != SenderPolicy.Verdict.BLOCK }
            .distinctBy { it.first.masterId }

    /** The series with [uid] and the calendar it is in, for matching an invitation file to it. */
    fun seriesByUid(uid: String): Pair<Long, IcsSeries>? {
        val (id, coll) = findSeries(uid) ?: return null
        val (m, o) = seriesNow(id) ?: return null
        return coll to IcsSeries(m, o)
    }

    // ---- files and subscriptions ----

    /** The series with [uid], wherever it is: its master's id and calendar. */
    private fun findSeries(uid: String): Pair<Long, Long>? =
        sql.one("SELECT id, collection_id FROM item WHERE uid = ? AND master_id IS NULL AND deleted = 0 ORDER BY id LIMIT 1", uid) { it.long(0) to it.long(1) }

    private fun normal(i: Item) = i.copy(id = 0, collectionId = 0, masterId = null, created = null, modified = null)

    private fun sameSeries(masterId: Long, incoming: IcsSeries): Boolean {
        val (m, o) = seriesNow(masterId) ?: return false
        return sameSeries(m, o, incoming)
    }

    private fun sameSeries(m: Item, o: List<Item>, incoming: IcsSeries): Boolean {
        if (normal(m) != normal(incoming.master)) return false
        val mine = o.associateBy { it.recurrenceId!!.local }
        return mine.size == incoming.overrides.size && incoming.overrides.all { x -> mine[x.recurrenceId!!.local]?.let { normal(it) == normal(x) } == true }
    }

    private enum class Fate { ADD, UPDATE, SAME, ELSEWHERE }

    private fun fate(collectionId: Long, s: IcsSeries, mode: ImportMode): Pair<Fate, Long?> {
        if (mode == ImportMode.KEEP_BOTH) return Fate.ADD to null
        val (id, coll) = findSeries(s.uid) ?: return Fate.ADD to null
        return when {
            sameSeries(id, s) && coll == collectionId -> Fate.SAME to id
            coll != collectionId && mode == ImportMode.SKIP_EXISTING -> Fate.ELSEWHERE to id
            coll != collectionId -> Fate.UPDATE to id
            mode == ImportMode.SKIP_EXISTING -> Fate.SAME to id
            else -> Fate.UPDATE to id
        }
    }

    /** What importing [series] into [collectionId] would do, without doing it. */
    suspend fun previewImport(collectionId: Long, series: List<IcsSeries>, mode: ImportMode): ImportResult = withContext(io) {
        // A file that names one UID twice: [import] writes the first, then meets it as the existing copy.
        val written = HashMap<String, IcsSeries>()
        val fates = series.map { s ->
            val before = written[s.uid]
            val fate = when {
                mode == ImportMode.KEEP_BOTH -> Fate.ADD
                before == null -> fate(collectionId, s, mode).first
                sameSeries(before.master, before.overrides, s) || mode == ImportMode.SKIP_EXISTING -> Fate.SAME
                else -> Fate.UPDATE
            }
            if (fate == Fate.ADD || fate == Fate.UPDATE) {
                // As [writeSeries] stores it: the master without a recurrence id, overrides only for a series.
                written[s.uid] = IcsSeries(s.master.copy(masterId = null, recurrenceId = null), if (s.master.isRecurring) s.overrides.map { it.copy(uid = s.uid) } else emptyList())
            }
            fate
        }
        ImportResult(
            added = fates.count { it == Fate.ADD }, updated = fates.count { it == Fate.UPDATE },
            same = fates.count { it == Fate.SAME }, elsewhere = fates.count { it == Fate.ELSEWHERE },
        )
    }

    /**
     * Imports [series] into [collectionId] as one undoable step. The series [remove] (masters'
     * ids, with their changed occurrences) go in the same step, so one Undo brings them back with
     * the rest: an invitation's update that replaces series split off it, a cancel from before a split.
     */
    suspend fun import(collectionId: Long, series: List<IcsSeries>, mode: ImportMode, label: String, actor: String = "import", remove: List<Long> = emptyList()): Pair<ImportResult, UndoToken?> = withContext(io) {
        var r = ImportResult()
        if (series.isEmpty() && remove.isEmpty()) return@withContext r to null
        val (_, token) = mutate(actor, label) {
            for (id in remove.distinct()) {
                val m = loadItem(id) ?: continue
                if (m.masterId != null) continue
                overridesOf(id).forEach { delete(it.id) }
                delete(id)
                r = r.copy(removed = r.removed + 1)
            }
            for (s in series) {
                val (fate, existing) = fate(collectionId, s, mode)
                when (fate) {
                    Fate.SAME, Fate.ELSEWHERE -> r = if (fate == Fate.SAME) r.copy(same = r.same + 1) else r.copy(elsewhere = r.elsewhere + 1)
                    Fate.ADD -> {
                        val uid = if (mode == ImportMode.KEEP_BOTH && findSeries(s.uid) != null) EditPlanner.newUid() else s.uid
                        writeSeries(this, collectionId, s, uid, null)
                        r = r.copy(added = r.added + 1)
                    }
                    Fate.UPDATE -> {
                        writeSeries(this, collectionId, s, s.uid, existing)
                        r = r.copy(updated = r.updated + 1)
                    }
                }
            }
        }
        r to token.takeIf { r.added + r.updated + r.removed > 0 }
    }

    /** Writes one series: a new one, or over the series [existing], keeping its id so reminders and history follow. */
    private fun writeSeries(tx: Tx, collectionId: Long, s: IcsSeries, uid: String, existing: Long?): Long {
        val master = s.master.copy(collectionId = collectionId, uid = uid, masterId = null, recurrenceId = null)
        if (existing == null) {
            val id = tx.insert(master.copy(id = 0))
            if (s.master.isRecurring) for (o in s.overrides) tx.insert(o.copy(id = 0, collectionId = collectionId, uid = uid, masterId = id))
            return id
        }
        // Changed occurrences are matched by the occurrence they change and kept under their ids:
        // deleted and made again at every pull, an Undo of an edit to one found nothing to undo,
        // and whatever was keyed by its id (history, reminders) lost it.
        val mine = overridesOf(existing).associateBy { Expansion.wallInSeries(master, it.recurrenceId!!) }
        val incoming = if (s.master.isRecurring) s.overrides.associateBy { Expansion.wallInSeries(master, it.recurrenceId!!) } else emptyMap()
        for ((rid, o) in mine) if (rid !in incoming) tx.delete(o.id)
        // Rewritten when it differs or comes from another calendar (an import moving it here).
        val stored = loadItem(existing)
        if (stored == null || stored.collectionId != collectionId || normal(stored) != normal(master)) tx.update(master.copy(id = existing))
        for ((rid, o) in incoming) {
            val next = o.copy(collectionId = collectionId, uid = uid, masterId = existing)
            val old = mine[rid]
            when {
                old == null -> tx.insert(next.copy(id = 0))
                old.collectionId != collectionId || normal(old) != normal(next) -> tx.update(next.copy(id = old.id))
            }
        }
        return existing
    }

    /**
     * The UIDs changed here, by anyone but [actor], after journal row [since]: edits made while
     * a pull was on its way, which the copy it brings must not overwrite. The next push sends them.
     */
    private fun changedHereSince(since: Long?, actor: String): Set<String> = if (since == null) emptySet() else
        sql.query("SELECT DISTINCT uid FROM journal WHERE id > ? AND entity = 'item' AND actor != ? AND uid IS NOT NULL", since, actor) { it.string(0)!! }.toSet()

    /**
     * Makes [collectionId] hold exactly [series], changing only what differs: the way a
     * subscription is refreshed. Not offered as an undo, since the next refresh would redo it.
     * With [localSince] (the [lastJournalId] when the pull began), a series changed here since
     * is left as it is, counted as same, rather than written over or removed.
     */
    suspend fun replaceContents(collectionId: Long, series: List<IcsSeries>, label: String, actor: String = "sync", localSince: Long? = null): ImportResult = withContext(io) {
        var r = ImportResult()
        mutate(actor, label) {
            val kept = changedHereSince(localSince, actor)
            val incoming = series.associateBy { it.uid }
            val mine = sql.query("SELECT id, uid FROM item WHERE collection_id = ? AND master_id IS NULL AND deleted = 0", collectionId) { it.long(0) to (it.string(1) ?: "") }
            for ((id, uid) in mine) if (uid !in incoming && uid !in kept) {
                overridesOf(id).forEach { delete(it.id) }
                delete(id)
                r = r.copy(removed = r.removed + 1)
            }
            val byUid = mine.associate { it.second to it.first }
            // A feed that names one UID twice: the later copy is the one kept, as in [incoming].
            for (s in incoming.values) {
                val existing = byUid[s.uid]
                when {
                    s.uid in kept -> r = r.copy(same = r.same + 1)
                    existing == null -> {
                        // The same UID in another calendar is another copy; this one stays apart.
                        writeSeries(this, collectionId, s, s.uid, null); r = r.copy(added = r.added + 1)
                    }
                    sameSeries(existing, s) -> r = r.copy(same = r.same + 1)
                    else -> {
                        writeSeries(this, collectionId, s, s.uid, existing); r = r.copy(updated = r.updated + 1)
                    }
                }
            }
        }
        r
    }

    /**
     * A server's changes to [collectionId]: [upserts] added or rewritten (matched by UID),
     * and the series whose [hrefKey] in [Item.extra] is in [deleted] removed. [localSince] as
     * for [replaceContents]: what was changed here during the pull stays, for the next push.
     */
    suspend fun applyRemote(collectionId: Long, upserts: List<IcsSeries>, deleted: Set<String>, hrefKey: String, label: String, actor: String = "sync", localSince: Long? = null): ImportResult = withContext(io) {
        if (upserts.isEmpty() && deleted.isEmpty()) return@withContext ImportResult()
        var r = ImportResult()
        mutate(actor, label) {
            val kept = changedHereSince(localSince, actor)
            val mine = sql.query("SELECT id, uid FROM item WHERE collection_id = ? AND master_id IS NULL AND deleted = 0", collectionId) { it.long(0) to (it.string(1) ?: "") }
            for ((id, uid) in mine) {
                if (uid in kept) continue
                val href = loadItem(id)?.extra?.get(hrefKey) ?: continue
                if (href in deleted) {
                    overridesOf(id).forEach { delete(it.id) }
                    delete(id)
                    r = r.copy(removed = r.removed + 1)
                }
            }
            val byUid = mine.associate { it.second to it.first }
            for (s in upserts.associateBy { it.uid }.values) {
                val existing = byUid[s.uid]?.takeIf { loadItem(it) != null }
                when {
                    s.uid in kept -> r = r.copy(same = r.same + 1)
                    existing == null -> { writeSeries(this, collectionId, s, s.uid, null); r = r.copy(added = r.added + 1) }
                    sameSeries(existing, s) -> r = r.copy(same = r.same + 1)
                    else -> { writeSeries(this, collectionId, s, s.uid, existing); r = r.copy(updated = r.updated + 1) }
                }
            }
        }
        r
    }

    /** Every series in [collectionIds], ready to write to a file. */
    suspend fun exportSeries(collectionIds: Iterable<Long>): List<IcsSeries> = withContext(io) {
        collectionIds.flatMap { cid ->
            sql.query("SELECT id FROM item WHERE collection_id = ? AND master_id IS NULL AND deleted = 0 ORDER BY start_local", cid) { it.long(0) }
                .mapNotNull { id -> loadItem(id)?.let { IcsSeries(it, overridesOf(id)) } }
        }
    }

    /** How many series [collectionId] holds. */
    fun seriesCount(collectionId: Long): Int =
        sql.long("SELECT COUNT(*) FROM item WHERE collection_id = ? AND master_id IS NULL AND deleted = 0", collectionId)?.toInt() ?: 0

    // ---- accounts ----

    /** The local account, made the first time it is asked for. */
    fun localAccount(name: String): Long = sql.transaction {
        sql.long("SELECT id FROM account WHERE kind = 'LOCAL' ORDER BY id LIMIT 1")
            ?: sql.insert("INSERT INTO account(kind, label) VALUES('LOCAL', ?)", name)
    }.also { reloadLists() }

    /** Makes the first local calendar when there is none at all, so a new install can save an event at once. */
    fun ensureStarterCalendar(accountName: String, calendarName: String, color: Int): Long? {
        if (sql.long("SELECT COUNT(*) FROM collection") != 0L) return null
        val account = localAccount(accountName)
        return mutate(SETUP, "Add calendar") {
            saveCollection(Collection(accountId = account, source = SourceKind.LOCAL, name = calendarName, color = color))
        }.first
    }

    companion object {
        /**
         * Occurrences listed per series in the index before it is held as one wide row. A series
         * with more (a daily one) is in nearly every window anyway; listing it cost a thousand
         * rows to write at every edit of it and most of the database's size.
         */
        const val MAX_INDEXED = 1000

        /** The most years the index spans before it starts again around today. */
        const val MAX_HORIZON_YEARS = 15L

        /**
         * Whole days first, then by start, longer first, then by title. Written out: built from
         * lambdas it boxed and made a Duration per comparison, most of the time a month took.
         */
        private val VIEW_ORDER = Comparator<Instance> { x, y ->
            var c = x.startDay.compareTo(y.startDay)
            if (c == 0) c = y.allDay.compareTo(x.allDay)
            if (c == 0) c = x.start.compareTo(y.start)
            if (c == 0) c = ((y.end.toEpochMilliseconds() - y.start.toEpochMilliseconds()) / 60_000).compareTo((x.end.toEpochMilliseconds() - x.start.toEpochMilliseconds()) / 60_000)
            if (c == 0) c = x.title.compareTo(y.title)
            c
        }

        /** Index rows per INSERT: six arguments each, under SQLite's old limit of 999. */
        private const val BATCH = 150

        /** The end of a wide row for a series that never ends. */
        private const val FOREVER = Long.MAX_VALUE / 4

        /** The actor of first-run setup and of adding or removing an account: journalled for sources, never undone or shown as history. */
        const val SETUP = "setup"

        /** [com.wasimaster.wmcalendar.engine.Changes.UNDOABLE] as an SQL list; fixed names, no input. */
        private val UNDOABLE_ACTORS = com.wasimaster.wmcalendar.engine.Changes.UNDOABLE.joinToString(",") { "'$it'" }

        /**
         * What every source's push watermark is called, in the meta table or an account's
         * settings ("push_wm", "device_push_wm", "tp_push_wm:…"): the last journal row it pushed.
         * [pruneJournal] keeps what comes after each.
         */
        const val PUSH_MARK = "push_wm"
    }
}
