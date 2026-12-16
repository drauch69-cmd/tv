package com.streamlink.core

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StallStormTest {


    @Test fun fourStallsInAMinuteIsAStorm() {
        val s = StallStorm()
        assertFalse(s.note(0)); assertFalse(s.note(10_000)); assertFalse(s.note(20_000))
        assertTrue(s.note(30_000))
        assertFalse(s.note(31_000)) // counting starts again
    }

    @Test fun spreadOutStallsAreNot() {
        val s = StallStorm()
        assertFalse(s.note(0)); assertFalse(s.note(30_000)); assertFalse(s.note(65_000)); assertFalse(s.note(100_000))
    }

}
