package com.wasimaster.wmcalendar.ui.grids

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.graphics.graphicsLayer
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.ui.kit.LocalCalendarColors
import com.wasimaster.wmcalendar.ui.kit.LocalMotion
import com.wasimaster.wmcalendar.ui.kit.rememberHaptics
import com.wasimaster.wmsuite.time.atStartOfDay
import com.wasimaster.wmsuite.time.atZone
import com.wasimaster.wmsuite.time.daysBetween
import com.wasimaster.wmsuite.time.minusDays
import com.wasimaster.wmsuite.time.minutesBetween
import com.wasimaster.wmsuite.time.ofEpochDay
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.plusHours
import com.wasimaster.wmsuite.time.plusMinutes
import com.wasimaster.wmsuite.time.toEpochDay
import com.wasimaster.wmsuite.time.value
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toJavaDayOfWeek
import java.time.format.TextStyle as JTextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** What a drag on the grid is doing right now. */
@Immutable
data class GridDrag(
    val kind: Kind,
    val instance: Instance?,
    val day: LocalDate,
    val startMin: Int,
    val endMin: Int,
    val allDay: Boolean = false,
) {
    enum class Kind { CREATE, MOVE, RESIZE }
}

/** The second zone shown in the gutter, with its label. */
@Immutable
data class SecondZone(val label: String, val zone: TimeZone, val home: TimeZone)

/**
 * Day, N-day and week views: one drawn plane of days and hours. Scroll and swipe with one
 * finger, pinch to change the hour height, long-press empty time to draw a new event, long-press
 * an event to lift it and carry it anywhere (another day, the all-day strip), or its lower edge
 * to change its length. Everything is drawn, so a scroll or a pinch frame recomposes nothing.
 */
