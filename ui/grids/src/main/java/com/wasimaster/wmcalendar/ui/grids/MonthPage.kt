package com.wasimaster.wmcalendar.ui.grids

import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.graphicsLayer
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.ui.kit.LocalCalendarColors
import com.wasimaster.wmsuite.time.atDay
import com.wasimaster.wmsuite.time.atEndOfMonth
import com.wasimaster.wmsuite.time.plus
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.plusWeeks
import com.wasimaster.wmsuite.time.toEpochDay
import com.wasimaster.wmsuite.time.toLocalTime
import com.wasimaster.wmsuite.time.yearMonthFrom
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.toJavaDayOfWeek
import java.time.format.TextStyle as JTextStyle

/** The weekday names over a month grid, starting on [firstDay]. */
@Composable
fun WeekdayHeader(firstDay: DayOfWeek, weekend: Set<DayOfWeek>, gutter: Boolean, modifier: Modifier = Modifier, narrow: Boolean = false, highlight: DayOfWeek? = null) {
    // From the configuration, so a change of language names the days again.
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val cal = LocalCalendarColors.current
    // Left to right always, as the drawn grids under it are: in a right-to-left language the names would sit over the wrong days.
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
    Row(modifier.fillMaxWidth().padding(top = 2.dp, bottom = 4.dp)) {
        if (gutter) Box(Modifier.padding(start = 26.dp))
        for (i in 0 until 7) {
            val d = firstDay.plus(i.toLong())
            Text(
                d.toJavaDayOfWeek().getDisplayName(if (narrow) JTextStyle.NARROW else JTextStyle.SHORT, locale),
                Modifier.weight(1f),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (d == highlight) FontWeight.Bold else FontWeight.Medium,
                color = when {
                    d == highlight -> cal.today
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
    }
}

/** The weeks a month page shows: from the week holding the 1st to the week holding the last day. */
fun monthWeeks(month: YearMonth, firstDay: DayOfWeek, fixedSix: Boolean): List<LocalDate> {
    val first = WeekSpanLayout.weekStart(month.atDay(1), firstDay)
    val last = WeekSpanLayout.weekStart(month.atEndOfMonth(), firstDay)
    val n = ((last.toEpochDay() - first.toEpochDay()) / 7 + 1).toInt()
    return List(if (fixedSix) 6 else n) { first.plusWeeks(it.toLong()) }
}

/**
 * One month, drawn rather than composed: a draw pass per page and geometry for taps, so a
 * page turn costs no layout of hundreds of text nodes. Each day still has a node of its own for
 * TalkBack, with what it holds read out.
 */
@Composable
fun MonthPage(
    month: YearMonth,
    instances: List<Instance>,
    today: LocalDate,
    selected: LocalDate?,
    style: GridStyle,
    marks: (LocalDate) -> DayMarks?,
    describeDay: (LocalDate, List<Instance>) -> String,
    onDayTap: (LocalDate) -> Unit,
    onDayDoubleTap: (LocalDate) -> Unit,
    onDayLongPress: (LocalDate) -> Unit,
    onInstanceTap: (Instance) -> Unit,
    modifier: Modifier = Modifier,
    fixedSixWeeks: Boolean = false,
    /** A right click on a day: the event under the pointer, if any. */
    onSecondary: ((Instance?, LocalDate) -> Unit)? = null,
    /** One measurer shared by every page, so day numbers and repeated titles are laid out once, not per page turn. */
    sharedMeasurer: TextMeasurer? = null,
    /** A tap on an event opens its day, as in Google Calendar, rather than the event. */
    chipsOpenDay: Boolean = false,
    /** Whether this is the page on screen, asked only when a view switch wants its chips: never read while paging. */
    isCurrent: () -> Boolean = { true },
    /** Whether events arriving now should settle in: not while the view itself is still arriving, when the morph carries them. */
    mayAnimateArrival: () -> Boolean = { true },
    /** A tap on a day's "+N": the events folded into it are only reached from the day. Without it, the tap is a tap on the day. */
    onMoreTap: ((LocalDate) -> Unit)? = null,
) {
    val weeks = remember(month, style.firstDay, fixedSixWeeks) { monthWeeks(month, style.firstDay, fixedSixWeeks) }
    val bars = remember(instances, weeks) { weeks.map { WeekSpanLayout.layout(instances, it) } }
    val byDay = remember(instances, weeks) {
        val m = HashMap<LocalDate, MutableList<Instance>>()
        val last = weeks.last().plusDays(6)
        instances.forEach { i -> daysWithin(i, weeks.first(), last)?.forEach { d -> m.getOrPut(d) { ArrayList() } += i } }
        m
    }
    val measurer = sharedMeasurer ?: rememberLastingMeasurer("month-page", 512)
    val colors = MaterialTheme.colorScheme
    val cal = LocalCalendarColors.current
    val typo = MaterialTheme.typography
    val numberStyle = typo.labelMedium.copy(fontSize = 13.sp)
    val chipText = TextStyle(fontSize = style.chipTextSp.sp, fontWeight = FontWeight.Medium, lineHeight = (style.chipTextSp * 1.22f).sp)
    val gutter = style.weekNumbers != WeekNumbers.NONE
    val latest by rememberUpdatedState(Triple(weeks, bars, style))
    val tapInstance by rememberUpdatedState(onInstanceTap)
    val chipsToDay by rememberUpdatedState(chipsOpenDay)
    val tapDay by rememberUpdatedState(onDayTap)
    val doubleDay by rememberUpdatedState(onDayDoubleTap)
    val longDay by rememberUpdatedState(onDayLongPress)
    val secondary by rememberUpdatedState(onSecondary)
    val moreTap by rememberUpdatedState(onMoreTap)
    val monthNow by rememberUpdatedState(month)
    var hovering by remember { mutableStateOf(false) }
    // Where the canvas is, for the morph: a reference, not state, so placing it recomposes nothing.
    val placedAt = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val registry = LocalMorph.current
    val morphNow by rememberUpdatedState(Triple(weeks, bars, style))
    val isCurrentNow by rememberUpdatedState(isCurrent)
    val arrivalNow by rememberUpdatedState(mayAnimateArrival)
    val tile = cal.tile
    val ink = colors.onSurface
    val pulse = LocalTodayPulse.current
    val motion = com.wasimaster.wmcalendar.ui.kit.LocalMotion.current
    // A page's events settle into their cells row by row the first time they arrive, rather than popping in.
    val settle = remember(month) { androidx.compose.animation.core.Animatable(if (instances.isEmpty() && !motion.still) 0f else 1f) }
    androidx.compose.runtime.LaunchedEffect(month, instances.isNotEmpty()) {
        // Only on the page in view: a page filled while off screen would spend frames animating where nobody sees.
        if (instances.isNotEmpty() && settle.value < 1f) { if (isCurrentNow() && arrivalNow()) settle.animateTo(1f, motion.enter(520)) else settle.snapTo(1f) }
    }
    val fast = remember { FastText() }
    val provider = remember(registry) {
        {
            val coords = placedAt[0]
            val out = LinkedHashMap<String, MorphItem>()
            if (registry != null && coords != null && coords.isAttached && isCurrentNow()) {
                val (ws, bs, st) = morphNow
                val sz = coords.size
                val gut = if (st.weekNumbers != WeekNumbers.NONE) with(density) { 26.dp.toPx() } else 0f
                val g = MonthGeometry(sz.width.toFloat(), sz.height.toFloat(), ws.size, gut, density, st)
                val corner = with(density) { minOf(st.corner * 0.6f, 4f).dp.toPx() }
                ws.indices.forEach { r -> monthChipRects(g, r, bs[r]).forEach { (b, rect) ->
                    val key = morphKey(b.instance)
                    if (key in out) return@forEach
                    val p = chipPaint(b.instance, st.chipStyle, tile, ink, false, st.dimPast)
                    val fill = if (p.fill.alpha < 0.1f) p.stripe.copy(alpha = 0.3f) else p.fill
                    registry.toContainer(coords, rect)?.let { out[key] = MorphItem(it, fill, p.text, chipTitle(b.instance, ""), corner, st.chipTextSp) }
                } }
            }
            out as Map<String, MorphItem>
        }
    }
    MorphSource(true, provider)

    Box(modifier) {
        Canvas(
            Modifier.fillMaxSize()
                // A layer of its own: a swipe moves the drawn page instead of drawing it again every frame.
                .graphicsLayer()
                .onGloballyPositioned { placedAt[0] = it }
                .pointerHoverIcon(if (hovering) PointerIcon.Hand else PointerIcon.Default)
                .pointerInput(Unit) {
                    fun hit(o: Offset): Pair<LocalDate, Instance?>? {
                        val (ws, bs, st) = latest
                        val g = MonthGeometry(size.width.toFloat(), size.height.toFloat(), ws.size, if (st.weekNumbers != WeekNumbers.NONE) 26.dp.toPx() else 0f, this, st)
                        val row = g.row(o.y) ?: return null
                        val col = g.col(o.x) ?: return null
                        val lane = g.lane(row, o.y)
                        val bar = if (lane != null && lane < g.lanes) shownBars(bs[row], g.lanes).firstOrNull { it.lane == lane && col in it.firstCol..it.lastCol } else null
                        return ws[row].plusDays(col.toLong()) to bar?.instance
                    }
                    // Mouse only: a hand over events, and a menu on the right button.
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                            val c = ev.changes.firstOrNull() ?: continue
                            if (c.type != PointerType.Mouse) continue
                            when (ev.type) {
                                PointerEventType.Move, PointerEventType.Enter -> hovering = hit(c.position)?.second != null
                                PointerEventType.Exit -> hovering = false
                                PointerEventType.Press -> if (ev.buttons.isSecondaryPressed) secondary?.let { f ->
                                    hit(c.position)?.let { (d, i) -> f(i, d) }
                                    ev.changes.forEach { it.consume() }
                                }
                                else -> Unit
                            }
                        }
                    }
                }
                .pointerInput(Unit) {
                /** The day under [o], the event drawn there, and whether it is the day's "+N". */
                fun hit(o: Offset): Triple<LocalDate, Instance?, Boolean>? {
                    val (ws, bs, st) = latest
                    val g = MonthGeometry(size.width.toFloat(), size.height.toFloat(), ws.size, if (st.weekNumbers != WeekNumbers.NONE) 26.dp.toPx() else 0f, this, st)
                    val row = g.row(o.y) ?: return null
                    val col = g.col(o.x) ?: return null
                    val date = ws[row].plusDays(col.toLong())
                    // A day of another month left blank is not there to tap.
                    if (!st.showOtherMonthDays && yearMonthFrom(date) != monthNow) return null
                    val lane = g.lane(row, o.y)
                    // Only a bar that is drawn: a tap on "+N" opens the day, not an event folded into it.
                    val shown = shownBars(bs[row], g.lanes)
                    val bar = if (lane != null && lane < g.lanes) shown.firstOrNull { it.lane == lane && col in it.firstCol..it.lastCol } else null
                    val more = bar == null && lane == g.lanes - 1 && foldsInto(bs[row], g.lanes, col)
                    return Triple(date, bar?.instance, more)
                }
                detectTapGestures(
                    onTap = { o ->
                        hit(o)?.let { (d, i, more) ->
                            val m = moreTap
                            when {
                                more && m != null -> m(d)
                                i != null && !chipsToDay -> tapInstance(i)
                                else -> tapDay(d)
                            }
                        }
                    },
                    onDoubleTap = { o -> hit(o)?.let { doubleDay(it.first) } },
                    onLongPress = { o -> hit(o)?.let { longDay(it.first) } },
                )
            },
        ) {
            val g = MonthGeometry(size.width, size.height, weeks.size, if (gutter) 26.dp.toPx() else 0f, this, style)
            val st = settle.value
            weeks.forEachIndexed { r, ws ->
                // Row by row, each a little after the one above, rising the last few dp into place.
                val k = if (st >= 1f) 1f else ((st * 1.6f - r * 0.1f).coerceIn(0f, 1f))
                drawWeek(g, r, ws, month, bars[r], byDay, today, selected, style, marks, measurer, numberStyle, chipText, cal.tile, colors.onSurface, colors.primary, cal, chipsIn = k, pulse = pulse?.value ?: 0f, fast = fast)
            }
        }
        // One node per day for TalkBack and switch access; taps still land on the canvas. Built only while a
        // service that reads them is on, so a page turn composes nothing it does not need.
        // Left to right, as the canvas draws the days.
        if (rememberAccessibilityOn()) androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) { Column(Modifier.fillMaxSize().padding(start = if (gutter) 26.dp else 0.dp)) {
            weeks.forEach { ws ->
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    for (c in 0 until 7) {
                        val d = ws.plusDays(c.toLong())
                        // Built when TalkBack asks, not on every page turn.
                        Box(Modifier.weight(1f).fillMaxSize().clearAndSetSemantics {
                            contentDescription = describeDay(d, byDay[d].orEmpty())
                            // The chosen day is marked by its look only; said too.
                            this.selected = d == selected
                            onClick { onDayTap(d); true }
                        })
                    }
                }
            }
        } }
    }
}

