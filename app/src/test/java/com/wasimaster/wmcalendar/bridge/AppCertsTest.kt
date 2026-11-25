package com.wasimaster.wmcalendar.bridge

import org.junit.Assert.assertEquals
import org.junit.Test

class AppCertsTest {
    private val a = AppCerts.hex("key a".toByteArray())
    private val b = AppCerts.hex("key b".toByteArray())

    @Test fun aGrantWithoutACertificateIsTakenOnFirstUse() {
        assertEquals(AppCerts.Verdict.FIRST, AppCerts.verdict(null, listOf(a)))
        assertEquals(AppCerts.Verdict.FIRST, AppCerts.verdict("", listOf(a)))
    }

    @Test fun theSameAppKeepsItsGrant() {
        assertEquals(AppCerts.Verdict.SAME, AppCerts.verdict(a, listOf(a)))
        assertEquals(AppCerts.Verdict.SAME, AppCerts.verdict("$b,$a", listOf(a, b)))
    }

    @Test fun anotherAppUnderTheSameNameDoesNot() {
        assertEquals(AppCerts.Verdict.OTHER, AppCerts.verdict(a, listOf(b)))
        // One signer more than the app that was allowed is another app too.
        assertEquals(AppCerts.Verdict.OTHER, AppCerts.verdict(a, listOf(a, b)))
    }

    @Test fun aRotatedKeyThatProvesItsPastOneKeepsTheGrant() {
        assertEquals(AppCerts.Verdict.SAME, AppCerts.verdict(a, listOf(b)) { it == a })
        assertEquals(AppCerts.Verdict.OTHER, AppCerts.verdict(a, listOf(b)) { it == b })
    }

    @Test fun digestsAreSha256Hex() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", AppCerts.hex(ByteArray(0)))
    }
}
