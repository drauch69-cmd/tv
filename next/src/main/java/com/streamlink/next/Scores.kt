package com.streamlink.next

import android.os.Handler
import android.os.Looper
import com.streamlink.core.Game
import com.streamlink.core.ScoreParse
import com.streamlink.core.log.Area
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * ESPN scores for NFL, college football, NBA and college basketball (StreamLink Next). Today's games every 30 s while
 * a game is live or about to start, else every 5 min (every 2 min while a stream plays); the next two days every 3 h.
 * The last answers are saved, so a fresh start draws at once. Screens listen with [onChange].
 */
object Scores {
    private val main = Handler(Looper.getMainLooper())
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    private val LEAGUES = listOf("nfl", "cfb", "nba", "cbb")
    private val NY = ZoneId.of("America/New_York")
    private val DAY = DateTimeFormatter.ofPattern("yyyyMMdd")

    @Volatile private var today: Map<String, List<Game>> = emptyMap()
    @Volatile private var coming: Map<String, List<Game>> = emptyMap()
    @Volatile var todayAt = 0L
        private set
    @Volatile private var comingAt = 0L
    @Volatile private var all: List<Game> = emptyList()
    private var started = false

    const val MAX_AGE_MS = 15 * 60_000L
    private const val LIVE_MS = 30_000L
    private const val IDLE_MS = 5 * 60_000L
    private const val PLAYING_MS = 2 * 60_000L
    private const val COMING_MS = 3 * 60 * 60_000L
    private const val SOON_MS = 30 * 60_000L

    fun onChange(l: () -> Unit) { listeners.add(l) }
    fun offChange(l: () -> Unit) { listeners.remove(l) }

    /** Every game known (today and the next two days); today's only while fresh, so an old "live" never sticks. */
    fun games(): List<Game> = all

    fun start() {
        if (started) return
        started = true
        Net.executor.execute {
            restore()
            loop()
        }
    }

    private fun loop() {
        val now = System.currentTimeMillis()
        val okToday = fetchToday()
        if (now - comingAt > COMING_MS) fetchComing()
        rebuild()
        val g = today.values.flatten()
        val busy = g.any { it.state == "in" || (it.state == "pre" && it.startMillis - now in 0..SOON_MS) }
        val wait = when {
            !okToday -> IDLE_MS / 2
            Graph.mode == Mode.Playing -> PLAYING_MS
            busy -> LIVE_MS
            else -> IDLE_MS
        }
        main.postDelayed({ Net.executor.execute { loop() } }, wait)
    }

    /** A fetch now (home coming back after a long time). */
    fun refreshIfOld() {
        if (System.currentTimeMillis() - todayAt > MAX_AGE_MS) Net.executor.execute { if (fetchToday()) rebuild() }
    }

    private fun day(offset: Long) = LocalDate.now(NY).plusDays(offset).format(DAY)

    private fun fetchToday(): Boolean {
        val got = HashMap<String, List<Game>>()
        val pages = HashMap<String, String>()
        for (lg in LEAGUES) {
            val text = download(url(lg, day(0))) ?: continue
            got[lg] = ScoreParse.parse(text, lg)
            pages[lg] = text
        }
        if (got.isEmpty()) {
            Graph.log.addOnce("scores-down-${todayAt / MAX_AGE_MS}", Area.SCORES, "Scores: ESPN not reached")
            return false
        }
        today = today + got
        todayAt = System.currentTimeMillis()
        save("today", todayAt, pages)
        return true
    }

    private fun fetchComing() {
        val got = HashMap<String, List<Game>>()
        val pages = HashMap<String, String>()
        for (lg in LEAGUES) for (d in 1L..2L) {
            val text = download(url(lg, day(d))) ?: continue
            got[lg] = (got[lg] ?: emptyList()) + ScoreParse.parse(text, lg)
            pages["$lg-$d"] = text
        }
        if (got.isEmpty()) return
        coming = got
        comingAt = System.currentTimeMillis()
        save("coming", comingAt, pages)
    }

    private fun rebuild() {
        val now = System.currentTimeMillis()
        val t = if (now - todayAt <= MAX_AGE_MS) today.values.flatten() else emptyList()
        val c = if (now - comingAt <= COMING_MS + MAX_AGE_MS) coming.values.flatten() else emptyList()
        val ids = t.map { it.id }.toHashSet()
        val next = t + c.filter { it.id !in ids }
        if (next != all) {
            all = next
            main.post { listeners.forEach { runCatching { it() } } }
        }
    }

    private fun url(league: String, date: String) = when (league) {
        "nfl" -> "https://site.api.espn.com/apis/site/v2/sports/football/nfl/scoreboard?dates=$date"
        "nba" -> "https://site.api.espn.com/apis/site/v2/sports/basketball/nba/scoreboard?dates=$date"
        "cbb" -> "https://site.api.espn.com/apis/site/v2/sports/basketball/mens-college-basketball/scoreboard?dates=$date&groups=50&limit=500"
        else -> "https://site.api.espn.com/apis/site/v2/sports/football/college-football/scoreboard?dates=$date&groups=80&limit=300"
    }

    private fun download(address: String): String? = try {
        val c = Net.open(address, chrome = false)
        if (c.responseCode != 200) null else c.inputStream.use { s -> s.readBytes().takeIf { it.size <= 4 * 1024 * 1024 }?.toString(Charsets.UTF_8) }
    } catch (_: Exception) { null }

    // ---- saved answers ----

    private fun file(name: String) = File(Graph.app.filesDir, "scores-$name.json")

    private fun save(name: String, at: Long, pages: Map<String, String>) {
        val o = JSONObject().put("at", at)
        val p = JSONObject()
        pages.forEach { (k, v) -> p.put(k, v) }
        FileSlot(file(name)).write(o.put("pages", p).toString())
    }

    private fun restore() {
        val now = System.currentTimeMillis()
        fun load(name: String, maxAge: Long, into: (Long, Map<String, List<Game>>) -> Unit) { try {
            val f = file(name)
            if (f.isFile) {
                val o = JSONObject(f.readText())
                val at = o.getLong("at")
                if (now - at in 0..maxAge) {
                    val p = o.getJSONObject("pages")
                    val out = HashMap<String, List<Game>>()
                    p.keys().forEach { k -> val lg = k.substringBefore('-'); out[lg] = (out[lg] ?: emptyList()) + ScoreParse.parse(p.getString(k), lg) }
                    into(at, out)
                }
            }
        } catch (_: Exception) {} }
        load("today", MAX_AGE_MS) { at, g -> today = g; todayAt = at }
        load("coming", COMING_MS) { at, g -> coming = g; comingAt = at }
        rebuild()
    }
}
