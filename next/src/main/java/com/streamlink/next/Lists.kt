package com.streamlink.next

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ViewGroup
import com.streamlink.core.CachedList
import com.streamlink.core.ListCachePolicy
import com.streamlink.core.ListItem
import com.streamlink.core.ListReadLogic
import com.streamlink.core.ListRecipe
import com.streamlink.core.ListResult
import com.streamlink.core.ListStatus
import com.streamlink.core.SavedList
import com.streamlink.core.SavedListsJson
import com.streamlink.core.SiteKey
import com.streamlink.core.SiteMove
import com.streamlink.core.SiteSuggest
import com.streamlink.core.UrlText
import com.streamlink.core.log.Area
import com.streamlink.core.recipes.RecipeBook
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * The user's saved lists (StreamLink Next): the lists themselves (in settings), the last read of each (a file), the
 * site recipes, and the one reading queue. One read at a time, in the hidden holder of the screen in front, that
 * screen's own lists first; reads pause while a stream is being found or played and carry on after. A list that needs
 * the browser waits for a running head start, then has its turn before the next one. Screens listen with [onChange].
 */
object Lists {
    private val main = Handler(Looper.getMainLooper())
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    private val cache = HashMap<String, CachedList>()
    private var loadedCache = false
    private val queue = ArrayDeque<String>()
    private var reader: ListReader? = null
    private var readingId: String? = null
    private var holder: ViewGroup? = null
    /** The lists the screen in front shows: read before the others. */
    private var wanted: Set<String> = emptySet()
    /** Lists wait for a head start to end. */
    var waiting = false
        private set
    /** When a list that waited for a head start began its read; 0 = none is running. */
    private var turnFrom = 0L
    const val TURN_MS = 8_000L
    @Volatile private var recipes: List<ListRecipe> = emptyList()

    const val FRESH_MS = 5 * 60 * 1000L
    private const val RECIPES_URL = "https://raw.githubusercontent.com/drauch69-cmd/tv/sports/recipes.json"
    private const val MAX_RECIPES = 256 * 1024

    fun onChange(l: () -> Unit) { listeners.add(l) }
    /** Something the screens draw from changed outside the lists (the demo games): redraw. */
    fun poke() = changed()
    fun offChange(l: () -> Unit) { listeners.remove(l) }
    private fun changed() = main.post { listeners.forEach { runCatching { it() } } }

    fun init() {
        Graph.onMode { mode -> if (mode == Mode.Idle) main.post { next() } }
        loadRecipes()
        loadBackoff()
        main.postDelayed(ticker, TICK_MS)
    }

    // ---- which reads happen: a timer, back-off for failing lists, skip lists with nothing on ----

    private const val TICK_MS = 60_000L
    private const val HOUR_MS = 60 * 60_000L
    /** Bad reads in a row per list (failed or no events), when the last one was, and when the first of the run was. */
    private data class Bad(val streak: Int, val lastAt: Long, val firstAt: Long)
    /** Saved in settings "list_backoff" as [streak, lastAt, firstAt] per list. */
    private val bad = HashMap<String, Bad>()
    private val note = HashMap<String, String>()
    private val ticker = object : Runnable { override fun run() { refreshDue(); main.postDelayed(this, TICK_MS) } }

    private fun loadBackoff() {
        val o = Graph.settings.obj("list_backoff") ?: return
        o.keys().forEach { k -> o.optJSONArray(k)?.let { a -> bad[k] = Bad(a.optInt(0), a.optLong(1), a.optLong(2, a.optLong(1))) } }
    }

    private fun saveBackoff() {
        val o = JSONObject()
        bad.forEach { (k, v) -> o.put(k, JSONArray().put(v.streak).put(v.lastAt).put(v.firstAt)) }
        Graph.settings.set("list_backoff", o)
    }

    /** Logs a list's hold/skip line only when it changes (the timer runs every minute). */
    /** Logs [text] once per state: [key] (default the text) stands for the state, so a countdown in the text doesn't repeat it. */
    private fun noteOnce(id: String, text: String, key: String = text) {
        if (note[id] == key) return
        note[id] = key
        if (text.isNotEmpty()) Graph.log(Area.LIST, text)
    }

