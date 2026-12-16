package com.streamlink.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteSuggestTest {
    private val now = 1_800_000_000_000L
    private val hour = 60 * 60 * 1000L

    @Test
    fun movedToGivesTheNewHostWhenTheLandedSiteDiffers() {
        assertEquals("newsite.to", SiteSuggest.movedTo("https://oldsite.to/lists/a", "https://newsite.to/lists/a"))
    }

    @Test
    fun movedToIsNullOnTheSameSiteAndIgnoresWww() {
        assertNull(SiteSuggest.movedTo("https://oldsite.to/a", "https://oldsite.to/b?x=1"))
        assertNull(SiteSuggest.movedTo("https://www.oldsite.to/a", "https://oldsite.to/a"))
    }

    @Test
    fun movedToIsNullWhenAnAddressHasNoHost() {
        assertNull(SiteSuggest.movedTo("not a link", "https://newsite.to/"))
        assertNull(SiteSuggest.movedTo("https://oldsite.to/", ""))
        assertNull(SiteSuggest.movedTo("https://oldsite.to/", "   "))
    }

    @Test
    fun notWorkingNeedsThreeBadReadsAndADay() {
        assertTrue(SiteSuggest.notWorking(3, now - 24 * hour, now))
        assertTrue(SiteSuggest.notWorking(7, now - 30 * hour, now))
        assertFalse(SiteSuggest.notWorking(2, now - 48 * hour, now))
        assertFalse(SiteSuggest.notWorking(3, now - 23 * hour, now))
        assertFalse(SiteSuggest.notWorking(0, 0L, now))
    }

    @Test
    fun putThenAllReadsTheEntry() {
        val doc = SiteSuggest.put(null, "oldsite.to", SiteSuggest.MOVED, "newsite.to", now)
        val all = SiteSuggest.all(doc)
        assertEquals(listOf(SiteSuggest.Entry("oldsite.to", "moved", "newsite.to", now)), all)
    }

    @Test
    fun putReplacesTheSitesEarlierSuggestion() {
        val a = SiteSuggest.put(null, "oldsite.to", SiteSuggest.MOVED, "newsite.to", now)
        val b = SiteSuggest.put(a, "oldsite.to", SiteSuggest.BROKEN, "", now + 5)
        assertEquals(listOf(SiteSuggest.Entry("oldsite.to", "broken", "", now + 5)), SiteSuggest.all(b))
    }

    @Test
    fun removeDropsOnlyThatSite() {
        var doc = SiteSuggest.put(null, "a.to", SiteSuggest.BROKEN, "", now)
        doc = SiteSuggest.put(doc, "b.to", SiteSuggest.MOVED, "c.to", now)
        doc = SiteSuggest.remove(doc, "a.to")
        assertEquals(listOf(SiteSuggest.Entry("b.to", "moved", "c.to", now)), SiteSuggest.all(doc))
    }

    @Test
    fun removeOfAMissingSiteKeepsTheRest() {
        val doc = SiteSuggest.put(null, "a.to", SiteSuggest.BROKEN, "", now)
        assertEquals(1, SiteSuggest.all(SiteSuggest.remove(doc, "zzz.to")).size)
    }

    @Test
    fun brokenOrEmptyDocumentsReadAsEmpty() {
        assertTrue(SiteSuggest.all(null).isEmpty())
        assertTrue(SiteSuggest.all("").isEmpty())
        assertTrue(SiteSuggest.all("{not json").isEmpty())
        assertTrue(SiteSuggest.all("[1,2,3]").isEmpty())
    }

    @Test
    fun putOnABrokenDocumentStartsFresh() {
        val doc = SiteSuggest.put("{oops", "a.to", SiteSuggest.BROKEN, "", now)
        assertEquals(listOf(SiteSuggest.Entry("a.to", "broken", "", now)), SiteSuggest.all(doc))
    }

    @Test
    fun removeOnABrokenDocumentGivesEmptyJson() {
        assertTrue(SiteSuggest.all(SiteSuggest.remove("garbage", "a.to")).isEmpty())
    }
}
