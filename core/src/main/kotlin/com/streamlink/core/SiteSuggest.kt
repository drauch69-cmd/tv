package com.streamlink.core

import org.json.JSONObject

/**
 * Suggestions about sites (StreamLink Next, 2026-12-16): a site whose list now answers on another address is only
 * suggested ("moved"), never moved by itself; a site whose lists keep failing is shown as "broken" so the user can
 * remove or keep it. Pure, unit tested (org.json and java.net only).
 *
 * Suggestions live in one settings document: {"site": {"kind": "moved"|"broken", "to": newHost or "", "at": millis}}.
 */
object SiteSuggest {
    /** Bad reads in a row before a site counts as not working. */
    const val BROKEN_STREAK = 3

    /** How long the bad reads must have gone on (from the first one) before a site counts as not working. */
    const val BROKEN_MS = 24 * 60 * 60 * 1000L

    const val MOVED = "moved"
    const val BROKEN = "broken"

    data class Entry(val site: String, val kind: String, val to: String, val at: Long)

    /**
     * The new host when a read's final page address is on a different site than the list's address, else null.
     * Callers only pass successful reads.
     */
    fun movedTo(listUrl: String, landedPageUrl: String): String? {
        val from = SiteKey.ofUrl(listUrl) ?: return null
        val landed = SiteKey.ofUrl(landedPageUrl) ?: return null
        return if (from == landed) null else landed
    }

    /** True when the list has failed [BROKEN_STREAK] reads in a row and the first of them was at least [BROKEN_MS] ago. */
    fun notWorking(streak: Int, firstBadAt: Long, now: Long): Boolean =
        streak >= BROKEN_STREAK && now - firstBadAt >= BROKEN_MS

    /** The document with [site] set to a suggestion of [kind] (replaces any earlier one for the site). */
    fun put(doc: String?, site: String, kind: String, to: String, now: Long): String {
        val o = read(doc)
        o.put(site, JSONObject().put("kind", kind).put("to", to).put("at", now))
        return o.toString()
    }

    /** The document without [site]'s suggestion. */
    fun remove(doc: String?, site: String): String {
        val o = read(doc)
        o.remove(site)
        return o.toString()
    }

    /** Every suggestion in the document. A broken document gives none. */
    fun all(doc: String?): List<Entry> {
        val o = read(doc)
        val out = ArrayList<Entry>()
        o.keys().forEach { site ->
            val e = o.optJSONObject(site) ?: return@forEach
            out.add(Entry(site, e.optString("kind"), e.optString("to"), e.optLong("at")))
        }
        return out
    }

    private fun read(doc: String?): JSONObject = try { JSONObject(doc ?: "{}") } catch (_: Exception) { JSONObject() }
}
