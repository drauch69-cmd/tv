package com.streamlink.core.store

import org.json.JSONArray
import org.json.JSONObject

/** Where a store keeps its text. The Android side backs this with a file or one preferences entry. */
interface TextSlot {
    fun read(): String?
    fun write(text: String)
}

/** A slot in memory, for tests and for runs where saving failed. */
class MemorySlot(private var text: String? = null) : TextSlot {
    override fun read() = text
    override fun write(text: String) { this.text = text }
}

/** What a kind of learned fact is called on the phone page, how long it lasts and how many are kept. */
data class FactKind(val id: String, val label: String, val ttlMs: Long, val max: Int)

/** One thing the app learned: [value] is the kind's own JSON text. */
data class Fact(val kind: String, val key: String, val value: String, val savedAt: Long, val expiresAt: Long)

/**
 * The one store for everything the app learns by itself (StreamLink Next): site habits, the referer and engine a
 * server accepted, servers that are down, low-delay memory, remembered addresses, offline marks... In Sports these
 * were nine separate memories the user could neither see nor reset (2026-12-16 review). Here every fact has a kind,
 * an expiry and a cap per kind, and the phone page lists them with a "forget" button ([all], [forget]).
 *
 * Saved as one JSON document (version 1) in [slot]. A broken document is treated as empty: learned facts are a
 * speed-up, never needed for the app to work. For the same reason a fact of a kind not in [kinds] (an app mistake)
 * is not saved and does not crash the app: [onProblem] gets one line for the report instead. Thread-safe. Pure: no
 * Android code, time comes from [clock].
 */
class FactStore(
    private val slot: TextSlot,
    kinds: List<FactKind>,
    private val onProblem: (String) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val kinds = kinds.associateBy { it.id }
    private val facts = LinkedHashMap<String, Fact>()
    private var loaded = false

    private fun id(kind: String, key: String) = "$kind\u0000$key"

    @Synchronized private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val now = clock()
        try {
            val o = JSONObject(slot.read() ?: return)
            if (o.optInt("version") != VERSION) return
            val a = o.optJSONArray("facts") ?: return
            for (i in 0 until a.length()) {
                val f = a.optJSONObject(i) ?: continue
                val fact = Fact(f.optString("kind"), f.optString("key"), f.optString("value"), f.optLong("savedAt"), f.optLong("expiresAt"))
                if (fact.kind !in kinds || fact.key.isEmpty() || fact.expiresAt <= now) continue
                facts[id(fact.kind, fact.key)] = fact
            }
        } catch (_: Exception) {
            facts.clear()
        }
    }

    @Synchronized fun get(kind: String, key: String): String? {
        ensureLoaded()
        val f = facts[id(kind, key)] ?: return null
        if (f.expiresAt <= clock()) { facts.remove(id(kind, key)); save(); return null }
        return f.value
    }

    /** Saves [value] under [kind]/[key]; the kind's oldest facts are dropped past its cap. False when [kind] is unknown. */
    @Synchronized fun put(kind: String, key: String, value: String): Boolean {
        val k = kinds[kind] ?: run {
            runCatching { onProblem("Learned fact not saved: unknown kind \"$kind\" (an app mistake; playback is not affected)") }
            return false
        }
        ensureLoaded()
        val now = clock()
        facts.remove(id(kind, key))
        facts[id(kind, key)] = Fact(kind, key, value, now, now + k.ttlMs)
        val ofKind = facts.values.filter { it.kind == kind }
        if (ofKind.size > k.max) ofKind.sortedBy { it.savedAt }.take(ofKind.size - k.max).forEach { facts.remove(id(it.kind, it.key)) }
        save()
        return true
    }

    /** Forgets one fact ([key] given), a whole kind ([key] null) or everything ([kind] null). Returns how many went. */
    @Synchronized fun forget(kind: String? = null, key: String? = null): Int {
        ensureLoaded()
        val gone = facts.values.filter { (kind == null || it.kind == kind) && (key == null || it.key == key) }
        gone.forEach { facts.remove(id(it.kind, it.key)) }
        if (gone.isNotEmpty()) save()
        return gone.size
    }

    /** Every live fact, newest first, for the phone page. */
    @Synchronized fun all(): List<Fact> {
        ensureLoaded()
        val now = clock()
        return facts.values.filter { it.expiresAt > now }.sortedByDescending { it.savedAt }
    }

    fun label(kind: String): String = kinds[kind]?.label ?: kind

    /** The whole store as text, for the settings backup. */
    @Synchronized fun export(): String { ensureLoaded(); return doc().toString() }

    /** Replaces everything with a backup's [text]. False (nothing changed) when it is not a fact document of this version. */
    @Synchronized fun import(text: String): Boolean {
        val o = try { JSONObject(text) } catch (_: Exception) { return false }
        if (o.optInt("version") != VERSION || o.optJSONArray("facts") == null) return false
        slot.write(text)
        facts.clear()
        loaded = false
        ensureLoaded()
        save()
        return true
    }

    private fun doc(): JSONObject {
        val a = JSONArray()
        for (f in facts.values) a.put(
            JSONObject().put("kind", f.kind).put("key", f.key).put("value", f.value)
                .put("savedAt", f.savedAt).put("expiresAt", f.expiresAt),
        )
        return JSONObject().put("version", VERSION).put("facts", a)
    }

    private fun save() {
        try { slot.write(doc().toString()) } catch (_: Exception) { }
    }

    companion object {
        const val VERSION = 1
    }
}