/** The chips a week row shows, with their rects on the page: what [drawWeek] draws, for the morph. */
internal fun monthChipRects(g: MonthGeometry, r: Int, bars: List<SpanBar>): List<Pair<SpanBar, androidx.compose.ui.geometry.Rect>> {
    return shownBars(bars, g.lanes).map { b ->
        val left = g.gutter + b.firstCol * g.cellW + if (b.startsBefore) 0f else g.inset
        val right = g.gutter + (b.lastCol + 1) * g.cellW - if (b.endsAfter) 0f else g.inset
        val y = g.laneTop(r, b.lane)
        b to androidx.compose.ui.geometry.Rect(left, y, right, y + g.laneH)
    }
}

/**
 * The bars of a week row that get a chip of their own in [lanes] lanes. A day whose events need
 * more keeps its last lane for "+N", and a bar that would cross that lane folds into it.
 */
internal fun shownBars(bars: List<SpanBar>, lanes: Int): List<SpanBar> {
    val needed = IntArray(7)
    for (b in bars) for (c in b.firstCol..b.lastCol) needed[c] = maxOf(needed[c], b.lane + 1)
    val limit = IntArray(7) { if (needed[it] > lanes) lanes - 1 else lanes }
    return bars.filter { b -> (b.firstCol..b.lastCol).none { b.lane >= limit[it] } }
}

