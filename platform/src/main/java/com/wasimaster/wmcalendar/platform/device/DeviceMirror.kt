package com.wasimaster.wmcalendar.platform.device

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.data.SyncRun
import com.wasimaster.wmcalendar.engine.AlertOwner
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.CollectionKeys
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.Route
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.ics.IcsSeries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlin.time.Clock

/**
 * The phone's calendars, mirrored into the store so they search, expand, keep history and
 * remind like any other; and changes made here written back, so Google's sync (or DAVx5, or
 * Samsung's) carries them on. One run: calendars matched, local edits pushed, then each
 * calendar read and only the series that changed rewritten.
 */
class DeviceMirror(private val context: Context, private val store: CalendarStore) {
    private val mutex = Mutex()
    private val cr get() = context.contentResolver

    /** Who rings reminders for newly found phone calendars. */
    @Volatile var defaultOwner: AlertOwner = AlertOwner.SYSTEM

    data class Outcome(val calendars: Int, val pushed: Int, val added: Int, val updated: Int, val removed: Int)

    suspend fun run(): Outcome? = withContext(Dispatchers.IO) {
        if (!DeviceCalendars.canRead(context)) return@withContext null
        mutex.withLock { runLocked() }
    }

    private suspend fun runLocked(): Outcome? {
        val started = Clock.System.now()
        val zone = TimeZone.currentSystemDefault()
        // Unreachable provider: nothing is known, so nothing here is removed.
        val cals = (DeviceCalendars.calendars(cr) ?: return null).filter { it.readable }
        val byRemote = matchCalendars(cals)
        val pushed = if (DeviceCalendars.canWrite(context)) push(zone) else 0
        var added = 0
        var updated = 0
        var removed = 0
        for (cal in cals) {
            val coll = byRemote[cal.id] ?: continue
            if (!coll.syncEnabled) continue
            val accountId = coll.accountId
            val (series, fp) = DeviceCalendars.read(cr, cal.id, cal.ownerAccount, zone)
            val fpKey = "fp:${cal.id}"
            if (store.accountStore.extra(accountId)[fpKey] == fp) continue
            val r = store.replaceContents(coll.id, keepIdentities(coll.id, series), "Phone calendar “${coll.title}” changed", actor = "device")
            added += r.added; updated += r.updated; removed += r.removed
            store.accountStore.setExtra(accountId, mapOf(fpKey to fp))
            store.accountStore.record(SyncRun(accountId, started, true, null, r.added, r.updated, r.removed, (Clock.System.now() - started).inWholeMilliseconds))
        }
        return Outcome(cals.size, pushed, added, updated, removed)
    }

    /**
     * Gives each series read the UID its copy here already has, matched by the provider's id:
     * a sync adapter that rewrites UIDs must not turn one event into a new one here.
     */
    private fun keepIdentities(collectionId: Long, series: List<IcsSeries>): List<IcsSeries> {
        val known = store.itemsWithExtra(collectionId, DeviceCalendars.EXTRA_ID)
        return series.map { s ->
            val mine = s.master.extra[DeviceCalendars.EXTRA_ID]?.let { known[it] }?.let { store.itemNow(it) }?.takeIf { it.masterId == null } ?: return@map s
            val mineOverrides = known.values.mapNotNull { store.itemNow(it) }.filter { it.masterId == mine.id }.associateBy { it.extra[DeviceCalendars.EXTRA_ID] }
            IcsSeries(
                carry(mine, s.master).copy(uid = mine.uid),
                s.overrides.map { o -> (mineOverrides[o.extra[DeviceCalendars.EXTRA_ID]]?.let { carry(it, o) } ?: o).copy(uid = mine.uid) },
            )
        }
    }

