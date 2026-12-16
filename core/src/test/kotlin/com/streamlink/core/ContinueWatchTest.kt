package com.streamlink.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ContinueWatchTest {
    private val now = 1_800_000_000_000L
    private val min = 60_000L
    private fun side(a: String) = TeamSide(a, a, a, a, a, "0", "")
    private fun folder(id: String, state: String = "in", streams: Int = 1): GameFolder {
        val g = Game(id, "nfl", now - 60 * min, state, "", 2, "5:00", side("A"), side("B"), "")
        return GameFolder(g, (1..streams).map { GameStream("l", "L", ListItem(id, "", "https://x/$id/$it", null, "", "", true, null)) })
    }
    private fun sports(vararg f: GameFolder) = listOf(SportFolders("nfl", f.toList(), emptyList()))

    @Test fun roundTrip() {
        assertEquals("g1" to 5L, ContinueWatch.decode(ContinueWatch.encode("g1", 5L)))
        assertNull(ContinueWatch.decode(""))
        assertNull(ContinueWatch.decode("g1|x"))
    }

    @Test fun picksTheLiveGamePlayedRecently() {
        assertEquals("a", ContinueWatch.pick(sports(folder("a"), folder("b")), "a" to now - 30 * min, now)?.game?.id)
    }

    @Test fun notWhenOldEndedOrWithoutStreams() {
        assertNull(ContinueWatch.pick(sports(folder("a")), "a" to now - 3 * 60 * min, now))
        assertNull(ContinueWatch.pick(sports(folder("a", state = "post")), "a" to now - min, now))
        assertNull(ContinueWatch.pick(sports(folder("a", streams = 0)), "a" to now - min, now))
        assertNull(ContinueWatch.pick(sports(folder("a")), null, now))
    }
}
