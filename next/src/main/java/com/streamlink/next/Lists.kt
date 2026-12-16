package com.streamlink.next

import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import com.streamlink.core.CachedList
import com.streamlink.core.ListCachePolicy
import com.streamlink.core.ListItem
import com.streamlink.core.ListRecipe
import com.streamlink.core.ListResult
import com.streamlink.core.SavedList
import com.streamlink.core.SavedListsJson
import com.streamlink.core.UrlText
import com.streamlink.core.log.Area
import com.streamlink.core.recipes.RecipeBook
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * The user's saved lists (StreamLink Next): the lists themselves (in settings), the last read of each (a file), the
 * site recipes, and the one reading queue. One read at a time, in the hidden holder of the screen in front; reads
 * pause while a stream is being found or played and carry on after. Screens listen with [onChange].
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

    fun remove(id: String) {
        save(all().filterNot { it.id == id })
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

    /** Screens give the queue somewhere to draw its hidden browser; the newest screen wins. */
    fun attach(h: ViewGroup) { holder = h; next() }
    fun detach(h: ViewGroup) {
        if (holder !== h) return
        holder = null
        reader?.cancel(); reader = null
        readingId?.let { queue.addFirst(it) }
        readingId = null
    }

    /** Reads every list not read within [FRESH_MS]. */
    fun refreshStale() {
        val now = System.currentTimeMillis()
        all().forEach { l -> if ((cached(l.id)?.readAt ?: 0L) < now - FRESH_MS) read(l.id) }
    }

    /** Queues a read (any thread; the queue lives on the main thread). */
    fun read(id: String, force: Boolean = false) {
        main.post {
            if (id == readingId || id in queue) return@post
            if (!force && (cached(id)?.readAt ?: 0L) > System.currentTimeMillis() - FRESH_MS) return@post
            if (force) queue.addFirst(id) else queue.addLast(id)
            changed()
            next()
        }
    }

    private fun next() {
        if (reader != null || Graph.mode != Mode.Idle) return
        val h = holder ?: return
        val id = queue.removeFirstOrNull() ?: return
        val list = get(id) ?: return next()
        readingId = id
        changed()
        reader = ListReader(h, recipes) { r -> done(id, r) }.also { it.read(list.url) }
    }

    private fun done(id: String, r: ListResult) {
        reader = null
        readingId = null
        if (ListCachePolicy.shouldSave(r)) {
            loadCache()
            synchronized(cache) { cache[id] = CachedList(r, System.currentTimeMillis()) }
            saveCache()
        }
        changed()
        next()
    }

    // ---- recipes ----

    private fun recipesFile() = File(Graph.app.filesDir, "recipes.json")

    /** The last good copy at once; a fresh copy from GitHub replaces it only if [RecipeBook] accepts it. */
    private fun loadRecipes() {
        Net.executor.execute {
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
