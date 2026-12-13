package com.streamlink.tv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Quick (30 s) score checks around kickoff, not only once ESPN says "in" (2026-12-13). */
class ScoreCadenceTest {
    private val now = 10_000_000_000L
    private val min = 60_000L
    private val a = TeamSide("Detroit Lions", "Lions", "DET", "Detroit", "Lions", "0", "")
    private val b = TeamSide("Tennessee Titans", "Titans", "TEN", "Tennessee", "Titans", "0", "")
    private fun game(start: Long, state: String) = Game("1", "nfl", start, state, "", 0, "", a, b, "")

    @Test fun liveGameIsQuick() = assertTrue(ScoreFeed.quickChecks(listOf(game(now - 90 * min, "in")), now))

    @Test fun kickoffSoonOrJustPastIsQuick() {
        assertTrue(ScoreFeed.quickChecks(listOf(game(now + 10 * min, "pre")), now))
        assertTrue(ScoreFeed.quickChecks(listOf(game(now - 1 * min, "pre")), now)) // past start, ESPN not updated yet
        assertTrue(ScoreFeed.quickChecks(listOf(game(now - 60 * min, "pre")), now))
    }

    @Test fun otherwiseSlow() {
        assertFalse(ScoreFeed.quickChecks(emptyList(), now))
        assertFalse(ScoreFeed.quickChecks(listOf(game(now + 11 * min, "pre")), now))
        assertFalse(ScoreFeed.quickChecks(listOf(game(now - 61 * min, "pre")), now)) // stuck "not started": back to slow
        assertFalse(ScoreFeed.quickChecks(listOf(game(now - 3 * 60 * min, "post")), now))
    }
}