/** Whether day [col] of a week row ends in "+N" in [lanes] lanes: some bar over it is folded away. */
internal fun foldsInto(bars: List<SpanBar>, lanes: Int, col: Int): Boolean {
    val shown = shownBars(bars, lanes)
    return bars.any { b -> col in b.firstCol..b.lastCol && shown.none { it === b } }
}

/** Where everything on a month page sits, shared by drawing and tapping. */
internal class MonthGeometry(val width: Float, val height: Float, val rows: Int, val gutter: Float, density: androidx.compose.ui.unit.Density, style: GridStyle) {
    val cellW = (width - gutter) / 7f
    val rowH = height / rows
    // The day number's line and a little room: more in large text, so the number never runs into the chips.
    val numberH = with(density) { maxOf(25.dp.toPx(), 16.sp.toPx() + 9.dp.toPx()) }
    // As tight as Google Calendar's chips: the text and a hair above and below.
    val laneH = with(density) { (style.chipTextSp * 1.22f * style.chipLines).sp.toPx() + 3.dp.toPx() }
    val laneGap = with(density) { 1.dp.toPx() }
    val lanes = ((rowH - numberH - laneGap) / (laneH + laneGap)).toInt().coerceAtLeast(0)
    /** Half the gap between two day tiles. */
    val tileGap = with(density) { 1.5.dp.toPx() }
    val tileCorner = with(density) { 8.dp.toPx() }
    /** Where a chip starts inside its tile. */
    val inset = tileGap + with(density) { 1.5.dp.toPx() }