    /**
     * The provider's copy of an event, with what the provider cannot hold taken from the copy
     * here: icon, categories, link, colour, alarm levels and reminders from the end.
     */
    private fun carry(mine: Item, incoming: Item): Item {
        fun plain(a: List<com.wasimaster.wmcalendar.engine.Alarm>) = a.filter { it.at == null && !it.fromEnd && it.minutesBefore >= 0 }.map { it.minutesBefore }.toSet()
        val alarms = if (plain(mine.alarms) == plain(incoming.alarms)) mine.alarms else incoming.alarms
        return incoming.copy(
            icon = mine.icon, categories = mine.categories, url = incoming.url.ifEmpty { mine.url },
            color = incoming.color ?: mine.color, alarms = alarms, priority = mine.priority, parentUid = mine.parentUid,
            attendees = incoming.attendees.ifEmpty { mine.attendees },
            extra = mine.extra + incoming.extra,
        )
    }

    /** One account per phone account, one calendar here per provider calendar; duplicates become shadows. */
    private suspend fun matchCalendars(cals: List<DeviceCalendar>): Map<Long, Collection> {
        val mine = store.collections.value.filter { it.source == SourceKind.DEVICE }
        val byRemote = mine.filter { it.remoteId?.toLongOrNull() != null }.associateBy { it.remoteId!!.toLong() }.toMutableMap()
        val writable = DeviceCalendars.canWrite(context)
        for (cal in cals) {
            val key = CollectionKeys.device(cal.accountType, cal.ownerAccount, cal.syncId, cal.calSync1, cal.calName)
            val existing = byRemote[cal.id]
            if (existing == null) {
                val account = store.accountStore.ensure(SourceKind.DEVICE, cal.accountName.ifEmpty { cal.accountType }, cal.accountType)
                val taken = key != null && store.collections.value.any { it.key == key && it.route == Route.ACTIVE }
                val id = store.saveCollection(
                    Collection(
                        accountId = account, source = SourceKind.DEVICE, name = cal.name, color = cal.color or (0xFF shl 24),
                        readOnly = !cal.writable || !writable, visible = cal.visible, key = key, remoteId = cal.id.toString(),
                        route = if (taken) Route.SHADOW else Route.ACTIVE, alertOwner = defaultOwner,
                        isHolidays = key?.contains("#holiday@") == true,
                    ),
                    actor = "device",
                )
                store.collections.value.firstOrNull { it.id == id }?.let { byRemote[cal.id] = it }
            } else {
                val next = existing.copy(name = cal.name, color = cal.color or (0xFF shl 24), readOnly = !cal.writable || !writable, key = key ?: existing.key)
                if (next != existing) store.saveCollection(next, actor = "device")
                store.collections.value.firstOrNull { it.id == existing.id }?.let { byRemote[cal.id] = it }
            }
        }
        // A calendar gone from the phone (account removed) leaves here too.
        val live = cals.map { it.id }.toSet()
        for (c in mine) if (c.remoteId?.toLongOrNull() !in live) {
            store.deleteCollection(c.id, actor = "device")
            byRemote.remove(c.remoteId?.toLongOrNull())
        }
        // Accounts left with no calendars go too.
        val accountIds = store.collections.value.map { it.accountId }.toSet()
        store.accounts.value.filter { it.kind == SourceKind.DEVICE && it.id !in accountIds }.forEach { store.accountStore.remove(it.id) }
        return byRemote
    }

