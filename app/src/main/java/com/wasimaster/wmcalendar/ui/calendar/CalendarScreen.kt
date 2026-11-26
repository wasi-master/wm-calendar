package com.wasimaster.wmcalendar.ui.calendar

import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.selection.toggleable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Checklist
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.LocationOn
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Public
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.QueryStats
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Mail
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Event
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.History
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Schedule
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.HourglassEmpty
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.LocalFireDepartment
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.settings.Looks
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.editor.EditorTarget
import com.wasimaster.wmcalendar.ui.grids.TimeGridState
import com.wasimaster.wmcalendar.ui.kit.LocalMotion
import com.wasimaster.wmcalendar.ui.kit.pressDip
import com.wasimaster.wmcalendar.ui.kit.rememberHaptics
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Add
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.CalendarMonth
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.DateRange
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ArrowDropDown
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.AutoAwesome
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.CheckCircle
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Close
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Menu
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Search
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Today
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Settings
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ViewAgenda
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ViewColumn
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ViewDay
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ViewWeek
import kotlinx.coroutines.launch
import androidx.compose.ui.layout.positionInRoot
import kotlinx.coroutines.flow.collectLatest
import com.wasimaster.wmcalendar.ui.common.orNull
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.YearMonth
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toJavaMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** The views the calendar can show. Day, 3-day, N-day and Week are one grid at different widths. */
enum class ViewKind(val label: Int) {
    MONTH(R.string.view_month), WEEK(R.string.view_week), THREE(R.string.view_three), DAY(R.string.view_day),
    NDAYS(R.string.s_ndays), AGENDA(R.string.view_agenda), YEAR(R.string.view_year), DIAL(R.string.view_dial),
    /** A small month above the chosen day's events. */
    SPLIT(R.string.view_split);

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

