package com.wasimaster.wmcalendar.shared.smart

import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.SkipRule
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.shared.Prefs
import com.wasimaster.wmcalendar.shared.ui.editor.weekendOf
import com.wasimaster.wmsuite.time.atStartOfDay
import com.wasimaster.wmsuite.time.minusYears
import com.wasimaster.wmsuite.time.plusYears
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

/**
 * Working-day rules ("skip holidays", "move to the next working day"), written into each series
 * over the next two years with today's holidays and weekend. The editor runs [applyOne] after
 * saving a series that has one; the services run [applyAll] once a day and after a holiday
 * calendar syncs.
 */
object WorkdayRules {
    suspend fun applyAll(store: CalendarStore, prefs: Prefs, zone: TimeZone) {
        val ids = withContext(IoDispatcher) { store.seriesWithWorkdays() }
        if (ids.isEmpty()) return
        val today = Clock.System.now().toLocalDateTime(zone).date
        val until = today.plusYears(2)
        val holidays = withContext(IoDispatcher) { store.holidayDays(DayRange(today.minusYears(1), until), zone) }
        val weekend = weekendOf(prefs)
        for (id in ids) {
            val rule = SkipRule.decode(store.itemNow(id)?.extra?.get(SkipRule.KEY)) ?: continue
            runCatching {
                store.applyWorkdays(id, { d -> (rule.holidays && d in holidays) || (rule.weekends && d.dayOfWeek in weekend) }, until.atStartOfDay(), actor = "workdays")
            }
        }
    }

    /** The rule for one series right after it is saved. */
    suspend fun applyOne(store: CalendarStore, prefs: Prefs, masterId: Long, zone: TimeZone) {
        val today = Clock.System.now().toLocalDateTime(zone).date
        val until = today.plusYears(2)
        val rule = SkipRule.decode(withContext(IoDispatcher) { store.itemNow(masterId) }?.extra?.get(SkipRule.KEY))
        val holidays = if (rule?.holidays == true) withContext(IoDispatcher) { store.holidayDays(DayRange(today.minusYears(1), until), zone) } else emptySet()
        val weekend = weekendOf(prefs)
        store.applyWorkdays(masterId, { d -> rule != null && ((rule.holidays && d in holidays) || (rule.weekends && d.dayOfWeek in weekend)) }, until.atStartOfDay(), actor = "workdays")
    }
}
