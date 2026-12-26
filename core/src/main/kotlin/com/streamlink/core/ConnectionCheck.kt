package com.streamlink.core

/**
 * Says where a stall came from (2026-12-25, user: fast internet on the phone, red ping and laggy streams on the TV). Three
 * things are watched while a stream plays and put in one report line per stall: how the TV is connected, the ping to the
 * router next to the ping to the internet, and how fast the video pieces arrive against what the stream needs. Pure: the
 * player feeds it; not thread-safe, use from the player's thread.
 */
class ConnectionCheck {
    /** How the TV is connected. [rssi] in dBm, [freqMhz] and [linkMbps] are 0 when unknown. */
    data class Link(
        val wifi: Boolean, val cable: Boolean = false, val freqMhz: Int = 0, val rssi: Int = 0, val linkMbps: Int = 0, val vpn: Boolean = false,
    )

    var link: Link? = null
    /** Answers from the router itself; stays empty when the router doesn't answer such checks. */
    val router = PingStats()

    private class Piece(val bytes: Long, val loadMs: Long, val mediaMs: Long)
    private val pieces = ArrayDeque<Piece>()
    private val loading = HashMap<Long, Long>()
    private var stalls = 0

    /** A new play: pieces and stalls start again (the connection's readings go on). */
    fun newPlay() { pieces.clear(); loading.clear(); stalls = 0 }

    fun pieceStarted(id: Long, now: Long) { loading[id] = now }

    /** The piece's download ended, whatever way. */
    fun pieceEnded(id: Long) { loading.remove(id) }

    /** A finished piece: [bytes] in [loadMs], holding [mediaMs] of video. */
    fun pieceDone(bytes: Long, loadMs: Long, mediaMs: Long) {
        if (bytes <= 0 || loadMs <= 0 || mediaMs < 200 || mediaMs > 60_000) return
        pieces.addLast(Piece(bytes, loadMs, mediaMs))
        while (pieces.size > PIECES) pieces.removeFirst()
    }

    /** Mbps the last pieces came in at, or null before the first. */
    fun gotMbps(): Double? = pieces.sumOf { it.loadMs }.takeIf { it > 0 }?.let { ms -> pieces.sumOf { it.bytes } * 8 / 1000.0 / ms }

    /** Mbps the stream needs, or null before the first piece. */
    fun needMbps(): Double? = pieces.sumOf { it.mediaMs }.takeIf { it > 0 }?.let { ms -> pieces.sumOf { it.bytes } * 8 / 1000.0 / ms }

    /** One line for a stall at [now]; [ping] = the internet's readings, [readyMs] = video already downloaded and not yet shown. */
    fun stall(now: Long, ping: PingStats, readyMs: Long = 0): String {
        stalls++
        val since = loading.values.minOrNull()
        val got = gotMbps()
        val need = needMbps()
        return "Stall $stalls: " + listOfNotNull(
            if (readyMs >= READY_MS) "${one(readyMs / 1000.0)} s of video was ready" else null,
            if (since != null) "the next piece has been downloading for ${one((now - since) / 1000.0)} s" else "no new piece to download yet",
            if (got != null && need != null) "video came in at ${one(got)} Mbps, needs ${one(need)}" else null,
            pings(ping), linkText(link),
        ).joinToString("; ") + ". " + if (readyMs >= READY_MS) "Points to the TV's own playback, not the connection" else cause(since != null && now - since >= LATE_MS, ping)
    }

    /** One line about the connection itself, once there are readings. */
    fun summary(ping: PingStats): String = "TV connection: " + listOf(linkText(link), pings(ping)).joinToString("; ")

    fun pings(ping: PingStats): String =
        (if (router.medianMs() != null) "router ${router.medianMs()} ms" + lost(router) + ", " else "") + "internet " +
            (ping.medianMs()?.let { "$it ms" } ?: if (ping.lost() > 0) "no reply" else "not measured") + lost(ping)

    private fun lost(p: PingStats) = if (p.lost() > 0) " (${p.lost()} lost)" else ""

    /** The likely place of the trouble, in the user's words. A pointer, not proof. */
    private fun cause(slowPiece: Boolean, ping: PingStats): String {
        val level = ping.reading().level
        val pingBad = level == PlayerStats.Level.SLOW || level == PlayerStats.Level.TIGHT
        val routerBad = (router.medianMs() ?: 0L) > ROUTER_SLOW_MS || router.lost() >= 2
        val home = if (link?.cable == true) "the TV's cable or router" else "the TV's Wi-Fi"
        return "Points to " + when {
            pingBad && routerBad -> home
            pingBad && router.medianMs() != null -> "the internet line" + (if (link?.vpn == true) " or the VPN" else "")
            pingBad -> "the TV's connection"
            slowPiece -> "the site's server" + (if (link.let { it != null && it.wifi && it.rssi in -120..-71 }) " or the weak Wi-Fi signal" else " (the ping is fine)")
            else -> "the site (its new video came late)"
        }
    }

    companion object {
        private const val PIECES = 5
        /** A piece asked for less than this long ago was simply listed late. */
        private const val LATE_MS = 1_000L
        /** With this much downloaded, a stall is not about the connection. */
        private const val READY_MS = 3_000L
        /** A router in the same house answers in a few ms; well above that the Wi-Fi is struggling. */
        const val ROUTER_SLOW_MS = 60L

        fun linkText(l: Link?): String = when {
            l == null -> "connection type unknown"
            l.cable -> "cable"
            l.wifi -> listOfNotNull(
                "Wi-Fi" + band(l.freqMhz),
                if (l.rssi in -120..-1) "${signal(l.rssi)} signal (${l.rssi} dBm)" else null,
                if (l.linkMbps > 0) "link ${l.linkMbps} Mbps" else null,
            ).joinToString(", ")
            else -> "other connection"
        } + (if (l?.vpn == true) ", VPN on" else "")

        private fun band(mhz: Int) = when (mhz) {
            in 2_400..2_500 -> " 2.4 GHz"
            in 4_900..5_924 -> " 5 GHz"
            in 5_925..7_125 -> " 6 GHz"
            else -> ""
        }

        private fun signal(rssi: Int) = when {
            rssi >= -60 -> "strong"
            rssi >= -70 -> "okay"
            rssi >= -80 -> "weak"
            else -> "very weak"
        }

        private fun one(v: Double) = String.format(java.util.Locale.US, "%.1f", v)
    }
}