    val icon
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarScreen(open: (String) -> Unit, onEdit: (EditorTarget) -> Unit) {
    val host = LocalHost.current
    val p = host.prefs
    val context = LocalContext.current
    val motion = LocalMotion.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val start = remember { if (p[S.rememberView]) p[S.lastView] else p[S.defaultView] }
    var view by rememberSaveable { mutableStateOf(start) }
    val kind = ViewKind.of(view)
    var selected by rememberSaveable { mutableStateOf(host.today.toString()) }
    val selectedDate = LocalDate.parse(selected)
    // Read only where it is shown (the title, the month strip): a page turn must not recompose the whole screen,
    // which would hand every month page new callbacks and make each draw itself again.
    val shownMonthState = remember { mutableStateOf(yearMonthFrom(selectedDate)) }
    var shownMonth by shownMonthState
    var detail by remember { mutableStateOf<Instance?>(null) }
    var menu by remember { mutableStateOf(false) }
    /** The small month under the bar, opened from the month's name as in Google Calendar. */
    var picker by rememberSaveable { mutableStateOf(false) }
    /** The new-item menu the add button opens: event, task, quick add. */
    // Kept as a state object and read only inside the button and the menu, so opening it recomposes neither the screen nor the view.
    val dialState = remember { mutableStateOf(false) }
    // Saved: a task being typed in the sheet would otherwise go on rotation (saved as its ISO text).
    var newTask by rememberSaveable(stateSaver = com.wasimaster.wmcalendar.ui.common.LocalDateSaver.orNull()) { mutableStateOf<LocalDate?>(null) }
    val cal = com.wasimaster.wmcalendar.ui.kit.LocalCalendarColors.current
    // Where the last finger came down, over the whole screen and over the view: what opens next grows out of there.
    // Plain arrays, not state: a tap must not recompose anything.
    val screenPress = remember { FloatArray(4) }
    val viewPress = remember { FloatArray(4) }
    fun originOf(a: FloatArray) = if (a[2] <= 0f || a[3] <= 0f) androidx.compose.ui.graphics.TransformOrigin.Center
        else androidx.compose.ui.graphics.TransformOrigin((a[0] / a[2]).coerceIn(0f, 1f), (a[1] / a[3]).coerceIn(0f, 1f))
    /** The view the last switch came from: month to day zooms out of the tapped cell. */
    var zoomFromTap by remember { mutableStateOf(false) }
    // Where every view's events are, and the switch now flying them from one view to the next.
    val morphRegistry = remember { com.wasimaster.wmcalendar.ui.grids.MorphRegistry() }
    var morphRun by remember { mutableStateOf<MorphRun?>(null) }
    var morphSerial by remember { mutableStateOf(0) }
    // How hidden the new view is while its events fly in: written by the morph, read only in a layer.
    val morphVeil = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    // Today's ripple: started by the Today button, read in draw by whichever view shows today.
    val todayPulse = remember { androidx.compose.animation.core.Animatable(0f) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val style = Looks.grid(context, p)
    val nDays = p[S.nDays]
    // Saved: back from the editor or settings, or turned on its side, the grid stays on the days, zoom and hour it was left at.
    val gridState = rememberSaveable(saver = TimeGridState.Saver) {
        // A week opened at launch starts on the week's first day, as a swipe or Today would leave it.
        val anchor = if (kind.isGrid && kind.days(nDays) == 7) selectedDate.previousOrSame(style.firstDay) else selectedDate
        TimeGridState(anchor, kind.days(nDays), p[S.hourHeight], p[S.scrollTo].toFloat()).also {
            it.firstDay = style.firstDay
            it.snap = Looks.daySnap(p)
        }
    }
    gridState.firstDay = style.firstDay
    gridState.snap = Looks.daySnap(p)
    // The hour height setting, changed while away, still applies: only a pinch since it was set is kept over it.
    var hourPref by rememberSaveable { mutableStateOf(p[S.hourHeight]) }
    LaunchedEffect(p[S.hourHeight]) {
        if (p[S.hourHeight] != hourPref) {
            hourPref = p[S.hourHeight]
            gridState.hourHeightDp = hourPref
        }
    }

    fun switchTo(next: ViewKind, at: LocalDate? = null, zoom: Boolean = false) {
        if (next == kind) return
        // Leaving a day or week view, the next view opens where it was swiped to, not on a day chosen before the swipe.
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
        // The schedule opens on the chosen day: its title starts there, not on a month another view was swiped to.
        if (next == ViewKind.AGENDA) shownMonth = yearMonthFrom(anchor)
        view = next.name
        p[S.lastView] = next.name
        // Started at once, not next frame: the grid's first frame is already on the right days, with their events.
        if (next.isGrid) scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            if (was.isGrid) gridState.morphTo(next.days(nDays), anchor, motion.glide())
            else {
                gridState.daysVisible.snapTo(next.days(nDays).toFloat())
                gridState.snapTo(anchor)
            }
        }
    }

    // The days any view might open on, loaded ahead off the main thread and again after each change: a
    // view that a switch opens draws its events in its first frame, so they fly at once, as Google's do.
    LaunchedEffect(selectedDate, style.firstDay) {
        kotlinx.coroutines.flow.combine(host.store.changes, host.store.collections) { a, b -> a to b }.collectLatest {
            kotlinx.coroutines.delay(300)
            val weeks = com.wasimaster.wmcalendar.ui.grids.monthWeeks(yearMonthFrom(selectedDate), style.firstDay, p[S.sixWeeks])
            val weekBefore = com.wasimaster.wmcalendar.ui.grids.WeekSpanLayout.weekStart(selectedDate.minusDays(10), style.firstDay)
            val weekAfter = com.wasimaster.wmcalendar.ui.grids.WeekSpanLayout.weekStart(selectedDate.plusDays(17), style.firstDay).plusDays(6)
            val first = minOf(weeks.first(), weekBefore, selectedDate.minusDays(3))
            val last = maxOf(weeks.last().plusDays(6), weekAfter, selectedDate.plusDays(45))
            Loaded.warm(host, com.wasimaster.wmcalendar.engine.DayRange(first, last))
        }
    }

    // Another app asked for a day: go there in whatever view is showing.
    // Each jump once: back from the editor or settings, the last one must not pull the calendar away from where it was left.
    var seenSignal by rememberSaveable { mutableStateOf(-1) }
    LaunchedEffect(TodaySignal.serial) {
        if (TodaySignal.serial == seenSignal) return@LaunchedEffect
        seenSignal = TodaySignal.serial
        val day = TodaySignal.target ?: return@LaunchedEffect
        selected = day.toString()
        shownMonth = yearMonthFrom(day)
        if (kind.isGrid) gridState.goTo(day, motion.glide())
    }

    host.openRequest?.let { req ->
        LaunchedEffect(req) {
            detail = req
            host.openRequest = null
        }
    }

    // Read through derived state: the grid's position changes every frame of a swipe, its month seldom.
    val gridMonth by remember(gridState) { androidx.compose.runtime.derivedStateOf { yearMonthFrom(gridState.centerDay) } }
    val gridDay by remember(gridState) { androidx.compose.runtime.derivedStateOf { gridState.centerDay } }
    val titleMonth: () -> YearMonth = {
        when {
            // The schedule too: its title follows the month scrolled to, as the month views' do.
            kind == ViewKind.MONTH || kind == ViewKind.SPLIT || kind == ViewKind.AGENDA -> shownMonthState.value
            kind.isGrid -> gridMonth
            else -> yearMonthFrom(selectedDate)
        }
    }

    // A wide window keeps the side menu open beside the calendar and opens events in a pane.
    val wide = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 840
    // Looking back through the journal: which change the calendar is shown from before.
    var lookBack by rememberSaveable { mutableStateOf(false) }
    var pastIndex by rememberSaveable { mutableStateOf(0) }
    val moments by androidx.compose.runtime.produceState(emptyList<com.wasimaster.wmcalendar.data.CalendarStore.Moment>(), lookBack) {
        value = if (!lookBack) emptyList() else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { host.store.moments() }
    }
    val pastGroup = if (lookBack) moments.getOrNull(pastIndex)?.group else null
    val openHere: (String) -> Unit = { r -> if (r == "lookback") { pastIndex = 0; lookBack = true } else open(r) }
    val calendarsNow by host.store.collections.collectAsState()
    val keyFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    var palette by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { keyFocus.requestFocus() } }

