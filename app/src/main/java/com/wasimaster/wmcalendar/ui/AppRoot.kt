package com.wasimaster.wmcalendar.ui

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import java.time.LocalDate
import java.time.LocalDateTime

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
                        CompositionLocalProvider(LocalSharedTransition provides this) {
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
            if (!nav.popBackStack("calendar", inclusive = false)) nav.navigate("calendar")
            com.wasimaster.wmcalendar.ui.calendar.TodaySignal.bump(day)
        }
    }
    // A tapped reminder: find its occurrence and open it over the calendar.
    LaunchedEffect(Unit) {
        Wiring.pendingOpen.filterNotNull().collect { (id, occ) ->
            Wiring.pendingOpen.value = null
            val found = withContext(Dispatchers.IO) { findOccurrence(host, id, occ) }
            if (found != null) {
                if (!nav.popBackStack("calendar", inclusive = false)) nav.navigate("calendar")
                host.openRequest = found
            }
        }
    }
    val ms = if (motion.still) 0 else (340 / motion.speed).toInt()
    ProvideSettingsKit(nav) {
      androidx.compose.runtime.CompositionLocalProvider(com.wasimaster.wmcalendar.ui.settings.LocalSettingsOpen provides { route: String -> nav.navigate(route) }) {
        NavHost(
            nav, startDestination = start,
            enterTransition = { slideInHorizontally(tween(ms)) { it / 8 } + fadeIn(tween(ms)) },
            exitTransition = { fadeOut(tween(ms / 2)) + scaleOut(tween(ms), targetScale = 0.97f) },
            popEnterTransition = { fadeIn(tween(ms)) + scaleIn(tween(ms), initialScale = 0.97f) },
            popExitTransition = { slideOutHorizontally(tween(ms)) { it / 8 } + fadeOut(tween(ms / 2)) },
        ) {
            composable("calendar") {
                CalendarScreen(
                    open = { route -> nav.navigate(route) },
                    onEdit = { target -> nav.navigate(target.route()) },
                )
            }
            composable(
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
                    EditorTarget.Existing(master, LocalDateTime.parse(a.getString("occ")))
                } else {
                    EditorTarget.New(a.getString("start")?.let(LocalDateTime::parse), a.getString("end")?.let(LocalDateTime::parse), a.getBoolean("allDay"), a.getBoolean("prefill"))
                }
                EditorScreen(target, onDone = { nav.popBackStack() })
            }
            composable("welcome") {
                WelcomeScreen(onDone = { nav.navigate("calendar") { popUpTo("welcome") { inclusive = true } } })
            }
            composable("tasks") { com.wasimaster.wmcalendar.ui.tasks.TasksScreen(onBack = { nav.popBackStack() }, open = { nav.navigate(it) }) }
            composable("planner?task={task}", arguments = listOf(navArgument("task") { type = NavType.LongType; defaultValue = 0L })) { e ->
                com.wasimaster.wmcalendar.ui.tasks.PlannerScreen(e.arguments?.getLong("task")?.takeIf { it != 0L }, onBack = { nav.popBackStack() })
            }
            composable("quickadd?text={text}", arguments = listOf(navArgument("text") { type = NavType.StringType; nullable = true; defaultValue = null })) { e ->
                com.wasimaster.wmcalendar.ui.editor.QuickAddScreen(e.arguments?.getString("text").orEmpty(), onBack = { nav.popBackStack() }, onMore = { nav.popBackStack() })
            }
            composable("insights") {
                com.wasimaster.wmcalendar.ui.insights.InsightsScreen(onBack = { nav.popBackStack() }, onOpen = { i ->
                    host.openRequest = i
                    com.wasimaster.wmcalendar.ui.calendar.TodaySignal.bump(i.startDay)
                    nav.popBackStack("calendar", inclusive = false)
                })
            }
            composable("free") { com.wasimaster.wmcalendar.ui.insights.FreeScreen(onBack = { nav.popBackStack() }) }
            composable("zones") {
                com.wasimaster.wmcalendar.ui.insights.ZonesScreen(onBack = { nav.popBackStack() }, onNew = { t ->
                    nav.navigate(EditorTarget.New(t, t.plusMinutes(host.prefs[S.defaultLength].toLong()), false).route())
                })
            }
            composable("places") {
                com.wasimaster.wmcalendar.ui.insights.PlacesScreen(onBack = { nav.popBackStack() }, onOpen = { i ->
                    if (!nav.popBackStack("calendar", inclusive = false)) nav.navigate("calendar")
                    host.openRequest = i
                })
            }
            composable("apps") { com.wasimaster.wmcalendar.bridge.AppsScreen(onBack = { nav.popBackStack() }) }
            composable("keys") { com.wasimaster.wmcalendar.ui.calendar.KeysScreen(onBack = { nav.popBackStack() }) }
            composable("invites") { com.wasimaster.wmcalendar.ui.invites.InvitationsScreen(onBack = { nav.popBackStack() }) }
            composable("ai") { com.wasimaster.wmcalendar.ui.editor.AiScreen(onBack = { nav.popBackStack() }) }
            composable("habits") { com.wasimaster.wmcalendar.ui.habits.HabitsScreen(onBack = { nav.popBackStack() }) }
            composable("countdowns") { com.wasimaster.wmcalendar.ui.countdowns.CountdownsScreen(onBack = { nav.popBackStack() }) }
            composable("google") { com.wasimaster.wmcalendar.ui.files.OnlineScreen(com.wasimaster.wmcalendar.sync.Online.GOOGLE, onBack = { nav.popBackStack() }) }
            composable("microsoft") { com.wasimaster.wmcalendar.ui.files.OnlineScreen(com.wasimaster.wmcalendar.sync.Online.MICROSOFT, onBack = { nav.popBackStack() }) }
            composable("caldav") { com.wasimaster.wmcalendar.ui.files.CalDavScreen(onBack = { nav.popBackStack() }) }
            composable("health") { HealthScreen(onBack = { nav.popBackStack() }) }
            composable("theme") { com.wasimaster.wmcalendar.ui.theme.ThemeStudio(onBack = { nav.popBackStack() }) }
            composable("search") {
                val host = LocalHost.current
                SearchScreen(onBack = { nav.popBackStack() }, onOpen = { host.openRequest = it; nav.popBackStack() })
            }
            composable("calendars") { CalendarsScreen(onBack = { nav.popBackStack() }, open = { nav.navigate(it) }) }
            composable("import") { ImportScreen(onBack = { nav.popBackStack() }) }
            composable("subscribe") { SubscribeScreen(onBack = { nav.popBackStack() }) }
            composable("sync") { SyncHealthScreen(onBack = { nav.popBackStack() }, onSubscribe = { nav.navigate("subscribe") }) }
            composable("history/{uid}") { e -> HistoryScreen(e.arguments?.getString("uid").orEmpty(), onBack = { nav.popBackStack() }) }
            composable("settings") { SettingsHome(open = { nav.navigate(it) }, onBack = { nav.popBackStack() }) }
            composable("settings/search") { SettingsSearchScreen(open = { nav.navigate(it) }, onBack = { nav.popBackStack() }) }
            for (page in Page.entries) composable(page.route) { SettingsPageScreen(page, onBack = { nav.popBackStack() }, open = { nav.navigate(it) }) }
        }
      }
    }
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
