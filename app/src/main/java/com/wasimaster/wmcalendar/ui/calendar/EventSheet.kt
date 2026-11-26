package com.wasimaster.wmcalendar.ui.calendar

import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.settings.Looks
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.editor.ScopeDialog
import com.wasimaster.wmcalendar.ui.editor.alarmLabel
import com.wasimaster.wmcalendar.ui.editor.describeRules
import com.wasimaster.wmcalendar.ui.editor.timeRange
import com.wasimaster.wmcalendar.ui.kit.LocalMotion
import com.wasimaster.wmcalendar.ui.kit.rememberHaptics
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ContentCopy
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Close
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Delete
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Edit
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Group
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.History
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.HourglassEmpty
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Share
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.LocationOn
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.MoreVert
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Notes
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Notifications
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Repeat
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Schedule
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.SwapHoriz
import com.wasimaster.wmsuite.time.minusDays
import com.wasimaster.wmsuite.time.plusDays
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * An event, to read first: what, when, where, how it repeats, who comes. Edit is one tap away,
 * so a tap on an event never changes anything by accident. Drawn in the app's own tree rather
 * than as a window, so it can grow out of the event it came from.
 */
@Composable
fun EventSheet(
    instance: Instance?,
    onDismiss: () -> Unit,
    onEdit: (Instance) -> Unit,
    onHistory: (String) -> Unit,
    side: Boolean = false,
    /** Where the tap that opened it landed, as a fraction of the screen: the page grows out of there when [source] has nothing. */
    origin: () -> androidx.compose.ui.graphics.TransformOrigin = { androidx.compose.ui.graphics.TransformOrigin.Center },
    /** Where the event is drawn now, in root coordinates: the page grows out of it and shrinks back into it. */
    source: (Instance) -> SheetSource? = { null },
) {
    val motion = LocalMotion.current
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(instance != null, enter = fadeIn(motion.fadeIn()), exit = fadeOut(motion.fadeOut())) {
            // Out of TalkBack's way: an unnamed "double tap to activate" over the whole screen. The page has its own close.
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f)).clearAndSetSemantics { }.clickable(remember { MutableInteractionSource() }, null) { onDismiss() })
        }
        // Holds the last event while the sheet slides away, so its content does not blank out.
        var shown by remember { mutableStateOf<Instance?>(null) }
        // Where it opened from, kept for the close: by then the last tap was on its own close button.
        val openedFrom = remember { arrayOf(androidx.compose.ui.graphics.TransformOrigin.Center) }
        if (instance != null && shown?.key != instance.key) openedFrom[0] = origin()
        if (instance != null) shown = instance
        if (side) AnimatedVisibility(
            // A wide window: the details stand in a pane at the side, the calendar still in view.
            instance != null,
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(420.dp),
            enter = androidx.compose.animation.slideInHorizontally(motion.glide()) { it } + fadeIn(motion.fadeIn()),
            exit = androidx.compose.animation.slideOutHorizontally(motion.glide()) { it } + fadeOut(motion.fadeOut()),
        ) {
            androidx.compose.material3.Surface(Modifier.fillMaxHeight(), color = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 2.dp) {
                Box(Modifier.verticalScroll(rememberScrollState())) { shown?.let { SheetBody(it, onDismiss, onEdit, onHistory) } }
            }
        } else ContainerTransform(instance, shown, { shown = null }, source, { openedFrom[0] }) { i ->
            SheetBody(i, onDismiss, onEdit, onHistory)
        }
    }
    if (instance != null) BackHandler { onDismiss() }
}

/** Where an event sits on screen, in root coordinates, and how it is drawn there. */
class SheetSource(val rect: androidx.compose.ui.geometry.Rect, val fill: Color, val corner: Float)

/**
 * Google Calendar's container transform: the event's own box, in its own colour, grows to fill the
 * screen while the page fades up inside it; closing, the page shrinks back into the event, which
 * takes its colour again as it lands. The page is laid out once at full size and only moved and
 * clipped, so nothing reflows and every frame is a redraw of one layer.
 */