    /**
     * Queues the lists that are due: every 5 min (90 s around a start); not a list on back-off (3 bad reads in a row:
     * 30 min, then 2 h), and not a list with nothing on now or soon (still every 2 h). "Read again" always reads.
     */
    private fun refreshDue() {
        val now = System.currentTimeMillis()
        val games = Scores.games()
        var added = false
        all().forEach { l ->
            val c = cached(l.id)
            val items = c?.result?.items.orEmpty()
            val readAt = c?.readAt ?: 0L
            if (readAt > 0 && now - readAt < ListReadLogic.nextReadDelay(items, now)) return@forEach
            val host = com.streamlink.core.UrlText.host(l.url)
            val streak = bad[l.id]?.streak ?: 0
            val lastBad = bad[l.id]?.lastAt ?: 0L
            if (now - lastBad < ListReadLogic.retryMs(streak)) return@forEach
            val wait = ListReadLogic.backoffMs(streak)
            if (wait > 0 && now - lastBad < wait) {
                // Once per hold (build 377 logged every list's countdown again every minute).
                return@forEach noteOnce(l.id, "List: holding $host ($streak bad reads in a row; next try in ${(wait - (now - lastBad)) / 60_000 + 1} min)", "hold $streak")
            }
            if (!ListReadLogic.worthReading(l.sports, items, { ListStatus.byTime(it, now) }, games, readAt.takeIf { it > 0 }, now)) {
                return@forEach noteOnce(l.id, "List: skipped $host (nothing on now or soon; read again within 2 h)")
            }
            noteOnce(l.id, "")
            if (l.id != readingId && l.id !in queue) { queue.addLast(l.id); added = true }
        }
        // All queued first, so the screen's own lists can go before the others.
        if (added) { changed(); next() }
    }

    // ---- the lists ----

    fun all(): List<SavedList> = SavedListsJson.parse(Graph.settings.string("lists", "[]"))
    fun get(id: String): SavedList? = all().firstOrNull { it.id == id }
    private fun save(lists: List<SavedList>) { Graph.settings.set("lists", SavedListsJson.toJson(lists)); changed() }

    fun add(name: String, url: String, sports: Set<String> = emptySet()): SavedList {
        val l = SavedList(UUID.randomUUID().toString().take(8), name.trim().ifEmpty { UrlText.host(url) }, url.trim(), sports)
        save(all() + l)
        Graph.log(Area.LIST, "Added a list (${UrlText.host(url)})")
        read(l.id, force = true)
        return l
    }

    /** Adds lists from a Sports backup; returns (added, already saved). Each new one is read. */
    fun importAll(incoming: List<SavedList>): Pair<Int, Int> {
        val before = all().map { it.id }.toSet()
        val m = com.streamlink.core.SportsImport.merge(all(), incoming) { UUID.randomUUID().toString().take(8) }
        save(m.lists)
        m.lists.filter { it.id !in before }.forEach { read(it.id) }
        return m.added to m.skipped
    }

    /** Gives list [id]'s site rank [rank] (1 = best; null = unranked); the other ranked sites move down (core [Ranking.set]). */
    fun setRank(id: String, rank: Int?): Boolean {
        val lists = all()
        if (lists.none { it.id == id }) return false
        save(com.streamlink.core.Ranking.set(lists, id, rank))
        Graph.log(Area.LIST, if (rank == null) "A site's lists are now unranked" else "A site's lists are now ranked #$rank")
        return true
    }

    fun remove(id: String) {
        save(com.streamlink.core.Ranking.normalize(all().filterNot { it.id == id }))
        loadCache()
        synchronized(cache) { cache.remove(id) }
        saveCache()
        Graph.log(Area.LIST, "Removed a list")
    }