@Suppress("LongMethod", "CyclomaticComplexMethod", "LongParameterList")
@Composable
fun TimeGrid(
    state: TimeGridState,
    instances: List<Instance>,
    today: LocalDate,
    now: LocalDateTime,
    style: GridStyle,
    marks: (LocalDate) -> DayMarks?,
    onEventTap: (Instance) -> Unit,
    onSlotTap: (LocalDateTime) -> Unit,
    onCreate: (LocalDate, Int, Int, Boolean) -> Unit,
    onMove: (Instance, LocalDate, Int, Boolean) -> Unit,
    onResize: (Instance, LocalDate, Int) -> Unit,
    onDayHeaderTap: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
    dragLocked: Boolean = false,
    defaultLength: Int = 60,
    secondZone: SecondZone? = null,
    tapEmptyCreates: Boolean = false,
    /** A right click: the event under the pointer, if any, and the slot it is in. */
    onSecondary: ((Instance?, LocalDateTime?) -> Unit)? = null,
    /** A drop with Ctrl held: a copy goes there and the original stays. */
    onCopy: ((Instance, LocalDate, Int, Boolean) -> Unit)? = null,
    /** A drop with Shift held: the events right after it move along. */
    onShiftMove: ((Instance, LocalDate, Int, Boolean) -> Unit)? = null,
    /** Dashed outlines where events used to be before something else moved them. */
    ghosts: List<GhostBlock> = emptyList(),
    /** How often each hour is busy in a usual week, 0 to 1: seven rows from Monday, 24 hours each. */
    usual: List<FloatArray>? = null,
    /** A tap on "+N": the day, and every event it stands for. Without it the tap opens the first of them. */
    onMoreTap: ((LocalDate, List<Instance>) -> Unit)? = null,
    /** What TalkBack reads for a day and its events. Without it the grid gives screen readers nothing. */
    describeDay: ((LocalDate, List<Instance>) -> String)? = null,
    /** An event's name in a day's list of actions, which opens it. */
    describeEvent: ((Instance) -> String)? = null,
) {
    val density = LocalDensity.current
    val motion = LocalMotion.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val measurer = rememberLastingMeasurer("grid", 1024)
    val colors = MaterialTheme.colorScheme
    val cal = LocalCalendarColors.current
    val typo = MaterialTheme.typography
    var drag by remember { mutableStateOf<GridDrag?>(null) }
    var pointer by remember { mutableStateOf<Offset?>(null) }

    // Per-day placements, laid out once per list and kept while scrolling.
    val placedCache = remember(instances, style.overlap, style.maxColumns) { HashMap<LocalDate, List<Placed>>() }
    fun placed(day: LocalDate) = placedCache.getOrPut(day) { TimelineLayout.layout(instances, day, style.overlap, style.maxColumns) }
    // What each day holds before the first hour shown and after the last, for the marks at the grid's edges.
    val outsideCache = remember(instances, style.overlap, style.maxColumns, style.firstHour, style.lastHour) { HashMap<LocalDate, Pair<List<Instance>, List<Instance>>>() }
    fun outside(day: LocalDate) = outsideCache.getOrPut(day) { TimelineLayout.outsideHours(placed(day), style.firstHour, style.lastHour) }

    val latest by rememberUpdatedState(Triple(instances, style, dragLocked))
    val motionNow by rememberUpdatedState(motion)
    val cbTap by rememberUpdatedState(onEventTap)
    val cbSlot by rememberUpdatedState(onSlotTap)
    val cbCreate by rememberUpdatedState(onCreate)
    val cbMove by rememberUpdatedState(onMove)
    val cbResize by rememberUpdatedState(onResize)
    val cbHeader by rememberUpdatedState(onDayHeaderTap)
    val cbSecondary by rememberUpdatedState(onSecondary)
    val cbCopy by rememberUpdatedState(onCopy)
    val cbShift by rememberUpdatedState(onShiftMove)
    val cbMore by rememberUpdatedState(onMoreTap)
    var ctrlHeld by remember { mutableStateOf(false) }
    var shiftHeld by remember { mutableStateOf(false) }
    var hovering by remember { mutableStateOf(false) }
    /** The all-day strip opened to show every lane, rather than two and a "+N" per day. */
    var allDayOpen by remember { mutableStateOf(false) }
    // How far the strip has opened, 0 to 1: the lanes below the second slide out from under the body, the "+N" fade away.
    val openness = remember { Animatable(0f) }
    LaunchedEffect(allDayOpen) { openness.animateTo(if (allDayOpen) 1f else 0f, if (allDayOpen) motion.enter(340) else motion.exit(240)) }

    BoxWithConstraints(modifier) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val gutter = with(density) { (if (secondZone != null) 88.dp else 52.dp).toPx() }
        // Tall enough for the day's name and number, and a bar's title, in large text too.
        val headerH = with(density) {
            maxOf(58.dp.toPx(), 5.dp.toPx() + measurer.measure("M", typo.labelMedium).size.height + 2.dp.toPx() + measurer.measure("30", typo.titleLarge.copy(fontSize = 21.sp)).size.height + 6.dp.toPx())
        }
        val laneH = with(density) { maxOf(27.dp.toPx(), measurer.measure("M", typo.labelLarge).size.height + 7.dp.toPx()) }
        // Where the first lane of the all-day strip starts, as the bars are drawn.
        val laneTop = headerH + with(density) { 4.dp.toPx() }
        // All-day strip: the lanes the visible days need, at most three before it scrolls into "+N".
        // Derived, so a swipe recomposes only when a day enters or leaves, not every frame.
        val visible by remember(state) { derivedStateOf { state.visible } }
        val spanBars = remember(instances, visible.first, visible.days) {
            WeekSpanLayout.layout(instances, visible.first, visible.days + 1, spansOnly = true)
        }
        // Only the days on screen count: a bar on the day just past the edge must not fold the strip.
        val needed = spanBars.filter { it.firstCol < visible.days }.maxOfOrNull { it.lane + 1 } ?: 0
        // Two lanes, then a row of "+N" under each day that has more; a tap opens them all.
        val canFold = needed > 2
        val open = if (canFold) openness.value else 1f
        val full = needed.coerceAtMost(8)
        // Lanes shown, fractional while the strip opens or folds.
        val shownLanes = if (canFold) 2f + (full - 2) * open else full.toFloat()
        val lanes = kotlin.math.ceil(shownLanes - 0.001f).toInt()
        val moreH = if (canFold) with(density) { maxOf(20.dp.toPx(), measurer.measure("+9", typo.labelMedium).size.height + 4.dp.toPx()) } else 0f
        val allDayH = if (full == 0) with(density) { 6.dp.toPx() } else shownLanes * laneH + moreH + with(density) { 8.dp.toPx() }
        val moreTop = headerH + 4f * density.density + shownLanes * laneH
        val bodyTop = headerH + allDayH
        val bodyH = (h - bodyTop).coerceAtLeast(1f)
        val hourPx = with(density) { state.hourHeightDp.dp.toPx() }
        val hours = (style.lastHour - style.firstHour).coerceAtLeast(1)
        val contentH = hours * hourPx
        state.maxScrollY = (contentH - bodyH).coerceAtLeast(0f)
        // Unobserved: scrolling is read in draw, and must not recompose this every frame.
        Snapshot.withoutReadObservation {
            if (state.scrollY < 0f) state.scrollY = ((state.scrollToHour - style.firstHour) * hourPx).coerceIn(0f, state.maxScrollY)
            else if (state.scrollY > state.maxScrollY) state.scrollY = state.maxScrollY
        }

        val geo = GridGeo(w, gutter, headerH, allDayH, bodyTop, hourPx, style.firstHour, state)
        // The marks for events outside the hours shown: a chevron and a count, in a pill at the column's edge.
        val markText = typo.labelSmall
        val markH = with(density) { maxOf(18.dp.toPx(), measurer.measure("9", markText).size.height + 4.dp.toPx()) }
        val markW = with(density) { maxOf(30.dp.toPx(), measurer.measure("99", markText).size.width + 20.dp.toPx()) }
        val markPad = with(density) { 3.dp.toPx() }
        // What a tap reads when it lands: the gesture loop outlives this composition, so it must not keep these from the first one.
        val live by rememberUpdatedState(
            GridLive(
                geo, spanBars, bodyTop, canFold, moreTop, lanes, visible.first, bodyH, hours, full,
                headerH = headerH, laneH = laneH, laneTop = laneTop, defaultLength = defaultLength, tapEmptyCreates = tapEmptyCreates,
                lastHour = style.lastHour, markW = markW, markH = markH, markPad = markPad,
                outside = { d: LocalDate -> outside(d) },
            ) { d: LocalDate -> placed(d) },
        )
        // Where the grid's events are now, asked for only when the view is about to change: for the morph.
        val registry = LocalMorph.current
        val placedAt = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
        val tile = cal.tile
        val ink = colors.onSurface
        val blockSp = typo.labelMedium.fontSize.value
        val barSp = typo.labelLarge.fontSize.value
        val styleNow by rememberUpdatedState(style)
        val pulse = LocalTodayPulse.current
        val morphProvider = remember(registry) {
            {
                val out = LinkedHashMap<String, MorphItem>()
                val coords = placedAt[0]
                if (registry != null && coords != null) {
                    val lv = live
                    val g = lv.geo
                    val st = styleNow
                    val gap = with(density) { 1.5.dp.toPx() }
                    val two = with(density) { 2.dp.toPx() }
                    val corner = with(density) { minOf(st.corner * 0.6f, 4f).dp.toPx() }
                    for (b in lv.spanBars) {
                        if (b.lane >= lv.lanes) continue
                        val x0 = g.xOf(lv.first.plusDays(b.firstCol.toLong())) + two
                        val x1 = g.xOf(lv.first.plusDays(b.lastCol.toLong() + 1)) - two
                        val y = lv.headerH + 2 * two + b.lane * lv.laneH
                        val p = chipPaint(b.instance, if (st.chipStyle == ChipStyle.DOT) ChipStyle.TINTED else st.chipStyle, tile, ink, false, st.dimPast)
                        val r = androidx.compose.ui.geometry.Rect(maxOf(x0, g.gutter), y, x1, y + lv.laneH - 1.5f * two)
                        if (r.width > 0f) registry.toContainer(coords, r)?.let { out.putIfAbsent(morphKey(b.instance), MorphItem(it, p.fill, p.text, chipTitle(b.instance, ""), corner, barSp)) }
                    }
                    val firstDay = floor(state.position.value).toLong()
                    val lastDay = ceil(state.position.value + state.daysVisible.value).toLong()
                    for (e in firstDay until lastDay) {
                        val d = LocalDate.ofEpochDay(e)
                        val x0 = g.xOf(d)
                        for (pl in lv.placed(d)) {
                            if (pl.hidden.isNotEmpty()) continue
                            val left = x0 + pl.left * g.colW + gap
                            val right = x0 + (pl.left + pl.width) * g.colW - gap * 2
                            val top = maxOf(g.yOf(pl.startMin) + gap / 2, lv.bodyTop)
                            val bottom = minOf(g.yOf(pl.endMin) - gap / 2, coords.size.height.toFloat())
                            if (bottom <= top || right <= maxOf(left, g.gutter)) continue
                            val p = chipPaint(pl.instance, st.chipStyle, tile, ink, false, st.dimPast)
                            val fill = if (p.fill.alpha < 0.1f) p.stripe.copy(alpha = 0.3f) else p.fill
                            registry.toContainer(coords, androidx.compose.ui.geometry.Rect(maxOf(left, g.gutter), top, right, bottom))?.let {
                                out.putIfAbsent(morphKey(pl.instance), MorphItem(it, fill, p.text, chipTitle(pl.instance, ""), corner, blockSp))
                            }
                        }
                    }
                }
                out as Map<String, MorphItem>
            }
        }
        MorphSource(true, morphProvider)
        // What is under a mouse pointer, read fresh each time: for the hand cursor and right clicks.
        val mouseHit by rememberUpdatedState { p: Offset ->
            when {
                p.y < headerH -> null
                p.y < bodyTop -> geo.barAt(p, spanBars, laneH, visible.first, lanes, laneTop)
                // A "+N" block is no one event: a right click there is on the slot.
                else -> geo.dayAt(p.x)?.let { d -> geo.blockAt(p, d, placed(d))?.takeIf { it.hidden.isEmpty() }?.instance }
            }
        }
        val mouseSlot by rememberUpdatedState { p: Offset ->
            if (p.y < bodyTop) null else geo.dayAt(p.x)?.atStartOfDay()?.plusMinutes(TimelineLayout.snap(geo.minuteAt(p.y), style.snapMinutes).toLong())
        }

        // Edge auto-scroll while something is being carried.
        LaunchedEffect(drag != null) {
            if (drag == null) return@LaunchedEffect
            var dwell = 0L
            var last = 0L
            while (true) {
                withFrameNanos { t ->
                    val dt = if (last == 0L) 0f else (t - last) / 1e9f
                    last = t
                    val p = pointer ?: return@withFrameNanos
                    val edge = with(density) { 28.dp.toPx() }
                    if (p.y < bodyTop + edge && p.y > bodyTop) state.scrollY = (state.scrollY - 900f * dt).coerceIn(0f, state.maxScrollY)
                    if (p.y > h - edge) state.scrollY = (state.scrollY + 900f * dt).coerceIn(0f, state.maxScrollY)
                    val atEdge = p.x > w - edge || (p.x < gutter + edge && p.x > gutter)
                    if (atEdge) {
                        dwell += (dt * 1000).toLong()
                        if (dwell > 550) {
                            dwell = 0
                            val dir = if (p.x > w - edge) 1 else -1
                            scope.launch { state.position.animateTo(state.position.value + dir * maxOf(1f, floor(state.daysVisible.value)), motionNow.glide()) }
                            haptics.page()
                        }
                    } else dwell = 0
                }
            }
        }

        Canvas(
            Modifier.fillMaxSize()
                // Scrolling redraws the grid every frame: a layer keeps that from re-recording what is around it.
                .graphicsLayer()
                .onGloballyPositioned { placedAt[0] = it }
                .pointerHoverIcon(if (hovering) PointerIcon.Hand else PointerIcon.Default)
                .pointerInput(state) {
                    // Mouse only: hover, and the right button, which opens a menu rather than a gesture.
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                            ctrlHeld = ev.keyboardModifiers.isCtrlPressed || ev.keyboardModifiers.isMetaPressed
                            shiftHeld = ev.keyboardModifiers.isShiftPressed
                            val c = ev.changes.firstOrNull() ?: continue
                            if (c.type != PointerType.Mouse) continue
                            when (ev.type) {
                                PointerEventType.Move, PointerEventType.Enter -> hovering = mouseHit(c.position) != null
                                PointerEventType.Exit -> hovering = false
                                PointerEventType.Press -> if (ev.buttons.isSecondaryPressed) cbSecondary?.let { f ->
                                    f(mouseHit(c.position), mouseSlot(c.position))
                                    ev.changes.forEach { it.consume() }
                                }
                                else -> Unit
                            }
                        }
                    }
                }
                .pointerInput(state) {
                val slop = viewConfiguration.touchSlop
                val longPress = viewConfiguration.longPressTimeoutMillis
                // The vertical fling still running, stopped by the next touch so it does not fight the finger.
                var fling: kotlinx.coroutines.Job? = null
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    fling?.cancel()
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    var pastSlop = false
                    var horizontal = false
                    var pinching = false
                    var pinchStartSpan = 0f
                    var pinchStartHour = 0f
                    var lifted = false
                    var grabOffsetMin = 0
                    // Days between a lifted all-day bar's first day and the day it was picked up on.
                    var grabDays = 0L
                    // What was lifted, so a drop where it was picked up changes nothing.
                    var liftedFrom: GridDrag? = null
                    val startPos = down.position
                    val startPosition = state.position.targetValue
                    val (insts, st, locked) = latest
                    // Wait for a long press, a move past slop, a second finger, or a lift.
                    val firstPhase = withTimeoutOrNull(longPress) {
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Main)
                            val pressed = ev.changes.filter { it.pressed }
                            if (pressed.isEmpty()) return@withTimeoutOrNull "up"
                            if (pressed.size >= 2) return@withTimeoutOrNull "pinch"
                            val c = pressed.first()
                            tracker.addPosition(c.uptimeMillis, c.position)
                            if ((c.position - startPos).getDistance() > slop) return@withTimeoutOrNull "move"
                        }
                        @Suppress("UNREACHABLE_CODE") "up"
                    }
                    when (firstPhase) {
                        "up" -> {
                            // A tap.
                            val p = startPos
                            val lv = live
                            val geo = lv.geo
                            when {
                                p.y < lv.headerH -> geo.dayAt(p.x)?.let { cbHeader(it) }
                                p.y < lv.bodyTop -> {
                                    // Opened, the row under the lanes lists what still did not fit in them.
                                    val beyond = if (allDayOpen && lv.canFold && p.y >= lv.moreTop) geo.dayAt(p.x)?.let { d ->
                                        val col = d.toEpochDay() - lv.first.toEpochDay()
                                        d to lv.spanBars.filter { it.lane >= lv.full && col in it.firstCol..it.lastCol }.map { it.instance }
                                    } else null
                                    val more = cbMore
                                    if (beyond != null && beyond.second.isNotEmpty() && more != null) { more(beyond.first, beyond.second); return@awaitEachGesture }
                                    if (lv.canFold && (p.y >= lv.moreTop || p.x < geo.gutter)) { allDayOpen = !allDayOpen; haptics.click(); return@awaitEachGesture }
                                    val bar = geo.barAt(p, lv.spanBars, lv.laneH, lv.first, lv.lanes, lv.laneTop)
                                    if (bar != null) cbTap(bar) else geo.dayAt(p.x)?.let { cbHeader(it) }
                                }
                                else -> {
                                    val more = cbMore
                                    // A mark for the events before the first hour or after the last: they are listed, as a "+N" lists its own.
                                    lv.markAt(p)?.let { (d, list) ->
                                        if (more != null) more(d, list) else cbTap(list.first())
                                        return@awaitEachGesture
                                    }
                                    val hit = geo.dayAt(p.x)?.let { d -> geo.blockAt(p, d, lv.placed(d)) }
                                    if (hit != null && hit.hidden.isNotEmpty() && more != null) {
                                        // "+N": every event it stands for, not only the first.
                                        more(hit.day, hit.hidden)
                                    } else if (hit != null) {
                                        cbTap(hit.instance)
                                    } else {
                                        val d = geo.dayAt(p.x) ?: return@awaitEachGesture
                                        // Under the last hour shown there is no time to tap.
                                        if (p.y > geo.yOf(lv.lastHour * 60)) return@awaitEachGesture
                                        // Never 24:00, which is the next day.
                                        val m = TimelineLayout.snap(geo.minuteAt(p.y), st.snapMinutes).coerceIn(0, 24 * 60 - st.snapMinutes)
                                        if (lv.tapEmptyCreates && !locked) cbCreate(d, m, m + lv.defaultLength, false)
                                        else cbSlot(d.atStartOfDay().plusMinutes(m.toLong()))
                                    }
                                }
                            }
                            return@awaitEachGesture
                        }
                        "pinch" -> pinching = true
                        "move" -> pastSlop = true
                        null -> {
                            // Long press: lift an event, or start drawing a new one.
                            // Read fresh: this gesture loop outlives the composition that started it.
                            val lv = live
                            val geo = lv.geo
                            if (locked || startPos.y < lv.headerH) return@awaitEachGesture
                            // A mark is no event and no time: nothing to lift or draw from it.
                            if (startPos.y >= lv.bodyTop && lv.markAt(startPos) != null) return@awaitEachGesture
                            val d = geo.dayAt(startPos.x) ?: return@awaitEachGesture
                            val hit = if (startPos.y >= lv.bodyTop) geo.blockAt(startPos, d, lv.placed(d)) else null
                            val bar = if (startPos.y in lv.headerH..lv.bodyTop) geo.barAt(startPos, lv.spanBars, lv.laneH, lv.first, lv.lanes, lv.laneTop) else null
                            val m = geo.minuteAt(startPos.y)
                            when {
                                // A "+N" block stands for several events: there is no one event to lift.
                                hit != null && hit.hidden.isNotEmpty() -> return@awaitEachGesture
                                hit != null && !hit.instance.readOnly -> {
                                    val nearBottom = geo.yOf(hit.endMin) - startPos.y < with(density) { 14.dp.toPx() }
                                    drag = if (nearBottom) {
                                        GridDrag(GridDrag.Kind.RESIZE, hit.instance, d, hit.startMin, hit.endMin)
                                    } else {
                                        // A piece of an event that runs over midnight carries the whole event, from its real start.
                                        val dayStart = d.atStartOfDay()
                                        val s0 = if (hit.continuesBefore) dayStart.minutesBetween(hit.instance.startLocal).toInt() else hit.startMin
                                        val e0 = if (hit.continuesBefore || hit.continuesAfter) maxOf(s0, dayStart.minutesBetween(hit.instance.endLocal).toInt()) else hit.endMin
                                        grabOffsetMin = m - s0
                                        GridDrag(GridDrag.Kind.MOVE, hit.instance, d, s0, e0)
                                    }
                                    haptics.lift()
                                }
                                bar != null && !bar.readOnly -> {
                                    grabDays = bar.startDay.daysBetween(d).coerceAtLeast(0)
                                    drag = GridDrag(GridDrag.Kind.MOVE, bar, d, 0, 0, allDay = true)
                                    haptics.lift()
                                }
                                hit == null && startPos.y >= lv.bodyTop && startPos.y <= geo.yOf(lv.lastHour * 60) -> {
                                    val s = TimelineLayout.snap(m, st.snapMinutes).coerceIn(0, 24 * 60 - st.snapMinutes)
                                    drag = GridDrag(GridDrag.Kind.CREATE, null, d, s, (s + lv.defaultLength).coerceAtMost(24 * 60))
                                    haptics.lift()
                                }
                                else -> return@awaitEachGesture
                            }
                            lifted = true
                            liftedFrom = drag
                            pointer = startPos
                            state.interacting = true
                        }
                    }
                    state.interacting = true
                    var lastStep = Int.MIN_VALUE
                    try {
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Main)
                            val pressed = ev.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break
                            if (!lifted && pressed.size >= 2) {
                                val a = pressed[0].position
                                val b = pressed[1].position
                                val span = abs(a.y - b.y).coerceAtLeast(1f)
                                if (!pinching) {
                                    pinching = true
                                    pinchStartSpan = span
                                    pinchStartHour = state.hourHeightDp
                                } else if (pinchStartSpan == 0f) {
                                    pinchStartSpan = span
                                    pinchStartHour = state.hourHeightDp
                                }
                                val focusY = (a.y + b.y) / 2f
                                // From the hour height now, not the one this loop started with: the grid may not have recomposed since the last step.
                                val lv = live
                                val g0 = lv.geo
                                val curPx = with(density) { state.hourHeightDp.dp.toPx() }
                                val minute = (focusY - g0.bodyTop + state.scrollY) / curPx * 60f + g0.firstHour * 60
                                val next = (pinchStartHour * span / pinchStartSpan).coerceIn(MIN_HOUR_DP, MAX_HOUR_DP)
                                if (next != state.hourHeightDp) {
                                    state.hourHeightDp = next
                                    val newPx = with(density) { next.dp.toPx() }
                                    val newMax = (lv.hours * newPx - lv.bodyH).coerceAtLeast(0f)
                                    state.scrollY = ((minute - g0.firstHour * 60) / 60f * newPx - (focusY - g0.bodyTop)).coerceIn(0f, newMax)
                                }
                                ev.changes.forEach { it.consume() }
                                continue
                            }
                            if (pinching) {
                                ev.changes.forEach { it.consume() }
                                continue
                            }
                            val c = pressed.first()
                            tracker.addPosition(c.uptimeMillis, c.position)
                            val delta = c.positionChange()
                            if (lifted) {
                                pointer = c.position
                                val cur = drag ?: break
                                val lv = live
                                val geo = lv.geo
                                val day = geo.dayAt(c.position.x) ?: cur.day
                                val m = geo.minuteAt(c.position.y)
                                val step = st.snapMinutes
                                drag = when (cur.kind) {
                                    GridDrag.Kind.CREATE -> {
                                        // The slot first pressed stays one end, wherever the finger goes and comes back.
                                        val first = liftedFrom ?: cur
                                        val anchor = first.startMin
                                        val sm = TimelineLayout.snap(m, step)
                                        if (sm >= anchor) cur.copy(startMin = anchor, endMin = maxOf(anchor + step, sm).coerceAtMost(24 * 60))
                                        else cur.copy(startMin = sm.coerceAtLeast(0), endMin = maxOf(first.endMin, anchor + step))
                                    }
                                    GridDrag.Kind.RESIZE -> cur.copy(day = cur.day, endMin = maxOf(cur.startMin + step, TimelineLayout.snap(m, step)).coerceAtMost(24 * 60))
                                    GridDrag.Kind.MOVE -> {
                                        val toAllDay = c.position.y in lv.headerH..lv.bodyTop
                                        if (toAllDay) cur.copy(day = day, allDay = true)
                                        else {
                                            // A bar from the all-day strip has no length of its own here: it gets the default one.
                                            val len = if (cur.instance?.allDay == true) lv.defaultLength else (cur.endMin - cur.startMin).takeIf { it > 0 } ?: lv.defaultLength
                                            // An event carried from before midnight may still start the day before.
                                            val s = TimelineLayout.snap(m - grabOffsetMin, step).coerceIn(minOf(0, step - len), 24 * 60 - step)
                                            cur.copy(day = day, startMin = s, endMin = s + len, allDay = false)
                                        }
                                    }
                                }
                                val now2 = drag!!
                                val key = now2.startMin * 31 + now2.endMin + now2.day.toEpochDay().toInt() * 7919 + (if (now2.allDay) 1 else 0)
                                if (key != lastStep) {
                                    if (lastStep != Int.MIN_VALUE) haptics.tick()
                                    lastStep = key
                                }
                                c.consume()
                                continue
                            }
                            if (!pastSlop) {
                                if ((c.position - startPos).getDistance() > slop) pastSlop = true else continue
                            }
                            if (lastStep == Int.MIN_VALUE) {
                                val total = c.position - startPos
                                horizontal = abs(total.x) > abs(total.y)
                                lastStep = 0
                            }
                            if (horizontal) {
                                val colW = live.geo.colW
                                scope.launch { state.position.snapTo(state.position.value - delta.x / colW) }
                            } else {
                                state.scrollY = (state.scrollY - delta.y).coerceIn(0f, state.maxScrollY)
                            }
                            c.consume()
                        }
                    } finally {
                        state.interacting = false
                    }
                    // Released.
                    val v = tracker.calculateVelocity()
                    val finished = drag
                    if (lifted && finished != null && finished.kind != GridDrag.Kind.CREATE && finished == liftedFrom) {
                        // Put down where it was picked up: nothing moved, so nothing is proposed.
                        drag = null
                        pointer = null
                    } else if (lifted && finished != null) {
                        drag = null
                        pointer = null
                        // A bar picked up by a later day keeps that grip: its first day moves by as much as the day under the finger.
                        val dropDay = if (finished.allDay && liftedFrom?.allDay == true) finished.day.minusDays(grabDays) else finished.day
                        when (finished.kind) {
                            GridDrag.Kind.CREATE -> cbCreate(finished.day, finished.startMin, finished.endMin, false)
                            GridDrag.Kind.RESIZE -> finished.instance?.let { cbResize(it, finished.day, finished.endMin) }
                            GridDrag.Kind.MOVE -> finished.instance?.let {
                                val copy = cbCopy
                                val shift = cbShift
                                if (ctrlHeld && copy != null) copy(it, dropDay, finished.startMin, finished.allDay)
                                else if (shiftHeld && shift != null) shift(it, dropDay, finished.startMin, finished.allDay)
                                else cbMove(it, dropDay, finished.startMin, finished.allDay)
                            }
                        }
                        haptics.confirm()
                    } else if (pastSlop && !pinching) {
                        if (horizontal) {
                            val colW = live.geo.colW
                            val from = state.position.value
                            val projected = from - v.x / colW * 0.18f
                            val target = state.settle(projected, startPosition)
                            scope.launch { state.position.animateTo(target, motionNow.glide(), initialVelocity = -v.x / colW) }
                        } else {
                            fling = scope.launch {
                                val a = Animatable(state.scrollY)
                                a.updateBounds(0f, state.maxScrollY)
                                a.animateDecay(-v.y, exponentialDecay()) { state.scrollY = value }
                            }
                        }
                    } else if (pinching) {
                        // Hour height settles on a whole dp so text stays crisp.
                        state.hourHeightDp = state.hourHeightDp.roundToInt().toFloat()
                    }
                }
            },
        ) {
            // Reading these here, in draw, keeps scroll and pinch frames out of composition.
            val pos = state.position.value
            val days = state.daysVisible.value
            val first = floor(pos).toLong() - 1
            val last = ceil(pos + days).toLong()
            val g = geo
            // ---- body ----
            drawRect(cal.page)
            // Down to the last hour shown: an event or the now line past it must not be drawn on the page under the hours.
            clipRect(g.gutter, bodyTop, size.width, minOf(size.height, g.yOf(style.lastHour * 60)).coerceAtLeast(bodyTop)) {
                // An hour is a tile with a little of the page around it, as Google Calendar draws it.
                val gap = 1.5.dp.toPx()
                val tileCorner = CornerRadius(minOf(6.dp.toPx(), hourPx / 4f))
                val offHours = androidx.compose.ui.graphics.lerp(cal.tile, cal.page, 0.45f)
                for (e in first..last) {
                    val d = LocalDate.ofEpochDay(e)
                    val x = g.xOf(d)
                    if (x > size.width || x + g.colW < g.gutter) continue
                    val weekend = style.tintWeekends && d.dayOfWeek in style.weekend
                    for (hr in style.firstHour until style.lastHour) {
                        val y0 = g.yOf(hr * 60)
                        if (y0 > size.height || y0 + hourPx < bodyTop) continue
                        val off = style.shadeOffHours && (hr * 60 < style.workStart || hr * 60 >= style.workEnd)
                        var c = if (off) offHours else cal.tile
                        if (weekend) c = androidx.compose.ui.graphics.lerp(c, colors.onSurface, 0.04f)
                        drawRoundRect(c, Offset(x + gap, y0 + gap), Size(g.colW - gap * 2, hourPx - gap * 2), tileCorner)
                    }
                }
                // The usual week, faint behind everything: the hours that are most often busy.
                if (usual != null) for (e in first..last) {
                    val d = LocalDate.ofEpochDay(e)
                    val x = g.xOf(d)
                    if (x > size.width || x + g.colW < g.gutter) continue
                    val row = usual.getOrNull(d.dayOfWeek.value - 1) ?: continue
                    for (hr in style.firstHour until style.lastHour) {
                        val v = row.getOrNull(hr) ?: continue
                        if (v < 0.05f) continue
                        val y0 = g.yOf(hr * 60)
                        drawRect(colors.primary.copy(alpha = 0.10f * v.coerceAtMost(1f)), Offset(x, y0), Size(g.colW, g.yOf(hr * 60 + 60) - y0))
                    }
                }
                // Where moved events used to be.
                for (gh in ghosts) {
                    val x = g.xOf(gh.day)
                    if (x > size.width || x + g.colW < g.gutter) continue
                    val top = g.yOf(gh.startMin)
                    val bottom = g.yOf(gh.endMin.coerceAtLeast(gh.startMin + 15))
                    drawRoundRect(
                        Color(gh.color).copy(alpha = 0.7f), Offset(x + 2.dp.toPx(), top + 1.dp.toPx()), Size(g.colW - 6.dp.toPx(), bottom - top - 2.dp.toPx()),
                        CornerRadius(style.corner.dp.toPx()),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))),
                    )
                }
                // Events.
                for (e in first..last) {
                    val d = LocalDate.ofEpochDay(e)
                    val x = g.xOf(d)
                    if (x > size.width || x + g.colW < g.gutter) continue
                    for (p in placed(d)) {
                        val carried = drag?.instance?.key == p.instance.key && drag?.kind != GridDrag.Kind.CREATE
                        drawBlock(g, d, p, style, measurer, typo.labelMedium, cal.tile, colors.onSurface, today, now, ghost = carried)
                    }
                }
                // Now.
                val nowMin = now.hour * 60 + now.minute
                // Only within the hours shown: before the first or after the last there is no place for it.
                if (style.showNowLine && nowMin >= style.firstHour * 60 && nowMin <= style.lastHour * 60) {
                    // A dot and a line across today only, in the ink colour, as Google Calendar draws now.
                    val ny = g.yOf(nowMin)
                    val tx = g.xOf(today)
                    val ink = colors.onSurface.copy(alpha = 0.85f)
                    drawLine(ink, Offset(tx, ny), Offset(tx + g.colW, ny), 1.5.dp.toPx())
                    drawCircle(ink, 5.dp.toPx(), Offset(tx + 1.dp.toPx(), ny))
                }
                // Events before the first hour shown or after the last: the grid cannot scroll to them, so a mark
                // at the edge of the hours says how many there are, and a tap lists them.
                if (style.firstHour > 0 || style.lastHour < 24) for (e in first..last) {
                    val d = LocalDate.ofEpochDay(e)
                    val x = g.xOf(d)
                    if (x > size.width || x + g.colW < g.gutter) continue
                    val (before, after) = outside(d)
                    for ((list, early) in listOf(before to true, after to false)) {
                        if (list.isEmpty()) continue
                        val r = g.markRect(d, early, style.lastHour, markW, markH, markPad)
                        drawRoundRect(colors.secondaryContainer, r.topLeft, r.size, CornerRadius(r.height / 2f))
                        val ink2 = colors.onSecondaryContainer
                        val cw = 3.5.dp.toPx()
                        val cx = r.left + r.height / 2f + 1.dp.toPx()
                        val cy = r.center.y
                        val dy = if (early) -cw / 2f else cw / 2f
                        val chevron = androidx.compose.ui.graphics.Path().apply { moveTo(cx - cw, cy - dy); lineTo(cx, cy + dy); lineTo(cx + cw, cy - dy) }
                        drawPath(chevron, ink2, style = Stroke(1.5.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
                        val t = measurer.measure(if (list.size > 99) "99+" else list.size.toString(), markText.copy(color = ink2, fontWeight = FontWeight.SemiBold))
                        val tx = maxOf(cx + cw + 2.dp.toPx(), r.right - t.size.width - r.height / 3f)
                        clipRect(r.left, r.top, r.right, r.bottom) { drawText(t, topLeft = Offset(tx, cy - t.size.height / 2f)) }
                    }
                }
                // What is being carried.
                drag?.let { dr ->
                    if (!dr.allDay) {
                        val x = g.xOf(dr.day)
                        val top = g.yOf(dr.startMin)
                        val bottom = g.yOf(dr.endMin)
                        val col = dr.instance?.let { Color(it.color) } ?: colors.primary
                        drawRoundRect(Color.Black.copy(alpha = 0.18f), Offset(x + 3.dp.toPx(), top + 4.dp.toPx()), Size(g.colW - 4.dp.toPx(), bottom - top), CornerRadius(style.corner.dp.toPx()))
                        drawRoundRect(col, Offset(x + 1.dp.toPx(), top), Size(g.colW - 4.dp.toPx(), bottom - top), CornerRadius(style.corner.dp.toPx()))
                        val label = (dr.instance?.title?.ifBlank { null } ?: "") + "\n" + clock(dr.startMin, style.use24h) + " – " + clock(dr.endMin, style.use24h)
                        val t = measurer.measure(label.trim(), typo.labelMedium.copy(color = com.wasimaster.wmcalendar.ui.kit.contentOn(col)), constraints = Constraints(maxWidth = (g.colW - 10.dp.toPx()).toInt().coerceAtLeast(1)), overflow = TextOverflow.Ellipsis, maxLines = 3)
                        clipRect(x, top, x + g.colW, bottom) { drawText(t, topLeft = Offset(x + 5.dp.toPx(), top + 3.dp.toPx())) }
                    }
                }
            }
            // ---- gutter: hours, and the second zone ----
            drawRect(cal.page, Offset(0f, bodyTop), Size(g.gutter, size.height))
            clipRect(0f, bodyTop, g.gutter, size.height) {
                val label = typo.labelSmall.copy(color = colors.onSurfaceVariant)
                for (hr in style.firstHour..style.lastHour) {
                    if (hr == style.firstHour) continue
                    val y = g.yOf(hr * 60)
                    if (y < bodyTop - 20 || y > size.height + 20) continue
                    val t = measurer.measure(clock(hr * 60, style.use24h), label)
                    val colRight = if (secondZone != null) g.gutter / 2f else g.gutter
                    drawText(t, topLeft = Offset(colRight - t.size.width - 6.dp.toPx(), y - t.size.height / 2f))
                    secondZone?.let { z ->
                        // From midnight, as the last line is hour 24, which atTime() refuses. On the day in the middle of the
                        // view, not today: a week past a clock change in either zone reads the offset it will have then.
                        val there = LocalDate.ofEpochDay(floor(pos + days / 2f).toLong()).atStartOfDay().plusHours(hr.toLong()).atZone(z.home).withZoneSameInstant(z.zone).toLocalTime()
                        val t2 = measurer.measure(clock(there.hour * 60 + there.minute, style.use24h), label.copy(color = colors.onSurfaceVariant.copy(alpha = 0.65f)))
                        drawText(t2, topLeft = Offset(g.gutter - t2.size.width - 6.dp.toPx(), y - t2.size.height / 2f))
                    }
                }
            }
            // ---- header and all-day strip ----
            drawRect(cal.page, Offset(0f, 0f), Size(size.width, bodyTop))
            secondZone?.let { z ->
                val t = measurer.measure(z.label, typo.labelSmall.copy(color = colors.onSurfaceVariant), overflow = TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = (g.gutter - 8.dp.toPx()).toInt().coerceAtLeast(1)))
                drawText(t, topLeft = Offset(g.gutter - t.size.width - 6.dp.toPx(), headerH - t.size.height - 4.dp.toPx()))
            }
            clipRect(g.gutter, 0f, size.width, bodyTop) {
                for (e in first..last) {
                    val d = LocalDate.ofEpochDay(e)
                    val x = g.xOf(d)
                    if (x > size.width || x + g.colW < g.gutter) continue
                    drawHeader(d, x, g.colW, headerH, today, measurer, typo.labelMedium, typo.titleLarge, colors.onSurface, colors.onSurfaceVariant, cal, marks(d), pulse?.value ?: 0f)
                }
                for (b in spanBars) {
                    if (b.lane >= lanes) continue
                    val d0 = visible.first.plusDays(b.firstCol.toLong())
                    val x0 = g.xOf(d0) + 2.dp.toPx()
                    val x1 = g.xOf(visible.first.plusDays(b.lastCol.toLong() + 1)) - 2.dp.toPx()
                    val y = headerH + 4.dp.toPx() + b.lane * laneH
                    val carried = drag?.instance?.key == b.instance.key
                    val p = chipPaint(b.instance, if (style.chipStyle == ChipStyle.DOT) ChipStyle.TINTED else style.chipStyle, cal.page, colors.onSurface, b.instance.endDay < today, style.dimPast)
                    // Lanes past the second fade in as they slide out.
                    val a = (if (carried) 0.35f else 1f) * (if (canFold && b.lane >= 2) ((shownLanes - b.lane) ).coerceIn(0f, 1f) else 1f)
                    if (a <= 0f) continue
                    drawRoundRect(p.fill.copy(alpha = p.fill.alpha * a), Offset(x0, y), Size(x1 - x0, laneH - 3.dp.toPx()), CornerRadius(style.corner.dp.toPx() * 0.7f))
                    p.border?.let { drawRoundRect(it, Offset(x0, y), Size(x1 - x0, laneH - 3.dp.toPx()), CornerRadius(style.corner.dp.toPx() * 0.7f), style = Stroke(1.2.dp.toPx())) }
                    val t = measurer.measure(chipTitle(b.instance, ""), typo.labelLarge.copy(color = p.text.copy(alpha = a), fontWeight = FontWeight.Medium), constraints = Constraints(maxWidth = (x1 - x0 - 8.dp.toPx()).toInt().coerceAtLeast(1)), overflow = TextOverflow.Clip, softWrap = false, maxLines = 1)
                    clipRect(x0, y, x1 - 2.dp.toPx(), y + laneH) { drawText(t, topLeft = Offset(x0 + 5.dp.toPx(), y + (laneH - 3.dp.toPx() - t.size.height) / 2f)) }
                }
                // Under each day, how many all-day events the folded strip leaves out; opened, how many
                // are past its last lane, which a tap there lists.
                if (canFold) for (col in 0 until visible.days) {
                    val folded = spanBars.count { it.lane >= 2 && col in it.firstCol..it.lastCol }
                    val beyond = spanBars.count { it.lane >= full && col in it.firstCol..it.lastCol }
                    val x = g.xOf(visible.first.plusDays(col.toLong())) + 6.dp.toPx()
                    for ((n, alpha) in listOf(folded to 1f - (open * 2.5f).coerceAtMost(1f), beyond to open)) {
                        if (n == 0 || alpha <= 0f) continue
                        val t = measurer.measure("+$n", typo.labelMedium.copy(color = colors.onSurfaceVariant.copy(alpha = alpha), fontWeight = FontWeight.SemiBold))
                        drawText(t, topLeft = Offset(x, moreTop + (moreH - t.size.height) / 2f))
                    }
                }
                drag?.takeIf { it.allDay }?.let { dr ->
                    val x = g.xOf(dr.day)
                    drawRoundRect(dr.instance?.let { Color(it.color) } ?: colors.primary, Offset(x + 2.dp.toPx(), headerH + 4.dp.toPx()), Size(g.colW - 4.dp.toPx(), laneH - 3.dp.toPx()), CornerRadius(style.corner.dp.toPx() * 0.7f))
                }
            }
            // The arrow that opens or folds the all-day strip, in the gutter.
            if (canFold) {
                val cx = g.gutter / 2f
                val cy = moreTop + moreH / 2f
                val w = 6.dp.toPx()
                // The arrow turns over as the strip opens.
                val hgt = 3.5.dp.toPx() * (1f - 2f * open)
                val path = androidx.compose.ui.graphics.Path().apply { moveTo(cx - w, cy - hgt / 2f); lineTo(cx, cy + hgt / 2f); lineTo(cx + w, cy - hgt / 2f) }
                drawPath(path, colors.onSurfaceVariant, style = Stroke(2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
            }
        }
        // The canvas says nothing of itself: one node per day shown, laid over its column, for TalkBack and
        // switch access. It reads the day and its events, a double tap opens the day, and each event is opened
        // from the node's actions. Placed at layout, so a swipe moves the nodes without recomposing; built only
        // while a service that reads them is on.
        val describe = describeDay
        if (describe != null && rememberAccessibilityOn()) {
            val eventLabel = describeEvent
            for (e in visible.first.toEpochDay()..visible.last.toEpochDay()) {
                val d = LocalDate.ofEpochDay(e)
                val list = remember(instances, d) {
                    instances.filter { daysWithin(it, d, d) != null }.sortedWith(compareBy({ !it.allDay }, { it.startLocal }))
                }
                androidx.compose.foundation.layout.Box(
                    Modifier
                        .layout { m, c ->
                            val g = live.geo
                            val p = m.measure(Constraints.fixed(g.colW.roundToInt().coerceAtLeast(1), c.maxHeight))
                            layout(p.width, p.height) { p.place(g.xOf(d).roundToInt(), 0) }
                        }
                        .clearAndSetSemantics {
                            contentDescription = describe(d, list)
                            onClick { cbHeader(d); true }
                            if (eventLabel != null && list.isNotEmpty()) {
                                customActions = list.map { i -> CustomAccessibilityAction(eventLabel(i)) { cbTap(i); true } }
                            }
                        },
                )
            }
        }
    }
}

