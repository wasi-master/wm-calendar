package com.wasimaster.wmcalendar.smart

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.Invites
import com.wasimaster.wmcalendar.engine.Ripple
import com.wasimaster.wmcalendar.reminders.Reminders
import com.wasimaster.wmcalendar.settings.S
import kotlinx.coroutines.runBlocking
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * "Running late", from a reminder: the event and the person's own back-to-back events after it
 * move later as one change, which the app can undo. When others are invited, an email to them
 * is started for the person to send or not. No window of its own; an activity only because a
 * notification button may open an email app from one.
 */
class LateActivity : Activity() {
    companion object {
        const val EXTRA_MASTER = "master"
        const val EXTRA_OCCURRENCE = "occurrence"
        const val EXTRA_MINUTES = "minutes"
        const val EXTRA_NOTE = "note"
        /** The occurrence's start, epoch milliseconds: what day it is on here. */
        const val EXTRA_START = "start"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val masterId = intent.getLongExtra(EXTRA_MASTER, 0)
        val occurrence = intent.getStringExtra(EXTRA_OCCURRENCE)?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
        val minutes = intent.getIntExtra(EXTRA_MINUTES, 10)
        intent.getStringExtra(EXTRA_NOTE)?.let { NotificationManagerCompat.from(this).cancel(Reminders.requestCode(it)) }
        if (masterId == 0L || occurrence == null) { finish(); return }
        val store = Wiring.store(this)
        val p = Wiring.prefs(this)
        val zone = ZoneId.systemDefault()
        // The occurrence time is the series' own wall time: one moved to another day, or kept in
        // another zone, is on a different day here. Its start says which; the occurrence's own
        // date is the fallback, for a reminder posted before the start was passed along.
        val start = intent.getLongExtra(EXTRA_START, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        var day = emptyList<Instance>()
        var target: Instance? = null
        for (d in listOfNotNull(start, occurrence.toLocalDate()).distinct()) {
            day = store.queryInstances(DayRange.of(d), zone)
            target = day.firstOrNull { it.masterId == masterId && it.key.occurrence == occurrence }
            if (target != null) break
        }
        val mine = store.senderPolicy.mine
        if (target != null) {
            val chain = Ripple.chain(day, target, Duration.ofMinutes(p[S.rippleGap].toLong())) { Ripple.ownAndWritable(it, mine) }
            val moving = (listOf(target).filter { Ripple.ownAndWritable(it, mine) } + chain).map { it.masterId to it.key.occurrence }
            val token = runBlocking {
                store.shiftAll(moving, Duration.ofMinutes(minutes.toLong()), getString(R.string.late_label, minutes, target.title.ifBlank { getString(R.string.no_title) }))
            }
            if (token != null) Toast.makeText(this, token.label, Toast.LENGTH_SHORT).show()
            // Others are expecting the person: start a note to them, which the person sends or drops.
            val item = store.itemNow(target.itemId)
            val others = item?.attendees.orEmpty().filter { !it.isSelf && Invites.norm(it.email) !in mine }.map { it.email }.filter { it.contains('@') }
            if (others.isNotEmpty()) {
                val mail = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
                    .putExtra(Intent.EXTRA_EMAIL, others.toTypedArray())
                    .putExtra(Intent.EXTRA_SUBJECT, getString(R.string.late_mail_subject, target.title))
                    .putExtra(Intent.EXTRA_TEXT, getString(R.string.late_mail_body, minutes, target.title))
                runCatching { startActivity(Intent.createChooser(mail, getString(R.string.late_tell)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
        }
        finish()
    }
}
