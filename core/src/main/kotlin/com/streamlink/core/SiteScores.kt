package com.streamlink.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * The site scorecard (diagnostics): for each site, its most recent plays, each a time and how long the picture took
 * (or a failure). Pure; the app keeps the JSON in its settings. Only the last [KEEP] plays per site count, so a site
 * that changed (better or worse) shows it within a few nights. At most [MAX_SITES] sites (least recently played go).
 *
 * Stored as {"site": [[at, ms], ...]}, oldest first; ms = -1 for a play with no picture.
 */
object SiteScores {
    const val KEEP = 20
    const val MAX_SITES = 40
    const val FAILED = -1L

    data class Row(
        val site: String, val plays: Int, val pictures: Int,
        /** Median time to the picture over the plays that got one; null when none did. */
        val medianMs: Long?,
        val lastAt: Long, val lastOk: Boolean,
    ) {
        val failures get() = plays - pictures
        /** Share of plays that got a picture, 0..100. */
        val percent get() = if (plays == 0) 0 else (pictures * 100 + plays / 2) / plays
    }

    /** [json] with one more play on [site] at [at]: the picture after [pictureMs], or null for no picture. */
    fun record(json: String, site: String, at: Long, pictureMs: Long?): String {
        val o = parse(json)
        val key = site.lowercase().ifBlank { return o.toString() }
        val a = o.optJSONArray(key) ?: JSONArray()
        a.put(JSONArray().put(at).put(pictureMs?.coerceAtLeast(0) ?: FAILED))
        while (a.length() > KEEP) a.remove(0)
        o.put(key, a)
        if (o.length() > MAX_SITES) {
            val oldest = o.keys().asSequence().minByOrNull { lastAt(o.optJSONArray(it)) }
            if (oldest != null) o.remove(oldest)
        }
        return o.toString()
    }

    /** Every site's row, the most played first (ties: most recent first). */
    fun rows(json: String): List<Row> {
        val o = parse(json)
        return o.keys().asSequence().mapNotNull { k ->
            val a = o.optJSONArray(k) ?: return@mapNotNull null
            val plays = (0 until a.length()).mapNotNull { a.optJSONArray(it) }.filter { it.length() >= 2 }
            if (plays.isEmpty()) return@mapNotNull null
            val times = plays.map { it.optLong(1, FAILED) }.filter { it >= 0 }.sorted()
            val last = plays.last()
            Row(k, plays.size, times.size, if (times.isEmpty()) null else times[times.size / 2], last.optLong(0), last.optLong(1, FAILED) >= 0)
        }.sortedWith(compareByDescending<Row> { it.plays }.thenByDescending { it.lastAt }).toList()
    }

    private fun lastAt(a: JSONArray?): Long = a?.optJSONArray(a.length() - 1)?.optLong(0) ?: 0L

    private fun parse(json: String): JSONObject = try { JSONObject(json.ifBlank { "{}" }) } catch (_: Exception) { JSONObject() }
}

/**
 * Report history (diagnostics): the reports of the last [KEEP] plays, newest first. Pure; the app keeps the JSON in a
 * file. Each entry: when the play started, a title (the game or the site), how it ended, and the report text (capped).
 */
object PlayHistory {
    const val KEEP = 25
    const val MAX_TEXT = 150_000

    data class Entry(val at: Long, val title: String, val outcome: String, val text: String)

    fun add(json: String, e: Entry): String {
        val a = JSONArray().put(toJson(e))
        val old = parse(json)
        for (i in 0 until old.length()) {
            if (a.length() >= KEEP) break
            val o = old.optJSONObject(i) ?: continue
            if (o.optLong("at") == e.at) continue // the same play saved again: the newer copy wins
            a.put(o)
        }
        return a.toString()
    }

    fun list(json: String): List<Entry> {
        val a = parse(json)
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map {
            Entry(it.optLong("at"), it.optString("title"), it.optString("outcome"), it.optString("text"))
        }
    }

    private fun toJson(e: Entry) = JSONObject().put("at", e.at).put("title", e.title.take(120)).put("outcome", e.outcome.take(120))
        .put("text", if (e.text.length <= MAX_TEXT) e.text else e.text.take(MAX_TEXT) + "\n… (cut)")

    private fun parse(json: String): JSONArray = try { JSONArray(json.ifBlank { "[]" }) } catch (_: Exception) { JSONArray() }
}
