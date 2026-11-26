package com.wasimaster.wmcalendar.shared.ui.places

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.LocalHost
import com.wasimaster.wmcalendar.shared.LocalNavigator
import com.wasimaster.wmcalendar.shared.smart.urlEncode
import com.wasimaster.wmcalendar.shared.ui.editor.Group
import com.wasimaster.wmcalendar.shared.ui.editor.GroupScreen
import com.wasimaster.wmcalendar.shared.ui.editor.Line
import com.wasimaster.wmcalendar.shared.ui.editor.plural
import com.wasimaster.wmcalendar.shared.ui.editor.rememberNow
import com.wasimaster.wmcalendar.shared.ui.editor.rememberZone
import com.wasimaster.wmcalendar.shared.ui.editor.shortDate
import com.wasimaster.wmcalendar.shared.ui.insights.openInCalendar
import com.wasimaster.wmsuite.time.minusDays
import com.wasimaster.wmsuite.time.plusDays
import kotlinx.coroutines.withContext

/**
 * The places events are at, most visited first, each opening on a map in the browser. A map
 * of its own would mean shipping a map library and a tile service; the web has both.
 */
@Composable
fun PlacesScreen(onBack: () -> Unit) {
    val graph = LocalGraph.current
    val host = LocalHost.current
    val nav = LocalNavigator.current
    val zone = rememberZone()
    val today = rememberNow().date
    val changes by graph.store.changes.collectAsState()
    val places by produceState(emptyList<Pair<String, List<Instance>>>(), changes, zone, today) {
        value = withContext(IoDispatcher) {
            graph.store.queryInstances(DayRange(today.minusDays(90), today.plusDays(180)), zone)
                .filter { it.location.isNotBlank() }
                .groupBy { it.location.trim() }
                .entries.sortedByDescending { it.value.size }
                .map { it.key to it.value }
        }
    }
    GroupScreen(title = "Places", onBack = onBack) {
        Group(info = "Where events are, from three months back to six ahead. Click a place to open it on a map in your browser.") {
            if (places.isEmpty()) Line(title = "No event has a place yet")
            for ((place, list) in places) {
                val next = list.firstOrNull { it.startDay >= today }
                Line(
                    title = place,
                    subtitle = "${list.size} ${plural(list.size, "event", "events")}" + (next?.let { "\nNext: ${it.title}, ${shortDate(it.startDay)}" } ?: ""),
                    onClick = { host.openUrl("https://www.openstreetmap.org/search?query=" + urlEncode(place)) },
                    trailing = if (next != null) ({ TextButton(onClick = { openInCalendar(next) { nav.home() } }) { Text("Open") } }) else null,
                )
            }
        }
    }
}
