package com.wasimaster.wmcalendar.shared.ui.calendar

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DrawerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FabPosition
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.Account
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.shared.AppCommand
import com.wasimaster.wmcalendar.shared.EditorTarget
import com.wasimaster.wmcalendar.shared.LocalNavigator
import com.wasimaster.wmcalendar.shared.Looks
import com.wasimaster.wmcalendar.shared.Page
import com.wasimaster.wmcalendar.shared.Route
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.ui.common.words
import com.wasimaster.wmcalendar.shared.ui.grids.MorphRegistry
import com.wasimaster.wmcalendar.shared.ui.grids.LocalMorph
import com.wasimaster.wmcalendar.shared.ui.grids.LocalTodayPulse
import com.wasimaster.wmcalendar.shared.ui.grids.TimeGridState
import com.wasimaster.wmcalendar.shared.ui.grids.WeekSpanLayout
import com.wasimaster.wmcalendar.shared.ui.grids.monthWeeks
import com.wasimaster.wmcalendar.shared.ui.grids.morphKey
import com.wasimaster.wmcalendar.shared.ui.kit.LocalCalendarColors
import com.wasimaster.wmcalendar.shared.ui.kit.LocalMotion
import com.wasimaster.wmcalendar.shared.ui.kit.pressDip
import com.wasimaster.wmcalendar.shared.ui.kit.rememberHaptics
import com.wasimaster.wmcalendar.shared.ui.palette.Command
import com.wasimaster.wmcalendar.shared.ui.palette.CommandPalette
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Add
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ArrowDropDown
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.AutoAwesome
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.CalendarMonth
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.CheckCircle
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Checklist
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ChevronLeft
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ChevronRight
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Close
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.DateRange
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Event
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.History
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.HourglassEmpty
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.LocalFireDepartment
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.LocationOn
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Mail
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Menu
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Public
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.QueryStats
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Schedule
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Search
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Settings
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Today
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ViewAgenda
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ViewColumn
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ViewDay
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ViewWeek
import com.wasimaster.wmsuite.platform.localeTag
import com.wasimaster.wmsuite.time.atDay
import com.wasimaster.wmsuite.time.minusDays
import com.wasimaster.wmsuite.time.ofEpochDay
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.plusMinutes
import com.wasimaster.wmsuite.time.plusMonths
import com.wasimaster.wmsuite.time.plusWeeks
import com.wasimaster.wmsuite.time.plusYears
import com.wasimaster.wmsuite.time.previousOrSame
import com.wasimaster.wmsuite.whenparse.When
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.YearMonth
import kotlinx.datetime.yearMonth
import kotlin.math.round

/** The views the calendar can show. Day, 3-day, N-day and Week are one grid at different widths. */
enum class ViewKind {
    MONTH, WEEK, THREE, DAY, NDAYS, AGENDA, YEAR, DIAL,

    /** A small month above the chosen day's events. */
    SPLIT;

    val isGrid get() = this == WEEK || this == THREE || this == DAY || this == NDAYS

    /** Whether its events can fly to and from another view's. */
    val morphable get() = isGrid || this == MONTH || this == AGENDA

    fun days(n: Int): Int = when (this) {
        WEEK -> 7
        THREE -> 3
        DAY -> 1
        NDAYS -> n
        else -> 7
    }

    /** Its name in the menu; the custom view says how many days it shows. */
    fun label(n: Int): String = when (this) {
        MONTH -> "Month"
        WEEK -> "Week"
        THREE -> "3 days"
        DAY -> "Day"
        NDAYS -> "$n days"
        AGENDA -> "Schedule"
        YEAR -> "Year"
        DIAL -> "Day dial"
        SPLIT -> "Month and day"
    }

    val icon: ImageVector
        get() = when (this) {
            MONTH -> Icons.Outlined.CalendarMonth
            WEEK -> Icons.Outlined.ViewWeek
            THREE, NDAYS -> Icons.Outlined.ViewColumn
            DAY -> Icons.Outlined.ViewDay
            AGENDA -> Icons.Outlined.ViewAgenda
            YEAR -> Icons.Outlined.DateRange
            DIAL -> Icons.Outlined.Schedule
            SPLIT -> Icons.Outlined.Today
        }

    companion object {
        fun of(s: String) = entries.firstOrNull { it.name == s } ?: MONTH
    }
}

/** Everything that wants to know Today was pressed, or a day was asked for, without a reference to the screen. */
object TodaySignal {
    var serial by mutableIntStateOf(0)
        private set

    /** The day to go to; null for today. */
    var target: LocalDate? = null
        private set

    fun bump(day: LocalDate? = null) {
        target = day
        serial++
    }
}

/** A window this wide or wider keeps the side panel open beside the calendar and opens events in a pane. */
private val WIDE = 840.dp

