package com.wasimaster.wmcalendar.platform.device

import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.data.SyncRun
import com.wasimaster.wmcalendar.engine.AlertOwner
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.CollectionType
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.ItemType
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.Status
import com.wasimaster.wmcalendar.engine.Tasks
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.engine.ics.IcsSeries
import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import java.security.MessageDigest
import kotlin.time.Duration
import kotlin.time.Clock
import kotlin.time.Instant

/** Task apps that share their lists through the OpenTasks provider contract. */
enum class TaskApp(val label: String, val authority: String, val pkg: String, val read: String, val write: String) {
    OPENTASKS("OpenTasks", "org.dmfs.tasks", "org.dmfs.tasks", "org.dmfs.permission.READ_TASKS", "org.dmfs.permission.WRITE_TASKS"),
    TASKS_ORG("Tasks.org", "org.tasks.opentasks", "org.tasks", "org.tasks.permission.READ_TASKS", "org.tasks.permission.WRITE_TASKS"),
    ;

    val permissions: Array<String> get() = arrayOf(read, write)

    fun installed(context: Context) = context.packageManager.resolveContentProvider(authority, 0) != null
    fun canRead(context: Context) = context.checkSelfPermission(read) == PackageManager.PERMISSION_GRANTED
    fun canWrite(context: Context) = context.checkSelfPermission(write) == PackageManager.PERMISSION_GRANTED

    companion object {
        fun of(authority: String) = entries.firstOrNull { it.authority == authority }
    }
}

/**
 * The lists of OpenTasks and Tasks.org, mirrored as task lists here, and what is changed here
 * (ticked, renamed, given a date, added, deleted) written back to the app that owns them.
 */
class TaskAppMirror(private val context: Context, private val store: CalendarStore) {
    private val mutex = Mutex()
    private val cr get() = context.contentResolver

    private fun tasksUri(a: TaskApp) = Uri.parse("content://${a.authority}/tasks")
    private fun listsUri(a: TaskApp) = Uri.parse("content://${a.authority}/tasklists")

    data class TaskList(val id: Long, val name: String, val color: Int?, val account: String, val writable: Boolean)

    /** Null when the app could not be asked; an empty answer then would delete every list here. */
    fun lists(a: TaskApp): List<TaskList>? = runCatching {
        cr.query(listsUri(a), arrayOf("_id", "list_name", "list_color", "account_name", "list_access_level"), null, null, null)?.use { c ->
            buildList { while (c.moveToNext()) add(TaskList(c.getLong(0), c.getString(1).orEmpty(), c.intOrNull(2), c.getString(3).orEmpty(), (c.intOrNull(4) ?: 0) !in setOf(1, 100))) }
        }
    }.getOrNull()

