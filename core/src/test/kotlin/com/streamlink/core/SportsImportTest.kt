package com.streamlink.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SportsImportTest {
    private val xml = """<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <boolean name="prefetch" value="true" />
    <string name="lists">[{&quot;id&quot;:&quot;a1&quot;,&quot;name&quot;:&quot;Site &amp; Co&quot;,&quot;url&quot;:&quot;https://a.example/nfl&quot;,&quot;sports&quot;:[&quot;nfl&quot;],&quot;rank&quot;:1},{&quot;id&quot;:&quot;b2&quot;,&quot;name&quot;:&quot;B&quot;,&quot;url&quot;:&quot;https://b.example/&quot;,&quot;sports&quot;:[&quot;nba&quot;,&quot;cbb&quot;],&quot;rank&quot;:null}]</string>
    <string name="other">x</string>
</map>"""

    @Test fun readsListsFromSportsSettings() {
        val l = SportsImport.lists(xml)
        assertEquals(2, l.size)
        assertEquals("Site & Co", l[0].name)
        assertEquals(setOf("nfl"), l[0].sports)
        assertEquals(1, l[0].rank)
        assertEquals(setOf("nba", "cbb"), l[1].sports)
    }

    @Test fun notASettingsFileGivesNothing() {
        assertTrue(SportsImport.lists("<map></map>").isEmpty())
        assertTrue(SportsImport.lists("garbage").isEmpty())
    }

    @Test fun mergeSkipsSavedAddressesAndRenumbersClashingIds() {
        val mine = listOf(SavedList("a1", "Mine", "https://b.example"))
        var n = 0
        val m = SportsImport.merge(mine, SportsImport.lists(xml)) { "new${n++}" }
        assertEquals(1, m.added)
        assertEquals(1, m.skipped)
        assertEquals(listOf("a1", "new0"), m.lists.map { it.id })
        assertEquals("https://a.example/nfl", m.lists[1].url)
    }

    @Test fun unescapesNumericEntities() {
        assertEquals("a\nb é", SportsImport.unescape("a&#10;b &#xe9;"))
    }
}
