package com.wasimaster.wmcalendar.shared.ui.calendar

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wasimaster.wmcalendar.engine.Changes
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Insights
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.Ripple
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.engine.platform.ReentrantLock
import com.wasimaster.wmcalendar.engine.platform.withLock
import com.wasimaster.wmcalendar.shared.EditorTarget
import com.wasimaster.wmcalendar.shared.Looks
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.weather.Weather
import com.wasimaster.wmcalendar.shared.ui.common.onSecondaryClick
import com.wasimaster.wmcalendar.shared.ui.common.wheelSteps
import com.wasimaster.wmcalendar.shared.ui.common.words
import com.wasimaster.wmcalendar.shared.ui.grids.ChipStyle
import com.wasimaster.wmcalendar.shared.ui.grids.DayMarks
import com.wasimaster.wmcalendar.shared.ui.grids.GhostBlock
import com.wasimaster.wmcalendar.shared.ui.grids.GridStyle
import com.wasimaster.wmcalendar.shared.ui.grids.LocalMorph
import com.wasimaster.wmcalendar.shared.ui.grids.LocalTodayPulse
import com.wasimaster.wmcalendar.shared.ui.grids.MonthPage
import com.wasimaster.wmcalendar.shared.ui.grids.MorphItem
import com.wasimaster.wmcalendar.shared.ui.grids.MorphSource
import com.wasimaster.wmcalendar.shared.ui.grids.SecondZone
import com.wasimaster.wmcalendar.shared.ui.grids.TimeGrid
import com.wasimaster.wmcalendar.shared.ui.grids.TimeGridState
import com.wasimaster.wmcalendar.shared.ui.grids.WeekNumbers
import com.wasimaster.wmcalendar.shared.ui.grids.WeekSpanLayout
import com.wasimaster.wmcalendar.shared.ui.grids.WeekdayHeader
import com.wasimaster.wmcalendar.shared.ui.grids.chipPaint
import com.wasimaster.wmcalendar.shared.ui.grids.chipTitle
import com.wasimaster.wmcalendar.shared.ui.grids.clock
import com.wasimaster.wmcalendar.shared.ui.grids.daysWithin
import com.wasimaster.wmcalendar.shared.ui.grids.monthWeeks
import com.wasimaster.wmcalendar.shared.ui.grids.morphKey
import com.wasimaster.wmcalendar.shared.ui.grids.rememberFastText
import com.wasimaster.wmcalendar.shared.ui.grids.rememberLastingMeasurer
import com.wasimaster.wmcalendar.shared.ui.kit.LocalCalendarColors
import com.wasimaster.wmcalendar.shared.ui.kit.LocalMotion
import com.wasimaster.wmcalendar.shared.ui.kit.pressDip
import com.wasimaster.wmcalendar.shared.ui.kit.rememberHaptics
import com.wasimaster.wmkeyboard.core.tools.AltCalendar
import com.wasimaster.wmkeyboard.core.tools.AltCalendars
import com.wasimaster.wmkeyboard.core.tools.MoonPhase
import com.wasimaster.wmsuite.platform.dayName
import com.wasimaster.wmsuite.platform.monthName
import com.wasimaster.wmsuite.time.atDay
import com.wasimaster.wmsuite.time.atStartOfDay
import com.wasimaster.wmsuite.time.atZone
import com.wasimaster.wmsuite.time.between
import com.wasimaster.wmsuite.time.isZero
import com.wasimaster.wmsuite.time.minusDays
import com.wasimaster.wmsuite.time.minusWeeks
import com.wasimaster.wmsuite.time.ofMinutes
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.plusMinutes
import com.wasimaster.wmsuite.time.plusMonths
import com.wasimaster.wmsuite.time.toDays
import com.wasimaster.wmsuite.time.toEpochDay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.yearMonth
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

private const val MONTH_PAGES = 12 * 400
private const val MONTH_CENTER = 12 * 200

/** A day's extra marks from settings: a second calendar's number, the moon on its main phases, the weather, and holidays. */
@Composable
internal fun rememberMarks(range: DayRange): (LocalDate) -> DayMarks? {
    val host = rememberCal()
    val p = host.prefs
    val alt = AltCalendar.fromId(p[S.altCalendar])
    val adjust = p[S.hijriAdjust]
    val moon = p[S.moon]
    val zone = host.zone
    val holidaysOn = p[S.holidayDots]
    val weatherOn = p[S.weather]
    val fahrenheit = p[S.weatherUnit] == "F"
    val forecast by Weather.days.collectAsState()
    val calendars = host.store.collections.collectAsState().value
    val holidays by produceState(emptySet<LocalDate>(), range, zone, holidaysOn, calendars) {
        value = if (!holidaysOn) emptySet() else withContext(IoDispatcher) { runCatching { host.store.holidayDays(range, zone) }.getOrDefault(emptySet()) }
    }
    return remember(range, alt, adjust, moon, zone, holidays, forecast, weatherOn, fahrenheit) {
        val phases: Map<LocalDate, Int> = if (!moon) emptyMap() else {
            val mid = range.first.plusDays(range.days / 2L).atStartOfDayIn(zone).toEpochMilliseconds()
            MoonPhase.quarters(mid, past = 3, coming = 6).associate { Instant.fromEpochMilliseconds(it.atMillis).toLocalDateTime(zone).date to it.phaseIndex }
        }
        val weather = if (weatherOn) forecast else emptyMap()
        if (alt == AltCalendar.NONE && phases.isEmpty() && weather.isEmpty() && holidays.isEmpty()) { _ -> null } else { d ->
            DayMarks(
                alt = if (alt.hasDayLabel) AltCalendars.dayLabel(alt, d.year, d.month.number, d.day, adjust) else null,
                moonPhase = phases[d],
                weather = weather[d]?.let { it.icon + Weather.temp(it.max, fahrenheit) },
                holiday = d in holidays,
            )
        }
    }
}

