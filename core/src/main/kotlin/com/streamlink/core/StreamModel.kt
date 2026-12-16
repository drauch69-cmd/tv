package com.streamlink.core


/** One playable stream: its URL, the headers to send, and which pages to claim as referer (best first). */
data class Source(
    val url: String,
    val headers: Map<String, String>,
    val referers: List<String>,
    val label: String,
    /** Came from the link the page showed by default (so the same stream the player already has). */
    val isDefaultLink: Boolean = false,
    /** Checked by [Verifier] and found to be a playlist. False: ranked anyway, but not confirmed playable. */
    val verified: Boolean = true,
    /** Why the verifier rejected it (e.g. "server said 403"), or "" when it passed or was never checked. */
    val note: String = "",
    /** The player frame this source was found on (a link player), or "" for the page itself; used to get a fresh address when its access code expires. */
    val playerUrl: String = "",
    /**
     * A link whose player gave no verified stream: [url] is the link's player page, not a playlist. Choosing it
     * opens that page as its own page (clean player or site player); it is never played in ExoPlayer, never picked
     * by automatic source fallback and never renewed.
     */
    val openPage: Boolean = false,
    /**
     * Content type the verifier saw ("application/x-mpegURL" or "application/dash+xml") when the address does not
     * say so itself (a disguised playlist address with no m3u8/.mpd in it); "" otherwise. The player uses it.
     */
    val mime: String = "",
)

/** Everything found on a page. Empty [sources] means no stream was found. */
data class StreamSet(
    val pageUrl: String,
    val sources: List<Source>,
    /** Why nothing was found, when the sniffer knows (display/log only). */
    val reason: String = "",
    /** The address the search was asked to open (before redirects); "" when unknown. Used by [LastAddress]. */
    val requestedUrl: String = "",
    /** Nothing playable because every candidate answered 404/410 (the stream behind the page is offline); see [DeadStream]. */
    val offline: Boolean = false,
)

/** A stream the page requested, before it has been checked. */
data class StreamCandidate(
    val url: String,
    val headers: Map<String, String>,
    val referers: List<String>,
    /** Text of the page's alternate-link button that produced this stream (display only), or "". */
    val linkLabel: String = "",
    /** Found on the link the page showed by default (before any other link was clicked). */
    val isDefault: Boolean = true,
    /** Taken from inside another request (an analytics ping): often without the access code the real request carries. */
    val embedded: Boolean = false,
    /** Only looks like a playlist by its address words (see [StreamUrls.isPossiblePlaylist]); must pass the content check. */
    val possible: Boolean = false,
    /** The referers of [referers] that may be remembered for the stream server (the page itself or its player frame; see [RefererTrust]). */
    val rememberable: List<String> = emptyList(),
)
