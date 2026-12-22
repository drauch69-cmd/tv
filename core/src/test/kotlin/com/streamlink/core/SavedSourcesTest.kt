package com.streamlink.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedSourcesTest {
    private fun src(n: Int) = Source("https://s$n.example/live.m3u8?t=$n", mapOf("User-Agent" to "x$n"), listOf("https://page.example/$n"), "Source $n", mime = if (n == 2) "application/x-mpegURL" else "")

    @Test fun thePlayedStreamComesFirstAndTheOthersFollow() {
        val all = listOf(src(1), src(2), src(3))
        assertEquals(listOf(src(2), src(1), src(3)), SavedSources.decode(SavedSources.encode(all, src(2))))
    }

    @Test fun keepsAtMostSix() {
        val all = (1..10).map { src(it) }
        val back = SavedSources.decode(SavedSources.encode(all, src(9)))
        assertEquals(SavedSources.MAX, back.size)
        assertEquals(src(9), back.first())
    }

    @Test fun readsTheOldOneStreamFormAndNeverThrows() {
        val old = """{"url":"https://a.example/x.m3u8","label":"A","referers":["https://p.example/"],"headers":{"Origin":"https://p.example"}}"""
        val s = SavedSources.decode(old).single()
        assertEquals("https://a.example/x.m3u8", s.url)
        assertEquals(mapOf("Origin" to "https://p.example"), s.headers)
        for (bad in listOf("", "{}", "nonsense", "[1]")) assertTrue(SavedSources.decode(bad).isEmpty())
    }
}
