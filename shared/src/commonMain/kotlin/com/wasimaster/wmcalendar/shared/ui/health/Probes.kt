package com.wasimaster.wmcalendar.shared.ui.health

import com.wasimaster.wmcalendar.shared.Host
import com.wasimaster.wmcalendar.shared.HostKind

/** How well one thing the platform controls lets reminders through. */
enum class Verdict { OK, WARN, BAD }

/**
 * What stands between a reminder and the person off the phone. There are far fewer switches
 * than on Android: whether notifications may show, and whether the app is open to ring at all.
 */
object Probes {
    /**
     * Whether notifications may show. In a browser this asks the first time, and a browser
     * asks only after a click: call it from one there. The desktop answers at once.
     */
    suspend fun notificationsAllowed(host: Host): Boolean = runCatching { host.requestNotifications() }.getOrDefault(false)

    /** Whether it is safe to ask [notificationsAllowed] without a click: on the desktop, where nothing is shown. */
    fun canAskUnprompted(host: Host): Boolean = host.kind == HostKind.DESKTOP

    /** Reminders ring only while a tab with the app is open, in a browser. */
    fun ringsOnlyWhileOpen(host: Host): Boolean = host.kind == HostKind.WEB
}
