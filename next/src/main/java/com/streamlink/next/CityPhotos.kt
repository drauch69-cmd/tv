package com.streamlink.next

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.streamlink.core.CityPhotoRules
import com.streamlink.core.Game
import com.streamlink.core.PhotoFrame
import com.streamlink.core.Sports
import com.streamlink.core.log.Area
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * City photos for the featured card (StreamLink Next; ported from Sports, user 2026-11-20, choice A): the game's city
 * photo wins over the sport photo the user uploaded. Searched on Unsplash once per city, saved on the TV, reused for
 * every game there. The phone can swap to the next search result or move the framing per city. The sport's fade
 * still applies. Off when the build has no Unsplash key. Pure rules: [CityPhotoRules] (in core).
 *
 * Each city's entry (key -> {label, league, seen, at, v, state, cands, idx, x, y, pinged}) sits in the settings
 * document under "city_photos". Photo files live in the app's files folder.
 */
object CityPhotos {
    private const val SETTINGS_KEY = "city_photos"
    private const val API = "https://api.unsplash.com"
    /** Cities listed on the phone page (most recently shown first). */
    private const val PHONE_MAX = 12

    data class Photo(val bitmap: Bitmap, val x: Float, val y: Float, val credit: String)

    /** Bumped on every change (new photo, next photo, framing); the card redraws when it moves. */
    val version = AtomicInteger(0)

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "city-photos").apply { isDaemon = true } }
    private val busy = HashSet<String>()
    private val requests = ArrayList<Long>()
    @Volatile private var cached: Triple<String, Bitmap, Long>? = null

    fun enabled(): Boolean = BuildConfig.UNSPLASH_KEY.isNotBlank()

    private fun dir(): File = File(Graph.app.filesDir, "city-photos").apply { mkdirs() }

    /** Every city's entry as a copy: callers never change the stored document. */
    private fun all(): JSONObject = Graph.settings.obj(SETTINGS_KEY)?.let { JSONObject(it.toString()) } ?: JSONObject()
    private fun entry(key: String): JSONObject? = all().optJSONObject(key)

    /** Replaces one city's entry. */
    @Synchronized
    private fun replace(key: String, e: JSONObject) {
        val doc = all()
        doc.put(key, e)
        Graph.settings.set(SETTINGS_KEY, doc)
    }

    /**
     * Changes one city's entry in place (merged with whatever is stored now, so the search, the download and the
     * phone's changes don't overwrite each other). Returns the entry as stored.
     */
    @Synchronized
    private fun edit(key: String, label: String, change: (JSONObject) -> Unit): JSONObject {
        val doc = all()
        val e = doc.optJSONObject(key) ?: JSONObject().put("label", label)
        change(e)
        doc.put(key, e)
        Graph.settings.set(SETTINGS_KEY, doc)
        return e
    }

    private fun cands(e: JSONObject): List<CityPhotoRules.Candidate> {
        val a = e.optJSONArray("cands") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            CityPhotoRules.Candidate(o.optString("id"), o.optString("raw"), o.optInt("w"), o.optInt("h"),
                o.optString("name"), o.optString("profile"), o.optString("dl"))
        }
    }

    private fun current(e: JSONObject): CityPhotoRules.Candidate? {
        val c = cands(e)
        return c.getOrNull(e.optInt("idx", 0).coerceIn(0, (c.size - 1).coerceAtLeast(0)))
    }

    private fun file(key: String, id: String): File {
        val safeId = id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(40)
        return File(dir(), Integer.toHexString(key.hashCode()) + "_" + safeId + ".jpg")
    }

    /**
     * The city photo for [g] at about [w]x[h] pixels, or null (no city, no key, not fetched yet, nothing found).
     * When it isn't fetched yet, a search starts in the background and [onReady] runs (any thread) once it is.
     * Call off the main thread.
     */
    fun forGame(g: Game, w: Int, h: Int, onReady: () -> Unit): Photo? {
        if (!enabled()) return null
        val key = CityPhotoRules.placeKey(g) ?: return null
        val label = CityPhotoRules.placeLabel(g)
        val now = System.currentTimeMillis()
        val old = entry(key)
        if (old != null && old.optInt("v", 1) != CityPhotoRules.SEARCH_VERSION && old.has("state")) {
            // Saved under an older search: forget it (and its image) so the city is searched again.
            current(old)?.let { file(key, it.id).delete() }
            replace(key, JSONObject())
        }
        // Remember the sport and when it was shown, for the phone page's list.
        val e = edit(key, label) { it.put("league", g.league).put("seen", now) }
        val c = current(e)
        if (c == null) {
            val retry = when (e.optString("state")) {
                "none" -> CityPhotoRules.NONE_RETRY_MS
                "fail" -> CityPhotoRules.FAIL_RETRY_MS
                else -> 0L
            }
            if (now - e.optLong("at", 0L) >= retry) fetch(key, g, onReady)
            return null
        }
        val f = file(key, c.id)
        if (!f.isFile) { fetch(key, g, onReady); return null }
        val b = decode(f, w, h) ?: return null
        return Photo(b, e.optDouble("x", CityPhotoRules.DEFAULT_X.toDouble()).toFloat(),
            e.optDouble("y", CityPhotoRules.DEFAULT_Y.toDouble()).toFloat(), CityPhotoRules.credit(c.name))
    }

    private fun decode(f: File, w: Int, h: Int): Bitmap? {
        val stamp = f.lastModified() xor (w.toLong() shl 20) xor h.toLong()
        cached?.let { (p, b, s) -> if (p == f.path && s == stamp) return b }
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        if (o.outWidth <= 0) return null
        val opts = BitmapFactory.Options().apply { inSampleSize = PhotoFrame.sampleSize(o.outWidth, o.outHeight, w, h) }
        var b = try { BitmapFactory.decodeFile(f.path, opts) } catch (_: OutOfMemoryError) { null } ?: return null
        // Decode steps are powers of two; trim to the exact size so the GPU uploads and draws fewer pixels.
        PhotoFrame.coverSize(b.width, b.height, w, h)?.let { (tw, th) ->
            try { Bitmap.createScaledBitmap(b, tw, th, true).also { if (it !== b) b.recycle() } } catch (_: OutOfMemoryError) { null }
        }?.let { b = it }
        cached = Triple(f.path, b, stamp)
        return b
    }

    /** Searches (if needed) and downloads the current photo for [key], once at a time per city. */
    private fun fetch(key: String, g: Game, onReady: () -> Unit) {
        synchronized(busy) { if (!busy.add(key)) return }
        try {
            worker.execute {
                try {
                    if (work(key, g)) { version.incrementAndGet(); onReady() }
                } catch (_: Throwable) {
                } finally {
                    synchronized(busy) { busy.remove(key) }
                }
            }
        } catch (_: Exception) {
            synchronized(busy) { busy.remove(key) }
        }
    }

    private fun work(key: String, g: Game): Boolean {
        val label = CityPhotoRules.placeLabel(g)
        var e = entry(key) ?: JSONObject().put("label", label)
        if (current(e) == null) {
            var found = emptyList<CityPhotoRules.Candidate>()
            var failed = false
            for (q in CityPhotoRules.queries(g)) {
                val body = get("$API/search/photos?orientation=landscape&per_page=${CityPhotoRules.PER_SEARCH}&query=" +
                    URLEncoder.encode(q, "UTF-8"))
                if (body == null) { failed = true; break }
                found = CityPhotoRules.rank(CityPhotoRules.parseSearch(body))
                if (found.isNotEmpty()) { Graph.log(Area.APP, "City photos: ${found.size} for \"$q\""); break }
            }
            val now = System.currentTimeMillis()
            if (found.isEmpty()) {
                val state = if (failed) "fail" else "none"
                edit(key, label) { it.put("at", now).put("v", CityPhotoRules.SEARCH_VERSION).put("state", state) }
                if (!failed) Graph.log(Area.APP, "City photos: nothing found for $label")
                return false
            }
            val arr = JSONArray()
            for (c in found) arr.put(JSONObject().put("id", c.id).put("raw", c.raw).put("w", c.width).put("h", c.height)
                .put("name", c.name).put("profile", c.profile).put("dl", c.download))
            e = edit(key, label) {
                it.put("at", now).put("v", CityPhotoRules.SEARCH_VERSION)
                    .put("cands", arr).put("idx", 0).put("state", "ok")
                    .put("x", CityPhotoRules.DEFAULT_X.toDouble()).put("y", CityPhotoRules.DEFAULT_Y.toDouble())
            }
        }
        return download(key, e)
    }

    /** Downloads the current photo's image and tells Unsplash it was used (their guideline), once per photo. */
    private fun download(key: String, e: JSONObject): Boolean {
        val c = current(e) ?: return false
        val f = file(key, c.id)
        if (!f.isFile) {
            val bytes = getBytes(CityPhotoRules.imageUrl(c.raw)) ?: return false
            val tmp = File(f.path + ".tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(f)) { tmp.delete(); return false }
        }
        val pinged = e.optJSONArray("pinged") ?: JSONArray()
        if ((0 until pinged.length()).none { pinged.optString(it) == c.id }) {
            get(c.download)
            edit(key, e.optString("label")) { x ->
                val p = x.optJSONArray("pinged") ?: JSONArray()
                if ((0 until p.length()).none { p.optString(it) == c.id }) p.put(c.id)
                x.put("pinged", p)
            }
        }
        return true
    }

    /** Phone page: the next search result for [key]; framing goes back to the default. */
    fun next(key: String, onDone: (Boolean) -> Unit) {
        val e = entry(key)
        val list = e?.let { cands(it) }.orEmpty()
        if (e == null || list.size < 2) { onDone(false); return }
        val old = current(e)
        val fresh = edit(key, e.optString("label")) {
            it.put("idx", CityPhotoRules.next(it.optInt("idx", 0), list.size))
                .put("x", CityPhotoRules.DEFAULT_X.toDouble()).put("y", CityPhotoRules.DEFAULT_Y.toDouble())
        }
        old?.let { file(key, it.id).delete() }
        try {
            worker.execute {
                val ok = try { download(key, fresh) } catch (_: Throwable) { false }
                version.incrementAndGet()
                onDone(ok)
            }
        } catch (_: Exception) { onDone(false) }
    }

    fun setFocus(key: String, x: Float, y: Float): Boolean {
        val e = entry(key) ?: return false
        if (current(e) == null) return false
        edit(key, e.optString("label")) {
            it.put("x", x.coerceIn(0f, 1f).toDouble()).put("y", y.coerceIn(0f, 1f).toDouble())
        }
        version.incrementAndGet()
        return true
    }

    /** GET /api/v1/cityphoto?key=: the current photo's bytes (JPEG), or null. */
    fun bytes(key: String): ByteArray? {
        val e = entry(key) ?: return null
        val c = current(e) ?: return null
        return file(key, c.id).takeIf { it.isFile }?.readBytes()
    }

    /**
     * GET /api/v1/cityphotos: cities with a photo, most recently shown first, with framing, credit and the sport's
     * fade. "enabled" is false in a build without an Unsplash key.
     */
    fun json(): String {
        val doc = all()
        val rows = doc.keys().asSequence().mapNotNull { key -> doc.optJSONObject(key)?.let { key to it } }
            .filter { (key, e) -> current(e)?.let { file(key, it.id).isFile } == true }
            .sortedByDescending { it.second.optLong("seen", 0L) }
            .take(PHONE_MAX).toList()
        val arr = JSONArray()
        for ((key, e) in rows) {
            val c = current(e) ?: continue
            val lg = e.optString("league")
            val (fw, fd) = SportPhotos.fade(lg)
            arr.put(JSONObject().put("key", key).put("label", e.optString("label")).put("league", lg)
                .put("sport", Sports.label(lg)).put("id", c.id).put("credit", CityPhotoRules.credit(c.name))
                .put("profile", c.profile).put("count", cands(e).size)
                .put("x", e.optDouble("x", CityPhotoRules.DEFAULT_X.toDouble()))
                .put("y", e.optDouble("y", CityPhotoRules.DEFAULT_Y.toDouble()))
                .put("fw", fw.toDouble()).put("fd", fd.toDouble()))
        }
        return JSONObject().put("enabled", enabled()).put("cities", arr)
            .put("aspect", SportPhotos.cardAspect.toDouble()).toString()
    }

    private fun allowed(): Boolean {
        synchronized(requests) {
            val now = System.currentTimeMillis()
            requests.removeAll { now - it >= 3600_000L }
            if (!CityPhotoRules.underLimit(requests, now)) return false
            requests.add(now)
            return true
        }
    }

    /** An API call with the app's key; null on any failure or when over the hourly limit. */
    private fun get(address: String): String? {
        if (!allowed()) { Graph.log(Area.APP, "City photos: hourly limit reached, waiting"); return null }
        return try {
            val c = URL(address).openConnection() as HttpURLConnection
            c.connectTimeout = 10_000; c.readTimeout = 15_000
            c.setRequestProperty("Authorization", "Client-ID " + BuildConfig.UNSPLASH_KEY)
            c.setRequestProperty("Accept-Version", "v1")
            try {
                if (c.responseCode != 200) { Graph.log(Area.APP, "City photos: Unsplash answered ${c.responseCode}"); null }
                else c.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
            } finally { c.disconnect() }
        } catch (e: Exception) { Graph.log(Area.APP, "City photos: ${e.javaClass.simpleName}"); null }
    }

    /** Image files don't count against Unsplash's limit and need no key. */
    private fun getBytes(address: String): ByteArray? = try {
        val c = URL(address).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 20_000
        try {
            if (c.responseCode != 200) null
            else c.inputStream.use { s -> s.readBytes().takeIf { it.size in 1..(8 shl 20) } }
        } finally { c.disconnect() }
    } catch (_: Exception) { null }
}
