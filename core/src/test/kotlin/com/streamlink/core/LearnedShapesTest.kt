package com.streamlink.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LearnedShapesTest {
    @Test fun mergeKeepsNewestFirstWithoutRepeats() {
        assertEquals(listOf("b", "a"), LearnedShapes.merge(listOf("a", "b"), "b"))
        assertEquals(listOf("e", "a", "b", "c"), LearnedShapes.merge(listOf("a", "b", "c", "d"), "e"))
    }

    @Test fun onlyRealListsTeach() {
        assertTrue(LearnedShapes.worthKeeping("div.row", 0.6, 3, byRecipe = false))
        assertFalse(LearnedShapes.worthKeeping("div.row", 0.4, 3, byRecipe = false))
        assertFalse(LearnedShapes.worthKeeping("div.row", 1.0, 1, byRecipe = false))
        assertFalse(LearnedShapes.worthKeeping("div.row", 1.0, 5, byRecipe = true))
        assertFalse(LearnedShapes.worthKeeping("", 1.0, 5, byRecipe = false))
    }

    @Test fun encodesAndSurvivesJunk() {
        assertEquals(listOf("a", "b"), LearnedShapes.decode(LearnedShapes.encode(listOf("a", "b"))))
        assertEquals(emptyList<String>(), LearnedShapes.decode("nope"))
        assertEquals("site.example", LearnedShapes.key("WWW.Site.Example."))
    }
}
