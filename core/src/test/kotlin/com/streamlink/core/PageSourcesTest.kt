package com.streamlink.core

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull

class PageSourcesTest {
    @Test fun notDoneIsNull() {
        assertNull(PageSources.parse("{\"started\":true}"))
        assertNull(PageSources.parse("{\"done\":false}"))
        assertNull(PageSources.parse(null))
        assertNull(PageSources.parse("null"))
    }

    @Test fun parsesDoubleEncodedAnswer() {
        val inner = "{\"done\":true,\"urls\":[{\"url\":\"https://a.test/w?s=2\",\"label\":\"Two\",\"index\":2},{\"url\":\"javascript:x\",\"label\":\"\",\"index\":3}]}"
        val raw = "\"" + inner.replace("\"", "\\\"") + "\""
        val f = PageSources.parse(raw)!!
        assertEquals(1, f.size)
        assertEquals("https://a.test/w?s=2", f[0].url)
        assertEquals(2, f[0].index)
    }

    @Test fun pickSkipsThePageAndRepeatsAndLabelsBlanks() {
        val found = listOf(
            PageSources.Found("https://a.test/w?s=1", "One", 1),
            PageSources.Found("https://a.test/w?s=1#x", "Again", 1),
            PageSources.Found("https://a.test/w?s=2", " ", 2),
            PageSources.Found("https://a.test/w?s=3", "Three", 3),
        )
        val got = PageSources.pick("https://a.test/w?s=1", found, listOf("https://a.test/w?s=3/"))
        assertEquals(listOf("Source 1" to "https://a.test/w?s=2"), got)
    }
}
