package com.streamlink.core

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Score text for the list rows and the details card. */
object ScoreText {
    private fun tag(s: TeamSide) = s.abbr.ifBlank { s.shortName }.ifBlank { s.displayName }
    private fun name(s: TeamSide) = s.shortName.ifBlank { s.displayName }
    private fun pts(s: TeamSide) = s.score.ifBlank { "0" }

    // College basketball plays in halves, so ESPN's live text reads "12:34 - 2nd Half": only "Halftime" is the break there.
    private fun isHalf(g: Game) = g.shortDetail.contains(if (g.league == "cbb") "halftime" else "half", ignoreCase = true)

    /** "Q3 8:42" built from period and clock (ESPN's own text reads "8:42 - 3rd"); its text for breaks and delays. */
    private fun liveStatus(g: Game, sep: String): String {
        val d = g.shortDetail
        return when {
            isHalf(g) -> if (sep == " ") "Half" else "Halftime"
            d.contains("end", ignoreCase = true) || d.contains("delay", ignoreCase = true) -> d
            // College basketball: two halves (H1, H2), then OT, 2OT...
            g.league == "cbb" && g.period in 1..2 -> "H${g.period}$sep${g.clock}".trimEnd(' ', '·')
            g.league == "cbb" && g.period > 2 -> {
                val ot = g.period - 2
                "${if (ot == 1) "OT" else "${ot}OT"}$sep${g.clock}".trimEnd(' ', '·')
            }
            g.period in 1..4 -> "Q${g.period}$sep${g.clock}".trimEnd(' ', '·')
            g.league == "nba" && g.period > 4 -> {
                // NBA: 4 quarters, then OT, 2OT, 3OT...
                val ot = g.period - 4
                val label = if (ot == 1) "OT" else "${ot}OT"
                "$label$sep${g.clock}".trimEnd(' ', '·')
            }
            g.period > 4 -> if (g.league == "nfl" && g.clock.isNotBlank()) "OT$sep${g.clock}" else d.ifBlank { "OT" }
            d.isNotBlank() -> d
            else -> "Live"
        }
    }

    private val KICKOFF = DateTimeFormatter.ofPattern("EEE h:mm a")

    private fun finalStatus(g: Game): String = if (g.shortDetail.startsWith("Final", ignoreCase = true)) g.shortDetail else "Final"

    /** A team's points for big score displays ("0" when ESPN sent none). */
    fun points(s: TeamSide): String = pts(s)

    /** Status under a big score: "Q3 · 8:42", "Halftime", "Final", "Postponed"; null before the game starts. */
    fun status(g: Game): String? {
        ScoreStatus.cancelLabel(g)?.let { return it }
        return when (g.state) {
            "in" -> liveStatus(g, " · ")
            "post" -> finalStatus(g)
            else -> null
        }
    }

    /** One short line for a list row; null before the game starts. */
    fun rowLine(g: Game): String? {
        ScoreStatus.cancelLabel(g)?.let { return it }
        val score = "${tag(g.away)} ${pts(g.away)} – ${tag(g.home)} ${pts(g.home)}"
        return when (g.state) {
            "in" -> "$score · ${liveStatus(g, " ")}"
            "post" -> "${finalStatus(g)} · $score"
            else -> null
        }
    }

    /** Lines for the details card; the first one is the headline. Kickoff is shown in [zone] (the TV's own). */
    fun cardLines(g: Game, zone: ZoneId = ZoneId.systemDefault()): List<String> {
        val out = ArrayList<String>()
        val cancelled = ScoreStatus.cancelLabel(g)
        if (cancelled != null) {
            fun side(s: TeamSide) = if (s.record.isBlank()) name(s) else "${name(s)} (${s.record})"
            out.add("${side(g.away)} at ${side(g.home)}")
            out.add(cancelled)
        } else if (g.state == "in" || g.state == "post") {
            out.add("${name(g.away)} ${pts(g.away)} – ${name(g.home)} ${pts(g.home)}")
            out.add(if (g.state == "in") liveStatus(g, " · ") else finalStatus(g))
            val extra = listOf(g.away.record, g.home.record, g.broadcast).filter { it.isNotBlank() }
            if (extra.isNotEmpty()) out.add(extra.joinToString(" · "))
        } else {
            fun side(s: TeamSide) = if (s.record.isBlank()) name(s) else "${name(s)} (${s.record})"
            out.add("${side(g.away)} at ${side(g.home)}")
            out.add((if (g.league == "nba" || g.league == "cbb") "Tip-off " else "Kickoff ") + KICKOFF.format(java.time.Instant.ofEpochMilli(g.startMillis).atZone(zone)))
            if (g.broadcast.isNotBlank()) out.add(g.broadcast)
        }
        return out
    }
}