    fun goToday() {
        haptics.click()
        if (!motion.still) scope.launch {
            // After the view has had time to arrive at today, so the ripple is seen where it lands.
            kotlinx.coroutines.delay(260)
            todayPulse.snapTo(0f)
            todayPulse.animateTo(1f, androidx.compose.animation.core.tween(1100, easing = androidx.compose.animation.core.LinearEasing))
            todayPulse.snapTo(0f)
        }
        selected = host.today.toString()
        if (kind.isGrid) scope.launch { gridState.goTo(host.today, motion.glide()) }
        shownMonth = yearMonthFrom(host.today)
        TodaySignal.bump()
    }

    fun newEvent() {
        val base = if (kind.isGrid) gridState.centerDay else selectedDate
        val startAt = nextSlot(base, host.now)
        onEdit(EditorTarget.New(startAt, startAt.plusMinutes(p[S.defaultLength].toLong()), false))
    }

    /** One page back or on: a day, a week, a month or a year, as the view shows. */
    fun step(dir: Int) {
        if (kind.isGrid) {
            // From the left edge the grid is going to: from the middle day, three days would move four on and two back.
            val left = LocalDate.ofEpochDay(kotlin.math.round(gridState.position.targetValue).toLong())
            scope.launch { gridState.goTo(left.plusDays((dir * kind.days(nDays)).toLong()), motion.glide()) }
        } else TodaySignal.bump(when (kind) {
            // From the month on screen, which a swipe may have moved away from the chosen day's.
            ViewKind.MONTH, ViewKind.SPLIT -> (if (yearMonthFrom(selectedDate) == shownMonth) selectedDate else shownMonth.atDay(1)).plusMonths(dir.toLong())
            ViewKind.YEAR -> selectedDate.plusYears(dir.toLong())
            ViewKind.AGENDA -> selectedDate.plusWeeks(dir.toLong())
            else -> selectedDate.plusDays(dir.toLong())
        })
    }

