package com.wasimaster.wmcalendar.bridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.settings.Looks
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.kit.CalendarTheme
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.SecureRandom

/**
 * A Tasker (Locale plugin) action, "Add to WM Calendar": the text is read as quick add reads it,
 * so "Gym tomorrow 7am for an hour" or "%evtitle %evdate" from a Tasker variable both work.
 */
object TaskerPlugin {
    const val EXTRA_BUNDLE = "com.twofortyfouram.locale.intent.extra.BUNDLE"
    const val EXTRA_BLURB = "com.twofortyfouram.locale.intent.extra.BLURB"
    const val FIRE = "com.twofortyfouram.locale.intent.action.FIRE_SETTING"
    const val KEY_TEXT = "wmcalendar.text"
    const val KEY_TASK = "wmcalendar.task"
    const val KEY_TOKEN = "wmcalendar.token"

    /**
     * The secret every saved action carries. Any app can send the fire broadcast; only one
     * holding a bundle made here, through Tasker's own screen, can add anything.
     */
    fun token(context: Context): String {
        val p = Wiring.prefs(context)
        return p[S.taskerToken].ifEmpty {
            ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }.also { p[S.taskerToken] = it }
        }
    }

    /** Apps known to host Locale plugins. Any other caller may be an app fishing for the token. */
    val HOSTS = setOf(
        "net.dinglisch.android.taskerm", "net.dinglisch.android.tasker", "net.dinglisch.android.taskercupcake",
        "com.twofortyfouram.locale", "com.twofortyfouram.locale.x", "com.arlosoft.macrodroid", "com.llamalab.automate",
        "ch.gridvision.ppam.androidautomagic", "ch.gridvision.ppam.androidautomagiclite",
    )

    fun knownHost(pkg: String?) = pkg != null && pkg in HOSTS

    /** "Tasker · net.dinglisch.android.taskerm": the app the edit screen will hand the action to; null when none will get it. */
    @Suppress("DEPRECATION")
    fun callerLabel(context: Context, pkg: String?): String? {
        pkg ?: return null
        val name = runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrNull()?.takeIf { it.isNotBlank() && it != pkg }
        return if (name != null) "$name · $pkg" else pkg
    }
}

/** Where Tasker sends the person to set the action up. */
class TaskerEditActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Drawn edge to edge on every version, as Android 15+ does anyway, with the content kept
        // clear of the bars, a cutout and the keyboard by safeDrawingPadding below.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Any app can open this screen for a result, and Save hands that app the token, which
        // adds events whenever it likes. So the screen says which app is asking (Tasker, MacroDroid,
        // or something else), and a window drawn over it cannot steer the tap on Save.
        window.decorView.filterTouchesWhenObscured = true
        val caller = TaskerPlugin.callerLabel(this, callingPackage)
        val known = TaskerPlugin.knownHost(callingPackage)
        // Extras from an app that cannot be unparcelled would throw and close the screen.
        val old = runCatching { intent.getBundleExtra(TaskerPlugin.EXTRA_BUNDLE)?.also { it.getString(TaskerPlugin.KEY_TEXT) } }.getOrNull()
        val p = Wiring.prefs(this)
        setContent {
            CalendarTheme(Looks.look(p)) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    var text by remember { mutableStateOf(old?.getString(TaskerPlugin.KEY_TEXT).orEmpty()) }
                    var task by remember { mutableStateOf(old?.getBoolean(TaskerPlugin.KEY_TASK) == true) }
                    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp)) {
                        Text(stringResource(R.string.tasker_title), style = MaterialTheme.typography.headlineSmall)
                        if (caller != null) Text(caller, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        if (!known) Text(stringResource(R.string.tasker_unknown_caller), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                        Text(stringResource(R.string.tasker_info), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium)
                        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().padding(top = 16.dp), label = { Text(stringResource(R.string.tasker_text)) }, placeholder = { Text(stringResource(R.string.quick_hint)) })
                        Row(Modifier.padding(top = 8.dp)) {
                            TextButton(onClick = { task = !task }) { Text(stringResource(if (task) R.string.tasker_as_task else R.string.tasker_as_event)) }
                        }
                        Row(Modifier.padding(top = 16.dp)) {
                            TextButton(onClick = { setResult(RESULT_CANCELED); finish() }) { Text(stringResource(R.string.cancel)) }
                            Button(enabled = text.isNotBlank(), onClick = {
                                val bundle = Bundle().apply {
                                    putString(TaskerPlugin.KEY_TEXT, text.trim())
                                    putBoolean(TaskerPlugin.KEY_TASK, task)
                                    putString(TaskerPlugin.KEY_TOKEN, TaskerPlugin.token(this@TaskerEditActivity))
                                }
                                setResult(RESULT_OK, Intent().putExtra(TaskerPlugin.EXTRA_BUNDLE, bundle).putExtra(TaskerPlugin.EXTRA_BLURB, text.trim()))
                                finish()
                            }) { Text(stringResource(R.string.save)) }
                        }
                    }
                }
            }
        }
    }
}

/** Runs a saved action: adds the event or task to the default calendar. */
class TaskerFireReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TaskerPlugin.FIRE) return
        // Any app can send this; extras it cannot unparcel throw, which would crash the app.
        val b = runCatching { intent.getBundleExtra(TaskerPlugin.EXTRA_BUNDLE)?.also { it.getString(TaskerPlugin.KEY_TOKEN) } }.getOrNull() ?: return
        if (b.getString(TaskerPlugin.KEY_TOKEN) != TaskerPlugin.token(context)) return
        val text = b.getString(TaskerPlugin.KEY_TEXT)?.takeIf { it.isNotBlank() } ?: return
        val pending = goAsync()
        Thread {
            runCatching {
                val store = Wiring.store(context)
                val draft = buildJsonObject { put("text", text); put("task", b.getBoolean(TaskerPlugin.KEY_TASK)) }.toString()
                val item = CalendarWire.draft(draft, store, Wiring.prefs(context))
                runBlocking { store.create(item, "tasker") }
            }
            pending.finish()
        }.start()
    }
}
