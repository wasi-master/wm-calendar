package com.wasimaster.wmcalendar.shared

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.datetime.LocalDateTime

/** What a menu, the tray, a shortcut or the command palette can ask the app to do. */
enum class AppCommand {
    NEW_EVENT, NEW_TASK, QUICK_ADD, SEARCH, TODAY, PREVIOUS, NEXT,
    VIEW_MONTH, VIEW_WEEK, VIEW_THREE_DAYS, VIEW_DAY, VIEW_AGENDA, VIEW_YEAR, VIEW_SPLIT,
    UNDO, SYNC_NOW, IMPORT, EXPORT, SETTINGS, CALENDARS, TASKS, PALETTE, SHORTCUTS,
}

/** What quick add (or another app) already knows about an event, for the editor to start from. */
data class EditorPrefill(
    val title: String = "",
    val start: LocalDateTime? = null,
    val end: LocalDateTime? = null,
    val allDay: Boolean = false,
    val location: String = "",
    val notes: String = "",
    val rrule: String? = null,
    /** Minutes before the start; null keeps the calendar's defaults. */
    val reminders: List<Int>? = null,
    val collectionId: Long? = null,
    val task: Boolean = false,
)

/**
 * Hand-offs between the parts of the shared app and from the platform: a value is put here by
 * one side and taken (set back to null) by the screen that handles it. [App] watches
 * [Host.incoming] and [commands] and moves the person to the right screen.
 */
object Pending {
    val commands = MutableSharedFlow<AppCommand>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** A calendar file or backup to import, for the import screen. */
    val file = MutableStateFlow<PickedFile?>(null)

    /** The editor's starting values when it opens with [EditorTarget.New.prefill]. */
    val prefill = MutableStateFlow<EditorPrefill?>(null)

    /** An event a notification asked to open: the item and its occurrence's wall time. */
    val open = MutableStateFlow<Pair<Long, LocalDateTime?>?>(null)
}