    fun rename(id: String, name: String, url: String?, sports: Set<String>? = null) {
        val changedUrl = url != null && get(id)?.url != url.trim()
        save(all().map { if (it.id == id) it.copy(name = name.trim().ifEmpty { it.name }, url = url?.trim()?.ifEmpty { null } ?: it.url, sports = sports ?: it.sports) else it })
        if (changedUrl) read(id, force = true)
    }

    // ---- the last read ----

    fun cached(id: String): CachedList? { loadCache(); return synchronized(cache) { cache[id] } }
    fun isReading(id: String) = readingId == id || id in queue

    private fun cacheFile() = File(Graph.app.filesDir, "lists-cache.json")

    private fun loadCache() {
        if (loadedCache) return
        loadedCache = true
        val text = try { cacheFile().takeIf { it.exists() }?.readText() } catch (_: Exception) { null } ?: return
        try {
            val o = JSONObject(text)
            o.keys().forEach { id -> o.optJSONObject(id)?.let { c -> resultFrom(c)?.let { synchronized(cache) { cache[id] = it } } } }
        } catch (_: Exception) {}
    }

    private fun saveCache() {
        val o = JSONObject()
        synchronized(cache) { cache.forEach { (id, c) -> o.put(id, resultJson(c)) } }
        FileSlot(cacheFile()).write(o.toString())
    }

    // ---- reading ----

    /**
     * Screens give the queue somewhere to draw its hidden browser; the newest screen wins. [wanted]: the lists it shows,
     * read first. Ask for reads before attaching, so they are in the queue when it goes on.
     */
    fun attach(h: ViewGroup, wanted: Set<String> = emptySet()) { holder = h; this.wanted = wanted; main.post { next() } }
    fun detach(h: ViewGroup) {
        if (holder !== h) return
        holder = null
        wanted = emptySet()
        waiting = false
        turnFrom = 0L
        reader?.cancel(); reader = null
        readingId?.let { queue.addFirst(it) }
        readingId = null
    }

    /** A screen opened: reads the lists that are due (see [refreshDue]). */
    fun refreshStale() = main.post { refreshDue() }

    /** Queues a read (any thread; the queue lives on the main thread). [force]: now, before the lists already waiting. */
    fun read(id: String, force: Boolean = false) {
        main.post {
            if (id == readingId) return@post
            if (id in queue) { if (!force) return@post else queue.remove(id) }
            if (!force && (cached(id)?.readAt ?: 0L) > System.currentTimeMillis() - FRESH_MS) return@post
            if (force) queue.addFirst(id) else queue.addLast(id)
            changed()
            next()
        }
    }

    /** A head start ended: the reads that waited for it go on. */
    fun resume() { main.post { next() } }

    /** How long the next head start must still wait: a list that waited for the last one is having its turn. */
    fun turnLeftMs(): Long = if (turnFrom == 0L) 0L else (TURN_MS - (SystemClock.elapsedRealtime() - turnFrom)).coerceAtLeast(0L)

    private fun next() {
        if (reader != null || Graph.mode != Mode.Idle) return
        val h = holder ?: return
        val headStart = HeadStart.busy
        val lists = all().associateBy { it.id }
        queue.removeAll { it !in lists } // removed meanwhile
        val id = ListReadLogic.pickNext(queue, wanted, headStart) { ListReader.light(lists.getValue(it).url, recipes) }
        if (id == null) { waiting = queue.isNotEmpty(); return }
        queue.remove(id)
        val list = lists.getValue(id)
        if (!headStart) {
            turnFrom = if (waiting) SystemClock.elapsedRealtime() else 0L
            waiting = false
        }
        readingId = id
        changed()
        val self = arrayOfNulls<ListReader>(1)
        val rd = ListReader(h, recipes) { r -> done(id, r, self[0]?.landed ?: "") }
        self[0] = rd
        reader = rd
        rd.read(list.url)
    }

