package com.wasimaster.wmcalendar.shared

import androidx.compose.runtime.Composable
import com.wasimaster.wmcalendar.shared.ui.ai.AiScreen
import com.wasimaster.wmcalendar.shared.ui.calendar.CalendarScreen
import com.wasimaster.wmcalendar.shared.ui.calendar.KeysScreen
import com.wasimaster.wmcalendar.shared.ui.calendars.CalendarsScreen
import com.wasimaster.wmcalendar.shared.ui.countdowns.CountdownsScreen
import com.wasimaster.wmcalendar.shared.ui.editor.EditorScreen
import com.wasimaster.wmcalendar.shared.ui.editor.QuickAddScreen
import com.wasimaster.wmcalendar.shared.ui.files.CalDavScreen
import com.wasimaster.wmcalendar.shared.ui.files.ImportScreen
import com.wasimaster.wmcalendar.shared.ui.files.OnlineScreen
import com.wasimaster.wmcalendar.shared.ui.files.SubscribeScreen
import com.wasimaster.wmcalendar.shared.ui.files.SyncHealthScreen
import com.wasimaster.wmcalendar.shared.ui.habits.HabitsScreen
import com.wasimaster.wmcalendar.shared.ui.health.HealthScreen
import com.wasimaster.wmcalendar.shared.ui.history.HistoryScreen
import com.wasimaster.wmcalendar.shared.ui.insights.FreeTimeScreen
import com.wasimaster.wmcalendar.shared.ui.insights.InsightsScreen
import com.wasimaster.wmcalendar.shared.ui.invites.InvitationsScreen
import com.wasimaster.wmcalendar.shared.ui.onboarding.WelcomeScreen
import com.wasimaster.wmcalendar.shared.ui.places.PlacesScreen
import com.wasimaster.wmcalendar.shared.ui.search.SearchScreen
import com.wasimaster.wmcalendar.shared.ui.settings.SettingsHome
import com.wasimaster.wmcalendar.shared.ui.settings.SettingsPageScreen
import com.wasimaster.wmcalendar.shared.ui.settings.SettingsSearchScreen
import com.wasimaster.wmcalendar.shared.ui.tasks.PlannerScreen
import com.wasimaster.wmcalendar.shared.ui.tasks.TasksScreen
import com.wasimaster.wmcalendar.shared.ui.theme.ThemeStudioScreen
import com.wasimaster.wmcalendar.shared.ui.zones.ZonesScreen

/** The screen [route] stands for: every route of the app, each drawn by its own function. */
@Composable
internal fun RouteContent(route: Route) {
    val nav = LocalNavigator.current
    val back: () -> Unit = { nav.back() }
    when (route) {
        Route.Calendar -> CalendarScreen()
        // Done, the welcome makes way for the calendar rather than staying under it.
        Route.Welcome -> WelcomeScreen(onDone = { nav.replace(Route.Calendar) })
        is Route.Editor -> EditorScreen(route.target, onClose = back)
        // "More" opens the full editor in its place, starting from what quick add read (Pending.prefill).
        is Route.QuickAdd -> QuickAddScreen(route.text, onClose = back, onMore = { nav.replace(Route.Editor(EditorTarget.New(prefill = true))) })
        Route.Search -> SearchScreen(onBack = back)
        is Route.History -> HistoryScreen(route.uid, onBack = back)
        Route.Tasks -> TasksScreen(onBack = back)
        is Route.Planner -> PlannerScreen(route.taskId, onBack = back)
        Route.Habits -> HabitsScreen(onBack = back)
        Route.Countdowns -> CountdownsScreen(onBack = back)
        Route.Insights -> InsightsScreen(onBack = back)
        Route.FreeTime -> FreeTimeScreen(onBack = back)
        Route.Invitations -> InvitationsScreen(onBack = back)
        Route.Zones -> ZonesScreen(onBack = back)
        Route.Places -> PlacesScreen(onBack = back)
        Route.Keys -> KeysScreen(onBack = back)
        Route.Calendars -> CalendarsScreen(onBack = back)
        Route.Import -> ImportScreen(onBack = back)
        is Route.Subscribe -> SubscribeScreen(route.url, onBack = back)
        Route.CalDav -> CalDavScreen(onBack = back)
        Route.Google -> OnlineScreen(OAuthService.GOOGLE, onBack = back)
        Route.Microsoft -> OnlineScreen(OAuthService.MICROSOFT, onBack = back)
        Route.SyncHealth -> SyncHealthScreen(onBack = back)
        Route.Health -> HealthScreen(onBack = back)
        Route.Ai -> AiScreen(onBack = back)
        Route.ThemeStudio -> ThemeStudioScreen(onBack = back)
        Route.Settings -> SettingsHome(onBack = back)
        Route.SettingsSearch -> SettingsSearchScreen(onBack = back)
        is Route.SettingsPage -> SettingsPageScreen(route.page, onBack = back)
    }
}
