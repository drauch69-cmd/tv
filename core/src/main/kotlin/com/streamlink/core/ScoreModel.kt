package com.streamlink.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** One side of a game, as ESPN names it. */
data class TeamSide(
    val displayName: String,  // "New York Giants"
    val shortName: String,    // "Giants"
    val abbr: String,         // "NYG"
    val location: String,     // "New York"
    val nickname: String,     // "Giants"
    val score: String,
    val record: String,
    /** ESPN's team logo address ("https://a.espncdn.com/i/teamlogos/…png"), or "" if ESPN sent none. */
    val logo: String = "",
    /** College poll rank 1-25 (ESPN curatedRank), null when unranked or not given. */
    val rank: Int? = null,
    /** ESPN conference id ("5" = Big Ten), "" if not given. */
    val conferenceId: String = "",
)

/** One NFL, college football, NBA or college basketball game from ESPN's scoreboard. */
data class Game(
    val id: String,
    val league: String,       // "nfl" | "cfb" | "nba" | "cbb"
    val startMillis: Long,
    val state: String,        // "pre" | "in" | "post"
    val shortDetail: String,  // "Final", "Q3 - 8:42", "Halftime", "11/22 - 7:15 PM EST"
    val period: Int,
    val clock: String,
    val home: TeamSide,
    val away: TeamSide,
    val broadcast: String,
    val statusName: String = "", // ESPN status.type.name, e.g. "STATUS_POSTPONED"
    /** Live chance the home team wins (0..1) from ESPN's last play, when ESPN sends it. */
    val homeWinProb: Double? = null,
    /** Pregame line for the home team (negative = home favored), when ESPN sends odds. */
    val homeSpread: Double? = null,
    /** Football: the team with the ball is inside the 20 (ESPN situation.isRedZone). */
    val redZone: Boolean = false,
    /** Every TV network ESPN lists (the [broadcast] text keeps only two). */
    val networks: List<String> = emptyList(),
    /** Where the game is played (ESPN competition venue), "" when not sent: "Chicago", "IL" (US state code), country. */
    val venueCity: String = "",
    val venueState: String = "",
    val venueCountry: String = "",
)

/** Reads ESPN's scoreboard JSON. Never throws. */
object ScoreParse {
    fun parse(json: String, league: String): List<Game> {
        val events = try { JSONObject(json).optJSONArray("events") } catch (_: Exception) { null } ?: return emptyList()
        val out = ArrayList<Game>()
        for (i in 0 until events.length()) {
            try {
                parseEvent(events.optJSONObject(i), league)?.let { out.add(it) }
            } catch (_: Exception) {
                // one malformed event is skipped
            }
        }
        return out
    }

    private fun str(o: JSONObject?, key: String): String = if (o == null || o.isNull(key)) "" else o.optString(key, "")

    private fun parseEvent(ev: JSONObject?, league: String): Game? {
        if (ev == null) return null
        val id = str(ev, "id")
        if (id.isBlank()) return null
        val comp = ev.optJSONArray("competitions")?.optJSONObject(0) ?: return null
        val competitors = comp.optJSONArray("competitors") ?: return null
        var home: TeamSide? = null
        var away: TeamSide? = null
        for (i in 0 until competitors.length()) {
            val c = competitors.optJSONObject(i) ?: continue
            val side = side(c) ?: continue
            when (str(c, "homeAway")) {
                "home" -> home = side
                "away" -> away = side
            }
        }
        if (home == null || away == null) return null
        val dateText = str(ev, "date").ifEmpty { str(comp, "date") }
        val start = parseDate(dateText) ?: return null
        val status = ev.optJSONObject("status") ?: comp.optJSONObject("status")
        val type = status?.optJSONObject("type")
        val state = str(type, "state").lowercase().let { if (it == "in" || it == "post") it else "pre" }
        var broadcast = ""
        var networks = emptyList<String>()
        val bs = comp.optJSONArray("broadcasts")
        if (bs != null) {
            val names = LinkedHashSet<String>()
            for (i in 0 until bs.length()) {
                val arr = bs.optJSONObject(i)?.optJSONArray("names") ?: continue
                val n = if (arr.length() > 0 && !arr.isNull(0)) arr.optString(0, "").trim() else ""
                if (n.isNotEmpty()) names.add(n)
            }
            broadcast = names.take(2).joinToString(" / ")
            networks = names.toList()
        }
        val situation = comp.optJSONObject("situation")
        val prob = situation?.optJSONObject("lastPlay")?.optJSONObject("probability")
        val homeWinProb = prob?.let { if (it.has("homeWinPercentage") && !it.isNull("homeWinPercentage")) it.optDouble("homeWinPercentage") else null }
            ?.takeIf { !it.isNaN() && it in 0.0..1.0 }
        val homeSpread = homeSpread(comp.optJSONArray("odds")?.optJSONObject(0), home.abbr)
        val address = comp.optJSONObject("venue")?.optJSONObject("address")
        return Game(
            id = id, league = league, startMillis = start, state = state,
            shortDetail = str(type, "shortDetail"),
            period = status?.optInt("period", 0) ?: 0,
            clock = str(status, "displayClock"),
            home = home, away = away, broadcast = broadcast,
            statusName = str(type, "name"),
            homeWinProb = homeWinProb,
            homeSpread = homeSpread,
            redZone = situation?.optBoolean("isRedZone", false) ?: false,
            networks = networks,
            venueCity = str(address, "city").trim(),
            venueState = str(address, "state").trim(),
            venueCountry = str(address, "country").trim(),
        )
    }