/** What a screen reader reads for a day: its date, whether it is today, and what is on. */
@Composable
internal fun rememberDescribe(): (LocalDate, List<Instance>) -> String {
    val host = rememberCal()
    val full = host.prefs[S.describeFull]
    val use24 = Looks.use24h(host.prefs)
    val today = host.today
    return remember(full, use24, today) {
        { d, list ->
            val name = longDate(d) + if (d == today) ", today" else ""
            if (list.isEmpty()) "$name, no events"
            else {
                val head = "$name, ${list.size} events"
                if (!full) head else head + ". " + list.joinToString(". ") { i ->
                    (if (i.allDay) "All day" else clock(i.startLocal.hour * 60 + i.startLocal.minute, use24)) + ", " + i.title
                }
            }
        }
    }
}

/** "9 AM, Standup": an event as a screen reader names it in a day's list of actions. */
@Composable
internal fun rememberDescribeEvent(): (Instance) -> String {
    val host = rememberCal()
    val use24 = Looks.use24h(host.prefs)
    return remember(use24) {
        { i -> (if (i.allDay) "All day" else clock(i.startLocal.hour * 60 + i.startLocal.minute, use24)) + ", " + i.title.ifBlank { "(No title)" } }
    }
}

@Composable
internal fun MonthView(
    selected: LocalDate,
    style: GridStyle,
    onMonth: (YearMonth) -> Unit,
    onSelect: (LocalDate) -> Unit,
    onOpenDay: (LocalDate) -> Unit,
    onNew: (LocalDate) -> Unit,
    onOpen: (Instance) -> Unit,
) {
    val host = rememberCal()
    val p = host.prefs
    val motion = LocalMotion.current
    val haptics = rememberHaptics()
    // Saved with the pager's page: back from another screen, the page restored must still mean the same month.
    val baseText = rememberSaveable { selected.yearMonth.atDay(1).toString() }
    val base = remember(baseText) { LocalDate.parse(baseText).yearMonth }
    val pager = rememberPagerState(initialPage = MONTH_CENTER) { MONTH_PAGES }
    val scope = rememberCoroutineScope()
    fun monthAt(page: Int): YearMonth = base.atDay(1).plusMonths(page - MONTH_CENTER).yearMonth
    LaunchedEffect(pager) {
        // A tick for each page turned, not for the page the view opens on.
        var first = true
        snapshotFlow { pager.currentPage }.collect {
            onMonth(monthAt(it))
            if (!first) haptics.page()
            first = false
        }
    }
    // Today, from anywhere: back to this month.
    // Only jumps asked for while this month is shown: coming back to it, or switching to it, must not replay an old one.
    var seenSignal by rememberSaveable { mutableIntStateOf(TodaySignal.serial) }
    LaunchedEffect(TodaySignal.serial) {
        if (TodaySignal.serial == seenSignal) return@LaunchedEffect
        seenSignal = TodaySignal.serial
        if (TodaySignal.serial == 0) return@LaunchedEffect
        val t = (TodaySignal.target ?: host.today).yearMonth
        val target = MONTH_CENTER + (t.year - base.year) * 12 + t.month.number - base.month.number
        if (abs(target - pager.currentPage) <= 2) pager.animateScrollToPage(target, animationSpec = motion.glide()) else pager.scrollToPage(target)
    }
    val describe = rememberDescribe()
    val measurer = rememberLastingMeasurer("month", 2048)
    // The months either side are composed a moment after this one shows, not in the same frame:
    // opening the month (and the morph into it) costs one page, and a swipe still finds its neighbour ready.
    var ahead by remember { mutableIntStateOf(0) }
    // Set once the view has arrived: only months reached by a page turn after that settle their events in.
    val arrived = remember { booleanArrayOf(false) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(650)
        arrived[0] = true
        ahead = 1
    }
    val opensDay = p[S.monthTap] == "open_day"
    val page: @Composable (Int) -> Unit = { index ->
        val month = monthAt(index)
        Column(Modifier.fillMaxSize()) {
            // The weekday names ride with the page, as Google Calendar's do when a month is turned.
            WeekdayHeader(
                style.firstDay, style.weekend, gutter = style.weekNumbers != WeekNumbers.NONE,
                highlight = if (month == host.today.yearMonth) host.today.dayOfWeek else null,
            )
            val weeks = monthWeeks(month, style.firstDay, p[S.sixWeeks])
            val range = DayRange(weeks.first(), weeks.last().plusDays(6))
            val past = LocalPast.current
            val list by remember(range, host.zone, past) { instancesOf(host, range, past) }.collectAsState(initial = remember(range, host.zone, past) { peekInstances(host, range, past) ?: emptyList() })
            val marks = rememberMarks(range)
            val menu = LocalCalendarMenu.current
            MonthPage(
                onSecondary = menu?.let { m -> { i: Instance?, d: LocalDate -> m(i, nextSlot(d, host.now)) } },
                month = month,
                instances = list,
                today = host.today,
                // A click opens the day, so there is no selection to mark, as in Google Calendar.
                selected = if (opensDay) null else selected,
                style = style,
                marks = marks,
                describeDay = describe,
                onDayTap = { d ->
                    haptics.click()
                    // One click opens the day, as in Google Calendar, unless the setting asks for select-then-open.
                    val opens = p[S.monthTap] == "open_day" || d == selected
                    onSelect(d)
                    if (opens) onOpenDay(d)
                    else if (d.yearMonth != month) scope.launch { pager.animateScrollToPage(index + if (d < month.atDay(1)) -1 else 1, animationSpec = motion.glide()) }
                },
                onDayDoubleTap = { d ->
                    when (p[S.monthDouble]) {
                        "open_day" -> onOpenDay(d)
                        "new_event" -> onNew(d)
                    }
                },
                onDayLongPress = { d ->
                    haptics.lift()
                    when (p[S.monthLong]) {
                        "open_day" -> onOpenDay(d)
                        "new_event" -> onNew(d)
                    }
                },
                onInstanceTap = { haptics.click(); onOpen(it) },
                modifier = Modifier.fillMaxSize(),
                fixedSixWeeks = p[S.sixWeeks],
                sharedMeasurer = measurer,
                chipsOpenDay = opensDay,
                // "+N" opens the day, where every event folded into it can be reached, whichever way a click on a day is set.
                onMoreTap = { d -> haptics.click(); onSelect(d); onOpenDay(d) },
                isCurrent = { index == pager.currentPage },
                mayAnimateArrival = { arrived[0] },
            )
        }
    }
    // The wheel turns the months, one a notch, whichever way the pages run.
    val wheel = Modifier.fillMaxSize().wheelSteps { dir ->
        scope.launch { pager.animateScrollToPage((pager.currentPage + dir).coerceIn(0, MONTH_PAGES - 1), animationSpec = motion.glide()) }
    }
    if (p[S.monthSwipe] == "vertical") {
        VerticalPager(pager, wheel, beyondViewportPageCount = ahead) { page(it) }
    } else {
        // The month either side comes in dimmed and brightens as it settles: the page in view stands forward.
        HorizontalPager(pager, wheel, beyondViewportPageCount = ahead) { index ->
            Box(Modifier.fillMaxSize().graphicsLayer {
                if (motion.still) return@graphicsLayer
                val off = abs((pager.currentPage - index) + pager.currentPageOffsetFraction).coerceIn(0f, 1f)
                alpha = 1f - 0.4f * off
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }) { page(index) }
        }
    }
}

