package com.wasimaster.wmcalendar

import android.app.Application
import android.os.Looper
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.wasimaster.wmcalendar.engine.Alarm
import com.wasimaster.wmcalendar.engine.Attendee
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.Countdown
import com.wasimaster.wmcalendar.engine.Habit
import com.wasimaster.wmcalendar.engine.HabitSchedule
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.Partstat
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.Tasks
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.prefs.PrefStore
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.atStartOfDay
import com.wasimaster.wmsuite.time.atTime
import com.wasimaster.wmsuite.time.firstInMonth
import com.wasimaster.wmsuite.time.minusDays
import com.wasimaster.wmsuite.time.minusWeeks
import com.wasimaster.wmsuite.time.now
import com.wasimaster.wmsuite.time.of
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.plusMinutes
import com.wasimaster.wmsuite.time.plusYears
import com.wasimaster.wmsuite.time.previousOrSame
import com.wasimaster.wmsuite.time.withDayOfMonth
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration
import java.util.Locale

/**
 * The raw screens for the store slides, drawn by the real app over a made-up calendar: a few
 * weeks of work, gym, family and friends around today, with tasks, habits and countdowns. No
 * account and nothing from a real phone. play/slides.py frames them.
 *
 *     ./gradlew :app:testDebugUnitTest --tests 'com.wasimaster.wmcalendar.PlayShots'
 *     python3 play/slides.py
 *
 * Phone screens are 9:16, as WM Pass's are, so the slides of the two apps frame alike, but at
 * 411 dp across, a common phone width, so month chips have room for a word. Tablet screens are
 * 1280x800 dp at xhdpi, on their side. The clock is New York's whatever the machine's is.
 *
 * One test, each screen a fresh MainActivity over the same store: the app's store and settings
 * live for the process, and a second test would find them pointing at the first one's files.
 * A plain Application keeps CalendarApp's start-up (sync, alarms, weather) out of it.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = PlayShots.PHONE)
class PlayShots {
    companion object {
        const val PHONE = "en-rUS-w411dp-h731dp-xxxhdpi"
        const val TABLET = "en-rUS-w1280dp-h800dp-land-xhdpi"
        const val OUT = "build/play-shots"
    }

    init {
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/New_York"))
    }

    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs: PrefStore get() = Wiring.prefs(app)

    private val zone = TimeZone.currentSystemDefault()
    private val today = LocalDate.now()
    private val monday = today.previousOrSame(DayOfWeek.MONDAY)

    private val blue = 0xFF1E5BC6.toInt()
    private val green = 0xFF2E7D5B.toInt()
    private val coral = 0xFFE5533D.toInt()
    private val purple = 0xFF7B4FB3.toInt()
    private val amber = 0xFFD39A1C.toInt()
    private val teal = 0xFF0F8A8A.toInt()

    // ---- the made-up calendar ----

    private fun seed() = runBlocking {
        val store = Wiring.store(app)
        val personal = store.ensureStarterCalendar("On this phone", "Personal", blue) ?: store.collections.value.first().id
        val account = store.localAccount("On this phone")
        suspend fun cal(name: String, color: Int) = store.saveCollection(Collection(accountId = account, source = SourceKind.LOCAL, name = name, color = color))
        val work = cal("Work", green)
        val family = cal("Family", purple)
        val fitness = cal("Fitness", coral)

        fun at(day: LocalDate, h: Int, m: Int = 0) = TimeSpec.Zoned(day.atTime(h, m), zone)
        suspend fun event(
            cal: Long, title: String, day: LocalDate, h: Int, m: Int, minutes: Long,
            place: String = "", rule: String? = null, notes: String = "",
            guests: List<Attendee> = emptyList(), alarms: List<Alarm> = emptyList(), organizer: String? = null,
        ): Long = store.create(
            Item(
                collectionId = cal, uid = "", title = title, location = place, description = notes,
                start = at(day, h, m), end = TimeSpec.Zoned(day.atTime(h, m).plusMinutes(minutes), zone),
                rules = listOfNotNull(rule?.let(RRuleCodec::parse)), attendees = guests, alarms = alarms, organizer = organizer,
            ),
            "you",
        ).first
        suspend fun allDay(cal: Long, title: String, from: LocalDate, days: Long = 1, rule: String? = null, color: Int? = null) = store.create(
            Item(
                collectionId = cal, uid = "", title = title, color = color,
                start = TimeSpec.AllDay(from), end = TimeSpec.AllDay(from.plusDays(days)),
                rules = listOfNotNull(rule?.let(RRuleCodec::parse)),
            ),
            "you",
        ).first

        val firstOfMonth = today.withDayOfMonth(1)
        val start = firstOfMonth.minusWeeks(2).previousOrSame(DayOfWeek.MONDAY)

        // Every weekday and every week, from a few weeks back.
        event(work, "Team standup", start, 9, 30, 15, "Room 4B", "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR")
        event(fitness, "Gym", start, 7, 0, 60, "Northside Fitness", "FREQ=WEEKLY;BYDAY=MO,WE,FR")
        event(work, "1:1 with Priya", start.plusDays(1), 14, 0, 30, "", "FREQ=WEEKLY;BYDAY=TU")
        event(work, "Design review", start.plusDays(3), 11, 0, 60, "Studio", "FREQ=WEEKLY;BYDAY=TH")
        event(personal, "Piano lesson", start.plusDays(3), 17, 30, 45, "Ms. Okafor's", "FREQ=WEEKLY;BYDAY=TH")
        event(fitness, "Yoga", start.plusDays(5), 10, 0, 60, "Riverside Park", "FREQ=WEEKLY;BYDAY=SA")
        event(family, "Dinner at Mom's", start.plusDays(6), 18, 30, 120, "", "FREQ=WEEKLY;BYDAY=SU")
        event(personal, "Book club", firstOfMonth.firstInMonth(DayOfWeek.WEDNESDAY), 19, 0, 90, "Corner Books", "FREQ=MONTHLY;BYDAY=1WE")
        allDay(personal, "Pay rent", firstOfMonth, rule = "FREQ=MONTHLY;BYMONTHDAY=1")
        allDay(family, "Maya's birthday", monday.plusDays(4), rule = "FREQ=YEARLY")

        // This week, around today.
        event(
            personal, "Lunch with Sam", today, 13, 0, 60, "Café Luna, 14 Harbor St",
            notes = "Try the new terrace. Bring the book Sam lent me.",
            guests = listOf(Attendee("sam@example.com", "Sam Rivera", Partstat.ACCEPTED), Attendee("me@example.com", "Me", Partstat.ACCEPTED, isSelf = true)),
            alarms = listOf(Alarm(minutesBefore = 30)),
        )
        event(work, "Sprint planning", monday, 10, 0, 90, "Room 4B")
        event(personal, "Dentist check-up", monday.plusDays(2), 16, 0, 45, "Elm Street Clinic")
        event(work, "Quarterly review", monday.plusDays(3), 15, 0, 60, "Boardroom")
        event(personal, "Coffee with Alex", monday.plusDays(4), 8, 30, 30, "Bean There")
        event(family, "Soccer practice", monday.plusDays(1), 17, 0, 60, "Lincoln Field")
        event(personal, "Movie night", monday.plusDays(4), 20, 0, 150, "Rialto Cinema")
        event(family, "Farmers market", monday.plusDays(5), 9, 0, 60, "Main Square")
        event(work, "Product demo", monday.plusDays(2), 13, 30, 60, "Zoom")

        // Weeks around it, so the month is full.
        event(personal, "Haircut", monday.minusDays(5), 12, 0, 45, "Fade & Co")
        event(work, "Team offsite", monday.plusDays(9), 9, 0, 480, "Lakeview Lodge")
        event(family, "Parent-teacher meeting", monday.plusDays(8), 16, 30, 30, "Oak Hill School")
        event(personal, "Vet appointment", monday.minusDays(9), 11, 0, 30, "Paws Clinic")
        event(work, "Hiring panel", monday.minusDays(4), 14, 0, 90, "Room 2A")
        event(personal, "Concert", monday.plusDays(12), 20, 0, 180, "The Fillmore")
        allDay(personal, "Lisbon trip", monday.plusDays(15), 4, color = teal)
        allDay(work, "Product launch", monday.plusDays(10))
        allDay(family, "Grandpa visits", monday.minusDays(12), 3)

        // An invitation from someone else, still waiting for an answer.
        prefs[S.myAddresses] = "me@example.com"
        event(
            work, "Roadmap kickoff", monday.plusDays(8), 11, 0, 60, "Room 4B",
            guests = listOf(
                Attendee("jordan@example.com", "Jordan Lee", Partstat.ACCEPTED),
                Attendee("me@example.com", "Me", Partstat.NEEDS_ACTION, isSelf = true),
                Attendee("priya@example.com", "Priya Shah", Partstat.TENTATIVE),
            ),
            organizer = "jordan@example.com",
        )

        // Tasks.
        store.create(Tasks.new(personal, "Renew passport", today.minusDays(2), today = today, priority = 1).copy(color = coral), "you")
        store.create(Tasks.new(personal, "Pay the electricity bill", today, today = today).copy(color = green), "you")
        store.create(Tasks.new(work, "Send the Q3 report", today, LocalTime.of(17, 0), zone, today = today, priority = 1), "you")
        store.create(Tasks.new(personal, "Book the car service", today.plusDays(1), today = today), "you")
        store.create(Tasks.new(family, "Buy a gift for Maya", monday.plusDays(3), today = today), "you")
        store.create(Tasks.new(personal, "Water the plants", today.plusDays(3), today = today), "you")
        store.create(Tasks.new(personal, "Plan the Lisbon trip", null, today = today), "you")
        store.create(Tasks.new(personal, "Call the bank", today.minusDays(1), today = today).copy(completedAt = kotlin.time.Clock.System.now()), "you")

        // Countdowns.
        store.countdowns.save(Countdown(title = "Lisbon trip", target = monday.plusDays(15).atStartOfDay(), color = teal))
        store.countdowns.save(Countdown(title = "Maya's birthday", target = monday.plusDays(4).plusYears(0).atStartOfDay(), color = purple, yearly = true))
        store.countdowns.save(Countdown(title = "Half marathon", target = today.plusDays(47).atTime(LocalTime.of(7, 0)), allDay = false, color = coral))
        store.countdowns.save(Countdown(title = "New Year's Eve", target = LocalDate.of(today.year, 12, 31).atStartOfDay(), color = amber, yearly = true))

        // Habits, with a few weeks of check-ins.
        val habits = store.habits
        val walk = habits.save(Habit(name = "Morning walk", color = green, created = today.minusDays(60)))
        val water = habits.save(Habit(name = "Drink water", color = blue, target = 8, created = today.minusDays(60)))
        val read = habits.save(Habit(name = "Read 20 pages", color = purple, created = today.minusDays(60)))
        val stretch = habits.save(Habit(name = "Stretch", color = coral, schedule = HabitSchedule.PerWeek(3), created = today.minusDays(60)))
        for (d in 0L until 23) habits.set(walk, today.minusDays(d), 1)
        for (d in 1L..14) if (d != 6L) habits.set(water, today.minusDays(d), 8)
        habits.set(water, today, 5)
        for (d in 1L..9) habits.set(read, today.minusDays(d), 1)
        for (d in listOf(1L, 3L, 5L, 8L, 10L, 12L)) habits.set(stretch, today.minusDays(d), 1)
        habits.reload()
    }

    // ---- drawing ----

    private fun idle(ms: Long) {
        val looper = shadowOf(Looper.getMainLooper())
        var left = ms
        while (left > 0) {
            looper.idleFor(Duration.ofMillis(16))
            // Some screens load on Dispatchers.IO: give those threads real time too.
            Thread.sleep(4)
            left -= 16
        }
        looper.idle()
    }

    /** The default look: the theme's own colours, light. */
    private fun look(mode: String = "LIGHT", accent: String = "cobalt", chips: String = "FILLED", today: String = "accent") {
        prefs[S.dynamicColor] = false
        prefs[S.themeMode] = mode
        prefs[S.accent] = accent
        prefs[S.chipStyle] = chips
        prefs[S.todayColor] = today
        prefs[S.corner] = 16
        prefs[S.fontFamily] = "system"
    }

    private fun shot(name: String, view: String = "MONTH", route: String? = null, setup: () -> Unit = {}) {
        look()
        prefs[S.lastView] = view
        setup()
        Wiring.pendingRoute.value = route
        Wiring.pendingOpen.value = null
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        idle(2400)
        captureScreenRoboImage("$OUT/$name.png")
        controller.pause().stop().destroy()
        idle(100)
    }

    @Test fun shots() {
        Locale.setDefault(Locale.US)
        prefs[S.onboarded] = true
        prefs[S.rememberView] = true
        prefs[S.timeFormat] = "12"
        prefs[S.firstDay] = "MONDAY"
        prefs[S.viewsOffered] = listOf("MONTH", "WEEK", "THREE", "DAY", "AGENDA", "YEAR", "DIAL", "SPLIT")
        seed()

        shot("month")
        shot("week", "WEEK")
        shot("three", "THREE")
        shot("agenda", "AGENDA")
        shot("year", "YEAR")
        shot("dial", "DIAL")
        shot("quickadd", route = "quickadd?text=" + android.net.Uri.encode("Lunch with Sam tomorrow at 1 for an hour at Café Luna"))
        shot("tasks", route = "tasks")
        shot("habits", route = "habits")
        shot("countdowns", route = "countdowns")
        shot("insights", route = "insights")
        shot("invites", route = "invites")
        shot("zones", route = "zones") { prefs[S.zonesList] = "Europe/London\nAsia/Tokyo" }
        shot("theme", route = "theme")
        shot("settings", route = "settings")
        shot("month-dark", setup = { look(mode = "DARK", accent = "terracotta", chips = "TINTED") })
        shot("week-dark", "WEEK") { look(mode = "AMOLED", accent = "cobalt", today = "gold") }
        shot("split", "SPLIT")
        shot("planner", route = "planner")

        // Tablets: the same calendar on its side, where the side pane and wider grids show.
        RuntimeEnvironment.setQualifiers(TABLET)
        shot("tab-month")
        shot("tab-week", "WEEK")
        shot("tab-agenda", "SPLIT")
        shot("tab-tasks", route = "tasks")
        shot("tab-habits", route = "habits")
        shot("tab-dark", "WEEK") { look(mode = "DARK", accent = "terracotta", chips = "TINTED") }
    }
}
