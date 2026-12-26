package com.streamlink.core.rescue

import com.streamlink.core.rescue.PlayerBrain.Effect
import com.streamlink.core.rescue.PlayerBrain.Event
import com.streamlink.core.rescue.PlayerBrain.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** User, 2026-12-25: "it'll try to swap sources, take a while, and then I'll just manually go back to the first source and it'll be fine". */
class GoBackTest {
    private val brain = PlayerBrain()
    private val report = ArrayList<String>()
    private var gaveUp = false

    /** Feeds an event; the step it runs, or null. */
    private fun feed(e: Event, f: Facts = Facts()): RescueStep? {
        var step: RescueStep? = null
        for (x in brain.on(e, f)) when (x) {
            is Effect.Run -> step = x.step
            is Effect.Log -> report.add(x.line)
            Effect.ShowNoWorkingStream -> gaveUp = true
            else -> {}
        }
        return step
    }

    /** While the first source plays, with another site to go to. */
    private val on = Facts(playing = true, stillOn = true, hasOtherSite = true, canStartAgain = true, canGoBack = true)
    /** The same once a rescue took the picture away. */
    private val off = on.copy(playing = false, stillOn = false, canStartAgain = false)

    private fun play() { feed(Event.Start(0)); feed(Event.Picture(1_000)) }

    @Test fun aPlayingSourceIsStartedAgainBeforeAnythingElse() {
        val f = on.copy(hasReadyBackup = true, hasSitePage = true)
        for (failure in listOf(Failure.PIECES_FAILING, Failure.STALLED, Failure.STALL_STORM, Failure.GONE, Failure.SERVER_ERROR, Failure.DECODER, Failure.OTHER)) {
            val b = PlayerBrain()
            b.on(Event.Start(0)); b.on(Event.Picture(1_000))
            assertTrue("$failure", Effect.Run(RescueStep.START_AGAIN) in b.on(Event.Problem(failure, 90_000, connectionUp = true), f))
            assertEquals("$failure", 0, b.switches)
        }
        // The 2nd fall behind live too; the first one still just jumps to live.
        assertEquals(RescueStep.START_AGAIN, Ladder.next(Ladder.order(Failure.BEHIND_LIVE, behindLiveAgain = true), 0, f)!!.second)
        assertEquals(RescueStep.JUMP_TO_LIVE, Ladder.next(Ladder.order(Failure.BEHIND_LIVE), 0, f)!!.second)
    }

    @Test fun notWhenTheServerRefusesTheAddress() {
        for (f in listOf(Failure.REFUSED, Failure.EXPIRED_LINK, Failure.PIECES_REFUSED)) assertFalse("$f", RescueStep.START_AGAIN in Ladder.order(f))
    }

    @Test fun notBeforeThePicture() {
        feed(Event.Start(0))
        assertEquals(RescueStep.OTHER_SITE, feed(Event.Problem(Failure.NO_VIDEO, 30_000), on.copy(playing = false)))
        assertEquals(null, feed(Event.SwitchSlow(46_000, 15_000), off))
    }

    @Test fun theFreshStartWorks() {
        play()
        assertEquals(RescueStep.START_AGAIN, feed(Event.Problem(Failure.PIECES_FAILING, 90_000), on))
        feed(Event.Picture(92_500))
        assertEquals("Rescue worked: start this source again (picture after 2.5 s)", report.last())
        assertEquals(0, brain.switches)
        // Again soon after: it had its chance.
        assertEquals(RescueStep.OTHER_SITE, feed(Event.Problem(Failure.PIECES_FAILING, 150_000), on.copy(canStartAgain = false)))
    }

    @Test fun aFailedFreshStartLeavesTheChoiceAsItWas() {
        // The checked backup is still preferred to the page's next, unchecked source, as for any stream that was playing.
        play()
        feed(Event.Problem(Failure.STALLED, 90_000, connectionUp = true), on.copy(hasReadyBackup = true, hasNextSource = true))
        assertEquals(RescueStep.READY_BACKUP, feed(Event.StepEmpty(100_000), off.copy(hasReadyBackup = true, hasNextSource = true)))
        assertTrue(report.any { it == "Rescue: start this source again did not work" })
    }

    @Test fun aChoppyStreamIsNotLostToItsOwnFreshStart() {
        val alone = Facts(playing = true, stillOn = true, canStartAgain = true, canGoBack = true)
        play()
        assertEquals(RescueStep.START_AGAIN, feed(Event.Problem(Failure.STALL_STORM, 90_000), alone))
        assertEquals(RescueStep.RELOAD_PAGE, feed(Event.StepEmpty(100_000), alone.copy(playing = false, stillOn = false, canStartAgain = false)))
        assertFalse(gaveUp)
    }

