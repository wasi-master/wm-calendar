package com.wasimaster.wmcalendar.shared.reminders

import com.wasimaster.wmcalendar.engine.AlertLevel
import com.wasimaster.wmcalendar.engine.DueAlarm
import com.wasimaster.wmcalendar.engine.ReminderPlanner
import com.wasimaster.wmcalendar.engine.ReminderRecord
import com.wasimaster.wmcalendar.engine.Tasks
import com.wasimaster.wmcalendar.engine.platform.ReentrantLock
import com.wasimaster.wmcalendar.engine.platform.withLock
import com.wasimaster.wmcalendar.shared.AppGraph
import com.wasimaster.wmcalendar.shared.Notice
import com.wasimaster.wmcalendar.shared.NoticeAction
import com.wasimaster.wmcalendar.shared.NoticeButton
import com.wasimaster.wmcalendar.shared.Pending
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.smart.Late
import com.wasimaster.wmcalendar.shared.smart.Plans
import com.wasimaster.wmcalendar.shared.ui.common.Fmt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** A test reminder: when it was due, and when it rang (null until it has). */
data class TestResult(val dueAt: Instant, val rangAt: Instant?)

/**
 * The phone's reminder engine (reminders/Reminders.kt) for an app that runs as one process:
 * the same ledger plans and records every reminder, so none rings twice, and instead of the
 * system's alarms a timer in the app's scope rings them while the app is open. On the desktop
 * that is as long as the app runs (in the tray too); in a browser, while a tab with the app is
 * open. A reminder whose moment passed while nothing could ring it (the computer asleep, no tab
 * open) is shown on the next look, marked late, as the phone shows one missed while it was off.
 */
object ReminderService {
    private const val NOTICE = "reminder:"
    private const val TEST_NOTICE = "reminder-test"

    /** How often the timer looks at the ledger; a reminder rings at most this late. */
    private val TICK = 10.seconds

    /** Planned again at least this often, as the phone's six-hourly wake and hourly audit do. */
    private val REPLAN = 1.hours

    private val _lastPlan = MutableStateFlow<Pair<Instant, String>?>(null)

    /** When reminders were last planned, and why: "start", "change", "settings", "timer", "zone". */
    val lastPlan: StateFlow<Pair<Instant, String>?> = _lastPlan.asStateFlow()

    private val _testResult = MutableStateFlow<TestResult?>(null)
    val testResult: StateFlow<TestResult?> = _testResult.asStateFlow()

    private val mutex = Mutex()

    /**
     * What each reminder on screen offers beyond snooze and dismiss (Join, Dial in, Running
     * late), by its key, for when one of those buttons is pressed. Forgotten when answered.
     */
    private val offered = HashMap<String, Pair<DueAlarm, Plans.Extras>>()
    private val offeredLock = ReentrantLock()
    private var timer: Job? = null
    private var waiting = 0

    /** Reminders waiting to ring in this session's timer, as of the last look. */
    fun queued(): Int = waiting

    private fun now(): Instant = Clock.System.now()

    private fun defaultLevel(graph: AppGraph): AlertLevel = runCatching { AlertLevel.valueOf(graph.prefs[S.alertLevel]) }.getOrDefault(AlertLevel.NOTIFY)

    private fun snoozes(graph: AppGraph): List<Int> = listOf(graph.prefs[S.snoozeFirst], graph.prefs[S.snoozeSecond]).distinct()

    /** Starts the timer and answers the notifications' buttons. Called once, by startServices. */
    internal fun start(graph: AppGraph) {
        if (timer != null) return
        // The reminders WM Calendar adds of its own (when to leave, the wake-up), planned with the rest.
        graph.store.ledger.extra = { instances, from, to, zone -> Plans.extra(graph.host.keyValue, graph.prefs, instances, from, to, zone) }
        graph.scope.launch { graph.host.noticeActions.collect { runCatching { answer(graph, it) } } }
        timer = graph.scope.launch {
            rearm(graph, "start")
            var planned = now()
            while (isActive) {
                delay(TICK)
                try {
                    if (now() - planned >= REPLAN) {
                        rearm(graph, "timer")
                        planned = now()
                    } else ring(graph)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // A store busy with another process's write: the next tick tries again.
                }
            }
        }
    }

