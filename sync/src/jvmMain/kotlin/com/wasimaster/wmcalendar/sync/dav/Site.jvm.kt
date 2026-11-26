package com.wasimaster.wmcalendar.sync.dav

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** From OkHttp's copy of the public suffix list, as the phone has always judged it. */
internal actual fun registrableDomain(host: String): String? = runCatching { "https://$host/".toHttpUrlOrNull()?.topPrivateDomain() }.getOrNull()