    @Test fun aFailedJumpToLiveGoesOnToTheSameSourceAndThenOtherSites() {
        // Build 385 report, 2026-12-25 20:49:44: this ended in "nothing left to try".
        play()
        assertEquals(RescueStep.JUMP_TO_LIVE, feed(Event.Problem(Failure.BEHIND_LIVE, 59_000), on))
        assertEquals(RescueStep.START_AGAIN, feed(Event.StepEmpty(69_000), on))
        assertEquals(RescueStep.OTHER_SITE, feed(Event.StepEmpty(79_000), off.copy(reloadsLeft = false)))
        assertFalse(gaveUp)
    }

    @Test fun aSlowReplacementGoesBackToTheFirstSource() {
        play()
        feed(Event.Problem(Failure.PIECES_FAILING, 90_000), on)
        assertEquals(RescueStep.OTHER_SITE, feed(Event.StepEmpty(100_000), off))
        assertEquals(1, brain.switches)
        assertEquals(RescueStep.GO_BACK, feed(Event.SwitchSlow(115_000, 15_000), off))
        assertEquals("Rescue: another site's stream of this game has no picture after 15.0 s", report[report.size - 2])
        assertEquals(0, brain.switches)
        feed(Event.Picture(117_000))
        assertEquals("Rescue worked: go back to the source that was playing (picture after 2.0 s)", report.last())
        assertTrue(brain.state is State.Playing)
    }

    @Test fun ifGoingBackFailsTheReplacementGetsAllItsTime() {
        play()
        feed(Event.Problem(Failure.PIECES_FAILING, 90_000), on)
        feed(Event.StepEmpty(100_000), off)
        feed(Event.SwitchSlow(115_000, 15_000), off)
        assertEquals(RescueStep.OTHER_SITE, feed(Event.StepEmpty(125_000), off))
        assertEquals(1, brain.switches)
        assertEquals(null, feed(Event.SwitchSlow(140_000, 15_000), off)) // no second return
        feed(Event.Picture(150_000))
        assertTrue(brain.state is State.Playing)
    }

    @Test fun aReplacementWithNoStreamGoesBackBeforeGivingUp() {
        play()
        feed(Event.Problem(Failure.STALL_STORM, 90_000), on.copy(canStartAgain = false))
        assertEquals(RescueStep.GO_BACK, feed(Event.StepEmpty(95_000, "the other site has no stream now"), off.copy(hasOtherSite = false)))
        // ...and only when that fails too is there nothing left.
        feed(Event.StepEmpty(105_000), off.copy(hasOtherSite = false))
        assertTrue(gaveUp)
    }

    @Test fun otherReplacementsAreTriedBeforeGoingBack() {
        play()
        feed(Event.Problem(Failure.STALL_STORM, 90_000), on.copy(canStartAgain = false, hasSitePage = true))
        assertEquals(RescueStep.OTHER_SITE, feed(Event.StepEmpty(93_000), off))
    }

    @Test fun goingBackIsNotRepeatedWithinFiveMinutes() {
        play()
        val f = on.copy(canStartAgain = false)
        feed(Event.Problem(Failure.STALL_STORM, 90_000), f)
        assertEquals(RescueStep.GO_BACK, feed(Event.SwitchSlow(105_000, 15_000), off))
        feed(Event.Picture(107_000))
        assertEquals(RescueStep.OTHER_SITE, feed(Event.Problem(Failure.STALL_STORM, 200_000), f))
        assertEquals(null, feed(Event.SwitchSlow(215_000, 15_000), off))
        feed(Event.Picture(220_000))
        assertEquals(RescueStep.OTHER_SITE, feed(Event.Problem(Failure.STALL_STORM, 500_000), f))
        assertEquals(RescueStep.GO_BACK, feed(Event.SwitchSlow(515_000, 15_000), off))
    }

    @Test fun oneFreshStartPerSourceInFiveMinutes() {
        val s = FreshStarts()
        assertTrue(s.allowed("a", 1_000))
        s.note("a", 1_000)
        assertFalse(s.allowed("a", 200_000))
        assertTrue(s.allowed("b", 200_000))
        assertTrue(s.allowed("a", 301_000))
        s.note("b", 301_000); s.clear()
        assertTrue(s.allowed("b", 301_001))
    }
}
