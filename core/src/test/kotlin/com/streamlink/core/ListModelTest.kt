package com.streamlink.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListModelTest {
    private val now = 1_800_000_000_000L
    private val min = 60_000L
    private val hour = 60 * min

    private fun item(title: String, start: Long?, live: Boolean = false) =
        ListItem(title, "", "https://example.com/$title", start, "", "", live, null)

    @Test fun statusRules() {
        assertEquals(ListStatus.LIVE, ListStatus.of(item("a", null, live = true), now))
        assertEquals(ListStatus.LIVE, ListStatus.of(item("a", now + 3 * hour, live = true), now)) // the page says live
        assertEquals(ListStatus.UNKNOWN, ListStatus.of(item("a", null), now))
        assertEquals(ListStatus.UPCOMING, ListStatus.of(item("a", now + 31 * min), now))
        assertEquals(ListStatus.SOON, ListStatus.of(item("a", now + 30 * min), now))
        assertEquals(ListStatus.SOON, ListStatus.of(item("a", now + 1), now))
        assertEquals(ListStatus.LIVE, ListStatus.of(item("a", now), now))
        assertEquals(ListStatus.LIVE, ListStatus.of(item("a", now - 4 * hour + 1), now))
        assertEquals(ListStatus.FINISHED, ListStatus.of(item("a", now - 4 * hour), now))
        assertEquals(ListStatus.FINISHED, ListStatus.of(item("a", now - 9 * hour), now))
    }

    @Test fun staleLiveMarkerStopsCountingAfterFourHours() {
        // some sites leave "LIVE" up for hours after the game; the marker counts only until 4 h after the start
        assertEquals(ListStatus.LIVE, ListStatus.of(item("a", now - 2 * hour, live = true), now))
        assertEquals(ListStatus.LIVE, ListStatus.of(item("a", now - 4 * hour + 1, live = true), now))
        assertEquals(ListStatus.FINISHED, ListStatus.of(item("a", now - 6 * hour, live = true), now))
        assertEquals(ListStatus.LIVE, ListStatus.of(item("a", now - 30 * hour, live = true), now)) // listed for a day: always on
        assertEquals(ListStatus.LIVE, ListStatus.of(item("a", null, live = true), now)) // no start time: trust the marker
    }

    @Test fun sortOrder() {
        val items = listOf(
            item("finishedOld", now - 10 * hour),
            item("upLater", now + 5 * hour),
            item("unknown1", null),
            item("soon", now + 10 * min),
            item("finishedNew", now - 5 * hour),
            item("liveByTime", now - 1 * hour),
            item("upSooner", now + 2 * hour),
            item("liveHint", null, live = true),
            item("unknown2", null),
        )
        val order = ListStatus.sorted(items, now).map { it.title }
        assertEquals(
            listOf("liveByTime", "liveHint", "soon", "upSooner", "upLater", "unknown1", "unknown2", "finishedNew", "finishedOld"),
            order,
        )
    }

    @Test fun sortEmpty() {
        assertTrue(ListStatus.sorted(emptyList(), now).isEmpty())
    }

    // ---- recipes ----







    // ---- extractor output -> ListResult ----

    @Test fun miniJsonBasics() {
        val v = MiniJson.parse("""{"a":[1,2.5,"x\né\"",true,false,null],"b":{}}""") as Map<*, *>
        assertEquals(listOf(1.0, 2.5, "x\né\"", true, false, null), v["a"])
        assertEquals("héllo", MiniJson.parse("\"h\\u00e9llo\""))
    }


    @Test fun alwaysOnRules() {
        assertEquals(ListStatus.LIVE, ListStatus.of(item("a", now - 3 * hour), now))
        assertEquals(ListStatus.FINISHED, ListStatus.of(item("a", now - 10 * hour), now))
        assertEquals(ListStatus.FINISHED, ListStatus.of(item("a", now - 24 * hour), now)) // exactly 24 h: still finished
        assertEquals(ListStatus.LIVE, ListStatus.of(item("a", now - 24 * hour - 1), now))
        assertEquals(ListStatus.LIVE, ListStatus.of(item("a", now - 3 * 24 * hour), now)) // a channel
        assertTrue(ListStatus.isAlwaysOn(now - 3 * 24 * hour, now))
        assertFalse(ListStatus.isAlwaysOn(now - 10 * hour, now))
    }
}