const val MIN_HOUR_DP = 24f
const val MAX_HOUR_DP = 240f

/** "9 AM", "21:00", or "9:30 AM" for a minute of the day. */
fun clock(minute: Int, use24h: Boolean): String {
    // Wrapped into one day, so 24:00 reads as midnight and a minute before it (the day before) as 23:xx.
    val wrapped = Math.floorMod(minute, 24 * 60)
    val h = wrapped / 60
    val m = wrapped % 60
    return if (use24h) "%02d:%02d".format(h, m) else {
        val hh = if (h % 12 == 0) 12 else h % 12
        val suffix = if (h < 12) "AM" else "PM"
        if (m == 0) "$hh $suffix" else "%d:%02d %s".format(hh, m, suffix)
    }
}

/** Where things sit in a time grid at this frame. */
internal class GridGeo(
    val width: Float,
    val gutter: Float,
    val headerH: Float,
    val allDayH: Float,
    val bodyTop: Float,
    val hourPx: Float,
    val firstHour: Int,
    val state: TimeGridState,
) {
    // At least a pixel: a window narrower than the gutter would otherwise divide by zero and land on day ±infinity.
    val colW: Float get() = (width - gutter).coerceAtLeast(1f) / state.daysVisible.value.coerceAtLeast(0.5f)
    fun xOf(d: LocalDate): Float = gutter + (d.toEpochDay() - state.position.value) * colW
    fun dayAt(x: Float): LocalDate? = if (x < gutter) null else LocalDate.ofEpochDay(floor(state.position.value + (x - gutter) / colW).toLong())
    fun yOf(minute: Int): Float = bodyTop + (minute - firstHour * 60) / 60f * hourPx - state.scrollY
    fun minuteAtRaw(y: Float): Float = (y - bodyTop + state.scrollY) / hourPx * 60f + firstHour * 60
    fun minuteAt(y: Float): Int = minuteAtRaw(y).roundToInt().coerceIn(0, 24 * 60)

    /**
     * Where day [d]'s mark for events before the first hour ([early]) or after [lastHour] sits: at
     * the right of its column, just inside the edge of the hours, so it scrolls with them.
     */
    fun markRect(d: LocalDate, early: Boolean, lastHour: Int, w: Float, h: Float, pad: Float): androidx.compose.ui.geometry.Rect {
        val right = xOf(d) + colW - pad
        val width = minOf(w, colW - pad * 2).coerceAtLeast(1f)
        val top = if (early) yOf(firstHour * 60) + pad else yOf(lastHour * 60) - pad - h
        return androidx.compose.ui.geometry.Rect(right - width, top, right, top + h)
    }

    fun blockAt(p: Offset, d: LocalDate, list: List<Placed>): Placed? {
        val x0 = xOf(d)
        // Topmost first: later layers are drawn above.
        return list.sortedByDescending { it.layer }.firstOrNull { b ->
            val l = x0 + b.left * colW
            val r = l + b.width * colW
            p.x in l..r && p.y in yOf(b.startMin)..yOf(b.endMin)
        }
    }

    /**
     * The bar under [p] in the all-day strip. [first] is the day [bars] were laid out from, [lanes]
     * how many lanes are showing (a folded strip hides the rest) and [top] where the first lane starts.
     */
    fun barAt(p: Offset, bars: List<SpanBar>, laneH: Float, first: LocalDate, lanes: Int, top: Float = headerH): Instance? {
        val lane = ((p.y - top) / laneH).toInt()
        if (lane >= lanes) return null
        val col = (dayAt(p.x)?.toEpochDay() ?: return null) - first.toEpochDay()
        return bars.firstOrNull { it.lane == lane && col in it.firstCol..it.lastCol }?.instance
    }
}

