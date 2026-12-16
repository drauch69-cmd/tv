package com.streamlink.core.store

import org.json.JSONObject

/**
 * StreamLink Next's settings backup: one JSON file with the settings document (lists, recent plays, choices) and the
 * learned facts. Saved and restored from the phone page. The TV's own pairing PIN and crash bookkeeping are never
 * taken from a backup (a restore must not lock the phone out). Pure.
 */
object NextBackup {
    const val MARK = "streamlink_next_backup"
    const val VERSION = 1
    /** Settings that belong to this TV, not to the user's choices. */
    val LOCAL = setOf("phone_pin", "last_exit_reported")

    fun make(settings: String, facts: String, now: Long): String = JSONObject()
        .put(MARK, VERSION).put("savedAt", now)
        .put("settings", JSONObject(settings)).put("facts", JSONObject(facts))
        .toString()

    class Parsed(val settings: String, val facts: String?)

    /** The backup's parts, the settings already merged with this TV's own [LOCAL] keys from [current]. Null when [text] isn't a Next backup this build can read. */
    fun read(text: String, current: String): Parsed? {
        val o = try { JSONObject(text) } catch (_: Exception) { return null }
        val v = o.optInt(MARK, 0)
        if (v < 1 || v > VERSION) return null
        val s = o.optJSONObject("settings") ?: return null
        val cur = try { JSONObject(current) } catch (_: Exception) { JSONObject() }
        LOCAL.forEach { k -> s.remove(k); if (cur.has(k)) s.put(k, cur.get(k)) }
        return Parsed(s.toString(), o.optJSONObject("facts")?.toString())
    }
}