@Composable
private fun ContainerTransform(
    instance: Instance?,
    shown: Instance?,
    onGone: () -> Unit,
    source: (Instance) -> SheetSource?,
    origin: () -> androidx.compose.ui.graphics.TransformOrigin,
    content: @Composable (Instance) -> Unit,
) {
    val motion = LocalMotion.current
    val grow = remember { Animatable(0f) }
    val from = remember { arrayOfNulls<SheetSource>(1) }
    val at = remember { arrayOf(androidx.compose.ui.geometry.Offset.Zero) }
    val gone by androidx.compose.runtime.rememberUpdatedState(onGone)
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
    Box(
        Modifier.fillMaxSize()
            .onGloballyPositioned { at[0] = it.positionInRoot() }
            .graphicsLayer {
                val t = grow.value
                val full = androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height)
                val o = origin()
                val box = from[0]?.rect?.translate(-at[0])
                    ?: androidx.compose.ui.geometry.Rect(androidx.compose.ui.geometry.Offset(size.width * o.pivotFractionX, size.height * o.pivotFractionY), 0f)
                val r = androidx.compose.ui.geometry.lerp(box, full, t)
                val corner = (from[0]?.corner ?: 12.dp.toPx()) * (1f - t)
                translationX = r.left
                translationY = r.top
                clip = true
                shape = object : androidx.compose.ui.graphics.Shape {
                    override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: androidx.compose.ui.unit.Density) =
                        androidx.compose.ui.graphics.Outline.Rounded(androidx.compose.ui.geometry.RoundRect(0f, 0f, r.width, r.height, androidx.compose.ui.geometry.CornerRadius(corner)))
                }
            }
            .drawWithContent {
                val t = grow.value
                // The box is the event, in its colour, until the page has room to show.
                val wash = 1f - ((t - 0.3f) / 0.4f).coerceIn(0f, 1f)
                // The page under it is solid the whole way: never the calendar showing through.
                if (t < 1f) drawRect(pageColor)
                if (wash < 1f) drawContent()
                if (wash > 0f) drawRect(fill.copy(alpha = wash), blendMode = androidx.compose.ui.graphics.BlendMode.SrcOver)
            },
    ) {
        Box(Modifier.align(Alignment.BottomCenter).graphicsLayer { alpha = ((grow.value - 0.5f) / 0.4f).coerceIn(0f, 1f) }) { content(s) }
    }
}

