package com.wasimaster.wmcalendar.ui.editor

import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.selection.selectable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.engine.EditPreview
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.kit.LocalMotion
import kotlinx.datetime.LocalDateTime

/**
 * This one, this and following, or all: each option says how many occurrences it touches and
 * what happens to the ones already changed on their own, so nobody finds out afterwards.
 */
@Composable
fun ScopeDialog(masterId: Long, occurrence: LocalDateTime, edited: Item?, deleting: Boolean, onPick: (EditScope) -> Unit, onCancel: () -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    val motion = LocalMotion.current
    var pick by remember { mutableStateOf(EditScope.THIS) }
    val previews by produceState<Map<EditScope, EditPreview>>(emptyMap(), masterId, occurrence, edited) {
        // The store throws when the event has gone meanwhile (a sync removed it): show no counts rather than crash.
        value = EditScope.entries.mapNotNull { s ->
            runCatching {
                if (deleting || edited == null) host.store.previewDelete(masterId, occurrence, s) else host.store.previewEdit(masterId, occurrence, edited, s)
            }.getOrNull()?.let { s to it }
        }.toMap()
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(if (deleting) R.string.scope_delete_title else R.string.scope_title)) },
        text = {
            Column {
                for (s in EditScope.entries) {
                    val label = when (s) {
                        EditScope.THIS -> R.string.scope_this
                        EditScope.FOLLOWING -> R.string.scope_following
                        EditScope.ALL -> R.string.scope_all
                    }
                    Row(
                        // One radio button for TalkBack, named by its words and counts.
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).selectable(pick == s, role = androidx.compose.ui.semantics.Role.RadioButton) { pick = s }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = pick == s, onClick = null, modifier = Modifier.minimumInteractiveComponentSize())
                        Column(Modifier.padding(start = 4.dp)) {
                            Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
                            val p = previews[s]
                            AnimatedContent(
                                targetState = p?.let { summary(context, it) } ?: "…",
                                transitionSpec = { (slideInVertically(motion.glide()) { it / 2 } + fadeIn()) togetherWith (slideOutVertically(motion.glide()) { -it / 2 } + fadeOut()) },
                                label = "count",
                            ) { t -> Text(t, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(pick) }) { Text(stringResource(if (deleting) R.string.delete else R.string.save)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
    )
}

private fun summary(context: android.content.Context, p: EditPreview): String {
    val count = when (val n = p.affected) {
        null -> context.getString(R.string.scope_count_endless)
        1 -> context.getString(R.string.scope_count_one)
        else -> context.getString(R.string.scope_count, n)
    }
    val extra = listOfNotNull(
        p.overridesKept.takeIf { it > 0 }?.let { context.getString(R.string.scope_kept, it) },
        p.overridesLost.takeIf { it > 0 }?.let { context.getString(R.string.scope_lost, it) },
    )
    return (listOf(count) + extra).joinToString(" · ")
}
