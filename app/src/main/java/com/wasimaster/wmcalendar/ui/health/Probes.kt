package com.wasimaster.wmcalendar.ui.health

import android.Manifest
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.wasimaster.wmcalendar.reminders.Reminders

/** How well one thing the phone controls lets reminders through. */
enum class Verdict { OK, WARN, BAD }

/**
 * What stands between a reminder and the person: every switch Android and the phone's maker
 * have that can silence or delay one. Read fresh each time, since any of them can change in
 * the system settings while the app is away.
 */
object Probes {
    fun notificationsAllowed(context: Context): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    fun needsNotificationPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    fun exactAlarms(context: Context): Boolean =
        Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    fun fullScreen(context: Context): Boolean =
        Build.VERSION.SDK_INT < 34 || context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    fun batteryUnrestricted(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    fun backgroundRestricted(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 28 && context.getSystemService(ActivityManager::class.java).isBackgroundRestricted

    /** The standby bucket's name, or null where the phone has none. RARE and RESTRICTED delay alarms. */
    fun bucket(context: Context): Int? =
        if (Build.VERSION.SDK_INT >= 28) context.getSystemService(UsageStatsManager::class.java).appStandbyBucket else null

    /** Channels turned off in system settings, by id. */
    fun blockedChannels(context: Context): List<String> {
        if (Build.VERSION.SDK_INT < 26) return emptyList()
        val nm = context.getSystemService(NotificationManager::class.java)
        return listOf(Reminders.CH_REMINDERS, Reminders.CH_ALARMS, Reminders.CH_LATE).filter { nm.getNotificationChannel(it)?.importance == NotificationManager.IMPORTANCE_NONE }
    }

    /** Makers whose phones are known to stop apps in the background beyond what Android does. */
    fun aggressiveMaker(): String? = maker()?.let { if (it == Build.BRAND.lowercase()) Build.BRAND else Build.MANUFACTURER }

    // The brand first: a OnePlus reports OPPO as its maker, but people know it, and its steps, as OnePlus.
    private fun maker(): String? {
        val known = listOf("oneplus", "xiaomi", "redmi", "poco", "huawei", "honor", "oppo", "realme", "vivo", "samsung", "meizu", "asus", "nokia", "tecno", "infinix")
        return known.firstOrNull { it == Build.BRAND.lowercase() } ?: known.firstOrNull { Build.MANUFACTURER.lowercase().contains(it) }
    }

    fun makerPage(): Intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://dontkillmyapp.com/" + (maker() ?: Build.MANUFACTURER.lowercase())))

    fun appNotificationSettings(context: Context): Intent =
        if (Build.VERSION.SDK_INT >= 26) Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        else appDetails(context)

    fun channelSettings(context: Context, channel: String): Intent =
        if (Build.VERSION.SDK_INT >= 26) Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).putExtra(Settings.EXTRA_CHANNEL_ID, channel)
        else appDetails(context)

    fun exactAlarmSettings(context: Context): Intent =
        if (Build.VERSION.SDK_INT >= 31) Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + context.packageName)) else appDetails(context)

    fun fullScreenSettings(context: Context): Intent =
        if (Build.VERSION.SDK_INT >= 34) Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + context.packageName)) else appDetails(context)

    /** The battery list, where the person picks this app; asking directly needs a permission stores restrict. */
    fun batterySettings(context: Context): Intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)

    fun appDetails(context: Context): Intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))

    /** Opens [intent], falling back to the app's details page when the phone lacks that screen. */
    fun open(context: Context, intent: Intent) {
        val i = intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(i) }.onFailure { runCatching { context.startActivity(appDetails(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    }
}
