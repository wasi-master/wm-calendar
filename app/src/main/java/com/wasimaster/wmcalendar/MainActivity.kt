package com.wasimaster.wmcalendar

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.wasimaster.wmcalendar.reminders.Reminders
import com.wasimaster.wmcalendar.ui.AppRoot
import java.time.LocalDateTime

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) take(intent)
        setContent { AppRoot() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    /** A tapped reminder opens its event. */
    private fun take(intent: Intent?) {
        val id = intent?.getLongExtra(Reminders.EXTRA_OPEN_ITEM, 0L) ?: 0L
        if (id == 0L) return
        val occ = intent?.getStringExtra(Reminders.EXTRA_OPEN_OCC)?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
        Wiring.pendingOpen.value = id to occ
        intent?.removeExtra(Reminders.EXTRA_OPEN_ITEM)
    }
}
