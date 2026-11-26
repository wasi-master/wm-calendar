package com.wasimaster.wmcalendar.shared

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.shared.ui.calendar.CalendarBus
import com.wasimaster.wmcalendar.shared.ui.common.AppClock
import com.wasimaster.wmcalendar.shared.ui.common.Fmt
import com.wasimaster.wmcalendar.shared.ui.common.LocalClock
import com.wasimaster.wmcalendar.shared.ui.common.attempt
import com.wasimaster.wmcalendar.shared.ui.common.offerUndo
import com.wasimaster.wmcalendar.shared.ui.common.rememberAppClock
import com.wasimaster.wmcalendar.shared.ui.common.sayOnly
import com.wasimaster.wmcalendar.shared.ui.grids.ChipStyle
import com.wasimaster.wmcalendar.shared.ui.grids.DaySnap
import com.wasimaster.wmcalendar.shared.ui.grids.GridStyle
import com.wasimaster.wmcalendar.shared.ui.grids.OverlapLayout
import com.wasimaster.wmcalendar.shared.ui.grids.WeekNumbers
import com.wasimaster.wmcalendar.shared.ui.invites.InviteSetup
import com.wasimaster.wmcalendar.shared.ui.kit.Accent
import com.wasimaster.wmcalendar.shared.ui.kit.CalendarTheme
import com.wasimaster.wmcalendar.shared.ui.kit.HapticSpec
import com.wasimaster.wmcalendar.shared.ui.kit.LocalHapticSpec
import com.wasimaster.wmcalendar.shared.ui.kit.LocalMotion
import com.wasimaster.wmcalendar.shared.ui.kit.LookSpec
import com.wasimaster.wmcalendar.shared.ui.kit.Motion
import com.wasimaster.wmcalendar.shared.ui.kit.MotionLevel
import com.wasimaster.wmcalendar.shared.ui.kit.ThemeMode
import com.wasimaster.wmkeyboard.core.tools.Weekend
import com.wasimaster.wmsuite.platform.localeTag
import com.wasimaster.wmsuite.platform.regionFirstDayOfWeek
import com.wasimaster.wmsuite.platform.uses24HourClock
import com.wasimaster.wmsuite.time.minusDays
import com.wasimaster.wmsuite.time.plusDays
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDateTime

/** Settings turned into the values the theme, the grids and the motion read. */
object Looks {
    fun look(p: Prefs) = LookSpec(
        mode = runCatching { ThemeMode.valueOf(p[S.themeMode]) }.getOrDefault(ThemeMode.SYSTEM),
        dynamicColor = p[S.dynamicColor],
        accent = Accent.of(p[S.accent]),
        fontScale = p[S.fontScale].toInt(),
        todayColor = when (p[S.todayColor]) {
            "coral" -> 0xFFEF6F55
            "gold" -> 0xFFD39A1C
            "tomato" -> 0xFFE5533D
            // The theme's own primary: what Google Calendar marks today with.
            else -> LookSpec.TODAY_IS_PRIMARY
        },
        corner = p[S.corner],
        customAccent = if (p[S.accent] == "custom") p[S.customAccent].toLong() and 0xFFFFFFFFL else null,
        fontFamily = when (p[S.fontFamily]) {
            "sans" -> FontFamily.SansSerif
            "serif" -> FontFamily.Serif
            "mono" -> FontFamily.Monospace
            "cursive" -> FontFamily.Cursive
            else -> null
        },
    )

    /** The settings a theme file carries: colours, shapes, text and how events are drawn. */
    val THEME_KEYS: Set<String> by lazy {
        listOf(S.themeMode, S.dynamicColor, S.accent, S.customAccent, S.todayColor, S.corner, S.fontFamily, S.chipStyle, S.chipText, S.tintWeekends, S.dimPast, S.shadeOff).map { it.key }.toSet()
    }

