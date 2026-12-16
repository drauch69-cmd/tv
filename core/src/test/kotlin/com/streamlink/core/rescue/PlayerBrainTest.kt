package com.streamlink.core.rescue

import com.streamlink.core.rescue.PlayerBrain.Effect
import com.streamlink.core.rescue.PlayerBrain.Event
import com.streamlink.core.rescue.PlayerBrain.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerBrainTest {
    private fun runs(effects: List<Effect>) = effects.filterIsInstance<Effect.Run>().map { it.step }
    private fun lines(effects: List<Effect>) = effects.filterIsInstance<Effect.Log>().map { it.line }

    private fun playing(at: Long = 1_000): PlayerBrain = PlayerBrain().apply {
        on(Event.Start(0)); on(Event.Picture(at))
    }

    @Test fun behindLiveJumpsBackToLive() {
        val b = playing()
        val fx = b.on(Event.Problem(Failure.BEHIND_LIVE, 5_000))
        assertEquals(listOf(RescueStep.JUMP_TO_LIVE), runs(fx))
        assertEquals("Failure: fell behind live (while playing)", lines(fx).first())
    }

    @Test fun tunnelStepSkippedWhenTunnelingWasNotInUse() {
        val b = playing()
        val fx = b.on(Event.Problem(Failure.TUNNEL_AUDIO, 5_000), Facts(tunnelingInUse = false, hasReadyBackup = true))
        assertEquals(listOf(RescueStep.READY_BACKUP), runs(fx))
    }

    @Test fun oneRescueAtATime() {
        val b = playing()
        b.on(Event.Problem(Failure.STALL_STORM, 5_000), Facts(hasReadyBackup = true))
        assertTrue(b.state is State.Rescuing)
        assertTrue(b.on(Event.Problem(Failure.STALLED, 5_500), Facts(hasReadyBackup = true)).isEmpty())
    }

    @Test fun emptyStepContinuesWithTheNextOne() {
        val b = playing()
        b.on(Event.Problem(Failure.STALL_STORM, 5_000), Facts(hasReadyBackup = true, hasOtherSite = true))
        val fx = b.on(Event.StepEmpty(7_000, "backup no longer answers"), Facts(hasReadyBackup = true, hasOtherSite = true))
        assertEquals(listOf(RescueStep.OTHER_SITE), runs(fx))
        assertTrue(lines(fx).first().contains("found nothing: backup no longer answers"))
    }

    @Test fun endsInNoWorkingStreamNeverTheSitePlayer() {
        val b = playing()
        val fx = b.on(Event.Problem(Failure.STALL_STORM, 5_000), Facts())
        assertTrue(fx.contains(Effect.ShowNoWorkingStream))
        assertTrue(b.state is State.Failed)
    }

    @Test fun pictureEndsTheRescue() {
        val b = playing()
        b.on(Event.Problem(Failure.STALL_STORM, 5_000), Facts(hasReadyBackup = true))
        val fx = b.on(Event.Picture(8_000))
        assertTrue(b.state is State.Playing)
        assertEquals("Rescue worked: switch to a ready backup (picture after 3.0 s)", lines(fx).single())
    }

    @Test fun atMostThreeAutomaticSwitchesPerWatch() {
        val b = playing()
        val all = Facts(hasReadyBackup = true, hasOtherSite = true)
        var t = 5_000L
        repeat(3) {
            assertEquals(1, runs(b.on(Event.Problem(Failure.STALL_STORM, t), all)).size)
            b.on(Event.Picture(t + 1_000)); t += 100_000
        }
        val fx = b.on(Event.Problem(Failure.STALL_STORM, t), all)
        assertTrue(fx.contains(Effect.ShowNoWorkingStream))
    }

    @Test fun startResetsTheSwitchCount() {
        val b = playing()
        b.on(Event.Problem(Failure.STALL_STORM, 5_000), Facts(hasReadyBackup = true))
        assertEquals(1, b.switches)
        b.on(Event.Start(9_000))
        assertEquals(0, b.switches)
    }

    @Test fun waitsForTheInternetBeforeANetworkLadder() {
        val b = playing()
        val fx = b.on(Event.Problem(Failure.NETWORK, 5_000, connectionUp = false))
        assertTrue(fx.contains(Effect.CheckConnection))
        assertTrue(runs(fx).isEmpty())
        assertTrue(b.state is State.WaitingForNetwork)
        assertEquals(listOf(Effect.CheckConnection), b.on(Event.Connection(false, 20_000)))
        val back = b.on(Event.Connection(true, 30_000), Facts(reloadsLeft = true))
        assertEquals(listOf(RescueStep.RELOAD_PAGE), runs(back))
        assertTrue(lines(back).first().startsWith("The internet is back after 25.0 s"))
    }

    @Test fun givesUpWaitingForTheInternetAfterTwoMinutes() {
        val b = playing()
        b.on(Event.Problem(Failure.STALLED, 5_000, connectionUp = false))
        val fx = b.on(Event.Connection(false, 5_000 + PlayerBrain.NET_WAIT_MS), Facts(hasReadyBackup = true))
        assertEquals(listOf(RescueStep.READY_BACKUP), runs(fx))
    }

    @Test fun knownGoodConnectionRunsAtOnce() {
        val b = playing()
        val fx = b.on(Event.Problem(Failure.STALLED, 5_000, connectionUp = true), Facts(hasReadyBackup = true))
        assertEquals(listOf(RescueStep.READY_BACKUP), runs(fx))
    }

    @Test fun reloadsAreCappedButResetAfterAMinuteOfGoodPlay() {
        val b = playing()
        val f = Facts()
        assertEquals(listOf(RescueStep.RELOAD_PAGE), runs(b.on(Event.Problem(Failure.STALLED, 5_000, connectionUp = true), f)))
        b.on(Event.Picture(10_000))
        assertEquals(listOf(RescueStep.RELOAD_PAGE), runs(b.on(Event.Problem(Failure.STALLED, 20_000, connectionUp = true), f)))
        b.on(Event.Picture(25_000))
        // Third problem soon after: no reload left.
        assertTrue(b.on(Event.Problem(Failure.STALLED, 30_000, connectionUp = true), f).contains(Effect.ShowNoWorkingStream))
        // A new watch after a long good play would reset; simulate with a fresh brain that played > 60 s.
        val c = playing(0)
        c.on(Event.Problem(Failure.STALLED, 1_000, connectionUp = true), f); c.on(Event.Picture(2_000))
        c.on(Event.Problem(Failure.STALLED, 3_000, connectionUp = true), f); c.on(Event.Picture(4_000))
        assertEquals(listOf(RescueStep.RELOAD_PAGE), runs(c.on(Event.Problem(Failure.STALLED, 70_000, connectionUp = true), f)))
    }

    @Test fun viewerTakingOverStopsTheRescue() {
        val b = playing()
        b.on(Event.Problem(Failure.STALL_STORM, 5_000), Facts(hasReadyBackup = true))
        val fx = b.on(Event.UserTookOver(6_000))
        assertTrue(b.state is State.Starting)
        assertEquals("Rescue stopped: the viewer picked something", lines(fx).single())
        assertTrue(b.on(Event.StepEmpty(7_000)).isEmpty())
    }

    @Test fun nothingAfterLeaving() {
        val b = playing()
        b.on(Event.Leave)
        assertTrue(b.on(Event.Problem(Failure.GONE, 5_000)).isEmpty())
        assertFalse(b.state is State.Rescuing)
    }

    @Test fun beforeThePictureSaysSo() {
        val b = PlayerBrain(); b.on(Event.Start(0))
        val fx = b.on(Event.Problem(Failure.REFUSED, 2_000, "403"), Facts(http = 403, moreReferers = true))
        assertEquals("Failure: server refused (before the picture; 403)", lines(fx).first())
        assertEquals(listOf(RescueStep.NEXT_REFERER), runs(fx))
    }

    @Test fun sitePagesCountAgainstTheSwitchLimit() {
        val b = playing()
        assertEquals(listOf(RescueStep.SITE_PAGE), runs(b.on(Event.Problem(Failure.STALLED, 5_000L, connectionUp = true), Facts(hasSitePage = true))))
        // With the limit used up, a site page is no longer offered.
        val c = PlayerBrain(maxSwitches = 0).apply { on(Event.Start(0)); on(Event.Picture(1_000)) }
        assertFalse(RescueStep.SITE_PAGE in runs(c.on(Event.Problem(Failure.STALLED, 5_000L, connectionUp = true), Facts(hasSitePage = true))))
    }
}
