package com.wasimaster.wmcalendar.shared.ui.editor

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.engine.EditPreview
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.shared.LocalGraph
import kotlinx.datetime.LocalDateTime

/**
 * This one, this and following, or all: each option says how many occurrences it touches and
 * what happens to the ones already changed on their own, so nobody finds out afterwards.
 * [edited] is the changed copy for an edit; with [deleting] (or no copy) the counts are a delete's.
 * Up and down move between the options, Enter takes the one picked.
 */
@Composable
fun ScopeDialog(masterId: Long, occurrence: LocalDateTime, edited: Item?, deleting: Boolean, onPick: (EditScope) -> Unit, onCancel: () -> Unit) {
    val graph = LocalGraph.current
    var pick by remember { mutableStateOf(EditScope.THIS) }
    val previews by produceState<Map<EditScope, EditPreview>>(emptyMap(), masterId, occurrence, edited) {
        // The store throws when the event has gone meanwhile (a sync removed it): show no counts rather than crash.
        value = EditScope.entries.mapNotNull { s ->
            runCatching {
                if (deleting || edited == null) graph.store.previewDelete(masterId, occurrence, s) else graph.store.previewEdit(masterId, occurrence, edited, s)
            }.getOrNull()?.let { s to it }
        }.toMap()
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(if (deleting) "Delete a repeating event" else "Change a repeating event") },
        text = {
            Column(
                Modifier.onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (e.key) {
                        Key.Enter, Key.NumPadEnter -> { onPick(pick); true }
                        Key.DirectionDown -> { pick = EditScope.entries[(pick.ordinal + 1).coerceAtMost(EditScope.entries.lastIndex)]; true }
                        Key.DirectionUp -> { pick = EditScope.entries[(pick.ordinal - 1).coerceAtLeast(0)]; true }
                        else -> false
                    }
                },
            ) {
                for (s in EditScope.entries) {
                    val label = when (s) {
                        EditScope.THIS -> "This event"
                        EditScope.FOLLOWING -> "This and following events"
                        EditScope.ALL -> "All events"
                    }
                    Row(
                        // One radio button for a screen reader, named by its words and counts.
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).selectable(pick == s, role = Role.RadioButton) { pick = s }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = pick == s, onClick = null, modifier = Modifier.minimumInteractiveComponentSize())
                        Column(Modifier.padding(start = 4.dp)) {
                            Text(label, style = MaterialTheme.typography.bodyLarge)
                            AnimatedContent(
                                targetState = previews[s]?.let(::summary) ?: "…",
                                transitionSpec = { (slideInVertically(tween(220)) { it / 2 } + fadeIn()) togetherWith (slideOutVertically(tween(220)) { -it / 2 } + fadeOut()) },
                                label = "count",
                            ) { t -> Text(t, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(pick) }) { Text(if (deleting) "Delete" else "Save") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

private fun summary(p: EditPreview): String {
    val count = when (val n = p.affected) {
        null -> "Every occurrence, with no end"
        1 -> "1 occurrence"
        else -> "$n occurrences"
    }
    val extra = listOfNotNull(
        p.overridesKept.takeIf { it > 0 }?.let { "$it changed on their own keep their changes" },
        p.overridesLost.takeIf { it > 0 }?.let { "$it changed on their own lose their changes" },
    )
    return (listOf(count) + extra).joinToString(" · ")
}