    private fun done(id: String, r: ListResult, landed: String = "") {
        reader = null
        readingId = null
        turnFrom = 0L
        val now = System.currentTimeMillis()
        val list = get(id)
        if (ListReadLogic.isOffline(r)) {
            // The TV had no internet: not the list's fault, so no back-off. The lists waiting would fail the same way; the
            // timer asks for them all again within a minute.
            queue.clear()
        } else if (ListReadLogic.isBad(r)) {
            val prev = bad[id]
            val b = Bad((prev?.streak ?: 0) + 1, now, prev?.firstAt ?: now)
            bad[id] = b
            if (list != null && SiteSuggest.notWorking(b.streak, b.firstAt, now)) suggestBroken(list.url, b, now)
        } else {
            bad.remove(id)
            if (list != null) clearBroken(list.url)
            // The list page itself now lands on another site (its own redirect, not a followed frame): suggest the move.
            val to = if (list != null && landed.isNotEmpty()) SiteSuggest.movedTo(list.url, landed) else null
            if (list != null && to != null) suggestMove(list.url, SiteKey.hostOf(landed) ?: to, now)
        }
        saveBackoff()
        if (ListCachePolicy.shouldSave(r)) {
            loadCache()
            synchronized(cache) { cache[id] = CachedList(r, System.currentTimeMillis()) }
            saveCache()
        }
        changed()
        next()
    }

    // ---- site suggestions (never acted on by themselves: the user moves, keeps or removes) ----

    private const val SUGGEST_KEY = "site_suggest"

    /**
     * Suggestions on the phone page: "moved" (the list page now redirects to another site) and "broken" (its lists
     * keep failing).
     */
    fun suggestions(): List<SiteSuggest.Entry> = SiteSuggest.all(Graph.settings.string(SUGGEST_KEY))

    private fun suggestBroken(url: String, b: Bad, now: Long) {
        val site = SiteKey.ofUrl(url) ?: return
        val doc = Graph.settings.string(SUGGEST_KEY)
        if (SiteSuggest.all(doc).any { it.site == site }) return
        Graph.settings.set(SUGGEST_KEY, SiteSuggest.put(doc, site, SiteSuggest.BROKEN, "", now))
        Graph.log(Area.LIST, "Site check: $site isn't working (${b.streak} bad reads in a row since ${(now - b.firstAt) / HOUR_MS} h)")
        changed()
    }

    private fun suggestMove(url: String, newHost: String, now: Long) {
        val site = SiteKey.ofUrl(url) ?: return
        val doc = Graph.settings.string(SUGGEST_KEY)
        if (SiteSuggest.all(doc).any { it.site == site && it.kind == SiteSuggest.MOVED && it.to == newHost }) return
        Graph.settings.set(SUGGEST_KEY, SiteSuggest.put(doc, site, SiteSuggest.MOVED, newHost, now))
        Graph.log(Area.LIST, "Site check: $site now answers on $newHost; suggested on the phone")
        changed()
    }

    /** A good read: the site is working, so a "broken" suggestion for it goes. */
    private fun clearBroken(url: String) {
        val site = SiteKey.ofUrl(url) ?: return
        val doc = Graph.settings.string(SUGGEST_KEY)
        if (SiteSuggest.all(doc).none { it.site == site && it.kind == SiteSuggest.BROKEN }) return
        Graph.settings.set(SUGGEST_KEY, SiteSuggest.remove(doc, site))
        changed()
    }

    /** The user accepts a "moved" suggestion: every list of the site gets the new address and is read again. */
    fun applyMove(site: String) {
        val doc = Graph.settings.string(SUGGEST_KEY)
        val s = SiteSuggest.all(doc).firstOrNull { it.site == site && it.kind == SiteSuggest.MOVED } ?: return
        val before = all()
        val res = SiteMove.apply(before, site, s.to)
        val ids = before.zip(res.lists).filter { (a, b) -> a.url != b.url }.map { (_, b) -> b.id }
        if (ids.isNotEmpty()) save(res.lists)
        Graph.settings.set(SUGGEST_KEY, SiteSuggest.remove(doc, site))
        main.post { ids.forEach { bad.remove(it) }; saveBackoff() }
        ids.forEach { read(it, force = true) }
        Graph.log(Area.LIST, "Moved: $site → ${s.to} (${res.moved} lists; by the user)")
        changed()
    }

