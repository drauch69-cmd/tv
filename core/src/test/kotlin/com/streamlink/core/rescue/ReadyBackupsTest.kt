package com.streamlink.core.rescue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ReadyBackupsTest {
    private val all = listOf("a", "b", "c", "d", "e")

    @Test fun checksAFewOthersNeverThePlayingOne() {
        assertEquals(listOf("a", "c", "d"), ReadyBackups().toCheck(all, "b"))
    }

    @Test fun picksTheFirstFreshOneOtherThanPlaying() {
        val r = ReadyBackups(freshMs = 100)
        r.record("a", true, 0)
        r.record("c", true, 50)
        assertEquals("c", r.pick(all, "a", 60))
        assertNull(r.pick(all, "a", 200)) // c went stale
    }

    @Test fun aFailedCheckTakesItBack() {
        val r = ReadyBackups()
        r.record("b", true, 0)
        r.record("b", false, 10)
        assertFalse(r.isReady("b", 20))
        r.record("c", true, 0); r.clear()
        assertNull(r.pick(all, "a", 1))
    }
}
