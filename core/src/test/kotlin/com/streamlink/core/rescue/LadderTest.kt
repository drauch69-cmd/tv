package com.streamlink.core.rescue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LadderTest {
    @Test fun everyOrderEndsInGiveUp() {
        for (f in Failure.values()) for (again in listOf(false, true)) assertEquals("$f", RescueStep.GIVE_UP, Ladder.order(f, behindLiveAgain = again).last())
    }

    @Test fun aFailedJumpToLiveIsNotTheEnd() {
        // Build 385 report, 2026-12-25: "jump back to live found nothing", then "nothing left to try" with 8 other sites untried.
        val o = Ladder.order(Failure.BEHIND_LIVE)
        assertEquals(RescueStep.JUMP_TO_LIVE, o.first())
        val f = Facts(playing = true, canStartAgain = true, hasOtherSite = true, reloadsLeft = false)
        assertEquals(RescueStep.START_AGAIN, Ladder.next(o, 1, f)!!.second)
        assertEquals(RescueStep.OTHER_SITE, Ladder.next(o, 2, f)!!.second)
        assertTrue(o.indexOf(RescueStep.RELOAD_PAGE) > 0)
    }

    @Test fun noOrderRepeatsAStep() {
        for (f in Failure.values()) for (again in listOf(false, true)) for (c in listOf(false, true)) {
            val o = Ladder.order(f, again, c)
            assertEquals("$f", o.size, o.toSet().size)
        }
    }

    @Test fun refusedPiecesReloadOnlyWhenNotCorroborated() {
        assertTrue(RescueStep.RELOAD_ONCE in Ladder.order(Failure.PIECES_REFUSED, corroboratedRefusal = false))
        assertFalse(RescueStep.RELOAD_ONCE in Ladder.order(Failure.PIECES_REFUSED, corroboratedRefusal = true))
    }

    @Test fun piecesFailingNeverReloadsBeforeOtherSources() {
        val o = Ladder.order(Failure.PIECES_FAILING)
        assertTrue(o.indexOf(RescueStep.READY_BACKUP) < o.indexOf(RescueStep.RELOAD_PAGE))
        assertTrue(o.indexOf(RescueStep.OTHER_SITE) < o.indexOf(RescueStep.RELOAD_PAGE))
    }

    @Test fun networkBlockStopsReloadsAndReasks() {
        val f = Facts(networkBlocked = true, brokenSecureOnPieceHost = true, mainReasksLeft = true)
        assertFalse(Ladder.applies(RescueStep.RELOAD_PAGE, f))
        assertFalse(Ladder.applies(RescueStep.REASK_MAIN, f))
    }

    @Test fun refererCyclingStopsForAKnownRefusingHost() {
        val f = Facts(http = 403, moreReferers = true)
        assertTrue(Ladder.applies(RescueStep.NEXT_REFERER, f))
        assertFalse(Ladder.applies(RescueStep.NEXT_REFERER, f.copy(hostKnownRefused = true)))
        assertFalse(Ladder.applies(RescueStep.NEXT_REFERER, f.copy(playing = true)))
    }

    @Test fun renewOnlyForAPlayingSignedAddress() {
        val f = Facts(http = 403, playing = true, signedAddress = true, canRenew = true)
        assertTrue(Ladder.applies(RescueStep.RENEW_LINK, f))
        assertFalse(Ladder.applies(RescueStep.RENEW_LINK, f.copy(playing = false)))
    }

    @Test fun nextSkipsStepsThatDoNotApply() {
        val o = Ladder.order(Failure.OTHER)
        assertEquals(RescueStep.READY_BACKUP, Ladder.next(o, 0, Facts(playing = true, hasReadyBackup = true, reloadsLeft = false))!!.second)
        assertNull(Ladder.next(listOf(RescueStep.NEXT_SOURCE), 0, Facts()))
    }

    @Test fun failureNames() {
        fun of(g: ErrorGroup = ErrorGroup.OTHER, http: Int? = null, tls: Boolean = false, tun: Boolean = false, playing: Boolean = false, signed: Boolean = false) =
            Failure.of(g, http, tls, tun, playing, signed)
        assertEquals(Failure.BEHIND_LIVE, of(ErrorGroup.BEHIND_LIVE, tun = true))
        assertEquals(Failure.TUNNEL_AUDIO, of(ErrorGroup.AUDIO, tun = true))
        assertEquals(Failure.DECODER, of(ErrorGroup.AUDIO))
        assertEquals(Failure.EXPIRED_LINK, of(http = 403, playing = true, signed = true))
        assertEquals(Failure.REFUSED, of(http = 403))
        assertEquals(Failure.GONE, of(http = 410))
        assertEquals(Failure.SERVER_ERROR, of(http = 502))
        assertEquals(Failure.NETWORK, of(ErrorGroup.NETWORK))
        assertEquals(Failure.BAD_DATA, of(ErrorGroup.PARSING))
        assertTrue(Failure.NETWORK.checksNetwork)
        assertFalse(Failure.GONE.checksNetwork)
    }

    @Test fun sitePageComesBeforeReloadAndOtherSites() {
        // Sports' order (build 377 site: one stream per page, "Source 2" on its own page).
        for (f in listOf(Failure.STALLED, Failure.OTHER, Failure.PIECES_FAILING, Failure.STALL_STORM)) {
            val o = Ladder.order(f)
            assertTrue("$f", RescueStep.SITE_PAGE in o)
            assertTrue("$f", o.indexOf(RescueStep.SITE_PAGE) < o.indexOf(RescueStep.OTHER_SITE))
            if (RescueStep.RELOAD_PAGE in o) assertTrue("$f", o.indexOf(RescueStep.SITE_PAGE) < o.indexOf(RescueStep.RELOAD_PAGE))
        }
    }

    @Test fun stalledWithOnlyASitePagePicksIt() {
        val o = Ladder.order(Failure.STALLED)
        assertEquals(RescueStep.SITE_PAGE, Ladder.next(o, 0, Facts(playing = true, hasSitePage = true, hasOtherSite = true))!!.second)
        assertFalse(Ladder.applies(RescueStep.SITE_PAGE, Facts()))
    }
}