    /** The home team's line: favorite flags first, else the sign of `spread`, else "ABBR -3.5" in `details`. */
    private fun homeSpread(odds: JSONObject?, homeAbbr: String): Double? {
        if (odds == null) return null
        val raw = if (odds.has("spread") && !odds.isNull("spread")) odds.optDouble("spread") else Double.NaN
        val homeFav = odds.optJSONObject("homeTeamOdds")?.let { if (it.has("favorite")) it.optBoolean("favorite") else null }
        val awayFav = odds.optJSONObject("awayTeamOdds")?.let { if (it.has("favorite")) it.optBoolean("favorite") else null }
        if (!raw.isNaN()) {
            val size = kotlin.math.abs(raw)
            return when {
                homeFav == true || awayFav == false -> -size
                awayFav == true || homeFav == false -> size
                else -> raw
            }
        }
        val m = Regex("""^\s*(\S+)\s+-(\d+(?:\.\d+)?)\s*$""").matchEntire(str(odds, "details")) ?: return null
        val n = m.groupValues[2].toDoubleOrNull() ?: return null
        return if (m.groupValues[1].equals(homeAbbr, ignoreCase = true)) -n else n
    }

    private fun side(c: JSONObject): TeamSide? {
        val t = c.optJSONObject("team") ?: return null
        val display = str(t, "displayName")
        if (display.isBlank()) return null
        val record = c.optJSONArray("records")?.optJSONObject(0)?.let { str(it, "summary") } ?: ""
        return TeamSide(
            displayName = display,
            shortName = str(t, "shortDisplayName"),
            abbr = str(t, "abbreviation"),
            location = str(t, "location"),
            nickname = str(t, "name"),
            score = str(c, "score"),
            record = record,
            logo = str(t, "logo").takeIf { it.startsWith("https://") } ?: "",
            rank = c.optJSONObject("curatedRank")?.optInt("current", 0)?.takeIf { it in 1..25 },
            conferenceId = str(t, "conferenceId"),
        )
    }

    private val DATE = Regex("""^(\d{4}-\d{2}-\d{2}T\d{2}:\d{2})(:\d{2}(?:\.\d+)?)?(Z|[+-]\d{2}:\d{2})?$""")

    /** "2026-11-13T01:15Z" or with seconds; no zone means UTC. */
    fun parseDate(s: String): Long? {
        val m = DATE.matchEntire(s.trim()) ?: return null
        val sec = m.groupValues[2].ifEmpty { ":00" }
        val zone = m.groupValues[3].ifEmpty { "Z" }
        return try {
            OffsetDateTime.parse(m.groupValues[1] + sec + zone).toInstant().toEpochMilli()
        } catch (_: Exception) {
            null
        }
    }
}