    fun row(y: Float) = (y / rowH).toInt().takeIf { it in 0 until rows }
    fun col(x: Float) = ((x - gutter) / cellW).toInt().takeIf { x >= gutter && it in 0..6 }
    fun lane(row: Int, y: Float): Int? {
        val inRow = y - row * rowH - numberH
        return if (inRow < 0) null else (inRow / (laneH + laneGap)).toInt()
    }
    fun laneTop(row: Int, lane: Int) = row * rowH + numberH + lane * (laneH + laneGap)
}

@Suppress("LongParameterList", "CyclomaticComplexMethod", "LongMethod")
private fun DrawScope.drawWeek(
    g: MonthGeometry,
    r: Int,
    weekStart: LocalDate,
    month: YearMonth,
    bars: List<SpanBar>,
    byDay: Map<LocalDate, List<Instance>>,
    today: LocalDate,
    selected: LocalDate?,
    style: GridStyle,
    marks: (LocalDate) -> DayMarks?,
    measurer: TextMeasurer,
    numberStyle: TextStyle,
    chipText: TextStyle,
    surface: Color,
    onSurface: Color,
    primary: Color,
    cal: com.wasimaster.wmcalendar.ui.kit.CalendarColors,
    /** How far the row's chips have settled in, 0 to 1. */
    chipsIn: Float = 1f,
    /** Today's ripple, 0 to 1; 0 when none runs. */
    pulse: Float = 0f,
    fast: FastText = FastText(),
) {
    val top = r * g.rowH
    // A tile per day, with a little of the page between them; no lines.
    for (c in 0 until 7) {
        val d = weekStart.plusDays(c.toLong())
        val x = g.gutter + c * g.cellW
        val inMonth = yearMonthFrom(d) == month
        if (!inMonth && !style.showOtherMonthDays) continue
        val wash = style.tintWeekends && d.dayOfWeek in style.weekend
        drawRoundRect(
            if (wash) androidx.compose.ui.graphics.lerp(surface, onSurface, 0.04f) else surface,
            Offset(x + g.tileGap, top + g.tileGap), Size(g.cellW - g.tileGap * 2, g.rowH - g.tileGap * 2), CornerRadius(g.tileCorner),
        )
    }
    // Week number.
    if (g.gutter > 0f) {
        weekNumber(weekStart.plusDays(3), style.weekNumbers, style.fiscalStartMonth)?.let { n ->
            val t = measurer.measure(n.toString(), numberStyle.copy(fontSize = 10.sp, color = cal.otherMonthText))
            drawText(t, topLeft = Offset((g.gutter - t.size.width) / 2f, top + 7.dp.toPx()))
        }
    }
    // Day numbers, today's ring, the selection, and the day's marks.
    for (c in 0 until 7) {
        val d = weekStart.plusDays(c.toLong())
        val inMonth = yearMonthFrom(d) == month
        if (!inMonth && !style.showOtherMonthDays) continue
        val x = g.gutter + c * g.cellW
        val cx = x + g.cellW / 2f
        val cy = top + g.numberH / 2f + 1.5.dp.toPx()
        val isToday = d == today
        // Today is a pill round its number, as Google Calendar marks it.
        if (isToday || d == selected) {
            val pw = minOf(g.cellW - g.tileGap * 2 - 4.dp.toPx(), 30.dp.toPx())
            val ph = maxOf(19.dp.toPx(), 16.sp.toPx() + 3.dp.toPx())
            drawRoundRect(if (isToday) cal.today else primary.copy(alpha = 0.16f), Offset(cx - pw / 2f, cy - ph / 2f), Size(pw, ph), CornerRadius(ph / 2f))
            if (isToday && pulse > 0f && pulse < 1f) {
                // Two rings, one after the other, widening and fading: here is today.
                for (ring in 0..1) {
                    val e = ((pulse - ring * 0.22f) / 0.78f).coerceIn(0f, 1f)
                    if (e <= 0f || e >= 1f) continue
                    val grow = 1f + 1.1f * androidx.compose.animation.core.FastOutSlowInEasing.transform(e)
                    drawRoundRect(
                        cal.today.copy(alpha = (1f - e) * 0.8f), Offset(cx - pw * grow / 2f, cy - ph * grow / 2f), Size(pw * grow, ph * grow), CornerRadius(ph * grow / 2f),
                        style = Stroke(2.dp.toPx() * (1f - e * 0.5f)),
                    )
                }
            }
        }
        val color = when {
            isToday -> cal.onToday
            !inMonth -> onSurface.copy(alpha = 0.72f)
            else -> onSurface
        }
        val t = measurer.measure(d.day.toString(), numberStyle.copy(color = if (d == selected && !isToday) primary else color, fontWeight = if (isToday || d == selected) FontWeight.Bold else FontWeight.SemiBold))
        drawText(t, topLeft = Offset(cx - t.size.width / 2f, cy - t.size.height / 2f))
        marks(d)?.let { m ->
            m.alt?.takeIf { it.isNotEmpty() }?.let { alt ->
                val at = measurer.measure(alt, numberStyle.copy(fontSize = 9.sp, color = cal.otherMonthText, fontWeight = FontWeight.Normal))
                drawText(at, topLeft = Offset(x + g.cellW - at.size.width - 3.dp.toPx(), top + 3.dp.toPx()))
            }
            m.moonPhase?.let { phase -> drawMoon(Offset(x + 7.dp.toPx(), top + 8.dp.toPx()), 3.5.dp.toPx(), phase, onSurface.copy(alpha = 0.55f)) }
            if (m.holiday) drawCircle(cal.today.copy(alpha = 0.8f), 2.dp.toPx(), Offset(cx, top + g.numberH - 2.dp.toPx()))
            m.weather?.takeIf { g.cellW > 36.dp.toPx() }?.let { w ->
                val wt = measurer.measure(w, numberStyle.copy(fontSize = 9.sp, color = cal.otherMonthText, fontWeight = FontWeight.Normal))
                drawText(wt, topLeft = Offset(x + g.cellW - wt.size.width - 3.dp.toPx(), top + g.numberH - wt.size.height))
            }
        }
    }
    // While a page's events arrive they fade in and rise the last few dp into place: colours and offset only, no layer.
    if (chipsIn <= 0f) return
    // With other months' days left blank, their events are too: the chips are cut to this month's days in the row.
    val shownCols = (0 until 7).filter { style.showOtherMonthDays || yearMonthFrom(weekStart.plusDays(it.toLong())) == month }
    if (shownCols.isEmpty()) return
    clipRect(g.gutter + shownCols.first() * g.cellW, top, g.gutter + (shownCols.last() + 1) * g.cellW, top + g.rowH) {
        drawChips(g, r, bars, today, style, measurer, chipText, surface, onSurface, chipsIn, fast)
    }
}

