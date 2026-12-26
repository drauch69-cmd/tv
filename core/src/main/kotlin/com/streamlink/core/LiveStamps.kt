package com.streamlink.core

/**
 * Puts a live playlist's own time stamps (#EXT-X-PROGRAM-DATE-TIME) on the TV's clock (2026-12-25 sample: a relay's
 * stamps ran 17 s ahead). The player works out "how far behind live" as TV clock minus stamp, so stamps that run ahead
 * read as "at live": it then starts on the oldest listed piece, [LiveWindow]'s protection never sees a problem, and the
 * menu says "At live". Stamps that run late do the reverse (it starts on the newest piece with nothing in reserve).
 *
 * One per play. The first live playlist decides the shift (its newest end = the moment it was fetched), and every
 * later playlist of that play moves by the same amount: the player places pieces by these stamps, so a shift that
 * changed on the way would tear the video. Delays are then measured from the newest listed piece, which is what
 * [LiveWindow] and the smooth / low delay settings mean. Playlists that have ended or have no stamps are left alone.
 * Pure (the time is passed in); safe to call from the player's loading threads.
 */
class LiveStamps {
    /** How far this play's stamps are moved back, in ms (negative = forward); null until a live playlist decided it. */
    @get:Synchronized
    var shiftMs: Long? = null
        private set

    /** The player is about to open the stream anew after an error (it places all pieces afresh): decide the shift again. */
    @Synchronized
    fun startOver() { shiftMs = null }

    @Synchronized
    fun apply(bytes: ByteArray, nowMs: Long): ByteArray {
        val text = String(bytes, Charsets.UTF_8)
        if (!text.contains(TAG) || text.contains("#EXT-X-ENDLIST")) return bytes
        val shift = shiftMs ?: ((newestEndMs(text) ?: return bytes) - nowMs).also { shiftMs = it }
        if (shift == 0L) return bytes
        return STAMP_LINE.replace(text) { m ->
            val at = parse(m.groupValues[2]) ?: return@replace m.value
            m.groupValues[1] + java.time.Instant.ofEpochMilli(at - shift)
        }.toByteArray(Charsets.UTF_8)
    }

    companion object {
        private const val TAG = "#EXT-X-PROGRAM-DATE-TIME"
        private val STAMP_LINE = Regex("^($TAG:)([^\\r\\n]*)", RegexOption.MULTILINE)
        /** The forms the player itself accepts; no zone means UTC. */
        private val STAMP = Regex(
            "(\\d{4})-(\\d\\d)-(\\d\\d)[Tt ](\\d\\d):(\\d\\d):(\\d\\d)(?:[.,](\\d+))?(?:[Zz]|([+-])(\\d?\\d):?(\\d\\d)?)?",
        )

        /** When the newest listed piece ends by the playlist's stamps (its first stamp counts, as in the player); null if unreadable. */
        fun newestEndMs(text: String): Long? {
            var seconds = 0.0
            var start: Long? = null
            for (raw in text.lineSequence()) {
                val line = raw.trim()
                if (line.startsWith("#EXTINF:")) {
                    seconds += line.substring(8).substringBefore(',').trim().toDoubleOrNull() ?: return null
                } else if (start == null && line.startsWith("$TAG:")) {
                    start = (parse(line.substring(TAG.length + 1)) ?: return null) - Math.round(seconds * 1000)
                }
            }
            return if (seconds > 0) start?.plus(Math.round(seconds * 1000)) else null
        }

        /** A stamp in ms since 1970, or null when it is not one the player can read. */
        fun parse(stamp: String): Long? {
            val m = STAMP.matchEntire(stamp.trim()) ?: return null
            val g = m.groupValues
            return try {
                val base = java.time.LocalDateTime.of(g[1].toInt(), g[2].toInt(), g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].toInt())
                    .toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
                val ms = if (g[7].isEmpty()) 0L else g[7].take(3).padEnd(3, '0').toLong()
                val zone = if (g[8].isEmpty()) 0L else
                    (g[9].toLong() * 60 + (g[10].toLongOrNull() ?: 0L)) * 60_000L * (if (g[8] == "-") -1 else 1)
                base + ms - zone
            } catch (_: Exception) {
                null
            }
        }
    }
}
