package com.streamlink.core.rescue

/**
 * What the player's downloads say (StreamLink Next, Phase 3; Sports' PieceWatch, simplified): the playlist and the
 * video pieces are watched apart, so the ladder can tell "the playlist gets no answer" (restart the network engine)
 * from "pieces fail while the playlist is fine" (other engine, then another source) and "pieces are refused" or
 * "the playlist is gone". One per play: [reset] at every play. Pure; time is passed in. Not thread-safe.
 */
class LoadWatch {
    enum class Kind { PLAYLIST, PIECE }

    private var playlistOkAt = 0L
    private var playlistFailAt = 0L
    private var playlistSilentFail = false
    private var goneInARow = 0
    private class Host { var okAt = 0L; var firstFailAt = 0L; var fails = 0; var refused = 0 }
    private val hosts = HashMap<String, Host>()
    private var playlistHost = ""

    fun reset() {
        playlistOkAt = 0; playlistFailAt = 0; playlistSilentFail = false; goneInARow = 0
        hosts.clear(); playlistHost = ""
    }

    /** One finished download. [http]: the server's answer to a failed one (null: no answer at all). */
    fun note(kind: Kind, host: String, ok: Boolean, http: Int?, now: Long) {
        if (kind == Kind.PLAYLIST) {
            playlistHost = host
            if (ok) { playlistOkAt = now; goneInARow = 0; playlistSilentFail = false } else {
                playlistFailAt = now
                if (http == null) playlistSilentFail = true
                goneInARow = if (http == 404 || http == 410) goneInARow + 1 else 0
            }
            return
        }
        val h = hosts.getOrPut(host) { Host() }
        if (ok) { h.okAt = now; h.fails = 0; h.refused = 0; h.firstFailAt = 0 } else {
            if (h.fails == 0) h.firstFailAt = now
            h.fails++
            if (http == 401 || http == 403) h.refused++
        }
    }

    /** The playlist failed with no answer and never loaded: Chrome's engine may be wedged. */
    fun playlistSilent(): Boolean = playlistSilentFail && playlistOkAt == 0L

    /** The playlist answered 404/410 twice in a row. */
    fun playlistGone(): Boolean = goneInARow >= 2

    /** The host whose pieces fail while the playlist is fine (a playlist load finished after its first failed piece, none failed since). */
    fun failingPieceHost(minFails: Int = 1): String? = hosts.entries.firstOrNull { (_, h) ->
        h.fails >= minFails && h.firstFailAt > 0 && playlistOkAt > h.firstFailAt && playlistFailAt < h.firstFailAt
    }?.key

    fun pieceOnlyProblem(): Boolean = failingPieceHost() != null

    /** Pieces were refused (401/403) twice since they last loaded. */
    fun piecesRefused(): Boolean = hosts.values.any { it.refused >= 2 }

    /** Pieces from a host other than the playlist's are the ones failing. */
    fun pieceHostDiffers(): Boolean = failingPieceHost()?.let { it != playlistHost } ?: false
}
