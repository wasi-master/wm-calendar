package com.wasimaster.wmcalendar.ui

import androidx.activity.BackEventCompat
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHost
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.wasimaster.wmcalendar.settings.Looks
import com.wasimaster.wmcalendar.settings.Page
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.calendar.CalendarScreen
import com.wasimaster.wmcalendar.ui.editor.EditorScreen
import com.wasimaster.wmcalendar.ui.editor.EditorTarget
import com.wasimaster.wmcalendar.ui.search.SearchScreen
import com.wasimaster.wmcalendar.ui.settings.SettingsHome
import com.wasimaster.wmcalendar.ui.settings.SettingsPageScreen
import com.wasimaster.wmcalendar.ui.settings.SettingsSearchScreen
import com.wasimaster.wmcalendar.ui.settings.ProvideSettingsKit
import com.wasimaster.wmcalendar.ui.calendars.CalendarsScreen
import com.wasimaster.wmcalendar.ui.history.HistoryScreen
import com.wasimaster.wmcalendar.ui.kit.CalendarTheme
import com.wasimaster.wmcalendar.ui.kit.LocalHapticSpec
import com.wasimaster.wmcalendar.ui.kit.LocalMotion
import com.wasimaster.wmcalendar.ui.kit.rememberSystemAnimationsOff
import com.wasimaster.wmsuite.settings.LocalReduceMotion
import com.wasimaster.wmsuite.settings.LocalSharedTransition
import androidx.compose.runtime.LaunchedEffect
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.ui.health.HealthScreen
import com.wasimaster.wmcalendar.ui.files.ImportScreen
import com.wasimaster.wmcalendar.ui.files.SubscribeScreen
import com.wasimaster.wmcalendar.ui.files.SyncHealthScreen
import com.wasimaster.wmcalendar.ui.onboarding.WelcomeScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.withContext
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime

