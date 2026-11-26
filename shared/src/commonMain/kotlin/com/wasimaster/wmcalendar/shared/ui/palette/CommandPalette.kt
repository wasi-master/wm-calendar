package com.wasimaster.wmcalendar.shared.ui.palette

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

/** One line of the command palette: what it says, the key that does the same, and what it does. */
data class Command(val label: String, val hint: String? = null, val run: () -> Unit)

/**
 * Type to find anything to do: views, screens, settings pages, calendars to show or hide, a
 * date to jump to, or an event to add. The arrow keys move, Enter runs, Esc closes.
 */
@Composable
fun CommandPalette(commands: (String) -> List<Command>, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var at by remember { mutableIntStateOf(0) }
    val list = remember(query) { commands(query) }
    if (at >= list.size) at = (list.size - 1).coerceAtLeast(0)
    val focus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    LaunchedEffect(at) { if (list.isNotEmpty()) listState.animateScrollToItem(at) }
    fun run(i: Int) {
        list.getOrNull(i)?.let {
            onDismiss()
            it.run()
        }
    }
    Dialog(onDismissRequest = onDismiss) {
        // Asked from inside the dialog, once its field is there: from outside it can run first and fail.
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.widthIn(max = 560.dp)) {
            Column(Modifier.padding(12.dp)) {
                OutlinedTextField(
                    query, { query = it; at = 0 },
                    Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (e.key) {
                            Key.DirectionDown -> { at = (at + 1).coerceAtMost(list.size - 1).coerceAtLeast(0); true }
                            Key.DirectionUp -> { at = (at - 1).coerceAtLeast(0); true }
                            Key.Enter, Key.NumPadEnter -> { run(at); true }
                            Key.Escape -> { onDismiss(); true }
                            else -> false
                        }
                    },
                    singleLine = true,
                    placeholder = { Text("Type a command, a date or an event") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { run(at) }),
                )
                LazyColumn(Modifier.heightIn(max = 420.dp).padding(top = 8.dp), state = listState) {
                    itemsIndexed(list) { i, c ->
                        Row(
                            Modifier.fillMaxWidth()
                                .background(if (i == at) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.medium)
                                .clickable { run(i) }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(c.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            c.hint?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
            }
        }
    }
}