    fun firstDay(p: Prefs): DayOfWeek = when (val v = p[S.firstDay]) {
        "locale" -> regionFirstDayOfWeek()
        else -> runCatching { DayOfWeek.valueOf(v) }.getOrDefault(DayOfWeek.MONDAY)
    }

    /** The region part of the person's language tag: "GB" in "en-GB", null when there is none. */
    fun region(): String? = localeTag().split('-', '_').drop(1).firstOrNull { it.length == 2 && it.all(Char::isLetter) }?.uppercase()

    fun weekend(p: Prefs): Set<DayOfWeek> {
        val preset = when (val v = p[S.weekend]) {
            "locale" -> Weekend.forRegion(region())
            else -> Weekend.fromId(v)
        }
        // The lifted keyboard type counts Sunday = 0 .. Saturday = 6.
        return preset.days.map { if (it == 0) DayOfWeek.SUNDAY else DayOfWeek(it) }.toSet()
    }

    fun use24h(p: Prefs): Boolean = when (p[S.timeFormat]) {
        "12" -> false
        "24" -> true
        else -> uses24HourClock()
    }

    fun grid(p: Prefs) = GridStyle(
        chipStyle = runCatching { ChipStyle.valueOf(p[S.chipStyle]) }.getOrDefault(ChipStyle.FILLED),
        chipTextSp = p[S.chipText],
        chipLines = p[S.chipLines],
        showTimesInMonth = p[S.monthTimes],
        firstDay = firstDay(p),
        weekend = weekend(p),
        tintWeekends = p[S.tintWeekends],
        weekNumbers = runCatching { WeekNumbers.valueOf(p[S.weekNumbers]) }.getOrDefault(WeekNumbers.NONE),
        fiscalStartMonth = p[S.fiscalStart],
        showOtherMonthDays = p[S.otherMonth],
        dimPast = p[S.dimPast],
        overlap = runCatching { OverlapLayout.valueOf(p[S.overlap]) }.getOrDefault(OverlapLayout.SIDE_BY_SIDE),
        maxColumns = p[S.maxColumns],
        firstHour = p[S.firstHour],
        lastHour = p[S.lastHour].coerceAtLeast(p[S.firstHour] + 1),
        workStart = p[S.workStart],
        workEnd = p[S.workEnd].coerceAtLeast(p[S.workStart]),
        shadeOffHours = p[S.shadeOff],
        snapMinutes = p[S.snapMinutes],
        use24h = use24h(p),
        showNowLine = p[S.nowLine],
        patterns = p[S.patterns],
        corner = (p[S.corner] * 0.45f).coerceIn(2f, 12f),
    )

    fun daySnap(p: Prefs) = runCatching { DaySnap.valueOf(p[S.daySnap]) }.getOrDefault(DaySnap.PAGE)

    fun motion(p: Prefs) = Motion(
        level = runCatching { MotionLevel.valueOf(p[S.motionLevel]) }.getOrDefault(MotionLevel.STANDARD),
        speed = p[S.motionSpeed],
    )

    fun haptics(p: Prefs) = HapticSpec(
        enabled = p[S.haptics], drag = p[S.hapticDrag], scrub = p[S.hapticScrub], confirm = p[S.hapticConfirm], paging = p[S.hapticPaging], strength = p[S.hapticStrength],
    )
}

/**
 * The app off the phone: the theme from settings, the screen on top of [Navigator]'s stack, and
 * the one snackbar for every message and its Undo. Made once by the desktop's window and by the
 * web page, with the [AppGraph] each of them opened.
 */
