package com.streamlink.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListParseTest {
    private val now = 1_800_000_000_000L

    @Test fun recipeParsing() {
        val json = """{"sites":[
            {"host":"WWW.Example.com","item":"li.ev","title":"h3","subtitle":".org","time":"time","link":"a.more","section":"h2","live":".live"},
            {"host":"other.org","item":"div.row"},
            {"host":"","item":"x"},
            {"item":"y"},
            {"host":"noitem.com"},
            "junk", 7, null
          ], "_example": {"host": "ignored.com", "item": "z"}}"""
        val r = ListRecipe.parse(json)
        assertEquals(2, r.size)
        assertEquals("example.com", r[0].host)
        assertEquals("li.ev", r[0].item)
        assertEquals("h3", r[0].title)
        assertEquals("a.more", r[0].link)
        assertEquals(".live", r[0].live)
        assertNull(r[1].title)
        assertNull(r[1].section)
    }


    @Test fun badRecipeJsonNeverCrashes() {
        for (bad in listOf("", "{", "[]", "null", "{\"sites\": 5}", "{\"sites\": [", "not json", "{\"sites\":[{\"host\":1,\"item\":2}]}", "\u0000")) {
            assertTrue(bad, ListRecipe.parse(bad).isEmpty())
        }
        assertTrue(ListRecipe.parse("{\"sites\": []}").isEmpty())
    }


    @Test fun recipeMatchesHostOrParentDomain() {
        val r = ListRecipe.parse("""{"sites":[{"host":"example.com","item":"a"},{"host":"live.example.com","item":"b"}]}""")
        assertEquals("a", ListRecipe.match(r, "example.com")?.item)
        assertEquals("a", ListRecipe.match(r, "www.example.com")?.item)
        assertEquals("a", ListRecipe.match(r, "events.example.com")?.item)
        assertEquals("b", ListRecipe.match(r, "live.example.com")?.item) // most specific wins
        assertEquals("b", ListRecipe.match(r, "x.live.example.com")?.item)
        assertNull(ListRecipe.match(r, "notexample.com"))
        assertEquals("a", ListRecipe.match(r, "example.org")?.item) // same site name on another ending (site moves, 2026-11-22)
        assertNull(ListRecipe.match(r, "other.org"))
        assertNull(ListRecipe.match(r, null))
    }


    @Test fun shippedRecipesFileIsValid() {
        val text = java.io.File("../recipes.json").takeIf { it.exists() }?.readText() ?: return
        val root = MiniJson.parse(text) as Map<*, *>
        // every entry in "sites" must parse (none silently skipped); the "_example" is documentation, not a recipe
        assertEquals((root["sites"] as List<*>).size, ListRecipe.parse(text).size)
    }


    @Test fun recipeZoneOnlyEntries() {
        val r = ListRecipe.parse("""{"sites":[
            {"host":"utc.example","zone":"UTC"},
            {"host":"both.example","item":"li","zone":"Europe/London"},
            {"host":"bad.example","zone":"Not/AZone"},
            {"host":"off.example","zone":"+01:00"}
          ]}""")
        assertEquals(listOf("utc.example", "both.example", "off.example"), r.map { it.host })
        assertNull(r[0].item)
        assertEquals(java.time.ZoneId.of("UTC"), r[0].zone)
        assertEquals("li", r[1].item)
        assertEquals(java.time.ZoneId.of("Europe/London"), r[1].zone)
        assertNull(ListRecipe.zoneOf(""))
        assertNull(ListRecipe.zoneOf(null))
        assertFalse(r[0].toJson().contains("\"item\""))
    }


    @Test fun recipeZoneReadsUnlabelledTimes() {
        // 8:00 PM with no zone label, read as UTC; a labelled time keeps its own zone
        val json = """{"items":[
            {"url":"https://a.example/1","title":"A vs B","timeText":"Jan 15 8:00 PM"},
            {"url":"https://a.example/2","title":"C vs D","timeText":"Jan 15 8:00 PM ET"}]}"""
        val utc = java.time.ZoneId.of("UTC")
        val ex = ListParse.extraction(json, "https://a.example/", null, now = now, zone = utc)
        val t1 = ex.result.items[0].startMillis!!
        val t2 = ex.result.items[1].startMillis!!
        assertEquals(20, java.time.Instant.ofEpochMilli(t1).atZone(utc).hour)
        assertEquals(20, java.time.Instant.ofEpochMilli(t2).atZone(java.time.ZoneId.of("America/New_York")).hour)
    }


    @Test fun extractionBecomesResult() {
        val zone = java.time.ZoneId.of("America/Chicago")
        val nowMs = java.time.ZonedDateTime.of(2026, 11, 17, 12, 0, 0, 0, zone).toInstant().toEpochMilli()
        val json = """{"pageTitle":"Things","pageUrl":"https://ex.com/list","method":"automatic","debug":"d","noLink":0,"items":[
          {"title":"Pottery","subtitle":"Clay","url":"https://ex.com/e/1","timeText":"Tue, Nov 24 • 6:30 PM","datetime":"","section":"","liveHint":false,"imageUrl":null},
          {"title":"Match","subtitle":"","url":"https://ex.com/e/2","timeText":"20:00","datetime":"","section":"Friday, December 4, 2026","liveHint":true,"imageUrl":"https://ex.com/i.png"},
          {"title":"Ad","subtitle":"","url":"https://ads.bad/x","timeText":"","datetime":"","section":"","liveHint":false,"imageUrl":null},
          {"title":"Bad scheme","subtitle":"","url":"javascript:void(0)","timeText":"","datetime":"","section":"","liveHint":false,"imageUrl":null},
          {"title":"","subtitle":"","url":"https://ex.com/e/3","timeText":"","datetime":"","section":"","liveHint":false,"imageUrl":null}
        ]}"""
        val ex = ListParse.extraction(json, "https://fallback", null, nowMs, zone) { it == "ads.bad" }
        val r = ex.result
        assertEquals("d", ex.debug)
        assertEquals("https://ex.com/list", r.pageUrl)
        assertEquals("automatic", r.method)
        assertEquals(2, r.items.size)
        assertEquals(java.time.ZonedDateTime.of(2026, 11, 24, 18, 30, 0, 0, zone).toInstant().toEpochMilli(), r.items[0].startMillis)
        assertEquals(java.time.ZonedDateTime.of(2026, 12, 4, 20, 0, 0, 0, zone).toInstant().toEpochMilli(), r.items[1].startMillis)
        assertTrue(r.items[1].liveHint)
        assertEquals("https://ex.com/i.png", r.items[1].imageUrl)
        assertNull(r.items[0].imageUrl)
        val rec = ListParse.extraction(json.replace("\"automatic\"", "\"recipe\""), "x", "ex.com", nowMs, zone) { false }
        assertEquals("recipe:ex.com", rec.result.method)
    }
}
