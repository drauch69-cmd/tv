package com.streamlink.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class ScoresTest {
    private val base = 1_800_000_000_000L
    private val min = 60_000L
    private val hour = 60 * min

    // ---- fixtures ----

    private fun jTeam(ha: String, d: String, s: String, a: String, l: String, n: String, score: String = "0", rec: String? = null): String {
        val r = if (rec == null) "" else ""","records":[{"summary":"$rec"}]"""
        return """{"homeAway":"$ha","score":"$score","team":{"displayName":"$d","shortDisplayName":"$s","abbreviation":"$a","location":"$l","name":"$n"}$r}"""
    }

    private fun jEvent(id: String, date: String, state: String, detail: String, comps: String, bcast: String = ""): String =
        """{"id":"$id","date":"$date","competitions":[{"competitors":[$comps]$bcast}],"status":{"displayClock":"8:42","period":3,"type":{"state":"$state","shortDetail":"$detail"}}}"""

    private fun feed(vararg events: String) = """{"events":[${events.joinToString(",")}]}"""

    private fun ts(d: String, s: String, a: String, l: String, n: String, score: String = "0", rec: String = "") =
        TeamSide(d, s, a, l, n, score, rec)

    private fun game(id: String, league: String, away: TeamSide, home: TeamSide, start: Long = base,
                     state: String = "pre", detail: String = "", period: Int = 0, clock: String = "", bc: String = "") =
        Game(id, league, start, state, detail, period, clock, home, away, bc)

    private val wsh = ts("Washington Commanders", "Commanders", "WSH", "Washington", "Commanders", "24", "3-5-1")
    private val nyg = ts("New York Giants", "Giants", "NYG", "New York", "Giants", "21", "5-3-1")
    private val nyj = ts("New York Jets", "Jets", "NYJ", "New York", "Jets")
    private val buf = ts("Buffalo Bills", "Bills", "BUF", "Buffalo", "Bills")
    private val chi = ts("Chicago Bears", "Bears", "CHI", "Chicago", "Bears")
    private val det = ts("Detroit Lions", "Lions", "DET", "Detroit", "Lions")

    private fun nflDay() = listOf(game("1", "nfl", wsh, nyg), game("2", "nfl", buf, nyj), game("3", "nfl", chi, det))

    // ---- parse ----

    @Test fun parsesFields() {
        val json = feed(
            jEvent("401", "2026-11-13T01:15Z", "in", "Q3 - 8:42",
                jTeam("away", "Washington Commanders", "Commanders", "WSH", "Washington", "Commanders", "24", "3-5-1") + "," +
                    jTeam("home", "New York Giants", "Giants", "NYG", "New York", "Giants", "21", "5-3-1"),
                bcast = ""","broadcasts":[{"names":["Prime Video"]}]"""),
            jEvent("402", "2026-11-13T02:00:30Z", "pre", "11/13 - 7:00 PM EST",
                jTeam("away", "Buffalo Bills", "Bills", "BUF", "Buffalo", "Bills") + "," +
                    jTeam("home", "New York Jets", "Jets", "NYJ", "New York", "Jets")),
        )
        val games = ScoreParse.parse(json, "nfl")
        assertEquals(2, games.size)
        val g = games[0]
        assertEquals("401", g.id)
        assertEquals("nfl", g.league)
        assertEquals(Instant.parse("2026-11-13T01:15:00Z").toEpochMilli(), g.startMillis)
        assertEquals("in", g.state)
        assertEquals("Q3 - 8:42", g.shortDetail)
        assertEquals(3, g.period)
        assertEquals("8:42", g.clock)
        assertEquals("WSH", g.away.abbr)
        assertEquals("24", g.away.score)
        assertEquals("3-5-1", g.away.record)
        assertEquals("New York", g.home.location)
        assertEquals("Giants", g.home.nickname)
        assertEquals("Prime Video", g.broadcast)
        assertEquals(Instant.parse("2026-11-13T02:00:30Z").toEpochMilli(), games[1].startMillis)
    }

    @Test fun missingRecordsAndBroadcastsAreEmpty() {
        val json = feed(jEvent("1", "2026-11-13T01:15Z", "pre", "x",
            jTeam("away", "A Team", "A", "AAA", "A", "Team") + "," + jTeam("home", "B Team", "B", "BBB", "B", "Team")))
        val g = ScoreParse.parse(json, "cfb").single()
        assertEquals("", g.away.record)
        assertEquals("", g.broadcast)
    }


    @Test fun badJsonGivesEmpty() {
        assertEquals(emptyList<Game>(), ScoreParse.parse("not json at all", "nfl"))
        assertEquals(emptyList<Game>(), ScoreParse.parse("""{"nothing":1}""", "nfl"))
        assertEquals(emptyList<Game>(), ScoreParse.parse("", "nfl"))
    }

    @Test fun malformedEventIsSkipped() {
        val good = jEvent("9", "2026-11-13T01:15Z", "post", "Final",
            jTeam("away", "A Team", "A", "AAA", "A", "Team") + "," + jTeam("home", "B Team", "B", "BBB", "B", "Team"))
        val json = """{"events":[{"id":"1"},{"id":"2","date":"garbage","competitions":[]},"oops",null,$good]}"""
        val games = ScoreParse.parse(json, "nfl")
        assertEquals(listOf("9"), games.map { it.id })
    }

    // ---- NFL matching ----

    @Test fun nflTitlesMatch() {
        val games = nflDay()
        for (t in listOf("Commanders vs Giants", "WSH @ NYG", "Washington Commanders at New York Giants", "Giants v Commanders | Week 11")) {
            assertEquals(t, "1", ScoreMatch.find(t, base, games)?.id)
        }
    }

    @Test fun oneTeamAloneIsNotAGame() {
        assertNull(ScoreMatch.find("Giants", base, nflDay()))
    }

    @Test fun sharedLocationUsesNicknames() {
        val games = nflDay() // Giants and Jets both play: "New York" is ambiguous
        assertEquals("1", ScoreMatch.find("Commanders at New York Giants", base, games)?.id)
        assertEquals("2", ScoreMatch.find("Bills vs NY Jets", base, games)?.id)
        assertNull(ScoreMatch.find("New York vs Commanders", base, games))
    }

    @Test fun wholeWordsOnly() {
        val games = nflDay()
        assertNull(ScoreMatch.find("Bearsville Festival vs Lions", base, games))
        assertNull(ScoreMatch.find("LAB vs Giantsville", base, games))
    }

    @Test fun accentsAndPunctuationAreIgnored() {
        assertEquals("3", ScoreMatch.find("CHÍ. Bears — Detroit Lions!", base, nflDay())?.id)
    }

    // ---- CFB matching ----

    private val tigers = ts("Auburn Tigers", "Auburn", "AUB", "Auburn", "Tigers")
    private val bulldogs = ts("Georgia Bulldogs", "Georgia", "UGA", "Georgia", "Bulldogs")
    private val lsu = ts("LSU Tigers", "LSU", "LSU", "LSU", "Tigers")
    private val msBulldogs = ts("Mississippi State Bulldogs", "Mississippi State", "MSST", "Mississippi State", "Bulldogs")
    private val osu = ts("Ohio State Buckeyes", "Ohio State", "OSU", "Ohio State", "Buckeyes")
    private val mich = ts("Michigan Wolverines", "Michigan", "MICH", "Michigan", "Wolverines")
    private val msu = ts("Michigan State Spartans", "Michigan State", "MSU", "Michigan State", "Spartans")
    private val tam = ts("Texas A&M Aggies", "Texas A&M", "TAMU", "Texas A&M", "Aggies")
    private val tex = ts("Texas Longhorns", "Texas", "TEX", "Texas", "Longhorns")

    @Test fun cfbNicknamePairMatchesWhenUnique() {
        val games = listOf(game("a", "cfb", tigers, bulldogs), game("b", "cfb", osu, mich))
        assertEquals("a", ScoreMatch.find("Tigers vs Bulldogs", base, games)?.id)
        assertEquals("a", ScoreMatch.find("Georgia vs Auburn", base, games)?.id)
    }

    @Test fun cfbAmbiguousNicknamesNeedStartTime() {
        val g1 = game("a", "cfb", tigers, bulldogs, start = base)
        val g2 = game("b", "cfb", lsu, msBulldogs, start = base + 4 * hour)
        val games = listOf(g1, g2)
        assertNull(ScoreMatch.find("Tigers vs Bulldogs", base + 2 * hour, games)) // neither within 90 min
        assertNull(ScoreMatch.find("Tigers vs Bulldogs", null, games))
        assertEquals("a", ScoreMatch.find("Tigers vs Bulldogs", base + 10 * min, games)?.id)
        assertEquals("b", ScoreMatch.find("Tigers vs Bulldogs", base + 4 * hour - 30 * min, games)?.id)
    }

    @Test fun cfbTwoSameDayNoStartTimeIsNull() {
        val games = listOf(game("a", "cfb", tigers, bulldogs), game("b", "cfb", lsu, msBulldogs))
        assertNull(ScoreMatch.find("Tigers vs Bulldogs", null, games))
    }

    @Test fun cfbMichiganStateNotConfusedWithMichigan() {
        val games = listOf(game("a", "cfb", osu, mich), game("b", "cfb", msu, tex))
        assertEquals("a", ScoreMatch.find("Ohio State vs Michigan", base, games)?.id)
        assertEquals("b", ScoreMatch.find("Michigan State vs Texas", base, games)?.id)
        // "Michigan" inside "Michigan State" must not make Ohio State vs Michigan a match
        assertNull(ScoreMatch.find("Ohio State vs Michigan State", base, games))
    }

    @Test fun cfbAmpersandNameMatches() {
        val games = listOf(game("a", "cfb", tam, tex))
        assertEquals("a", ScoreMatch.find("Texas A&M at Texas", base, games)?.id)
        assertEquals("a", ScoreMatch.find("TAMU vs TEX", base, games)?.id)
    }

    // ---- day rule ----

    @Test fun gameTwoDaysAwayIsIgnored() {
        val games = listOf(game("1", "nfl", wsh, nyg, start = base + 48 * hour))
        assertNull(ScoreMatch.find("Commanders vs Giants", base, games))
        assertEquals("1", ScoreMatch.find("Commanders vs Giants", base + 40 * hour, games)?.id)
        assertEquals("1", ScoreMatch.find("Commanders vs Giants", null, games)?.id)
    }

    // ---- text ----

    private fun live() = game("1", "nfl", wsh, nyg, state = "in", detail = "Q3 - 8:42", period = 3, clock = "8:42", bc = "Prime Video")






    // ---- NBA ----

    private val lalS = ts("Los Angeles Lakers", "Lakers", "LAL", "Los Angeles", "Lakers")
    private val lacS = ts("Los Angeles Clippers", "Clippers", "LAC", "Los Angeles", "Clippers")
    private val bos = ts("Boston Celtics", "Celtics", "BOS", "Boston", "Celtics")
    private val den = ts("Denver Nuggets", "Nuggets", "DEN", "Denver", "Nuggets")



    @Test fun nbaTeamNamesMatch() {
        val games = listOf(game("n1", "nba", bos, lalS), game("n2", "nba", den, lacS))
        assertEquals("n1", ScoreMatch.find("Lakers vs Celtics", base, games)?.id)
        assertEquals("n1", ScoreMatch.find("Celtics at Los Angeles Lakers", base, games)?.id)
    }

    @Test fun nbaSharedLocationIsIgnored() {
        val games = listOf(game("n1", "nba", bos, lalS), game("n2", "nba", den, lacS))
        assertNull(ScoreMatch.find("Los Angeles vs Boston", base, games))
        assertEquals("n2", ScoreMatch.find("Clippers vs Nuggets", base, games)?.id)
    }

    private val lal = ts("Los Angeles Lakers", "Lakers", "LAL", "Los Angeles", "Lakers", "88", "10-4")
    private val lac = ts("LA Clippers", "Clippers", "LAC", "LA", "Clippers")
    private val cha = ts("Charlotte Hornets", "Hornets", "CHA", "Charlotte", "Hornets", "80", "5-9")
    private val nyk = ts("New York Knicks", "Knicks", "NY", "New York", "Knicks", "99", "")
    private val tor = ts("Toronto Raptors", "Raptors", "TOR", "Toronto", "Raptors", "101", "")
    private val bkn = ts("Brooklyn Nets", "Nets", "BKN", "Brooklyn", "Nets")
    private val lalB = ts("Los Angeles Lakers", "Lakers", "LAL", "Los Angeles", "Lakers")
    private val lacB = ts("Los Angeles Clippers", "Clippers", "LAC", "Los Angeles", "Clippers")
    private val phx = ts("Phoenix Suns", "Suns", "PHX", "Phoenix", "Suns")
    private val utah = ts("Utah Jazz", "Jazz", "UTA", "Utah", "Jazz")

    private fun nbaEvent(id: String, date: String, state: String, detail: String, period: Int, clock: String,
                         away: String, home: String) =
        """{"id":"$id","date":"$date","competitions":[{"competitors":[$away,$home]}],"status":{"displayClock":"$clock","period":$period,"type":{"state":"$state","name":"X","shortDetail":"$detail"}}}"""


    @Test fun nbaMatchesByTeamNames() {
        val games = listOf(
            game("1", "nba", cha, lal, state = "in"),
            game("2", "nba", tor, nyk),
            game("3", "nba", phx, utah),
        )
        assertEquals("1", ScoreMatch.find("Los Angeles Lakers vs Charlotte Hornets", null, games)?.id)
        assertEquals("2", ScoreMatch.find("Knicks vs Raptors", null, games)?.id)
        assertEquals("1", ScoreMatch.find("Lakers @ Hornets live", null, games)?.id)
        // a title naming only one team matches nothing
        assertNull(ScoreMatch.find("Lakers highlights", null, games))
    }

    @Test fun sharedNbaCityDoesNotMatchWhenBothTeamsPlay() {
        val games = listOf(game("1", "nba", cha, lalB), game("2", "nba", phx, lacB))
        assertNull(ScoreMatch.find("Los Angeles vs Charlotte", null, games))
        assertEquals("1", ScoreMatch.find("Lakers vs Charlotte", null, games)?.id)
        assertEquals("2", ScoreMatch.find("Phoenix Suns vs Los Angeles Clippers", null, games)?.id)
        // with only one LA team playing, the bare city is fine
        assertEquals("1", ScoreMatch.find("Los Angeles vs Charlotte", null, listOf(game("1", "nba", cha, lalB)))?.id)
    }

    @Test fun newYorkAndBrooklynAreTold() {
        val games = listOf(game("1", "nba", bkn, nyk), game("2", "nba", tor, lalB))
        assertEquals("1", ScoreMatch.find("Brooklyn vs New York", null, games)?.id)
        assertEquals("1", ScoreMatch.find("Nets vs Knicks", null, games)?.id)
    }

    @Test fun nflAndNbaSameDayDoNotConfuse() {
        // NFL has two New York teams; NBA has one. Cities are judged per league.
        val games = nflDay() + listOf(game("10", "nba", tor, nyk))
        assertEquals("10", ScoreMatch.find("Knicks vs Raptors", null, games)?.id)
        assertEquals("10", ScoreMatch.find("New York vs Toronto", null, games)?.id) // NBA New York is not ambiguous
        assertNull(ScoreMatch.find("New York vs Buffalo", null, games)) // NFL New York still is
        assertEquals("2", ScoreMatch.find("Bills vs Jets", null, games)?.id)
        // two LA teams in the NBA do not block an NFL name
        val mixed = listOf(game("1", "nfl", chi, ts("Los Angeles Rams", "Rams", "LAR", "Los Angeles", "Rams")),
            game("2", "nba", cha, lalB), game("3", "nba", phx, lacB))
        assertEquals("1", ScoreMatch.find("Los Angeles vs Chicago", null, mixed)?.id)
    }


}