    /** The user ignores a suggestion. Ignoring a "broken" one starts that site's bad-read count again. */
    fun dismiss(site: String) {
        val doc = Graph.settings.string(SUGGEST_KEY)
        val kind = SiteSuggest.all(doc).firstOrNull { it.site == site }?.kind
        Graph.settings.set(SUGGEST_KEY, SiteSuggest.remove(doc, site))
        if (kind == SiteSuggest.BROKEN) {
            val ids = all().filter { SiteKey.ofUrl(it.url) == site }.map { it.id }
            main.post { ids.forEach { bad.remove(it) }; saveBackoff() }
        }
        changed()
    }

    /** The user removes a site: every list of it goes, and its suggestion with them. */
    fun removeSite(site: String) {
        val ids = all().filter { SiteKey.ofUrl(it.url) == site }.map { it.id }
        ids.forEach { remove(it) }
        Graph.settings.set(SUGGEST_KEY, SiteSuggest.remove(Graph.settings.string(SUGGEST_KEY), site))
        main.post { ids.forEach { bad.remove(it) }; saveBackoff() }
        Graph.log(Area.LIST, "Removed $site (${ids.size} lists; by the user)")
        changed()
    }

    // ---- recipes ----

    private fun recipesFile() = File(Graph.app.filesDir, "recipes.json")

    /** The last good copy at once; a fresh copy from GitHub replaces it only if [RecipeBook] accepts it. */
    private fun loadRecipes() {
        Net.lists.execute {
            val lastGood = try { recipesFile().takeIf { it.exists() }?.readText() } catch (_: Exception) { null }
            lastGood?.let { recipes = ListRecipe.parse(it) }
            val fresh = try {
                val c = Net.open(RECIPES_URL, chrome = false)
                if (c.responseCode == 200) c.inputStream.use { s -> s.readBytes().takeIf { it.size <= MAX_RECIPES }?.toString(Charsets.UTF_8) } else null
            } catch (_: Exception) { null }
            val (use, notes) = RecipeBook.choose(fresh, lastGood)
            notes.forEach { Graph.log(Area.LIST, it) }
            if (use != null) {
                recipes = ListRecipe.parse(use)
                if (use == fresh && fresh != lastGood) FileSlot(recipesFile()).write(fresh)
            }
            Graph.log(Area.LIST, "Site recipes: ${recipes.size}" + if (fresh == null) " (saved copy; GitHub not reached)" else "")
        }
    }

    // ---- storage format ----

    private fun resultJson(c: CachedList): JSONObject {
        val items = JSONArray()
        c.result.items.forEach { i ->
            items.put(JSONObject().put("title", i.title).put("subtitle", i.subtitle).put("url", i.url)
                .put("start", i.startMillis ?: JSONObject.NULL).put("timeText", i.timeText).put("section", i.section)
                .put("live", i.liveHint).put("image", i.imageUrl ?: JSONObject.NULL))
        }
        return JSONObject().put("readAt", c.readAt).put("pageUrl", c.result.pageUrl).put("pageTitle", c.result.pageTitle)
            .put("method", c.result.method).put("error", c.result.error ?: JSONObject.NULL).put("noEvents", c.result.noEvents).put("items", items)
    }

    private fun resultFrom(o: JSONObject): CachedList? {
        val a = o.optJSONArray("items") ?: return null
        val items = (0 until a.length()).mapNotNull { k ->
            val i = a.optJSONObject(k) ?: return@mapNotNull null
            ListItem(
                i.optString("title"), i.optString("subtitle"), i.optString("url"),
                if (i.isNull("start")) null else i.optLong("start"),
                i.optString("timeText"), i.optString("section"), i.optBoolean("live"),
                if (i.isNull("image")) null else i.optString("image"),
            )
        }
        val r = ListResult(o.optString("pageUrl"), o.optString("pageTitle"), items, o.optString("method"),
            if (o.isNull("error")) null else o.optString("error"), o.optBoolean("noEvents"))
        return CachedList(r, o.optLong("readAt"))
    }
}
