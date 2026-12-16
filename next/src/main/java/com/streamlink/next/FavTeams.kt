package com.streamlink.next

import com.streamlink.core.Favourites
import com.streamlink.core.Sports
import com.streamlink.core.log.Area
import org.json.JSONArray
import org.json.JSONObject

/** The favourite teams picked on the phone page (rules: core Favourites). Stored in settings as keys, one per line. */
object FavTeams {
    private const val KEY = "favourite_teams"
    @Volatile var version = 0
        private set

    private fun list(): List<String> = Graph.settings.string(KEY).split('\n').filter { it.isNotBlank() }

    fun all(): Set<String> = list().toSet()

    fun set(key: String, on: Boolean) {
        val next = Favourites.toggle(list(), key, on)
        Graph.settings.set(KEY, next.joinToString("\n"))
        version++
        Graph.log(Area.PHONE, "Phone " + (if (on) "added" else "removed") + " a favourite team (${next.size} now)")
        Lists.poke()
    }

    /** For the phone page: each sport's teams from today's and the coming days' games, with the favourites marked. */
    fun json(): JSONObject {
        val favs = all()
        val games = Feed.inputs().games
        val sports = JSONArray()
        for (lg in Sports.ALL) {
            val teams = JSONArray()
            Favourites.teams(games, lg).forEach { t -> teams.put(JSONObject().put("key", t.key).put("name", t.name).put("fav", t.key in favs)) }
            // A favourite with no game in view still shows, so it can be taken off.
            favs.filter { it.startsWith("$lg:") && Favourites.teams(games, lg).none { t -> t.key == it } }
                .forEach { teams.put(JSONObject().put("key", it).put("name", it.substringAfter(':').uppercase()).put("fav", true)) }
            sports.put(JSONObject().put("league", lg).put("name", Sports.label(lg)).put("teams", teams))
        }
        return JSONObject().put("sports", sports)
    }
}
