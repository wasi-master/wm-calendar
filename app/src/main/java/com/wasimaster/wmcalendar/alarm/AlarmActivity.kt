package com.wasimaster.wmcalendar.alarm

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.text.format.DateUtils
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.wasimaster.wmcalendar.MainActivity
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.engine.AlertLevel
import com.wasimaster.wmcalendar.reminders.Reminders
import kotlinx.coroutines.delay
import com.wasimaster.wmcalendar.reminders.R as RR

/**
 * A full-screen reminder over the lock screen: the one reminder, its time and place, Snooze,
 * Dismiss, and Open, which asks for the unlock first. It shows only what its intent carries
 * and reads no storage, so it works before the first unlock and shows nothing else of the
 * calendar. Snooze and Dismiss go through the reminder receiver, as the notification's do.
 */
class AlarmActivity : ComponentActivity() {
    private var shown by mutableStateOf<AlarmShown?>(null)
    private var locked by mutableStateOf(true)

    private val answered = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // Snoozed or dismissed from the notification: this screen has nothing left to show.
            if (intent.getStringExtra(Reminders.EXTRA_KEY) == shown?.key) finish()
        }
    }

    private val present = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            locked = keyguardLocked()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        showOverLock()
        val s = AlarmShown.from(intent)
        // Recreated after its reminder was answered (or its process ended): nothing is ringing any more.
        if (s == null || (savedInstanceState != null && !ringing(s.key))) { finish(); return }
        shown = s
        locked = keyguardLocked()
        ContextCompat.registerReceiver(this, answered, IntentFilter(Reminders.ACTION_ANSWERED), ContextCompat.RECEIVER_NOT_EXPORTED)
        ContextCompat.registerReceiver(this, present, IntentFilter(Intent.ACTION_USER_PRESENT), ContextCompat.RECEIVER_NOT_EXPORTED)
        setContent {
            MaterialTheme(colorScheme = if (Build.VERSION.SDK_INT >= 31) dynamicDarkColorScheme(this) else darkColorScheme()) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    shown?.let { Screen(it) }
                }
            }
        }
    }

    /** A second reminder ringing while this one shows takes the screen. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        AlarmShown.from(intent)?.let { setIntent(intent); shown = it }
    }

    override fun onResume() {
        super.onResume()
        locked = keyguardLocked()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(answered) }
        runCatching { unregisterReceiver(present) }
        super.onDestroy()
    }

    private fun showOverLock() {
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun keyguardLocked() = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false

    private fun ringing(key: String) = runCatching {
        getSystemService(NotificationManager::class.java).activeNotifications.any { it.id == Reminders.requestCode(key) }
    }.getOrDefault(true)

    private fun snooze(s: AlarmShown, minutes: Int) {
        Reminders.answer(this, s.key, Reminders.ACTION_SNOOZE, minutes, s.title, s.level)
        finish()
    }

    private fun dismiss(s: AlarmShown) {
        Reminders.answer(this, s.key, Reminders.ACTION_DISMISS)
        finish()
    }

    /** The event, in the app, once the phone is unlocked: the app is never opened over the lock screen. */
    private fun open(s: AlarmShown) {
        val km = getSystemService(KeyguardManager::class.java)
        if (km == null || !km.isKeyguardLocked) { openNow(s); return }
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = openNow(s)
        })
    }

    private fun openNow(s: AlarmShown) {
        // As a tap on the notification: the ringing stops, and the reminder counts as rung.
        NotificationManagerCompat.from(this).cancel(Reminders.requestCode(s.key))
        val open = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (s.item != 0L) open.putExtra(Reminders.EXTRA_OPEN_ITEM, s.item).putExtra(Reminders.EXTRA_OPEN_OCC, s.occurrence)
        runCatching { startActivity(open) }
        finish()
    }

    @Composable
    private fun Screen(s: AlarmShown) {
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(Unit) {
            while (true) {
                delay(60_000 - System.currentTimeMillis() % 60_000 + 200)
                now = System.currentTimeMillis()
            }
        }
        val generic = stringResource(RR.string.reminder_generic)
        val v = s.visible(!locked)
        val start = s.start
        val whenText = when {
            !v.showTimes || start == null -> null
            s.allDay -> stringResource(RR.string.all_day_label)
            else -> DateUtils.formatDateRange(this, start, s.end ?: start, DateUtils.FORMAT_SHOW_TIME)
        }
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 28.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(1f))
            Text(DateUtils.formatDateTime(this@AlarmActivity, now, DateUtils.FORMAT_SHOW_TIME), style = MaterialTheme.typography.displayLarge)
            Spacer(Modifier.height(24.dp))
            Text(v.title ?: generic, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
            whenText?.let { Text(it, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            v.place?.let { Text(it, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            Spacer(Modifier.weight(1f))
            if (s.snoozes.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (m in s.snoozes) FilledTonalButton({ snooze(s, m) }, Modifier.weight(1f)) { Text(stringResource(RR.string.snooze_n, m)) }
            }
            Button({ dismiss(s) }, Modifier.fillMaxWidth().padding(top = 12.dp)) { Text(stringResource(RR.string.dismiss)) }
            OutlinedButton({ open(s) }, Modifier.fillMaxWidth().padding(top = 12.dp)) { Text(stringResource(R.string.alarm_open)) }
        }
    }
}

/** What the alarm screen shows of one reminder, read from its intent and from nothing else. */
data class AlarmShown(
    val key: String,
    val title: String?,
    val start: Long?,
    val end: Long?,
    val allDay: Boolean,
    val place: String?,
    val snoozes: List<Int>,
    /** Whether the settings let the title, time and place show over the lock screen. */
    val details: Boolean,
    val level: AlertLevel?,
    val item: Long,
    val occurrence: String?,
) {
    /** What may show now: everything once unlocked or when the settings allow it; else only that a reminder is due. */
    data class Visible(val title: String?, val place: String?, val showTimes: Boolean)

    fun visible(unlocked: Boolean): Visible =
        if (details || unlocked) Visible(title?.ifBlank { null }, place?.ifBlank { null }, true) else Visible(null, null, false)

    companion object {
        fun from(intent: Intent?): AlarmShown? = runCatching {
            val i = intent ?: return null
            val key = i.getStringExtra(Reminders.EXTRA_KEY)?.takeIf { it.isNotEmpty() } ?: return null
            AlarmShown(
                key = key,
                title = i.getStringExtra(Reminders.EXTRA_TITLE),
                start = i.getLongExtra(Reminders.EXTRA_START, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE },
                end = i.getLongExtra(Reminders.EXTRA_END, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE },
                allDay = i.getBooleanExtra(Reminders.EXTRA_ALL_DAY, false),
                place = i.getStringExtra(Reminders.EXTRA_PLACE),
                // Two at most fit beside each other, as on the notification.
                snoozes = i.getIntArrayExtra(Reminders.EXTRA_SNOOZES)?.filter { it > 0 }?.distinct()?.take(2).orEmpty(),
                details = i.getBooleanExtra(Reminders.EXTRA_DETAILS, false),
                level = i.getStringExtra(Reminders.EXTRA_LEVEL)?.let { n -> AlertLevel.entries.firstOrNull { it.name == n } },
                item = i.getLongExtra(Reminders.EXTRA_OPEN_ITEM, 0L),
                occurrence = i.getStringExtra(Reminders.EXTRA_OPEN_OCC),
            )
        }.getOrNull()
    }
}
