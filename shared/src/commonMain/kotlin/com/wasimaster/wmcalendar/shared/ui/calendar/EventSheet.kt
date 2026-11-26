package com.wasimaster.wmcalendar.shared.ui.calendar

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.engine.Countdown
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.Tasks
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.shared.LocalHost
import com.wasimaster.wmcalendar.shared.Looks
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.ui.common.words
import com.wasimaster.wmcalendar.shared.ui.grids.clock
import com.wasimaster.wmcalendar.shared.ui.kit.LocalMotion
import com.wasimaster.wmcalendar.shared.ui.kit.rememberHaptics
import com.wasimaster.wmcalendar.shared.weather.Weather
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Close
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ContentCopy
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Delete
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Edit
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Group
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.History
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.HourglassEmpty
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.LocationOn
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.MoreVert
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Notes
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Notifications
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Repeat
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Schedule
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Share
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.SwapHoriz
import com.wasimaster.wmsuite.calendar.Freq
import com.wasimaster.wmsuite.time.minusDays
import com.wasimaster.wmsuite.time.plusDays
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlin.math.roundToInt
import kotlin.time.Clock

/**
 * An event, to read first: what, when, where, how it repeats, who comes. Edit is one click away,
 * so a click on an event never changes anything by accident. Drawn in the app's own tree rather
 * than as a window, so it can grow out of the event it came from. Esc closes it.
 */
@Composable
internal fun EventSheet(
    instance: Instance?,
    onDismiss: () -> Unit,
    onEdit: (Instance) -> Unit,
    onHistory: (String) -> Unit,
    side: Boolean = false,
    /** Where the press that opened it landed, as a fraction of the screen: the page grows out of there when [source] has nothing. */
    origin: () -> TransformOrigin = { TransformOrigin.Center },
    /** Where the event is drawn now, in root coordinates: the page grows out of it and shrinks back into it. */
    source: (Instance) -> SheetSource? = { null },
) {
    val motion = LocalMotion.current
    val focus = remember { FocusRequester() }
    Box(
        Modifier.fillMaxSize().then(
            if (instance == null) Modifier else Modifier
                .onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) { onDismiss(); true } else false }
                .focusRequester(focus).focusable(),
        ),
    ) {
        if (instance != null) LaunchedEffect(instance.key) { runCatching { focus.requestFocus() } }
        if (!side) AnimatedVisibility(instance != null, enter = fadeIn(motion.fadeIn()), exit = fadeOut(motion.fadeOut())) {
            // Out of a screen reader's way: an unnamed button over the whole screen. The page has its own close.
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f)).clearAndSetSemantics { }.clickable(remember { MutableInteractionSource() }, null) { onDismiss() })
        }
        // Holds the last event while the sheet goes away, so its content does not blank out.
        var shown by remember { mutableStateOf<Instance?>(null) }
        // Where it opened from, kept for the close: by then the last press was on its own close button.
        val openedFrom = remember { arrayOf(TransformOrigin.Center) }
        if (instance != null && shown?.key != instance.key) openedFrom[0] = origin()
        if (instance != null) shown = instance
        if (side) AnimatedVisibility(
            // A wide window: the details stand in a pane at the side, the calendar still in view.
            instance != null,
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(420.dp),
            enter = slideInHorizontally(motion.glide()) { it } + fadeIn(motion.fadeIn()),
            exit = slideOutHorizontally(motion.glide()) { it } + fadeOut(motion.fadeOut()),
        ) {
            Surface(Modifier.fillMaxHeight(), color = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 2.dp, shadowElevation = 8.dp) {
                shown?.let { SheetBody(it, onDismiss, onEdit, onHistory, pane = true) }
            }
        } else ContainerTransform(instance, shown, { shown = null }, source, { openedFrom[0] }) { i ->
            SheetBody(i, onDismiss, onEdit, onHistory, pane = false)
        }
    }
}

/** Where an event sits on screen, in root coordinates, and how it is drawn there. */
internal class SheetSource(val rect: Rect, val fill: Color, val corner: Float)

/**
 * Google Calendar's container transform: the event's own box, in its own colour, grows into the
 * page while the page fades up inside it; closing, the page shrinks back into the event, which
 * takes its colour again as it lands. The page is laid out once at full size and only moved and
 * clipped, so nothing reflows and every frame is a redraw of one layer.
 */
