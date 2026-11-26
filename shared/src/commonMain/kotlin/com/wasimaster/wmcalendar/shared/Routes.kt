package com.wasimaster.wmcalendar.shared

import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.datetime.LocalDateTime

/**
 * Every screen of the shared app, the same set as the phone's navigation graph. Screens move
 * between each other only through [Navigator]; each one is drawn by the function [App] names for
 * it in Screens.kt.
 */
sealed interface Route {
    data object Calendar : Route
    data object Welcome : Route

    /** The full editor: a new event, or one occurrence of an existing one. */
    data class Editor(val target: EditorTarget) : Route
    data class QuickAdd(val text: String = "") : Route
    data object Search : Route
    data class History(val uid: String) : Route

    data object Tasks : Route
    data class Planner(val taskId: Long? = null) : Route
    data object Habits : Route
    data object Countdowns : Route
    data object Insights : Route
    data object FreeTime : Route
    data object Invitations : Route
    /** World clocks and time zones. */
    data object Zones : Route
    /** Saved places, for travel time and weather. */
    data object Places : Route
    data object Keys : Route

    data object Calendars : Route
    data object Import : Route
    data class Subscribe(val url: String = "") : Route
    data object CalDav : Route
    data object Google : Route
    data object Microsoft : Route
    data object SyncHealth : Route
    data object Health : Route
    data object Ai : Route
    data object ThemeStudio : Route

    data object Settings : Route
    data object SettingsSearch : Route
    /** One settings page, by its route ("settings/general"). */
    data class SettingsPage(val page: String) : Route
}

sealed interface EditorTarget {
    data class Existing(val masterId: Long, val occurrence: LocalDateTime) : EditorTarget

    /** [prefill]: take title and the rest from the pending prefill (quick add's "More"). */
    data class New(
        val start: LocalDateTime? = null,
        val end: LocalDateTime? = null,
        val allDay: Boolean = false,
        val prefill: Boolean = false,
        val collectionId: Long? = null,
        val task: Boolean = false,
    ) : EditorTarget
}

/** The back stack. The calendar is always at the bottom once the welcome is done. */
@Stable
class Navigator(start: Route) {
    val stack = mutableStateListOf(start)

    val current: Route get() = stack.last()

    fun go(route: Route) {
        if (stack.lastOrNull() == route) return
        stack.add(route)
    }

    /** False when there was nothing to go back to. */
    fun back(): Boolean {
        if (stack.size <= 1) return false
        stack.removeAt(stack.lastIndex)
        return true
    }

    /** Replaces the screen on top: a welcome that finishes into the calendar. */
    fun replace(route: Route) {
        stack[stack.lastIndex] = route
    }

    /** Back to the calendar, wherever the app is. */
    fun home() {
        stack.clear()
        stack.add(Route.Calendar)
    }
}

val LocalNavigator = staticCompositionLocalOf<Navigator> { error("No Navigator") }
val LocalGraph = staticCompositionLocalOf<AppGraph> { error("No AppGraph") }
val LocalHost = staticCompositionLocalOf<Host> { error("No Host") }