/** The app: theme from settings, then the navigation graph. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun AppRoot() {
    val scope = rememberCoroutineScope()
    val host = rememberAppHost(scope)
    val p = host.prefs
    val systemOff = rememberSystemAnimationsOff()
    val motion = remember(p[S.motionLevel], p[S.motionSpeed], systemOff) { Looks.motion(p, systemOff) }
    val haptics = remember(p[S.haptics], p[S.hapticDrag], p[S.hapticScrub], p[S.hapticConfirm], p[S.hapticPaging], p[S.hapticStrength]) { Looks.haptics(p) }
    CalendarTheme(Looks.look(p)) {
        CompositionLocalProvider(
            LocalHost provides host,
            LocalMotion provides motion,
            LocalHapticSpec provides haptics,
            LocalReduceMotion provides motion.reduced,
        ) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                Box(Modifier.fillMaxSize()) {
                    SharedTransitionLayout {
                        // The settings kit reads a null scope as "shared transitions off". The layout itself stays,
                        // so turning Reduce motion on or off does not rebuild the graph and lose the back stack.
                        CompositionLocalProvider(LocalSharedTransition provides this.takeUnless { motion.reduced }) {
                            Graph()
                        }
                    }
                    // One place for every message and its Undo, above whichever screen is open.
                    SnackbarHost(host.snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(bottom = 76.dp))
                }
            }
        }
    }
}

@Composable
private fun Graph() {
    val nav = rememberNavController()
    val host = LocalHost.current
    val motion = LocalMotion.current
    val start = remember { if (host.prefs[S.onboarded]) "calendar" else "welcome" }
    val tasksShown = host.prefs[S.tasksInViews]
    val doneShown = host.prefs[S.doneTasksInViews]
    // Whose invitations show: follows the accounts and the invitation settings.
    val accounts = host.store.accounts.collectAsState().value
    val policy = androidx.compose.runtime.remember(accounts, host.prefs[S.myAddresses], host.prefs[S.trustedSenders], host.prefs[S.blockedSenders], host.prefs[S.inviteQuarantine]) {
        com.wasimaster.wmcalendar.ui.invites.InviteSetup.policy(host.store, host.prefs)
    }
    LaunchedEffect(policy) { host.store.senderPolicy = policy }
    LaunchedEffect(tasksShown, doneShown) {
        host.store.tasksInViews = tasksShown
        host.store.doneTasksInViews = doneShown
    }
    // A file or a webcal link another app handed over.
    LaunchedEffect(Unit) {
        Wiring.pendingImport.filterNotNull().collect { nav.navigate("import") }
    }
    LaunchedEffect(Unit) {
        Wiring.pendingSubscribe.filterNotNull().collect { nav.navigate("subscribe") }
    }
    LaunchedEffect(Unit) {
        Wiring.pendingRoute.filterNotNull().collect { route ->
            Wiring.pendingRoute.value = null
            nav.navigate(route)
        }
    }
    LaunchedEffect(Unit) {
        Wiring.pendingInsert.filterNotNull().collect { pre ->
            val s = pre.start ?: LocalDateTime.now().withMinute(0).plusHours(1)
            nav.navigate(EditorTarget.New(s, pre.end ?: if (pre.allDay) s.plusDays(1) else null, pre.allDay, prefill = true).route())
        }
    }
    LaunchedEffect(Unit) {
        Wiring.pendingDate.filterNotNull().collect { day ->
            Wiring.pendingDate.value = null
            nav.backToCalendar()
            com.wasimaster.wmcalendar.ui.calendar.TodaySignal.bump(day)
        }
    }
    // A tapped reminder: find its occurrence and open it over the calendar.
    LaunchedEffect(Unit) {
        Wiring.pendingOpen.filterNotNull().collect { (id, occ) ->
            Wiring.pendingOpen.value = null
            val found = withContext(Dispatchers.IO) { findOccurrence(host, id, occ) }
            if (found != null) {
                nav.backToCalendar()
                host.openRequest = found
            }
        }
    }
    val ms = if (motion.still) 0 else (340 / motion.speed).toInt()
    ProvideSettingsKit(nav) {
      androidx.compose.runtime.CompositionLocalProvider(com.wasimaster.wmcalendar.ui.settings.LocalSettingsOpen provides { route: String -> nav.navigate(route) }) {
        NavHost(
            nav, startDestination = start,
            // Push and pop mirror each other, so going back looks like the
            // opening played backwards: the new screen slides in from the right
            // while the one underneath eases left and dims.
            enterTransition = { slideInHorizontally(tween(ms)) { it / 4 } + fadeIn(tween(ms)) },
            exitTransition = { slideOutHorizontally(tween(ms)) { -it / 12 } + fadeOut(tween(ms), targetAlpha = 0.6f) },
            popEnterTransition = { slideInHorizontally(tween(ms)) { -it / 12 } + fadeIn(tween(ms), initialAlpha = 0.6f) },
            popExitTransition = { slideOutHorizontally(tween(ms)) { it / 4 } + fadeOut(tween(ms)) },
            // Used only while the back gesture is in progress. The defaults shrink
            // the leaving screen and ignore the pop transitions above; these play
            // the opening slide in reverse instead. Linear, so it follows the finger.
            predictivePopEnterTransition = { edge ->
                val dir = if (edge == BackEventCompat.EDGE_RIGHT) 1 else -1
                slideInHorizontally(tween(ms, easing = LinearEasing)) { dir * it / 12 } +
                    fadeIn(tween(ms, easing = LinearEasing), initialAlpha = 0.6f)
            },
            predictivePopExitTransition = { edge ->
                val dir = if (edge == BackEventCompat.EDGE_RIGHT) -1 else 1
                slideOutHorizontally(tween(ms, easing = LinearEasing)) { dir * it / 3 } +
                    fadeOut(tween(ms / 2, delayMillis = ms / 2, easing = LinearEasing))
            },
        ) {
            page("calendar") {
                CalendarScreen(
                    open = { route -> nav.navigate(route) },
                    onEdit = { target -> nav.navigate(target.route()) },
                )
            }
            page(
                "editor?master={master}&occ={occ}&start={start}&end={end}&allDay={allDay}&prefill={prefill}",
                arguments = listOf(
                    navArgument("master") { type = NavType.LongType; defaultValue = 0L },
                    navArgument("occ") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("start") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("end") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("allDay") { type = NavType.BoolType; defaultValue = false },
                    navArgument("prefill") { type = NavType.BoolType; defaultValue = false },
                ),
            ) { entry ->
                val a = entry.arguments!!
                val master = a.getLong("master")
                val target = if (master != 0L) {
                    EditorTarget.Existing(master, LocalDateTime.parse(a.getString("occ")!!))
                } else {
                    EditorTarget.New(a.getString("start")?.let { LocalDateTime.parse(it) }, a.getString("end")?.let { LocalDateTime.parse(it) }, a.getBoolean("allDay"), a.getBoolean("prefill"))
                }
                EditorScreen(target, onDone = { nav.popBackStack() })
            }
            page("welcome") {
                WelcomeScreen(onDone = { nav.navigate("calendar") { popUpTo("welcome") { inclusive = true }; launchSingleTop = true } })
            }
            page("tasks") { com.wasimaster.wmcalendar.ui.tasks.TasksScreen(onBack = { nav.popBackStack() }, open = { nav.navigate(it) }) }
            page("planner?task={task}", arguments = listOf(navArgument("task") { type = NavType.LongType; defaultValue = 0L })) { e ->
                com.wasimaster.wmcalendar.ui.tasks.PlannerScreen(e.arguments?.getLong("task")?.takeIf { it != 0L }, onBack = { nav.popBackStack() })
            }
            page("quickadd?text={text}", arguments = listOf(navArgument("text") { type = NavType.StringType; nullable = true; defaultValue = null })) { e ->
                com.wasimaster.wmcalendar.ui.editor.QuickAddScreen(e.arguments?.getString("text").orEmpty(), onBack = { nav.popBackStack() }, onMore = { nav.popBackStack() })
            }
            page("insights") {
                com.wasimaster.wmcalendar.ui.insights.InsightsScreen(onBack = { nav.popBackStack() }, onOpen = { i ->
                    host.openRequest = i
                    com.wasimaster.wmcalendar.ui.calendar.TodaySignal.bump(i.startDay)
                    nav.backToCalendar()
                })
            }
            page("free") { com.wasimaster.wmcalendar.ui.insights.FreeScreen(onBack = { nav.popBackStack() }) }
            page("zones") {
                com.wasimaster.wmcalendar.ui.insights.ZonesScreen(onBack = { nav.popBackStack() }, onNew = { t ->
                    nav.navigate(EditorTarget.New(t, t.plusMinutes(host.prefs[S.defaultLength].toLong()), false).route())
                })
            }
            page("places") {
                com.wasimaster.wmcalendar.ui.insights.PlacesScreen(onBack = { nav.popBackStack() }, onOpen = { i ->
                    nav.backToCalendar()
                    host.openRequest = i
                })
            }
            page("apps") { com.wasimaster.wmcalendar.bridge.AppsScreen(onBack = { nav.popBackStack() }) }
            page("keys") { com.wasimaster.wmcalendar.ui.calendar.KeysScreen(onBack = { nav.popBackStack() }) }
            page("invites") { com.wasimaster.wmcalendar.ui.invites.InvitationsScreen(onBack = { nav.popBackStack() }) }
            page("ai") { com.wasimaster.wmcalendar.ui.editor.AiScreen(onBack = { nav.popBackStack() }) }
            page("habits") { com.wasimaster.wmcalendar.ui.habits.HabitsScreen(onBack = { nav.popBackStack() }) }
            page("countdowns") { com.wasimaster.wmcalendar.ui.countdowns.CountdownsScreen(onBack = { nav.popBackStack() }) }
            page("google") { com.wasimaster.wmcalendar.ui.files.OnlineScreen(com.wasimaster.wmcalendar.sync.Online.GOOGLE, onBack = { nav.popBackStack() }) }
            page("microsoft") { com.wasimaster.wmcalendar.ui.files.OnlineScreen(com.wasimaster.wmcalendar.sync.Online.MICROSOFT, onBack = { nav.popBackStack() }) }
            page("caldav") { com.wasimaster.wmcalendar.ui.files.CalDavScreen(onBack = { nav.popBackStack() }) }
            page("health") { HealthScreen(onBack = { nav.popBackStack() }) }
            page("theme") { com.wasimaster.wmcalendar.ui.theme.ThemeStudio(onBack = { nav.popBackStack() }) }
            page("search") {
                val host = LocalHost.current
                SearchScreen(onBack = { nav.popBackStack() }, onOpen = { host.openRequest = it; nav.popBackStack() })
            }
            page("calendars") { CalendarsScreen(onBack = { nav.popBackStack() }, open = { nav.navigate(it) }) }
            page("import") { ImportScreen(onBack = { nav.popBackStack() }) }
            page("subscribe") { SubscribeScreen(onBack = { nav.popBackStack() }) }
            page("sync") { SyncHealthScreen(onBack = { nav.popBackStack() }, onSubscribe = { nav.navigate("subscribe") }) }
            page("history/{uid}") { e -> HistoryScreen(e.arguments?.getString("uid").orEmpty(), onBack = { nav.popBackStack() }) }
            page("settings") { SettingsHome(open = { nav.navigate(it) }, onBack = { nav.popBackStack() }) }
            page("settings/search") { SettingsSearchScreen(open = { nav.navigate(it) }, onBack = { nav.popBackStack() }) }
            for (p in Page.entries) page(p.route) { SettingsPageScreen(p, onBack = { nav.popBackStack() }, open = { nav.navigate(it) }) }
        }
      }
    }
}

/**
 * A destination on its own opaque surface. Drawn straight onto the shared root
 * surface, a sliding screen would move its text but not its backdrop, and the
 * background would show up only once the animation ended.
 */