@Composable
private fun ContainerTransform(
    instance: Instance?,
    shown: Instance?,
    onGone: () -> Unit,
    source: (Instance) -> SheetSource?,
    origin: () -> TransformOrigin,
    content: @Composable (Instance) -> Unit,
) {
    val motion = LocalMotion.current
    val grow = remember { Animatable(0f) }
    val from = remember { arrayOfNulls<SheetSource>(1) }
    val at = remember { arrayOf(Offset.Zero) }
    val gone by rememberUpdatedState(onGone)
    val key = instance?.key
    LaunchedEffect(key) {
        if (instance != null) {
            from[0] = source(instance)
            grow.snapTo(0f)
            grow.animateTo(1f, motion.emphasized(380))
        } else if (shown != null) {
            // Back to wherever the event is now: it may have scrolled, or been moved by the page.
            source(shown)?.let { from[0] = it }
            grow.animateTo(0f, motion.emphasized(320))
            gone()
        }
    }
    val s = shown ?: return
    val fill = from[0]?.fill ?: Color(s.color)
    val pageColor = MaterialTheme.colorScheme.surfaceContainerLow
    // On a big screen the page is a card in the middle rather than the whole window.
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            Modifier.widthIn(max = 640.dp).fillMaxSize().padding(vertical = 0.dp)
                .onGloballyPositioned { at[0] = it.positionInRoot() }
                .graphicsLayer {
                    val t = grow.value
                    val full = Rect(0f, 0f, size.width, size.height)
                    val o = origin()
                    val box = from[0]?.rect?.translate(-at[0])
                        ?: Rect(Offset(size.width * o.pivotFractionX, size.height * o.pivotFractionY), 0f)
                    val r = lerp(box, full, t)
                    val corner = (from[0]?.corner ?: 12.dp.toPx()) * (1f - t)
                    translationX = r.left
                    translationY = r.top
                    clip = true
                    shape = object : Shape {
                        override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: LayoutDirection, density: Density) =
                            Outline.Rounded(RoundRect(0f, 0f, r.width, r.height, androidx.compose.ui.geometry.CornerRadius(corner)))
                    }
                }
                .drawWithContent {
                    val t = grow.value
                    // The box is the event, in its colour, until the page has room to show.
                    val wash = 1f - ((t - 0.3f) / 0.4f).coerceIn(0f, 1f)
                    // The page under it is solid the whole way: never the calendar showing through.
                    if (t < 1f) drawRect(pageColor)
                    if (wash < 1f) drawContent()
                    if (wash > 0f) drawRect(fill.copy(alpha = wash), blendMode = BlendMode.SrcOver)
                },
        ) {
            Box(Modifier.align(Alignment.BottomCenter).graphicsLayer { alpha = ((grow.value - 0.5f) / 0.4f).coerceIn(0f, 1f) }) { content(s) }
        }
    }
}