@Composable
private fun SheetBody(i: Instance, onDismiss: () -> Unit, onEdit: (Instance) -> Unit, onHistory: (String) -> Unit, cover: Boolean = false) {
    val host = LocalHost.current
    val context = LocalContext.current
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
    var taskSheet by rememberSaveable { mutableStateOf(false) }
    var removing by remember(i.key) { mutableStateOf(false) }
    val use24 = Looks.use24h(context, host.prefs)
    val color = Color(i.color)

    LaunchedEffect(i.key) { drag.snapTo(0f) }
    // The event's colour over the page while it grows, fading to show what it holds.
    val wash = remember(i.key) { Animatable(if (cover && !motion.still) 1f else 0f) }
    LaunchedEffect(i.key) { wash.animateTo(0f, motion.enter(300, 70)) }
    // The details arrive one row after another once the page has grown: read in draw by each row.
    val reveal = remember(i.key) { Animatable(if (motion.still) 1f else 0f) }
    LaunchedEffect(i.key) { reveal.animateTo(1f, motion.tween(420, 150)) }

    fun delete(scope_: EditScope) {
        // A second tap before the sheet closes would delete an event that is already gone, and the store throws for that.
        if (removing) return
        removing = true
        scope.launch {
            val r = runCatching { host.store.delete(i.masterId, i.key.occurrence, scope_) }
            r.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
            onDismiss()
            // Refused (a read-only calendar, a full disk): said, so the closing sheet is not read as done.
            val token = r.getOrElse { host.say(it.message ?: it.javaClass.simpleName); return@launch }
            haptics.confirm()
            host.offerUndo(token)
        }
    }

    Surface(
        // The whole screen, as Google Calendar's event page is: it is what the event grew into.
        Modifier.fillMaxWidth().widthIn(max = 640.dp).fillMaxHeight()
            .drawWithContent {
                drawContent()
                // Read here, in draw, so the wash fading costs no recomposition.
                if (wash.value > 0f) drawRoundRect(color.copy(alpha = wash.value), cornerRadius = androidx.compose.ui.geometry.CornerRadius(28.dp.toPx()))
            }
            .offset { IntOffset(0, drag.value.roundToInt()) }
            .draggable(
                rememberDraggableState { d -> scope.launch { drag.snapTo((drag.value + d).coerceAtLeast(0f)) } },
                Orientation.Vertical,
                onDragStopped = { v ->
                    if (drag.value > with(density) { 120.dp.toPx() } || v > 2400f) onDismiss() else drag.animateTo(0f, motion.glide())
                },
            ),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        // In a layer, so the colour wash fading over it redraws the wash and not every line under it.
        Column(Modifier.graphicsLayer().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState())) {
            // Close on the left; edit, delete and more on the right, as Google Calendar lays out an event.
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, stringResource(R.string.close)) }
                Spacer(Modifier.weight(1f))
                if (!i.readOnly) {
                    IconButton(onClick = { if (i.isTask) taskSheet = true else onEdit(i) }) { Icon(Icons.Outlined.Edit, stringResource(R.string.edit)) }
                    IconButton(onClick = {
                        when {
                            i.recurring -> deleting = true
                            host.prefs[S.confirmDelete] -> confirm = true
                            else -> delete(EditScope.ALL)
                        }
                    }) { Icon(Icons.Outlined.Delete, stringResource(R.string.delete)) }
                }
                Box {
                    IconButton(onClick = { more = true }) { Icon(Icons.Outlined.MoreVert, stringResource(R.string.more)) }
                    DropdownMenu(more, onDismissRequest = { more = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.duplicate)) }, leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) }, onClick = {
                            more = false
                            // A copy of a holiday or a subscribed event goes into a calendar that can take it, not back into the read-only one.
                            val here = coll == null || (!coll.readOnly && coll.holdsEvents)
                            val into = if (here) null
                                else calendars.filter { !it.readOnly && it.holdsEvents }.let { w -> w.firstOrNull { it.id.toString() == host.prefs[S.defaultCalendar] } ?: w.firstOrNull() }
                            // Through change(): a refused write is said rather than ending the app.
                            if (here || into != null) host.change { host.store.duplicate(i.masterId, into?.id).second.also { haptics.confirm() } }
                        })
                        if (!i.readOnly) DropdownMenuItem(text = { Text(stringResource(R.string.move_to_calendar)) }, leadingIcon = { Icon(Icons.Outlined.SwapHoriz, null) }, onClick = {
                            more = false
                            moveMenu = true
                        })
                        DropdownMenuItem(text = { Text(stringResource(R.string.share_event)) }, leadingIcon = { Icon(Icons.Outlined.Share, null) }, onClick = {
                            more = false
                            val summary = (i.title.ifBlank { context.getString(R.string.no_title) }) + "\n" + timeRange(i, use24) + (if (i.location.isNotBlank()) "\n" + i.location else "")
                            scope.launch { com.wasimaster.wmcalendar.ui.files.Files.shareSeries(context, host.store, i.masterId, summary) }
                        })
                        DropdownMenuItem(text = { Text(stringResource(R.string.countdown_to_this)) }, leadingIcon = { Icon(Icons.Outlined.HourglassEmpty, null) }, onClick = {
                            more = false
                            val m = master
                            val countdown = com.wasimaster.wmcalendar.engine.Countdown(
                                title = i.title.ifBlank { context.getString(R.string.no_title) }, target = i.startLocal, allDay = i.allDay, color = i.color,
                                icon = i.icon, yearly = m?.rules?.firstOrNull()?.freq == com.wasimaster.wmsuite.calendar.Freq.YEARLY, itemUid = m?.uid,
                            )
                            // A database write: off the main thread, and on the app's scope so closing the sheet does not cut it short.
                            host.scope.launch {
                                val saved = runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { host.store.countdowns.save(countdown) } }.isSuccess
                                if (!saved) return@launch
                                com.wasimaster.wmcalendar.widgets.WidgetClock.refresh(context)
                                host.say(context.getString(R.string.countdown_added))
                            }
                        })
                        DropdownMenuItem(text = { Text(stringResource(R.string.history)) }, leadingIcon = { Icon(Icons.Outlined.History, null) }, onClick = {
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
                    Text(
                        (i.icon?.let { "$it " } ?: "") + i.title.ifBlank { stringResource(R.string.no_title) },
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    Text(whenLine(i, host.today, use24), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                    // The day's weather, where the forecast reaches.
                    val wx = com.wasimaster.wmcalendar.weather.Weather.days.collectAsState().value[i.startDay]
                    if (host.prefs[S.weather] && wx != null) {
                        val f = host.prefs[S.weatherUnit] == "F"
                        Text(
                            wx.icon + " " + com.wasimaster.wmcalendar.weather.Weather.temp(wx.max, f) + " / " + com.wasimaster.wmcalendar.weather.Weather.temp(wx.min, f) +
                                (wx.rain?.takeIf { it >= 10 }?.let { " · " + stringResource(R.string.weather_rain, it) } ?: ""),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            var row = 0
            fun next() = Modifier.revealRow(reveal, row++)
            master?.takeIf { it.isRecurring }?.let { m -> Line(Icons.Outlined.Repeat, describeRules(context, m), modifier = next()) }
            Box(next()) { ZoneLine(i, item) }
            item?.location?.takeIf { it.isNotBlank() }?.let { Line(Icons.Outlined.LocationOn, it, modifier = next()) }
            Box(next()) { MeetingButtons(item) }
            item?.alarms?.takeIf { it.isNotEmpty() }?.let { a -> Line(Icons.Outlined.Notifications, a.joinToString("\n") { alarmLabel(context, it.minutesBefore, i.allDay) }, modifier = next()) }
            // Which calendar, after the reminders, where Google Calendar puts it.
            coll?.let { Line(Icons.Outlined.Schedule, it.title, dot = Color(it.shownColor), modifier = next()) }
            item?.attendees?.takeIf { it.isNotEmpty() }?.let { a -> Line(Icons.Outlined.Group, a.joinToString("\n") { it.label }, modifier = next()) }
            item?.description?.takeIf { it.isNotBlank() }?.let { Line(Icons.Outlined.Notes, it, modifier = next()) }
            Box(next()) { com.wasimaster.wmcalendar.ui.invites.InviteBlock(i, master) }
            Box(next()) { SeriesHints(i, master, onDone = onDismiss) }
            if (i.readOnly) Text(stringResource(R.string.read_only), Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            if (i.isTask && !i.readOnly) master?.let { m ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    com.wasimaster.wmcalendar.ui.tasks.TaskCheck(m.isDone, color, { com.wasimaster.wmcalendar.ui.tasks.toggleTask(host, m); onDismiss() })
                    Text(stringResource(if (m.isDone) R.string.task_is_done else R.string.task_mark_done), style = MaterialTheme.typography.bodyLarge)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (taskSheet) com.wasimaster.wmcalendar.ui.tasks.TaskSheet(com.wasimaster.wmcalendar.ui.tasks.TaskTarget.Edit(i.masterId), onDismiss = { taskSheet = false; onDismiss() }, onOpenSubtask = {})
    if (deleting) {
        ScopeDialog(i.masterId, i.key.occurrence, edited = null, deleting = true, onPick = { s -> deleting = false; delete(s) }, onCancel = { deleting = false })
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.delete)) },
            text = { Text(i.title) },
            confirmButton = { TextButton(onClick = { confirm = false; delete(EditScope.ALL) }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) } },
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
@Composable
private fun whenLine(i: Instance, today: kotlinx.datetime.LocalDate, use24: Boolean): String {
    val near = when (i.startDay) {
        today -> stringResource(R.string.today)
        today.plusDays(1) -> stringResource(R.string.tomorrow)
        today.minusDays(1) -> stringResource(R.string.yesterday)
        else -> null
    }
    if (near == null || i.endDay != i.startDay) return timeRange(i, use24)
    if (i.allDay) return near + " · " + stringResource(R.string.all_day)
    return near + " · " + com.wasimaster.wmcalendar.ui.grids.clock(i.startLocal.hour * 60 + i.startLocal.minute, use24) + " – " + com.wasimaster.wmcalendar.ui.grids.clock(i.endLocal.hour * 60 + i.endLocal.minute, use24)
}

/** Row [n] of the details, rising and fading in its turn as [reveal] runs from 0 to 1. Read in draw only. */
private fun Modifier.revealRow(reveal: Animatable<Float, *>, n: Int): Modifier = graphicsLayer {
    val v = reveal.value
    if (v >= 1f) return@graphicsLayer
    val k = ((v - n * 0.08f) / 0.45f).coerceIn(0f, 1f)
    val e = androidx.compose.animation.core.FastOutSlowInEasing.transform(k)
    alpha = e
    translationY = (1f - e) * 14.dp.toPx()
}