    /** Writes edits made here to the provider: everything in the journal since the last run that the mirror itself did not do. */
    private fun push(zone: TimeZone): Int {
        val since = store.meta(WATERMARK)?.toLongOrNull() ?: store.lastJournalId().also { store.setMeta(WATERMARK, it.toString()) }
        val all = store.journalSince(since)
        if (all.isEmpty()) return 0
        val rows = all.filter { it.actor != "device" }
        if (rows.isEmpty()) {
            store.setMeta(WATERMARK, all.last().id.toString())
            return 0
        }
        val colls = store.collections.value.associateBy { it.id }
        fun deviceCal(collectionId: Long?): Long? = colls[collectionId]?.takeIf { it.source == SourceKind.DEVICE && !it.readOnly }?.remoteId?.toLongOrNull()
        var n = 0
        val last = rows.groupBy { it.itemId }.mapValues { it.value }
        // Series before their changed occurrences, so an occurrence has its series' provider id.
        val order = last.keys.sortedBy { id -> store.itemNow(id)?.masterId?.let { 1 } ?: 0 }
        // The first journal row of each item the provider refused, to be tried again next run.
        var failedFrom: Long? = null
        for (itemId in order) {
            val history = last[itemId]!!
            val first = history.first()
            val current = store.itemNow(itemId)
            val before = first.before
            val oldCal = deviceCal(before?.collectionId)
            val oldId = before?.extra?.get(DeviceCalendars.EXTRA_ID)?.toLongOrNull()
            val newCal = current?.let { deviceCal(it.collectionId) }
            // Still named by the provider row it left. Not so when a run that failed part way wrote its new one.
            val stale = oldId != null && current?.extra?.get(DeviceCalendars.EXTRA_ID) == oldId.toString()
            val ok = runCatching {
                // Left a phone calendar (deleted, or moved to another calendar): gone from the provider.
                if (oldCal != null && oldId != null && (current == null || newCal != oldCal)) {
                    DeviceCalendars.delete(cr, oldId)
                    if (current != null && stale) store.annotate(current.id, mapOf(DeviceCalendars.EXTRA_ID to null))
                    n++
                }
                if (current != null && newCal != null) {
                    val item = if (oldCal != null && newCal != oldCal && stale) current.copy(extra = current.extra - DeviceCalendars.EXTRA_ID) else current
                    val master = item.masterId?.let { mid -> store.itemNow(mid)?.let { m -> m.extra[DeviceCalendars.EXTRA_ID]?.toLongOrNull()?.let { it to m } } }
                    // Its series is not in the provider (its own write failed): this waits for it.
                    if (item.masterId != null && master == null) error("Series ${item.masterId} not written yet")
                    val id = DeviceCalendars.write(cr, item, newCal, zone, master)
                    if (item.extra[DeviceCalendars.EXTRA_ID] != id.toString()) store.annotate(item.id, mapOf(DeviceCalendars.EXTRA_ID to id.toString()))
                    n++
                }
            }.isSuccess
            if (!ok) failedFrom = minOf(failedFrom ?: Long.MAX_VALUE, first.id)
        }
        store.setMeta(WATERMARK, nextWatermark(store, since, all.last().id, failedFrom).toString())
        return n
    }

    companion object {
        private const val WATERMARK = "device_push_wm"
        private const val RETRY = "device_push_retry"

        /** Runs that try again a change the provider refused before it is let go, so one bad event cannot hold back the rest for ever. */
        private const val MAX_TRIES = 3

        /**
         * Where the next push starts: past [end] when everything was written, else just before
         * [failedFrom], the first journal row of a change the provider refused, so it is tried
         * again. The same refusal [MAX_TRIES] runs in a row is let go.
         */
        internal fun nextWatermark(store: CalendarStore, since: Long, end: Long, failedFrom: Long?): Long {
            if (failedFrom == null) {
                store.setMeta(RETRY, null)
                return end
            }
            val (at, tries) = store.meta(RETRY)?.split(':')?.let { it.getOrNull(0)?.toLongOrNull() to (it.getOrNull(1)?.toIntOrNull() ?: 0) } ?: (null to 0)
            val n = if (at == failedFrom) tries + 1 else 1
            if (n >= MAX_TRIES) {
                store.setMeta(RETRY, null)
                return end
            }
            store.setMeta(RETRY, "$failedFrom:$n")
            return maxOf(since, failedFrom - 1)
        }

        /** Whether another app rings the provider's reminders (Google Calendar, Samsung Calendar…). */
        fun otherReminderApps(context: Context): List<String> {
            val intent = Intent("android.intent.action.EVENT_REMINDER", Uri.parse("content://" + CalendarContract.AUTHORITY))
            return context.packageManager.queryBroadcastReceivers(intent, 0).map { it.activityInfo.packageName }
                .filter { it != context.packageName && it != "com.android.providers.calendar" }.distinct()
        }

        /** The item here mirroring provider event [eventId], for "open this event" from other apps. */
        fun itemFor(store: CalendarStore, eventId: Long): Item? =
            // Looked up by the id itself: reading every item of every phone calendar for one took seconds on a big one.
            store.itemsByExtra(store.collections.value.filter { it.source == SourceKind.DEVICE }.map { it.id }, DeviceCalendars.EXTRA_ID, eventId.toString()).firstOrNull()
    }
}
