package com.streamlink.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * The streams remembered for a page that played (StreamLink Next, fact kind "last_address"): the one that showed the
 * picture first, then the page's others, so the next open still has backups to switch to. Only the first is checked
 * before it plays. Documents saved before 2026-12-22 hold one stream and still read. Pure, never throws.
 */
object SavedSources {
    const val MAX = 6

    /** [played] first, then the rest of [all] in order, each address once, at most [MAX]. */
    fun encode(all: List<Source>, played: Source): String {
        val list = (listOf(played) + all).distinctBy { it.url }.take(MAX)
        val first = one(list.first())
        if (list.size > 1) first.put("more", JSONArray().apply { list.drop(1).forEach { put(one(it)) } })
        return first.toString()
    }

    /** The saved streams, the one that played first; empty when [text] can't be read. */
    fun decode(text: String): List<Source> = try {
        val o = JSONObject(text)
        val first = from(o)
        if (first == null) emptyList() else {
            val more = o.optJSONArray("more")
            listOf(first) + (0 until (more?.length() ?: 0)).mapNotNull { i -> more?.optJSONObject(i)?.let { from(it) } }
        }
    } catch (_: Exception) { emptyList() }

    private fun one(s: Source): JSONObject {
        val refs = JSONArray()
        s.referers.forEach { refs.put(it) }
        val headers = JSONObject()
        s.headers.forEach { (k, v) -> headers.put(k, v) }
        return JSONObject().put("url", s.url).put("label", s.label).put("mime", s.mime).put("referers", refs).put("headers", headers)
    }

    private fun from(o: JSONObject): Source? {
        val url = o.optString("url").ifEmpty { return null }
        val refs = o.optJSONArray("referers")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        val h = o.optJSONObject("headers")
        val headers = h?.keys()?.asSequence()?.associateWith { h.optString(it) } ?: emptyMap()
        return Source(url, headers, refs, o.optString("label"), mime = o.optString("mime"))
    }
}