    /** Mirrors every connected app in [apps]; drops the lists of apps no longer connected. */
    suspend fun run(apps: Set<TaskApp>) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val started = Clock.System.now()
            // Lists of an app turned off (or uninstalled, or refused) leave with their account.
            for (acct in store.accounts.value.filter { it.kind == SourceKind.TASKS_PROVIDER }) {
                val app = TaskApp.of(acct.baseUrl)
                if (app == null || app !in apps || !app.installed(context) || !app.canRead(context)) store.accountStore.remove(acct.id)
            }
            for (app in apps) {
                if (!app.installed(context) || !app.canRead(context)) continue
                val accountId = store.accountStore.ensure(SourceKind.TASKS_PROVIDER, app.label, app.authority)
                val lists = lists(app) ?: continue
                val colls = match(app, accountId, lists)
                if (app.canWrite(context)) push(app, colls)
                for (l in lists) {
                    val coll = colls[l.id] ?: continue
                    if (!coll.syncEnabled) continue
                    val (series, fp) = read(app, l.id, coll.id)
                    val key = "fp:${l.id}"
                    if (store.accountStore.extra(accountId)[key] == fp) continue
                    val r = store.replaceContents(coll.id, series, "${app.label} list “${coll.title}” changed", actor = "device")
                    store.accountStore.setExtra(accountId, mapOf(key to fp))
                    store.accountStore.record(SyncRun(accountId, started, true, null, r.added, r.updated, r.removed, Duration.between(started, Clock.System.now()).toMillis()))
                }
            }
        }
    }

    /** One collection per list, made on first sight and removed when the list goes. */
    private suspend fun match(app: TaskApp, accountId: Long, lists: List<TaskList>): Map<Long, Collection> {
        val mine = store.collections.value.filter { it.accountId == accountId }
        val out = HashMap<Long, Collection>()
        for (l in lists) {
            val remote = "${app.authority}/${l.id}"
            val existing = mine.firstOrNull { it.remoteId == remote }
            val c = existing?.copy(name = l.name, color = l.color ?: existing.color, readOnly = !l.writable || !app.canWrite(context)) ?: Collection(
                accountId = accountId, source = SourceKind.TASKS_PROVIDER, name = l.name, color = l.color ?: 0xFF2E7D5B.toInt(),
                type = CollectionType.TASKS, readOnly = !l.writable || !app.canWrite(context), key = "tasks:$remote", remoteId = remote,
                // The task app rings its own reminders.
                alertOwner = AlertOwner.NONE, defaultAlarms = emptyList(), defaultAllDayAlarms = emptyList(),
            )
            val id = if (existing == null || existing != c) store.saveCollection(c, actor = "device") else existing.id
            out[l.id] = c.copy(id = id)
        }
        for (gone in mine.filter { m -> lists.none { "${app.authority}/${it.id}" == m.remoteId } }) store.deleteCollection(gone.id, actor = "device")
        return out
    }

    private val projection = arrayOf("_id", "_uid", "title", "description", "status", "completed", "due", "dtstart", "tz", "is_allday", "priority", "percent_complete", "rrule", "parent_id")

    private fun read(app: TaskApp, listId: Long, collectionId: Long): Pair<List<IcsSeries>, String> {
        val md = MessageDigest.getInstance("SHA-256")
        // A null cursor is an app that could not be reached, not a list to empty here.
        val rows = (cr.query(tasksUri(app), projection, "list_id = ? AND _deleted = 0", arrayOf(listId.toString()), "_id")
            ?: error("${app.label} unavailable")).use { c ->
            buildList { while (c.moveToNext()) add(rowOf(c)) }
        }
        val uidById = rows.associate { it.id to it.uid }
        val series = rows.map { r ->
            md.update(r.toString().toByteArray())
            val zone = r.tz?.let { runCatching { TimeZone.of(it) }.getOrNull() }
            fun spec(ms: Long): TimeSpec = if (r.allDay) TimeSpec.AllDay(Instant.ofEpochMilli(ms).atZone(TimeZone.UTC).toLocalDate())
            else TimeSpec.at(Instant.ofEpochMilli(ms).atZone(zone ?: TimeZone.currentSystemDefault()).toLocalDateTime(), zone ?: TimeZone.currentSystemDefault())
            val due = r.due?.let(::spec)
            val start = r.start?.let(::spec) ?: due
            val noDate = start == null
            val s = start ?: TimeSpec.AllDay(LocalDate.now())
            val item = Item(
                collectionId = collectionId, uid = r.uid, type = ItemType.TASK, title = r.title, description = r.description,
                start = s, end = if (s.isAllDay) s.plus(Duration.ofDays(1)) else s.plus(Duration.ofMinutes(30)), due = due,
                rules = r.rrule?.let { runCatching { listOf(RRuleCodec.parse(it)) }.getOrNull() } ?: emptyList(),
                status = when (r.status) { 1 -> Status.IN_PROCESS; 2 -> Status.COMPLETED; 3 -> Status.CANCELLED; else -> Status.NEEDS_ACTION },
                completedAt = r.completed?.let { Instant.ofEpochMilli(it) }, busy = false,
                priority = r.priority ?: 0, percent = r.percent ?: 0, parentUid = r.parent?.let { uidById[it] },
                extra = buildMap { put(ROW, r.id.toString()); if (noDate) put(Tasks.NO_DATE, "1") },
            )
            IcsSeries(item, emptyList())
        }
        return series to md.digest().joinToString("") { "%02x".format(it) }
    }

    private data class Row(
        val id: Long, val uid: String, val title: String, val description: String, val status: Int, val completed: Long?, val due: Long?, val start: Long?,
        val tz: String?, val allDay: Boolean, val priority: Int?, val percent: Int?, val rrule: String?, val parent: Long?,
    )

    private fun rowOf(c: Cursor) = Row(
        c.getLong(0), c.getString(1) ?: "tp:${c.getLong(0)}", c.getString(2).orEmpty(), c.getString(3).orEmpty(), c.intOrNull(4) ?: 0, c.longOrNull(5),
        c.longOrNull(6), c.longOrNull(7), c.getString(8), (c.intOrNull(9) ?: 0) == 1, c.intOrNull(10), c.intOrNull(11), c.getString(12), c.longOrNull(13),
    )

    /** Changes made here since the last run, written to the app's rows. */
    private suspend fun push(app: TaskApp, byList: Map<Long, Collection>) {
        val key = "tp_push_wm:${app.authority}"
        val since = store.meta(key)?.toLongOrNull() ?: store.lastJournalId().also { store.setMeta(key, it.toString()) }
        val rows = store.journalSince(since)
        if (rows.isEmpty()) return
        val listOf = byList.entries.associate { (l, c) -> c.id to l }
        val done = HashSet<Long>()
        for (j in rows.filter { it.actor != "device" && it.actor != "sync" }) {
            val before = j.before
            val now = store.itemNow(j.itemId)
            runCatching {
                if (before != null && before.collectionId in listOf && (now == null || now.collectionId != before.collectionId)) {
                    before.extra[ROW]?.let { cr.delete(Uri.withAppendedPath(tasksUri(app), it), null, null) }
                }
                if (now == null || now.masterId != null || !done.add(now.id)) return@runCatching
                val list = listOf[now.collectionId] ?: return@runCatching
                if (byList[list]?.readOnly == true) return@runCatching
                val v = values(now, list)
                val row = now.extra[ROW]
                if (row != null) cr.update(Uri.withAppendedPath(tasksUri(app), row), v, null, null)
                else cr.insert(tasksUri(app), v)?.lastPathSegment?.let { store.annotate(now.id, mapOf(ROW to it)) }
            }
        }
        store.setMeta(key, rows.last().id.toString())
    }

    private fun values(t: Item, listId: Long) = ContentValues().apply {
        put("list_id", listId)
        put("title", t.title)
        put("description", t.description)
        put("status", when (t.status) { Status.COMPLETED -> 2; Status.IN_PROCESS -> 1; Status.CANCELLED -> 3; else -> 0 })
        if (t.isDone) put("completed", (t.completedAt ?: Clock.System.now()).toEpochMilli()) else putNull("completed")
        put("priority", t.priority)
        put("percent_complete", t.percent)
        val w = Tasks.whenOf(t)
        if (w == null) { putNull("due"); putNull("dtstart"); putNull("tz"); put("is_allday", 0) }
        else {
            put("is_allday", if (w.isAllDay) 1 else 0)
            val zone = (w as? TimeSpec.Zoned)?.zone ?: TimeZone.currentSystemDefault()
            put("due", if (w.isAllDay) w.date.atStartOfDay(TimeZone.UTC).toInstant().toEpochMilli() else w.local.atZone(zone).toInstant().toEpochMilli())
            if (w.isAllDay) putNull("tz") else put("tz", zone.id)
        }
        if (t.rules.isNotEmpty()) put("rrule", RRuleCodec.format(t.rules.first())) else putNull("rrule")
    }

    companion object {
        const val ROW = "tp:id"
    }
}

private fun Cursor.intOrNull(i: Int) = if (isNull(i)) null else getInt(i)
private fun Cursor.longOrNull(i: Int) = if (isNull(i)) null else getLong(i)