    fun act(a: KeyAction) {
        a.view?.let { v -> switchTo(v); return }
        when (a) {
            KeyAction.PALETTE -> palette = true
            KeyAction.TODAY -> goToday()
            KeyAction.PREVIOUS -> step(-1)
            KeyAction.NEXT -> step(1)
            KeyAction.NEW_EVENT -> newEvent()
            KeyAction.QUICK_ADD -> open("quickadd")
            KeyAction.SEARCH -> open("search")
            // Refused undos (a read-only calendar, a full disk) must not end the app: these coroutines have no handler.
            KeyAction.UNDO -> scope.launch { runCatching { host.store.lastUndoable()?.let { host.store.undo(it) } }.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it else host.say(it.message ?: it.javaClass.simpleName) } }
            KeyAction.TASKS -> open("tasks")
            KeyAction.INVITES -> open("invites")
            KeyAction.SETTINGS -> open("settings")
            else -> Unit
        }
    }

    fun commands(q: String): List<Command> {
        val keys = Shortcuts.bindings(p)
        val fixed = ArrayList<Command>()
        for (a in KeyAction.entries) if (a != KeyAction.PALETTE) fixed += Command(context.getString(a.label), keys[a]?.label()) { act(a) }
        for (v in listOf(ViewKind.NDAYS, ViewKind.DIAL, ViewKind.SPLIT)) fixed += Command(if (v == ViewKind.NDAYS) context.getString(R.string.view_ndays, nDays) else context.getString(v.label)) { switchTo(v) }
        for ((route, label) in listOf(
            "habits" to R.string.habits_title, "countdowns" to R.string.countdowns_title, "planner" to R.string.planner_title,
            "calendars" to R.string.calendars, "health" to R.string.health_title, "sync" to R.string.sync_title,
            "theme" to R.string.studio_title, "keys" to R.string.keys_title,
            "insights" to R.string.insights_title, "zones" to R.string.zones_title, "places" to R.string.places_title,
            "free" to R.string.free_title, "lookback" to R.string.past_title,
        )) fixed += Command(context.getString(label)) { openHere(route) }
        for (pg in com.wasimaster.wmcalendar.settings.Page.entries) fixed += Command(context.getString(R.string.settings) + ": " + context.getString(pg.title)) { open(pg.route) }
        for (c in calendarsNow.filter { it.route == com.wasimaster.wmcalendar.engine.Route.ACTIVE }) {
            fixed += Command(context.getString(if (c.visible) R.string.palette_hide else R.string.palette_show, c.title)) { scope.launch { host.store.setVisible(c.id, !c.visible) } }
        }
        val text = q.trim()
        if (text.isEmpty()) return fixed
        val words = text.lowercase().split(' ').filter { it.isNotEmpty() }
        val found = fixed.filter { c -> words.all { it in c.label.lowercase() } }
        // A date typed in jumps there; anything else can become an event.
        val read = runCatching { com.wasimaster.wmsuite.whenparse.When.parseAny(text, host.now, java.util.Locale.getDefault().language) }.getOrNull()
        val jump = read?.date?.takeIf { read.title.isBlank() }?.let { d -> Command(context.getString(R.string.palette_go, longDate(d))) { TodaySignal.bump(d) } }
        val add = Command(context.getString(R.string.palette_add, text)) { open("quickadd?text=" + android.net.Uri.encode(text)) }
        return listOfNotNull(jump) + found + add
    }

    val activity = remember(context) {
        var c = context
        while (c is android.content.ContextWrapper && c !is android.app.Activity) c = c.baseContext
        c as? android.app.Activity
    }
    // Text or a calendar file dragged in from another window.
    val dropTarget = remember {
        object : androidx.compose.ui.draganddrop.DragAndDropTarget {
            override fun onDrop(event: androidx.compose.ui.draganddrop.DragAndDropEvent): Boolean {
                val de = event.toAndroidDragEvent()
                val item = de.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0) ?: return false
                item.uri?.let { uri ->
                    activity?.requestDragAndDropPermissions(de)
                    com.wasimaster.wmcalendar.Wiring.pendingImport.value = uri
                    return true
                }
                val text = item.text?.toString()?.trim().orEmpty()
                if (text.isEmpty()) return false
                open("quickadd?text=" + android.net.Uri.encode(text.take(500)))
                return true
            }
        }
    }

    val longQuick = p[S.fabLong] == "quick"
    val fabEnd = p[S.fabSide] != "start"
    // Only the open state is read here; the menu's own animation runs in AddMenu, so it never recomposes the screen.
    /** The add button: a tap opens its menu, a long press goes straight to the editor or quick add. */
    val addFab: @Composable (Float) -> Unit = { t ->
        val opened = t > 0.5f
        val shape = androidx.compose.foundation.shape.RoundedCornerShape(androidx.compose.ui.unit.lerp(16.dp, 28.dp, t))
        androidx.compose.material3.Surface(
            shape = shape,
            color = androidx.compose.ui.graphics.lerp(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.primary, t),
            contentColor = androidx.compose.ui.graphics.lerp(MaterialTheme.colorScheme.onPrimaryContainer, MaterialTheme.colorScheme.onPrimary, t),
            shadowElevation = 6.dp,
            modifier = Modifier.size(56.dp).clip(shape).combinedClickable(
                onClickLabel = stringResource(R.string.new_event),
                onLongClickLabel = stringResource(if (longQuick) R.string.quick_title else R.string.new_event),
                onClick = { haptics.click(); dialState.value = !dialState.value },
                onLongClick = { haptics.lift(); dialState.value = false; if (longQuick) open("quickadd") else newEvent() },
            ),
        ) {
            Box(Modifier.rotate(90f * t), contentAlignment = Alignment.Center) {
                if (opened) Icon(Icons.Outlined.Close, stringResource(R.string.close)) else Icon(Icons.Outlined.Add, stringResource(R.string.new_event))
            }
        }
    }
    Row(
        Modifier.fillMaxSize()
            .focusRequester(keyFocus).focusable()
            .onKeyEvent { e -> Shortcuts.match(p, e)?.let { act(it); true } ?: false }
            .dragAndDropTarget(
                shouldStartDragAndDrop = { e -> e.mimeTypes().any { it.startsWith("text/") || it == "application/ics" || it == "application/octet-stream" } },
                target = dropTarget,
            ),
    ) {
    if (wide) Drawer(kind, p[S.viewsOffered].map(ViewKind::of), onView = { switchTo(it) }, open = openHere, permanent = true)
    Box(Modifier.weight(1f).pressTracker(screenPress)) {
    SwipeDrawer(
        drawer = drawer,
        wide = wide,
        // The event page covers the calendar: TalkBack must not wander onto the days behind it. Beside it, it does not.
        hidden = detail != null && !(wide && p[S.sidePane]),
        drawerContent = {
            Drawer(kind, p[S.viewsOffered].map(ViewKind::of), onView = {
                scope.launch { drawer.close() }
                switchTo(it)
            }, open = {
                scope.launch { drawer.close() }
                openHere(it)
            })
        },
    ) {
        Scaffold(
            containerColor = cal.page,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = cal.page, scrolledContainerColor = cal.page),
                    navigationIcon = {
                        if (!wide) IconButton(onClick = { scope.launch { drawer.open() } }) { Icon(Icons.Outlined.Menu, stringResource(R.string.open_drawer)) }
                    },
                    title = {
                        Row(
                            Modifier.clip(MaterialTheme.shapes.small)
                                // A tap opens the small month, as in Google Calendar; a long press lists the views.
                                .combinedClickable(onClick = { haptics.click(); picker = !picker }, onLongClick = { haptics.lift(); menu = true })
                                .padding(vertical = 4.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AnimatedContent(
                                targetState = titleMonth(),
                                // The name slides the way the calendar went: a later month from the right, an earlier from the left.
                                transitionSpec = { titleSwap(motion.still, forward = targetState >= initialState) },
                                label = "title",
                            ) { m -> Text(monthTitle(m, host.today), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Normal, maxLines = 1) }
                            val turn by androidx.compose.animation.core.animateFloatAsState(if (picker) 180f else 0f, motion.glide(), label = "caret")
                            Icon(Icons.Outlined.ArrowDropDown, null, Modifier.padding(start = 2.dp).size(24.dp).rotate(turn))
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                for (v in p[S.viewsOffered].map(ViewKind::of)) {
                                    DropdownMenuItem(
                                        text = { Text(if (v == ViewKind.NDAYS) stringResource(R.string.view_ndays, nDays) else stringResource(v.label)) },
                                        leadingIcon = { Icon(v.icon, null) },
                                        onClick = {
                                            menu = false
                                            switchTo(v)
                                        },
                                    )
                                }
                            }
                        }
                    },
                    actions = {
                        IconButton(onClick = { open("search") }) { Icon(Icons.Outlined.Search, stringResource(R.string.search)) }
                        TodayButton(host.today.day) { goToday() }
                        IconButton(onClick = { open("tasks") }) { Icon(Icons.Outlined.CheckCircle, stringResource(R.string.tasks_title)) }
                    },
                )
            },
            bottomBar = {
                if (p[S.navStyle] == "bar") {
                    androidx.compose.material3.NavigationBar {
                        for (v in p[S.viewsOffered].map(ViewKind::of).take(5)) {
                            NavigationBarItem(
                                selected = v == kind, onClick = { switchTo(v) },
                                icon = { Icon(v.icon, null) },
                                label = { Text(if (v == ViewKind.NDAYS) stringResource(R.string.view_ndays, nDays) else stringResource(v.label), maxLines = 1) },
                            )
                        }
                    }
                }
            },
            floatingActionButtonPosition = when (p[S.fabSide]) {
                "start" -> androidx.compose.material3.FabPosition.Start
                "center" -> androidx.compose.material3.FabPosition.Center
                else -> androidx.compose.material3.FabPosition.End
            },
            floatingActionButton = {
                // Hidden while an event's details are up, so it never sits on their buttons; the open menu draws its own over everything.
                if (p[S.showFab] && detail == null && !dialState.value) addFab(0f)
            },
        ) { pad ->
            // Year, month, week, three days, day: pinch sideways to move along them.
            val ladder = listOf(ViewKind.YEAR, ViewKind.MONTH, ViewKind.WEEK, ViewKind.THREE, ViewKind.DAY)
            var mouseAt by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
            var ctxMenu by remember { mutableStateOf<Pair<Instance?, LocalDateTime?>?>(null) }
            Box(Modifier.fillMaxSize().padding(pad)) {
            Column(Modifier.fillMaxSize()) {
            AnimatedVisibility(picker, enter = androidx.compose.animation.expandVertically(motion.glide()) + fadeIn(motion.fadeIn()), exit = androidx.compose.animation.shrinkVertically(motion.glide()) + fadeOut(motion.fadeOut())) {
                MonthPicker(
                    current = when { kind.isGrid -> gridDay; kind == ViewKind.MONTH || kind == ViewKind.SPLIT -> shownMonth.atDay(1); else -> selectedDate },
                    style = style,
                    // The month views already show the month: only the strip of months, as Google Calendar does there.
                    stripOnly = kind == ViewKind.MONTH || kind == ViewKind.SPLIT,
                    onPick = { d -> TodaySignal.bump(d) },
                )
            }
            if (!lookBack) AwayStrip(onOpen = { detail = it })
            Box(Modifier.weight(1f).fillMaxWidth().pinchBetweenViews(
                enabled = p[S.pinchViews] && kind in ladder,
                onIn = { ladder.getOrNull(ladder.indexOf(kind) + 1)?.let { switchTo(it) } },
                onOut = { ladder.getOrNull(ladder.indexOf(kind) - 1)?.let { switchTo(it) } },
            ).pressTracker(viewPress).onGloballyPositioned { morphRegistry.container = it }.pointerInput(Unit) {
                // Where a mouse is, so a right-click menu opens under it.
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        e.changes.firstOrNull()?.takeIf { it.type == androidx.compose.ui.input.pointer.PointerType.Mouse }?.let { mouseAt = it.position }
                    }
                }
            }) {
                androidx.compose.runtime.CompositionLocalProvider(LocalCalendarMenu provides { i, t -> if (pastGroup == null) ctxMenu = i to t }, LocalPast provides pastGroup, com.wasimaster.wmcalendar.ui.grids.LocalMorph provides morphRegistry, com.wasimaster.wmcalendar.ui.grids.LocalTodayPulse provides todayPulse.asState()) {
                AnimatedContent(
                    targetState = when {
                        kind.isGrid -> "grid"
                        else -> kind.name
                    },
                    transitionSpec = {
                        val flying = morphRun != null
                        if (flying && zoomFromTap) {
                            // Into a day: the day's events fly out of the cell while the day comes up behind them.
                            // The day itself does not scale: the morph measures it as it lands, and a scaling view would move the landing places.
                            // Nor does the month: the events still on it are flown from where it drew them.
                            fadeIn(motion.enter(120)) togetherWith fadeOut(motion.tween(200))
                        } else if (flying) {
                            // The events carry the change; the views only hand over under them, the old one
                            // dimming away while the events leave it, as Google Calendar's does.
                            fadeIn(motion.enter(120)) togetherWith fadeOut(motion.tween(220))
                        } else if (zoomFromTap && !motion.still) {
                            // Into a day from the month: the day grows out of the cell that was tapped, the month gives way.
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
                            onNew = { d -> onEdit(EditorTarget.New(nextSlot(d, host.now), nextSlot(d, host.now).plusMinutes(p[S.defaultLength].toLong()), false)) },
                            onOpen = { if (pastGroup == null) detail = it },
                        )
                        "SPLIT" -> SplitView(
                            selected = selectedDate,
                            style = style,
                            onMonth = { shownMonth = it },
                            onSelect = { selected = it.toString() },
                            onOpen = { if (pastGroup == null) detail = it },
                            onNew = { d -> if (pastGroup == null) onEdit(EditorTarget.New(nextSlot(d, host.now), nextSlot(d, host.now).plusMinutes(p[S.defaultLength].toLong()), false)) },
                        )
                        "DIAL" -> DialView(day = selectedDate, onDay = { selected = it.toString() }, onOpen = { if (pastGroup == null) detail = it })
                        // Built again on a jump (Today, the small month), so it lands on the new day.
                        "AGENDA" -> androidx.compose.runtime.key(TodaySignal.serial) { AgendaView(anchor = selectedDate, onOpen = { if (pastGroup == null) detail = it }, onVisibleMonth = { shownMonth = it }) }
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
                Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(mouseAt.x.toInt(), mouseAt.y.toInt()) }) {
                    DropdownMenu(ctxMenu != null, { ctxMenu = null }) {
                        val (ci, ct) = ctxMenu ?: (null to null)
                        if (ci != null) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.menu_open)) }, onClick = { ctxMenu = null; detail = ci })
                            if (!ci.readOnly) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.edit)) }, onClick = { ctxMenu = null; onEdit(EditorTarget.Existing(ci.masterId, ci.key.occurrence)) })
                                DropdownMenuItem(text = { Text(stringResource(R.string.duplicate)) }, onClick = { ctxMenu = null; host.change { host.store.duplicate(ci.masterId, null, "you").second } })
                                // A repeating event asks which occurrences, so its delete goes through the details.
                                if (!ci.recurring) DropdownMenuItem(text = { Text(stringResource(R.string.delete)) }, onClick = { ctxMenu = null; host.change { host.store.delete(ci.masterId, ci.key.occurrence, com.wasimaster.wmcalendar.engine.EditScope.ALL, "you") } })
                            }
                        } else if (ct != null) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.menu_new_here)) }, onClick = { ctxMenu = null; onEdit(EditorTarget.New(ct, ct.plusMinutes(p[S.defaultLength].toLong()), false)) })
                            DropdownMenuItem(text = { Text(stringResource(R.string.quick_title)) }, onClick = { ctxMenu = null; open("quickadd") })
                        }
                    }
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
            lift = if (p[S.navStyle] == "bar") 80.dp else 0.dp,
            items = listOf(
                Triple(Icons.Outlined.AutoAwesome, stringResource(R.string.quick_title)) { dialState.value = false; open("quickadd") },
                Triple(Icons.Outlined.CheckCircle, stringResource(R.string.fab_task)) { dialState.value = false; newTask = if (kind.isGrid) gridState.centerDay else selectedDate },
                Triple(Icons.Outlined.Event, stringResource(R.string.fab_event)) { dialState.value = false; newEvent() },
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
                val item = morphRegistry.snapshot()[com.wasimaster.wmcalendar.ui.grids.morphKey(i)]
                if (c == null || !c.isAttached || item == null || !morphRegistry.onScreen(item.rect)) null
                else SheetSource(item.rect.translate(c.positionInRoot()), item.fill, item.corner)
            },
            side = wide && p[S.sidePane],
            instance = detail,
            onDismiss = { detail = null },
            onEdit = { i ->
                detail = null
                onEdit(EditorTarget.Existing(i.masterId, i.key.occurrence))
            },
            onHistory = { uid ->
                detail = null
                open("history/$uid")
            },
        )
}
    }
    if (palette) CommandPalette(::commands) { palette = false }
    newTask?.let { day -> com.wasimaster.wmcalendar.ui.tasks.TaskSheet(com.wasimaster.wmcalendar.ui.tasks.TaskTarget.New(day), onDismiss = { newTask = null }, onOpenSubtask = {}) }
}