/** Finds the game a list title is about. Titles are untrusted text; only ESPN team names are used. */
object ScoreMatch {
    private const val DAY_WINDOW_MS = 18 * 60 * 60 * 1000L
    private const val START_WINDOW_MS = 90 * 60 * 1000L
    private val SHARED_CITY_LEAGUES = listOf("nfl", "nba")

    /** Lowercase, no accents, everything but letters and digits becomes one space. */
    private val SPACES = Regex(" +")

    fun norm(s: String): String {
        val d = Normalizer.normalize(s, Normalizer.Form.NFD)
        val sb = StringBuilder(d.length)
        for (ch in d) {
            if (Character.getType(ch) == Character.NON_SPACING_MARK.toInt()) continue
            if (ch.isLetterOrDigit()) sb.append(ch.lowercaseChar()) else sb.append(' ')
        }
        return sb.toString().trim().replace(SPACES, " ")
    }

    private class Occ(val start: Int, val end: Int) // end exclusive, in the padded title
    private val Occ.len get() = end - start

    private fun occurrences(padded: String, name: String): List<Occ> {
        if (name.length < 2) return emptyList()
        val needle = " $name "
        val out = ArrayList<Occ>()
        var i = padded.indexOf(needle)
        while (i >= 0) {
            out.add(Occ(i + 1, i + 1 + name.length))
            i = padded.indexOf(needle, i + 1)
        }
        return out
    }

    private fun names(t: TeamSide, ambiguousLocations: Set<String>): Set<String> {
        val loc = norm(t.location)
        val nick = norm(t.nickname)
        val out = LinkedHashSet<String>()
        out.add(norm(t.displayName))
        if (loc.isNotEmpty() && nick.isNotEmpty()) out.add("$loc $nick")
        if (nick.isNotEmpty()) out.add(nick)
        out.add(norm(t.shortName))
        val abbr = norm(t.abbr)
        if (abbr.length >= 2 && !abbr.contains(' ')) out.add(abbr)
        if (loc.isNotEmpty() && loc !in ambiguousLocations) out.add(loc)
        out.removeAll { it.length < 2 }
        return out
    }

    // Matching runs many times per render, from several threads (screens and the home calculation). Per games list
    // instance a prepared entry is kept (normalized names per team, answers per title); a small LRU of them means two
    // alternating lists never evict each other the way a single slot did.
    private const val CACHE_MAX = 2000
    private const val PREPARED_MAX = 6

    private class IdKey(val list: List<Game>) {
        override fun hashCode() = System.identityHashCode(list)
        override fun equals(other: Any?) = other is IdKey && other.list === list
    }

    /** One game with its location and identity strings normalized once. */
    private class GP(val g: Game, val homeLoc: String, val awayLoc: String, val homeId: String, val awayId: String)

    private class Prepared(games: List<Game>) {
        val entries: List<GP> = games.map {
            GP(it, norm(it.home.location), norm(it.away.location),
                norm(it.home.abbr).ifEmpty { norm(it.home.displayName) }, norm(it.away.abbr).ifEmpty { norm(it.away.displayName) })
        }
        val byId: Map<String, Game> = games.associateBy { it.id }
        /** What matching depends on (ids, leagues, start times, team names), never scores or clocks. */
        val shape: Long = shapeOf(games)
        private val namesMemo = HashMap<Pair<TeamSide, Set<String>>, Set<String>>()
        @Synchronized fun namesOf(s: TeamSide, ambiguous: Set<String>): Set<String> =
            namesMemo.getOrPut(s to ambiguous) { names(s, ambiguous) }
    }

    /** 64-bit FNV-1a over everything a match depends on. Same teams/times/ids = same shape, whatever the scores. */
    internal fun shapeOf(games: List<Game>): Long {
        var h = -0x340d631b7bdddcdbL
        fun add(x: String) { for (c in x) { h = h xor c.code.toLong(); h *= 0x100000001b3L }; h = h xor 0x1fL; h *= 0x100000001b3L }
        for (g in games) {
            add(g.id); add(g.league); add(g.startMillis.toString())
            for (t in listOf(g.home, g.away)) { add(t.displayName); add(t.shortName); add(t.abbr); add(t.location); add(t.nickname) }
        }
        return h
    }

