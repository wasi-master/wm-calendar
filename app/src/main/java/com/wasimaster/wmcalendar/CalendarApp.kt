package com.wasimaster.wmcalendar

import android.app.Application
import android.content.Context
import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.platform.CalendarDb
import com.wasimaster.wmcalendar.prefs.PrefStore
import com.wasimaster.wmcalendar.settings.S
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** The process: one store, one settings store, made on first use. No DI, as in the other WM apps. */
class CalendarApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        scope.launch(Dispatchers.IO) {
            Wiring.store(this@CalendarApp).ensureStarterCalendar(getString(R.string.starter_account), getString(R.string.starter_calendar), 0xFF1E5BC6.toInt())
        }
    }
}

object Wiring {
    @Volatile private var prefs: PrefStore? = null

    fun store(context: Context): CalendarStore = CalendarDb.store(context)

    fun prefs(context: Context): PrefStore = prefs ?: synchronized(this) {
        prefs ?: PrefStore(context.applicationContext, S).also { prefs = it }
    }
}
