package com.wasimaster.wmcalendar.sync

import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupReadTest {
    private val zone = TimeZone.of("Europe/Berlin")

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> for ((n, b) in entries) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        return out.toByteArray()
    }

    private val ics = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nBEGIN:VEVENT\r\nUID:a@b\r\nDTSTART:20261201T100000Z\r\nDTEND:20261201T110000Z\r\nSUMMARY:Ünïcode\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"

    private fun manifest(version: Int) =
        """{"format":"wmcalendar-backup","version":$version,"calendars":[{"file":"calendars/1-Home.ics","name":"Home","color":-1}],"subscriptions":[]}"""

    @Test fun readsItsOwnVersion() {
        val b = Backups.read(zip("calendars/1-Home.ics" to ics.toByteArray(), "manifest.json" to manifest(Backups.FORMAT_VERSION).toByteArray()), zone)
        assertNotNull(b)
        assertEquals(1, b!!.events)
        assertEquals("Ünïcode", b.calendars.single().second.series.single().master.title)
    }

    @Test fun refusesABackupFromANewerApp() {
        val e = assertThrows(Backups.TooNewException::class.java) {
            Backups.read(zip("calendars/1-Home.ics" to ics.toByteArray(), "manifest.json" to manifest(Backups.FORMAT_VERSION + 1).toByteArray()), zone)
        }
        assertEquals(Backups.FORMAT_VERSION + 1, e.version)
        assertTrue(e.message!!.contains("newer"))
    }

    @Test fun otherFilesAreNotKeptAndAZipOfSomethingElseIsNotABackup() {
        // A large entry the backup does not use is passed over, not held in memory.
        val big = ByteArray(8 * 1024 * 1024)
        assertNotNull(Backups.read(zip("photos/big.bin" to big, "calendars/1-Home.ics" to ics.toByteArray(), "manifest.json" to manifest(1).toByteArray()), zone))
        assertNull(Backups.read(zip("readme.txt" to "hi".toByteArray()), zone))
        assertNull(Backups.read("not a zip".toByteArray(), zone))
    }

    @Test fun aZipBombStopsAtTheLimit() {
        // 300 MB of zeros inflates past the limit and is refused rather than read whole.
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("calendars/1-Home.ics"))
            val chunk = ByteArray(1024 * 1024)
            repeat(300) { z.write(chunk) }
            z.closeEntry()
            z.putNextEntry(ZipEntry("manifest.json")); z.write(manifest(1).toByteArray()); z.closeEntry()
        }
        assertNull(Backups.read(out.toByteArray(), zone))
    }
}
