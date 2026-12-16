package com.streamlink.core.store

import org.json.JSONObject

/**
 * The one settings document (StreamLink Next): lists, ranks, sport tags, photos' framing, switches... In Sports these
 * were spread over about 23 preference files with no version. Here it is one JSON object with a "version"; older
 * documents are brought up to date by [migrations] when loaded, in order, so a settings backup from any earlier
 * build still restores.
 *
 * Pure: the Android side reads and writes the text ([TextSlot]).
 */
class Settings(private val slot: TextSlot, private val migrations: List<Migration> = emptyList()) {

    /** Turns a document of version [from] into version [from] + 1. */
    class Migration(val from: Int, val change: (JSONObject) -> Unit)

    val version: Int = migrations.maxOfOrNull { it.from + 1 } ?: 1

    private var doc: JSONObject? = null

    /** What happened when the document was loaded, for the report (null = nothing to say). */
    var loadNote: String? = null
        private set

    @Synchronized private fun doc(): JSONObject {
        doc?.let { return it }
        val text = slot.read()
        val loaded = try { if (text.isNullOrBlank()) null else JSONObject(text) } catch (_: Exception) {
            loadNote = "Settings: the settings file could not be read; starting with defaults"
            null
        }
        val d = loaded ?: JSONObject().put("version", version)
        var v = d.optInt("version", 1)
        if (v > version) loadNote = "Settings: saved by a newer build (version $v); keeping what this build understands"
        while (v < version) {
            val m = migrations.firstOrNull { it.from == v } ?: break
            m.change(d)
            v++
            d.put("version", v)
            loadNote = "Settings: brought up to version $v"
        }
        doc = d
        return d
    }

    @Synchronized fun string(key: String, default: String = ""): String = doc().optString(key, default)
    @Synchronized fun int(key: String, default: Int = 0): Int = doc().optInt(key, default)
    @Synchronized fun long(key: String, default: Long = 0): Long = doc().optLong(key, default)
    @Synchronized fun bool(key: String, default: Boolean = false): Boolean = doc().optBoolean(key, default)
    @Synchronized fun obj(key: String): JSONObject? = doc().optJSONObject(key)
    @Synchronized fun has(key: String): Boolean = doc().has(key)

    /** Changes one value and saves. [value] null removes the key. */
    @Synchronized fun set(key: String, value: Any?) {
        require(key != "version") { "version is managed by Settings" }
        val d = doc()
        if (value == null) d.remove(key) else d.put(key, value)
        slot.write(d.toString())
    }

    /** The whole document as text, for the settings backup. */
    @Synchronized fun export(): String = doc().toString()

    /**
     * Replaces everything with [text] (a backup). Refused (false, nothing changed) when it isn't a settings document or
     * comes from a newer build than this one.
     */
    @Synchronized fun import(text: String): Boolean {
        val o = try { JSONObject(text) } catch (_: Exception) { return false }
        if (!o.has("version") || o.optInt("version") > version) return false
        slot.write(text)
        doc = null
        doc()
        slot.write(doc().toString())
        return true
    }
}