/** One choice in the add button's menu: a pill with an icon and a word. */
@Composable
private fun DialItem(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    androidx.compose.material3.Surface(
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

/** Everything that wants to know Today was tapped, without a reference to the screen. */
object TodaySignal {
    var serial by mutableStateOf(0)
        private set

    /** The day to go to; null for today. */
    var target: LocalDate? = null
        private set

    fun bump(day: LocalDate? = null) {
        target = day
        serial++
    }
}

private fun titleSwap(still: Boolean, forward: Boolean): ContentTransform =
    if (still) fadeIn() togetherWith fadeOut()
    else {
        val sign = if (forward) 1 else -1
        val spec = androidx.compose.animation.core.tween<androidx.compose.ui.unit.IntOffset>(320, easing = androidx.compose.animation.core.CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f))
        (androidx.compose.animation.slideInHorizontally(spec) { sign * it / 3 } + fadeIn(androidx.compose.animation.core.tween(200, 60))) togetherWith
            (androidx.compose.animation.slideOutHorizontally(spec) { -sign * it / 3 } + fadeOut(androidx.compose.animation.core.tween(120)))
    }

/** "November" in this year, "November 2027" in any other. */
fun monthTitle(m: YearMonth, today: LocalDate): String {
    val name = m.month.toJavaMonth().getDisplayName(TextStyle.FULL_STANDALONE, Locale.getDefault()).replaceFirstChar { it.titlecase(Locale.getDefault()) }
    return if (m.year == today.year) name else "$name ${m.year}"
}

/** The next quarter hour on [day] if it is today, else 9:00 on that day. */
fun nextSlot(day: LocalDate, now: LocalDateTime): LocalDateTime =
    if (day == now.toLocalDate()) now.withSecond(0).withNano(0).plusMinutes((15 - now.minute % 15).toLong()) else day.atTime(9, 0)

/** The calendar glyph with today's date in it, as Google and Apple draw it: an outlined page with a heavier top edge. */
@Composable
private fun TodayButton(day: Int, onClick: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val label = stringResource(R.string.go_to_today)
    IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = label }) {
        Box(
            Modifier.size(22.dp)
                .border(1.5.dp, ink, androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                .padding(top = 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.align(Alignment.TopCenter).offset(y = (-2).dp).fillMaxWidth().height(3.5.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)).background(ink))
            Text(day.toString(), fontSize = 11.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold, color = ink)
        }
    }
}

