package com.streamlink.core

import org.junit.Assert.assertEquals
import org.junit.Test
import com.streamlink.core.PictureWatch.Verdict

class PictureWatchTest {
    @Test fun movingPictureIsFine() {
        val w = PictureWatch()
        for (s in 0..20) assertEquals(Verdict.OK, w.sample(s * 2_000L, true, s * 2_000L, s * 120L, s * 94L, true))
    }

    @Test fun stuckPositionIsFrozenAfterSixSeconds() {
        // Build 377: first frame shown, then the position never moved.
        val w = PictureWatch()
        assertEquals(Verdict.OK, w.sample(0, true, 100, null, null, true))
        assertEquals(Verdict.OK, w.sample(2_000, true, 100, null, null, true))
        assertEquals(Verdict.OK, w.sample(4_000, true, 120, null, null, true))
        assertEquals(Verdict.FROZEN, w.sample(6_000, true, 120, null, null, true))
    }

    @Test fun pauseIsNotAFreeze() {
        val w = PictureWatch()
        for (s in 0..10) assertEquals(Verdict.OK, w.sample(s * 2_000L, s % 3 != 2, 100, null, null, true))
        // ...and a long pause, then playing again, starts a fresh window.
        assertEquals(Verdict.OK, w.sample(30_000, false, 100, null, null, true))
        assertEquals(Verdict.OK, w.sample(32_000, true, 100, null, null, true))
        assertEquals(Verdict.OK, w.sample(34_000, true, 100, null, null, true))
    }

    @Test fun soundStoppingWhileVideoKeepsComingIsCaught() {
        // Sports' rule: 40+ video frames, at most 2 audio frames over ~4 s (the position may still creep).
        val w = PictureWatch()
        assertEquals(Verdict.OK, w.sample(0, true, 0, 0, 50, true))
        assertEquals(Verdict.OK, w.sample(2_000, true, 600, 30, 51, true))
        assertEquals(Verdict.AUDIO_STARVED, w.sample(4_000, true, 1_200, 60, 52, true))
    }

    @Test fun soundCheckOnlyForLiveStreams() {
        val w = PictureWatch()
        assertEquals(Verdict.OK, w.sample(0, true, 0, 0, 50, false))
        assertEquals(Verdict.OK, w.sample(2_000, true, 600, 30, 50, false))
        assertEquals(Verdict.OK, w.sample(4_000, true, 1_200, 60, 50, false))
    }

    @Test fun jumpBackStartsAFreshWindow() {
        // A jump back to live (position goes backwards) is movement, not a freeze.
        val w = PictureWatch()
        assertEquals(Verdict.OK, w.sample(0, true, 50_000, null, null, true))
        assertEquals(Verdict.OK, w.sample(2_000, true, 52_000, null, null, true))
        assertEquals(Verdict.OK, w.sample(4_000, true, 10_000, null, null, true))
        assertEquals(Verdict.OK, w.sample(6_000, true, 12_000, null, null, true))
    }
}
