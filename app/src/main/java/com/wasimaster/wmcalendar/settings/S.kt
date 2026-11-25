package com.wasimaster.wmcalendar.settings

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.ui.graphics.vector.ImageVector
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.prefs.Codecs
import com.wasimaster.wmcalendar.prefs.Control
import com.wasimaster.wmcalendar.prefs.Portability
import com.wasimaster.wmcalendar.prefs.PrefStore
import com.wasimaster.wmcalendar.prefs.Setting
import com.wasimaster.wmcalendar.prefs.SettingsRegistry
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Accessibility
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Animation
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Bedtime
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.CalendarMonth
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Dashboard
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.EditCalendar
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Info
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Notifications
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Sync
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Widgets
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Checklist
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Backup
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Palette
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Tune
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ViewAgenda
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ViewDay
import com.wasimaster.wmsuite.settings.SettingLevel

/** The settings pages, in the order the settings home lists them. */
enum class Page(val route: String, @StringRes val title: Int, @StringRes val summary: Int, val icon: ImageVector, val accent: Long) {
    GENERAL("settings/general", R.string.page_general, R.string.page_general_sum, Icons.Outlined.Tune, 0xFF4F6D8F),
    LOOK("settings/look", R.string.page_look, R.string.page_look_sum, Icons.Outlined.Palette, 0xFFB4452F),
    DAY("settings/day", R.string.page_day, R.string.page_day_sum, Icons.Outlined.ViewDay, 0xFF1E5BC6),
    MONTH("settings/month", R.string.page_month, R.string.page_month_sum, Icons.Outlined.CalendarMonth, 0xFF0B6E79),
    AGENDA("settings/agenda", R.string.page_agenda, R.string.page_agenda_sum, Icons.Outlined.ViewAgenda, 0xFF5B6B2F),
    EDITING("settings/editing", R.string.page_editing, R.string.page_editing_sum, Icons.Outlined.EditCalendar, 0xFF8A5100),
    NAVIGATION("settings/navigation", R.string.page_navigation, R.string.page_navigation_sum, Icons.Outlined.Dashboard, 0xFF46566B),
    NOTIFICATIONS("settings/notifications", R.string.page_notifications, R.string.page_notifications_sum, Icons.Outlined.Notifications, 0xFFB0462A),
    SYNC("settings/sync", R.string.page_sync, R.string.page_sync_sum, Icons.Outlined.Sync, 0xFF2F6B5B),
    BACKUP("settings/backup", R.string.page_backup, R.string.page_backup_sum, Icons.Outlined.Backup, 0xFF6B5A2F),
    TASKS("settings/tasks", R.string.page_tasks, R.string.page_tasks_sum, Icons.Outlined.Checklist, 0xFF2E7D5B),
    WIDGETS("settings/widgets", R.string.page_widgets, R.string.page_widgets_sum, Icons.Outlined.Widgets, 0xFF3F51B5),
    EXTRAS("settings/extras", R.string.page_extras, R.string.page_extras_sum, Icons.Outlined.Bedtime, 0xFF5E4A8F),
    MOTION("settings/motion", R.string.page_motion, R.string.page_motion_sum, Icons.Outlined.Animation, 0xFF9C3F5E),
    ACCESSIBILITY("settings/accessibility", R.string.page_accessibility, R.string.page_accessibility_sum, Icons.Outlined.Accessibility, 0xFF2E6B2F),
    ABOUT("settings/about", R.string.page_about, R.string.page_about_sum, Icons.Outlined.Info, 0xFF5A5F66),
    ;

    companion object {
        fun of(route: String) = entries.firstOrNull { it.route == route }
    }
}

/**
 * Every setting, declared once. Pages, search, reset, the settings file and import are made
 * from these declarations; a new setting needs nothing else to show up in all of them.
 */
object S : SettingsRegistry() {

    private fun toggle(
        key: String, default: Boolean, page: Page, @StringRes group: Int, @StringRes title: Int, @StringRes summary: Int = 0,
        level: SettingLevel = SettingLevel.BASIC, portability: Portability = Portability.PORTABLE, visibleWhen: (PrefStore.() -> Boolean)? = null,
    ) = add(Setting(key, default, Codecs.bool, page.route, group, title, summary, level = level, control = Control.Toggle, portability = portability, visibleWhen = visibleWhen))

    private fun choice(
        key: String, default: String, options: List<Pair<String, Int>>, page: Page, @StringRes group: Int, @StringRes title: Int,
        @StringRes summary: Int = 0, level: SettingLevel = SettingLevel.BASIC, visibleWhen: (PrefStore.() -> Boolean)? = null,
    ) = add(Setting(key, default, Codecs.word(options.map { it.first }), page.route, group, title, summary, level = level, control = Control.Choice(options), visibleWhen = visibleWhen))

    private fun stepper(
        key: String, default: Int, values: List<Int>, page: Page, @StringRes group: Int, @StringRes title: Int,
        @StringRes summary: Int = 0, level: SettingLevel = SettingLevel.STANDARD, visibleWhen: (PrefStore.() -> Boolean)? = null, format: (Int) -> String,
    ) = add(Setting(key, default, Codecs.int(values.min()..values.max()), page.route, group, title, summary, level = level, control = Control.Stepper(values, format), visibleWhen = visibleWhen))

    private fun slider(
        key: String, default: Float, range: ClosedFloatingPointRange<Float>, steps: Int, page: Page, @StringRes group: Int, @StringRes title: Int,
        @StringRes summary: Int = 0, level: SettingLevel = SettingLevel.STANDARD, visibleWhen: (PrefStore.() -> Boolean)? = null, format: (Float) -> String,
    ) = add(Setting(key, default, Codecs.float(range), page.route, group, title, summary, level = level, control = Control.Slider(range, steps, format), visibleWhen = visibleWhen))

    private fun hours(): List<Int> = (0..24).toList()
    private fun hourLabel(h: Int) = when {
        h == 0 -> "Midnight"
        h == 12 -> "Noon"
        h == 24 -> "Midnight (end)"
        h < 12 -> "$h AM"
        else -> "${h - 12} PM"
    }
    // Half past midnight and half past noon read 12:30, not 0:30.
    internal fun minuteLabel(m: Int) = hourLabel(m / 60).let { if (m % 60 == 0) it else "${(m / 60 % 12).let { h -> if (h == 0) 12 else h }}:${"%02d".format(m % 60)} ${if (m < 720) "AM" else "PM"}" }

