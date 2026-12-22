package com.streamlink.core.rescue

import com.streamlink.core.rescue.PlayerBrain.Effect
import com.streamlink.core.rescue.PlayerBrain.Event
import com.streamlink.core.rescue.PlayerBrain.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rescue from start to finish, the way the player wires it: downloads go into [LoadWatch], its verdict and the
 * player error name a [Failure], [PlayerBrain] picks steps from the [Ladder], and the step's result comes back as
 * StepEmpty or Picture. The other rescue tests check each piece alone; these check that the pieces fit together and
 * that the report lines read as the story of what happened.
 */
class RescueFlowTest {
    private val brain = PlayerBrain()
    private val report = mutableListOf<String>()
    private val ran = mutableListOf<RescueStep>()
    private var gaveUp = false
    private var checkedConnection = 0

    private fun feed(e: Event, facts: Facts = Facts()) {
        for (fx in brain.on(e, facts)) when (fx) {
            is Effect.Log -> report.add(fx.line)
            is Effect.Run -> ran.add(fx.step)
            Effect.ShowNoWorkingStream -> gaveUp = true
            Effect.CheckConnection -> checkedConnection++
            Effect.KeepPlaying -> {}
        }
    }

    @Test fun failingPiecesWhilePlayingMoveToABackupThenTheSitesOtherPage() {
        val watch = LoadWatch()
        feed(Event.Start(0))
        watch.note(LoadWatch.Kind.PLAYLIST, "list.example.st", ok = true, http = null, now = 500)
        watch.note(LoadWatch.Kind.PIECE, "pieces.example.st", ok = true, http = null, now = 900)
        feed(Event.Picture(1_000))

        // A piece fails, then the playlist still loads: the pieces are the problem, not the stream.
        watch.note(LoadWatch.Kind.PIECE, "pieces.example.st", ok = false, http = null, now = 30_000)
        watch.note(LoadWatch.Kind.PLAYLIST, "list.example.st", ok = true, http = null, now = 31_000)
        assertTrue(watch.pieceOnlyProblem())
        val failure = if (watch.pieceOnlyProblem()) Failure.PIECES_FAILING else Failure.STALLED
        val facts = Facts(playing = true, pieceOnlyProblem = true, pieceHostDiffers = watch.pieceHostDiffers(), hasReadyBackup = true, hasSitePage = true, hasOtherSite = true)

        feed(Event.Problem(failure, 32_000), facts)
        assertEquals(listOf(RescueStep.READY_BACKUP), ran)
        // A second problem while the backup is being tried is ignored (one rescue at a time).
        feed(Event.Problem(Failure.STALLED, 33_000, connectionUp = true), facts)
        assertEquals(listOf(RescueStep.READY_BACKUP), ran)

        feed(Event.StepEmpty(40_000, "backup did not play"), facts)
        assertEquals(listOf(RescueStep.READY_BACKUP, RescueStep.SITE_PAGE), ran)
        feed(Event.Picture(42_500))

        assertTrue(brain.state is State.Playing)
        assertEquals(2, brain.switches)
        assertEquals(
            listOf(
                "Failure: video pieces failing (while playing)",
                "Rescue: switch to a ready backup",
                "Rescue: switch to a ready backup found nothing: backup did not play",
                "Rescue: this site's other page",
                "Rescue worked: this site's other page (picture after 2.5 s)",
            ),
            report,
        )
    }

    @Test fun refusedBeforeThePictureWalksEnginesAndReferersThenTheNextSource() {
        val watch = LoadWatch()
        feed(Event.Start(0))
        watch.note(LoadWatch.Kind.PLAYLIST, "list.example.st", ok = true, http = null, now = 100)
        watch.note(LoadWatch.Kind.PIECE, "pieces.example.st", ok = false, http = 403, now = 200)
        watch.note(LoadWatch.Kind.PLAYLIST, "list.example.st", ok = true, http = null, now = 300)
        assertTrue(watch.pieceHostDiffers())

        val failure = Failure.of(ErrorGroup.NETWORK, http = 403, brokenSecure = false, tunnelSuspect = false, playing = false, signedAddress = false)
        assertEquals(Failure.REFUSED, failure)
        var facts = Facts(
            http = 403, pieceHostDiffers = watch.pieceHostDiffers(), pieceHostOnStandard = true, usingStandardNetworking = true,
            moreReferers = true, hasNextSource = true,
        )
        feed(Event.Problem(failure, 400), facts)
        assertEquals(RescueStep.PIECE_ENGINE, ran.last())

        // Each step that did not help changes what the player knows; the brain moves on down the ladder.
        facts = facts.copy(pieceHostOnStandard = false)
        feed(Event.StepEmpty(2_000), facts)
        assertEquals(RescueStep.CHROME_ENGINE, ran.last())
        facts = facts.copy(usingStandardNetworking = false)
        feed(Event.StepEmpty(4_000), facts)
        assertEquals(RescueStep.NEXT_REFERER, ran.last())
        facts = facts.copy(moreReferers = false)
        feed(Event.StepEmpty(6_000), facts)
        assertEquals(RescueStep.NEXT_SOURCE, ran.last())
        feed(Event.Picture(7_000))

        assertEquals(listOf(RescueStep.PIECE_ENGINE, RescueStep.CHROME_ENGINE, RescueStep.NEXT_REFERER, RescueStep.NEXT_SOURCE), ran)
        assertEquals(1, brain.switches)
        assertEquals("Failure: server refused (before the picture)", report.first())
        assertEquals("Rescue worked: next source on this page (picture after 1.0 s)", report.last())
    }

