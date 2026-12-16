package com.streamlink.core.rescue

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FailureTallyTest {
    @Test fun countsPerDayAndKeepsSevenDays() {
        var doc: String? = null
        for (d in 1..9) doc = FailureTally.add(doc, "2026-12-0$d", "stalled")
        doc = FailureTally.add(doc, "2026-12-09", "stalled")
        val o = JSONObject(doc!!)
        assertEquals(7, o.length())
        assertEquals(2, o.getJSONObject("2026-12-09").getInt("stalled"))
        assertEquals(false, o.has("2026-12-01"))
    }

    @Test fun summaryAddsUpTheWindowBiggestFirst() {
        var doc = FailureTally.add(null, "2026-12-08", "link expired")
        doc = FailureTally.add(doc, "2026-12-09", "stalled")
        doc = FailureTally.add(doc, "2026-12-09", "stalled")
        doc = FailureTally.add(doc, "2026-11-01", "gone")
        assertEquals("Last 7 days: stalled 2, link expired 1 (2 days with trouble)",
            FailureTally.summary(doc, listOf("2026-12-09", "2026-12-08", "2026-12-07")))
        assertNull(FailureTally.summary("{}", listOf("2026-12-09")))
        assertNull(FailureTally.summary("junk", listOf("2026-12-09")))
    }
}
