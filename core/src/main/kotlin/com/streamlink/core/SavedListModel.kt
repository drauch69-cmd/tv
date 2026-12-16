package com.streamlink.core

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * [sports] holds any of "nfl", "cfb", "nba", "cbb" (empty = no sport); see [Sports]. One index page can mix leagues.
 * [rank]: the user's ranking of lists, 1 = best; null = unranked (see [Ranking]). Ranked lists' streams come first.
 */
data class SavedList(
    val id: String, val name: String, val url: String, val sports: Set<String> = emptySet(),
    val rank: Int? = null,
) {
    fun has(league: String): Boolean = league in sports
}

/**
 * The list ranking rules. Pure, so it can be unit tested.
 * Ranked lists come first, by rank (1 = best); unranked lists follow in saved order. Ranks are always 1..k with
 * no gaps or ties ([normalize]); giving a list a taken rank moves the others down one ([set]).
 */
object Ranking {
    /**
     * The site a list belongs to, for ranking (user, 2026-11-22: "rank by the general domain"): the site's name without
     * its ending ("thetvapp" for thetvapp.plus and thetvapp.to), or the whole host when the name is too short to mean
     * something. Lists of one site share one rank.
     */
    fun siteOf(l: SavedList): String {
        val host = SiteKey.ofUrl(l.url) ?: return l.url
        val n = SiteKey.name(host)
        return if (n != null && n.length >= SiteKey.MIN_NAME) n else host
    }

    /** Sites in [lists] best first: ranked by their best list's rank (ties: first saved), unranked sites after. */
    private fun siteOrder(lists: List<SavedList>): Pair<List<String>, List<String>> {
        val first = LinkedHashMap<String, Int>()
        val best = HashMap<String, Int>()
        lists.forEachIndexed { i, l ->
            val k = siteOf(l)
            first.putIfAbsent(k, i)
            l.rank?.let { r -> best[k] = minOf(best[k] ?: r, r) }
        }
        val ranked = best.keys.sortedWith(compareBy({ best[it] }, { first[it] }))
        return ranked to first.keys.filter { it !in best }
    }

    private fun assign(lists: List<SavedList>, siteRanks: Map<String, Int>): List<SavedList> {
        if (lists.all { it.rank == siteRanks[siteOf(it)] }) return lists
        return lists.map { l -> siteRanks[siteOf(l)].let { r -> if (l.rank == r) l else l.copy(rank = r) } }
    }

    /**
     * [lists] with ranks per site: every list of a site gets the site's rank, sites numbered 1..k by their best list's
     * rank; unranked sites stay null. Same object if already clean.
     */
    fun normalize(lists: List<SavedList>): List<SavedList> {
        val (ranked, _) = siteOrder(lists)
        return assign(lists, ranked.withIndex().associate { it.value to it.index + 1 })
    }

    /**
     * The lists after giving list [id]'s site rank [rank] (null = unranked). The site is taken out of the ranking, then
     * put in at [rank] (clamped to 1..ranked+1), and the sites are renumbered. Saved order is never changed. An [id]
     * that does not exist changes nothing (same object).
     */
    fun set(lists: List<SavedList>, id: String, rank: Int?): List<SavedList> {
        val target = lists.firstOrNull { it.id == id } ?: return lists
        val site = siteOf(target)
        val clean = normalize(lists)
        val order = siteOrder(clean).first.filter { it != site }.toMutableList()
        if (rank != null) order.add((rank - 1).coerceIn(0, order.size), site)
        val next = assign(clean, order.withIndex().associate { it.value to it.index + 1 })
        return if (next == lists) lists else next
    }

    /** Every list id, best first: ranked by rank, then unranked in saved order. */
    fun order(lists: List<SavedList>): List<String> = sorted(lists).map { it.id }

    /** [lists] best first (see [order]). */
    fun sorted(lists: List<SavedList>): List<SavedList> {
        // A site's lists stay together (in saved order), sites in rank order, unranked sites in saved order.
        val first = HashMap<String, Int>()
        lists.forEachIndexed { i, l -> first.putIfAbsent(siteOf(l), i) }
        return lists.withIndex().sortedWith(compareBy({ it.value.rank ?: Int.MAX_VALUE }, { first[siteOf(it.value)] }, { it.index }))
            .map { it.value }
    }