private fun NavGraphBuilder.page(
    route: String,
    arguments: List<NamedNavArgument> = emptyList(),
    content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit,
) = composable(route, arguments) { entry ->
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) { content(entry) }
}

/**
 * Back to the calendar, wherever the app is. popBackStack("calendar") returns false both when the
 * calendar is not on the stack and when it is already on top, with nothing above it to pop; only
 * the first should push one, or a reminder tapped over the calendar stacks a second calendar,
 * and Back then takes two presses to leave.
 */
private fun NavHostController.backToCalendar() {
    if (currentDestination?.route == "calendar") return
    if (!popBackStack("calendar", inclusive = false)) navigate("calendar")
}

/** A date as a route argument. */
fun LocalDate.arg(): String = toString()

/** The occurrence a reminder was for: by its wall time when known, else the item's next one. */
private fun findOccurrence(host: AppHost, itemId: Long, occurrence: LocalDateTime?): Instance? {
    val item = host.store.itemNow(itemId) ?: return null
    val day = (occurrence ?: item.start.local).toLocalDate()
    val list = host.store.queryInstances(DayRange(day.minusDays(1), day.plusDays(1)), host.zone)
    val mine = list.filter { it.itemId == itemId || it.masterId == itemId }
    return mine.firstOrNull { occurrence != null && it.key.occurrence == occurrence } ?: mine.firstOrNull()
}
