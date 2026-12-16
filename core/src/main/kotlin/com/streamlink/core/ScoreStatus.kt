package com.streamlink.core

/**
 * Lets ESPN decide the status of a list item that matches a game. Pure (games are passed in), unit tested.
 * An item with no matching game gets exactly the start-time status of [ListStatus.byTime].
 */
object ScoreStatus {
    /** [item] carries the effective start (ESPN's kickoff when matched); [badge] is a finished label ("Final", "Postponed", "Canceled") or null. */
    class Resolved(val item: ListItem, val status: String, val badge: String?)

    /** "Postponed" / "Canceled" when ESPN says the game will not be played as scheduled, else null. */
    fun cancelLabel(g: Game): String? {
        when (g.statusName.uppercase()) {
            "STATUS_POSTPONED" -> return "Postponed"
            "STATUS_CANCELED", "STATUS_CANCELLED" -> return "Canceled"
        }
        if (g.state != "in") {
            val d = g.shortDetail.lowercase()
            if (d.contains("postponed")) return "Postponed"
            if (d.contains("canceled") || d.contains("cancelled")) return "Canceled"
        }
        return null
    }

    /** The game this item is about, if any (cached per games list). */
    fun gameFor(item: ListItem, games: List<Game> = emptyList()): Game? =
        if (games.isEmpty()) null
        else try { ScoreMatch.find(ListText.displayTitle(item), item.startMillis, games) } catch (_: Exception) { null }

    /**
     * [offline]: whether the item's stream was found dead at the source a short while ago ([OfflineMarks]); such an item
     * is Finished with badge "Offline", whatever the clock or ESPN says, so it drops out of the Live rows until the mark ends.
     */
    fun resolve(
        item: ListItem, now: Long, games: List<Game> = emptyList(),
        offline: (String) -> Boolean = { false },
    ): Resolved {
        val r = resolveScores(item, now, games)
        return if (offline(item.url)) Resolved(r.item, ListStatus.FINISHED, OFFLINE_BADGE) else r
    }

    private fun resolveScores(item: ListItem, now: Long, games: List<Game> = emptyList()): Resolved {
        val g = gameFor(item, games) ?: return Resolved(item, ListStatus.byTime(item, now), null)
        val moved = if (item.startMillis == g.startMillis) item else item.copy(startMillis = g.startMillis)
        cancelLabel(g)?.let { return Resolved(moved, ListStatus.FINISHED, it) }
        return when (g.state) {
            "in" -> Resolved(moved, ListStatus.LIVE, null)
            "post" -> Resolved(moved, ListStatus.FINISHED, "Final")
            else -> {
                // Before kickoff ESPN knows better than the site's "live" marker: kickoff time decides (Soon/Later).
                Resolved(moved, ListStatus.byTime(moved.copy(liveHint = false), now), null)
            }
        }
    }
}

/** The badge an event dead at the source gets (Sports: OfflineMarks.BADGE). */
const val OFFLINE_BADGE = "Offline"
