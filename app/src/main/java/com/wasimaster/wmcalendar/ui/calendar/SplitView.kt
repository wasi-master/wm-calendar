package com.wasimaster.wmcalendar.ui.calendar

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.Canvas
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.settings.Looks
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.grids.GridStyle
import com.wasimaster.wmcalendar.ui.grids.WeekdayHeader
import com.wasimaster.wmcalendar.ui.grids.monthWeeks
import com.wasimaster.wmcalendar.ui.kit.LocalCalendarColors
import com.wasimaster.wmcalendar.ui.kit.LocalMotion
import com.wasimaster.wmcalendar.ui.kit.rememberHaptics
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.toJavaMonth

private const val PAGES = 12 * 400
private const val CENTER = 12 * 200
private val ROW_HEIGHT = 42.dp

/**
 * A small month with a dot for each calendar that has something on a day, and the chosen day's
 * events listed under it: one glance for the month, one tap for the detail.
 */
@Composable
fun SplitView(
    selected: LocalDate,
    style: GridStyle,
    onMonth: (YearMonth) -> Unit,
    onSelect: (LocalDate) -> Unit,
    onOpen: (Instance) -> Unit,
    onNew: (LocalDate) -> Unit,
) {
    val host = LocalHost.current
    val p = host.prefs
    val motion = LocalMotion.current
    val haptics = rememberHaptics()
    // Saved alongside the pager's page, which is saved: back from another screen, the page must mean the same month.
    val base = rememberSaveable(saver = androidx.compose.runtime.saveable.Saver<YearMonth, String>({ it.toString() }, { YearMonth.parse(it) })) { yearMonthFrom(selected) }
    val pager = rememberPagerState(initialPage = CENTER + monthsBetween(base, yearMonthFrom(selected))) { PAGES }
    fun monthAt(page: Int) = base.plusMonths((page - CENTER).toLong())
    val pick by rememberUpdatedState(onSelect)
    val chosen by rememberUpdatedState(selected)

    // A swipe to another month moves the selection into it: today if it is there, else the 1st.
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { page ->
            val m = monthAt(page)
            onMonth(m)
            if (yearMonthFrom(chosen) != m) {
                haptics.page()
                pick(if (yearMonthFrom(host.today) == m) host.today else m.atDay(1))
            }
        }
    }
    // Today, a jump, or a tap on a day of the next month: bring its month into view.
    LaunchedEffect(selected) {
        val target = CENTER + monthsBetween(base, yearMonthFrom(selected))
        if (target == pager.currentPage) return@LaunchedEffect
        if (kotlin.math.abs(target - pager.currentPage) <= 2) pager.animateScrollToPage(target, animationSpec = motion.glide()) else pager.scrollToPage(target)
    }

    val describe = rememberDescribe()
    val measurer = com.wasimaster.wmcalendar.ui.grids.rememberLastingMeasurer("split", 512)
    val past = LocalPast.current
    Column(Modifier.fillMaxSize()) {
        WeekdayHeader(
            style.firstDay, style.weekend, gutter = false,
            highlight = if (monthAt(pager.currentPage) == yearMonthFrom(host.today)) host.today.dayOfWeek else null,
        )
        HorizontalPager(pager, Modifier.fillMaxWidth().height(ROW_HEIGHT * 6), beyondViewportPageCount = 1) { index ->
            val month = monthAt(index)
            val weeks = remember(month, style.firstDay) { monthWeeks(month, style.firstDay, true) }
            val range = DayRange(weeks.first(), weeks.last().plusDays(6))
            val list by remember(range, host.zone, past) { instancesOf(host, range, past) }.collectAsState(initial = remember(range, host.zone, past) { peekInstances(host, range, past) ?: emptyList() })
            MiniMonth(month, weeks, list, selected, style, measurer, describe) { d ->
                haptics.click()
                if (d == selected) onNew(d) else onSelect(d)
            }
        }
        HorizontalDivider(color = LocalCalendarColors.current.gridLine)
        DayList(selected, style, onOpen)
    }
}

