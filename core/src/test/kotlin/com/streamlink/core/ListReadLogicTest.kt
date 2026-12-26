package com.streamlink.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListReadLogicTest {
    private val now = 1_800_000_000_000L
    private val min = 60_000L

    private fun item(url: String, start: Long? = null, title: String = "T $url", time: String = "") =
        ListItem(title, "", url, start, time, "", false, null)

    // ---- A1 ----

    @Test fun heavyFilesByAcceptHeader() {
        assertTrue(ListReadLogic.isHeavy("image/avif,image/webp,image/*,*/*;q=0.8", "/x", false))
        assertTrue(ListReadLogic.isHeavy("font/woff2", "/f", false))
        assertTrue(ListReadLogic.isHeavy("video/mp4", "/v", false))
        assertTrue(ListReadLogic.isHeavy("audio/*", "/a", false))
        assertFalse(ListReadLogic.isHeavy("text/html,application/xhtml+xml", "/page", false))
        assertFalse(ListReadLogic.isHeavy("*/*", "/app.js", false))
        assertFalse(ListReadLogic.isHeavy("text/css,*/*;q=0.1", "/site.css", false))
        assertFalse(ListReadLogic.isHeavy(null, null, false))
    }

    @Test fun heavyFilesByExtension() {
        for (p in listOf("/a/logo.PNG", "/x.jpg?v=2", "/f/font.woff2", "/i.svg#frag", "/s/seg.ts", "/p/list.m3u8", "/fav.ico")) {
            assertTrue(p, ListReadLogic.isHeavy("*/*", p, false))
        }
        for (p in listOf("/api/events", "/app.js", "/style.css", "/png/list", "/data.json", "/")) {
            assertFalse(p, ListReadLogic.isHeavy("*/*", p, false))
        }
    }

    @Test fun mainFrameIsNeverBlocked() {
        assertFalse(ListReadLogic.isHeavy("image/png", "/a.png", true))
    }

    // ---- A2 ----


    // ---- A3 ----

    @Test fun listLookRebuildsOnlyWhenRowsChange() {
        val a = listOf(ListReadLogic.RowKey("Live now", "u1", "LIVE|"), ListReadLogic.RowKey("Later", "u2", "UPCOMING|"))
        val look = ListReadLogic.listLook(a)
        assertTrue(ListReadLogic.needsRebuild(null, look))
        assertFalse(ListReadLogic.needsRebuild(look, ListReadLogic.listLook(a.toList())))
        // order, section or status change -> rebuild
        assertTrue(ListReadLogic.needsRebuild(look, ListReadLogic.listLook(a.reversed())))
        assertTrue(ListReadLogic.needsRebuild(look, ListReadLogic.listLook(listOf(a[0], a[1].copy(section = "Starting soon")))))
        assertTrue(ListReadLogic.needsRebuild(look, ListReadLogic.listLook(listOf(a[0], a[1].copy(look = "LIVE|")))))
        assertTrue(ListReadLogic.needsRebuild(look, ListReadLogic.listLook(a.take(1))))
    }

    // ---- B2 ----

    @Test fun freshSkip() {

        assertFalse(ListReadLogic.skipFresh(ListReadLogic.Reason.MANUAL, now - 1_000, now))
        assertTrue(ListReadLogic.skipFresh(ListReadLogic.Reason.OPEN, now - 10_000, now))
        assertTrue(ListReadLogic.skipFresh(ListReadLogic.Reason.OPEN, now - ListReadLogic.FRESH_MS + 1, now))
        assertFalse(ListReadLogic.skipFresh(ListReadLogic.Reason.OPEN, now - ListReadLogic.FRESH_MS, now))
        assertTrue(ListReadLogic.skipFresh(ListReadLogic.Reason.TIMER, now - 30_000, now))
        assertFalse(ListReadLogic.skipFresh(ListReadLogic.Reason.TIMER, now - 90_000, now))
        assertFalse(ListReadLogic.skipFresh(ListReadLogic.Reason.OPEN, null, now)) // never read
        assertFalse(ListReadLogic.skipFresh(ListReadLogic.Reason.OPEN, 0L, now))
        assertFalse(ListReadLogic.skipFresh(ListReadLogic.Reason.OPEN, now + 60_000, now)) // clock moved back
    }

    @Test fun queueMergesDuplicates() {
        val q = LinkedHashMap<String, Boolean>()
        assertTrue(ListReadLogic.merge(q, null, "a", false))
        assertTrue(ListReadLogic.merge(q, null, "b", false))
        assertFalse(ListReadLogic.merge(q, null, "a", false))
        assertEquals(listOf("a", "b"), q.keys.toList())
        assertFalse(q["a"]!!)
        assertFalse(ListReadLogic.merge(q, null, "a", true)) // still one entry, now manual, same place
        assertTrue(q["a"]!!)
        assertEquals(listOf("a", "b"), q.keys.toList())
        assertFalse(ListReadLogic.merge(q, "c", "c", true)) // being read now
        assertNull(q["c"])
    }

    // ---- B3 ----

    @Test fun nextReadDelay() {
        assertEquals(5 * min, ListReadLogic.nextReadDelay(emptyList(), now))
        assertEquals(5 * min, ListReadLogic.nextReadDelay(listOf(item("a"), item("b", now + 3 * 60 * min)), now))
        assertEquals(90_000L, ListReadLogic.nextReadDelay(listOf(item("a", now + 14 * min)), now))
        assertEquals(90_000L, ListReadLogic.nextReadDelay(listOf(item("a", now - 9 * min)), now))
        assertEquals(5 * min, ListReadLogic.nextReadDelay(listOf(item("a", now - 11 * min)), now)) // ESPN drives Live/Final
        assertEquals(5 * min, ListReadLogic.nextReadDelay(listOf(item("a", now + 16 * min)), now))
        assertTrue(ListReadLogic.nextReadDelay(listOf(item("a", now)), now) >= ListReadLogic.MIN_READ_GAP_MS)
    }

    // ---- C2 ----

    @Test fun eventsKeyAndStable() {
        val a = listOf(item("u1", time = "8:00 PM"), item("u2"))
        val k = ListReadLogic.eventsKey(a)
        assertTrue(ListReadLogic.stable(k, ListReadLogic.eventsKey(a.toList())))
        assertFalse(ListReadLogic.stable(null, k))
        assertFalse(ListReadLogic.stable(k, ListReadLogic.eventsKey(listOf(a[0]))))
        assertFalse(ListReadLogic.stable(k, ListReadLogic.eventsKey(listOf(a[0].copy(timeText = "8:30 PM"), a[1]))))
        assertFalse(ListReadLogic.stable(k, ListReadLogic.eventsKey(listOf(a[0].copy(title = "Other"), a[1]))))
        assertFalse(ListReadLogic.stable("", ListReadLogic.eventsKey(emptyList()))) // two empty looks are not "stable"
        assertEquals(4, ListReadLogic.MAX_LOOKS)
    }

    @Test fun aLoadedQuietPageIsReadAndALoadingOneOnlyLookedAt() {
        val s = ListReadLogic.Step.WAIT; val look = ListReadLogic.Step.LOOK; val read = ListReadLogic.Step.READ
        assertEquals(s, ListReadLogic.step(0, false, 700, 0))
        assertEquals(s, ListReadLogic.step(1, true, 1_400, 0))
        assertEquals(read, ListReadLogic.step(2, true, 2_100, 0))
        assertEquals(look, ListReadLogic.step(2, false, 2_100, 0)) // menus are there, the list may be on its way
        assertEquals(look, ListReadLogic.step(9, false, 20_000, 0)) // never read as empty while loading
        assertEquals(look, ListReadLogic.step(0, true, 3_000, 0)) // a ticker keeps it changing
        assertEquals(look, ListReadLogic.step(0, true, 14_000, 3))
        assertEquals(read, ListReadLogic.step(0, true, 15_000, 0))
        assertEquals(read, ListReadLogic.step(0, false, 8_000, 4)) // events there, but a countdown changes every look
    }

    @Test fun theListOnScreenGoesFirst() {
        val q = listOf("a", "b", "c")
        assertEquals("a", ListReadLogic.pickNext(q, emptySet(), false) { false })
        assertEquals("c", ListReadLogic.pickNext(q, setOf("c"), false) { false })
        assertEquals("b", ListReadLogic.pickNext(q, setOf("c", "b"), false) { false })
        assertEquals("a", ListReadLogic.pickNext(q, setOf("x"), false) { false })
        assertEquals(null, ListReadLogic.pickNext(emptyList(), setOf("x"), false) { true })
    }

    @Test fun onlyListsWithoutABrowserGoDuringAHeadStart() {
        val q = listOf("a", "b", "c")
        assertEquals(null, ListReadLogic.pickNext(q, setOf("a"), true) { false })
        assertEquals("b", ListReadLogic.pickNext(q, setOf("a"), true) { it != "a" })
        assertEquals("c", ListReadLogic.pickNext(q, setOf("c"), true) { it != "a" })
    }

    @Test fun triesAfterABadReadAreSpacedOut() {
        assertEquals(0L, ListReadLogic.retryMs(0))
        assertEquals(2 * 60_000L, ListReadLogic.retryMs(1))
        assertEquals(5 * 60_000L, ListReadLogic.retryMs(2))
        assertEquals(0L, ListReadLogic.retryMs(3)) // the hold takes over
        assertTrue(ListReadLogic.backoffMs(3) > ListReadLogic.retryMs(2))
    }

    @Test fun noInternetIsNotTheListsFault() {
        fun r(e: String?) = ListResult("https://s.example/", "", emptyList(), "automatic", e)
        assertTrue(ListReadLogic.isOffline(r("Could not open the page (net::ERR_INTERNET_DISCONNECTED)")))
        assertFalse(ListReadLogic.isOffline(r("Could not open the page (net::ERR_CONNECTION_REFUSED)")))
        assertFalse(ListReadLogic.isOffline(r(null)))
    }
}
