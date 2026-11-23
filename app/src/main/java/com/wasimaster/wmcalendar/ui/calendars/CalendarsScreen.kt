package com.wasimaster.wmcalendar.ui.calendars

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.editor.EVENT_COLORS
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Add
import com.wasimaster.wmsuite.settings.SettingsGroup
import com.wasimaster.wmsuite.settings.WmRow
import com.wasimaster.wmsuite.settings.WmScreen
import kotlinx.coroutines.launch

/** Calendars: add, rename, recolour, delete (with undo). Anything that can be added can be changed and removed here. */
@Composable
fun CalendarsScreen(onBack: () -> Unit) {
    val host = LocalHost.current
    val scope = rememberCoroutineScope()
    val calendars by host.store.collections.collectAsState()
    val accounts by host.store.accounts.collectAsState()
    var editing by remember { mutableStateOf<Collection?>(null) }
    WmScreen(
        title = stringResource(R.string.calendars), onBack = onBack, route = "calendars",
        fab = {
            FloatingActionButton(onClick = {
                val account = accounts.firstOrNull { it.kind == SourceKind.LOCAL }?.id ?: host.store.localAccount(host.context.getString(R.string.starter_account))
                editing = Collection(accountId = account, source = SourceKind.LOCAL, name = "", color = EVENT_COLORS[calendars.size % EVENT_COLORS.size].first.toInt())
            }) { Icon(Icons.Outlined.Add, stringResource(R.string.add_calendar)) }
        },
    ) {
        for ((accountId, list) in calendars.groupBy { it.accountId }) {
            SettingsGroup(accounts.firstOrNull { it.id == accountId }?.label ?: "") {
                for (c in list) item(key = c.id) {
                    WmRow(
                        title = c.title,
                        subtitle = null,
                        leading = { Box(Modifier.size(20.dp).clip(CircleShape).background(Color(c.shownColor))) },
                        onClick = { editing = c },
                    )
                }
            }
        }
    }
    editing?.let { c -> CalendarDialog(c, canDelete = c.id != 0L && calendars.size > 1, onDone = { next ->
        editing = null
        if (next != null) scope.launch { host.store.saveCollection(next) }
    }, onDelete = {
        editing = null
        scope.launch { host.offerUndo(host.store.deleteCollection(c.id)) }
    }) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CalendarDialog(c: Collection, canDelete: Boolean, onDone: (Collection?) -> Unit, onDelete: () -> Unit) {
    var name by remember { mutableStateOf(c.title) }
    var color by remember { mutableStateOf(c.shownColor) }
    var confirm by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text(stringResource(if (c.id == 0L) R.string.add_calendar else R.string.calendar)) },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.calendar_name)) })
                FlowRow(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((v, _) in EVENT_COLORS) {
                        val on = v.toInt() == color
                        Box(Modifier.size(34.dp).clip(CircleShape).background(Color(v)).then(if (on) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier).clickable { color = v.toInt() })
                    }
                }
                if (canDelete) TextButton(onClick = { confirm = true }, modifier = Modifier.padding(top = 12.dp)) { Text(stringResource(R.string.delete_calendar), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                onDone(if (c.id == 0L) c.copy(name = name.trim(), color = color) else c.copy(nameOverride = name.trim().takeIf { it != c.name }, colorOverride = color.takeIf { it != c.color }))
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text(stringResource(R.string.cancel)) } },
    )
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        text = { Text(stringResource(R.string.delete_calendar_confirm, c.title)) },
        confirmButton = { TextButton(onClick = { confirm = false; onDelete() }) { Text(stringResource(R.string.delete)) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) } },
    )
}