    // ---- General ----
    val firstDay = choice("first_day", "locale", listOf("locale" to R.string.c_locale, "MONDAY" to R.string.c_mon, "SUNDAY" to R.string.c_sun, "SATURDAY" to R.string.c_sat), Page.GENERAL, R.string.g_week, R.string.s_first_day)
    val weekend = choice(
        "weekend", "locale",
        listOf("locale" to R.string.c_locale, "sat_sun" to R.string.w_sat_sun, "fri_sat" to R.string.w_fri_sat, "thu_fri" to R.string.w_thu_fri, "fri" to R.string.w_fri, "sat" to R.string.w_sat, "sun" to R.string.w_sun, "none" to R.string.w_none),
        Page.GENERAL, R.string.g_week, R.string.s_weekend, R.string.s_weekend_sum, level = SettingLevel.STANDARD,
    )
    val weekNumbers = choice("week_numbers", "NONE", listOf("NONE" to R.string.c_none, "ISO" to R.string.c_iso, "US" to R.string.c_us, "FISCAL" to R.string.c_fiscal), Page.GENERAL, R.string.g_week, R.string.s_week_numbers, level = SettingLevel.STANDARD)
    val fiscalStart = stepper("fiscal_start", 1, (1..12).toList(), Page.GENERAL, R.string.g_week, R.string.s_fiscal_start, level = SettingLevel.ADVANCED, visibleWhen = { this[weekNumbers] == "FISCAL" }) {
        java.time.Month.of(it).getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())
    }
    val timeFormat = choice("time_format", "system", listOf("system" to R.string.c_system, "12" to R.string.c_12h, "24" to R.string.c_24h), Page.GENERAL, R.string.g_time, R.string.s_time_format)
    val secondZone = add(Setting("second_zone", "", Codecs.word(null), Page.GENERAL.route, R.string.g_time, R.string.s_second_zone, R.string.s_second_zone_sum, level = SettingLevel.STANDARD, control = Control.Custom))
    val defaultView = choice(
        "default_view", "MONTH",
        listOf("MONTH" to R.string.view_month, "SPLIT" to R.string.view_split, "WEEK" to R.string.view_week, "THREE" to R.string.view_three, "DAY" to R.string.view_day, "AGENDA" to R.string.view_agenda, "YEAR" to R.string.view_year),
        Page.GENERAL, R.string.g_startup, R.string.s_default_view,
    )
    val rememberView = toggle("remember_view", true, Page.GENERAL, R.string.g_startup, R.string.s_remember_view, R.string.s_remember_view_sum)
    val lastView = add(Setting("last_view", "MONTH", Codecs.word(null), Page.GENERAL.route, R.string.g_startup, R.string.s_default_view, control = Control.Custom, portability = Portability.DEVICE, level = SettingLevel.ADVANCED, visibleWhen = { false }))

    // ---- Look ----
    val themeMode = choice("theme_mode", "SYSTEM", listOf("SYSTEM" to R.string.c_system, "LIGHT" to R.string.c_light, "DARK" to R.string.c_dark, "AMOLED" to R.string.c_amoled), Page.LOOK, R.string.g_theme, R.string.s_theme_mode)
    val dynamicColor = toggle("dynamic_color", true, Page.LOOK, R.string.g_theme, R.string.s_dynamic_color, R.string.s_dynamic_color_sum)
    val accent = choice(
        "accent", "cobalt",
        listOf("cobalt" to R.string.c_cobalt, "teal" to R.string.c_teal, "green" to R.string.c_green, "amber" to R.string.c_amber, "terracotta" to R.string.c_terracotta, "rose" to R.string.c_rose, "slate" to R.string.c_slate, "graphite" to R.string.c_graphite, "custom" to R.string.color_custom),
        Page.LOOK, R.string.g_theme, R.string.s_accent, visibleWhen = { !this[dynamicColor] },
    )
    /** The accent when [accent] is "custom". */
    val customAccent = add(Setting("custom_accent", 0xFF1E5BC6.toInt(), Codecs.int(Int.MIN_VALUE..Int.MAX_VALUE), Page.LOOK.route, R.string.g_theme, R.string.s_custom_accent, control = Control.Custom, level = SettingLevel.STANDARD, visibleWhen = { !this[dynamicColor] && this[accent] == "custom" }))
    val fontFamily = choice("font_family", "system", listOf("system" to R.string.c_system, "sans" to R.string.c_font_sans, "serif" to R.string.c_font_serif, "mono" to R.string.c_font_mono, "cursive" to R.string.c_font_cursive), Page.LOOK, R.string.g_text, R.string.s_font_family, level = SettingLevel.STANDARD)
    /** The theme studio: presets, any colour, theme files. */
    val themeStudio = add(Setting("theme_studio", "", Codecs.word(null), Page.LOOK.route, R.string.g_theme, R.string.studio_title, R.string.studio_row_sum, control = Control.Custom, portability = Portability.DEVICE))
    val todayColor = choice("today_color", "accent", listOf("tomato" to R.string.c_tomato, "coral" to R.string.c_coral, "gold" to R.string.c_gold, "accent" to R.string.s_accent), Page.LOOK, R.string.g_theme, R.string.s_today_color, R.string.s_today_color_sum, level = SettingLevel.STANDARD)
    val fontScale = slider("font_scale", 100f, 80f..160f, 15, Page.LOOK, R.string.g_text, R.string.s_font_scale, R.string.s_font_scale_sum, level = SettingLevel.BASIC) { "${it.toInt()}%" }
    val corner = stepper("corner", 16, listOf(0, 4, 8, 12, 16, 20, 24, 28), Page.LOOK, R.string.g_text, R.string.s_corner) { "$it dp" }

    // ---- Day and week ----
    val hourHeight = slider("hour_height", 60f, 24f..240f, 0, Page.DAY, R.string.g_hours, R.string.s_hour_height, R.string.s_hour_height_sum, level = SettingLevel.BASIC) { "${it.toInt()} dp" }
    val firstHour = stepper("first_hour", 0, (0..12).toList(), Page.DAY, R.string.g_hours, R.string.s_first_hour) { hourLabel(it) }
    val lastHour = stepper("last_hour", 24, (12..24).toList(), Page.DAY, R.string.g_hours, R.string.s_last_hour) { hourLabel(it) }
    val scrollTo = stepper("scroll_to_hour", 8, (0..20).toList(), Page.DAY, R.string.g_hours, R.string.s_scroll_to) { hourLabel(it) }
    val workStart = stepper("work_start", 540, (0..1440 step 30).toList(), Page.DAY, R.string.g_hours, R.string.s_work_start, level = SettingLevel.STANDARD) { minuteLabel(it) }
    val workEnd = stepper("work_end", 1020, (0..1440 step 30).toList(), Page.DAY, R.string.g_hours, R.string.s_work_end, level = SettingLevel.STANDARD) { minuteLabel(it) }
    val shadeOff = toggle("shade_off_hours", false, Page.DAY, R.string.g_hours, R.string.s_shade_off, level = SettingLevel.STANDARD)
    val nowLine = toggle("now_line", true, Page.DAY, R.string.g_hours, R.string.s_now_line, level = SettingLevel.ADVANCED)
    val overlap = choice("overlap", "SIDE_BY_SIDE", listOf("SIDE_BY_SIDE" to R.string.c_side, "CASCADE" to R.string.c_cascade, "COLLAPSE" to R.string.c_collapse), Page.DAY, R.string.g_layout, R.string.s_overlap)
    val maxColumns = stepper("max_columns", 3, (2..6).toList(), Page.DAY, R.string.g_layout, R.string.s_max_columns, visibleWhen = { this[overlap] == "COLLAPSE" }) { it.toString() }
    val nDays = stepper("n_days", 5, (2..14).toList(), Page.DAY, R.string.g_layout, R.string.s_ndays) { it.toString() }
    val daySnap = choice("day_snap", "PAGE", listOf("DAY" to R.string.c_day, "PAGE" to R.string.c_page, "WEEK" to R.string.c_week, "FREE" to R.string.c_free), Page.DAY, R.string.g_layout, R.string.s_day_snap, level = SettingLevel.STANDARD)
    val snapMinutes = stepper("snap_minutes", 15, listOf(5, 10, 15, 30, 60), Page.DAY, R.string.g_drag, R.string.s_snap) { "$it min" }
    val dragCopies = toggle("drag_copies", false, Page.DAY, R.string.g_drag, R.string.s_drag_copies, R.string.s_drag_copies_sum, level = SettingLevel.ADVANCED)
    /** The time zones laid side by side on the Time zones screen, one per line. */
    val zonesList = add(Setting("zones_list", "", Codecs.word(null), Page.GENERAL.route, R.string.g_time, R.string.zones_title, control = Control.Custom, level = SettingLevel.ADVANCED, visibleWhen = { false }))
    val dragLock = toggle("drag_lock", false, Page.DAY, R.string.g_drag, R.string.s_drag_lock, R.string.s_drag_lock_sum, level = SettingLevel.STANDARD)

    // ---- Month ----
    val chipStyle = choice("chip_style", "FILLED", listOf("TINTED" to R.string.c_tinted, "FILLED" to R.string.c_filled, "OUTLINED" to R.string.c_outlined, "DOT" to R.string.c_dot), Page.MONTH, R.string.g_chips, R.string.s_chip_style)
    val chipText = slider("chip_text", 11.5f, 9f..15f, 11, Page.MONTH, R.string.g_chips, R.string.s_chip_text) { "%.1f sp".format(it) }
    val chipLines = stepper("chip_lines", 1, listOf(1, 2, 3), Page.MONTH, R.string.g_chips, R.string.s_chip_lines) { it.toString() }
    val monthTimes = toggle("month_times", false, Page.MONTH, R.string.g_chips, R.string.s_month_times, level = SettingLevel.STANDARD)
    val dimPast = toggle("dim_past", false, Page.MONTH, R.string.g_chips, R.string.s_dim_past, level = SettingLevel.STANDARD)
    val otherMonth = toggle("other_month_days", true, Page.MONTH, R.string.g_cells, R.string.s_other_month, level = SettingLevel.STANDARD)
    val tintWeekends = toggle("tint_weekends", false, Page.MONTH, R.string.g_cells, R.string.s_tint_weekends, level = SettingLevel.STANDARD)
    val sixWeeks = toggle("six_weeks", true, Page.MONTH, R.string.g_cells, R.string.s_six_weeks, R.string.s_six_weeks_sum, level = SettingLevel.ADVANCED)
    val monthSwipe = choice("month_swipe", "horizontal", listOf("horizontal" to R.string.c_horizontal, "vertical" to R.string.c_vertical), Page.MONTH, R.string.g_taps, R.string.s_month_swipe)
    val monthTap = choice("month_tap", "open_day", listOf("open_day" to R.string.c_open_day, "select" to R.string.c_select_day), Page.MONTH, R.string.g_taps, R.string.s_month_tap, level = SettingLevel.STANDARD)
    val monthDouble = choice("month_double", "open_day", listOf("open_day" to R.string.c_open_day, "new_event" to R.string.c_new_event, "nothing" to R.string.c_nothing), Page.MONTH, R.string.g_taps, R.string.s_month_double, level = SettingLevel.STANDARD)
    val monthLong = choice("month_long", "new_event", listOf("new_event" to R.string.c_new_event, "open_day" to R.string.c_open_day, "nothing" to R.string.c_nothing), Page.MONTH, R.string.g_taps, R.string.s_month_long, level = SettingLevel.STANDARD)

    // ---- Schedule ----
    val agendaEmpty = toggle("agenda_empty", false, Page.AGENDA, R.string.g_agenda, R.string.s_agenda_empty)
    val agendaLocation = toggle("agenda_location", true, Page.AGENDA, R.string.g_agenda, R.string.s_agenda_location)

    // ---- Creating and editing ----
    val defaultLength = stepper("default_length", 60, listOf(15, 30, 45, 60, 90, 120, 180), Page.EDITING, R.string.g_new, R.string.s_default_length, level = SettingLevel.BASIC) { if (it < 60) "$it min" else if (it % 60 == 0) "${it / 60} h" else "${it / 60} h ${it % 60} min" }
    val tapEmpty = choice("tap_empty", "select", listOf("select" to R.string.c_select, "new_event" to R.string.c_new_event, "nothing" to R.string.c_nothing), Page.EDITING, R.string.g_new, R.string.s_tap_empty, level = SettingLevel.STANDARD)
    val detailFirst = toggle("detail_first", true, Page.EDITING, R.string.g_safety, R.string.s_detail_first, R.string.s_detail_first_sum, level = SettingLevel.STANDARD)
    val confirmDelete = toggle("confirm_delete", false, Page.EDITING, R.string.g_safety, R.string.s_confirm_delete, level = SettingLevel.STANDARD)
    val undoSeconds = stepper("undo_seconds", 8, listOf(4, 8, 15, 30, 60), Page.EDITING, R.string.g_safety, R.string.s_undo_seconds) { "$it s" }
    // Which calendar a new event goes to; chosen in the editor and remembered. A calendar id, so it stays on this phone.
    val defaultCalendar = add(Setting("default_calendar", "", Codecs.word(null), Page.EDITING.route, R.string.g_new, R.string.calendar, level = SettingLevel.ADVANCED, control = Control.Custom, portability = Portability.DEVICE, visibleWhen = { false }))

    // ---- Navigation ----
    val viewsOffered = add(Setting(
        "views_offered", listOf("MONTH", "WEEK", "THREE", "DAY", "NDAYS", "AGENDA", "SPLIT"), Codecs.words(listOf("MONTH", "SPLIT", "WEEK", "THREE", "DAY", "NDAYS", "AGENDA", "YEAR", "DIAL")),
        Page.NAVIGATION.route, R.string.g_views, R.string.s_views_offered, level = SettingLevel.STANDARD,
        control = Control.Multi(listOf("MONTH" to R.string.view_month, "SPLIT" to R.string.view_split, "WEEK" to R.string.view_week, "THREE" to R.string.view_three, "DAY" to R.string.view_day, "NDAYS" to R.string.s_ndays, "AGENDA" to R.string.view_agenda, "YEAR" to R.string.view_year, "DIAL" to R.string.view_dial)),
    ))
    val showFab = toggle("show_fab", true, Page.NAVIGATION, R.string.g_button, R.string.s_show_fab)
    val fabSide = choice("fab_side", "end", listOf("end" to R.string.c_side_end, "start" to R.string.c_side_start, "center" to R.string.c_side_center), Page.NAVIGATION, R.string.g_button, R.string.s_fab_side, R.string.s_fab_side_sum, level = SettingLevel.STANDARD, visibleWhen = { this[showFab] })
    val navStyle = choice("nav_style", "menu", listOf("menu" to R.string.c_nav_menu, "bar" to R.string.c_nav_bar), Page.NAVIGATION, R.string.g_views, R.string.s_nav_style, R.string.s_nav_style_sum)
    val pinchViews = toggle("pinch_views", true, Page.NAVIGATION, R.string.g_views, R.string.s_pinch_views, R.string.s_pinch_views_sum, level = SettingLevel.STANDARD)
    /** Named sets of shown calendars: "Work=3|5;Family=7". */
    val calendarSets = add(Setting("calendar_sets", "", Codecs.word(null), Page.NAVIGATION.route, R.string.g_views, R.string.sets_title, control = Control.Custom, portability = Portability.DEVICE, visibleWhen = { false }))
    val fabLong = choice("fab_long", "quick", listOf("full" to R.string.c_full_editor, "quick" to R.string.c_quick_add), Page.NAVIGATION, R.string.g_button, R.string.s_fab_long, R.string.s_fab_long_sum, level = SettingLevel.STANDARD, visibleWhen = { this[showFab] })

    // ---- Other apps ----
    val appsScreen = add(Setting("apps_screen", "", Codecs.word(null), Page.SYNC.route, R.string.g_apps, R.string.apps_title, R.string.apps_row_sum, control = Control.Custom, portability = Portability.DEVICE))
    val apiAllowed = add(Setting("api_allowed", "", Codecs.word(null), Page.SYNC.route, R.string.g_apps, R.string.apps_allowed, control = Control.Custom, portability = Portability.DEVICE, level = SettingLevel.ADVANCED, visibleWhen = { false }))
    val apiRefused = add(Setting("api_refused", "", Codecs.word(null), Page.SYNC.route, R.string.g_apps, R.string.apps_refused, control = Control.Custom, portability = Portability.DEVICE, level = SettingLevel.ADVANCED, visibleWhen = { false }))
    val apiAsked = add(Setting("api_asked", "", Codecs.word(null), Page.SYNC.route, R.string.g_apps, R.string.apps_asked, control = Control.Custom, portability = Portability.DEVICE, level = SettingLevel.ADVANCED, visibleWhen = { false }))
    /** The secret a Tasker action carries; made on first use, never leaves the phone. */
    val taskerToken = add(Setting("tasker_token", "", Codecs.word(null), Page.SYNC.route, R.string.g_apps, R.string.tasker_title, control = Control.Custom, portability = Portability.DEVICE, level = SettingLevel.ADVANCED, visibleWhen = { false }))

    // ---- Keyboard and mouse ----
    val keysEnabled = toggle("keys_enabled", true, Page.NAVIGATION, R.string.g_keys, R.string.s_keys, R.string.s_keys_sum, level = SettingLevel.STANDARD)
    val keysScreen = add(Setting("keys_screen", "", Codecs.word(null), Page.NAVIGATION.route, R.string.g_keys, R.string.keys_title, R.string.keys_row_sum, control = Control.Custom, portability = Portability.DEVICE, visibleWhen = { this[keysEnabled] }))
    /** Changed key bindings, "ACTION=combo" per line; the rest keep their defaults. */
    val shortcuts = add(Setting("shortcuts", "", Codecs.word(null), Page.NAVIGATION.route, R.string.g_keys, R.string.keys_title, control = Control.Custom, level = SettingLevel.ADVANCED, visibleWhen = { false }))
    val sidePane = toggle("side_pane", true, Page.NAVIGATION, R.string.g_wide, R.string.s_side_pane, R.string.s_side_pane_sum, level = SettingLevel.STANDARD)

    // ---- Notifications ----
    val alertLevel = choice(
        "alert_level", "NOTIFY",
        listOf("SILENT" to R.string.c_level_silent, "NOTIFY" to R.string.c_level_notify, "ALARM" to R.string.c_level_alarm, "FULLSCREEN" to R.string.c_level_fullscreen),
        Page.NOTIFICATIONS, R.string.g_reminders, R.string.s_alert_level, R.string.s_alert_level_sum,
    )
    val snoozeFirst = stepper("snooze_first", 5, listOf(1, 2, 5, 10, 15, 20, 30, 45, 60, 120), Page.NOTIFICATIONS, R.string.g_snooze, R.string.s_snooze_first) { "$it min" }
    val snoozeSecond = stepper("snooze_second", 15, listOf(1, 2, 5, 10, 15, 20, 30, 45, 60, 120, 240), Page.NOTIFICATIONS, R.string.g_snooze, R.string.s_snooze_second) { "$it min" }
    val lockDetails = toggle("lock_details", false, Page.NOTIFICATIONS, R.string.g_privacy, R.string.s_lock_details, R.string.s_lock_details_sum, level = SettingLevel.STANDARD, portability = Portability.DEVICE)
    val alarmClockAll = toggle("alarm_clock_all", false, Page.NOTIFICATIONS, R.string.g_delivery, R.string.s_alarm_clock_all, R.string.s_alarm_clock_all_sum, level = SettingLevel.ADVANCED, portability = Portability.DEVICE)
    /** Done once: the first-run checklist was walked or skipped. */
    val onboarded = add(Setting("onboarded", false, Codecs.bool, Page.ABOUT.route, R.string.g_settings, R.string.welcome_title, control = Control.Custom, portability = Portability.DEVICE, level = SettingLevel.ADVANCED, visibleWhen = { false }))

    // ---- Phone calendars ----
    val deviceCalendars = toggle("device_calendars", true, Page.SYNC, R.string.g_phone, R.string.s_device_calendars, R.string.s_device_calendars_sum, portability = Portability.DEVICE)
    val googleOwnClientId = add(Setting("google_own_client_id", "", Codecs.word(null), Page.SYNC.route, R.string.g_accounts, R.string.s_own_google, R.string.s_own_google_sum, control = Control.Custom, portability = Portability.DEVICE, level = SettingLevel.ADVANCED, visibleWhen = { false }))
    val msOwnClientId = add(Setting("ms_own_client_id", "", Codecs.word(null), Page.SYNC.route, R.string.g_accounts, R.string.s_own_ms, R.string.s_own_google_sum, control = Control.Custom, portability = Portability.DEVICE, level = SettingLevel.ADVANCED, visibleWhen = { false }))
    val taskApps = add(Setting("task_apps", "", Codecs.word(null), Page.SYNC.route, R.string.g_phone, R.string.s_task_apps, R.string.s_task_apps_sum, control = Control.Custom, portability = Portability.DEVICE, level = SettingLevel.ADVANCED, visibleWhen = { false }))
    val birthdays = toggle("birthdays", false, Page.SYNC, R.string.g_phone, R.string.s_birthdays, R.string.s_birthdays_sum, portability = Portability.DEVICE)
    val foldDuplicates = toggle("fold_duplicates", true, Page.SYNC, R.string.g_phone, R.string.s_fold, R.string.s_fold_sum, level = SettingLevel.STANDARD)
    val deviceAlerts = choice(
        "device_alerts", "ask", listOf("ask" to R.string.c_ask, "wm" to R.string.c_alerts_wm, "system" to R.string.c_alerts_system),
        Page.NOTIFICATIONS, R.string.g_reminders, R.string.s_device_alerts, R.string.s_device_alerts_sum, level = SettingLevel.STANDARD,
    )

    // ---- Widgets ----
    // Quick add and AI
    val quickLanguage = choice("quick_language", "auto", listOf("auto" to R.string.c_auto_lang, "en" to R.string.c_lang_en, "de" to R.string.c_lang_de, "es" to R.string.c_lang_es, "fr" to R.string.c_lang_fr), Page.EDITING, R.string.g_quick, R.string.s_quick_language, R.string.s_quick_language_sum, level = SettingLevel.STANDARD)
    val quickSuggest = toggle("quick_suggest", true, Page.EDITING, R.string.g_quick, R.string.s_quick_suggest, R.string.s_quick_suggest_sum, level = SettingLevel.STANDARD)
    val quickFreeTime = toggle("quick_free_time", true, Page.EDITING, R.string.g_quick, R.string.s_quick_free, R.string.s_quick_free_sum, level = SettingLevel.STANDARD)
    val aiSource = add(Setting("ai_source", "off", Codecs.word(listOf("off", "keyboard", "own")), Page.EDITING.route, R.string.g_quick, R.string.s_ai, R.string.s_ai_sum, control = Control.Custom, portability = Portability.DEVICE, level = SettingLevel.STANDARD))
    val aiService = add(Setting("ai_service", "anthropic", Codecs.word(null), Page.EDITING.route, R.string.g_quick, R.string.s_ai, control = Control.Custom, portability = Portability.DEVICE, level = SettingLevel.ADVANCED, visibleWhen = { false }))
    val aiUrl = add(Setting("ai_url", "", Codecs.word(null), Page.EDITING.route, R.string.g_quick, R.string.s_ai, control = Control.Custom, portability = Portability.DEVICE, level = SettingLevel.ADVANCED, visibleWhen = { false }))
    val aiModel = add(Setting("ai_model", "", Codecs.word(null), Page.EDITING.route, R.string.g_quick, R.string.s_ai, control = Control.Custom, portability = Portability.DEVICE, level = SettingLevel.ADVANCED, visibleWhen = { false }))
    // ---- Invitations ----
    val invitesScreen = add(Setting("invites_screen", "", Codecs.word(null), Page.EDITING.route, R.string.g_invites, R.string.invites_title, R.string.s_invites_sum, control = Control.Custom, portability = Portability.DEVICE))
    val inviteQuarantine = toggle("invite_quarantine", false, Page.EDITING, R.string.g_invites, R.string.s_quarantine, R.string.s_quarantine_sum, level = SettingLevel.STANDARD)
    /** The person's own addresses beyond their accounts', one per line. */
    val myAddresses = add(Setting("my_addresses", "", Codecs.word(null), Page.EDITING.route, R.string.g_invites, R.string.invites_mine, control = Control.Custom, level = SettingLevel.ADVANCED, visibleWhen = { false }))
    /** Senders (addresses or "@domain") whose invitations always show, one per line. */
    val trustedSenders = add(Setting("trusted_senders", "", Codecs.word(null), Page.EDITING.route, R.string.g_invites, R.string.invites_trusted, control = Control.Custom, level = SettingLevel.ADVANCED, visibleWhen = { false }))
    /** Senders whose invitations never show, one per line. */
    val blockedSenders = add(Setting("blocked_senders", "", Codecs.word(null), Page.EDITING.route, R.string.g_invites, R.string.invites_blocked, control = Control.Custom, level = SettingLevel.ADVANCED, visibleWhen = { false }))

    /** Saved quick-add templates: JSON list of {name, title, minutes, location}. */
    val templates = add(Setting("templates", "[]", Codecs.word(null), Page.EDITING.route, R.string.g_quick, R.string.s_templates, control = Control.Custom, level = SettingLevel.ADVANCED, visibleWhen = { false }))

    // Tasks, habits and countdowns
    val tasksInViews = toggle("tasks_in_views", true, Page.TASKS, R.string.g_tasks, R.string.s_tasks_in_views, R.string.s_tasks_in_views_sum)
    val doneTasksInViews = toggle("done_tasks_in_views", true, Page.TASKS, R.string.g_tasks, R.string.s_done_in_views, R.string.s_done_in_views_sum, visibleWhen = { this[tasksInViews] })
    val doneKeep = choice("done_keep", "7", listOf("0" to R.string.c_done_hide, "1" to R.string.c_done_day, "7" to R.string.c_done_week, "all" to R.string.c_done_all), Page.TASKS, R.string.g_tasks, R.string.s_done_keep, level = SettingLevel.STANDARD)
    val taskLength = stepper("task_length", 30, listOf(15, 30, 45, 60, 90, 120), Page.TASKS, R.string.g_tasks, R.string.s_task_length, R.string.s_task_length_sum) { "$it min" }
    val taskBoard = toggle("task_board", false, Page.TASKS, R.string.g_tasks, R.string.s_task_board, R.string.s_task_board_sum, level = SettingLevel.ADVANCED)
    val taskRemind = toggle("task_remind", true, Page.TASKS, R.string.g_tasks, R.string.s_task_remind, R.string.s_task_remind_sum, level = SettingLevel.STANDARD)
    val habitMilestones = toggle("habit_milestones", true, Page.TASKS, R.string.g_habits, R.string.s_habit_milestones, R.string.s_habit_milestones_sum)
    val habitHold = toggle("habit_hold", true, Page.TASKS, R.string.g_habits, R.string.s_habit_hold, R.string.s_habit_hold_sum, level = SettingLevel.STANDARD)
    val habitDays = stepper("habit_days", 7, listOf(5, 7, 14), Page.TASKS, R.string.g_habits, R.string.s_habit_days) { "$it days" }
    val countdownUnit = choice("countdown_unit", "auto", listOf("auto" to R.string.c_auto, "days" to R.string.c_days, "weeks" to R.string.c_weeks), Page.TASKS, R.string.g_countdowns, R.string.s_countdown_unit, level = SettingLevel.STANDARD)
    val countdownPast = toggle("countdown_past", true, Page.TASKS, R.string.g_countdowns, R.string.s_countdown_past, R.string.s_countdown_past_sum, level = SettingLevel.ADVANCED)

    val widgetDays = stepper("widget_days", 7, listOf(1, 2, 3, 5, 7, 14, 30), Page.WIDGETS, R.string.g_widgets, R.string.s_widget_days, level = SettingLevel.BASIC) { if (it == 1) "1 day" else "$it days" }
    val widgetBackdrop = choice("widget_backdrop", "solid", listOf("solid" to R.string.c_solid, "translucent" to R.string.c_translucent, "none" to R.string.c_none), Page.WIDGETS, R.string.g_widgets, R.string.s_widget_backdrop)
    val widgetText = slider("widget_text", 13f, 10f..18f, 7, Page.WIDGETS, R.string.g_widgets, R.string.s_widget_text) { "%.0f sp".format(it) }

    // ---- Sync ----
    val syncWifiOnly = toggle("sync_wifi_only", false, Page.SYNC, R.string.g_network, R.string.s_sync_wifi, R.string.s_sync_wifi_sum, level = SettingLevel.STANDARD, portability = Portability.DEVICE)
    val subscriptionRefresh = stepper("subscription_refresh", 360, listOf(30, 60, 180, 360, 720, 1440, 10080), Page.SYNC, R.string.g_subscriptions, R.string.s_sub_refresh, R.string.s_sub_refresh_sum) { refreshLabel(it) }

    // ---- Backup ----
    val backupFolder = add(Setting("backup_folder", "", Codecs.word(null), Page.BACKUP.route, R.string.g_backup_where, R.string.s_backup_folder, control = Control.Custom, portability = Portability.DEVICE))
    val backupAuto = choice("backup_auto", "daily", listOf("off" to R.string.c_off, "daily" to R.string.c_daily, "weekly" to R.string.c_weekly), Page.BACKUP, R.string.g_backup_when, R.string.s_backup_auto, R.string.s_backup_auto_sum)
    val backupKeep = stepper("backup_keep", 7, (1..30).toList(), Page.BACKUP, R.string.g_backup_when, R.string.s_backup_keep) { "$it" }

    fun refreshLabel(m: Int) = when {
        m < 60 -> "$m min"
        m % 1440 == 0 -> if (m == 1440) "Daily" else if (m == 10080) "Weekly" else "${m / 1440} days"
        else -> "Every ${m / 60} h"
    }

    // ---- Weather, moon, other calendars ----
    private val altOptions = listOf(
        "none" to R.string.alt_none, "bengali" to R.string.alt_bengali, "hijri" to R.string.alt_hijri, "chinese" to R.string.alt_chinese,
        "hebrew" to R.string.alt_hebrew, "hindu" to R.string.alt_hindu, "persian" to R.string.alt_persian, "buddhist" to R.string.alt_buddhist, "japanese" to R.string.alt_japanese,
    )
    val altCalendar = choice("alt_calendar", "none", altOptions, Page.EXTRAS, R.string.g_alt, R.string.s_alt_calendar, R.string.s_alt_calendar_sum)
    val hijriAdjust = stepper("hijri_adjust", 0, listOf(-2, -1, 0, 1, 2), Page.EXTRAS, R.string.g_alt, R.string.s_hijri_adjust, R.string.s_hijri_adjust_sum, visibleWhen = { this[altCalendar] == "hijri" }) { if (it > 0) "+$it" else it.toString() }
    val moon = toggle("moon", false, Page.EXTRAS, R.string.g_sky, R.string.s_moon, R.string.s_moon_sum)
    val weather = toggle("weather", false, Page.EXTRAS, R.string.g_weather, R.string.s_weather, R.string.s_weather_sum, visibleWhen = { !com.wasimaster.wmcalendar.BuildConfig.OFFLINE })
    val weatherPlace = add(Setting("weather_place", "", Codecs.word(null), Page.EXTRAS.route, R.string.g_weather, R.string.s_weather_place, control = Control.Custom, portability = Portability.DEVICE, visibleWhen = { this[weather] }))
    val weatherUnit = choice("weather_unit", if (java.util.Locale.getDefault().country in setOf("US", "LR", "MM")) "F" else "C", listOf("C" to R.string.c_celsius, "F" to R.string.c_fahrenheit), Page.EXTRAS, R.string.g_weather, R.string.s_weather_unit, visibleWhen = { this[weather] })
    val holidayDots = toggle("holiday_dots", true, Page.EXTRAS, R.string.g_sky, R.string.s_holiday_dots, R.string.s_holiday_dots_sum, level = SettingLevel.STANDARD)

    // ---- Motion ----
    val motionLevel = choice("motion_level", "STANDARD", listOf("OFF" to R.string.c_off, "REDUCED" to R.string.c_reduced, "STANDARD" to R.string.c_standard, "EXPRESSIVE" to R.string.c_expressive), Page.MOTION, R.string.g_motion, R.string.s_motion_level)
    val motionSpeed = slider("motion_speed", 1f, 0.5f..2f, 5, Page.MOTION, R.string.g_motion, R.string.s_motion_speed, visibleWhen = { this[motionLevel] != "OFF" }) { "%.2g×".format(it) }
    val sharedMotion = toggle("shared_motion", true, Page.MOTION, R.string.g_motion, R.string.s_shared, level = SettingLevel.STANDARD, visibleWhen = { this[motionLevel] != "OFF" })
    val haptics = toggle("haptics", true, Page.MOTION, R.string.g_haptics, R.string.s_haptics)
    val hapticDrag = toggle("haptic_drag", true, Page.MOTION, R.string.g_haptics, R.string.s_haptic_drag, level = SettingLevel.STANDARD, visibleWhen = { this[haptics] })
    val hapticScrub = toggle("haptic_scrub", true, Page.MOTION, R.string.g_haptics, R.string.s_haptic_scrub, level = SettingLevel.STANDARD, visibleWhen = { this[haptics] })
    val hapticConfirm = toggle("haptic_confirm", true, Page.MOTION, R.string.g_haptics, R.string.s_haptic_confirm, level = SettingLevel.STANDARD, visibleWhen = { this[haptics] })
    val hapticPaging = toggle("haptic_paging", false, Page.MOTION, R.string.g_haptics, R.string.s_haptic_paging, level = SettingLevel.ADVANCED, visibleWhen = { this[haptics] })
    val hapticStrength = slider("haptic_strength", 0.7f, 0.2f..1f, 7, Page.MOTION, R.string.g_haptics, R.string.s_haptic_strength, visibleWhen = { this[haptics] }) { "${(it * 100).toInt()}%" }

    // ---- Accessibility ----
    val patterns = toggle("patterns", false, Page.ACCESSIBILITY, R.string.g_seeing, R.string.s_patterns, R.string.s_patterns_sum)
    val describeFull = toggle("describe_full", false, Page.ACCESSIBILITY, R.string.g_seeing, R.string.s_describe_full, R.string.s_describe_full_sum, level = SettingLevel.STANDARD)

    // ---- Help that reads the calendar ----
    // Day and week: dragging a run of events, the usual week, where moved events were.
    val rippleAsk = toggle("ripple_ask", true, Page.DAY, R.string.g_drag, R.string.s_ripple_ask, R.string.s_ripple_ask_sum, level = SettingLevel.STANDARD)
    val rippleAuto = toggle("ripple_auto", false, Page.DAY, R.string.g_drag, R.string.s_ripple_auto, R.string.s_ripple_auto_sum, level = SettingLevel.ADVANCED)
    val rippleGap = stepper("ripple_gap", 5, listOf(0, 5, 10, 15, 30), Page.DAY, R.string.g_drag, R.string.s_ripple_gap, R.string.s_ripple_gap_sum, level = SettingLevel.ADVANCED,
        visibleWhen = { this[rippleAsk] || this[rippleAuto] }) { "$it min" }
    val usualWeek = toggle("usual_week", false, Page.DAY, R.string.g_layout, R.string.s_usual_week, R.string.s_usual_week_sum, level = SettingLevel.STANDARD)
    val usualWeeks = stepper("usual_weeks", 8, listOf(4, 8, 12, 26), Page.DAY, R.string.g_layout, R.string.s_usual_weeks, level = SettingLevel.ADVANCED, visibleWhen = { this[usualWeek] }) { "$it" }
    val ghosts = toggle("ghosts", true, Page.DAY, R.string.g_layout, R.string.s_ghosts, R.string.s_ghosts_sum, level = SettingLevel.STANDARD)

    // While you were away.
    val awayStrip = toggle("away_strip", true, Page.GENERAL, R.string.g_away, R.string.s_away, R.string.s_away_sum)
    val awaySeen = add(Setting("away_seen", "", Codecs.word(null), Page.GENERAL.route, R.string.g_away, R.string.s_away, control = Control.Custom, portability = Portability.DEVICE))
    val searchDates = toggle("search_dates", true, Page.GENERAL, R.string.g_away, R.string.s_search_dates, R.string.s_search_dates_sum, level = SettingLevel.STANDARD)

    // Repeating events.
    val driftHints = toggle("drift_hints", true, Page.EDITING, R.string.g_series, R.string.s_drift, R.string.s_drift_sum, level = SettingLevel.STANDARD)
    val skipHints = toggle("skip_hints", true, Page.EDITING, R.string.g_series, R.string.s_skip, R.string.s_skip_sum, level = SettingLevel.STANDARD)
    val skipRun = stepper("skip_run", 6, listOf(3, 4, 6, 8, 10), Page.EDITING, R.string.g_series, R.string.s_skip_run, level = SettingLevel.ADVANCED, visibleWhen = { this[skipHints] }) { "$it" }

    // Invitations from other zones.
    val inviteZones = toggle("invite_zones", true, Page.EDITING, R.string.g_invites, R.string.s_invite_zones, R.string.s_invite_zones_sum, level = SettingLevel.STANDARD)
    val nightFrom = stepper("night_from", 22 * 60, (18 * 60..24 * 60 step 30).toList(), Page.EDITING, R.string.g_invites, R.string.s_night_from, level = SettingLevel.ADVANCED, visibleWhen = { this[inviteZones] }) { minuteLabel(it % 1440) }
    val nightTo = stepper("night_to", 7 * 60, (4 * 60..10 * 60 step 30).toList(), Page.EDITING, R.string.g_invites, R.string.s_night_to, level = SettingLevel.ADVANCED, visibleWhen = { this[inviteZones] }) { minuteLabel(it) }

    // Free times to send.
    val freeScreen = add(Setting("free_screen", "", Codecs.word(null), Page.EDITING.route, R.string.g_free, R.string.free_title, R.string.free_row_sum, control = Control.Custom, portability = Portability.DEVICE))
    val freeDays = stepper("free_days", 5, listOf(1, 2, 3, 5, 7, 10, 14), Page.EDITING, R.string.g_free, R.string.s_free_days) { "$it" }
    val freeLength = stepper("free_length", 30, listOf(15, 30, 45, 60, 90, 120), Page.EDITING, R.string.g_free, R.string.s_free_length) { "$it min" }
    val freeZone = add(Setting("free_zone", "", Codecs.word(null), Page.EDITING.route, R.string.g_free, R.string.s_free_zone, control = Control.Custom, portability = Portability.DEVICE))

    // Pictures read by WM Keyboard.
    val pictureRead = toggle("picture_read", true, Page.EDITING, R.string.g_quick, R.string.s_picture, R.string.s_picture_sum, level = SettingLevel.STANDARD)

    // Reminders that know more.
    val joinButtons = toggle("join_buttons", true, Page.NOTIFICATIONS, R.string.g_reminder_more, R.string.s_join, R.string.s_join_sum)
    val lateButton = toggle("late_button", true, Page.NOTIFICATIONS, R.string.g_reminder_more, R.string.s_late, R.string.s_late_sum)
    val lateMinutes = stepper("late_minutes", 10, listOf(5, 10, 15, 20, 30, 45), Page.NOTIFICATIONS, R.string.g_reminder_more, R.string.s_late_minutes, visibleWhen = { this[lateButton] }) { "$it min" }
    val venueWeather = toggle("venue_weather", false, Page.NOTIFICATIONS, R.string.g_reminder_more, R.string.s_venue_weather, R.string.s_venue_weather_sum,
        visibleWhen = { !com.wasimaster.wmcalendar.BuildConfig.OFFLINE })

    // Leaving on time.
    val leaveBy = toggle("leave_by", false, Page.NOTIFICATIONS, R.string.g_leave, R.string.s_leave, R.string.s_leave_sum)
    val travelMode = choice("travel_mode", "CAR", listOf("WALK" to R.string.c_walk, "BIKE" to R.string.c_bike, "TRANSIT" to R.string.c_transit, "CAR" to R.string.c_car),
        Page.NOTIFICATIONS, R.string.g_leave, R.string.s_travel_mode, visibleWhen = { this[leaveBy] })
    val travelBuffer = stepper("travel_buffer", 10, listOf(0, 5, 10, 15, 20, 30), Page.NOTIFICATIONS, R.string.g_leave, R.string.s_travel_buffer, visibleWhen = { this[leaveBy] }) { "$it min" }
    val homePlace = add(Setting("home_place", "", Codecs.word(null), Page.NOTIFICATIONS.route, R.string.g_leave, R.string.s_home_place, R.string.s_home_place_sum,
        control = Control.Custom, portability = Portability.DEVICE, visibleWhen = { this[leaveBy] }))
    val placeLookup = toggle("place_lookup", false, Page.NOTIFICATIONS, R.string.g_leave, R.string.s_place_lookup, R.string.s_place_lookup_sum,
        visibleWhen = { (this[leaveBy] || this[venueWeather]) && !com.wasimaster.wmcalendar.BuildConfig.OFFLINE })

    // Waking up for the first event.
    val wake = toggle("wake", false, Page.NOTIFICATIONS, R.string.g_wake, R.string.s_wake, R.string.s_wake_sum)
    val wakeLead = stepper("wake_lead", 90, listOf(30, 45, 60, 75, 90, 105, 120, 150, 180), Page.NOTIFICATIONS, R.string.g_wake, R.string.s_wake_lead, visibleWhen = { this[wake] }) { "$it min" }
    val wakeLatest = stepper("wake_latest", 600, (300..720 step 30).toList(), Page.NOTIFICATIONS, R.string.g_wake, R.string.s_wake_latest, R.string.s_wake_latest_sum, visibleWhen = { this[wake] }) { minuteLabel(it) }
    val wakeDays = choice("wake_days", "all", listOf("all" to R.string.c_every_day, "work" to R.string.c_workdays), Page.NOTIFICATIONS, R.string.g_wake, R.string.s_wake_days, visibleWhen = { this[wake] })

    // ---- About ----
    val depth = choice("settings_depth", "STANDARD", listOf("SIMPLE" to R.string.depth_simple, "STANDARD" to R.string.depth_standard, "EVERYTHING" to R.string.depth_everything), Page.ABOUT, R.string.g_settings, R.string.s_depth)
}