    /**
     * Answers (title|start -> game id, "" = no game) per games shape, kept across score updates: a new scores list
     * with the same games reuses every earlier match (2026-11-20; a home redo was 3-7 s on the Onn when each score
     * update matched every list event again).
     */
    private class Answers {
        private val map = HashMap<String, String>()
        @Synchronized fun get(key: String): String? = map[key]
        @Synchronized fun put(key: String, id: String) { if (map.size >= CACHE_MAX) map.clear(); map[key] = id; ScoreMatch.changed = true }
        @Synchronized fun copy(): Map<String, String> = HashMap(map)
        @Synchronized fun putAll(m: Map<String, String>) { for ((k, v) in m) if (map.size < CACHE_MAX) map.putIfAbsent(k, v) }
    }

    /** New answers since the last [exportAnswers] (so the home screen only saves when there is something new). */
    @Volatile private var changed = false
    private val computeNanos = java.util.concurrent.atomic.AtomicLong()
    private val computeCount = java.util.concurrent.atomic.AtomicInteger()

    /** Time spent and titles matched from scratch since the last call (for the home timing line). */
    fun takeComputeStats(): Pair<Long, Int> = (computeNanos.getAndSet(0) / 1_000_000) to computeCount.getAndSet(0)

    fun answersChanged(): Boolean = changed

    /**
     * The answers of the [maxShapes] most recently used games shapes as JSON, so the next app start reuses them
     * (2026-11-21: the first home calculation after a cold start took 10-14 s on the Onn, every later one ~0.5 s).
     */
    fun exportAnswers(maxShapes: Int = 4): String {
        val shapes = synchronized(preparedLock) { answersByShape.entries.map { it.key to it.value }.takeLast(maxShapes) }
        changed = false
        val o = org.json.JSONObject()
        for ((shape, a) in shapes) o.put(shape.toString(), org.json.JSONObject(a.copy() as Map<*, *>))
        return o.toString()
    }

