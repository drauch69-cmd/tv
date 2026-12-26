package com.streamlink.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class LiveStampsTest {
    private fun list(seq: Int, stamp: String?, pieces: Int = 4, end: String = "") = buildString {
        append("#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXT-X-MEDIA-SEQUENCE:$seq\n")
        if (stamp != null) append("#EXT-X-PROGRAM-DATE-TIME:$stamp\n")
        repeat(pieces) { append("#EXTINF:3.003,\n/m/${seq + it}.ts\n") }
        append(end)
    }
    private fun at(s: String) = LiveStamps.parse(s)!!
    private fun LiveStamps.run(text: String, now: String) = String(apply(text.toByteArray(), at(now)))
    private fun stampOf(text: String) = at(Regex("DATE-TIME:(.*)").find(text)!!.groupValues[1])

    @Test fun stampsAheadOfTheClockEndNow() {
        // 2026-12-25 sample, its three playlists: stamps 17-19 s ahead of the TV's clock at the newest end.
        val s = LiveStamps()
        val a = s.run(list(24709, "2026-12-26T02:09:10.801Z"), "2026-12-26T02:09:06Z")
        assertEquals(16_813L, s.shiftMs)
        assertEquals(at("2026-12-26T02:09:06Z"), LiveStamps.newestEndMs(a))
        // Later lists move by the same amount, so pieces keep their place: 2 and 3 pieces on.
        val b = s.run(list(24711, "2026-12-26T02:09:16.806Z"), "2026-12-26T02:09:10Z")
        val c = s.run(list(24712, "2026-12-26T02:09:19.809Z"), "2026-12-26T02:09:14Z")
        assertEquals(6_005L, stampOf(b) - stampOf(a))
        assertEquals(9_008L, stampOf(c) - stampOf(a))
        assertEquals(16_813L, s.shiftMs)
        // Everything but the stamp is untouched.
        assertEquals(list(24709, "X"), a.replace(Regex("DATE-TIME:.*"), "DATE-TIME:X"))
    }

    @Test fun aNewOpeningDecidesAgain() {
        val s = LiveStamps()
        s.run(list(1, "2026-12-26T02:09:10Z"), "2026-12-26T02:09:06Z")
        s.startOver()
        val b = s.run(list(20, "2026-12-26T02:10:10Z"), "2026-12-26T02:10:09Z")
        assertEquals(at("2026-12-26T02:10:09Z"), LiveStamps.newestEndMs(b))
    }

    @Test fun stampsBehindTheClockMoveForward() {
        val s = LiveStamps()
        val a = s.run(list(1, "2026-12-26T02:00:00Z"), "2026-12-26T02:01:12.012Z")
        assertEquals(-60_000L, s.shiftMs)
        assertEquals(at("2026-12-26T02:01:12.012Z"), LiveStamps.newestEndMs(a))
    }

    @Test fun everyStampMovesTheFirstOneCounts() {
        val t = "#EXTM3U\n#EXTINF:4,\na.ts\n#EXT-X-PROGRAM-DATE-TIME:2026-01-01T00:00:04.000+00:00\n#EXTINF:4,\nb.ts\n" +
            "#EXT-X-PROGRAM-DATE-TIME:2026-01-01T00:00:08.000+00:00\n#EXTINF:4,\nc.ts\n"
        assertEquals(at("2026-01-01T00:00:12Z"), LiveStamps.newestEndMs(t))
        val out = LiveStamps().run(t, "2026-01-01T00:00:02Z")
        val stamps = Regex("DATE-TIME:(.*)").findAll(out).map { at(it.groupValues[1]) }.toList()
        assertEquals(listOf(at("2025-12-31T23:59:54Z"), at("2025-12-31T23:59:58Z")), stamps)
    }

    @Test fun leftAlone() {
        val now = at("2026-12-26T02:09:06Z")
        for (t in listOf(
            list(1, null), // no stamps
            list(1, "2026-12-26T02:00:00Z", end = "#EXT-X-ENDLIST\n"), // a finished video
            list(1, "yesterday"), // unreadable
            list(1, "2026-12-26T02:00:00Z", pieces = 0),
            "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nx.m3u8\n",
        )) {
            val s = LiveStamps()
            val b = t.toByteArray()
            assertSame(b, s.apply(b, now))
            assertNull(s.shiftMs)
        }
    }

    @Test fun windowsLineEndsSurvive() {
        val t = "#EXTM3U\r\n#EXT-X-PROGRAM-DATE-TIME:2026-01-01T00:00:10Z\r\n#EXTINF:4,\r\na.ts\r\n"
        assertEquals("#EXTM3U\r\n#EXT-X-PROGRAM-DATE-TIME:2026-01-01T00:00:06Z\r\n#EXTINF:4,\r\na.ts\r\n", LiveStamps().run(t, "2026-01-01T00:00:10Z"))
    }

    @Test fun readsTheFormsThePlayerReads() {
        val want = 1_798_250_950_801L
        assertEquals(want, LiveStamps.parse("2026-12-26T02:09:10.801Z"))
        assertEquals(want, LiveStamps.parse("2026-12-26T02:09:10.801"))
        assertEquals(want, LiveStamps.parse("2026-12-25T20:09:10.801-06:00"))
        assertEquals(want, LiveStamps.parse("2026-12-26 07:39:10,8019999+0530"))
        assertNull(LiveStamps.parse("2026-13-26T02:09:10Z"))
        assertNull(LiveStamps.parse(""))
    }
}