@Composable
private fun Drawer(current: ViewKind, offered: List<ViewKind>, onView: (ViewKind) -> Unit, open: (String) -> Unit, permanent: Boolean = false) {
    if (permanent) androidx.compose.material3.PermanentDrawerSheet(Modifier.width(300.dp)) { DrawerBody(current, offered, onView, open) }
    else ModalDrawerSheet { DrawerBody(current, offered, onView, open) }
}

@Composable
private fun DrawerBody(current: ViewKind, offered: List<ViewKind>, onView: (ViewKind) -> Unit, open: (String) -> Unit) {
    val host = LocalHost.current
    val calendars by host.store.collections.collectAsState()
    val nDays = host.prefs[S.nDays]
    run {
        // Its own layer: while the drawer slides, its long list is moved, not drawn again each frame.
        Column(Modifier.graphicsLayer().verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
            Text(stringResource(R.string.app_name), Modifier.padding(horizontal = 28.dp, vertical = 12.dp), style = MaterialTheme.typography.titleMedium)
            for (v in offered) {
                NavigationDrawerItem(
                    label = { Text(if (v == ViewKind.NDAYS) stringResource(R.string.view_ndays, nDays) else stringResource(v.label)) },
                    icon = { Icon(v.icon, null) },
                    selected = v == current,
                    onClick = { onView(v) },
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp, horizontal = 28.dp))
            // Invitations waiting for an answer, counted off the main thread.
            val changes = host.store.changes.collectAsState().value
            val waiting by androidx.compose.runtime.produceState(0, changes, host.store.senderPolicy) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { host.store.invitations(host.today, host.zone).size }
            }
            NavigationDrawerItem(
                label = { Text(stringResource(R.string.invites_title)) }, icon = { Icon(Icons.Outlined.Mail, null) }, selected = false,
                badge = { if (waiting > 0) Text(waiting.toString()) },
                onClick = { open("invites") }, modifier = Modifier.padding(horizontal = 12.dp),
            )
            for ((route, label, icon) in listOf(
                Triple("tasks", R.string.tasks_title, Icons.Outlined.Checklist),
                Triple("habits", R.string.habits_title, Icons.Outlined.LocalFireDepartment),
                Triple("countdowns", R.string.countdowns_title, Icons.Outlined.HourglassEmpty),
                Triple("insights", R.string.insights_title, Icons.Outlined.QueryStats),
                Triple("zones", R.string.zones_title, Icons.Outlined.Public),
                Triple("places", R.string.places_title, Icons.Outlined.LocationOn),
                Triple("free", R.string.free_title, Icons.Outlined.Event),
                Triple("lookback", R.string.past_title, Icons.Outlined.History),
            )) NavigationDrawerItem(
                label = { Text(stringResource(label)) }, icon = { Icon(icon, null) }, selected = false,
                onClick = { open(route) }, modifier = Modifier.padding(horizontal = 12.dp),
            )
            HorizontalDivider(Modifier.padding(vertical = 12.dp, horizontal = 28.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.calendars), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                Text(stringResource(R.string.edit), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge, modifier = Modifier.clip(CircleShape).clickable { open("calendars") }.padding(8.dp))
            }
            val scope = rememberCoroutineScope()
            val accounts by host.store.accounts.collectAsState()
            // Under each account, its calendars, as Google Calendar's menu lists them.
            val groups = calendars.filter { it.route == com.wasimaster.wmcalendar.engine.Route.ACTIVE }.groupBy { it.accountId }
            for ((accountId, list) in groups) {
                val account = accounts.firstOrNull { it.id == accountId }
                val name = account?.let { com.wasimaster.wmcalendar.ui.calendars.accountTitle(it) }
                // No heading that only repeats the one calendar under it.
                val repeats = list.size == 1 && name != null && list[0].title == name.substringBefore(" · ")
                if (name != null && groups.size > 1 && !repeats) {
                    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(32.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
                            Text(name.take(1).uppercase(), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                        }
                        Column(Modifier.padding(start = 14.dp).weight(1f)) {
                            Text(name.substringBefore(" · "), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            name.substringAfter(" · ", "").takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
            for (c in list) {
                Row(
                    // One checkbox for TalkBack, named by the calendar, rather than a bare row and a box with no name.
                    Modifier.fillMaxWidth().toggleable(c.visible, role = androidx.compose.ui.semantics.Role.Checkbox) { v -> scope.launch { host.store.setVisible(c.id, v) } }.padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = c.visible, onCheckedChange = null, modifier = Modifier.minimumInteractiveComponentSize(),
                        colors = CheckboxDefaults.colors(checkedColor = Color(c.shownColor), uncheckedColor = Color(c.shownColor)),
                    )
                    Text(c.title, Modifier.weight(1f), maxLines = 1)
                }
            }
            }
            CalendarSetsRow()
            HorizontalDivider(Modifier.padding(vertical = 12.dp, horizontal = 28.dp))
            NavigationDrawerItem(
                label = { Text(stringResource(R.string.settings)) },
                icon = { Icon(Icons.Outlined.Settings, null) },
                selected = false,
                onClick = { open("settings") },
                modifier = Modifier.padding(horizontal = 12.dp),
            )
            Spacer(Modifier.height(12.dp))
        }
    }
}

/** A date written the long way in the phone's language: "Tuesday, 24 November". */
fun longDate(d: LocalDate): String = d.toJavaLocalDate().format(longFormat())

private var longFormatCache: Pair<Locale, DateTimeFormatter>? = null

/** The formatter for [longDate], built once per language rather than once per day. */
private fun longFormat(): DateTimeFormatter {
    val locale = Locale.getDefault()
    longFormatCache?.let { (l, f) -> if (l == locale) return f }
    return DateTimeFormatter.ofPattern("EEEE, d MMMM", locale).also { longFormatCache = locale to it }
}

/** Notes where each finger comes down, and the size it lands on, into [into]: x, y, width, height. Consumes nothing. */
private fun Modifier.pressTracker(into: FloatArray): Modifier = this
    .onSizeChanged { into[2] = it.width.toFloat(); into[3] = it.height.toFloat() }
    .pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Press) e.changes.firstOrNull()?.let { into[0] = it.position.x; into[1] = it.position.y }
            }
        }
    }