@Composable
fun App(graph: AppGraph) {
    val prefs = graph.prefs
    val nav = remember(graph) { Navigator(if (prefs[S.onboarded]) Route.Calendar else Route.Welcome) }
    val clock = rememberAppClock(graph)
    // Before anything below draws a day or a time, and again whenever either setting changes.
    val timeFormat = prefs[S.timeFormat]
    val firstDay = prefs[S.firstDay]
    remember(timeFormat, firstDay) { Fmt.configure(timeFormat, firstDay) }
    val motion = remember(prefs[S.motionLevel], prefs[S.motionSpeed]) { Looks.motion(prefs) }
    val haptics = remember(prefs[S.haptics], prefs[S.hapticDrag], prefs[S.hapticScrub], prefs[S.hapticConfirm], prefs[S.hapticPaging], prefs[S.hapticStrength]) { Looks.haptics(prefs) }
    CompositionLocalProvider(
        LocalGraph provides graph,
        LocalHost provides graph.host,
        LocalPrefs provides prefs,
        LocalNavigator provides nav,
        LocalClock provides clock,
        LocalMotion provides motion,
        LocalHapticSpec provides haptics,
    ) {
        CalendarTheme(Looks.look(prefs)) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                Box(Modifier.fillMaxSize()) {
                    AppEffects(graph, nav, clock)
                    Stack(nav)
                    // One place for every message and its Undo, above whichever screen is open.
                    SnackbarHost(graph.snackbar, Modifier.align(Alignment.BottomCenter).widthIn(max = 640.dp).padding(bottom = 24.dp))
                }
            }
        }
    }
}

/**
 * The screen on top of the stack, sliding in from the side as the phone's do, and sliding back
 * out on Back. Each screen's saved state is kept while it is on the stack, so the calendar comes
 * back on the days, view and zoom it was left at.
 */
@Composable
private fun Stack(nav: Navigator) {
    val motion = LocalMotion.current
    val holder = rememberSaveableStateHolder()
    val ms = if (motion.still) 0 else (300 / motion.speed).toInt()
    // A key per place on the stack: the same screen twice (two editors) keeps two states.
    val top = nav.stack.lastIndex to nav.current
    // Screens popped off the stack forget what they held.
    LaunchedEffect(nav) {
        var was = emptySet<String>()
        snapshotFlow { nav.stack.mapIndexed { i, r -> keyOf(i, r) }.toSet() }.collect { now ->
            (was - now).forEach { holder.removeState(it) }
            was = now
        }
    }
    AnimatedContent(
        targetState = top,
        transitionSpec = {
            val forward = targetState.first >= initialState.first
            if (forward) {
                (slideInHorizontally(tween(ms)) { it / 4 } + fadeIn(tween(ms))) togetherWith
                    (slideOutHorizontally(tween(ms)) { -it / 12 } + fadeOut(tween(ms), targetAlpha = 0.6f))
            } else {
                (slideInHorizontally(tween(ms)) { -it / 12 } + fadeIn(tween(ms), initialAlpha = 0.6f)) togetherWith
                    (slideOutHorizontally(tween(ms)) { it / 4 } + fadeOut(tween(ms)))
            }
        },
        label = "screens",
    ) { (index, route) ->
        // Each screen on its own opaque surface, so a sliding one carries its backdrop with it.
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
            holder.SaveableStateProvider(keyOf(index, route)) { RouteContent(route) }
        }
    }
}

private fun keyOf(index: Int, route: Route): String = "$index:$route"

/**
 * What runs beside the screens: the store's view flags kept in step with the settings, files and
 * addresses the platform hands over, the commands of menus, the tray and shortcuts, and events a
 * reminder asked to open.
 */
