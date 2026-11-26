package com.wasimaster.wmcalendar.shared

import androidx.compose.material.icons.Icons
import androidx.compose.ui.graphics.vector.ImageVector
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Accessibility
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Animation
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Backup
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Bedtime
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.CalendarMonth
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Checklist
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Dashboard
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.EditCalendar
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Info
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Notifications
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Palette
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Sync
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Tune
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ViewAgenda
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ViewDay
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Widgets
import com.wasimaster.wmsuite.platform.localeTag
import com.wasimaster.wmsuite.platform.monthName
import kotlinx.datetime.Month
import kotlin.math.abs
import kotlin.math.roundToInt

/** The settings pages, in the order the settings home lists them; the same set and routes as the phone's. */
enum class Page(val route: String, val title: String, val summary: String, val icon: ImageVector, val accent: Long) {
    GENERAL("settings/general", "General", "Week start, time format, week numbers, zones", Icons.Outlined.Tune, 0xFF4F6D8F),
    LOOK("settings/look", "Look and theme", "Colours, theme, text size, corners", Icons.Outlined.Palette, 0xFFB4452F),
    DAY("settings/day", "Day and week views", "Hours, zoom, overlaps, working hours", Icons.Outlined.ViewDay, 0xFF1E5BC6),
    MONTH("settings/month", "Month view", "Event chips, density, weekends", Icons.Outlined.CalendarMonth, 0xFF0B6E79),
    AGENDA("settings/agenda", "Schedule view", "Range, empty days, details shown", Icons.Outlined.ViewAgenda, 0xFF5B6B2F),
    EDITING("settings/editing", "Creating and editing", "Default length, taps, undo, confirmations", Icons.Outlined.EditCalendar, 0xFF8A5100),
    NAVIGATION("settings/navigation", "Navigation and layout", "Views offered, button, keyboard shortcuts", Icons.Outlined.Dashboard, 0xFF46566B),
    NOTIFICATIONS("settings/notifications", "Notifications", "How reminders ring, snooze, Reminder Health", Icons.Outlined.Notifications, 0xFFB0462A),
    SYNC("settings/sync", "Sync and subscriptions", "Accounts, calendars from addresses, Sync Health", Icons.Outlined.Sync, 0xFF2F6B5B),
    BACKUP("settings/backup", "Backup", "Back up everything to a file, restore", Icons.Outlined.Backup, 0xFF6B5A2F),
    TASKS("settings/tasks", "Tasks, habits and countdowns", "Tasks in the calendar, done tasks, check-ins, streaks", Icons.Outlined.Checklist, 0xFF2E7D5B),
    /** The phone's home screen widgets: kept so the routes match, with no rows off the phone. */
    WIDGETS("settings/widgets", "Widgets", "How many days, backdrop, text size", Icons.Outlined.Widgets, 0xFF3F51B5),
    EXTRAS("settings/extras", "Weather, moon and other calendars", "Second calendar, moon phases, holidays", Icons.Outlined.Bedtime, 0xFF5E4A8F),
    MOTION("settings/motion", "Motion", "How much moves, how fast", Icons.Outlined.Animation, 0xFF9C3F5E),
    ACCESSIBILITY("settings/accessibility", "Accessibility", "Patterns, descriptions, larger targets", Icons.Outlined.Accessibility, 0xFF2E6B2F),
    ABOUT("settings/about", "About", "Version, settings depth, settings file", Icons.Outlined.Info, 0xFF5A5F66),
    ;

    companion object {
        fun of(route: String?): Page? = entries.firstOrNull { it.route == route }
    }
}

/**
 * Every setting, declared once, with the phone's names, keys, defaults and value types, so a
 * settings file moves between the phone, the desktop and the browser. Pages, search, reset and
 * the settings file are made from these declarations.
 *
 * Settings that mean nothing off the phone (widgets, touch feedback, the lock screen, the
 * phone's own calendars, automatic backups to a folder) are kept as keys with no page: a file
 * from the phone keeps them and one written here carries them back.
 */
object S {
    private val list = ArrayList<Setting<*>>()

    /** Every setting, in declaration order. */
    val all: List<Setting<*>> get() = list

    private fun <T> add(s: Setting<T>): Setting<T> {
        require(list.none { it.key == s.key }) { "Duplicate setting key ${s.key}" }
        list += s
        return s
    }

    fun byKey(key: String): Setting<*>? = list.firstOrNull { it.key == key }

    fun onPage(route: String): List<Setting<*>> = list.filter { it.page == route }

    private fun toggle(
        key: String, default: Boolean, page: Page?, group: String, title: String, summary: String = "",
        level: Level = Level.BASIC, deviceOnly: Boolean = false, visibleWhen: (Prefs.() -> Boolean)? = null,
    ) = add(Setting(key, default, TextCodecs.bool, page?.route, group, title, summary, control = Control.Toggle, level = level, deviceOnly = deviceOnly, visibleWhen = visibleWhen))

    private fun choice(
        key: String, default: String, options: List<Pair<String, String>>, page: Page?, group: String, title: String,
        summary: String = "", level: Level = Level.BASIC, visibleWhen: (Prefs.() -> Boolean)? = null,
    ) = add(Setting(key, default, TextCodecs.word(options.map { it.first }), page?.route, group, title, summary, control = Control.Choice(options), level = level, visibleWhen = visibleWhen))

    private fun stepper(
        key: String, default: Int, values: List<Int>, page: Page?, group: String, title: String,
        summary: String = "", level: Level = Level.STANDARD, visibleWhen: (Prefs.() -> Boolean)? = null, format: (Int) -> String,
    ) = add(Setting(key, default, TextCodecs.int(values.min()..values.max()), page?.route, group, title, summary, control = Control.Stepper(values, format), level = level, visibleWhen = visibleWhen))

    private fun slider(
        key: String, default: Float, range: ClosedFloatingPointRange<Float>, steps: Int, page: Page?, group: String, title: String,
        summary: String = "", level: Level = Level.STANDARD, visibleWhen: (Prefs.() -> Boolean)? = null, format: (Float) -> String,
    ) = add(Setting(key, default, TextCodecs.float(range), page?.route, group, title, summary, control = Control.Slider(range, steps, format), level = level, visibleWhen = visibleWhen))

