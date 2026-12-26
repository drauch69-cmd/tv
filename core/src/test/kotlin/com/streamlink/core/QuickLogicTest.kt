package com.streamlink.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickLogicTest {
    private val now = 1_800_000_000_000L
    private fun item(n: Int, start: Long? = now + n * 60_000L, live: Boolean = false) =
        ListItem("Event $n", "", "https://site.example/e/$n", start, "", "", live, null)
    private val full = (1..10).map { item(it) }

    @Test
    fun sameEventsMatch() {
        assertTrue(QuickLogic.matches(full, full))
        assertTrue(QuickLogic.matches(full, full.reversed()))
        assertTrue(QuickLogic.matches(full, full.drop(1))) // 9 of 10
    }

    @Test
    fun missingEventsTimesOrLiveMarksDoNotMatch() {
        assertFalse(QuickLogic.matches(full, full.drop(2)))
        assertFalse(QuickLogic.matches(full, full.map { it.copy(startMillis = null) })) // times filled in by scripts
        val liveFull = full.map { it.copy(liveHint = true) }
        assertFalse(QuickLogic.matches(liveFull, full)) // live marks drawn by scripts
        assertTrue(QuickLogic.matches(full, liveFull))
        assertFalse(QuickLogic.matches(full, emptyList()))
        assertFalse(QuickLogic.matches(emptyList(), full))
        assertFalse(QuickLogic.matches(full, full + (11..20).map { item(it) })) // lots of extra junk rows
    }

    @Test
    fun espnGamesNeedOnlyTheirLinks() {
        val noTimes = full.map { it.copy(startMillis = null) }
        assertTrue(QuickLogic.matches(full, noTimes) { true }) // all ESPN games: times come from ESPN
        assertFalse(QuickLogic.matches(full, noTimes) { it.title == "Event 1" }) // 9 non-ESPN events lost their times
        assertFalse(QuickLogic.matches(full, full.drop(2)) { true }) // links still have to be there
    }

    @Test
    fun modeFollowsTheSavedVerdict() {
        assertEquals(QuickLogic.Mode.TEST, QuickLogic.mode(null, now))
        assertEquals(QuickLogic.Mode.QUICK, QuickLogic.mode(QuickLogic.Verdict(true, now - 60_000L), now))
        assertEquals(QuickLogic.Mode.TEST, QuickLogic.mode(QuickLogic.Verdict(true, now - QuickLogic.QUICK_RECHECK_MS), now))
        assertEquals(QuickLogic.Mode.FULL, QuickLogic.mode(QuickLogic.Verdict(false, now - 60_000L), now))
        assertEquals(QuickLogic.Mode.TEST, QuickLogic.mode(QuickLogic.Verdict(false, now - QuickLogic.BROWSER_RECHECK_MS), now))
    }

    @Test
    fun verdictRoundTrip() {
        val v = QuickLogic.Verdict(true, now)
        assertEquals(v, QuickLogic.decode(QuickLogic.encode(v)))
        assertEquals(QuickLogic.Verdict(false, 5L), QuickLogic.decode(QuickLogic.encode(QuickLogic.Verdict(false, 5L))))
        assertNull(QuickLogic.decode("b:5")) // written by builds up to 382, often after one hiccup: tested again
        assertNull(QuickLogic.decode("x:5"))
        assertNull(QuickLogic.decode(null))
        assertNull(QuickLogic.decode("q:abc"))
    }

    private val good = QuickLogic.Verdict(true, now - 60_000L)
    private fun learn(mode: QuickLogic.Mode, before: QuickLogic.Verdict?, end: QuickLogic.End, full: Boolean, same: Boolean = false, misses: Int = 1, scores: Boolean = true) =
        QuickLogic.learn(mode, before, end, full, same, misses, scores, now)

    @Test
    fun oneHiccupKeepsAQuickSiteQuick() {
        val q = QuickLogic.Mode.QUICK
        assertNull(learn(q, good, QuickLogic.End.NOTHING, full = false)) // no games on the page right now
        assertNull(learn(q, good, QuickLogic.End.NO_ANSWER, full = false)) // the Wi-Fi was away
        assertNull(learn(q, good, QuickLogic.End.NO_ANSWER, full = true)) // one timeout
        assertNull(learn(q, good, QuickLogic.End.NOTHING, full = true)) // one odd page
        assertNull(learn(q, good, QuickLogic.End.CLOSED, full = true, misses = 5))
        assertNull(learn(q, good, QuickLogic.End.FOUND, full = true))
    }

    @Test
    fun aSiteThatReallyChangedGoesToTheBrowser() {
        val q = QuickLogic.Mode.QUICK
        assertEquals(QuickLogic.Verdict(false, now), learn(q, good, QuickLogic.End.NOTHING, full = true, misses = 2))
        val v = learn(q, good, QuickLogic.End.NO_ANSWER, full = true, misses = 2)!! // plain downloads fail: browser, tested again soon
        assertFalse(v.quick)
        assertEquals(QuickLogic.Mode.FULL, QuickLogic.mode(v, now + QuickLogic.RETEST_MS - 1))
        assertEquals(QuickLogic.Mode.TEST, QuickLogic.mode(v, now + QuickLogic.RETEST_MS))
    }

    @Test
    fun aTestDecidesOnlyWhenItProvesSomething() {
        val t = QuickLogic.Mode.TEST
        assertEquals(QuickLogic.Verdict(true, now), learn(t, null, QuickLogic.End.FOUND, full = true, same = true))
        assertEquals(QuickLogic.Verdict(false, now), learn(t, null, QuickLogic.End.FOUND, full = true))
        assertEquals(QuickLogic.Verdict(false, now), learn(t, null, QuickLogic.End.NOTHING, full = true))
        assertNull(learn(t, null, QuickLogic.End.NOTHING, full = false)) // empty both ways
        assertNull(learn(t, null, QuickLogic.End.FOUND, full = true, scores = false)) // ESPN not loaded yet: can't compare times
        assertFalse(learn(t, null, QuickLogic.End.NO_ANSWER, full = true)!!.quick)
    }

    @Test
    fun theDailyRecheckOfAQuickSiteForgivesAHiccup() {
        val t = QuickLogic.Mode.TEST
        val old = QuickLogic.Verdict(true, now - QuickLogic.QUICK_RECHECK_MS)
        for (v in listOf(learn(t, old, QuickLogic.End.NOTHING, full = false), learn(t, old, QuickLogic.End.NO_ANSWER, full = true),
            learn(t, old, QuickLogic.End.FOUND, full = true, scores = false))) {
            assertEquals(QuickLogic.Mode.QUICK, QuickLogic.mode(v, now))
            assertEquals(QuickLogic.Mode.TEST, QuickLogic.mode(v, now + QuickLogic.RETEST_MS))
        }
        val differs = learn(t, old, QuickLogic.End.FOUND, full = true)!! // browser now, one more test in 2 h, then a week
        assertEquals(QuickLogic.Mode.FULL, QuickLogic.mode(differs, now))
        assertEquals(QuickLogic.Mode.TEST, QuickLogic.mode(differs, now + QuickLogic.RETEST_MS))
        assertEquals(QuickLogic.Verdict(false, now), learn(t, differs, QuickLogic.End.FOUND, full = true))
    }

    @Test
    fun scriptsAndRefreshAreRemoved() {
        val html = """<html><head><meta http-equiv="refresh" content="0;url=/ad"><script src="a.js"></script>
            <SCRIPT type="text/javascript">var x = "</div>";</SCRIPT><link rel="stylesheet" href="s.css"></head>
            <body><a class="card" href="/e/1">Game</a><script>ads()</script></body></html>"""
        val out = QuickLogic.stripScripts(html)
        assertFalse(out.contains("script", ignoreCase = true))
        assertFalse(out.contains("refresh"))
        assertTrue(out.contains("""<a class="card" href="/e/1">Game</a>"""))
        assertTrue(out.contains("s.css"))
    }
}
