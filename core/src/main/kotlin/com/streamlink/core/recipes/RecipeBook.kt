package com.streamlink.core.recipes

import org.json.JSONObject

/**
 * Checks `recipes.json` (site knowledge as data) before the app uses it (StreamLink Next).
 *
 * The file is fetched from GitHub without a build, so anyone editing it, the user or a free chatbot, can break it.
 * Rules: a file that isn't JSON or has no "sites" array is refused whole and the last good copy stays in use; inside
 * a good file, a single bad entry is dropped and named in [Checked.problems], the rest is used. Unknown fields are
 * allowed (older builds must accept newer files) but reported, since a typo in a field name silently does nothing.
 */
object RecipeBook {

    data class Checked(
        /** The entries that passed, as JSON text, in file order. */
        val sites: List<JSONObject>,
        val problems: List<String>,
        /** False = the whole file was refused. */
        val usable: Boolean,
    )

    private val TOP = setOf("host", "item", "title", "subtitle", "time", "link", "section", "live", "zone", "habit", "feed", "aliases", "player")
    private val FEED = setOf("url", "items", "filter", "link", "title", "subtitle", "section", "start", "end", "startUnit", "live")
    private val HABIT = setOf("tap", "x", "y", "taps", "button", "buttons", "secs")
    private val HOST = Regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$")

    fun check(text: String?): Checked {
        val root = try { JSONObject(text ?: return refused("the file is empty")) } catch (e: Exception) {
            return refused("the file is not valid JSON (${e.message?.take(80)})")
        }
        val arr = root.optJSONArray("sites") ?: return refused("the file has no \"sites\" list")
        val ok = ArrayList<JSONObject>()
        val problems = ArrayList<String>()
        val hosts = HashSet<String>()
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i)
            if (e == null) { problems += "entry ${i + 1}: not an object; skipped"; continue }
            val host = e.optString("host").trim().lowercase()
            val where = "entry ${i + 1}" + (if (host.isNotEmpty()) " ($host)" else "")
            val bad = entryProblem(e, host)
            if (bad != null) { problems += "$where: $bad; skipped"; continue }
            if (!hosts.add(host)) { problems += "$where: the same host appears twice; the later one is skipped"; continue }
            for (k in e.keys()) if (k !in TOP && !k.startsWith("_")) problems += "$where: unknown field \"$k\" (ignored)"
            e.optJSONObject("feed")?.keys()?.forEach { k -> if (k !in FEED) problems += "$where: unknown feed field \"$k\" (ignored)" }
            e.optJSONObject("habit")?.keys()?.forEach { k -> if (k !in HABIT) problems += "$where: unknown habit field \"$k\" (ignored)" }
            ok += e
        }
        return Checked(ok, problems, usable = true)
    }

    private fun entryProblem(e: JSONObject, host: String): String? {
        if (host.isEmpty()) return "no \"host\""
        if (!HOST.matches(host)) return "\"host\" must be a bare name like example.com"
        val feed = e.opt("feed")
        if (feed != null) {
            if (feed !is JSONObject) return "\"feed\" must be an object"
            val url = feed.optString("url")
            if (!url.startsWith("https://") && !url.startsWith("http://")) return "\"feed\" needs a \"url\" starting with https://"
            if (feed.has("startUnit") && feed.optString("startUnit") !in setOf("s", "ms")) return "\"startUnit\" must be \"s\" or \"ms\""
        }
        val habit = e.opt("habit")
        if (habit != null) {
            if (habit !is JSONObject) return "\"habit\" must be an object"
            for (k in listOf("x", "y")) if (habit.has(k)) {
                val v = habit.optDouble(k, Double.NaN)
                if (v.isNaN() || v < 0.0 || v > 1.0) return "habit \"$k\" must be a fraction from 0 to 1"
            }
        }
        if (e.has("zone")) {
            val z = e.optString("zone")
            if (try { java.time.ZoneId.of(z); false } catch (_: Exception) { true }) return "\"zone\" \"$z\" is not a time zone name"
        }
        e.optJSONArray("aliases")?.let { a ->
            for (j in 0 until a.length()) if (!HOST.matches(a.optString(j).lowercase())) return "\"aliases\" must be bare names like example.net"
        }
        if (e.has("player") && e.optString("player") !in setOf("native", "site")) return "\"player\" must be \"native\" or \"site\""
        // A list reader needs either the site's data file or a row selector; host-only entries (zone, habit, player) are fine too.
        return null
    }

    private fun refused(why: String) = Checked(emptyList(), listOf("Recipes refused: $why; keeping the last good copy"), usable = false)

    /**
     * Which text to use: [fresh] when it passes, else [lastGood]. Returns the text to keep as the new last good copy
     * (or null when neither is usable) and the problems to report.
     */
    fun choose(fresh: String?, lastGood: String?): Pair<String?, List<String>> {
        val c = check(fresh)
        if (c.usable) return fresh to c.problems
        val old = check(lastGood)
        return (if (old.usable) lastGood else null) to c.problems
    }
}