    /**
     * An ordered list of words from [allowed], kept as the phone keeps it: joined by commas.
     * Words it does not know are dropped; text with none it knows reads as the default.
     */
    private fun wordList(allowed: List<String>) = object : TextCodec<List<String>> {
        override fun encode(value: List<String>) = value.joinToString(",")
        override fun decode(text: String) = text.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() && it in allowed }.distinct().ifEmpty { null }
    }

    private fun hours(): List<Int> = (0..24).toList()
    private fun hourLabel(h: Int) = when {
        h == 0 -> "Midnight"
        h == 12 -> "Noon"
        h == 24 -> "Midnight (end)"
        h < 12 -> "$h AM"
        else -> "${h - 12} PM"
    }
    // Half past midnight and half past noon read 12:30, not 0:30.
    internal fun minuteLabel(m: Int) = hourLabel(m / 60).let { if (m % 60 == 0) it else "${(m / 60 % 12).let { h -> if (h == 0) 12 else h }}:${(m % 60).toString().padStart(2, '0')} ${if (m < 720) "AM" else "PM"}" }

    /** "11.5" from 11.5f: one decimal, which common Kotlin has no format string for. */
    private fun oneDecimal(f: Float): String {
        val tenths = (f * 10).roundToInt()
        return "${tenths / 10}.${abs(tenths % 10)}"
    }

    /** "0.5", "1", "1.25": up to two decimals, the zeros after the point left off. */
    private fun plainNumber(f: Float): String {
        val hundredths = (f * 100).roundToInt()
        val whole = hundredths / 100
        val part = abs(hundredths % 100)
        return if (part == 0) "$whole" else "$whole." + part.toString().padStart(2, '0').trimEnd('0')
    }

    // ---- General ----
    val firstDay = choice("first_day", "locale", listOf("locale" to "From your region", "MONDAY" to "Monday", "SUNDAY" to "Sunday", "SATURDAY" to "Saturday"), Page.GENERAL, "Week", "First day of the week")
    val weekend = choice(
        "weekend", "locale",
        listOf("locale" to "From your region", "sat_sun" to "Saturday and Sunday", "fri_sat" to "Friday and Saturday", "thu_fri" to "Thursday and Friday", "fri" to "Friday", "sat" to "Saturday", "sun" to "Sunday", "none" to "No weekend"),
        Page.GENERAL, "Week", "Weekend", "Which days are tinted as days off", level = Level.STANDARD,
    )
    val weekNumbers = choice("week_numbers", "NONE", listOf("NONE" to "None", "ISO" to "ISO", "US" to "US", "FISCAL" to "Fiscal"), Page.GENERAL, "Week", "Week numbers", level = Level.STANDARD)
    val fiscalStart = stepper("fiscal_start", 1, (1..12).toList(), Page.GENERAL, "Week", "Fiscal year starts in", level = Level.ADVANCED, visibleWhen = { this[weekNumbers] == "FISCAL" }) {
        monthName(Month(it))
    }
    val timeFormat = choice("time_format", "system", listOf("system" to "Follow the system", "12" to "12-hour", "24" to "24-hour"), Page.GENERAL, "Time", "Time format")
    val secondZone = add(Setting("second_zone", "", TextCodecs.word(null), Page.GENERAL.route, "Time", "Second time zone", "Shown beside the hours in day and week views", level = Level.STANDARD, control = Control.Custom))
    val defaultView = choice(
        "default_view", "MONTH",
        listOf("MONTH" to "Month", "SPLIT" to "Month and day", "WEEK" to "Week", "THREE" to "3 days", "DAY" to "Day", "AGENDA" to "Schedule", "YEAR" to "Year"),
        Page.GENERAL, "When the app opens", "Opens on",
    )
    val rememberView = toggle("remember_view", true, Page.GENERAL, "When the app opens", "Remember the last view", "Open where you left off instead of on the view above")
    val lastView = add(Setting("last_view", "MONTH", TextCodecs.word(null), Page.GENERAL.route, "When the app opens", "Opens on", control = Control.Custom, deviceOnly = true, level = Level.ADVANCED, visibleWhen = { false }))

    // ---- Look ----
    val themeMode = choice("theme_mode", "SYSTEM", listOf("SYSTEM" to "Follow the system", "LIGHT" to "Light", "DARK" to "Dark", "AMOLED" to "Black"), Page.LOOK, "Theme", "Theme")
    val dynamicColor = toggle("dynamic_color", true, null, "Theme", "Colours from the wallpaper", "Android 12 and later; otherwise the accent below")
    val accent = choice(
        "accent", "cobalt",
        listOf("cobalt" to "Cobalt", "teal" to "Teal", "green" to "Green", "amber" to "Amber", "terracotta" to "Terracotta", "rose" to "Rose", "slate" to "Slate", "graphite" to "Graphite", "custom" to "Any colour"),
        Page.LOOK, "Theme", "Accent",
    )
    /** The accent when [accent] is "custom". */
    val customAccent = add(Setting("custom_accent", 0xFF1E5BC6.toInt(), TextCodecs.int(Int.MIN_VALUE..Int.MAX_VALUE), Page.LOOK.route, "Theme", "Accent colour", control = Control.Custom, level = Level.STANDARD, visibleWhen = { this[accent] == "custom" }))
    val fontFamily = choice("font_family", "system", listOf("system" to "Follow the system", "sans" to "Sans serif", "serif" to "Serif", "mono" to "Monospace", "cursive" to "Handwritten"), Page.LOOK, "Text and shape", "Typeface", level = Level.STANDARD)
    /** The theme studio: presets, any colour, theme files. */
    val themeStudio = add(Setting("theme_studio", "", TextCodecs.word(null), Page.LOOK.route, "Theme", "Theme studio", "Ready-made looks, any colour, theme files to share", control = Control.Custom, deviceOnly = true))
    val todayColor = choice("today_color", "accent", listOf("tomato" to "Tomato", "coral" to "Coral", "gold" to "Gold", "accent" to "Accent"), Page.LOOK, "Theme", "Today’s colour", "The ring on today and the line at the current time", level = Level.STANDARD)
    val fontScale = slider("font_scale", 100f, 80f..160f, 15, Page.LOOK, "Text and shape", "Text size", "On top of the system’s own text size", level = Level.BASIC) { "${it.toInt()}%" }
    val corner = stepper("corner", 16, listOf(0, 4, 8, 12, 16, 20, 24, 28), Page.LOOK, "Text and shape", "Corner roundness") { "$it dp" }

    // ---- Day and week ----
    val hourHeight = slider("hour_height", 60f, 24f..240f, 0, Page.DAY, "Hours", "Hour height", "Pinch the day view to change it there", level = Level.BASIC) { "${it.toInt()} dp" }
    val firstHour = stepper("first_hour", 0, (0..12).toList(), Page.DAY, "Hours", "First hour shown") { hourLabel(it) }
    val lastHour = stepper("last_hour", 24, (12..24).toList(), Page.DAY, "Hours", "Last hour shown") { hourLabel(it) }
    val scrollTo = stepper("scroll_to_hour", 8, (0..20).toList(), Page.DAY, "Hours", "Scroll to on opening") { hourLabel(it) }
    val workStart = stepper("work_start", 540, (0..1440 step 30).toList(), Page.DAY, "Hours", "Working day starts", level = Level.STANDARD) { minuteLabel(it) }
    val workEnd = stepper("work_end", 1020, (0..1440 step 30).toList(), Page.DAY, "Hours", "Working day ends", level = Level.STANDARD) { minuteLabel(it) }
    val shadeOff = toggle("shade_off_hours", false, Page.DAY, "Hours", "Shade hours outside the working day", level = Level.STANDARD)
    val nowLine = toggle("now_line", true, Page.DAY, "Hours", "Line at the current time", level = Level.ADVANCED)
    val overlap = choice("overlap", "SIDE_BY_SIDE", listOf("SIDE_BY_SIDE" to "Side by side", "CASCADE" to "Stacked", "COLLAPSE" to "Gathered"), Page.DAY, "Layout", "Events at the same time")
    val maxColumns = stepper("max_columns", 3, (2..6).toList(), Page.DAY, "Layout", "Columns before the rest are gathered", visibleWhen = { this[overlap] == "COLLAPSE" }) { it.toString() }
    val nDays = stepper("n_days", 5, (2..14).toList(), Page.DAY, "Layout", "Days in the custom view") { it.toString() }
    val daySnap = choice("day_snap", "PAGE", listOf("DAY" to "A day", "PAGE" to "A whole page", "WEEK" to "A week", "FREE" to "Wherever it stops"), Page.DAY, "Layout", "A swipe moves by", level = Level.STANDARD)
    val snapMinutes = stepper("snap_minutes", 15, listOf(5, 10, 15, 30, 60), Page.DAY, "Dragging", "Drag moves in steps of") { "$it min" }
    val dragCopies = toggle("drag_copies", false, Page.DAY, "Dragging", "Dragging copies events", "A drag leaves the event where it was and puts a copy where it lands. With a mouse, hold Ctrl while dropping to copy once.", level = Level.ADVANCED)
    /** The time zones laid side by side on the Time zones screen, one per line. */
    val zonesList = add(Setting("zones_list", "", TextCodecs.word(null), Page.GENERAL.route, "Time", "Time zones", control = Control.Custom, level = Level.ADVANCED, visibleWhen = { false }))
    val dragLock = toggle("drag_lock", false, Page.DAY, "Dragging", "Lock dragging", "Events cannot be moved or resized by dragging", level = Level.STANDARD)

    // ---- Month ----
    val chipStyle = choice("chip_style", "FILLED", listOf("TINTED" to "Tinted", "FILLED" to "Filled", "OUTLINED" to "Outlined", "DOT" to "Dot"), Page.MONTH, "Events", "Event style")
    val chipText = slider("chip_text", 11.5f, 9f..15f, 11, Page.MONTH, "Events", "Event text size") { "${oneDecimal(it)} sp" }
    val chipLines = stepper("chip_lines", 1, listOf(1, 2, 3), Page.MONTH, "Events", "Lines per event title") { it.toString() }
    val monthTimes = toggle("month_times", false, Page.MONTH, "Events", "Show start times in the month", level = Level.STANDARD)
    val dimPast = toggle("dim_past", false, Page.MONTH, "Events", "Fade events that have ended", level = Level.STANDARD)
    val otherMonth = toggle("other_month_days", true, Page.MONTH, "Days", "Show days of the months either side", level = Level.STANDARD)
    val tintWeekends = toggle("tint_weekends", false, Page.MONTH, "Days", "Tint the weekend", level = Level.STANDARD)
    val sixWeeks = toggle("six_weeks", true, Page.MONTH, "Days", "Always show six weeks", "Keeps every month the same height", level = Level.ADVANCED)
    val monthSwipe = choice("month_swipe", "horizontal", listOf("horizontal" to "Sideways", "vertical" to "Up and down"), Page.MONTH, "Taps", "Months turn")
    val monthTap = choice("month_tap", "open_day", listOf("open_day" to "Open the day", "select" to "Select it, a second tap opens it"), Page.MONTH, "Taps", "Tap on a day", level = Level.STANDARD)
    val monthDouble = choice("month_double", "open_day", listOf("open_day" to "Open the day", "new_event" to "Start a new event", "nothing" to "Nothing"), Page.MONTH, "Taps", "Double-tap a day", level = Level.STANDARD)
    val monthLong = choice("month_long", "new_event", listOf("new_event" to "Start a new event", "open_day" to "Open the day", "nothing" to "Nothing"), Page.MONTH, "Taps", "Long-press a day", level = Level.STANDARD)

    // ---- Schedule ----
    val agendaEmpty = toggle("agenda_empty", false, Page.AGENDA, "Schedule", "Show days with nothing on")
    val agendaLocation = toggle("agenda_location", true, Page.AGENDA, "Schedule", "Show the place under each event")

    // ---- Creating and editing ----
    val defaultLength = stepper("default_length", 60, listOf(15, 30, 45, 60, 90, 120, 180), Page.EDITING, "New events", "Length of a new event", level = Level.BASIC) { if (it < 60) "$it min" else if (it % 60 == 0) "${it / 60} h" else "${it / 60} h ${it % 60} min" }
    val tapEmpty = choice("tap_empty", "select", listOf("select" to "Select the time", "new_event" to "Start a new event", "nothing" to "Nothing"), Page.EDITING, "New events", "Tap on empty time", level = Level.STANDARD)
    val detailFirst = toggle("detail_first", true, Page.EDITING, "Safety nets", "Open events to read first", "A tap shows the details; Edit is one more tap", level = Level.STANDARD)
    val confirmDelete = toggle("confirm_delete", false, Page.EDITING, "Safety nets", "Ask before deleting", level = Level.STANDARD)
    val undoSeconds = stepper("undo_seconds", 8, listOf(4, 8, 15, 30, 60), Page.EDITING, "Safety nets", "Undo stays offered for") { "$it s" }
    // Which calendar a new event goes to; chosen in the editor and remembered. A calendar id, so it stays on this phone.
    val defaultCalendar = add(Setting("default_calendar", "", TextCodecs.word(null), Page.EDITING.route, "New events", "Calendar", level = Level.ADVANCED, control = Control.Custom, deviceOnly = true, visibleWhen = { false }))

    // ---- Navigation ----
    /** The views [viewsOffered] can list, in the order the menu lists them, with their names. */
    val viewOptions: List<Pair<String, String>> = listOf("MONTH" to "Month", "SPLIT" to "Month and day", "WEEK" to "Week", "THREE" to "3 days", "DAY" to "Day", "NDAYS" to "Days in the custom view", "AGENDA" to "Schedule", "YEAR" to "Year", "DIAL" to "Day dial")
    val viewsOffered = add(Setting(
        "views_offered", listOf("MONTH", "WEEK", "THREE", "DAY", "NDAYS", "AGENDA", "SPLIT"), wordList(viewOptions.map { it.first }),
        Page.NAVIGATION.route, "Views", "Views in the menu", level = Level.STANDARD,
        control = Control.Custom,
    ))
    val showFab = toggle("show_fab", true, Page.NAVIGATION, "New-event button", "Show the new-event button")
    val fabSide = choice("fab_side", "end", listOf("end" to "Right", "start" to "Left", "center" to "Middle"), Page.NAVIGATION, "New-event button", "New-event button side", "Move it if something else on the screen covers it", level = Level.STANDARD, visibleWhen = { this[showFab] })
    val navStyle = choice("nav_style", "menu", listOf("menu" to "Menu at the top", "bar" to "Bar at the bottom"), Page.NAVIGATION, "Views", "Switching views", "From the month name at the top, or a bar along the bottom")
    val pinchViews = toggle("pinch_views", true, null, "Views", "Pinch sideways to change view", "Spread two fingers to go from year to month to week to day; pinch to go back out", level = Level.STANDARD)
    /** Named sets of shown calendars: "Work=3|5;Family=7". */
    val calendarSets = add(Setting("calendar_sets", "", TextCodecs.word(null), Page.NAVIGATION.route, "Views", "Calendar sets", control = Control.Custom, deviceOnly = true, visibleWhen = { false }))
    val fabLong = choice("fab_long", "quick", listOf("full" to "The full editor", "quick" to "Quick add"), Page.NAVIGATION, "New-event button", "Long-press the button", "A tap opens the other one", level = Level.STANDARD, visibleWhen = { this[showFab] })

    // ---- Other apps ----
    val appsScreen = add(Setting("apps_screen", "", TextCodecs.word(null), null, "Other apps", "Other apps", "Apps that read or add events through WM Calendar", control = Control.Custom, deviceOnly = true))
    val apiAllowed = add(Setting("api_allowed", "", TextCodecs.word(null), null, "Other apps", "Allowed", control = Control.Custom, deviceOnly = true, level = Level.ADVANCED, visibleWhen = { false }))
    val apiRefused = add(Setting("api_refused", "", TextCodecs.word(null), null, "Other apps", "Refused", control = Control.Custom, deviceOnly = true, level = Level.ADVANCED, visibleWhen = { false }))
    val apiAsked = add(Setting("api_asked", "", TextCodecs.word(null), null, "Other apps", "Asking", control = Control.Custom, deviceOnly = true, level = Level.ADVANCED, visibleWhen = { false }))
    /** The secret a Tasker action carries; made on first use, never leaves the phone. */
    val taskerToken = add(Setting("tasker_token", "", TextCodecs.word(null), null, "Other apps", "Add to WM Calendar", control = Control.Custom, deviceOnly = true, level = Level.ADVANCED, visibleWhen = { false }))

    // ---- Keyboard and mouse ----
    val keysEnabled = toggle("keys_enabled", true, Page.NAVIGATION, "Keyboard", "Keyboard shortcuts", "Single keys on the calendar, such as T for today and N for a new event", level = Level.STANDARD)
    val keysScreen = add(Setting("keys_screen", "", TextCodecs.word(null), Page.NAVIGATION.route, "Keyboard", "Keyboard shortcuts", "Change any key, or take it away", control = Control.Custom, deviceOnly = true, visibleWhen = { this[keysEnabled] }))
    /** Changed key bindings, "ACTION=combo" per line; the rest keep their defaults. */
    val shortcuts = add(Setting("shortcuts", "", TextCodecs.word(null), Page.NAVIGATION.route, "Keyboard", "Keyboard shortcuts", control = Control.Custom, level = Level.ADVANCED, visibleWhen = { false }))
    val sidePane = toggle("side_pane", true, Page.NAVIGATION, "Wide windows", "Event details at the side", "On a tablet, a foldable or a desktop window, details open in a pane beside the calendar", level = Level.STANDARD)

    // ---- Notifications ----
    val alertLevel = choice(
        "alert_level", "NOTIFY",
        listOf("SILENT" to "Silent: listed only", "NOTIFY" to "Notification", "ALARM" to "Alarm, until answered", "FULLSCREEN" to "Full screen alarm"),
        Page.NOTIFICATIONS, "Reminders", "How reminders ring", "For events whose reminder does not set its own. Each calendar and each reminder can differ.",
    )
    val snoozeFirst = stepper("snooze_first", 5, listOf(1, 2, 5, 10, 15, 20, 30, 45, 60, 120), Page.NOTIFICATIONS, "Snooze", "First snooze button") { "$it min" }
    val snoozeSecond = stepper("snooze_second", 15, listOf(1, 2, 5, 10, 15, 20, 30, 45, 60, 120, 240), Page.NOTIFICATIONS, "Snooze", "Second snooze button") { "$it min" }
    val lockDetails = toggle("lock_details", false, null, "Privacy", "Event names on the lock screen", "Off: the lock screen shows only that a reminder is due", level = Level.STANDARD, deviceOnly = true)
    val alarmClockAll = toggle("alarm_clock_all", false, null, "Delivery", "Set every reminder as an alarm clock", "The most exact timing Android has, even in deep sleep. The alarm icon shows in the status bar.", level = Level.ADVANCED, deviceOnly = true)
    /** Done once: the first-run checklist was walked or skipped. */
    val onboarded = add(Setting("onboarded", false, TextCodecs.bool, Page.ABOUT.route, "Settings", "Set up WM Calendar", control = Control.Custom, deviceOnly = true, level = Level.ADVANCED, visibleWhen = { false }))

    // ---- Phone calendars (the phone's own; kept here so a settings file keeps them) ----
    val deviceCalendars = toggle("device_calendars", true, null, "This phone", "Calendars from this phone", "Google, Samsung, Outlook, DAVx5 and other accounts on this phone show here, and changes made here go back to them", deviceOnly = true)
    val googleOwnClientId = add(Setting("google_own_client_id", "", TextCodecs.word(null), Page.SYNC.route, "Accounts", "Own Google client id", "Used to sign in instead of the built-in one", control = Control.Custom, deviceOnly = true, level = Level.ADVANCED, visibleWhen = { false }))
    val msOwnClientId = add(Setting("ms_own_client_id", "", TextCodecs.word(null), Page.SYNC.route, "Accounts", "Own Microsoft client id", "Used to sign in instead of the built-in one", control = Control.Custom, deviceOnly = true, level = Level.ADVANCED, visibleWhen = { false }))
    val taskApps = add(Setting("task_apps", "", TextCodecs.word(null), null, "This phone", "Task apps", "OpenTasks and Tasks.org lists shown here", control = Control.Custom, deviceOnly = true, level = Level.ADVANCED, visibleWhen = { false }))
    val birthdays = toggle("birthdays", false, null, "This phone", "Birthdays from contacts", "Birthdays and anniversaries saved in your contacts, every year", deviceOnly = true)
    val foldDuplicates = toggle("fold_duplicates", true, Page.SYNC, "Accounts", "Show the same event once", "An invitation that sits in two of your calendars is drawn once", level = Level.STANDARD)
    val deviceAlerts = choice(
        "device_alerts", "ask", listOf("ask" to "Ask", "wm" to "WM Calendar rings them", "system" to "Leave them to the other app"),
        null, "Reminders", "Reminders for this phone’s calendars", "Another calendar app may already ring them; only one should", level = Level.STANDARD,
    )

    // ---- Quick add and AI ----
    val quickLanguage = choice("quick_language", "auto", listOf("auto" to "Any of them", "en" to "English", "de" to "German", "es" to "Spanish", "fr" to "French"), Page.EDITING, "Quick add", "Language of quick add", "Which words are read as dates and times", level = Level.STANDARD)
    val quickSuggest = toggle("quick_suggest", true, Page.EDITING, "Quick add", "Suggest past titles", "With how long they usually ran and where", level = Level.STANDARD)
    val quickFreeTime = toggle("quick_free_time", true, Page.EDITING, "Quick add", "Offer free times", "When no time is given, show the next gaps in your working hours", level = Level.STANDARD)
    val aiSource = add(Setting("ai_source", "off", TextCodecs.word(listOf("off", "keyboard", "own")), Page.EDITING.route, "Quick add", "AI reading", "Ask a model to read what you typed, on a tap", control = Control.Custom, deviceOnly = true, level = Level.STANDARD))
    val aiService = add(Setting("ai_service", "anthropic", TextCodecs.word(null), Page.EDITING.route, "Quick add", "AI reading", control = Control.Custom, deviceOnly = true, level = Level.ADVANCED, visibleWhen = { false }))
    val aiUrl = add(Setting("ai_url", "", TextCodecs.word(null), Page.EDITING.route, "Quick add", "AI reading", control = Control.Custom, deviceOnly = true, level = Level.ADVANCED, visibleWhen = { false }))
    val aiModel = add(Setting("ai_model", "", TextCodecs.word(null), Page.EDITING.route, "Quick add", "AI reading", control = Control.Custom, deviceOnly = true, level = Level.ADVANCED, visibleWhen = { false }))
    // ---- Invitations ----
    val invitesScreen = add(Setting("invites_screen", "", TextCodecs.word(null), Page.EDITING.route, "Invitations", "Invitations", "Unanswered invitations, your addresses, trusted and blocked senders", control = Control.Custom, deviceOnly = true))
    val inviteQuarantine = toggle("invite_quarantine", false, Page.EDITING, "Invitations", "Hold back invitations from strangers", "Unanswered invitations from senders you have not trusted stay out of the calendar until you look at them under Invitations", level = Level.STANDARD)
    /** The person's own addresses beyond their accounts', one per line. */
    val myAddresses = add(Setting("my_addresses", "", TextCodecs.word(null), Page.EDITING.route, "Invitations", "Your addresses", control = Control.Custom, level = Level.ADVANCED, visibleWhen = { false }))
    /** Senders (addresses or "@domain") whose invitations always show, one per line. */
    val trustedSenders = add(Setting("trusted_senders", "", TextCodecs.word(null), Page.EDITING.route, "Invitations", "Trusted senders", control = Control.Custom, level = Level.ADVANCED, visibleWhen = { false }))
    /** Senders whose invitations never show, one per line. */
    val blockedSenders = add(Setting("blocked_senders", "", TextCodecs.word(null), Page.EDITING.route, "Invitations", "Blocked senders", control = Control.Custom, level = Level.ADVANCED, visibleWhen = { false }))

    /** Saved quick-add templates: JSON list of {name, title, minutes, location}. */
    val templates = add(Setting("templates", "[]", TextCodecs.word(null), Page.EDITING.route, "Quick add", "Templates", control = Control.Custom, level = Level.ADVANCED, visibleWhen = { false }))

    // Tasks, habits and countdowns
    val tasksInViews = toggle("tasks_in_views", true, Page.TASKS, "Tasks", "Tasks in the calendar", "Dated tasks show on their day beside events")
    val doneTasksInViews = toggle("done_tasks_in_views", true, Page.TASKS, "Tasks", "Done tasks in the calendar", "Keep ticked tasks on their day, struck through", visibleWhen = { this[tasksInViews] })
    val doneKeep = choice("done_keep", "7", listOf("0" to "Hide at once", "1" to "For a day", "7" to "For a week", "all" to "Always"), Page.TASKS, "Tasks", "Done tasks in the list", level = Level.STANDARD)
    val taskLength = stepper("task_length", 30, listOf(15, 30, 45, 60, 90, 120), Page.TASKS, "Tasks", "Planned task length", "How much time the planner gives each task") { "$it min" }
    val taskBoard = toggle("task_board", false, Page.TASKS, "Tasks", "Open tasks as a board", "To do, doing and done side by side, instead of a list", level = Level.ADVANCED)
    val taskRemind = toggle("task_remind", true, Page.TASKS, "Tasks", "Remind me of new tasks", "A task given a date starts with a reminder at that time", level = Level.STANDARD)
    val habitMilestones = toggle("habit_milestones", true, Page.TASKS, "Habits", "Mark streak milestones", "7, 30, 100 days and more, once each")
    val habitHold = toggle("habit_hold", true, Page.TASKS, "Habits", "Hold to check in", "The ring fills while held, so a brushed tap does not count", level = Level.STANDARD)
    val habitDays = stepper("habit_days", 7, listOf(5, 7, 14), Page.TASKS, "Habits", "Days shown on each habit") { "$it days" }
    val countdownUnit = choice("countdown_unit", "auto", listOf("auto" to "Days, then weeks when far off", "days" to "Days", "weeks" to "Weeks"), Page.TASKS, "Countdowns", "Count in", level = Level.STANDARD)
    val countdownPast = toggle("countdown_past", true, Page.TASKS, "Countdowns", "Keep passed countdowns", "Show how long ago they were, until deleted", level = Level.ADVANCED)

    val widgetDays = stepper("widget_days", 7, listOf(1, 2, 3, 5, 7, 14, 30), null, "Home screen widgets", "Days in the schedule widget", level = Level.BASIC) { if (it == 1) "1 day" else "$it days" }
    val widgetBackdrop = choice("widget_backdrop", "solid", listOf("solid" to "Solid", "translucent" to "See-through", "none" to "None"), null, "Home screen widgets", "Backdrop")
    val widgetText = slider("widget_text", 13f, 10f..18f, 7, null, "Home screen widgets", "Text size") { "${it.roundToInt()} sp" }

    // ---- Sync ----
    val syncWifiOnly = toggle("sync_wifi_only", false, null, "Network", "Sync on Wi-Fi only", "Background refreshes wait for an unmetered network. Sync now still works anywhere.", level = Level.STANDARD, deviceOnly = true)
    val subscriptionRefresh = stepper("subscription_refresh", 360, listOf(30, 60, 180, 360, 720, 1440, 10080), Page.SYNC, "Subscriptions", "How often to check for changes", "For new subscriptions. Each one can differ, in Sync Health.") { refreshLabel(it) }

    // ---- Backup ----
    val backupFolder = add(Setting("backup_folder", "", TextCodecs.word(null), null, "Where", "Backup folder", control = Control.Custom, deviceOnly = true))
    val backupAuto = choice("backup_auto", "daily", listOf("off" to "Off", "daily" to "Daily", "weekly" to "Weekly"), null, "When", "Automatic backup", "Your calendars and your settings, as files any calendar app can open")
    val backupKeep = stepper("backup_keep", 7, (1..30).toList(), null, "When", "Backups to keep") { "$it" }

    fun refreshLabel(m: Int) = when {
        m < 60 -> "$m min"
        m % 1440 == 0 -> if (m == 1440) "Daily" else if (m == 10080) "Weekly" else "${m / 1440} days"
        else -> "Every ${m / 60} h"
    }

    // ---- Weather, moon, other calendars ----
    private val altOptions = listOf(
        "none" to "None", "bengali" to "Bengali", "hijri" to "Hijri", "chinese" to "Chinese",
        "hebrew" to "Hebrew", "hindu" to "Indian national (Saka)", "persian" to "Persian", "buddhist" to "Buddhist", "japanese" to "Japanese",
    )
    val altCalendar = choice("alt_calendar", "none", altOptions, Page.EXTRAS, "Another calendar", "Second calendar", "Its date beside each day")
    val hijriAdjust = stepper("hijri_adjust", 0, listOf(-2, -1, 0, 1, 2), Page.EXTRAS, "Another calendar", "Hijri date adjustment", "Days to add where the month is seen to begin earlier or later", visibleWhen = { this[altCalendar] == "hijri" }) { if (it > 0) "+$it" else it.toString() }
    val moon = toggle("moon", false, Page.EXTRAS, "Sky", "Moon phases", "The moon drawn on each day")
    val weather = toggle("weather", false, Page.EXTRAS, "Weather", "Weather in the calendar", "Sixteen days of forecast from Open-Meteo for one place you choose; only that place is sent", visibleWhen = null)
    val weatherPlace = add(Setting("weather_place", "", TextCodecs.word(null), Page.EXTRAS.route, "Weather", "Place", control = Control.Custom, deviceOnly = true, visibleWhen = { this[weather] }))
    val weatherUnit = choice("weather_unit", if (localeTag().substringAfterLast('-', "").uppercase() in setOf("US", "LR", "MM")) "F" else "C", listOf("C" to "Celsius", "F" to "Fahrenheit"), Page.EXTRAS, "Weather", "Temperature in", visibleWhen = { this[weather] })
    val holidayDots = toggle("holiday_dots", true, Page.EXTRAS, "Sky", "Mark holidays", "A dot under each day a holiday calendar marks, shown or not", level = Level.STANDARD)

    // ---- Motion ----
    val motionLevel = choice("motion_level", "STANDARD", listOf("OFF" to "Off", "REDUCED" to "Reduced", "STANDARD" to "Standard", "EXPRESSIVE" to "Expressive"), Page.MOTION, "Motion", "How much moves")
    val motionSpeed = slider("motion_speed", 1f, 0.5f..2f, 5, Page.MOTION, "Motion", "Animation speed", visibleWhen = { this[motionLevel] != "OFF" }) { "${plainNumber(it)}×" }
    val sharedMotion = toggle("shared_motion", true, Page.MOTION, "Motion", "Events grow from where you tapped", level = Level.STANDARD, visibleWhen = { this[motionLevel] != "OFF" })
    val haptics = toggle("haptics", true, null, "Touch feedback", "Touch feedback")
    val hapticDrag = toggle("haptic_drag", true, null, "Touch feedback", "When dragging", level = Level.STANDARD, visibleWhen = { this[haptics] })
    val hapticScrub = toggle("haptic_scrub", true, null, "Touch feedback", "When scrubbing across days and hours", level = Level.STANDARD, visibleWhen = { this[haptics] })
    val hapticConfirm = toggle("haptic_confirm", true, null, "Touch feedback", "When something is saved", level = Level.STANDARD, visibleWhen = { this[haptics] })
    val hapticPaging = toggle("haptic_paging", false, null, "Touch feedback", "When pages turn", level = Level.ADVANCED, visibleWhen = { this[haptics] })
    val hapticStrength = slider("haptic_strength", 0.7f, 0.2f..1f, 7, null, "Touch feedback", "Strength", visibleWhen = { this[haptics] }) { "${(it * 100).toInt()}%" }

    // ---- Accessibility ----
    val patterns = toggle("patterns", false, Page.ACCESSIBILITY, "Seeing", "Patterns as well as colours", "Each calendar gets stripes, dots or a line, for people who cannot rely on colour")
    val describeFull = toggle("describe_full", false, Page.ACCESSIBILITY, "Seeing", "Read whole days aloud", "TalkBack reads each event of a day, not only how many", level = Level.STANDARD)

    // ---- Help that reads the calendar ----
    // Day and week: dragging a run of events, the usual week, where moved events were.
    val rippleAsk = toggle("ripple_ask", true, Page.DAY, "Dragging", "Offer to move the events right after", "After you drag an event, a button moves the ones that followed it with no break", level = Level.STANDARD)
    val rippleAuto = toggle("ripple_auto", false, Page.DAY, "Dragging", "Move them without asking", "The run of back-to-back events moves with the one you drag. With a keyboard, hold Shift to do this for one drag.", level = Level.ADVANCED)
    val rippleGap = stepper("ripple_gap", 5, listOf(0, 5, 10, 15, 30), Page.DAY, "Dragging", "Longest break that still counts", "Events this close to each other are back to back", level = Level.ADVANCED,
        visibleWhen = { this[rippleAsk] || this[rippleAuto] }) { "$it min" }
    val usualWeek = toggle("usual_week", false, Page.DAY, "Layout", "Show your usual week", "The hours you are usually busy, drawn faintly behind the day and week grid, learned from the weeks before", level = Level.STANDARD)
    val usualWeeks = stepper("usual_weeks", 8, listOf(4, 8, 12, 26), Page.DAY, "Layout", "Weeks to learn from", level = Level.ADVANCED, visibleWhen = { this[usualWeek] }) { "$it" }
    val ghosts = toggle("ghosts", true, Page.DAY, "Layout", "Show where moved events were", "For a day after a sync or an invitation moves an event, a dashed outline stays where it used to be", level = Level.STANDARD)

    // While you were away.
    val awayStrip = toggle("away_strip", true, Page.GENERAL, "While you were away", "Say what changed while I was away", "Events that a sync, an import or an invitation added, moved or cancelled since you last looked, in one line at the top")
    val awaySeen = add(Setting("away_seen", "", TextCodecs.word(null), Page.GENERAL.route, "While you were away", "Say what changed while I was away", control = Control.Custom, deviceOnly = true))
    val searchDates = toggle("search_dates", true, Page.GENERAL, "While you were away", "Read dates in searches", "“dentist last year” looks for dentist in last year’s days", level = Level.STANDARD)

    // Repeating events.
    val driftHints = toggle("drift_hints", true, Page.EDITING, "Repeating events", "Notice a series that keeps moving", "When most recent meetings of a weekly event were moved to the same other day and time, its details offer to move the series there", level = Level.STANDARD)
    val skipHints = toggle("skip_hints", true, Page.EDITING, "Repeating events", "Notice a series you always skip", "When you declined or never answered the latest meetings of an invitation, its details offer to decline the rest", level = Level.STANDARD)
    val skipRun = stepper("skip_run", 6, listOf(3, 4, 6, 8, 10), Page.EDITING, "Repeating events", "How many in a row", level = Level.ADVANCED, visibleWhen = { this[skipHints] }) { "$it" }

    // Invitations from other zones.
    val inviteZones = toggle("invite_zones", true, Page.EDITING, "Invitations", "Show the event’s own time zone too", "An event set in another time zone shows its time there as well, and says when it falls in your night", level = Level.STANDARD)
    val nightFrom = stepper("night_from", 22 * 60, (18 * 60..24 * 60 step 30).toList(), Page.EDITING, "Invitations", "Night starts", level = Level.ADVANCED, visibleWhen = { this[inviteZones] }) { minuteLabel(it % 1440) }
    val nightTo = stepper("night_to", 7 * 60, (4 * 60..10 * 60 step 30).toList(), Page.EDITING, "Invitations", "Night ends", level = Level.ADVANCED, visibleWhen = { this[inviteZones] }) { minuteLabel(it) }

    // Free times to send.
    val freeScreen = add(Setting("free_screen", "", TextCodecs.word(null), Page.EDITING.route, "Free times to send", "Share free times", "Your free times over the next days as text, in the other person’s time zone", control = Control.Custom, deviceOnly = true))
    val freeDays = stepper("free_days", 5, listOf(1, 2, 3, 5, 7, 10, 14), Page.EDITING, "Free times to send", "Days to look ahead") { "$it" }
    val freeLength = stepper("free_length", 30, listOf(15, 30, 45, 60, 90, 120), Page.EDITING, "Free times to send", "Shortest free time") { "$it min" }
    val freeZone = add(Setting("free_zone", "", TextCodecs.word(null), Page.EDITING.route, "Free times to send", "Their time zone", control = Control.Custom, deviceOnly = true))

    // Pictures read by WM Keyboard.
    val pictureRead = toggle("picture_read", true, null, "Quick add", "Read pictures with WM Keyboard", "A screenshot or photo shared to WM Calendar, or picked in quick add, is read by WM Keyboard’s text reader on the phone", level = Level.STANDARD)

    // Reminders that know more.
    val joinButtons = toggle("join_buttons", true, Page.NOTIFICATIONS, "In the reminder", "Join and dial-in buttons", "A Join button for Zoom, Meet, Teams and other meeting links, and Dial in with the meeting code, in reminders and event details")
    val lateButton = toggle("late_button", true, Page.NOTIFICATIONS, "In the reminder", "Running late button", "Pushes this event, and your own back-to-back ones after it, later. For a meeting with guests it can start an email to them.")
    val lateMinutes = stepper("late_minutes", 10, listOf(5, 10, 15, 20, 30, 45), Page.NOTIFICATIONS, "In the reminder", "How late", visibleWhen = { this[lateButton] }) { "$it min" }
    val venueWeather = toggle("venue_weather", false, Page.NOTIFICATIONS, "In the reminder", "Weather at the event’s place", "The forecast for the event’s hour where it happens, from Open-Meteo. The weather place stands in when the event has none.",
        visibleWhen = null)

    // Leaving on time.
    val leaveBy = toggle("leave_by", false, Page.NOTIFICATIONS, "Leaving on time", "Remind me when to leave", "A reminder at the time to set off, worked out from the distance between places. Your location is never read.")
    val travelMode = choice("travel_mode", "CAR", listOf("WALK" to "On foot", "BIKE" to "By bike", "TRANSIT" to "By bus or train", "CAR" to "By car"),
        Page.NOTIFICATIONS, "Leaving on time", "How you get around", visibleWhen = { this[leaveBy] })
    val travelBuffer = stepper("travel_buffer", 10, listOf(0, 5, 10, 15, 20, 30), Page.NOTIFICATIONS, "Leaving on time", "Arrive early by", visibleWhen = { this[leaveBy] }) { "$it min" }
    val homePlace = add(Setting("home_place", "", TextCodecs.word(null), Page.NOTIFICATIONS.route, "Leaving on time", "Where you start the day", "Used when no earlier event that day says where you will be",
        control = Control.Custom, deviceOnly = true, visibleWhen = { this[leaveBy] }))
    val placeLookup = toggle("place_lookup", false, Page.NOTIFICATIONS, "Leaving on time", "Look up event addresses", "Sends the place written in an event to Open-Meteo’s place search to find it on the map. When off, only coordinates written in the event are used.",
        visibleWhen = { this[leaveBy] || this[venueWeather] })

    // Waking up for the first event.
    val wake = toggle("wake", false, Page.NOTIFICATIONS, "Waking up", "Wake me before my first event", "An alarm on the days that have something on, set by the first event")
    val wakeLead = stepper("wake_lead", 90, listOf(30, 45, 60, 75, 90, 105, 120, 150, 180), Page.NOTIFICATIONS, "Waking up", "How long before", visibleWhen = { this[wake] }) { "$it min" }
    val wakeLatest = stepper("wake_latest", 600, (300..720 step 30).toList(), Page.NOTIFICATIONS, "Waking up", "Never later than", "On a day that starts late, the alarm still rings by this time", visibleWhen = { this[wake] }) { minuteLabel(it) }
    val wakeDays = choice("wake_days", "all", listOf("all" to "Every day", "work" to "Working days"), Page.NOTIFICATIONS, "Waking up", "On", visibleWhen = { this[wake] })

    // ---- About ----
    val depth = choice("settings_depth", "STANDARD", listOf("SIMPLE" to "Simple", "STANDARD" to "Standard", "EVERYTHING" to "Everything"), Page.ABOUT, "Settings", "How much to show here")

    // ---- The browser ----
    /**
     * The CORS proxy the web app sends calendar servers' traffic through (web/proxy/), read by the
     * web shell from the key-value store. Left out of settings files: it belongs to this browser.
     */
    val webProxy = add(Setting(
        "web_proxy", "", TextCodecs.word(null), Page.SYNC.route, "In the browser", "Sync proxy",
        "The address of your own proxy (web/proxy/ in the source), for calendar servers a browser cannot reach directly. The proxy sees everything that passes through it, passwords and events included: use only one you run yourself or trust.",
        control = Control.Custom, level = Level.STANDARD, deviceOnly = true,
    ))
}
