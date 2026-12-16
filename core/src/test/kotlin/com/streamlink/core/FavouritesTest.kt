package com.streamlink.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class FavouritesTest {
    private val now = Instant.parse("2026-11-15T20:00:00Z").toEpochMilli()
    private val min = 60_000L

    private fun side(abbr: String, score: Int, name: String = "Team $abbr") =
        TeamSide(name, abbr, abbr, abbr, abbr, score.toString(), "5-4")

    private fun game(id: String, away: TeamSide, home: TeamSide, period: Int, clock: String, league: String = "nfl") =
        Game(id, league, now - 120 * min, "in", "", period, clock, home, away, "", statusName = "STATUS_IN_PROGRESS")

    private fun folder(g: Game) =
        GameFolder(g, listOf(GameStream("l", "L", ListItem(g.id, "", "https://x/${g.id}", null, "", "", true, null))))

    private fun sports(vararg f: GameFolder) = f.groupBy { it.game.league }.map { (lg, gs) -> SportFolders(lg, gs, emptyList()) }

    @Test fun keyIsSportAndAbbreviation() {
        assertEquals("nfl:det", Favourites.key("nfl", side("DET", 0)))
        assertEquals("cbb:some school", Favourites.key("cbb", TeamSide("Some School", "", "", "", "", "0", "")))
    }

    @Test fun hasMatchesEitherSideInTheSameSportOnly() {
        val g = game("a", side("DET", 7), side("GB", 3), 2, "5:00")
        assertTrue(Favourites.has(g, setOf("nfl:gb")))
        assertFalse(Favourites.has(g, setOf("nba:gb")))
        assertFalse(Favourites.has(g, emptySet()))
    }

    @Test fun teamsAreListedOnceByName() {
        val gs = listOf(game("a", side("B", 0), side("A", 0), 1, ""), game("b", side("A", 0), side("C", 0), 1, ""),
            game("c", side("X", 0), side("Y", 0), 1, "", league = "nba"))
        assertEquals(listOf("Team A", "Team B", "Team C"), Favourites.teams(gs, "nfl").map { it.name })
    }

    @Test fun toggleAddsRemovesAndCaps() {
        assertEquals(listOf("a", "b"), Favourites.toggle(listOf("a"), "b", true))
        assertEquals(listOf("a"), Favourites.toggle(listOf("a", "b"), "b", false))
        assertEquals(listOf("a"), Favourites.toggle(listOf("a"), "a", true))
        assertEquals(Favourites.MAX, Favourites.toggle((1..40).map { "k$it" }, "new", true).size)
    }

    @Test fun favouriteGameLeadsTheFeaturedCardEvenIfDull() {
        val close = folder(game("close", side("A", 21), side("B", 21), 4, "1:00"))
        val dull = folder(game("dull", side("DET", 35), side("C", 3), 3, "9:00"))
        val st = FeaturedPick.State()
        assertEquals("close", FeaturedPick.choose(sports(close, dull), now, false, st)!!.folder.game.id)
        val p = FeaturedPick.choose(sports(close, dull), now + min, false, st, favs = setOf("nfl:det"))!!
        assertEquals("dull", p.folder.game.id)
        assertEquals("favourite", p.reason)
    }

    @Test fun favouriteBasketballGameBeatsFootball() {
        val fb = folder(game("fb", side("A", 21), side("B", 21), 4, "1:00"))
        val bb = folder(game("bb", side("LAL", 50), side("BOS", 52), 2, "4:00", league = "nba"))
        assertEquals("bb", FeaturedPick.choose(sports(fb, bb), now, false, FeaturedPick.State(), favs = setOf("nba:lal"))!!.folder.game.id)
    }

    @Test fun favouriteComesFirstInLiveGames() {
        val a = folder(game("a", side("A", 21), side("B", 21), 4, "1:00"))
        val b = folder(game("b", side("LAL", 50), side("BOS", 52), 2, "4:00", league = "nba"))
        assertEquals(listOf("a", "b"), LiveGames.sample(sports(a, b)).map { it.game.id })
        assertEquals(listOf("b", "a"), LiveGames.sample(sports(a, b), favs = setOf("nba:bos")).map { it.game.id })
    }
}
