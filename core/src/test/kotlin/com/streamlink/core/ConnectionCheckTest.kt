package com.streamlink.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionCheckTest {
    private val wifi24 = ConnectionCheck.Link(wifi = true, freqMhz = 2437, rssi = -74, linkMbps = 65)
    private val wifi5 = ConnectionCheck.Link(wifi = true, freqMhz = 5180, rssi = -52, linkMbps = 433)
    private fun pings(vararg ms: Long?) = PingStats().apply { ms.forEach { add(it) } }
    private fun check(link: ConnectionCheck.Link?, router: List<Long?> = emptyList(), pieceMs: Long = 0) = ConnectionCheck().apply {
        this.link = link
        router.forEach { this.router.add(it) }
        if (pieceMs > 0) repeat(3) { pieceDone(2_590_000, pieceMs, 3_003) }
    }

    @Test fun badWifi() {
        val c = check(wifi24, listOf(140, 210, 95), 4_000)
        c.pieceStarted(1, 10_000)
        assertEquals(
            "Stall 1: the next piece has been downloading for 4.2 s; video came in at 5.2 Mbps, needs 6.9; router 140 ms, internet 587 ms; " +
                "Wi-Fi 2.4 GHz, weak signal (-74 dBm), link 65 Mbps. Points to the TV's Wi-Fi",
            c.stall(14_200, pings(400, 587, 610)),
        )
        assertTrue(c.stall(20_000, pings(400, 587, 610)).startsWith("Stall 2: "))
    }

    @Test fun badLineBehindAGoodRouter() {
        val c = check(wifi5, listOf(3, 4, 3), 4_000).apply { pieceStarted(1, 0) }
        assertTrue(c.stall(5_000, pings(400, null, 610)).endsWith("router 3 ms, internet 610 ms (1 lost); Wi-Fi 5 GHz, strong signal (-52 dBm), link 433 Mbps. Points to the internet line"))
        c.link = wifi5.copy(vpn = true)
        assertTrue(c.stall(5_000, pings(400, 500, 610)).endsWith("VPN on. Points to the internet line or the VPN"))
    }

    @Test fun routerThatNeverAnswers() {
        assertTrue(check(null).stall(0, pings(400, 500, 610)).endsWith("internet 500 ms; connection type unknown. Points to the TV's connection"))
    }

    @Test fun slowSite() {
        val c = check(wifi5, listOf(3, 4, 3), 4_000).apply { pieceStarted(1, 0) }
        assertTrue(c.stall(5_000, pings(20, 24, 30)).endsWith("Points to the site's server (the ping is fine)"))
        c.link = wifi24
        assertTrue(c.stall(5_000, pings(20, 24, 30)).endsWith("Points to the site's server or the weak Wi-Fi signal"))
    }

    @Test fun siteListsItsVideoLate() {
        val c = check(wifi5, listOf(3, 4, 3), 800)
        assertTrue(c.stall(5_000, pings(20, 24, 30)).let { it.contains("no new piece to download yet") && it.endsWith("Points to the site (its new video came late)") })
        c.pieceStarted(1, 4_800) // only just listed
        assertTrue(c.stall(5_000, pings(20, 24, 30)).endsWith("Points to the site (its new video came late)"))
        c.pieceEnded(1)
        assertTrue(c.stall(9_000, pings(20, 24, 30)).contains("no new piece"))
    }

    @Test fun videoWasReady() {
        val s = check(wifi24, listOf(140, 210, 95), 4_000).stall(0, pings(400, 500, 610), readyMs = 6_500)
        assertTrue(s, s.startsWith("Stall 1: 6.5 s of video was ready; ") && s.endsWith("Points to the TV's own playback, not the connection"))
    }

    @Test fun cableIsNotWifi() {
        val c = check(ConnectionCheck.Link(wifi = false, cable = true), listOf(140, 210, 95))
        assertTrue(c.stall(0, pings(400, 500, 610)).endsWith("cable. Points to the TV's cable or router"))
    }

    @Test fun speeds() {
        val c = check(wifi5, pieceMs = 1_000)
        assertEquals(20.7, c.gotMbps()!!, 0.05)
        assertEquals(6.9, c.needMbps()!!, 0.05)
        c.pieceDone(0, 5, 3_000); c.pieceDone(100, 0, 3_000); c.pieceDone(100, 5, 0) // odd ones are ignored
        assertEquals(20.7, c.gotMbps()!!, 0.05)
        c.newPlay()
        assertNull(c.gotMbps())
        assertEquals("TV connection: Wi-Fi 5 GHz, strong signal (-52 dBm), link 433 Mbps; internet 24 ms", c.summary(pings(20, 24, 30)))
    }
}