/**
 * The calendar: the view the person picked (month, month and day, week, three days, day, a
 * custom number of days, schedule, year, the day dial), its bar, the side panel on a wide window,
 * the add button, the event's details, the command palette, the right-click menus and the keys.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarScreen() {
    val host = rememberCal()
    val nav = LocalNavigator.current
    val p = host.prefs
    val motion = LocalMotion.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val open: (Route) -> Unit = { nav.go(it) }
    val onEdit: (EditorTarget) -> Unit = { nav.go(Route.Editor(it)) }
    val start = remember { if (p[S.rememberView]) p[S.lastView] else p[S.defaultView] }
    var view by rememberSaveable { mutableStateOf(start) }
    val kind = ViewKind.of(view)
    var selected by rememberSaveable { mutableStateOf(host.today.toString()) }
    val selectedDate = remember(selected) { runCatching { LocalDate.parse(selected) }.getOrDefault(host.today) }
    // Read only where it is shown (the title, the month strip): a page turn must not recompose the whole screen.
    val shownMonthState = remember { mutableStateOf(selectedDate.yearMonth) }
    var shownMonth by shownMonthState
    var detail by remember { mutableStateOf<Instance?>(null) }
    var menu by remember { mutableStateOf(false) }
    /** The small month under the bar, opened from the month's name as in Google Calendar. */
    var picker by rememberSaveable { mutableStateOf(false) }
    // The new-item menu the add button opens: event, task, quick add. Read only inside the button and the menu.
    val dialState = remember { mutableStateOf(false) }
    val cal = LocalCalendarColors.current
    // Where the last press came down, over the whole screen and over the view: what opens next grows out of there.
    val screenPress = remember { FloatArray(4) }
    val viewPress = remember { FloatArray(4) }
    fun originOf(a: FloatArray) = if (a[2] <= 0f || a[3] <= 0f) TransformOrigin.Center
    else TransformOrigin((a[0] / a[2]).coerceIn(0f, 1f), (a[1] / a[3]).coerceIn(0f, 1f))
    /** Whether the last switch came from a click on a day: month to day zooms out of the clicked cell. */
    var zoomFromTap by remember { mutableStateOf(false) }
    // Where every view's events are, and the switch now flying them from one view to the next.
    val morphRegistry = remember { MorphRegistry() }
    var morphRun by remember { mutableStateOf<MorphRun?>(null) }
    var morphSerial by remember { mutableIntStateOf(0) }
    // How hidden the new view is while its events fly in: written by the morph, read only in a layer.
    val morphVeil = remember { mutableFloatStateOf(0f) }
    // Today's ripple: started by Today, read in draw by whichever view shows today.
    val todayPulse = remember { Animatable(0f) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val style = Looks.grid(p)
    val nDays = p[S.nDays]
    val offered = p[S.viewsOffered].map(ViewKind::of).distinct()
    // Saved: back from the editor or settings, the grid stays on the days, zoom and hour it was left at.
    val gridState = rememberSaveable(saver = TimeGridState.Saver) {
        // A week opened at launch starts on the week's first day, as a page turn or Today would leave it.
        val anchor = if (kind.isGrid && kind.days(nDays) == 7) selectedDate.previousOrSame(style.firstDay) else selectedDate
        TimeGridState(anchor, kind.days(nDays), p[S.hourHeight], p[S.scrollTo].toFloat()).also {
            it.firstDay = style.firstDay
            it.snap = Looks.daySnap(p)
        }
    }
    gridState.firstDay = style.firstDay
    gridState.snap = Looks.daySnap(p)
    // The hour height setting, changed while away, still applies: only a zoom since it was set is kept over it.
    var hourPref by rememberSaveable { mutableStateOf(p[S.hourHeight]) }
    LaunchedEffect(p[S.hourHeight]) {
        if (p[S.hourHeight] != hourPref) {
            hourPref = p[S.hourHeight]
            gridState.hourHeightDp = hourPref
        }
    }

    fun switchTo(next: ViewKind, at: LocalDate? = null, zoom: Boolean = false) {
        if (next == kind) return
        // Leaving a day or week view, the next view opens where it was paged to, not on a day chosen before.
        val anchor = at ?: if (kind.isGrid && selectedDate !in gridState.visible) gridState.centerDay.also { selected = it.toString() } else selectedDate
        zoomFromTap = zoom
        // Between month, schedule and the time views the events fly to their new places; within the
        // time views the grid morphs on its own, so nothing needs to fly.
        val flies = !motion.still && kind.morphable && next.morphable && !(kind.isGrid && next.isGrid)
        val from = if (flies) morphRegistry.snapshot() else emptyMap()
        // The view being left stays composed while it fades: the flight must not take it for the new one.
        morphRegistry.retire()
        morphRun = if (from.isNotEmpty()) MorphRun(++morphSerial, from) else null
        // Hidden from this very frame, so the new view never shows before its events arrive.
        morphVeil.floatValue = if (morphRun != null) 1f else 0f
        haptics.click()
        val was = kind
        // The schedule opens on the chosen day: its title starts there, not on a month another view was paged to.
        if (next == ViewKind.AGENDA) shownMonth = anchor.yearMonth
        view = next.name
        p[S.lastView] = next.name
        // Started at once, not next frame: the grid's first frame is already on the right days, with their events.
        if (next.isGrid) scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (was.isGrid) gridState.morphTo(next.days(nDays), anchor, motion.glide())
            else {
                gridState.daysVisible.snapTo(next.days(nDays).toFloat())
                gridState.snapTo(anchor)
            }
        }
    }

    // The days any view might open on, loaded ahead off the main thread and again after each change: a
    // view that a switch opens draws its events in its first frame, so they fly at once.
    LaunchedEffect(selectedDate, style.firstDay, host.zone) {
        combine(host.store.changes, host.store.collections) { a, b -> a to b }.collectLatest {
            delay(300)
            val weeks = monthWeeks(selectedDate.yearMonth, style.firstDay, p[S.sixWeeks])
            val weekBefore = WeekSpanLayout.weekStart(selectedDate.minusDays(10), style.firstDay)
            val weekAfter = WeekSpanLayout.weekStart(selectedDate.plusDays(17), style.firstDay).plusDays(6)
            val first = minOf(weeks.first(), weekBefore, selectedDate.minusDays(3))
            val last = maxOf(weeks.last().plusDays(6), weekAfter, selectedDate.plusDays(45))
            runCatching { Loaded.warm(host, DayRange(first, last)) }
        }
    }

    // A day was asked for (the small month, the palette, a reminder): go there in whatever view is showing.
    // Each jump once: back from the editor or settings, the last one must not pull the calendar away from where it was left.
    var seenSignal by rememberSaveable { mutableIntStateOf(-1) }
    LaunchedEffect(TodaySignal.serial) {
        if (TodaySignal.serial == seenSignal) return@LaunchedEffect
        seenSignal = TodaySignal.serial
        val day = TodaySignal.target ?: return@LaunchedEffect
        selected = day.toString()
        shownMonth = day.yearMonth
        if (kind.isGrid) gridState.goTo(day, motion.glide())
    }

    // An occurrence another screen asked for: a search result, a pressed reminder.
    LaunchedEffect(Unit) {
        CalendarBus.open.filterNotNull().collect { req ->
            CalendarBus.open.value = null
            selected = req.startDay.toString()
            TodaySignal.bump(req.startDay)
            detail = req
        }
    }

    // Read through derived state: the grid's position changes every frame of a page turn, its month seldom.
    val gridMonth by remember(gridState) { derivedStateOf { gridState.centerDay.yearMonth } }
    val gridDay by remember(gridState) { derivedStateOf { gridState.centerDay } }
    val titleMonth: () -> YearMonth = {
        when {
            kind == ViewKind.MONTH || kind == ViewKind.SPLIT || kind == ViewKind.AGENDA -> shownMonthState.value
            kind.isGrid -> gridMonth
            else -> selectedDate.yearMonth
        }
    }

    // Looking back through the journal: which change the calendar is shown from before.
    var lookBack by rememberSaveable { mutableStateOf(false) }
    var pastIndex by rememberSaveable { mutableIntStateOf(0) }
    val moments by produceState(emptyList<CalendarStore.Moment>(), lookBack) {
        value = if (!lookBack) emptyList() else withContext(IoDispatcher) { runCatching { host.store.moments() }.getOrDefault(emptyList()) }
    }
    val pastGroup = if (lookBack) moments.getOrNull(pastIndex)?.group else null
    val startLookBack = {
        pastIndex = 0
        lookBack = true
    }
    val calendarsNow by host.store.collections.collectAsState()
    val keyFocus = remember { FocusRequester() }
    var palette by remember { mutableStateOf(false) }
    // The keys land here whenever nothing else (a field, a dialog) has them.
    LaunchedEffect(detail == null, palette) { if (detail == null && !palette) runCatching { keyFocus.requestFocus() } }

    fun goToday() {
        haptics.click()
        if (!motion.still) scope.launch {
            // After the view has had time to arrive at today, so the ripple is seen where it lands.
            delay(260)
            todayPulse.snapTo(0f)
            todayPulse.animateTo(1f, tween(1100, easing = LinearEasing))
            todayPulse.snapTo(0f)
        }
        selected = host.today.toString()
        if (kind.isGrid) scope.launch { gridState.goTo(host.today, motion.glide()) }
        shownMonth = host.today.yearMonth
        TodaySignal.bump()
    }

    fun newEvent(task: Boolean = false) {
        val base = if (kind.isGrid) gridState.centerDay else selectedDate
        val startAt = nextSlot(base, host.now)
        val length = if (task) p[S.taskLength] else p[S.defaultLength]
        onEdit(EditorTarget.New(startAt, startAt.plusMinutes(length.toLong()), false, task = task))
    }

    /** One page back or on: a day, a week, a month or a year, as the view shows. */
    fun step(dir: Int) {
        if (kind.isGrid) {
            // From the left edge the grid is going to: from the middle day, three days would move four on and two back.
            val left = LocalDate.ofEpochDay(round(gridState.position.targetValue).toLong())
            scope.launch { gridState.goTo(left.plusDays(dir * kind.days(nDays)), motion.glide()) }
        } else TodaySignal.bump(
            when (kind) {
                // From the month in view, which a page turn may have moved away from the chosen day's.
                ViewKind.MONTH, ViewKind.SPLIT -> (if (selectedDate.yearMonth == shownMonth) selectedDate else shownMonth.atDay(1)).plusMonths(dir)
                ViewKind.YEAR -> selectedDate.plusYears(dir)
                ViewKind.AGENDA -> selectedDate.plusWeeks(dir)
                else -> selectedDate.plusDays(dir)
            },
        )
    }

    fun undoLast() {
        scope.launch {
            // A refused undo (a read-only calendar, a full disk) is said, not a crash from a scope with no handler.
            try {
                val token = host.store.lastUndoable()
                if (token == null) host.say("Nothing to undo")
                else host.store.undo(token)?.let { host.offerUndo(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                host.say(e.words())
            }
        }
    }

    fun act(a: KeyAction) {
        a.view?.let { v ->
            switchTo(v)
            return
        }
        when (a) {
            KeyAction.PALETTE -> palette = true
            KeyAction.TODAY -> goToday()
            KeyAction.PREVIOUS -> step(-1)
            KeyAction.NEXT -> step(1)
            KeyAction.NEW_EVENT -> newEvent()
            KeyAction.QUICK_ADD -> open(Route.QuickAdd())
            KeyAction.SEARCH -> open(Route.Search)
            KeyAction.UNDO -> undoLast()
            KeyAction.TASKS -> open(Route.Tasks)
            KeyAction.INVITES -> open(Route.Invitations)
            KeyAction.SETTINGS -> open(Route.Settings)
            else -> Unit
        }
    }

    /** What a menu, the tray or a window shortcut asked of the calendar. */
    fun command(c: AppCommand) {
        when (c) {
            AppCommand.NEW_EVENT -> newEvent()
            AppCommand.NEW_TASK -> newEvent(task = true)
            AppCommand.TODAY -> goToday()
            AppCommand.PREVIOUS -> step(-1)
            AppCommand.NEXT -> step(1)
            AppCommand.VIEW_MONTH -> switchTo(ViewKind.MONTH)
            AppCommand.VIEW_WEEK -> switchTo(ViewKind.WEEK)
            AppCommand.VIEW_THREE_DAYS -> switchTo(ViewKind.THREE)
            AppCommand.VIEW_DAY -> switchTo(ViewKind.DAY)
            AppCommand.VIEW_AGENDA -> switchTo(ViewKind.AGENDA)
            AppCommand.VIEW_YEAR -> switchTo(ViewKind.YEAR)
            AppCommand.VIEW_SPLIT -> switchTo(ViewKind.SPLIT)
            AppCommand.PALETTE -> palette = true
            AppCommand.UNDO -> undoLast()
            AppCommand.QUICK_ADD -> open(Route.QuickAdd())
            AppCommand.SEARCH -> open(Route.Search)
            else -> Unit
        }
    }
    val commandNow by rememberUpdatedState<(AppCommand) -> Unit>({ command(it) })
    LaunchedEffect(Unit) {
        for (c in CalendarBus.commands) commandNow(c)
    }

    fun commands(q: String): List<Command> {
        val keys = Shortcuts.bindings(p)
        val fixed = ArrayList<Command>()
        for (a in KeyAction.entries) if (a != KeyAction.PALETTE) fixed += Command(a.label, keys[a]?.label()) { act(a) }
        for (v in listOf(ViewKind.NDAYS, ViewKind.DIAL, ViewKind.SPLIT)) fixed += Command(v.label(nDays), DIGIT_VIEWS.firstOrNull { it.second == v }?.first?.toString()) { switchTo(v) }
        fixed += Command("New task") { newEvent(task = true) }
        for ((route, label) in listOf(
            Route.Habits to "Habits", Route.Countdowns to "Countdowns", Route.Planner() to "Plan the day",
            Route.Calendars to "Calendars", Route.Health to "Reminder Health", Route.SyncHealth to "Sync Health",
            Route.ThemeStudio to "Theme studio", Route.Keys to "Keyboard shortcuts",
            Route.Insights to "Insights", Route.Zones to "Time zones", Route.Places to "Places",
            Route.FreeTime to "Share free times", Route.Import to "Import a calendar file", Route.Subscribe() to "Subscribe to a calendar",
            Route.CalDav to "Add a CalDAV account", Route.Google to "Google account", Route.Microsoft to "Microsoft account",
            Route.Ai to "AI", Route.SettingsSearch to "Search settings",
        )) fixed += Command(label) { open(route) }
        fixed += Command("Look back") { startLookBack() }
        for (pg in Page.entries) fixed += Command("Settings: " + pg.title) { open(Route.SettingsPage(pg.route)) }
        for (c in calendarsNow.filter { it.route == com.wasimaster.wmcalendar.engine.Route.ACTIVE }) {
            fixed += Command((if (c.visible) "Hide " else "Show ") + c.title) { scope.launch { runCatching { host.store.setVisible(c.id, !c.visible) } } }
        }
        val text = q.trim()
        if (text.isEmpty()) return fixed
        val words = text.lowercase().split(' ').filter { it.isNotEmpty() }
        val found = fixed.filter { c -> words.all { it in c.label.lowercase() } }
        // A date typed in jumps there; anything else can become an event.
        val read = runCatching { When.parseAny(text, host.now, localeTag().substringBefore('-')) }.getOrNull()
        val jump = read?.date?.takeIf { read.title.isBlank() }?.let { d -> Command("Go to " + longDate(d)) { TodaySignal.bump(d) } }
        val add = Command("Add “$text”") { open(Route.QuickAdd(text)) }
        return listOfNotNull(jump) + found + add
    }

    val longQuick = p[S.fabLong] == "quick"
    val fabEnd = p[S.fabSide] != "start"
    /** The add button: a click opens its menu, a long press goes straight to the editor or quick add. */
    val addFab: @Composable (Float) -> Unit = { t ->
        val opened = t > 0.5f
        val shape = RoundedCornerShape(androidx.compose.ui.unit.lerp(16.dp, 28.dp, t))
        Surface(
            shape = shape,
            color = lerp(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.primary, t),
            contentColor = lerp(MaterialTheme.colorScheme.onPrimaryContainer, MaterialTheme.colorScheme.onPrimary, t),
            shadowElevation = 6.dp,
            modifier = Modifier.size(56.dp).clip(shape).combinedClickable(
                onClickLabel = "New event",
                onLongClickLabel = if (longQuick) "Quick add" else "New event",
                onClick = {
                    haptics.click()
                    dialState.value = !dialState.value
                },
                onLongClick = {
                    haptics.lift()
                    dialState.value = false
                    if (longQuick) open(Route.QuickAdd()) else newEvent()
                },
            ),
        ) {
            Box(Modifier.rotate(90f * t), contentAlignment = Alignment.Center) {
                if (opened) Icon(Icons.Outlined.Close, "Close") else Icon(Icons.Outlined.Add, "New event")
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= WIDE
        // The panel stands beside the calendar on any wide window; event details join it only if the setting asks.
        val sidePanel = wide
        val sidePaneDetail = wide && p[S.sidePane]
        Row(
            Modifier.fillMaxSize()
                .focusRequester(keyFocus).focusable()
                .onKeyEvent { e ->
                    // Esc closes the add button's menu, as Back does on the phone.
                    if (dialState.value && e.type == KeyEventType.KeyDown && e.key == Key.Escape) {
                        dialState.value = false
                        return@onKeyEvent true
                    }
                    val a = Shortcuts.match(p, e)
                    if (a != null) {
                        act(a)
                        true
                    } else {
                        Shortcuts.digitView(p, e)?.let { v ->
                            switchTo(v)
                            true
                        } ?: false
                    }
                },
        ) {
            if (sidePanel) PermanentDrawerSheet(Modifier.width(300.dp), drawerContainerColor = cal.page) {
                SidePanel(
                    current = kind, offered = offered,
                    day = if (kind.isGrid) gridDay else selectedDate, style = style,
                    onDay = { d -> TodaySignal.bump(d) },
                    onView = { switchTo(it) }, open = open, onLookBack = startLookBack, onNew = { newEvent() },
                )
            }
            Box(Modifier.weight(1f).pressTracker(screenPress)) {
                SwipeDrawer(
                    drawer = drawer,
                    wide = sidePanel,
                    // The event page covers the calendar: a screen reader must not wander onto the days behind it. Beside it, it does not.
                    hidden = detail != null && !sidePaneDetail,
                    drawerContent = {
                        ModalDrawerSheet {
                            DrawerBody(kind, offered, onView = {
                                scope.launch { drawer.close() }
                                switchTo(it)
                            }, open = {
                                scope.launch { drawer.close() }
                                open(it)
                            }, onLookBack = {
                                scope.launch { drawer.close() }
                                startLookBack()
                            })
                        }
                    },
                ) {
                    Scaffold(
                        containerColor = cal.page,
                        topBar = {
                            TopAppBar(
                                colors = TopAppBarDefaults.topAppBarColors(containerColor = cal.page, scrolledContainerColor = cal.page),
                                navigationIcon = {
                                    if (!sidePanel) IconButton(onClick = { scope.launch { drawer.open() } }) { Icon(Icons.Outlined.Menu, "Open the menu") }
                                },
                                title = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        // Back and on a page, as Google Calendar's web page has them beside the month.
                                        if (wide) {
                                            OutlinedButton(onClick = { goToday() }, modifier = Modifier.padding(end = 8.dp)) { Text("Today") }
                                            IconButton(onClick = { step(-1) }) { Icon(Icons.Outlined.ChevronLeft, "Back a page") }
                                            IconButton(onClick = { step(1) }) { Icon(Icons.Outlined.ChevronRight, "On a page") }
                                        }
                                        Row(
                                            Modifier.clip(MaterialTheme.shapes.small)
                                                // A click opens the small month, as in Google Calendar; a long press lists the views.
                                                .combinedClickable(onClick = {
                                                    haptics.click()
                                                    picker = !picker
                                                }, onLongClick = {
                                                    haptics.lift()
                                                    menu = true
                                                })
                                                .padding(vertical = 4.dp, horizontal = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            AnimatedContent(
                                                targetState = titleMonth(),
                                                // The name slides the way the calendar went: a later month from the right, an earlier from the left.
                                                transitionSpec = { titleSwap(motion.still, forward = targetState >= initialState) },
                                                label = "title",
                                            ) { m -> Text(monthTitle(m, host.today), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Normal, maxLines = 1) }
                                            val turn by animateFloatAsState(if (picker) 180f else 0f, motion.glide(), label = "caret")
                                            Icon(Icons.Outlined.ArrowDropDown, null, Modifier.padding(start = 2.dp).size(24.dp).rotate(turn))
                                        }
                                    }
                                },
                                actions = {
                                    IconButton(onClick = { open(Route.Search) }) { Icon(Icons.Outlined.Search, "Search") }
                                    if (!wide) TodayButton(host.today.day) { goToday() }
                                    IconButton(onClick = { open(Route.Tasks) }) { Icon(Icons.Outlined.CheckCircle, "Tasks") }
                                    // The view, named, with the others under it: Google Calendar's "Week" button.
                                    Box {
                                        if (wide) OutlinedButton(onClick = { menu = true }, modifier = Modifier.padding(horizontal = 8.dp)) {
                                            Text(kind.label(nDays))
                                            Icon(Icons.Outlined.ArrowDropDown, null)
                                        } else IconButton(onClick = { menu = true }) { Icon(kind.icon, "Views") }
                                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                            for (v in offered) {
                                                DropdownMenuItem(
                                                    text = { Text(v.label(nDays)) },
                                                    leadingIcon = { Icon(v.icon, null) },
                                                    trailingIcon = DIGIT_VIEWS.firstOrNull { it.second == v }?.let { d -> @Composable { Text(d.first.toString(), color = MaterialTheme.colorScheme.onSurfaceVariant) } },
                                                    onClick = {
                                                        menu = false
                                                        switchTo(v)
                                                    },
                                                )
                                            }
                                        }
                                    }
                                },
                            )
                        },
                        bottomBar = {
                            if (p[S.navStyle] == "bar" && !wide) {
                                NavigationBar {
                                    for (v in offered.take(5)) {
                                        NavigationBarItem(
                                            selected = v == kind, onClick = { switchTo(v) },
                                            icon = { Icon(v.icon, null) },
                                            label = { Text(v.label(nDays), maxLines = 1) },
                                        )
                                    }
                                }
                            }
                        },
                        floatingActionButtonPosition = when (p[S.fabSide]) {
                            "start" -> FabPosition.Start
                            "center" -> FabPosition.Center
                            else -> FabPosition.End
                        },
                        floatingActionButton = {
                            // Hidden while an event's details cover the view, so it never sits on their buttons; the open menu draws its own.
                            if (p[S.showFab] && (detail == null || sidePaneDetail) && !dialState.value) addFab(0f)
                        },
                    ) { pad ->
                        // Year, month, week, three days, day: pinch sideways on a touch screen to move along them.
                        val ladder = listOf(ViewKind.YEAR, ViewKind.MONTH, ViewKind.WEEK, ViewKind.THREE, ViewKind.DAY)
                        var mouseAt by remember { mutableStateOf(Offset.Zero) }
                        var ctxMenu by remember { mutableStateOf<Pair<Instance?, LocalDateTime?>?>(null) }
                        Box(Modifier.fillMaxSize().padding(pad)) {
                            Column(Modifier.fillMaxSize()) {
                                AnimatedVisibility(picker, enter = expandVertically(motion.glide()) + fadeIn(motion.fadeIn()), exit = shrinkVertically(motion.glide()) + fadeOut(motion.fadeOut())) {
                                    MonthPicker(
                                        current = when {
                                            kind.isGrid -> gridDay
                                            kind == ViewKind.MONTH || kind == ViewKind.SPLIT -> shownMonth.atDay(1)
                                            else -> selectedDate
                                        },
                                        style = style,
                                        // The month views already show the month: only the strip of months, as Google Calendar does there.
                                        stripOnly = kind == ViewKind.MONTH || kind == ViewKind.SPLIT,
                                        onPick = { d -> TodaySignal.bump(d) },
                                    )
                                }
                                if (!lookBack) AwayStrip(onOpen = { detail = it })
                                Box(
                                    Modifier.weight(1f).fillMaxWidth().pinchBetweenViews(
                                        enabled = p[S.pinchViews] && kind in ladder,
                                        onIn = { ladder.getOrNull(ladder.indexOf(kind) + 1)?.let { switchTo(it) } },
                                        onOut = { ladder.getOrNull(ladder.indexOf(kind) - 1)?.let { switchTo(it) } },
                                    ).pressTracker(viewPress).onGloballyPositioned { morphRegistry.container = it }.pointerInput(Unit) {
                                        // Where a mouse is, so a right-click menu opens under it; and a press gives the calendar the keys back.
                                        awaitPointerEventScope {
                                            while (true) {
                                                val e = awaitPointerEvent(PointerEventPass.Initial)
                                                val c = e.changes.firstOrNull() ?: continue
                                                if (c.type == PointerType.Mouse) mouseAt = c.position
                                                if (e.type == PointerEventType.Press) runCatching { keyFocus.requestFocus() }
                                            }
                                        }
                                    },
                                ) {
                                    CompositionLocalProvider(
                                        LocalCalendarMenu provides { i, t -> if (pastGroup == null) ctxMenu = i to t },
                                        LocalPast provides pastGroup,
                                        LocalMorph provides morphRegistry,
                                        LocalTodayPulse provides todayPulse.asState(),
                                    ) {
                                        AnimatedContent(
                                            targetState = if (kind.isGrid) "grid" else kind.name,
                                            transitionSpec = {
                                                val flying = morphRun != null
                                                if (flying) {
                                                    // The events carry the change; the views only hand over under them, the old one
                                                    // dimming away while the events leave it, as Google Calendar's does.
                                                    fadeIn(motion.enter(120)) togetherWith fadeOut(motion.tween(if (zoomFromTap) 200 else 220))
                                                } else if (zoomFromTap && !motion.still) {
                                                    // Into a day from the month: the day grows out of the cell that was clicked, the month gives way.
                                                    val o = originOf(viewPress)
                                                    (scaleIn(motion.enter(360), initialScale = 0.25f, transformOrigin = o) + fadeIn(motion.enter(220, 40))) togetherWith
                                                        (scaleOut(motion.enter(360), targetScale = 1.6f, transformOrigin = o) + fadeOut(motion.exit(160)))
                                                } else fadeIn(motion.enter(220, 30)) + scaleIn(motion.enter(260), initialScale = 0.97f) togetherWith fadeOut(motion.exit(120))
                                            },
                                            label = "view",
                                        ) { which ->
                                            // The view entering waits under the morph's veil; the one leaving is already fading.
                                            Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (which == targetVeilKey(kind)) 1f - morphVeil.floatValue else 1f }) {
                                                when (which) {
                                                    "MONTH" -> MonthView(
                                                        selected = selectedDate,
                                                        style = style,
                                                        onMonth = { shownMonth = it },
                                                        onSelect = { selected = it.toString() },
                                                        onOpenDay = { d ->
                                                            selected = d.toString()
                                                            switchTo(ViewKind.DAY, d, zoom = true)
                                                            scope.launch { gridState.snapTo(d) }
                                                        },
                                                        onNew = { d -> if (pastGroup == null) nextSlot(d, host.now).let { s -> onEdit(EditorTarget.New(s, s.plusMinutes(p[S.defaultLength].toLong()), false)) } },
                                                        onOpen = { if (pastGroup == null) detail = it },
                                                    )
                                                    "SPLIT" -> SplitView(
                                                        selected = selectedDate,
                                                        style = style,
                                                        onMonth = { shownMonth = it },
                                                        onSelect = { selected = it.toString() },
                                                        onOpen = { if (pastGroup == null) detail = it },
                                                        onNew = { d -> if (pastGroup == null) nextSlot(d, host.now).let { s -> onEdit(EditorTarget.New(s, s.plusMinutes(p[S.defaultLength].toLong()), false)) } },
                                                    )
                                                    "DIAL" -> DialView(day = selectedDate, onDay = { selected = it.toString() }, onOpen = { if (pastGroup == null) detail = it })
                                                    // Built again on a jump (Today, the small month), so it lands on the new day.
                                                    "AGENDA" -> androidx.compose.runtime.key(TodaySignal.serial) {
                                                        AgendaView(anchor = selectedDate, onOpen = { if (pastGroup == null) detail = it }, onVisibleMonth = { shownMonth = it })
                                                    }
                                                    "YEAR" -> YearView(year = selectedDate.year, onPickMonth = { m ->
                                                        selected = m.atDay(1).toString()
                                                        shownMonth = m
                                                        switchTo(ViewKind.MONTH)
                                                    })
                                                    else -> TimeView(
                                                        state = gridState,
                                                        style = style,
                                                        onOpen = { if (pastGroup == null) detail = it },
                                                        onEdit = { if (pastGroup == null) onEdit(it) },
                                                        onHeader = { d ->
                                                            if (kind != ViewKind.DAY) {
                                                                selected = d.toString()
                                                                switchTo(ViewKind.DAY, d)
                                                            }
                                                        },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    // The events in flight between two views, over both.
                                    MorphOverlay(morphRun, morphRegistry, morphVeil) { morphRun = null }
                                    Box(Modifier.offset { IntOffset(mouseAt.x.toInt(), mouseAt.y.toInt()) }) {
                                        EventMenu(ctxMenu, onDismiss = { ctxMenu = null }, onOpen = { detail = it }, onEdit = onEdit, onQuick = { open(Route.QuickAdd()) })
                                    }
                                }
                                if (lookBack) LookBackBar(moments, pastIndex, onIndex = { pastIndex = it }, onClose = { lookBack = false })
                            }
                        }
                    }
                }
                // The add button's menu over everything, the bar included, as Google Calendar dims it.
                if (p[S.showFab]) AddMenu(
                    openState = dialState,
                    end = fabEnd,
                    lift = if (p[S.navStyle] == "bar" && !wide) 80.dp else 0.dp,
                    items = listOf(
                        Triple<ImageVector, String, () -> Unit>(Icons.Outlined.AutoAwesome, "Quick add", {
                            dialState.value = false
                            open(Route.QuickAdd())
                        }),
                        Triple<ImageVector, String, () -> Unit>(Icons.Outlined.CheckCircle, "Task", {
                            dialState.value = false
                            newEvent(task = true)
                        }),
                        Triple<ImageVector, String, () -> Unit>(Icons.Outlined.Event, "Event", {
                            dialState.value = false
                            newEvent()
                        }),
                    ),
                    onDismiss = { dialState.value = false },
                    fab = addFab,
                )
                // Over the bar too, as Google Calendar's event page is.
                EventSheet(
                    origin = { originOf(screenPress) },
                    // The event's own box, wherever the showing view draws it: the page grows from it and returns to it.
                    source = { i ->
                        val c = morphRegistry.container
                        val item = morphRegistry.snapshot()[morphKey(i)]
                        if (c == null || !c.isAttached || item == null || !morphRegistry.onScreen(item.rect)) null
                        else SheetSource(item.rect.translate(c.positionInRoot()), item.fill, item.corner)
                    },
                    side = sidePaneDetail,
                    instance = detail,
                    onDismiss = { detail = null },
                    onEdit = { i ->
                        detail = null
                        onEdit(EditorTarget.Existing(i.masterId, i.key.occurrence))
                    },
                    onHistory = { uid ->
                        detail = null
                        open(Route.History(uid))
                    },
                )
            }
        }
    }
    if (palette) CommandPalette(::commands) { palette = false }
}

/** The right-click menu of an event, or of an empty time. */
@Composable
private fun EventMenu(
    target: Pair<Instance?, LocalDateTime?>?,
    onDismiss: () -> Unit,
    onOpen: (Instance) -> Unit,
    onEdit: (EditorTarget) -> Unit,
    onQuick: () -> Unit,
) {
    val host = rememberCal()
    var scoped by remember { mutableStateOf<Instance?>(null) }
    DropdownMenu(target != null, onDismiss) {
        val (ci, ct) = target ?: (null to null)
        if (ci != null) {
            DropdownMenuItem(text = { Text("Open") }, onClick = { onDismiss(); onOpen(ci) })
            if (!ci.readOnly) {
                DropdownMenuItem(text = { Text("Edit") }, onClick = { onDismiss(); onEdit(EditorTarget.Existing(ci.masterId, ci.key.occurrence)) })
                DropdownMenuItem(text = { Text("Duplicate") }, onClick = { onDismiss(); host.change { host.store.duplicate(ci.masterId, null, "you").second } })
                DropdownMenuItem(text = { Text("Delete") }, onClick = {
                    onDismiss()
                    // A repeating event asks which occurrences.
                    if (ci.recurring) scoped = ci else host.change { host.store.delete(ci.masterId, ci.key.occurrence, EditScope.ALL, "you") }
                })
            }
        } else if (ct != null) {
            DropdownMenuItem(text = { Text("New event here") }, onClick = { onDismiss(); onEdit(EditorTarget.New(ct, ct.plusMinutes(host.prefs[S.defaultLength].toLong()), false)) })
            DropdownMenuItem(text = { Text("New task here") }, onClick = { onDismiss(); onEdit(EditorTarget.New(ct, ct.plusMinutes(host.prefs[S.taskLength].toLong()), false, task = true)) })
            DropdownMenuItem(text = { Text("Quick add") }, onClick = { onDismiss(); onQuick() })
        }
    }
    scoped?.let { i ->
        ScopeChooser(i.masterId, i.key.occurrence, edited = null, deleting = true, onPick = { s ->
            scoped = null
            host.change { host.store.delete(i.masterId, i.key.occurrence, s, "you") }
        }, onCancel = { scoped = null })
    }
}

/** One choice in the add button's menu: a pill with an icon and a word. */
@Composable
private fun DialItem(icon: ImageVector, label: String, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = press,
        modifier = Modifier.pressDip(press, 0.94f),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shadowElevation = 3.dp,
    ) {
        Row(Modifier.padding(start = 18.dp, end = 22.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Text(label, style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** The content key the view area shows for [kind]: the time views share one. */
private fun targetVeilKey(kind: ViewKind) = if (kind.isGrid) "grid" else kind.name

private fun titleSwap(still: Boolean, forward: Boolean): ContentTransform =
    if (still) fadeIn() togetherWith fadeOut()
    else {
        val sign = if (forward) 1 else -1
        val spec = tween<IntOffset>(320, easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f))
        (slideInHorizontally(spec) { sign * it / 3 } + fadeIn(tween(200, 60))) togetherWith
            (slideOutHorizontally(spec) { -sign * it / 3 } + fadeOut(tween(120)))
    }

/** The calendar glyph with today's date in it, as Google and Apple draw it: an outlined page with a heavier top edge. */
@Composable
private fun TodayButton(day: Int, onClick: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = "Go to today" }) {
        Box(
            Modifier.size(22.dp)
                .border(1.5.dp, ink, RoundedCornerShape(4.dp))
                .padding(top = 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.align(Alignment.TopCenter).offset(y = (-2).dp).fillMaxWidth().height(3.5.dp).clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)).background(ink))
            Text(day.toString(), fontSize = 11.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold, color = ink)
        }
    }
}

/**
 * The side panel of a wide window: a new-event button, the small month, then what the menu holds
 * (views, the other screens, the calendars to show or hide, sets, settings).
 */
@Composable
private fun SidePanel(
    current: ViewKind,
    offered: List<ViewKind>,
    day: LocalDate,
    style: com.wasimaster.wmcalendar.shared.ui.grids.GridStyle,
    onDay: (LocalDate) -> Unit,
    onView: (ViewKind) -> Unit,
    open: (Route) -> Unit,
    onLookBack: () -> Unit,
    onNew: () -> Unit,
) {
    Column(Modifier.fillMaxHeight().verticalScroll(rememberScrollState())) {
        Surface(
            onClick = onNew,
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            shadowElevation = 2.dp,
            modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp),
        ) {
            Row(Modifier.padding(start = 16.dp, end = 20.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Add, null)
                Spacer(Modifier.width(10.dp))
                Text("New event", style = MaterialTheme.typography.titleMedium)
            }
        }
        SideMonth(day, style, onDay)
        DrawerBody(current, offered, onView, open, onLookBack, scroll = false)
    }
}

@Composable
private fun DrawerBody(current: ViewKind, offered: List<ViewKind>, onView: (ViewKind) -> Unit, open: (Route) -> Unit, onLookBack: () -> Unit, scroll: Boolean = true) {
    val host = rememberCal()
    val calendars by host.store.collections.collectAsState()
    val nDays = host.prefs[S.nDays]
    val scope = rememberCoroutineScope()
    // Its own layer: while the drawer slides, its long list is moved, not drawn again each frame.
    Column(Modifier.graphicsLayer().then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(vertical = 12.dp)) {
        if (scroll) Text("WM Calendar", Modifier.padding(horizontal = 28.dp, vertical = 12.dp), style = MaterialTheme.typography.titleMedium)
        for (v in offered) {
            NavigationDrawerItem(
                label = { Text(v.label(nDays)) },
                icon = { Icon(v.icon, null) },
                selected = v == current,
                onClick = { onView(v) },
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
        HorizontalDivider(Modifier.padding(vertical = 12.dp, horizontal = 28.dp))
        // Invitations waiting for an answer, counted off the main thread.
        val changes = host.store.changes.collectAsState().value
        val waiting by produceState(0, changes, host.store.senderPolicy, host.today) {
            value = withContext(IoDispatcher) { runCatching { host.store.invitations(host.today, host.zone).size }.getOrDefault(0) }
        }
        NavigationDrawerItem(
            label = { Text("Invitations") }, icon = { Icon(Icons.Outlined.Mail, null) }, selected = false,
            badge = { if (waiting > 0) Text(waiting.toString()) },
            onClick = { open(Route.Invitations) }, modifier = Modifier.padding(horizontal = 12.dp),
        )
        for ((route, label, icon) in listOf(
            Triple(Route.Tasks, "Tasks", Icons.Outlined.Checklist),
            Triple(Route.Habits, "Habits", Icons.Outlined.LocalFireDepartment),
            Triple(Route.Countdowns, "Countdowns", Icons.Outlined.HourglassEmpty),
            Triple(Route.Insights, "Insights", Icons.Outlined.QueryStats),
            Triple(Route.Zones, "Time zones", Icons.Outlined.Public),
            Triple(Route.Places, "Places", Icons.Outlined.LocationOn),
            Triple(Route.FreeTime, "Share free times", Icons.Outlined.Event),
        )) NavigationDrawerItem(
            label = { Text(label) }, icon = { Icon(icon, null) }, selected = false,
            onClick = { open(route) }, modifier = Modifier.padding(horizontal = 12.dp),
        )
        NavigationDrawerItem(
            label = { Text("Look back") }, icon = { Icon(Icons.Outlined.History, null) }, selected = false,
            onClick = onLookBack, modifier = Modifier.padding(horizontal = 12.dp),
        )
        HorizontalDivider(Modifier.padding(vertical = 12.dp, horizontal = 28.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 28.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Calendars", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            Text("Edit", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge, modifier = Modifier.clip(CircleShape).clickable { open(Route.Calendars) }.padding(8.dp))
        }
        val accounts by host.store.accounts.collectAsState()
        // Under each account, its calendars, as Google Calendar's menu lists them.
        val groups = calendars.filter { it.route == com.wasimaster.wmcalendar.engine.Route.ACTIVE }.groupBy { it.accountId }
        for ((accountId, list) in groups) {
            val name = accounts.firstOrNull { it.id == accountId }?.let { accountTitle(it) }
            // No heading that only repeats the one calendar under it.
            val repeats = list.size == 1 && name != null && list[0].title == name.substringBefore(" · ")
            if (name != null && groups.size > 1 && !repeats) {
                Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(32.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
                        Text(name.take(1).uppercase(), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                    }
                    Column(Modifier.padding(start = 14.dp).weight(1f)) {
                        Text(name.substringBefore(" · "), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        name.substringAfter(" · ", "").takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
            for (c in list) {
                Row(
                    // One checkbox for a screen reader, named by the calendar, rather than a bare row and a box with no name.
                    Modifier.fillMaxWidth().toggleable(c.visible, role = Role.Checkbox) { v -> scope.launch { runCatching { host.store.setVisible(c.id, v) } } }.padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = c.visible, onCheckedChange = null, modifier = Modifier.padding(12.dp),
                        colors = CheckboxDefaults.colors(checkedColor = Color(c.shownColor), uncheckedColor = Color(c.shownColor)),
                    )
                    Text(c.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        CalendarSetsRow()
        HorizontalDivider(Modifier.padding(vertical = 12.dp, horizontal = 28.dp))
        NavigationDrawerItem(
            label = { Text("Settings") },
            icon = { Icon(Icons.Outlined.Settings, null) },
            selected = false,
            onClick = { open(Route.Settings) },
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        Spacer(Modifier.height(12.dp))
    }
}

/** An account as the menu heads it: "Google · ana@example.com", or the local calendars' name. */
private fun accountTitle(a: Account): String {
    val kind = when (a.kind) {
        SourceKind.LOCAL -> return a.label.ifBlank { "On this device" }
        SourceKind.GOOGLE, SourceKind.GOOGLE_TASKS -> "Google"
        SourceKind.MSGRAPH -> "Microsoft"
        SourceKind.CALDAV -> "CalDAV"
        SourceKind.ICS_URL -> "Subscriptions"
        SourceKind.HOLIDAYS -> "Holidays"
        else -> a.label.ifBlank { a.kind.name.lowercase().replaceFirstChar { it.titlecase() } }
    }
    val who = a.user.ifBlank { a.label }
    return if (who.isBlank() || who == kind) kind else "$kind · $who"
}

/** Notes where each press comes down, and the size it lands on, into [into]: x, y, width, height. Consumes nothing. */
private fun Modifier.pressTracker(into: FloatArray): Modifier = this
    .onSizeChanged {
        into[2] = it.width.toFloat()
        into[3] = it.height.toFloat()
    }
    .pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                if (e.type == PointerEventType.Press) e.changes.firstOrNull()?.let {
                    into[0] = it.position.x
                    into[1] = it.position.y
                }
            }
        }
    }

/**
 * The drawer, reading whether it is open here and nowhere else: opening or closing it then
 * recomposes this alone, not the whole calendar screen around it.
 */
@Composable
private fun SwipeDrawer(drawer: DrawerState, wide: Boolean, hidden: Boolean, drawerContent: @Composable () -> Unit, content: @Composable () -> Unit) {
    if (wide) {
        // The side panel stands in for it.
        Box(if (hidden) Modifier.clearAndSetSemantics { } else Modifier) { content() }
        return
    }
    ModalNavigationDrawer(
        drawerState = drawer, gesturesEnabled = drawer.isOpen, drawerContent = drawerContent, content = content,
        modifier = if (hidden) Modifier.clearAndSetSemantics { } else Modifier,
    )
}

/**
 * The add button's menu: a scrim over the whole screen, the choices growing sideways out of the
 * button's edge nearest first, and the button turning into a round close button. Its animation is
 * read here and in draw only, so opening it recomposes nothing else.
 */
@Composable
private fun AddMenu(
    openState: MutableState<Boolean>,
    end: Boolean,
    lift: Dp,
    items: List<Triple<ImageVector, String, () -> Unit>>,
    onDismiss: () -> Unit,
    fab: @Composable (Float) -> Unit,
) {
    val motion = LocalMotion.current
    val open = openState.value
    val scrim = animateFloatAsState(if (open) 0.6f else 0f, if (open) motion.enter(220) else motion.exit(160), label = "scrim")
    val morph = animateFloatAsState(if (open) 1f else 0f, if (open) motion.enter(220) else motion.exit(150), label = "morph")
    val shown = remember { MutableTransitionState(false) }
    shown.targetState = open
    // Gone once closed and settled.
    if (!open && shown.isIdle && !shown.currentState && morph.value == 0f && scrim.value == 0f) return
    // Esc closes it: the calendar's own key handler sees the key, since the focus stays there.
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize()
                .drawBehind { drawRect(Color.Black.copy(alpha = scrim.value)) }
                // Out of a screen reader's way, as an unnamed button over the whole screen: the add button itself turns into the close.
                .then(if (open) Modifier.clearAndSetSemantics { }.clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss) else Modifier),
        )
        Column(
            Modifier.align(if (end) Alignment.BottomEnd else Alignment.BottomStart)
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp + lift),
            horizontalAlignment = if (end) Alignment.End else Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items.forEachIndexed { n, (icon, label, go) ->
                val order = items.size - 1 - n
                AnimatedVisibility(
                    visibleState = shown,
                    enter = expandHorizontally(motion.enter(260, 40 * order), expandFrom = if (end) Alignment.End else Alignment.Start) +
                        fadeIn(motion.enter(160, 40 * order)) + slideInVertically(motion.enter(260, 40 * order)) { it / 2 },
                    exit = shrinkHorizontally(motion.exit(150), shrinkTowards = if (end) Alignment.End else Alignment.Start) + fadeOut(motion.exit(110)),
                ) { DialItem(icon, label, go) }
            }
            if (open || morph.value > 0f) fab(morph.value)
        }
    }
}
