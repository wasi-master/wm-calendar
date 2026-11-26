package com.wasimaster.wmcalendar.sync.sim

import com.wasimaster.wmcalendar.engine.ics.IcsCodec
import com.wasimaster.wmcalendar.engine.ics.IcsSeries
import com.wasimaster.wmcalendar.sync.Http
import com.wasimaster.wmcalendar.sync.HttpResponse
import com.wasimaster.wmcalendar.sync.IcsSubscriptions
import com.wasimaster.wmcalendar.sync.SyncEngine
import com.wasimaster.wmsuite.time.plusDays
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Random

/**
 * A published calendar file that changes between refreshes, served with ETags and 304s. With
 * [faults] set, a fetch meets an outage, a dropped connection, or a file cut off part way
 * (sent with the whole file's ETag, as a proxy that lost the connection would).
 */
class SimFeed(private val rnd: Random) : Http {
    val events = LinkedHashMap<String, IcsSeries>()
    var version = 0
    var faults = 0.0

    fun file() = IcsCodec.encode(events.values.toList())

    override suspend fun get(url: String, headers: Map<String, String>): HttpResponse {
        val etag = "\"f$version\""
        if (rnd.nextDouble() < faults) when (rnd.nextInt(3)) {
            0 -> return HttpResponse(503, emptyMap(), null, url)
            1 -> throw IOException("Connection reset")
            2 -> {
                val whole = file().toByteArray()
                return HttpResponse(200, mapOf("ETag" to etag, "Content-Type" to "text/calendar"), whole.copyOf(rnd.nextInt(whole.size + 1)), url)
            }
        }
        if (headers["If-None-Match"] == etag) return HttpResponse(304, mapOf("ETag" to etag), null, url)
        return HttpResponse(200, mapOf("ETag" to etag, "Content-Type" to "text/calendar"), file().toByteArray(), url)
    }

    fun change(rnd: Random, n: Int) {
        version++
        val keys = events.keys.toList()
        when (rnd.nextInt(4)) {
            0, 1 -> events["f$n"] = IcsSeries(Sim.event(0, "f$n", "F$n", Sim.day(rnd), rnd.nextBoolean()))
            2 -> keys.takeIf { it.isNotEmpty() }?.let { k -> val s = events[k[rnd.nextInt(k.size)]]!!; events[s.uid] = IcsSeries(s.master.copy(title = Sim.base(s.master.title) + " w$n")) }
            3 -> keys.takeIf { it.isNotEmpty() }?.let { events.remove(it[rnd.nextInt(it.size)]) }
        }
    }

    fun view(): View {
        val out = LinkedHashMap<String, Shown>()
        val dups = ArrayList<String>()
        Sim.show(events.values.toList(), 0, out, dups)
        return View(out, dups)
    }
}

class IcsSimTest {
    @Test fun refreshesFollowTheFile() = runBlocking<Unit> {
        for (seed in 1L..4L) {
            val rnd = Random(seed)
            val feed = SimFeed(Random(seed * 7 + 1))
            repeat(12) { feed.change(rnd, it) }
            val s = Sim.store()
            val account = IcsSubscriptions.add(s, IcsSubscriptions.probe(feed, "webcal://example.com/f.ics", Sim.zone), "F", 0, 60, false) { Sim.now }
            val coll = s.collections.value.single { it.accountId == account }.id
            val engine = SyncEngine(s, feed, { Sim.zone }, { Sim.now })
            for (cycle in 1..60) {
                repeat(rnd.nextInt(3)) { feed.change(rnd, 100 + cycle * 10 + it) }
                repeat(rnd.nextInt(3)) { feed.faults = 0.4; engine.sync(account, force = false) }
                feed.faults = 0.0
                var run = engine.sync(account, force = false)
                // A file that lost most of its events is held until the person says to use it.
                if (!run.ok && run.message?.contains("instead of") == true) run = engine.sync(account, acceptShrink = true)
                assertTrue("seed $seed cycle $cycle: ${run.message}", run.ok)
                assertEquals("seed $seed cycle $cycle", feed.view().series, Sim.localView(s, listOf(coll)).series)
            }
        }
    }

    /** Regression: a file cut off part way was kept with the whole file's ETag, so every refresh after it got 304 and it stayed cut. */
    @Test fun aCutOffFileIsReadAgainNextTime() = runBlocking<Unit> {
        val feed = SimFeed(Random(1))
        repeat(6) { feed.events["f$it"] = IcsSeries(Sim.event(0, "f$it", "F$it", Sim.today.plusDays(3L + it), false)) }
        val s = Sim.store()
        val account = IcsSubscriptions.add(s, IcsSubscriptions.probe(feed, "https://example.com/f.ics", Sim.zone), "F", 0, 60, false) { Sim.now }
        val coll = s.collections.value.single { it.accountId == account }.id
        feed.version++
        val whole = feed.file().toByteArray()
        val cut = Http { url, _ -> HttpResponse(200, mapOf("ETag" to "\"f${feed.version}\""), whole.copyOf(whole.size * 2 / 3), url) }
        SyncEngine(s, cut, { Sim.zone }, { Sim.now }).sync(account, force = false)
        val run = SyncEngine(s, feed, { Sim.zone }, { Sim.now }).sync(account, force = false)
        assertTrue(run.message, run.ok)
        assertEquals(feed.view().series, Sim.localView(s, listOf(coll)).series)
    }
}