@Suppress("LongParameterList", "CyclomaticComplexMethod", "LongMethod")
private fun DrawScope.drawChips(
    g: MonthGeometry,
    r: Int,
    bars: List<SpanBar>,
    today: LocalDate,
    style: GridStyle,
    measurer: TextMeasurer,
    chipText: TextStyle,
    surface: Color,
    onSurface: Color,
    chipsIn: Float,
    fast: FastText,
) {
    val fadeIn = androidx.compose.animation.core.FastOutSlowInEasing.transform(chipsIn)
    val rise = (1f - fadeIn) * 6.dp.toPx()
    // Event bars, lane by lane; a day whose events do not all fit ends in "+N".
    val shownLanes = g.lanes
    // A column whose events need more lanes than fit keeps its last lane for "+N".
    val needed = IntArray(7)
    for (b in bars) for (c in b.firstCol..b.lastCol) needed[c] = maxOf(needed[c], b.lane + 1)
    val limit = IntArray(7) { if (needed[it] > shownLanes) shownLanes - 1 else shownLanes }
    val hiddenPerCol = IntArray(7)
    for (b in bars) {
        if ((b.firstCol..b.lastCol).any { b.lane >= limit[it] }) {
            for (c in b.firstCol..b.lastCol) hiddenPerCol[c]++
            continue
        }
        // The last day it touches: an all-day event ends at the next midnight, which is not a day it covers.
        val past = b.instance.endDay < today
        val paint = chipPaint(b.instance, style.chipStyle, surface, onSurface, past, style.dimPast)
        val left = g.gutter + b.firstCol * g.cellW + if (b.startsBefore) 0f else g.inset
        val right = g.gutter + (b.lastCol + 1) * g.cellW - if (b.endsAfter) 0f else g.inset
        val y = g.laneTop(r, b.lane) + rise
        val w = right - left
        val corner = CornerRadius(minOf(style.corner * 0.6f, 4f).dp.toPx())
        val isSpan = b.instance.allDay || b.instance.spansDays
        val chipStyle = if (isSpan && style.chipStyle == ChipStyle.DOT) ChipStyle.TINTED else style.chipStyle
        val p0 = if (chipStyle != style.chipStyle) chipPaint(b.instance, chipStyle, surface, onSurface, past, style.dimPast) else paint
        val p = if (fadeIn >= 1f) p0 else p0.copy(fill = p0.fill.copy(alpha = p0.fill.alpha * fadeIn), stripe = p0.stripe.copy(alpha = p0.stripe.alpha * fadeIn), border = p0.border?.let { it.copy(alpha = it.alpha * fadeIn) })
        var textLeft = left + 4.dp.toPx()
        when (chipStyle) {
            ChipStyle.FILLED -> drawRoundRect(p.fill, Offset(left, y), Size(w, g.laneH), corner)
            ChipStyle.TINTED -> {
                drawRoundRect(p.fill, Offset(left, y), Size(w, g.laneH), corner)
                if (!b.startsBefore) drawRoundRect(p.stripe, Offset(left, y), Size(3.dp.toPx(), g.laneH), corner)
                textLeft += 2.dp.toPx()
            }
            ChipStyle.OUTLINED -> drawRoundRect(
                p.border ?: p.stripe, Offset(left + 0.5f, y + 0.5f), Size(w - 1f, g.laneH - 1f), corner,
                style = Stroke(1.2.dp.toPx(), pathEffect = if (p.dashed) PathEffect.dashPathEffect(floatArrayOf(6f, 4f)) else null),
            )
            ChipStyle.DOT -> {
                drawCircle(p.stripe, 3.dp.toPx(), Offset(left + 4.dp.toPx(), y + g.laneH / 2f))
                textLeft += 6.dp.toPx()
            }
        }
        if (style.patterns) drawPattern(b.instance, Offset(left, y), Size(w, g.laneH), p.stripe)
        val label = buildString {
            if (style.showTimesInMonth && !b.instance.allDay && !b.startsBefore) append(shortTime(b.instance.startLocal.toLocalTime(), style.use24h)).append(' ')
            b.instance.icon?.let { append(it).append(' ') }
            append(chipTitle(b.instance, "·"))
        }
        // Cut at the chip's edge rather than spent on "...": in a narrow cell every letter counts.
        if (style.chipLines == 1) {
            // One line: drawn straight with a paint, no paragraph laid out, so a new page draws quickly.
            val sizePx = chipText.fontSize.toPx()
            with(fast) { draw(label, textLeft, y + (g.laneH - height(sizePx)) / 2f, right - 2.dp.toPx(), sizePx, p.text, strike = p.strike, alpha = fadeIn) }
        } else {
            val avail = (right - textLeft - 2.dp.toPx()).toInt().coerceAtLeast(1)
            val t = measurer.measure(
                label,
                chipText.copy(color = p.text.copy(alpha = p.text.alpha * fadeIn), textDecoration = if (p.strike) TextDecoration.LineThrough else null),
                overflow = TextOverflow.Clip, softWrap = true, maxLines = style.chipLines, constraints = Constraints(maxWidth = avail),
            )
            clipRect(left, y, right, y + g.laneH) { drawText(t, topLeft = Offset(textLeft, y + (g.laneH - t.size.height) / 2f)) }
        }
    }
    // "+N" where lanes ran out.
    if (shownLanes > 0) for (c in 0 until 7) {
        val n = hiddenPerCol[c]
        if (n == 0) continue
        val y = g.laneTop(r, shownLanes - 1)
        val t = measurer.measure("+$n", chipText.copy(color = onSurface.copy(alpha = 0.7f * fadeIn), fontWeight = FontWeight.SemiBold))
        drawText(t, topLeft = Offset(g.gutter + c * g.cellW + 5.dp.toPx(), y + rise + (g.laneH - t.size.height) / 2f))
    }
}