@Suppress("LongParameterList")
private fun DrawScope.drawBlock(
    g: GridGeo,
    day: LocalDate,
    p: Placed,
    style: GridStyle,
    measurer: TextMeasurer,
    textStyle: TextStyle,
    surface: Color,
    onSurface: Color,
    today: LocalDate,
    now: LocalDateTime,
    ghost: Boolean,
) {
    val x0 = g.xOf(day)
    val gap = 1.5.dp.toPx()
    val left = x0 + p.left * g.colW + gap
    val right = x0 + (p.left + p.width) * g.colW - gap * 2
    val top = g.yOf(p.startMin) + gap / 2
    val bottom = g.yOf(p.endMin) - gap / 2
    if (bottom < g.bodyTop || top > size.height || right <= left) return
    val past = p.instance.endLocal < now
    val paint = chipPaint(p.instance, style.chipStyle, surface, onSurface, past, style.dimPast)
    val corner = CornerRadius(minOf(style.corner * 0.6f, 4f).dp.toPx())
    val w = right - left
    val hgt = (bottom - top).coerceAtLeast(2f)
    if (ghost) {
        drawRoundRect(paint.stripe.copy(alpha = 0.7f), Offset(left, top), Size(w, hgt), corner, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))))
        return
    }
    if (p.hidden.isNotEmpty()) {
        drawRoundRect(onSurface.copy(alpha = 0.08f), Offset(left, top), Size(w, hgt), corner)
        val t = measurer.measure("+${p.hidden.size}", textStyle.copy(color = onSurface, fontWeight = FontWeight.SemiBold))
        drawText(t, topLeft = Offset(left + (w - t.size.width) / 2f, top + 4.dp.toPx()))
        return
    }
    // Cascaded blocks sit on a lip of the surface so they read as layers.
    if (style.overlap == OverlapLayout.CASCADE && p.layer > 0) drawRoundRect(surface, Offset(left - 1.dp.toPx(), top - 1.dp.toPx()), Size(w + 2.dp.toPx(), hgt + 2.dp.toPx()), corner)
    when (style.chipStyle) {
        ChipStyle.FILLED -> drawRoundRect(paint.fill, Offset(left, top), Size(w, hgt), corner)
        ChipStyle.TINTED, ChipStyle.DOT -> {
            drawRoundRect(if (style.chipStyle == ChipStyle.DOT) paint.stripe.copy(alpha = 0.12f) else paint.fill, Offset(left, top), Size(w, hgt), corner)
            clipRect(left, top, left + 3.5.dp.toPx(), top + hgt) { drawRoundRect(paint.stripe, Offset(left, top), Size(w, hgt), corner) }
        }
        ChipStyle.OUTLINED -> drawRoundRect(paint.border ?: paint.stripe, Offset(left + 0.5f, top + 0.5f), Size(w - 1f, hgt - 1f), corner, style = Stroke(1.3.dp.toPx(), pathEffect = if (paint.dashed) PathEffect.dashPathEffect(floatArrayOf(7f, 5f)) else null))
    }
    if (style.patterns) drawPattern(p.instance, Offset(left, top), Size(w, hgt), paint.stripe)
    val pad = 5.dp.toPx()
    val textLeft = left + if (style.chipStyle == ChipStyle.TINTED || style.chipStyle == ChipStyle.DOT) pad + 2.dp.toPx() else pad
    val maxW = (right - textLeft - 2.dp.toPx()).toInt().coerceAtLeast(1)
    val time = clock(p.startMin, style.use24h) + if (hgt > 3 * textStyle.fontSize.toPx()) " – " + clock(p.endMin, style.use24h) else ""
    val short = hgt < textStyle.fontSize.toPx() * 2.6f
    val title = buildString {
        p.instance.icon?.let { append(it).append(' ') }
        append(chipTitle(p.instance, "(No title)"))
        if (short) append("  ").append(time)
    }
    val deco = if (paint.strike) TextDecoration.LineThrough else null
    clipRect(left, top, right, top + hgt) {
        // Clipped at the block's edge, not ended in "...", so a narrow block keeps its letters.
        val t = measurer.measure(title, textStyle.copy(color = paint.text, fontWeight = FontWeight.SemiBold, textDecoration = deco), constraints = Constraints(maxWidth = maxW), overflow = TextOverflow.Clip, softWrap = !short, maxLines = if (short) 1 else 2)
        drawText(t, topLeft = Offset(textLeft, top + 2.5.dp.toPx()))
        if (!short) {
            val line2 = buildString {
                append(time)
                if (p.instance.location.isNotBlank()) append(" · ").append(p.instance.location)
            }
            val t2 = measurer.measure(line2, textStyle.copy(color = paint.text.copy(alpha = 0.78f), fontSize = (textStyle.fontSize.value - 1f).sp), constraints = Constraints(maxWidth = maxW), overflow = TextOverflow.Clip, softWrap = false, maxLines = 1)
            drawText(t2, topLeft = Offset(textLeft, top + 2.5.dp.toPx() + t.size.height))
        }
    }
    if (p.continuesAfter) drawLine(paint.stripe, Offset(left + w * 0.3f, bottom - 1.dp.toPx()), Offset(left + w * 0.7f, bottom - 1.dp.toPx()), 2.dp.toPx())
}

