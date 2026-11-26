package com.wasimaster.wmcalendar.reminders

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.TimeZone
import kotlin.concurrent.thread
import kotlin.time.Duration
import kotlin.time.Clock
import kotlin.time.Instant

/** Rings a reminder, and answers its Snooze and Dismiss. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val app = context.applicationContext
        thread(name = "reminder") {
            try {
                handle(app, intent)
            } catch (_: Throwable) {
                // Uncaught on this thread it would end the process, and the reminder with it:
                // a store that cannot be opened still rings, from what the alarm carried, unless
                // it already rang before the failure.
                if (intent.action == Reminders.ACTION_FIRE) intent.getStringExtra(Reminders.EXTRA_KEY)?.let { key ->
                    runCatching {
                        val shown = app.getSystemService(android.app.NotificationManager::class.java).activeNotifications.any { it.id == Reminders.requestCode(key) }
                        if (!shown) {
                            Reminders.ensureChannels(app)
                            Notifier.show(app, null, key, intent.getStringExtra(Reminders.EXTRA_TITLE), levelHint = Reminders.level(intent.getStringExtra(Reminders.EXTRA_LEVEL)))
                        }
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    private fun handle(context: Context, intent: Intent) {
        val key = intent.getStringExtra(Reminders.EXTRA_KEY)
        val unlocked = context.getSystemService(UserManager::class.java)?.isUserUnlocked != false
        when (intent.action) {
            Reminders.ACTION_FIRE -> {
                if (key == null) return
                if (!unlocked) {
                    // Before unlock: ring from the copy, without the store. The ledger catches up after unlock.
                    Reminders.ensureChannels(context)
                    Notifier.show(context, null, key, intent.getStringExtra(Reminders.EXTRA_TITLE), levelHint = Reminders.level(intent.getStringExtra(Reminders.EXTRA_LEVEL)))
                    Reminders.noteLockedRing(context, key)
                    return
                }
                val store = Reminders.store(context)
                // An alarm set before its reminder moved later (an occurrence dragged, a leave-by time
                // re-planned) past the armed batch still goes off at the old time: it only re-plans.
                val due = store.ledger.record(key)?.let { it.snoozeUntil ?: it.fireAt }
                if (due != null && due.isAfter(Clock.System.now().plusSeconds(60))) {
                    Reminders.rearm(context, "early")
                    return
                }
                if (store.ledger.claim(key)) {
                    val now = Clock.System.now()
                    val zone = TimeZone.currentSystemDefault()
                    val plan = store.ledger.plan(now.minus(Duration.ofDays(1)), now.plus(Duration.ofMinutes(5)), zone, Reminders.config().defaultLevel)
                    // A snooze rung again more than a day after its event's alarm is past the plan's window: the alarm carried its level.
                    Notifier.show(context, plan.firstOrNull { it.key == key }, key, store.ledger.record(key)?.title, levelHint = Reminders.level(intent.getStringExtra(Reminders.EXTRA_LEVEL)) ?: store.ledger.level(key))
                }
                Reminders.rearm(context, "fired")
            }
            Reminders.ACTION_SNOOZE -> {
                if (key == null) return
                // At least a minute: a zero or negative count from a stray intent would ring again at once.
                val minutes = intent.getIntExtra(Reminders.EXTRA_MINUTES, 10).coerceAtLeast(1).toLong()
                NotificationManagerCompat.from(context).cancel(Reminders.requestCode(key))
                answered(context, key)
                if (!unlocked) {
                    // Before unlock the store cannot be opened (it would throw and take the process down).
                    Reminders.snoozeLocked(context, key, intent.getStringExtra(Reminders.EXTRA_TITLE), System.currentTimeMillis() + minutes * 60_000, Reminders.level(intent.getStringExtra(Reminders.EXTRA_LEVEL)))
                    return
                }
                Reminders.store(context).ledger.snooze(key, Clock.System.now().plus(Duration.ofMinutes(minutes)), Reminders.level(intent.getStringExtra(Reminders.EXTRA_LEVEL)))
                Reminders.rearm(context, "snoozed")
            }
            Reminders.ACTION_DISMISS -> {
                if (key == null) return
                NotificationManagerCompat.from(context).cancel(Reminders.requestCode(key))
                answered(context, key)
                // Before unlock it was noted as rung, which is all the ledger needs.
                if (!unlocked) return
                Reminders.store(context).ledger.dismiss(key)
            }
            Reminders.ACTION_WAKE -> Reminders.rearm(context, "wake")
            Reminders.ACTION_TEST -> {
                val due = intent.getLongExtra(Reminders.EXTRA_AT, System.currentTimeMillis())
                // Its result lives in credential storage, which a phone that rebooted meanwhile cannot open yet.
                if (unlocked) Reminders.recordTest(context, due)
                Reminders.ensureChannels(context)
                val late = System.currentTimeMillis() - due
                val n = NotificationCompat.Builder(context, Reminders.CH_REMINDERS)
                    .setSmallIcon(R.drawable.ic_reminder)
                    .setContentTitle(context.getString(R.string.test_title))
                    .setContentText(context.getString(R.string.test_text, (late / 1000.0).let { "%.1f".format(it) }))
                    .setAutoCancel(true)
                    .setContentIntent(Reminders.openApp(context))
                    .build()
                try {
                    NotificationManagerCompat.from(context).notify(7, n)
                } catch (_: SecurityException) {
                    // Notifications not allowed; Reminder Health says so.
                }
            }
        }
    }
}

/** Tells an open alarm screen showing [key] that it was answered, from the notification or the screen itself. */
private fun answered(context: Context, key: String) {
    context.sendBroadcast(Intent(Reminders.ACTION_ANSWERED).setPackage(context.packageName).putExtra(Reminders.EXTRA_KEY, key))
}

/** Re-arms after anything that clears alarms or moves the clock. */
class RearmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val app = context.applicationContext
        thread(name = "rearm") {
            try {
                // A failure here (a store that cannot be opened yet) must not end the process at
                // boot; the hourly audit and the app's start re-arm again.
                runCatching { Reminders.rearm(app, intent.action?.substringAfterLast('.') ?: "broadcast") }
                if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) runCatching { Reminders.scheduleAudit(app) }
            } finally {
                pending.finish()
            }
        }
    }
}