    /**
     * [items] grouped by their list's place in [order] (best list first); items of the same list, and items whose
     * list is not in [order], keep their order (the latter go last). [order] null or empty: [items] unchanged.
     */
    fun <T> sort(items: List<T>, order: List<String>?, listIdOf: (T) -> String): List<T> {
        if (order.isNullOrEmpty() || items.size < 2) return items
        val pos = order.withIndex().associate { it.value to it.index }
        return items.withIndex().sortedWith(compareBy({ pos[listIdOf(it.value)] ?: Int.MAX_VALUE }, { it.index })).map { it.value }
    }

    /** "#1", or "" when unranked. */
    fun label(rank: Int?): String = if (rank == null) "" else "#$rank"
}

/** The sports a saved list can be tagged with. */
object Sports {
    const val NFL = "nfl"
    const val CFB = "cfb"
    const val NBA = "nba"
    const val CBB = "cbb"
    /** Allowed non-empty values, in display order. */
    val ALL = listOf(NFL, CFB, NBA, CBB)
    fun label(sport: String): String = when (sport) { NFL -> "NFL"; CFB -> "College football"; NBA -> "NBA"; CBB -> "College basketball"; else -> "" }
    /** Unknown values read as "" (no sport). */
    fun clean(raw: String?): String = raw?.trim()?.lowercase()?.takeIf { it in ALL } ?: ""
    /** Cleans every value, drops unknown ones and returns the rest in [ALL] order. */
    fun cleanSet(raw: Iterable<String?>): Set<String> {
        val have = raw.map { clean(it) }.filter { it.isNotEmpty() }.toSet()
        return ALL.filterTo(LinkedHashSet()) { it in have }
    }
    /** "nfl,cfb" (comma-separated; empty or unknown values ignored) to a clean set. */
    fun parse(raw: String?): Set<String> = cleanSet((raw ?: "").split(','))
}

/** The lists JSON kept in preferences. Pure, so it can be unit tested. */
object SavedListsJson {
    fun parse(text: String): List<SavedList> = try {
        val a = JSONArray(text)
        (0 until a.length()).mapNotNull { i ->
            a.optJSONObject(i)?.let { o ->
                val id = o.optString("id"); val url = o.optString("url")
                if (id.isEmpty() || url.isEmpty()) null
                else SavedList(id, o.optString("name").ifEmpty { UrlText.host(url) }, url, readSports(o), readRank(o))
            }
        }.let { Ranking.normalize(it) }
    } catch (_: Exception) {
        emptyList()
    }

    /** "rank" (1 or more) if present; else the older single "preferred" mark reads as rank 1; else unranked. */
    private fun readRank(o: JSONObject): Int? {
        if (o.has("rank") && !o.isNull("rank")) return o.optInt("rank", 0).takeIf { it >= 1 }
        return if (o.optBoolean("preferred", false)) 1 else null
    }

    /** The "sports" array if present, else the older single "sport" string. */
    private fun readSports(o: JSONObject): Set<String> {
        val arr = o.optJSONArray("sports")
        if (arr != null) return Sports.cleanSet((0 until arr.length()).map { arr.optString(it) })
        return Sports.cleanSet(listOf(o.optString("sport")))
    }

    fun toJson(lists: List<SavedList>): String {
        val a = JSONArray()
        lists.forEach { l ->
            a.put(JSONObject().put("id", l.id).put("name", l.name).put("url", l.url).put("sports", JSONArray(l.sports.toList())).put("rank", l.rank ?: JSONObject.NULL))
        }
        return a.toString()
    }
}

/**
 * Thread-safe in-memory memo keyed by id. Remembers loaded values (also "nothing there") so the same
 * object is returned until it is replaced or invalidated. Pure, so it can be unit tested.
 */
class CacheMemo<T : Any> {
    private val map = HashMap<String, Any>() // value, or NONE for "loaded, nothing there"
    private object NONE

    @Suppress("UNCHECKED_CAST")
    @Synchronized
    fun get(id: String, load: () -> T?): T? {
        val have = map[id]
        if (have != null) return if (have === NONE) null else have as T
        val v = load()
        map[id] = v ?: NONE
        return v
    }

    @Synchronized fun put(id: String, value: T) { map[id] = value }
    @Synchronized fun invalidate(id: String) { map.remove(id) }
}

/** The last successful read of a list and when it happened. */
data class CachedList(val result: ListResult, val readAt: Long)