@Suppress("LongParameterList")
private fun DrawScope.drawHeader(
    d: LocalDate,
    x: Float,
    colW: Float,
    headerH: Float,
    today: LocalDate,
    measurer: TextMeasurer,
    small: TextStyle,
    big: TextStyle,
    onSurface: Color,
    onVariant: Color,
    cal: com.wasimaster.wmcalendar.ui.kit.CalendarColors,
    marks: DayMarks?,
    pulse: Float = 0f,
) {
    val isToday = d == today
    val dayName = d.dayOfWeek.toJavaDayOfWeek().getDisplayName(if (colW < 44.dp.toPx()) JTextStyle.NARROW else JTextStyle.SHORT, Locale.getDefault())
    val t = measurer.measure(dayName, small.copy(color = if (isToday) cal.today else onVariant, fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium))
    drawText(t, topLeft = Offset(x + (colW - t.size.width) / 2f, 5.dp.toPx()))
    val numStyle = big.copy(fontSize = (if (colW < 44.dp.toPx()) 17 else 21).sp, color = if (isToday) cal.onToday else onSurface, fontWeight = if (isToday) FontWeight.Bold else FontWeight.SemiBold)
    val n = measurer.measure(d.day.toString(), numStyle)
    val cy = 5.dp.toPx() + t.size.height + 2.dp.toPx() + n.size.height / 2f
    if (isToday) {
        val rad = maxOf(n.size.width, n.size.height) / 2f + 4.dp.toPx()
        drawCircle(cal.today, rad, Offset(x + colW / 2f, cy))
        // Today's ripple: two rings widening out of the circle.
        if (pulse > 0f && pulse < 1f) for (ring in 0..1) {
            val e = ((pulse - ring * 0.22f) / 0.78f).coerceIn(0f, 1f)
            if (e <= 0f || e >= 1f) continue
            drawCircle(cal.today.copy(alpha = (1f - e) * 0.8f), rad * (1f + 0.9f * androidx.compose.animation.core.FastOutSlowInEasing.transform(e)), Offset(x + colW / 2f, cy), style = Stroke(2.dp.toPx() * (1f - e * 0.5f)))
        }
    }
    drawText(n, topLeft = Offset(x + (colW - n.size.width) / 2f, cy - n.size.height / 2f))
    marks?.let { m ->
        m.alt?.takeIf { it.isNotEmpty() }?.let {
            val a = measurer.measure(it, small.copy(fontSize = 9.sp, color = onVariant.copy(alpha = 0.8f), fontWeight = FontWeight.Normal))
            drawText(a, topLeft = Offset(x + colW - a.size.width - 3.dp.toPx(), 4.dp.toPx()))
        }
        m.moonPhase?.let { drawMoon(Offset(x + 7.dp.toPx(), 10.dp.toPx()), 3.5.dp.toPx(), it, onSurface.copy(alpha = 0.5f)) }
        m.weather?.let {
            val wt = measurer.measure(it, small.copy(fontSize = 9.sp, color = onVariant))
            drawText(wt, topLeft = Offset(x + colW - wt.size.width - 3.dp.toPx(), headerH - wt.size.height - 2.dp.toPx()))
        }
    }
}

