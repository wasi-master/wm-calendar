package com.wasimaster.wmcalendar.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CollectionKeysTest {
    private val holiday = "en.bd#holiday@group.v.calendar.google.com"

    @Test fun oneGoogleCalendarHasOneKeyHoweverItArrives() {
        val viaGoogle = CollectionKeys.device("com.google", holiday, holiday, null, null)
        val viaIcal = CollectionKeys.ics("https://calendar.google.com/calendar/ical/en.bd%23holiday%40group.v.calendar.google.com/public/basic.ics")
        val viaDavx5 = CollectionKeys.device("bitfire.at.davdroid", "me@gmail.com", "https://apidata.googleusercontent.com/caldav/v2/en.bd%23holiday%40group.v.calendar.google.com/events/", null, null)
        val viaIcsx5 = CollectionKeys.device("at.bitfire.icsdroid", null, null, null, "webcal://calendar.google.com/calendar/ical/en.bd%23holiday%40group.v.calendar.google.com/public/basic.ics")
        assertEquals(viaGoogle, viaIcal)
        assertEquals(viaGoogle, viaDavx5)
        assertEquals(viaGoogle, viaIcsx5)
    }

    @Test fun davAddressesNormalise() {
        assertEquals(CollectionKeys.dav("https://Cloud.Example.com/remote.php/dav/calendars/me/personal"), CollectionKeys.dav("https://cloud.example.com:443/remote.php/dav/calendars/me/personal/"))
    }

    @Test fun aPhoneOnlyCalendarHasNoKey() {
        assertNull(CollectionKeys.device("LOCAL", "Phone", null, null, "My calendar"))
    }
}
