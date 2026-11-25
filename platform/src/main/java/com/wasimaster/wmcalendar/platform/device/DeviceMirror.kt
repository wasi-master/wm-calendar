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
import java.time.Instant
import java.time.ZoneId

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
        val started = Instant.now()
        val zone = ZoneId.systemDefault()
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
            store.accountStore.record(SyncRun(accountId, started, true, null, r.added, r.updated, r.removed, java.time.Duration.between(started, Instant.now()).toMillis()))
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
    private fun push(zone: ZoneId): Int {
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
        for (itemId in order) {
            val history = last[itemId]!!
            val first = history.first()
            val current = store.itemNow(itemId)
            val before = first.before
            val oldCal = deviceCal(before?.collectionId)
            val oldId = before?.extra?.get(DeviceCalendars.EXTRA_ID)?.toLongOrNull()
            val newCal = current?.let { deviceCal(it.collectionId) }
            runCatching {
                // Left a phone calendar (deleted, or moved to another calendar): gone from the provider.
                if (oldCal != null && oldId != null && (current == null || newCal != oldCal)) {
                    DeviceCalendars.delete(cr, oldId)
                    if (current != null) store.annotate(current.id, mapOf(DeviceCalendars.EXTRA_ID to null))
                    n++
                }
                if (current != null && newCal != null) {
                    val item = if (oldCal != null && newCal != oldCal) current.copy(extra = current.extra - DeviceCalendars.EXTRA_ID) else current
                    val master = item.masterId?.let { mid -> store.itemNow(mid)?.let { m -> m.extra[DeviceCalendars.EXTRA_ID]?.toLongOrNull()?.let { it to m } } }
                    if (item.masterId != null && master == null) return@runCatching
                    val id = DeviceCalendars.write(cr, item, newCal, zone, master)
                    if (item.extra[DeviceCalendars.EXTRA_ID] != id.toString()) store.annotate(item.id, mapOf(DeviceCalendars.EXTRA_ID to id.toString()))
                    n++
                }
            }
        }
        store.setMeta(WATERMARK, all.last().id.toString())
        return n
    }

    companion object {
        private const val WATERMARK = "device_push_wm"

        /** Whether another app rings the provider's reminders (Google Calendar, Samsung Calendar…). */
        fun otherReminderApps(context: Context): List<String> {
            val intent = Intent("android.intent.action.EVENT_REMINDER", Uri.parse("content://" + CalendarContract.AUTHORITY))
            return context.packageManager.queryBroadcastReceivers(intent, 0).map { it.activityInfo.packageName }
                .filter { it != context.packageName && it != "com.android.providers.calendar" }.distinct()
        }

        /** The item here mirroring provider event [eventId], for "open this event" from other apps. */
        fun itemFor(store: CalendarStore, eventId: Long): Item? = store.collections.value.filter { it.source == SourceKind.DEVICE }
            .firstNotNullOfOrNull { c -> store.itemsWithExtra(c.id, DeviceCalendars.EXTRA_ID)[eventId.toString()] }?.let { store.itemNow(it) }
    }
}
