package com.streamlink.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteScoresTest {
    @Test fun countsPicturesFailuresAndMedian() {
        var j = "{}"
        j = SiteScores.record(j, "Alpha", 1, 3000)
        j = SiteScores.record(j, "alpha", 2, null)
        j = SiteScores.record(j, "alpha", 3, 1000)
        j = SiteScores.record(j, "alpha", 4, 9000)
        val r = SiteScores.rows(j).single()
        assertEquals("alpha", r.site)
        assertEquals(4, r.plays)
        assertEquals(3, r.pictures)
        assertEquals(1, r.failures)
        assertEquals(3000L, r.medianMs)
        assertEquals(75, r.percent)
        assertEquals(4L, r.lastAt)
        assertTrue(r.lastOk)
    }

    @Test fun keepsOnlyRecentPlays() {
        var j = "{}"
        repeat(SiteScores.KEEP) { j = SiteScores.record(j, "s", it.toLong(), null) }
        repeat(5) { j = SiteScores.record(j, "s", 100L + it, 2000) }
        val r = SiteScores.rows(j).single()
        assertEquals(SiteScores.KEEP, r.plays)
        assertEquals(5, r.pictures)
    }

    @Test fun dropsLeastRecentSiteWhenFull() {
        var j = "{}"
        for (i in 0..SiteScores.MAX_SITES) j = SiteScores.record(j, "site$i", i.toLong(), 1000)
        val sites = SiteScores.rows(j).map { it.site }
        assertEquals(SiteScores.MAX_SITES, sites.size)
        assertFalse("site0" in sites)
    }

    @Test fun allFailedHasNoMedianAndBadInputIsEmpty() {
        val r = SiteScores.rows(SiteScores.record("not json", "x", 5, null)).single()
        assertNull(r.medianMs)
        assertFalse(r.lastOk)
        assertTrue(SiteScores.rows("garbage").isEmpty())
    }

    @Test fun historyNewestFirstCappedAndReplacesSamePlay() {
        var j = "[]"
        for (i in 1..30) j = PlayHistory.add(j, PlayHistory.Entry(i.toLong(), "g$i", "ok", "t$i"))
        var l = PlayHistory.list(j)
        assertEquals(PlayHistory.KEEP, l.size)
        assertEquals(30L, l.first().at)
        j = PlayHistory.add(j, PlayHistory.Entry(30, "g30", "no stream", "newer"))
        l = PlayHistory.list(j)
        assertEquals(PlayHistory.KEEP, l.size)
        assertEquals("newer", l.first().text)
        assertEquals(1, l.count { it.at == 30L })
    }
}