/**
 * The drawer, reading whether it is open here and nowhere else: opening or closing it then
 * recomposes this alone, not the whole calendar screen around it, so it never drops a frame.
 */
@Composable
private fun SwipeDrawer(drawer: androidx.compose.material3.DrawerState, wide: Boolean, hidden: Boolean, drawerContent: @Composable () -> Unit, content: @Composable () -> Unit) {
    ModalNavigationDrawer(
        drawerState = drawer, gesturesEnabled = !wide && drawer.isOpen, drawerContent = drawerContent, content = content,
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
    openState: androidx.compose.runtime.MutableState<Boolean>,
    end: Boolean,
    lift: androidx.compose.ui.unit.Dp,
    items: List<Triple<androidx.compose.ui.graphics.vector.ImageVector, String, () -> Unit>>,
    onDismiss: () -> Unit,
    fab: @Composable (Float) -> Unit,
) {
    val motion = LocalMotion.current
    val open = openState.value
    if (open) androidx.activity.compose.BackHandler { openState.value = false }
    val scrim = androidx.compose.animation.core.animateFloatAsState(if (open) 0.6f else 0f, if (open) motion.enter(220) else motion.exit(160), label = "scrim")
    val morph = androidx.compose.animation.core.animateFloatAsState(if (open) 1f else 0f, if (open) motion.enter(220) else motion.exit(150), label = "morph")
    val shown = remember { androidx.compose.animation.core.MutableTransitionState(false) }
    shown.targetState = open
    // Gone once closed and settled.
    if (!open && shown.isIdle && !shown.currentState && morph.value == 0f && scrim.value == 0f) return
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize()
                .drawBehind { drawRect(Color.Black.copy(alpha = scrim.value)) }
                // Out of TalkBack's way, as an unnamed button over the whole screen: the add button itself turns into the close.
                .then(if (open) Modifier.clearAndSetSemantics { }.clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null, onClick = onDismiss) else Modifier),
        )
        Column(
            Modifier.align(if (end) Alignment.BottomEnd else Alignment.BottomStart).navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp + lift),
            horizontalAlignment = if (end) Alignment.End else Alignment.Start,
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
        ) {
            items.forEachIndexed { n, (icon, label, go) ->
                val order = items.size - 1 - n
                AnimatedVisibility(
                    visibleState = shown,
                    enter = androidx.compose.animation.expandHorizontally(motion.enter(260, 40 * order), expandFrom = if (end) Alignment.End else Alignment.Start) +
                        fadeIn(motion.enter(160, 40 * order)) + slideInVertically(motion.enter(260, 40 * order)) { it / 2 },
                    exit = androidx.compose.animation.shrinkHorizontally(motion.exit(150), shrinkTowards = if (end) Alignment.End else Alignment.Start) + fadeOut(motion.exit(110)),
                ) { DialItem(icon, label, go) }
            }
            if (open || morph.value > 0f) fab(morph.value)
        }
    }
}
