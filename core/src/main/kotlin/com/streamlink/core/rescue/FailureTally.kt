package com.streamlink.core.rescue

import org.json.JSONObject

/**
 * The 7-day failure tally at the top of reports (StreamLink Next, Phase 3): how often each kind of trouble happened
 * per day, so a report shows whether a build is better or worse than the last. Kept as one small JSON document
 * {"2026-12-16": {"stalled": 3, ...}}; days older than [DAYS] are dropped on each write. Pure: days come as text.
 */
object FailureTally {
    const val DAYS = 7

    /** [doc] with one more [what] on [day] (yyyy-MM-dd), keeping only the newest [DAYS] days. */
    fun add(doc: String?, day: String, what: String): String {
        val o = try { JSONObject(doc ?: "{}") } catch (_: Exception) { JSONObject() }
        val d = o.optJSONObject(day) ?: JSONObject().also { o.put(day, it) }
        d.put(what, d.optInt(what) + 1)
        val keep = o.keys().asSequence().toList().sortedDescending().take(DAYS).toSet()
        o.keys().asSequence().toList().filter { it !in keep }.forEach { o.remove(it) }
        return o.toString()
    }

    /** "Last 7 days: stalled 5, link expired 1 (3 days with trouble)", or null with nothing to tell. [today] limits the window. */
    fun summary(doc: String?, days: List<String>): String? {
        val o = try { JSONObject(doc ?: return null) } catch (_: Exception) { return null }
        val totals = LinkedHashMap<String, Int>()
        var withTrouble = 0
        for (day in days) {
            val d = o.optJSONObject(day) ?: continue
            if (d.length() > 0) withTrouble++
            d.keys().forEach { k -> totals[k] = (totals[k] ?: 0) + d.optInt(k) }
        }
        if (totals.isEmpty()) return null
        return "Last 7 days: " + totals.entries.sortedByDescending { it.value }.joinToString(", ") { "${it.key} ${it.value}" } +
            " ($withTrouble day${if (withTrouble == 1) "" else "s"} with trouble)"
    }
}