/** The layout a tap needs, read fresh when it lands. */
internal class GridLive(
    val geo: GridGeo,
    val spanBars: List<SpanBar>,
    val bodyTop: Float,
    val canFold: Boolean,
    val moreTop: Float,
    val lanes: Int,
    val first: LocalDate,
    val bodyH: Float,
    val hours: Int,
    /** The most lanes the opened strip shows; bars past them are reached through its "+N". */
    val full: Int,
    val headerH: Float,
    val laneH: Float,
    val laneTop: Float,
    val defaultLength: Int,
    val tapEmptyCreates: Boolean,
    val lastHour: Int,
    val markW: Float,
    val markH: Float,
    val markPad: Float,
    /** A day's events before the first hour shown, and after the last. */
    val outside: (LocalDate) -> Pair<List<Instance>, List<Instance>>,
    val placed: (LocalDate) -> List<Placed>,
) {
    /** The day and the events of the mark under [p], at the top or bottom edge of the hours, if there is one. */
    fun markAt(p: Offset): Pair<LocalDate, List<Instance>>? {
        val d = geo.dayAt(p.x) ?: return null
        val (before, after) = outside(d)
        // A little wider than drawn: the pill is small for a finger.
        if (before.isNotEmpty() && geo.markRect(d, true, lastHour, markW, markH, markPad).inflate(markPad * 2).contains(p)) return d to before
        if (after.isNotEmpty() && geo.markRect(d, false, lastHour, markW, markH, markPad).inflate(markPad * 2).contains(p)) return d to after
        return null
    }
}

/** Where an event was before a sync or an invitation moved it: drawn as a dashed outline. */
data class GhostBlock(val day: LocalDate, val startMin: Int, val endMin: Int, val color: Int)
