package com.wasimaster.wmcalendar.bridge

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Apps
import com.wasimaster.wmsuite.settings.SettingsGroup
import com.wasimaster.wmsuite.settings.WmRow
import com.wasimaster.wmsuite.settings.WmScreen

private fun label(context: Context, pkg: String): String = runCatching {
    val pm = context.packageManager
    val info = if (android.os.Build.VERSION.SDK_INT >= 33) pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
    else @Suppress("DEPRECATION") pm.getApplicationInfo(pkg, 0)
    pm.getApplicationLabel(info).toString()
}.getOrDefault(pkg)

/**
 * Other apps that asked to read or add events through WM Calendar's public API, to allow or
 * refuse; and the ones already allowed or refused, to change. WM suite apps need no approval.
 */
@Composable
fun AppsScreen(onBack: () -> Unit) {
    val host = LocalHost.current
    val p = host.prefs
    val context = LocalContext.current
    val asked = ApiGrants.asked(p)
    val allowed = ApiGrants.allowedList(p)
    val refused = ApiGrants.refusedList(p)
    WmScreen(title = stringResource(R.string.apps_title), onBack = onBack, route = "apps", icon = { Icon(Icons.Outlined.Apps, null) }) {
        SettingsGroup(stringResource(R.string.apps_asked), info = stringResource(R.string.apps_info)) {
            if (asked.isEmpty()) item { WmRow(title = stringResource(R.string.apps_none_asked)) }
            for (pkg in asked.sorted()) item("ask:$pkg") {
                WmRow(title = label(context, pkg), subtitle = pkg, trailing = {
                    Row {
                        TextButton(onClick = { ApiGrants.refuse(p, pkg) }) { Text(stringResource(R.string.apps_refuse)) }
                        TextButton(onClick = { ApiGrants.allow(p, pkg) }) { Text(stringResource(R.string.apps_allow)) }
                    }
                })
            }
        }
        if (allowed.isNotEmpty()) SettingsGroup(stringResource(R.string.apps_allowed)) {
            for (pkg in allowed.sorted()) item("ok:$pkg") {
                WmRow(title = label(context, pkg), subtitle = pkg, trailing = { TextButton(onClick = { ApiGrants.refuse(p, pkg) }) { Text(stringResource(R.string.apps_refuse)) } })
            }
        }
        if (refused.isNotEmpty()) SettingsGroup(stringResource(R.string.apps_refused)) {
            for (pkg in refused.sorted()) item("no:$pkg") {
                WmRow(title = label(context, pkg), subtitle = pkg, trailing = { TextButton(onClick = { ApiGrants.forget(p, pkg) }) { Text(stringResource(R.string.apps_forget)) } })
            }
        }
    }
}
