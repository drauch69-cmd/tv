package com.streamlink.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadStartRuleTest {
    private val keep = HeadStartRule.KEEP_MS

    @Test fun looksOnceWhileRunningOrReady() {
        val r = HeadStartRule()
        assertTrue(r.shouldLook("a", null, null, 0, 10))
        assertFalse(r.shouldLook("a", "a", null, 0, 10))
        assertTrue(r.shouldLook("b", "a", null, 0, 10))
        assertFalse(r.shouldLook("a", null, "a", 10, 10 + keep - 1))
        assertTrue(r.shouldLook("a", null, "a", 10, 10 + keep))
    }

    @Test fun aPageWithNoStreamIsNotSearchedAgainOnEveryRedraw() {
        val r = HeadStartRule()
        r.missed("a", 1_000)
        assertFalse(r.shouldLook("a", null, null, 0, 1_500))
        assertTrue(r.shouldLook("b", null, null, 0, 1_500))
        assertTrue(r.shouldLook("a", null, null, 0, 1_000 + keep))
    }
}