/** A short time, "9:30" or "9:30p" style in 12-hour mode, to save space in a cell. */
fun shortTime(t: kotlinx.datetime.LocalTime, use24h: Boolean): String = if (use24h) {
    "%d:%02d".format(t.hour, t.minute)
} else {
    val h = if (t.hour % 12 == 0) 12 else t.hour % 12
    (if (t.minute == 0) "$h" else "%d:%02d".format(h, t.minute)) + if (t.hour < 12) "a" else "p"
}

/** The moon drawn as it looks: a lit disc and a terminator, not an emoji. [phase] is 0 (new) to 7. */
fun DrawScope.drawMoon(center: Offset, r: Float, phase: Int, color: Color) {
    drawCircle(color.copy(alpha = color.alpha * 0.35f), r, center)
    val f = phase / 8f
    val lit = androidx.compose.ui.graphics.Path().apply {
        val k = kotlin.math.cos(2 * Math.PI * f).toFloat()
        val waxing = f <= 0.5f
        val rect = androidx.compose.ui.geometry.Rect(center.x - r, center.y - r, center.x + r, center.y + r)
        // Half disc on the lit side, then an ellipse that adds or removes the rest.
        arcTo(rect, if (waxing) -90f else 90f, 180f, true)
        val ex = r * k
        val ellipse = androidx.compose.ui.geometry.Rect(center.x - kotlin.math.abs(ex), center.y - r, center.x + kotlin.math.abs(ex), center.y + r)
        arcTo(ellipse, if (waxing) 90f else -90f, if (k > 0) -180f else 180f, false)
        close()
    }
    if (phase != 0) drawPath(lit, color)
}

/** Stripes, dots or hatching from the calendar's id, so two calendars differ by more than hue. */
internal fun DrawScope.drawPattern(i: Instance, at: Offset, size: Size, color: Color) {
    val kind = (i.collectionId % 3).toInt()
    val c = color.copy(alpha = 0.35f)
    clipRect(at.x, at.y, at.x + size.width, at.y + size.height) {
        when (kind) {
            0 -> {
                var x = at.x - size.height
                while (x < at.x + size.width) {
                    drawLine(c, Offset(x, at.y + size.height), Offset(x + size.height, at.y), 1.2f)
                    x += 6.dp.toPx()
                }
            }
            1 -> {
                var x = at.x + 3.dp.toPx()
                while (x < at.x + size.width) {
                    drawCircle(c, 1.dp.toPx(), Offset(x, at.y + size.height - 3.dp.toPx()))
                    x += 5.dp.toPx()
                }
            }
            else -> drawLine(c, Offset(at.x, at.y + size.height - 1.5f), Offset(at.x + size.width, at.y + size.height - 1.5f), 2f)
        }
    }
}

