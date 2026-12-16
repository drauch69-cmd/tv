package com.streamlink.core

/**
 * Byte-level checks on downloaded stream pieces and playlists (pure; ported from the Sports app's
 * UnwrapDataSource companion). The player's unwrapping data source uses these to find real video inside
 * disguised pieces (PNG headers, pixel data) and to fix playlist typos.
 */
object MediaBytes {
    private const val SYNC = 0x47.toByte()
    private const val TS = 188

    /** Tags some sites write as "#TAG=value" instead of "#TAG:value". */
    private val MISSPELLED_TAG = Regex(
        "^(#EXT-X-(?:MEDIA-SEQUENCE|DISCONTINUITY-SEQUENCE|TARGETDURATION|VERSION|PLAYLIST-TYPE|PROGRAM-DATE-TIME))\\s*=\\s*",
        RegexOption.MULTILINE,
    )

    /** A playlist with its typos fixed, and which tags were fixed (empty = unchanged). */
    data class Fixed(val bytes: ByteArray, val tags: List<String>)

    /**
     * Corrects playlist typos Android's player can't read but browsers tolerate. The one that matters most:
     * "#EXT-X-MEDIA-SEQUENCE=123" (should be ":"), without which the player thinks a live stream never moves
     * forward and never starts playing. The caller logs [Fixed.tags] once.
     */
    fun fixPlaylist(bytes: ByteArray): Fixed {
        val text = String(bytes, Charsets.UTF_8)
        if (!text.contains("#EXT-X-") || !MISSPELLED_TAG.containsMatchIn(text)) return Fixed(bytes, emptyList())
        val fixed = MISSPELLED_TAG.replace(text) { m -> m.groupValues[1] + ":" }
        val tags = MISSPELLED_TAG.findAll(text).map { it.groupValues[1] }.distinct().toList()
        return Fixed(fixed.toByteArray(Charsets.UTF_8), tags)
    }

    /** End of the run of MPEG-TS packets starting at [at] (each 188 bytes, starting 0x47); for anything else, the whole buffer. */
    fun tsEnd(b: ByteArray, at: Int): Int {
        if (at >= b.size || b[at] != SYNC) return b.size
        var end = at
        while (end + TS <= b.size && b[end] == SYNC) end += TS
        return end
    }

    /** Real video starts at [at]: MPEG-TS packets, an MP4 box, or an ID3 tag. */
    fun looksLikeMedia(b: ByteArray, n: Int, at: Int): Boolean {
        if (at < 0 || at + 8 > n) return false
        if (b[at] == SYNC && (n <= at + TS || b[at + TS] == SYNC)) return true
        if (isBox(b, at + 4)) return true
        return b[at] == 'I'.code.toByte() && b[at + 1] == 'D'.code.toByte() && b[at + 2] == '3'.code.toByte()
    }

    /** First offset >= [from] where MPEG-TS (5 packets in a row) or an MP4 box begins. */
    fun findMedia(b: ByteArray, n: Int, from: Int): Int? {
        var i = maxOf(from, 0)
        while (i + TS * 4 < n) {
            if (b[i] == SYNC && b[i + TS] == SYNC && b[i + TS * 2] == SYNC &&
                b[i + TS * 3] == SYNC && b[i + TS * 4] == SYNC
            ) return i
            i++
        }
        i = maxOf(from + 4, 4)
        while (i + 4 <= n) {
            if (isBox(b, i, listOf("ftyp", "styp", "moof"))) return i - 4
            i++
        }
        return null
    }

    private fun isBox(b: ByteArray, at: Int, types: List<String> = listOf("ftyp", "styp", "moof", "sidx", "emsg")): Boolean {
        if (at + 4 > b.size) return false
        return String(b, at, 4, Charsets.ISO_8859_1) in types
    }
}