    /**
     * Plans and records, as the phone's rearm does: the next eight days of alarms go in the
     * ledger, reminders that left the plan go out of it, and anything whose moment passed
     * unrung is shown now, marked late. Safe to call any number of times.
     */
    suspend fun rearm(graph: AppGraph, reason: String) {
        mutex.withLock {
            val ledger = graph.store.ledger
            val now = now()
            val zone = graph.zone.value
            val plan = ledger.plan(now - 2.minutes, now + ReminderPlanner.HORIZON_DAYS.days, zone, defaultLevel(graph))
            ledger.sync(plan, now - 2.minutes)
            for (m in ledger.sweepMissed()) late(graph, m)
            val next = ledger.upcoming(ReminderPlanner.ARM_AT_ONCE)
            ledger.markArmed(next.filter { it.snoozeUntil == null }.map { it.key })
            waiting = next.size
            ledger.prune()
            _lastPlan.value = now to reason
        }
        ring(graph)
    }

    /** Rings whatever is due now; one passed long ago is left to [rearm], which shows it late. */
    private suspend fun ring(graph: AppGraph) {
        val ledger = graph.store.ledger
        val now = now()
        val next = ledger.upcoming(ReminderPlanner.ARM_AT_ONCE)
        waiting = next.size
        if (next.any { (it.snoozeUntil ?: it.fireAt) < now - 2.minutes }) {
            rearm(graph, "late")
            return
        }
        val due = next.filter { (it.snoozeUntil ?: it.fireAt) <= now + 1.seconds }
        if (due.isEmpty()) return
        val zone = graph.zone.value
        // The plan round now, for each one's details: the ledger keeps only its key and title.
        val plan = ledger.plan(now - 1.days, now + 5.minutes, zone, defaultLevel(graph)).associateBy { it.key }
        for (r in due) {
            if (!ledger.claim(r.key)) continue
            show(graph, plan[r.key], r, ledger.level(r.key))
        }
        waiting = ledger.upcoming(ReminderPlanner.ARM_AT_ONCE).size
    }

    /** "14:00 – 15:00 · Room 4", or "All day". */
    private fun times(graph: AppGraph, a: DueAlarm): String {
        if (a.allDay) return "All day"
        val zone = graph.zone.value
        val s = a.start.toLocalDateTime(zone).time
        val e = a.end.toLocalDateTime(zone).time
        return Fmt.time(s) + " – " + Fmt.time(e) + if (a.location.isNotBlank()) " · " + a.location else ""
    }

    private fun show(graph: AppGraph, a: DueAlarm?, r: ReminderRecord, kept: AlertLevel?) {
        val level = a?.level ?: kept ?: defaultLevel(graph)
        if (level == AlertLevel.SILENT) return
        val title = a?.title?.ifBlank { null } ?: r.title.ifBlank { null } ?: "Upcoming event"
        // A leave-by or wake-up reminder is about the event, not one of its own alarms: no Done.
        val own = a != null && !a.key.startsWith(Plans.LEAVE) && !a.key.startsWith(Plans.WAKE)
        val item = if (own && a != null) graph.store.itemNow(a.itemId) else null
        val extras = a?.let { runCatching { Plans.notes(graph.store, graph.prefs, graph.host.keyValue, it, graph.zone.value, now()) }.getOrNull() } ?: Plans.Extras()
        val urgent = level == AlertLevel.ALARM || level == AlertLevel.FULLSCREEN
        val task = item?.isTask == true
        // Three buttons fit in most notifications. A ringing alarm keeps Dismiss, and a task Done.
        val mine = extras.actions.take(if (urgent || task) 1 else 2)
        val buttons = ArrayList<NoticeButton>()
        mine.forEach { buttons += NoticeButton(it.id, it.label) }
        val room = 3 - buttons.size - (if (urgent) 1 else 0) - (if (task) 1 else 0)
        for (m in snoozes(graph).take(room.coerceIn(0, 2))) buttons += NoticeButton("snooze:$m", "Snooze $m min")
        if (task) buttons += NoticeButton("done", "Done")
        if (urgent || buttons.isEmpty()) buttons += NoticeButton("dismiss", "Dismiss")
        if (a != null && mine.isNotEmpty()) offeredLock.withLock { offered[r.key] = a to extras.copy(actions = mine) }
        val body = (listOfNotNull(a?.let { times(graph, it) }) + extras.lines).joinToString("\n")
        graph.host.notify(Notice(id = NOTICE + r.key, title = title, body = body, buttons = buttons, urgent = urgent))
    }

