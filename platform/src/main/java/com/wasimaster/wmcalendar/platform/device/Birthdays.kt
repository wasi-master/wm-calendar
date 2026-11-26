package com.wasimaster.wmcalendar.platform.device

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.Alarm
import com.wasimaster.wmcalendar.engine.AlertOwner
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.engine.ics.IcsSeries
import com.wasimaster.wmsuite.calendar.RRuleCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.toKotlinLocalDate
import java.time.LocalDate
import java.time.MonthDay

/**
 * Birthdays and anniversaries from contacts, as a read-only calendar that repeats yearly.
 * A contact with no birth year still shows; one with a year says so, so the age is known.
 */
object Birthdays {
    fun canRead(context: Context) = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    data class Labels(val calendar: String, val birthday: (String) -> String, val anniversary: (String) -> String, val born: (Int) -> String, val account: String)

    /** A contact date as written in contacts: "1990-05-17", "--05-17", "--0517" (vCard), "19900517", "05/17/1990". */
    fun parse(s: String): Pair<MonthDay, Int?>? {
        val t = s.trim()
        Regex("""^(\d{4})-(\d{1,2})-(\d{1,2})""").find(t)?.let { m -> return md(m.groupValues[2], m.groupValues[3])?.let { it to m.groupValues[1].toInt().takeIf { y -> y > 1800 } } }
        Regex("""^--(\d{1,2})-?(\d{1,2})""").find(t)?.let { m -> return md(m.groupValues[1], m.groupValues[2])?.let { it to null } }
        Regex("""^(\d{4})(\d{2})(\d{2})$""").find(t)?.let { m -> return md(m.groupValues[2], m.groupValues[3])?.let { it to m.groupValues[1].toInt().takeIf { y -> y > 1800 } } }
        // Month first, as US contacts write it; day first when that cannot be a date ("17/05/1990").
        Regex("""^(\d{1,2})/(\d{1,2})/(\d{4})$""").find(t)?.let { m ->
            return (md(m.groupValues[1], m.groupValues[2]) ?: md(m.groupValues[2], m.groupValues[1]))?.let { it to m.groupValues[3].toInt().takeIf { y -> y > 1800 } }
        }
        return null
    }

    private fun md(m: String, d: String) = runCatching { MonthDay.of(m.toInt(), d.toInt()) }.getOrNull()

    /** Makes the Birthdays calendar match contacts. Removes it when [enabled] is false. */
    suspend fun sync(context: Context, store: CalendarStore, enabled: Boolean, labels: Labels) = withContext(Dispatchers.IO) {
        val existing = store.collections.value.firstOrNull { it.source == SourceKind.CONTACTS }
        if (!enabled || !canRead(context)) {
            existing?.let { store.accountStore.remove(it.accountId) }
            return@withContext
        }
        val coll = existing ?: run {
            val account = store.accountStore.ensure(SourceKind.CONTACTS, labels.account, "contacts")
            val id = store.saveCollection(
                Collection(
                    accountId = account, source = SourceKind.CONTACTS, name = labels.calendar, color = 0xFFE67C73.toInt(), readOnly = true,
                    alertOwner = AlertOwner.WM, defaultAllDayAlarms = listOf(-540),
                ),
                actor = CalendarStore.SETUP,
            )
            store.collections.value.first { it.id == id }
        }
        val series = ArrayList<IcsSeries>()
        val cols = arrayOf(
            ContactsContract.Data.LOOKUP_KEY, ContactsContract.Data.DISPLAY_NAME, ContactsContract.CommonDataKinds.Event.START_DATE, ContactsContract.CommonDataKinds.Event.TYPE,
        )
        // A null cursor is a contacts provider that could not be asked, not contacts with no birthdays to clear here.
        (context.contentResolver.query(
            ContactsContract.Data.CONTENT_URI, cols, "${ContactsContract.Data.MIMETYPE} = ?",
            arrayOf(ContactsContract.CommonDataKinds.Event.CONTENT_ITEM_TYPE), null,
        ) ?: return@withContext).use { c ->
            while (c.moveToNext()) {
                val type = c.getInt(3)
                if (type != ContactsContract.CommonDataKinds.Event.TYPE_BIRTHDAY && type != ContactsContract.CommonDataKinds.Event.TYPE_ANNIVERSARY) continue
                val name = c.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                val (md, year) = parse(c.getString(2) ?: continue) ?: continue
                val leap = md.monthValue == 2 && md.dayOfMonth == 29
                val startYear = year ?: 2000
                val date = if (leap && !java.time.Year.isLeap(startYear.toLong())) LocalDate.of(startYear, 2, 28) else md.atYear(startYear)
                val rule = RRuleCodec.parse(if (leap) "FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=-1" else "FREQ=YEARLY")
                val uid = "contact:" + c.getString(0) + ":" + type
                series += IcsSeries(
                    Item(
                        collectionId = 0, uid = uid,
                        title = if (type == ContactsContract.CommonDataKinds.Event.TYPE_BIRTHDAY) labels.birthday(name) else labels.anniversary(name),
                        description = year?.let { labels.born(it) } ?: "",
                        start = TimeSpec.AllDay(date.toKotlinLocalDate()), end = TimeSpec.AllDay(date.plusDays(1).toKotlinLocalDate()), rules = listOf(rule),
                        busy = false, icon = if (type == ContactsContract.CommonDataKinds.Event.TYPE_BIRTHDAY) "🎂" else "💍",
                        alarms = coll.defaultAllDayAlarms.map { Alarm(it) },
                    ),
                )
            }
        }
        store.replaceContents(coll.id, series.distinctBy { it.uid }, "Birthdays changed", actor = "device")
    }
}