@Composable
private fun SheetBody(i: Instance, onDismiss: () -> Unit, onEdit: (Instance) -> Unit, onHistory: (String) -> Unit, pane: Boolean) {
    val host = rememberCal()
    val platform = LocalHost.current
    val motion = LocalMotion.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val calendars by host.store.collections.collectAsState()
    val coll = calendars.firstOrNull { it.id == i.collectionId }
    // Read off the main thread; another event shown in the same sheet clears the last one's details first,
    // rather than showing its place, notes and guests under the new title until the read is done.
    val changed = host.store.changes.collectAsState().value
    val item by produceState<Item?>(null, i.itemId, changed) {
        if (value?.id != i.itemId) value = null
        value = host.store.item(i.itemId)
    }
    val master by produceState<Item?>(null, i.masterId, changed) {
        if (value?.id != i.masterId) value = null
        value = host.store.item(i.masterId)
    }
    val drag = remember { Animatable(0f) }
    var deleting by remember { mutableStateOf(false) }
    var moveMenu by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var removing by remember(i.key) { mutableStateOf(false) }
    val use24 = Looks.use24h(host.prefs)
    val color = Color(i.color)

    LaunchedEffect(i.key) { drag.snapTo(0f) }
    // The details arrive one row after another once the page has grown: read in draw by each row.
    val reveal = remember(i.key) { Animatable(if (motion.still) 1f else 0f) }
    LaunchedEffect(i.key) { reveal.animateTo(1f, motion.tween(420, 150)) }

    fun delete(scope_: EditScope) {
        // A second press before the sheet closes would delete an event that is already gone, and the store throws for that.
        if (removing) return
        removing = true
        scope.launch {
            val token = try {
                host.store.delete(i.masterId, i.key.occurrence, scope_)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onDismiss()
                // Refused (a read-only calendar, a full disk): said, so the closing sheet is not read as done.
                host.say(e.words())
                return@launch
            }
            onDismiss()
            haptics.confirm()
            host.offerUndo(token)
        }
    }

    fun toggleDone(m: Item) {
        val next = if (m.isDone) Tasks.reopen(m) else Tasks.complete(m, Clock.System.now())
        val label = when {
            m.isDone -> "“${m.title}” not done"
            next.isDone -> "“${m.title}” done"
            else -> "“${m.title}” done; it comes back next time"
        }
        host.change { host.store.put(next, label) }
    }

    Surface(
        // The whole page, as Google Calendar's event page is: it is what the event grew into.
        Modifier.fillMaxWidth().fillMaxHeight()
            .offset { IntOffset(0, drag.value.roundToInt()) }
            .then(
                // Pulled down to close on a touch screen; a pane at the side stays where it is.
                if (pane) Modifier else Modifier.draggable(
                    rememberDraggableState { d -> scope.launch { drag.snapTo((drag.value + d).coerceAtLeast(0f)) } },
                    Orientation.Vertical,
                    onDragStopped = { v ->
                        if (drag.value > with(density) { 120.dp.toPx() } || v > 2400f) onDismiss() else drag.animateTo(0f, motion.glide())
                    },
                ),
            ),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.graphicsLayer().verticalScroll(rememberScrollState())) {
            // Close on the left; edit, delete and more on the right, as Google Calendar lays out an event.
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "Close") }
                Spacer(Modifier.weight(1f))
                if (!i.readOnly) {
                    IconButton(onClick = { onEdit(i) }) { Icon(Icons.Outlined.Edit, "Edit") }
                    IconButton(onClick = {
                        when {
                            i.recurring -> deleting = true
                            host.prefs[S.confirmDelete] -> confirm = true
                            else -> delete(EditScope.ALL)
                        }
                    }) { Icon(Icons.Outlined.Delete, "Delete") }
                }
                Box {
                    IconButton(onClick = { more = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                    DropdownMenu(more, onDismissRequest = { more = false }) {
                        DropdownMenuItem(text = { Text("Duplicate") }, leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) }, onClick = {
                            more = false
                            // A copy of a holiday or a subscribed event goes into a calendar that can take it, not back into the read-only one.
                            val here = coll == null || (!coll.readOnly && coll.holdsEvents)
                            val into = if (here) null
                            else calendars.filter { !it.readOnly && it.holdsEvents }.let { w -> w.firstOrNull { it.id.toString() == host.prefs[S.defaultCalendar] } ?: w.firstOrNull() }
                            if (here || into != null) host.change { host.store.duplicate(i.masterId, into?.id).second.also { haptics.confirm() } }
                        })
                        if (!i.readOnly) DropdownMenuItem(text = { Text("Move to calendar") }, leadingIcon = { Icon(Icons.Outlined.SwapHoriz, null) }, onClick = {
                            more = false
                            moveMenu = true
                        })
                        DropdownMenuItem(text = { Text("Copy as text") }, leadingIcon = { Icon(Icons.Outlined.Share, null) }, onClick = {
                            more = false
                            val summary = i.title.ifBlank { "(No title)" } + "\n" + timeRange(i, use24) + (if (i.location.isNotBlank()) "\n" + i.location else "")
                            platform.copyText(summary)
                            host.say("Copied")
                        })
                        DropdownMenuItem(text = { Text("Count down to this") }, leadingIcon = { Icon(Icons.Outlined.HourglassEmpty, null) }, onClick = {
                            more = false
                            val m = master
                            val countdown = Countdown(
                                title = i.title.ifBlank { "(No title)" }, target = i.startLocal, allDay = i.allDay, color = i.color,
                                icon = i.icon, yearly = m?.rules?.firstOrNull()?.freq == Freq.YEARLY, itemUid = m?.uid,
                            )
                            // A database write: off the main thread, and on the app's scope so closing the sheet does not cut it short.
                            host.scope.launch {
                                val saved = runCatching { withContext(IoDispatcher) { host.store.countdowns.save(countdown) } }.isSuccess
                                if (saved) host.say("Countdown added")
                            }
                        })
                        DropdownMenuItem(text = { Text("History") }, leadingIcon = { Icon(Icons.Outlined.History, null) }, onClick = {
                            more = false
                            master?.uid?.let(onHistory)
                        })
                    }
                    DropdownMenu(moveMenu, onDismissRequest = { moveMenu = false }) {
                        for (c in calendars.filter { !it.readOnly && it.id != i.collectionId && it.holdsEvents }) {
                            DropdownMenuItem(text = { Text(c.title) }, leadingIcon = { Box(Modifier.size(12.dp).clip(CircleShape).background(Color(c.shownColor))) }, onClick = {
                                moveMenu = false
                                host.change { host.store.move(i.masterId, c.id) }
                            })
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 4.dp), verticalAlignment = Alignment.Top) {
                Box(Modifier.padding(top = 9.dp).size(18.dp).clip(RoundedCornerShape(5.dp)).background(color))
                Column(Modifier.weight(1f).padding(start = 18.dp)) {
                    Text((i.icon?.let { "$it " } ?: "") + i.title.ifBlank { "(No title)" }, style = MaterialTheme.typography.headlineMedium)
                    Text(whenLine(i, host.today, use24), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                    // The day's weather, where the forecast reaches.
                    val wx = Weather.days.collectAsState().value[i.startDay]
                    if (host.prefs[S.weather] && wx != null) {
                        val f = host.prefs[S.weatherUnit] == "F"
                        Text(
                            wx.icon + " " + Weather.temp(wx.max, f) + " / " + Weather.temp(wx.min, f) + (wx.rain?.takeIf { it >= 10 }?.let { " · $it% rain" } ?: ""),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            var row = 0
            fun next() = Modifier.revealRow(reveal, row++)
            master?.takeIf { it.isRecurring }?.let { m -> Line(Icons.Outlined.Repeat, describeRules(m, host.zone), modifier = next()) }
            Box(next()) { ZoneLine(i, item) }
            item?.location?.takeIf { it.isNotBlank() }?.let { Line(Icons.Outlined.LocationOn, it, modifier = next()) }
            Box(next()) { MeetingButtons(item) }
            item?.alarms?.takeIf { it.isNotEmpty() }?.let { a -> Line(Icons.Outlined.Notifications, a.joinToString("\n") { alarmLabel(it.minutesBefore, i.allDay, use24) }, modifier = next()) }
            // Which calendar, after the reminders, where Google Calendar puts it.
            coll?.let { Line(Icons.Outlined.Schedule, it.title, dot = Color(it.shownColor), modifier = next()) }
            item?.attendees?.takeIf { it.isNotEmpty() }?.let { a -> Line(Icons.Outlined.Group, a.joinToString("\n") { it.label }, modifier = next()) }
            item?.description?.takeIf { it.isNotBlank() }?.let { Line(Icons.Outlined.Notes, it, modifier = next()) }
            Box(next()) { InviteBlock(i, master) }
            Box(next()) { SeriesHints(i, master, onDone = onDismiss) }
            if (i.readOnly) Text("This calendar is read-only.", Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            if (i.isTask && !i.readOnly) master?.let { m ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).clickable { toggleDone(m); onDismiss() }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(m.isDone, onCheckedChange = null, colors = CheckboxDefaults.colors(checkedColor = color, uncheckedColor = color), modifier = Modifier.padding(12.dp))
                    Text(if (m.isDone) "Done" else "Mark as done", style = MaterialTheme.typography.bodyLarge)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (deleting) {
        ScopeChooser(i.masterId, i.key.occurrence, edited = null, deleting = true, onPick = { s -> deleting = false; delete(s) }, onCancel = { deleting = false })
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Delete") },
            text = { Text(i.title) },
            confirmButton = { TextButton(onClick = { confirm = false; delete(EditScope.ALL) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Line(icon: ImageVector, text: String, dot: Color? = null, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.Top) {
        if (dot != null) Box(Modifier.padding(top = 4.dp, start = 3.dp, end = 3.dp).size(14.dp).clip(CircleShape).background(dot))
        else Icon(icon, null, Modifier.size(20.dp).graphicsLayer { alpha = 0.8f }, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, Modifier.padding(start = 16.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

/** "Tomorrow · 10:00 AM – 10:00 PM": the day in words when it is near, as Google Calendar says it. */
private fun whenLine(i: Instance, today: LocalDate, use24: Boolean): String {
    val near = when (i.startDay) {
        today -> "Today"
        today.plusDays(1) -> "Tomorrow"
        today.minusDays(1) -> "Yesterday"
        else -> null
    }
    if (near == null || i.endDay != i.startDay) return timeRange(i, use24)
    if (i.allDay) return "$near · All day"
    return near + " · " + clock(i.startLocal.hour * 60 + i.startLocal.minute, use24) + " – " + clock(i.endLocal.hour * 60 + i.endLocal.minute, use24)
}

/** Row [n] of the details, rising and fading in its turn as [reveal] runs from 0 to 1. Read in draw only. */
private fun Modifier.revealRow(reveal: Animatable<Float, *>, n: Int): Modifier = graphicsLayer {
    val v = reveal.value
    if (v >= 1f) return@graphicsLayer
    val k = ((v - n * 0.08f) / 0.45f).coerceIn(0f, 1f)
    val e = FastOutSlowInEasing.transform(k)
    alpha = e
    translationY = (1f - e) * 14.dp.toPx()
}