    private fun late(graph: AppGraph, r: ReminderRecord) {
        val at = Fmt.time(r.fireAt.toLocalDateTime(graph.zone.value).time)
        graph.host.notify(Notice(
            id = NOTICE + r.key,
            title = r.title.ifBlank { "Upcoming event" },
            body = "This reminder was due at $at and could not ring then",
            silent = true,
        ))
    }

    /** A notification pressed, or one of its buttons. */
    private suspend fun answer(graph: AppGraph, action: NoticeAction) {
        if (action.noticeId == TEST_NOTICE) {
            if (action.buttonId == null) graph.host.bringToFront()
            return
        }
        if (!action.noticeId.startsWith(NOTICE)) return
        val key = action.noticeId.removePrefix(NOTICE)
        val ledger = graph.store.ledger
        val button = action.buttonId ?: "open"
        val held = offeredLock.withLock { if (button == "open" || button.startsWith("snooze:")) offered[key] else offered.remove(key) }
        when {
            button == "open" -> {
                val now = now()
                val a = ledger.plan(now - 1.days, now + 1.days, graph.zone.value, defaultLevel(graph)).firstOrNull { it.key == key }
                val itemId = a?.itemId ?: ledger.record(key)?.itemId
                if (itemId != null && itemId != 0L) Pending.open.value = itemId to a?.occurrence
                graph.host.cancelNotice(action.noticeId)
                graph.host.bringToFront()
            }
            button.startsWith("snooze:") -> {
                // At least a minute: a zero count would ring again at once.
                val minutes = (button.removePrefix("snooze:").toIntOrNull() ?: 10).coerceAtLeast(1)
                graph.host.cancelNotice(action.noticeId)
                ledger.snooze(key, now() + minutes.minutes, ledger.level(key))
                rearm(graph, "snoozed")
            }
            button == "done" -> {
                graph.host.cancelNotice(action.noticeId)
                ledger.dismiss(key)
                val r = ledger.record(key) ?: return
                val item = graph.store.itemNow(r.itemId) ?: return
                // A changed occurrence of a repeating task belongs to its series.
                val task = item.masterId?.let { graph.store.itemNow(it) } ?: item
                if (task.isTask && !task.isDone) {
                    val undo = graph.store.put(Tasks.complete(task, now()), "Done “${task.title.ifBlank { "task" }}”")
                    graph.say("Done: ${task.title.ifBlank { "task" }}", undo)
                }
            }
            button == "join" || button == "dial" || button == "late" -> {
                graph.host.cancelNotice(action.noticeId)
                ledger.dismiss(key)
                val (a, extras) = held ?: return
                when (val act = extras.actions.firstOrNull { it.id == button }) {
                    is Plans.Action.Join -> graph.host.openUrl(act.url)
                    // Where nothing can dial, the system says so; the number is on the clipboard either way.
                    is Plans.Action.Dial -> { graph.host.copyText(act.tel.removePrefix("tel:")); graph.host.openUrl(act.tel) }
                    is Plans.Action.Late -> {
                        val done = Late.shift(graph.store, graph.prefs, a.masterId, a.occurrence, a.start, act.minutes, graph.zone.value)
                        if (done == null) {
                            graph.say("That event is no longer there")
                        } else {
                            graph.say(done.label ?: "Moved ${act.minutes} min later", done.undo)
                            // Others are expecting the person: a note to them, to send or drop.
                            done.mailto?.let { graph.host.openUrl(it) }
                        }
                    }
                    null -> Unit
                }
            }
            else -> {
                graph.host.cancelNotice(action.noticeId)
                ledger.dismiss(key)
            }
        }
    }

    /** A real reminder through the whole path, ringing in [seconds], to prove notifications get through. */
    fun test(graph: AppGraph, seconds: Int = 30) {
        val due = now() + seconds.seconds
        _testResult.value = TestResult(due, null)
        graph.scope.launch {
            delay(seconds.seconds)
            val rang = now()
            if (_testResult.value?.dueAt == due) _testResult.value = TestResult(due, rang)
            val late = (rang - due).inWholeMilliseconds.coerceAtLeast(0)
            val text = "${late / 1000}.${(late % 1000) / 100}"
            graph.host.notify(Notice(id = TEST_NOTICE, title = "Test reminder", body = "Rang $text s after it was due"))
        }
    }
}
