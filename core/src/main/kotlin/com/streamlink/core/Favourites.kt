package com.streamlink.core

/**
 * Favourite teams (new in Next, Phase 4): a live game with a favourite team leads the featured card and the Live games
 * row. Picked on the phone page from the teams in today's and the coming days' games. A team is keyed by sport and
 * ESPN abbreviation ("nfl:det"), falling back to its full name. Pure, unit-tested.
 */
object Favourites {
    fun key(league: String, t: TeamSide): String = league + ":" + t.abbr.ifBlank { t.displayName }.trim().lowercase()

    fun has(g: Game, favs: Set<String>): Boolean =
        favs.isNotEmpty() && (key(g.league, g.away) in favs || key(g.league, g.home) in favs)

    data class Team(val key: String, val name: String)

    /** Every team in [games] for [league], once each, by name. */
    fun teams(games: List<Game>, league: String): List<Team> =
        games.filter { it.league == league }.flatMap { listOf(it.away, it.home) }
            .map { Team(key(league, it), it.displayName.ifBlank { it.shortName }.ifBlank { it.abbr }) }
            .filter { it.name.isNotBlank() && !it.key.endsWith(":") }
            .distinctBy { it.key }
            .sortedBy { it.name.lowercase() }

    /** [favs] with [key] added or taken out. At most [MAX] kept (newest last). */
    fun toggle(favs: List<String>, key: String, on: Boolean): List<String> {
        val rest = favs.filter { it != key }
        return if (on) (rest + key).takeLast(MAX) else rest
    }

    const val MAX = 30
}