private fun monthsBetween(a: YearMonth, b: YearMonth) = (b.year - a.year) * 12 + b.monthValue - a.monthValue

/** The small month: numbers, today's circle, the selection, and up to three dots a day. */
@Composable
internal fun MiniMonth(
    month: YearMonth,
    weeks: List<LocalDate>,
    list: List<Instance>,
    selected: LocalDate,
    style: GridStyle,
    measurer: androidx.compose.ui.text.TextMeasurer,
    describe: (LocalDate, List<Instance>) -> String,
    /** Whether days of the months either side are drawn, greyed. */
    others: Boolean = true,
    onTap: (LocalDate) -> Unit,
) {
    val cal = LocalCalendarColors.current
    val colors = MaterialTheme.colorScheme
    val today = LocalHost.current.today
    val number = MaterialTheme.typography.bodyMedium
    val byDay = remember(list, weeks) {
        val m = HashMap<LocalDate, MutableList<Instance>>()
        list.forEach { i -> com.wasimaster.wmcalendar.ui.grids.daysWithin(i, weeks.first(), weeks.last().plusDays(6))?.forEach { d -> m.getOrPut(d) { ArrayList() } += i } }
        m
    }
    // Distinct colours, so three events of one calendar read as one dot, not three.
    val dots = remember(byDay) { byDay.mapValues { (_, v) -> v.map { it.color }.distinct().take(3) } }
    val tap by rememberUpdatedState(onTap)
    val latestWeeks by rememberUpdatedState(weeks)
    Box(Modifier.fillMaxSize()) {
        Canvas(
            // Its own layer, so paging moves it rather than drawing it again each frame.
            Modifier.fillMaxSize().graphicsLayer().pointerInput(Unit) {
                detectTapGestures { o ->
                    val ws = latestWeeks
                    val r = (o.y / (size.height / 6f)).toInt().coerceIn(0, 5)
                    val c = (o.x / (size.width / 7f)).toInt().coerceIn(0, 6)
                    tap(ws[r].plusDays(c.toLong()))
                }
            },
        ) {
            val cw = size.width / 7f
            val rh = size.height / 6f
            val radius = minOf(cw, rh) * 0.34f
            weeks.forEachIndexed { r, ws ->
                for (c in 0 until 7) {
                    val d = ws.plusDays(c.toLong())
                    val inMonth = yearMonthFrom(d) == month
                    if (!inMonth && !others) continue
                    val cx = c * cw + cw / 2f
                    val cy = r * rh + rh * 0.42f
                    val isToday = d == today
                    if (isToday) drawCircle(cal.today, radius, Offset(cx, cy))
                    else if (d == selected) drawCircle(colors.primary.copy(alpha = 0.18f), radius, Offset(cx, cy))
                    val color = when {
                        isToday -> cal.onToday
                        d == selected -> colors.primary
                        !inMonth -> cal.otherMonthText
                        else -> colors.onSurface
                    }
                    val t = measurer.measure(d.day.toString(), number.copy(color = color, fontWeight = if (isToday || d == selected) FontWeight.Bold else FontWeight.Normal))
                    drawText(t, topLeft = Offset(cx - t.size.width / 2f, cy - t.size.height / 2f))
                    val ds = dots[d].orEmpty()
                    if (ds.isNotEmpty()) {
                        val dr = 2.2.dp.toPx()
                        val gap = 5.5.dp.toPx()
                        val y = r * rh + rh * 0.86f
                        var x = cx - (ds.size - 1) * gap / 2f
                        for (col in ds) {
                            drawCircle(androidx.compose.ui.graphics.Color(col).copy(alpha = if (inMonth) 1f else 0.4f), dr, Offset(x, y))
                            x += gap
                        }
                    }
                }
            }
        }
        // One node per day for TalkBack; taps land on the canvas. Left to right, as the canvas draws the days:
        // in a right-to-left language each node would otherwise sit over the mirrored day.
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
            Column(Modifier.fillMaxSize()) {
                weeks.forEach { ws ->
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        for (c in 0 until 7) {
                            val d = ws.plusDays(c.toLong())
                            Box(Modifier.weight(1f).fillMaxSize().clearAndSetSemantics {
                                contentDescription = describe(d, byDay[d].orEmpty())
                                // The chosen day is marked by its look only; said too.
                                this.selected = d == selected
                                onClick { onTap(d); true }
                            })
                        }
                    }
                }
            }
        }
    }
}

