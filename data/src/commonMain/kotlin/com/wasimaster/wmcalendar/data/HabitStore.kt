package com.wasimaster.wmcalendar.data

import com.wasimaster.wmcalendar.engine.Countdown
import com.wasimaster.wmcalendar.engine.Habit
import com.wasimaster.wmcalendar.engine.HabitSchedule
import com.wasimaster.wmcalendar.engine.platform.ReentrantLock
import com.wasimaster.wmcalendar.engine.platform.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/** Habits and their check-ins. Each write hands back what undoes it. */
class HabitStore(private val sql: Sql) {
    private val _habits = MutableStateFlow<List<Habit>>(emptyList())
    val habits: StateFlow<List<Habit>> = _habits.asStateFlow()

    /** Every check-in, by habit and day. Small: one row per habit per day it was done. */
    private val _log = MutableStateFlow<Map<Long, Map<LocalDate, Int>>>(emptyMap())
    val log: StateFlow<Map<Long, Map<LocalDate, Int>>> = _log.asStateFlow()

    /** Held by [reload] and [set], one at a time. */
    private val lock = ReentrantLock()

    init { reload() }

    /** Synchronized with [set]: a reload that read before a tap and landed after it lost the tap. */
    fun reload() = lock.withLock {
        _habits.value = sql.query("SELECT id, name, icon, color, schedule, target, remind_at, archived, ord, created FROM habit ORDER BY archived, ord, id") {
            Habit(
                id = it.long(0), name = it.string(1).orEmpty(), icon = it.string(2), color = it.int(3), schedule = HabitSchedule.decode(it.string(4).orEmpty()),
                target = it.int(5), remindAt = it.string(6)?.let { t -> LocalTime.parse(t) }, archived = it.bool(7), order = it.int(8), created = LocalDate.parse(it.string(9)!!),
            )
        }
        val m = HashMap<Long, HashMap<LocalDate, Int>>()
        sql.query("SELECT habit_id, day, count FROM habit_log") { Triple(it.long(0), LocalDate.parse(it.string(1)!!), it.int(2)) }
            .forEach { (h, d, c) -> m.getOrPut(h) { HashMap() }[d] = c }
        _log.value = m
    }

    fun save(h: Habit): Long {
        val id = if (h.id == 0L) {
            val ord = (sql.long("SELECT MAX(ord) FROM habit") ?: 0) + 1
            sql.insert(
                "INSERT INTO habit(name, icon, color, schedule, target, remind_at, archived, ord, created) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?)",
                h.name, h.icon, h.color, h.schedule.encode(), h.target, h.remindAt?.toString(), h.archived, ord, h.created.toString(),
            )
        } else {
            sql.exec(
                "UPDATE habit SET name = ?, icon = ?, color = ?, schedule = ?, target = ?, remind_at = ?, archived = ?, ord = ?, created = ? WHERE id = ?",
                h.name, h.icon, h.color, h.schedule.encode(), h.target, h.remindAt?.toString(), h.archived, h.order, h.created.toString(), h.id,
            )
            h.id
        }
        reload()
        return id
    }

    /** Deletes [id] and its check-ins; the returned block puts both back. */
    fun delete(id: Long): () -> Unit {
        val h = _habits.value.firstOrNull { it.id == id } ?: return {}
        val log = _log.value[id].orEmpty()
        sql.transaction {
            sql.exec("DELETE FROM habit_log WHERE habit_id = ?", id)
            sql.exec("DELETE FROM habit WHERE id = ?", id)
        }
        reload()
        return {
            sql.transaction {
                sql.insert(
                    "INSERT INTO habit(id, name, icon, color, schedule, target, remind_at, archived, ord, created) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    h.id, h.name, h.icon, h.color, h.schedule.encode(), h.target, h.remindAt?.toString(), h.archived, h.order, h.created.toString(),
                )
                log.forEach { (d, c) -> sql.exec("INSERT INTO habit_log(habit_id, day, count) VALUES(?, ?, ?)", id, d.toString(), c) }
            }
            reload()
        }
    }

    /** Sets [habit]'s count on [day]; returns the count it had. Synchronized: two taps at once (a widget and the app) each kept only their own. */
    fun set(habit: Long, day: LocalDate, count: Int): Int = lock.withLock {
        val before = _log.value[habit]?.get(day) ?: 0
        if (count <= 0) sql.exec("DELETE FROM habit_log WHERE habit_id = ? AND day = ?", habit, day.toString())
        else sql.exec("INSERT OR REPLACE INTO habit_log(habit_id, day, count) VALUES(?, ?, ?)", habit, day.toString(), count)
        // Only this habit's days change: re-reading years of every habit's check-ins made each tap slower.
        val days = _log.value[habit].orEmpty().toMutableMap()
        if (count <= 0) days.remove(day) else days[day] = count
        // As [reload] reads it: a habit with no check-ins has no entry.
        _log.value = if (days.isEmpty()) _log.value - habit else _log.value + (habit to days)
        before
    }

    fun move(ids: List<Long>) {
        sql.transaction { ids.forEachIndexed { i, id -> sql.exec("UPDATE habit SET ord = ? WHERE id = ?", i, id) } }
        reload()
    }
}

/** Countdowns to dates. */
class CountdownStore(private val sql: Sql) {
    private val _all = MutableStateFlow<List<Countdown>>(emptyList())
    val all: StateFlow<List<Countdown>> = _all.asStateFlow()

    init { reload() }

    fun reload() {
        _all.value = sql.query("SELECT id, title, target, all_day, color, icon, yearly, item_uid, ord, on_widget FROM countdown ORDER BY ord, id") {
            Countdown(it.long(0), it.string(1).orEmpty(), LocalDateTime.parse(it.string(2)!!), it.bool(3), it.int(4), it.string(5), it.bool(6), it.string(7), it.int(8), it.bool(9))
        }
    }

    fun save(c: Countdown): Long {
        val id = if (c.id == 0L) sql.insert(
            "INSERT INTO countdown(title, target, all_day, color, icon, yearly, item_uid, ord, on_widget) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?)",
            c.title, c.target.toString(), c.allDay, c.color, c.icon, c.yearly, c.itemUid, (sql.long("SELECT MAX(ord) FROM countdown") ?: 0) + 1, c.showOnWidget,
        ) else {
            sql.exec(
                "UPDATE countdown SET title = ?, target = ?, all_day = ?, color = ?, icon = ?, yearly = ?, item_uid = ?, ord = ?, on_widget = ? WHERE id = ?",
                c.title, c.target.toString(), c.allDay, c.color, c.icon, c.yearly, c.itemUid, c.order, c.showOnWidget, c.id,
            )
            c.id
        }
        reload()
        return id
    }

    fun delete(id: Long): () -> Unit {
        val c = _all.value.firstOrNull { it.id == id } ?: return {}
        sql.exec("DELETE FROM countdown WHERE id = ?", id)
        reload()
        return {
            sql.insert(
                "INSERT INTO countdown(id, title, target, all_day, color, icon, yearly, item_uid, ord, on_widget) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                c.id, c.title, c.target.toString(), c.allDay, c.color, c.icon, c.yearly, c.itemUid, c.order, c.showOnWidget,
            )
            reload()
        }
    }
}
