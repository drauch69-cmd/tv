package com.streamlink.core

/**
 * The page's own numbered source addresses (assets/page-sources.js, ported from Sports). The Sources panel offers
 * them as other pages of the same site. Pure, so it runs on the JVM.
 */
object PageSources {
    const val MAX = 8

    class Found(val url: String, val label: String, val index: Int)

    /** Parses the answer of page-sources.js "start"/"read". Null while the script is not done (or the answer is unusable). */
    fun parse(raw: String?): List<Found>? {
        if (raw == null || raw == "null") return null
        val o = try {
            val first = MiniJson.parse(raw)
            (if (first is String) MiniJson.parse(first) else first) as? Map<*, *>
        } catch (_: Exception) {
            null
        } ?: return null
        if (o["done"] != true) return null
        val list = o["urls"] as? List<*> ?: return emptyList()
        return list.mapNotNull { e ->
            val m = e as? Map<*, *> ?: return@mapNotNull null
            val url = m["url"] as? String ?: return@mapNotNull null
            if (!(url.startsWith("http://") || url.startsWith("https://"))) return@mapNotNull null
            Found(url, (m["label"] as? String).orEmpty(), (m["index"] as? Number)?.toInt() ?: 0)
        }
    }

    private fun key(url: String) = GameFolders.urlKey(url.substringBefore('#'))

    /** Label and address of each, never [pageUrl] itself or one in [existing], each once, at most [MAX]. */
    fun pick(pageUrl: String, found: List<Found>, existing: Collection<String> = emptyList()): List<Pair<String, String>> {
        val seen = HashSet<String>()
        seen.add(key(pageUrl))
        existing.forEach { seen.add(key(it)) }
        val out = ArrayList<Pair<String, String>>()
        for (f in found) {
            if (out.size >= MAX) break
            if (!seen.add(key(f.url))) continue
            out.add(f.label.trim().ifEmpty { "Source ${out.size + 1}" } to f.url)
        }
        return out
    }
}