/** The chosen day's events, as the schedule draws them. */
@Composable
private fun androidx.compose.foundation.layout.ColumnScope.DayList(day: LocalDate, style: GridStyle, onOpen: (Instance) -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    val use24 = Looks.use24h(context, host.prefs)
    val past = LocalPast.current
    // From the last loads at first, so a tap on another day shows its events at once instead of a blank between.
    val list by remember(day, host.zone, past) { instancesOf(host, DayRange(day, day), past) }.collectAsState(initial = remember(day, host.zone, past) { peekInstances(host, DayRange(day, day), past) })
    Text(
        longDate(day).replaceFirstChar { it.titlecase() },
        Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp),
        style = MaterialTheme.typography.titleSmall,
        color = if (day == host.today) LocalCalendarColors.current.today else MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val items = list ?: return
    if (items.isEmpty()) {
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.TopCenter) {
            Text(stringResource(R.string.no_events), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    LazyColumn(
        Modifier.weight(1f).fillMaxWidth(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items(items, key = { it.key.toString() }) { i -> AgendaRow(i, day, use24, host.prefs[S.agendaLocation], style, onOpen) }
    }
}

/**
 * What a tap on the month's name opens, as in Google Calendar: a small month with a dot per
 * calendar on each day, and a strip of months to jump along. A tap on a day goes there in the
 * view that is showing.
 */
@Composable
fun MonthPicker(current: LocalDate, style: GridStyle, stripOnly: Boolean = false, onPick: (LocalDate) -> Unit) {
    val host = LocalHost.current
    val motion = LocalMotion.current
    val haptics = rememberHaptics()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val base = rememberSaveable(saver = androidx.compose.runtime.saveable.Saver<YearMonth, String>({ it.toString() }, { YearMonth.parse(it) })) { yearMonthFrom(current) }
    val pager = rememberPagerState(initialPage = CENTER) { PAGES }
    fun monthAt(page: Int) = base.plusMonths((page - CENTER).toLong())
    val describe = rememberDescribe()
    val measurer = com.wasimaster.wmcalendar.ui.grids.rememberLastingMeasurer("split", 512)
    val past = LocalPast.current
    val cal = LocalCalendarColors.current
    // Read from the configuration, so a change of language names the months again.
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    Column(Modifier.fillMaxWidth().background(cal.page)) {
        if (!stripOnly) WeekdayHeader(style.firstDay, style.weekend, gutter = false, narrow = true, highlight = if (monthAt(pager.currentPage) == yearMonthFrom(host.today)) host.today.dayOfWeek else null)
        if (!stripOnly) HorizontalPager(pager, Modifier.fillMaxWidth().height(36.dp * 6), beyondViewportPageCount = 1) { index ->
            val month = monthAt(index)
            val weeks = remember(month, style.firstDay) { monthWeeks(month, style.firstDay, true) }
            val range = DayRange(weeks.first(), weeks.last().plusDays(6))
            val list by remember(range, host.zone, past) { instancesOf(host, range, past) }.collectAsState(initial = remember(range, host.zone, past) { peekInstances(host, range, past) ?: emptyList() })
            MiniMonth(month, weeks, list, current, style, measurer, describe, others = false) { d -> haptics.click(); onPick(d) }
        }
        // The months around, the shown one filled; the year where it changes.
        val strip = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = 12 - 2)
        val shown = if (stripOnly) yearMonthFrom(current) else monthAt(pager.currentPage)
        LaunchedEffect(shown) {
            val i = monthsBetween(base, shown) + 12
            if (i in 0..48) strip.animateScrollToItem((i - 2).coerceAtLeast(0))
        }
        // The filled pill glides from the month that was to the month that is, under the names, rather than jumping.
        val chips = remember { HashMap<YearMonth, androidx.compose.ui.layout.LayoutCoordinates>() }
        val rowAt = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
        val glide = remember { androidx.compose.animation.core.Animatable(1f) }
        val was = remember { arrayOf(shown) }
        val gliding = remember { arrayOf(shown, shown) }
        LaunchedEffect(shown) {
            if (was[0] == shown) return@LaunchedEffect
            gliding[0] = was[0]; gliding[1] = shown; was[0] = shown
            glide.snapTo(0f)
            glide.animateTo(1f, motion.enter(380))
        }
        val pillColor = MaterialTheme.colorScheme.secondaryContainer
        androidx.compose.foundation.lazy.LazyRow(
            Modifier.fillMaxWidth().padding(vertical = 8.dp)
                .onGloballyPositioned { rowAt[0] = it }
                .drawBehind {
                    // Read so a scroll of the strip redraws the pills under the moved names.
                    strip.firstVisibleItemIndex; strip.firstVisibleItemScrollOffset
                    val row = rowAt[0] ?: return@drawBehind
                    fun boxOf(m: YearMonth): androidx.compose.ui.geometry.Rect? {
                        val c = chips[m]?.takeIf { it.isAttached } ?: return null
                        val at = row.localPositionOf(c, androidx.compose.ui.geometry.Offset.Zero)
                        return androidx.compose.ui.geometry.Rect(at, androidx.compose.ui.geometry.Size(c.size.width.toFloat(), c.size.height.toFloat()))
                    }
                    val radius = androidx.compose.ui.geometry.CornerRadius(size.height)
                    chips.keys.forEach { m -> boxOf(m)?.let { drawRoundRect(cal.tile, it.topLeft, it.size, radius) } }
                    val t = glide.value
                    val a = boxOf(gliding[0])
                    val b = boxOf(gliding[1]) ?: return@drawBehind
                    // A little stretch on the way, as if pulled: wider in the middle of the trip.
                    val r = if (a == null || t >= 1f) b else {
                        val e = t
                        val l = a.left + (b.left - a.left) * androidx.compose.animation.core.FastOutSlowInEasing.transform((e * 1.15f).coerceAtMost(1f))
                        val rr = a.right + (b.right - a.right) * androidx.compose.animation.core.FastOutSlowInEasing.transform(((e - 0.08f) * 1.1f).coerceIn(0f, 1f))
                        androidx.compose.ui.geometry.Rect(minOf(l, rr), b.top, maxOf(l, rr), b.bottom)
                    }
                    drawRoundRect(pillColor, r.topLeft, r.size, radius)
                },
            state = strip,
            contentPadding = PaddingValues(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(49) { i ->
                val m = base.plusMonths((i - 12).toLong())
                val on = m == shown
                val label = if (m.monthValue == 1 && !on) m.year.toString() else m.month.toJavaMonth().getDisplayName(java.time.format.TextStyle.SHORT, locale)
                val ink by androidx.compose.animation.animateColorAsState(if (on) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface, motion.tween(220), label = "month")
                Box(
                    Modifier.onGloballyPositioned { chips[m] = it }
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
                        .clickable {
                            haptics.click()
                            // With no small month to turn, a month goes straight to the view.
                            if (stripOnly) onPick(m.atDay(1))
                            else scope.launch { pager.animateScrollToPage(CENTER + monthsBetween(base, m), animationSpec = motion.glide()) }
                        }
                        // The month shown is marked by its colour only; said too, with the year a short name leaves out.
                        .semantics { selected = on; contentDescription = m.month.toJavaMonth().getDisplayName(java.time.format.TextStyle.FULL_STANDALONE, locale) + " " + m.year }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Text(label, style = MaterialTheme.typography.labelLarge, color = ink)
                }
            }
        }
    }
}
