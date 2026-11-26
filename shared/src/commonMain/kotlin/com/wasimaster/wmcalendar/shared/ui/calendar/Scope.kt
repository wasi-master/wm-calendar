package com.wasimaster.wmcalendar.shared.ui.calendar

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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.engine.EditPreview
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Item
import kotlinx.datetime.LocalDateTime

/**
 * Which occurrences of a repeating event a change or a delete is for: this one, this and the
 * ones after it, or all of them, each with how many it touches. The calendar's own small chooser,
 * for a drag or a delete from its details; the editor has its own.
 */
@Composable
internal fun ScopeChooser(masterId: Long, occurrence: LocalDateTime, edited: Item?, deleting: Boolean, onPick: (EditScope) -> Unit, onCancel: () -> Unit) {
    val host = rememberCal()
    var pick by remember { mutableStateOf(EditScope.THIS) }
    val previews by produceState<Map<EditScope, EditPreview>>(emptyMap(), masterId, occurrence, edited) {
        // The store throws when the event has gone meanwhile (a sync removed it): no counts then, rather than a crash.
        value = EditScope.entries.mapNotNull { s ->
            runCatching {
                if (deleting || edited == null) host.store.previewDelete(masterId, occurrence, s) else host.store.previewEdit(masterId, occurrence, edited, s)
            }.getOrNull()?.let { s to it }
        }.toMap()
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(if (deleting) "Delete a repeating event" else "Change a repeating event") },
        text = {
            Column {
                for (s in EditScope.entries) {
                    val label = when (s) {
                        EditScope.THIS -> "This event"
                        EditScope.FOLLOWING -> "This and following events"
                        EditScope.ALL -> "All events"
                    }
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).selectable(pick == s, role = Role.RadioButton) { pick = s }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = pick == s, onClick = null, modifier = Modifier.minimumInteractiveComponentSize())
                        Column(Modifier.padding(start = 4.dp)) {
                            Text(label, style = MaterialTheme.typography.bodyLarge)
                            Text(previews[s]?.let { count(it) } ?: "…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(pick) }) { Text(if (deleting) "Delete" else "Save") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

/** "3 occurrences", "Every occurrence, with no end". */
private fun count(p: EditPreview): String {
    val n = p.affected
    val count = when {
        n == null -> "Every occurrence, with no end"
        n == 1 -> "1 occurrence"
        else -> "$n occurrences"
    }
    val extra = listOfNotNull(
        p.overridesKept.takeIf { it > 0 }?.let { "$it changed on their own keep their changes" },
        p.overridesLost.takeIf { it > 0 }?.let { "$it changed on their own lose their changes" },
    )
    return (listOf(count) + extra).joinToString(" · ")
}