@Composable
private fun AppEffects(graph: AppGraph, nav: Navigator, clock: AppClock) {
    val prefs = graph.prefs
    val store = graph.store
    val tasksShown = prefs[S.tasksInViews]
    val doneShown = prefs[S.doneTasksInViews]
    LaunchedEffect(tasksShown, doneShown) {
        store.tasksInViews = tasksShown
        store.doneTasksInViews = doneShown
    }
    // Whose invitations show: follows the accounts and the invitation settings.
    val accounts by store.accounts.collectAsState()
    val policy = remember(accounts, prefs[S.myAddresses], prefs[S.trustedSenders], prefs[S.blockedSenders], prefs[S.inviteQuarantine]) {
        InviteSetup.policy(store, prefs)
    }
    LaunchedEffect(policy) { store.senderPolicy = policy }
    // A calendar file, a webcal: address or text the platform was asked to open.
    LaunchedEffect(graph) {
        graph.host.incoming.collect { inc ->
            when (inc) {
                is Incoming.File -> {
                    Pending.file.value = inc.file
                    nav.go(Route.Import)
                }
                is Incoming.Subscribe -> nav.go(Route.Subscribe(inc.url))
                is Incoming.QuickAdd -> nav.go(Route.QuickAdd(inc.text))
            }
        }
    }
    // The menus, the tray, the shortcuts and the command palette.
    LaunchedEffect(graph) {
        Pending.commands.collect { c -> run(c, graph, nav) }
    }
    // A pressed reminder: find its occurrence and open it over the calendar.
    LaunchedEffect(graph) {
        Pending.open.filterNotNull().collect { (id, occ) ->
            Pending.open.value = null
            val found = withContext(IoDispatcher) { runCatching { findOccurrence(graph, clock, id, occ) }.getOrNull() }
            if (found != null) {
                if (nav.current != Route.Calendar) nav.home()
                CalendarBus.open.value = found
            }
        }
    }
}

/** Does what [c] asks: a screen to go to, or something for the calendar itself to do. */
private fun run(c: AppCommand, graph: AppGraph, nav: Navigator) {
    when (c) {
        AppCommand.QUICK_ADD -> nav.go(Route.QuickAdd())
        AppCommand.SEARCH -> nav.go(Route.Search)
        AppCommand.IMPORT -> nav.go(Route.Import)
        // The backup page writes the calendar out, whole or as one calendar's file.
        AppCommand.EXPORT -> nav.go(Route.SettingsPage(Page.BACKUP.route))
        AppCommand.SETTINGS -> nav.go(Route.Settings)
        AppCommand.CALENDARS -> nav.go(Route.Calendars)
        AppCommand.TASKS -> nav.go(Route.Tasks)
        AppCommand.SHORTCUTS -> nav.go(Route.Keys)
        AppCommand.SYNC_NOW -> graph.scope.launch {
            // The sync engine is there once the services have started; before that there is nothing to sync.
            val engine = runCatching { graph.sync }.getOrNull() ?: return@launch
            graph.attempt { engine.syncAll(force = true) }
        }
        AppCommand.UNDO -> graph.scope.launch {
            val token = graph.attempt { graph.store.lastUndoable() } ?: return@launch
            val back = graph.attempt { graph.store.undo(token) }
            if (back != null) graph.offerUndo(back) else graph.sayOnly("Nothing to undo")
        }
        // The rest are the calendar's: it comes to the front and does them.
        AppCommand.NEW_EVENT, AppCommand.NEW_TASK, AppCommand.TODAY, AppCommand.PREVIOUS, AppCommand.NEXT,
        AppCommand.VIEW_MONTH, AppCommand.VIEW_WEEK, AppCommand.VIEW_THREE_DAYS, AppCommand.VIEW_DAY,
        AppCommand.VIEW_AGENDA, AppCommand.VIEW_YEAR, AppCommand.VIEW_SPLIT, AppCommand.PALETTE,
        -> {
            if (nav.current != Route.Calendar) nav.home()
            CalendarBus.commands.trySend(c)
        }
    }
}

/** The occurrence a reminder was for: by its wall time when known, else the item's next one. */
private fun findOccurrence(graph: AppGraph, clock: AppClock, itemId: Long, occurrence: LocalDateTime?): Instance? {
    val item = graph.store.itemNow(itemId) ?: return null
    val day = (occurrence ?: item.start.local).date
    val list = graph.store.queryInstances(DayRange(day.minusDays(1), day.plusDays(1)), clock.zone)
    val mine = list.filter { it.itemId == itemId || it.masterId == itemId }
    return mine.firstOrNull { occurrence != null && it.key.occurrence == occurrence } ?: mine.firstOrNull()
}