    @Test fun afterThreeAutomaticSwitchesTheNextFailureShowsNoWorkingStream() {
        val everything = Facts(playing = true, hasReadyBackup = true, hasSitePage = true, hasOtherSite = true, hasNextSource = true)
        feed(Event.Start(0))
        feed(Event.Picture(1_000))
        var t = 1_000L
        repeat(PlayerBrain.MAX_SWITCHES) {
            t += 120_000
            feed(Event.Problem(Failure.STALL_STORM, t), everything)
            feed(Event.Picture(t + 2_000))
        }
        assertEquals(PlayerBrain.MAX_SWITCHES, brain.switches)
        assertTrue(!gaveUp)

        feed(Event.Problem(Failure.STALL_STORM, t + 200_000), everything)
        assertTrue(gaveUp)
        assertTrue(brain.state is State.Failed)
        assertEquals("Rescue: nothing left to try", report.last())
        // Never the site's own player, never a fourth switch.
        assertEquals(PlayerBrain.MAX_SWITCHES, ran.size)
    }

    @Test fun aStallWithTheInternetDownWaitsForItThenReloads() {
        val facts = Facts(playing = true)
        feed(Event.Start(0))
        feed(Event.Picture(1_000))
        feed(Event.Problem(Failure.STALLED, 90_000, connectionUp = false), facts)
        assertTrue(brain.state is State.WaitingForNetwork)
        assertTrue(ran.isEmpty())

        feed(Event.Connection(up = false, now = 100_000), facts)
        assertEquals(2, checkedConnection)
        assertTrue(ran.isEmpty())

        feed(Event.Connection(up = true, now = 105_000), facts)
        assertEquals(listOf(RescueStep.RELOAD_PAGE), ran)
        feed(Event.Picture(108_000))
        assertTrue(brain.state is State.Playing)
        assertEquals(
            listOf(
                "Failure: stalled (while playing)",
                "The internet looks down; waiting for it before trying anything",
                "The internet is back after 15.0 s",
                "Rescue: reload the page",
                "Rescue worked: reload the page (picture after 3.0 s)",
            ),
            report,
        )
    }

    @Test fun reloadsAreLimitedUntilAMinuteOfGoodPlay() {
        val facts = Facts(playing = true)
        feed(Event.Start(0))
        feed(Event.Picture(1_000))
        // Two quick stalls use both reloads...
        feed(Event.Problem(Failure.STALLED, 70_000, connectionUp = true), facts); feed(Event.Picture(72_000))
        feed(Event.Problem(Failure.STALLED, 80_000, connectionUp = true), facts); feed(Event.Picture(82_000))
        assertEquals(listOf(RescueStep.RELOAD_PAGE, RescueStep.RELOAD_PAGE), ran)
        // ...a third within a minute of good play gives up rather than reload forever.
        feed(Event.Problem(Failure.STALLED, 90_000, connectionUp = true), facts)
        assertTrue(gaveUp)

        // In a fresh watch, a minute of good play makes the next stall a fresh problem with its reloads back.
        val other = PlayerBrain()
        other.on(Event.Start(0)); other.on(Event.Picture(1_000))
        other.on(Event.Problem(Failure.STALLED, 70_000, connectionUp = true), facts); other.on(Event.Picture(72_000))
        other.on(Event.Problem(Failure.STALLED, 80_000, connectionUp = true), facts); other.on(Event.Picture(82_000))
        val fx = other.on(Event.Problem(Failure.STALLED, 82_000 + PlayerBrain.FRESH_AFTER_MS + 1, connectionUp = true), facts)
        assertTrue(fx.contains(Effect.Run(RescueStep.RELOAD_PAGE)))
    }

    @Test fun aChoppyStreamWithNothingToSwitchToKeepsPlaying() {
        val alone = Facts(playing = true, stillOn = true)
        feed(Event.Start(0))
        feed(Event.Picture(1_000))
        val fx = brain.on(Event.Problem(Failure.STALL_STORM, 100_000), alone)
        assertTrue(Effect.KeepPlaying in fx)
        assertTrue(Effect.ShowNoWorkingStream !in fx)
        assertTrue(brain.state is State.Playing)
        assertEquals(0, brain.switches)
        // A real stop later is still handled.
        assertTrue(Effect.Run(RescueStep.RELOAD_PAGE) in brain.on(Event.Problem(Failure.STALLED, 130_000, connectionUp = true), alone))
    }

    @Test fun aChoppyStreamStillPrefersABackupAndGivesUpOnceItWasReplaced() {
        feed(Event.Start(0))
        feed(Event.Picture(1_000))
        feed(Event.Problem(Failure.STALL_STORM, 100_000), Facts(playing = true, stillOn = true, hasReadyBackup = true))
        assertEquals(listOf(RescueStep.READY_BACKUP), ran)
        // The backup took the player over and failed: there is no picture left to stay on.
        feed(Event.StepEmpty(105_000), Facts(playing = false, stillOn = false))
        assertTrue(gaveUp)
    }
}
