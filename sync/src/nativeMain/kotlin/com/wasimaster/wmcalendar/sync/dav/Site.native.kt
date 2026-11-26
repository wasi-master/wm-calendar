package com.wasimaster.wmcalendar.sync.dav

/** No public suffix list here: only the providers known to spread one account over several hosts, see [strictRegistrableDomain]. */
internal actual fun registrableDomain(host: String): String? = strictRegistrableDomain(host)