/** A change made by dragging, waiting to know which occurrences of a series it is for. */
private data class PendingChange(val instance: Instance, val edited: Item)

@Composable
internal fun TimeView(state: TimeGridState, style: GridStyle, onOpen: (Instance) -> Unit, onEdit: (EditorTarget) -> Unit, onHeader: (LocalDate) -> Unit) {
    val host = rememberCal()
    val p = host.prefs
    val scope = rememberCoroutineScope()
    var window by remember { mutableStateOf(state.visible) }
    val past = LocalPast.current
    // Drawn from the last loads in the first frame, if they cover the days: a switch here flies at once.
    var list by remember { mutableStateOf(peekInstances(host, state.visible, past) ?: emptyList()) }
    // The loaded window moves in whole weeks, so paging within it reloads nothing.
    LaunchedEffect(state, style.firstDay) {
        snapshotFlow {
            val v = state.visible
            val a = WeekSpanLayout.weekStart(v.first.minusDays(10), style.firstDay)
            val b = WeekSpanLayout.weekStart(v.last.plusDays(10), style.firstDay).plusDays(6)
            DayRange(a, b)
        }.distinctUntilChanged().collect { window = it }
    }
    LaunchedEffect(window, host.zone, past) { instancesOf(host, window, past).collect { list = it } }
    var pending by remember { mutableStateOf<PendingChange?>(null) }
    val marks = rememberMarks(window)
    // The day and the events a clicked "+N" stands for.
    var more by remember { mutableStateOf<Pair<LocalDate, List<Instance>>?>(null) }
    // The second zone from settings, beside the hours; none when it is the zone the calendar is shown in.
    val zoneId = p[S.secondZone]
    val secondZone = remember(zoneId, host.zone) {
        zoneId.takeIf { it.isNotEmpty() }
            ?.let { runCatching { TimeZone.of(it) }.getOrNull() }
            ?.takeIf { it.id != host.zone.id }
            ?.let { z -> SecondZone(z.id.substringAfterLast('/').replace('_', ' '), z, host.zone) }
    }

    var rippleOffer by remember { mutableStateOf<Pair<List<Instance>, Duration>?>(null) }
    fun rippleLabel(n: Int) = if (n == 1) "Move 1 event along" else "Move $n events along"
    fun apply(change: PendingChange, scope_: EditScope) {
        val after = rippleOffer
        rippleOffer = null
        scope.launch {
            // Refused (the event removed by a sync mid-drag, a full disk): said, not a crash from a scope with no handler.
            val token = try {
                host.store.edit(change.instance.masterId, change.instance.key.occurrence, change.edited, scope_)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                host.say(e.words())
                return@launch
            }
            if (after == null || after.second.isZero) host.offerUndo(token)
            else host.offer("${after.first.size} more right after it", "Move them too") {
                host.store.shiftAll(after.first.map { it.masterId to it.key.occurrence }, after.second, rippleLabel(after.first.size))
            }
        }
    }

    fun propose(i: Instance, edited: (Item) -> Item) {
        scope.launch {
            val item = host.store.item(i.itemId) ?: return@launch
            val master = host.store.item(i.masterId) ?: return@launch
            // The editor works on the occurrence: the item's fields at this occurrence's times.
            val occStart = if (item.isOverride) item.start else master.start.withLocal(i.key.occurrence)
            val base = if (item.isOverride) item else master.copy(start = occStart, end = endAfter(occStart, master.duration, master.end))
            val change = PendingChange(i, edited(base))
            if (master.isRecurring) pending = change else apply(change, EditScope.ALL)
        }
    }

    // Where events stood before something else moved them, for a day afterwards.
    val changed = host.store.changes.collectAsState().value
    val ghostsOn = p[S.ghosts]
    val ghosts by produceState(emptyList<GhostBlock>(), changed, host.zone, ghostsOn, past) {
        value = if (!ghostsOn || past != null) emptyList() else withContext(IoDispatcher) { runCatching { ghostsOf(host) }.getOrDefault(emptyList()) }
    }
    // The usual week, learned from the weeks before this one.
    val usualOn = p[S.usualWeek]
    val usualWeeks = p[S.usualWeeks]
    val usual by produceState<List<FloatArray>?>(null, usualOn, usualWeeks, host.today) {
        value = if (!usualOn) null else withContext(IoDispatcher) { runCatching { usualWeek(host, usualWeeks) }.getOrNull() }
    }

    /** The events right after [i] on its day, before it moved: the ones a ripple carries. */
    fun runAfter(i: Instance): List<Instance> {
        if (i.allDay) return emptyList()
        val mine = host.store.senderPolicy.mine
        return Ripple.chain(list.filter { it.startDay == i.startDay }, i, Duration.ofMinutes(p[S.rippleGap].toLong())) { Ripple.ownAndWritable(it, mine) }
    }

    /** Moves [i] and the run after it by the same amount, as one change. */
    fun ripple(i: Instance, day: LocalDate, startMin: Int, chain: List<Instance>) {
        val by = Duration.between(i.startLocal, day.atStartOfDay().plusMinutes(startMin.toLong()))
        scope.launch {
            try {
                host.store.shiftAll((listOf(i) + chain).map { it.masterId to it.key.occurrence }, by, rippleLabel(chain.size + 1))?.let { host.offerUndo(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                host.say(e.words())
            }
        }
    }

    TimeGrid(
        ghosts = ghosts,
        usual = usual,
        onShiftMove = { i, day, startMin, toAllDay ->
            val chain = runAfter(i)
            if (toAllDay || i.allDay || chain.isEmpty() || past != null) return@TimeGrid
            ripple(i, day, startMin, chain)
        },
        onSecondary = LocalCalendarMenu.current,
        state = state,
        instances = list,
        today = host.today,
        now = host.now,
        style = style,
        marks = marks,
        onEventTap = onOpen,
        onSlotTap = { },
        onCreate = { day, s, e, allDay ->
            if (past == null) onEdit(EditorTarget.New(day.atStartOfDay().plusMinutes(s.toLong()), day.atStartOfDay().plusMinutes(e.toLong()), allDay))
        },
        onCopy = { i, day, startMin, toAllDay -> if (past == null) copyTo(host, i, day, startMin, toAllDay) },
        onMove = { i, day, startMin, toAllDay ->
            if (p[S.dragCopies]) {
                copyTo(host, i, day, startMin, toAllDay)
                return@TimeGrid
            }
            val chain = if (toAllDay || i.allDay) emptyList() else runAfter(i)
            if (chain.isNotEmpty() && p[S.rippleAuto]) {
                ripple(i, day, startMin, chain)
                return@TimeGrid
            }
            if (chain.isNotEmpty() && p[S.rippleAsk]) {
                // Offered once the move is made: the run follows by the same amount.
                rippleOffer = chain to Duration.between(i.startLocal, day.atStartOfDay().plusMinutes(startMin.toLong()))
            }
            propose(i) { item ->
                if (toAllDay) {
                    val length = if (item.isAllDay) Duration.between(item.start.local, item.end.local).toDays() else 1L
                    item.copy(start = TimeSpec.AllDay(day), end = TimeSpec.AllDay(day.plusDays(maxOf(1L, length))))
                } else {
                    val newStart = day.atStartOfDay().plusMinutes(startMin.toLong())
                    val length = if (item.isAllDay) Duration.ofMinutes(p[S.defaultLength].toLong()) else item.duration
                    val start = if (item.isAllDay) TimeSpec.Zoned(newStart, host.zone) else item.start.withLocal(toSeriesWall(item.start, newStart, host.zone))
                    item.copy(start = start, end = if (item.isAllDay) start.plus(length) else endAfter(start, length, item.end))
                }
            }
        },
        onResize = { i, day, endMin ->
            propose(i) { item ->
                // In the end's own clock: a flight that lands in another zone must not end at that wall time in the zone it left from.
                val end = toSeriesWall(item.end, day.atStartOfDay().plusMinutes(endMin.toLong()), host.zone)
                item.copy(end = item.end.withLocal(end))
            }
        },
        onDayHeaderTap = onHeader,
        dragLocked = p[S.dragLock] || past != null,
        defaultLength = p[S.defaultLength],
        tapEmptyCreates = p[S.tapEmpty] == "new_event",
        secondZone = secondZone,
        onMoreTap = { d, hidden -> more = d to hidden },
        describeDay = rememberDescribe(),
        describeEvent = rememberDescribeEvent(),
        modifier = Modifier.fillMaxSize(),
    )
    more?.let { (d, hidden) -> MoreDialog(d, hidden, style, onOpen = onOpen, onDismiss = { more = null }) }
    pending?.let { change ->
        ScopeChooser(
            masterId = change.instance.masterId,
            occurrence = change.instance.key.occurrence,
            edited = change.edited,
            deleting = false,
            onPick = { s ->
                pending = null
                apply(change, s)
            },
            onCancel = {
                pending = null
                rippleOffer = null
            },
        )
    }
}

/** The events a "+N" stands for, as the schedule draws them: a click on one opens it. */
@Composable
private fun MoreDialog(day: LocalDate, list: List<Instance>, style: GridStyle, onOpen: (Instance) -> Unit, onDismiss: () -> Unit) {
    val host = rememberCal()
    val use24 = Looks.use24h(host.prefs)
    val sorted = remember(list) { list.distinctBy { it.key }.sortedWith(compareBy({ !it.allDay }, { it.startLocal }, { it.title })) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(longDate(day)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp).widthIn(min = 280.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(sorted, key = { it.key.toString() }) { i ->
                    AgendaRow(i, day, use24, host.prefs[S.agendaLocation], style, onOpen = {
                        onDismiss()
                        onOpen(it)
                    })
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** A wall time seen in [viewZone] as the same instant in the clock [spec] is kept in. */
internal fun toSeriesWall(spec: TimeSpec, local: LocalDateTime, viewZone: TimeZone): LocalDateTime =
    if (spec is TimeSpec.Zoned && spec.zone != viewZone) local.atZone(viewZone).withZoneSameInstant(spec.zone).toLocalDateTime() else local

/**
 * An end [length] after [start], kept in the clock [end] was in: a flight moved or resized still
 * lands in its own zone. Lengths across two zones are real time, as [Item.duration] gives them.
 */
internal fun endAfter(start: TimeSpec, length: Duration, end: TimeSpec): TimeSpec =
    if (start is TimeSpec.Zoned && end is TimeSpec.Zoned && start.zone != end.zone) {
        TimeSpec.Zoned((start.instant(start.zone) + length).toLocalDateTime(end.zone), end.zone)
    } else start.plus(length)

/** A month heading ([items] null) or a day and what is on it. */
private class AgendaEntry(val month: YearMonth, val day: LocalDate, val items: List<Instance>?)

/** The schedule: day by day, from a little before [anchor] to months ahead. */
@Composable
internal fun AgendaView(anchor: LocalDate, onOpen: (Instance) -> Unit, onVisibleMonth: (YearMonth) -> Unit) {
    val host = rememberCal()
    val p = host.prefs
    val use24 = Looks.use24h(p)
    // A short first load, so the schedule is there quickly (and can answer a morph); then the months around it.
    var range by remember { mutableStateOf(DayRange(anchor.minusDays(3), anchor.plusDays(45))) }
    val past = LocalPast.current
    // Which range the rows now in view were loaded for: the range is only grown again once they have caught up with it.
    var loadedFor by remember { mutableStateOf<DayRange?>(null) }
    val list by remember(range, host.zone, past) { instancesOf(host, range, past).onEach { loadedFor = range } }.collectAsState(initial = remember(range, host.zone, past) { peekInstances(host, range, past) })
    val showEmpty = p[S.agendaEmpty]
    val days = remember(list, showEmpty, host.today) {
        val byDay = HashMap<LocalDate, MutableList<Instance>>()
        list.orEmpty().forEach { i -> daysWithin(i, range.first, range.last)?.forEach { d -> byDay.getOrPut(d) { ArrayList() } += i } }
        if (showEmpty) range.forEach { byDay.getOrPut(it) { ArrayList() } }
        // Today always has a row, so there is somewhere to say where now is.
        if (list != null && host.today in range) byDay.getOrPut(host.today) { ArrayList() }
        byDay.keys.sorted().map { it to byDay.getValue(it).toList() }
    }
    // The rows as the list shows them: a heading where a month starts, then its days.
    val rows = remember(days) {
        val out = ArrayList<AgendaEntry>()
        var month: YearMonth? = null
        for ((d, items) in days) {
            val m = d.yearMonth
            if (m != month) {
                out += AgendaEntry(m, d, null)
                month = m
            }
            out += AgendaEntry(m, d, items)
        }
        out
    }
    val listState = rememberLazyListState()
    // Set once the list stands at its day: before that its cards are not where they will stay, so it tells the morph nothing.
    val anchored = remember { booleanArrayOf(false) }
    // Once, when the events have loaded: today's row exists before then and would land too early.
    LaunchedEffect(list != null) {
        if (list == null) return@LaunchedEffect
        val i = rows.indexOfFirst { it.items != null && it.day >= anchor }
        // Land on the month heading when the day is the first of its month in the list.
        val at = if (i > 0 && rows[i - 1].items == null) i - 1 else i
        if (at > 0) listState.scrollToItem(at)
        withFrameNanos { }
        anchored[0] = true
        // The rest of the range once the schedule has arrived (and any morph into it has landed); rows keep their place by key.
        kotlinx.coroutines.delay(700)
        if (range.first > anchor.minusDays(14)) range = DayRange(anchor.minusDays(14), maxOf(range.last, anchor.plusDays(120)))
    }
    LaunchedEffect(listState, rows) {
        snapshotFlow { listState.firstVisibleItemIndex }.collect { idx -> rows.getOrNull(idx)?.let { onVisibleMonth(it.month) } }
    }
    // Further ahead only when a scroll nears the end, and once per load: a schedule with few events
    // would otherwise grow its range and load again without end.
    val rowsNow by rememberUpdatedState(rows)
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex }.collect { idx ->
            val rs = rowsNow
            if (idx > rs.size - 15 && rs.isNotEmpty() && loadedFor == range) range = DayRange(range.first, range.last.plusDays(90))
        }
    }
    if (list != null && days.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No events", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val cal = LocalCalendarColors.current
    val style = Looks.grid(p)
    val now = host.now
    // The cards in view and where they sit, for the morph: references only, read when the view changes.
    val placedCards = remember { HashMap<String, Pair<LayoutCoordinates, MorphItem>>() }
    val registry = LocalMorph.current
    val cardCorner = with(LocalDensity.current) { 8.dp.toPx() }
    val cardProvider = remember(registry) {
        {
            val out = LinkedHashMap<String, MorphItem>()
            if (registry != null && anchored[0]) {
                // Top to bottom, so a series' first card in view is the one that flies.
                placedCards.entries.mapNotNull { (k, v) ->
                    val sz = v.first.size
                    registry.toContainer(v.first, Rect(0f, 0f, sz.width.toFloat(), sz.height.toFloat()))?.let { Triple(k.substringBefore('#'), it, v.second) }
                }
                    .filter { registry.onScreen(it.second) }
                    .sortedBy { it.second.top }
                    .forEach { (k, r, item) -> if (k !in out) out[k] = item.copy(rect = r, corner = cardCorner) }
            }
            out as Map<String, MorphItem>
        }
    }
    MorphSource(true, cardProvider)
    val pulse = LocalTodayPulse.current
    // Centred in a wide window, at a width a line of text reads well at.
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(Modifier.widthIn(max = 880.dp).fillMaxSize(), state = listState) {
            for (row in rows) {
                val d = row.day
                val items = row.items
                if (items == null) {
                    item(key = "m${row.month}", contentType = "month") {
                        Text(
                            monthTitle(row.month, host.today),
                            Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 22.dp, bottom = 4.dp),
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        )
                    }
                    continue
                }
                item(key = "d$d", contentType = "day") {
                    // A day that gains or loses events moves its neighbours along rather than jumping.
                    Row(Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null).fillMaxWidth().padding(start = 8.dp, end = 12.dp, top = 10.dp, bottom = 2.dp), verticalAlignment = Alignment.Top) {
                        val isToday = d == host.today
                        Column(Modifier.width(52.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(dayName(d.dayOfWeek, short = true), style = MaterialTheme.typography.labelSmall, fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium, color = if (isToday) cal.today else MaterialTheme.colorScheme.onSurfaceVariant)
                            Box(
                                Modifier.padding(top = 2.dp).size(34.dp)
                                    .then(if (isToday && pulse != null) Modifier.drawBehind {
                                        // Today's ripple, read in draw only.
                                        val v = pulse.value
                                        if (v > 0f && v < 1f) for (ring in 0..1) {
                                            val e = ((v - ring * 0.22f) / 0.78f).coerceIn(0f, 1f)
                                            if (e <= 0f || e >= 1f) continue
                                            drawCircle(cal.today.copy(alpha = (1f - e) * 0.8f), size.minDimension / 2f * (1f + 0.9f * FastOutSlowInEasing.transform(e)), style = Stroke(2.dp.toPx() * (1f - e * 0.5f)))
                                        }
                                    } else Modifier)
                                    .clip(CircleShape).background(if (isToday) cal.today else Color.Transparent),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(d.day.toString(), style = MaterialTheme.typography.titleLarge, fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Normal, color = if (isToday) cal.onToday else MaterialTheme.colorScheme.onSurface)
                            }
                        }
                        Column(Modifier.weight(1f).padding(start = 4.dp, top = 2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (items.isEmpty()) Text(if (isToday) "Nothing planned today" else "No events", Modifier.padding(top = 14.dp, start = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                            // Today: a line where now falls among the events, as Google's schedule draws it.
                            val nowAt = if (!isToday || items.isEmpty()) -1 else items.indexOfFirst { !it.allDay && it.startDay == d && it.startLocal > now }.let { if (it < 0) items.size else it }
                            items.forEachIndexed { n, i ->
                                if (n == nowAt) NowMarker()
                                val cardKey = morphKey(i) + "#" + d
                                AgendaRow(i, d, use24, p[S.agendaLocation], style, onOpen, onPlaced = { coords, item -> placedCards[cardKey] = coords to item })
                            }
                            if (nowAt == items.size) NowMarker()
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(96.dp)) }
        }
    }
}

/** A dot and a line in the ink colour: now, between the schedule's events. */
@Composable
private fun NowMarker() {
    val c = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)
    Row(Modifier.fillMaxWidth().height(10.dp).semantics { contentDescription = "Now" }, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(c))
        Box(Modifier.weight(1f).height(1.5.dp).background(c))
    }
}

/** One event as the schedule draws it: a card in its colour, its title and its time. A right click opens its menu. */
@Composable
internal fun AgendaRow(
    i: Instance,
    day: LocalDate,
    use24: Boolean,
    showPlace: Boolean,
    style: GridStyle,
    onOpen: (Instance) -> Unit,
    /** Where the card was placed and how it looks, for the morph. */
    onPlaced: ((LayoutCoordinates, MorphItem) -> Unit)? = null,
) {
    val host = rememberCal()
    val past = i.endLocal < host.now
    val colors = MaterialTheme.colorScheme
    // The same paint the grids use, so an event looks alike in every view.
    val paint = chipPaint(i, style.chipStyle, colors.surface, colors.onSurface, past, style.dimPast)
    val shape = RoundedCornerShape(8.dp)
    val press = remember { MutableInteractionSource() }
    val stripe = style.chipStyle == ChipStyle.TINTED || style.chipStyle == ChipStyle.DOT
    // How the card looks to the morph, made once: placing it, which happens on every scroll, only hands it on.
    val looks = remember(i, paint) { MorphItem(Rect.Zero, if (paint.fill.alpha < 0.1f) paint.stripe.copy(alpha = 0.3f) else paint.fill, paint.text, chipTitle(i, ""), 0f, 14f) }
    val span = i.days
    val plain = (i.icon?.let { "$it " } ?: "") + chipTitle(i, "(No title)")
    val title = if (span.days > 1) "$plain (Day ${(day.toEpochDay() - span.first.toEpochDay() + 1).toInt()}/${span.days})" else plain
    // An all-day event is its title alone, as Google's schedule shows it.
    val time = when {
        i.allDay -> null
        i.startDay < day && i.endDay > day -> null
        else -> {
            val s = if (i.startDay < day) 0 else i.startLocal.hour * 60 + i.startLocal.minute
            val e = if (i.endDay > day) 24 * 60 else i.endLocal.hour * 60 + i.endLocal.minute
            clock(s, use24) + " – " + clock(e, use24) + if (showPlace && i.location.isNotBlank()) " · ${i.location}" else ""
        }
    }
    // Drawn, not laid out as nodes: two lines of text straight onto the card, so a schedule full of cards comes up in a frame.
    val density = LocalDensity.current
    val fast = rememberFastText(rememberLastingMeasurer("agenda", 1024))
    val titlePx = with(density) { MaterialTheme.typography.bodyMedium.fontSize.toPx() }
    val timePx = with(density) { MaterialTheme.typography.bodySmall.fontSize.toPx() }
    val padV = with(density) { 8.dp.toPx() }
    val gap = with(density) { 2.dp.toPx() }
    val titleH = fast.height(titlePx, 500)
    val timeH = fast.height(timePx, 400)
    val h = padV * 2 + titleH + if (time != null) gap + timeH else 0f
    val menu = LocalCalendarMenu.current
    Box(
        Modifier.pressDip(press, 0.97f).fillMaxWidth().height(with(density) { h.toDp() })
            .then(if (onPlaced != null) Modifier.onGloballyPositioned { c -> onPlaced(c, looks) } else Modifier)
            .then(if (menu != null) Modifier.onSecondaryClick { menu(i, null) } else Modifier)
            .clip(shape)
            .background(if (style.chipStyle == ChipStyle.DOT) paint.stripe.copy(alpha = 0.10f) else paint.fill)
            .then(paint.border?.let { Modifier.border(1.dp, it, shape) } ?: Modifier)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(press, LocalIndication.current) { onOpen(i) }
            .semantics(mergeDescendants = true) { contentDescription = if (time != null) "$title, $time" else title }
            .drawBehind {
                // Mirrored in a right-to-left layout, as the row around it is: the stripe and the words start at the right.
                val rtl = layoutDirection == LayoutDirection.Rtl
                var x = (if (stripe) 8.dp else 12.dp).toPx()
                if (stripe) {
                    val sw = 4.dp.toPx()
                    drawRoundRect(paint.stripe, Offset(if (rtl) size.width - x - sw else x, padV), Size(sw, size.height - padV * 2), CornerRadius(2.dp.toPx()))
                    x += 14.dp.toPx()
                }
                val left = if (rtl) 12.dp.toPx() else x
                val right = if (rtl) size.width - x else size.width - 12.dp.toPx()
                with(fast) {
                    draw(title, left, padV, right, titlePx, paint.text, 500, strike = paint.strike, ellipsize = true, alignEnd = rtl)
                    if (time != null) draw(time, left, padV + titleH + gap, right, timePx, paint.text.copy(alpha = paint.text.alpha * 0.82f), 400, ellipsize = true, alignEnd = rtl)
                }
            },
    )
}

/** Twelve months at a glance, each day shaded by how much is on. */
@Composable
internal fun YearView(year: Int, onPickMonth: (YearMonth) -> Unit) {
    val host = rememberCal()
    val style = Looks.grid(host.prefs)
    val range = DayRange(LocalDate(year, 1, 1), LocalDate(year, 12, 31))
    // The store loads off the main thread but counts the days on the collector's: a year of them is counted on a worker too.
    val digests by remember(range, host.zone) { host.store.digests(range, host.zone).flowOn(Dispatchers.Default) }.collectAsState(initial = emptyList())
    val byDay = remember(digests) { digests.associateBy { it.date } }
    val max = remember(digests) { (digests.maxOfOrNull { it.count } ?: 1).coerceAtLeast(1) }
    val cal = LocalCalendarColors.current
    // Room for every day number in both colours, so a scroll measures no text.
    val measurer = rememberLastingMeasurer("year", 256)
    val onSurface = MaterialTheme.colorScheme.onSurface
    val labelStyle = MaterialTheme.typography.labelSmall
    LazyVerticalGrid(GridCells.Adaptive(170.dp), Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
        items((1..12).toList()) { m ->
            val ym = YearMonth(year, m)
            Column(Modifier.padding(8.dp).clip(RoundedCornerShape(12.dp)).pointerHoverIcon(PointerIcon.Hand).clickable { onPickMonth(ym) }.padding(6.dp)) {
                Text(monthName(ym.month), style = MaterialTheme.typography.titleSmall, color = if (host.today.yearMonth == ym) cal.today else MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(6.dp))
                val weeks = monthWeeks(ym, style.firstDay, true)
                Canvas(Modifier.fillMaxWidth().aspectRatio(7f / 6f).graphicsLayer()) {
                    val cw = size.width / 7f
                    val ch = size.height / 6f
                    weeks.forEachIndexed { r, ws ->
                        for (c in 0 until 7) {
                            val d = ws.plusDays(c.toLong())
                            if (d.yearMonth != ym) continue
                            val n = byDay[d]?.count ?: 0
                            val level = if (n == 0) 0 else (1 + (n - 1) * 3 / max).coerceIn(1, 4)
                            val pad = cw * 0.1f
                            drawRoundRect(cal.heat.getOrElse(level) { Color.Transparent }.copy(alpha = if (level == 0) 0.35f else 1f), Offset(c * cw + pad, r * ch + pad), Size(cw - pad * 2, ch - pad * 2), CornerRadius(cw * 0.22f))
                            if (d == host.today) drawCircle(cal.today, cw * 0.42f, Offset(c * cw + cw / 2, r * ch + ch / 2), style = Stroke(cw * 0.1f))
                            val t = measurer.measure(d.day.toString(), labelStyle.copy(fontSize = 8.sp, color = if (level >= 3) Color.White else onSurface.copy(alpha = 0.75f)))
                            drawText(t, topLeft = Offset(c * cw + (cw - t.size.width) / 2f, r * ch + (ch - t.size.height) / 2f))
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(80.dp)) }
    }
}

/**
 * A copy of one occurrence as an event of its own at the new time, in the same calendar: what a
 * drop with Ctrl held, or with "Dragging copies" on, makes. Guests and service ids stay behind.
 */
internal fun copyTo(host: Cal, i: Instance, day: LocalDate, startMin: Int, toAllDay: Boolean) = host.change {
    val item = host.store.item(i.itemId) ?: error("That event is gone")
    val start: TimeSpec = if (toAllDay) TimeSpec.AllDay(day) else TimeSpec.Zoned(day.atStartOfDay().plusMinutes(startMin.toLong()), host.zone)
    val end: TimeSpec = when {
        toAllDay -> TimeSpec.AllDay(day.plusDays(1))
        i.allDay -> start.plus(Duration.ofMinutes(host.prefs[S.defaultLength].toLong()))
        else -> start.plus(Duration.ofMinutes(i.durationMinutes))
    }
    val bound = listOf("dav:", "device:", "google:", "graph:", "tp:")
    host.store.create(
        item.copy(
            id = 0, uid = "", masterId = null, recurrenceId = null, rules = emptyList(), rdates = emptyList(), exdates = emptyList(),
            attendees = emptyList(), organizer = null, start = start, end = end, extra = item.extra.filterKeys { k -> bound.none { k.startsWith(it) } },
        ),
        "you",
    ).second
}

/**
 * Which change the calendar is being looked at from before, while looking back; null for now.
 * Every view reads its events through [instancesOf], so all of them show the past alike.
 */
internal val LocalPast = compositionLocalOf<Long?> { null }

/** The occurrences of [range]: as they are, or as they were before change [past]. */
internal fun instancesOf(host: Cal, range: DayRange, past: Long?): Flow<List<Instance>> =
    if (past == null) host.store.instances(range, host.zone).onEach { Loaded.put(host, range, it) }
    else flow { emit(withContext(IoDispatcher) { host.store.instancesBefore(past, range, host.zone) }) }

/**
 * What [instancesOf] would give for [range] right now, if a recent load covers it: a view that opens
 * draws its events in its first frame instead of an empty one, so a switch can fly them at once.
 */
internal fun peekInstances(host: Cal, range: DayRange, past: Long?): List<Instance>? =
    if (past == null) Loaded.peek(host, range) else null

/** The last few loads, each good while nothing has changed since: a cache for first frames only. */
internal object Loaded {
    private class Entry(val range: DayRange, val zone: String, val stamp: Long, val colls: Any, val list: List<Instance>)

    private val entries = ArrayDeque<Entry>()
    private val lock = ReentrantLock()

    fun put(host: Cal, range: DayRange, list: List<Instance>) {
        val e = Entry(range, host.zone.id, host.store.changes.value, host.store.collections.value, list)
        lock.withLock {
            entries.removeAll { it.range == range && it.zone == e.zone }
            entries.addFirst(e)
            while (entries.size > 8) entries.removeLast()
        }
    }

    fun peek(host: Cal, range: DayRange): List<Instance>? {
        val stamp = host.store.changes.value
        val colls = host.store.collections.value
        val zone = host.zone.id
        val e = lock.withLock {
            entries.firstOrNull { it.zone == zone && it.stamp == stamp && it.colls === colls && range.first >= it.range.first && range.last <= it.range.last }
        } ?: return null
        return if (e.range == range) e.list else e.list.filter { it.days.overlaps(range) }
    }

    /** Loads [range] off the main thread, so the view a switch is likely to open finds it here. */
    suspend fun warm(host: Cal, range: DayRange) {
        if (peek(host, range) != null) return
        val list = withContext(IoDispatcher) { host.store.queryInstances(range, host.zone) }
        put(host, range, list)
    }
}

/** Dashed outlines for events that a sync, an import or an invitation moved in the last day. */
internal fun ghostsOf(host: Cal): List<GhostBlock> {
    val since = Clock.System.now() - 1.days
    val colls = host.store.collections.value.associateBy { it.id }
    return Changes.summarize(host.store.changesSince(since)).mapNotNull { c ->
        val (s, e) = c.was ?: return@mapNotNull null
        if (s.isAllDay) return@mapNotNull null
        val a = s.localIn(host.zone)
        val b = e.localIn(host.zone)
        val color = c.after?.color ?: colls[c.after?.collectionId]?.shownColor ?: return@mapNotNull null
        val end = if (b.date == a.date) b.hour * 60 + b.minute else 24 * 60
        GhostBlock(a.date, a.hour * 60 + a.minute, end, color)
    }
}

/** How busy each hour of the week usually is, from the [weeks] before this one: 0 to 1. */
internal fun usualWeek(host: Cal, weeks: Int): List<FloatArray> {
    val end = host.today.minusDays(1)
    val range = DayRange(end.minusWeeks(weeks.toLong()).plusDays(1), end)
    val r = Insights.report(host.store.queryInstances(range, host.zone), range)
    return r.heat.map { row -> FloatArray(24) { h -> (row[h] / (weeks * 60f)).coerceIn(0f, 1f) } }
}