    /** Loads saved answers (see [exportAnswers]); bad or empty text is ignored. Answers already known win. */
    fun importAnswers(json: String?) {
        if (json.isNullOrBlank()) return
        try {
            val o = org.json.JSONObject(json)
            for (k in o.keys()) {
                val shape = k.toLongOrNull() ?: continue
                val inner = o.optJSONObject(k) ?: continue
                val m = HashMap<String, String>()
                for (t in inner.keys()) m[t] = inner.optString(t)
                answersFor(shape).putAll(m)
            }
        } catch (_: Exception) {}
    }
    private val answersByShape = object : LinkedHashMap<Long, Answers>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Answers>?) = size > PREPARED_MAX * 2
    }
    private fun answersFor(shape: Long): Answers = synchronized(preparedLock) { answersByShape.getOrPut(shape) { Answers() } }

    private val preparedLock = Any()
    private val prepared = object : LinkedHashMap<IdKey, Prepared>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<IdKey, Prepared>?) = size > PREPARED_MAX
    }

    private fun preparedFor(games: List<Game>): Prepared {
        val key = IdKey(games)
        synchronized(preparedLock) { prepared[key]?.let { return it } }
        val p = Prepared(games) // built outside the lock; a racing duplicate is harmless
        synchronized(preparedLock) { return prepared.getOrPut(key) { p } }
    }

    fun find(title: String, itemStartMillis: Long?, games: List<Game>): Game? {
        val t = norm(title)
        if (t.isEmpty() || games.isEmpty()) return null
        val key = "$t|${itemStartMillis ?: ""}"
        val p = preparedFor(games)
        val answers = answersFor(p.shape)
        answers.get(key)?.let { id -> return if (id.isEmpty()) null else p.byId[id] }
        val t0 = System.nanoTime()
        val found = compute(t, itemStartMillis, p)
        computeNanos.addAndGet(System.nanoTime() - t0); computeCount.incrementAndGet()
        answers.put(key, found?.id ?: "")
        return found
    }

    private fun compute(t: String, itemStartMillis: Long?, prep: Prepared): Game? {
        val pool = if (itemStartMillis != null) prep.entries.filter { Math.abs(it.g.startMillis - itemStartMillis) <= DAY_WINDOW_MS } else prep.entries
        if (pool.isEmpty()) return null
        val padded = " $t "

        // Locations shared by two teams of the same pro league in the list ("New York", "Los Angeles") are not
        // used as names. Worked out per league, so an NFL city never blocks an NBA name or the other way round.
        val ambiguousByLeague = HashMap<String, Set<String>>()
        for (lg in SHARED_CITY_LEAGUES) {
            val teamsByLocation = HashMap<String, MutableSet<String>>()
            for (e in pool) if (e.g.league == lg) {
                if (e.homeLoc.isNotEmpty()) teamsByLocation.getOrPut(e.homeLoc) { HashSet() }.add(e.homeId)
                if (e.awayLoc.isNotEmpty()) teamsByLocation.getOrPut(e.awayLoc) { HashSet() }.add(e.awayId)
            }
            ambiguousByLeague[lg] = teamsByLocation.filter { it.value.size >= 2 }.keys
        }
        fun namesOf(s: TeamSide, league: String) = prep.namesOf(s, ambiguousByLeague[league] ?: emptySet())

        // Every place any known team name appears; a match inside a longer one is not a match
        // ("Michigan" inside "Michigan State").
        val all = ArrayList<Occ>()
        for (e in pool) for (s in listOf(e.g.home, e.g.away)) for (n in namesOf(s, e.g.league)) all.addAll(occurrences(padded, n))
        fun shadowed(o: Occ) = all.any { it.len > o.len && it.start <= o.start && it.end >= o.end }

        fun spans(s: TeamSide, league: String): List<Occ> =
            namesOf(s, league).flatMap { occurrences(padded, it) }.filter { !shadowed(it) }

        val candidates = pool.map { it.g }.filter { g ->
            val h = spans(g.home, g.league)
            val a = spans(g.away, g.league)
            h.any { x -> a.any { y -> x.end <= y.start || y.end <= x.start } }
        }
        if (candidates.size == 1) return candidates[0]
        if (candidates.isEmpty() || itemStartMillis == null) return null
        return candidates.filter { Math.abs(it.startMillis - itemStartMillis) <= START_WINDOW_MS }.singleOrNull()
    }

    /** The original, uncached matcher (kept so tests can check the prepared one gives the same answers). */
    internal fun referenceFind(title: String, itemStartMillis: Long?, games: List<Game>): Game? {
        val t = norm(title)
        if (t.isEmpty() || games.isEmpty()) return null
        val pool = if (itemStartMillis != null) games.filter { Math.abs(it.startMillis - itemStartMillis) <= DAY_WINDOW_MS } else games
        if (pool.isEmpty()) return null
        val padded = " $t "
        val ambiguousByLeague = HashMap<String, Set<String>>()
        for (lg in SHARED_CITY_LEAGUES) {
            val teamsByLocation = HashMap<String, MutableSet<String>>()
            for (g in pool) if (g.league == lg) for (s in listOf(g.home, g.away)) {
                val loc = norm(s.location)
                if (loc.isNotEmpty()) teamsByLocation.getOrPut(loc) { HashSet() }.add(norm(s.abbr).ifEmpty { norm(s.displayName) })
            }
            ambiguousByLeague[lg] = teamsByLocation.filter { it.value.size >= 2 }.keys
        }
        fun namesOf(s: TeamSide, league: String) = names(s, ambiguousByLeague[league] ?: emptySet())
        val all = ArrayList<Occ>()
        for (g in pool) for (s in listOf(g.home, g.away)) for (n in namesOf(s, g.league)) all.addAll(occurrences(padded, n))
        fun shadowed(o: Occ) = all.any { it.len > o.len && it.start <= o.start && it.end >= o.end }
        fun spans(s: TeamSide, league: String): List<Occ> = namesOf(s, league).flatMap { occurrences(padded, it) }.filter { !shadowed(it) }
        val candidates = pool.filter { g ->
            val h = spans(g.home, g.league)
            val a = spans(g.away, g.league)
            h.any { x -> a.any { y -> x.end <= y.start || y.end <= x.start } }
        }
        if (candidates.size == 1) return candidates[0]
        if (candidates.isEmpty() || itemStartMillis == null) return null
        return candidates.filter { Math.abs(it.startMillis - itemStartMillis) <= START_WINDOW_MS }.singleOrNull()
    }
}
