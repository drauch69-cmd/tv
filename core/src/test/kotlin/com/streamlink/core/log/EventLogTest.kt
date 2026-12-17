package com.streamlink.core.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class EventLogTest {
    private var now = 0L
    private val log = EventLog(capacity = 3) { now }

    @Test fun keepsOnlyTheNewestLines() {
        for (i in 1..5) { now = i * 1000L; log.add(Area.FIND, "line $i") }
        assertEquals(listOf("line 3", "line 4", "line 5"), log.all().map { it.text })
    }

    @Test fun reportStartsAtThePlayButKeepsPinnedLines() {
        now = 1_000; log.pin(Area.CRASH, "Last exit: crash")
        now = 2_000; log.add(Area.FIND, "old play")
        now = 3_000; log.startPlay(); log.add(Area.PLAY, "new play")
        assertEquals(listOf("Last exit: crash", "new play"), log.currentPlay().map { it.text })
    }

    @Test fun addOnceOnlyOnce() {
        assertTrue(log.addOnce("k", Area.PLAY, "fixed playlist"))
        assertFalse(log.addOnce("k", Area.PLAY, "fixed playlist"))
        assertEquals(1, log.all().size)
    }

    @Test fun linesAreTaggedAndTimed() {
        now = 3_723_000 // 01:02:03 UTC
        val e = log.add(Area.RESCUE, "Rescue: reload the page\nsecond line")
        assertEquals("01:02:03 [RESCUE] Rescue: reload the page second line", ReportText.line(e, ZoneOffset.UTC))
    }

    @Test fun redactKeepsAddressesApartAndConsistent() {
        val t = "Playing https://cdn.example.com/a/index.m3u8?t=1 from https://site.example/watch/9 then https://cdn.example.com/a/index.m3u8?t=1 again"
        assertEquals("Playing <address 1> from <address 2> then <address 1> again", Redact.addresses(t))
        assertEquals("x <address 1: cdn.example.com>", Redact.addresses("x https://cdn.example.com:8443/p", keepHosts = true))
    }

    @Test fun redactsBareHostsAsTheLogWritesThem() {
        val t = "Opening site.example.st\nStream seen after 11.3 s: p1-a.cdn.example.st/…/index.m3u8\nOpening site.example.st"
        assertEquals("Opening <address 1>\nStream seen after 11.3 s: <address 2>\nOpening <address 1>", Redact.addresses(t))
        // Numbers, times, versions and ordinary words stay.
        val plain = "StreamLink Next build 330 (next) on Android 16.0, picture after 2.5 s, e.g. fine"
        assertEquals(plain, Redact.addresses(plain))
        assertEquals("Opening <address 1: site.example.st>", Redact.addresses("Opening site.example.st", keepHosts = true))
    }

    @Test fun crashLinesKeepCodeNamesButNotHosts() {
        val crash = "Crash: java.lang.IllegalStateException: no source\n" +
            "at com.streamlink.core.rescue.PlayerBrain.step(PlayerBrain.kt:88)\n" +
            "Caused by: java.net.UnknownHostException: Unable to resolve host \"cdn.example.st\"\n" +
            "at kotlin.Result.getOrThrow(Result.kt:12)"
        val out = Redact.addresses(crash)
        assertEquals(crash.replace("cdn.example.st", "<address 1>"), out)
        // Settings and asset file names stay readable.
        assertEquals("Loaded settings.json and next-nudge.js", Redact.addresses("Loaded settings.json and next-nudge.js"))
        // Short real sites under a code-like first word are still hidden.
        assertEquals("Opening <address 1> and <address 2>", Redact.addresses("Opening android.com and org.example"))
        // A host with a path is never mistaken for code.
        assertEquals("Stream <address 1>", Redact.addresses("Stream com.example.st/live/index.m3u8"))
    }
}
