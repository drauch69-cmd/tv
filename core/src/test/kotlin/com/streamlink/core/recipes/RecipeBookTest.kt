package com.streamlink.core.recipes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RecipeBookTest {
    @Test fun theShippedRecipesFilePasses() {
        val f = listOf(File("../recipes.json"), File("recipes.json")).first { it.exists() }
        val c = RecipeBook.check(f.readText())
        assertTrue(c.usable)
        assertTrue(c.problems.toString(), c.problems.isEmpty())
        assertEquals(4, c.sites.size)
    }

    @Test fun brokenFileIsRefusedWhole() {
        assertFalse(RecipeBook.check("{\"sites\": [").usable)
        assertFalse(RecipeBook.check("{}").usable)
        assertFalse(RecipeBook.check(null).usable)
    }

    @Test fun badEntriesAreSkippedOthersKept() {
        val c = RecipeBook.check(
            """{"sites":[
              {"host":"good.example","item":"li"},
              {"item":"li"},
              {"host":"https://bad.example/"},
              {"host":"z.example","zone":"Mars/Base"},
              {"host":"h.example","habit":{"x":1.5}},
              {"host":"f.example","feed":{"items":"a"}},
              {"host":"good.example","item":"tr"},
              {"host":"t.example","itme":"li"}
            ]}""",
        )
        assertTrue(c.usable)
        assertEquals(listOf("good.example", "t.example"), c.sites.map { it.getString("host") })
        assertEquals(7, c.problems.size)
        assertTrue(c.problems.last().contains("unknown field \"itme\""))
    }

    @Test fun chooseKeepsTheLastGoodCopyWhenTheNewOneIsBroken() {
        val good = """{"sites":[{"host":"a.example"}]}"""
        assertEquals(good, RecipeBook.choose("{oops", good).first)
        val newer = """{"sites":[{"host":"b.example"}]}"""
        assertEquals(newer, RecipeBook.choose(newer, good).first)
        assertEquals(null, RecipeBook.choose("{oops", "also broken").first)
    }
}
