package com.streamlink.core

/**
 * When a focused card's page may be searched ahead of time. A redraw gives the same card the focus again, so without
 * these a page that has no stream would be searched over and over. Pure; time comes from the caller.
 */
class HeadStartRule(private val keepMs: Long = KEEP_MS) {
    private val missed = HashMap<String, Long>()

    /** This page was searched and had no stream. */
    fun missed(url: String, now: Long) {
        missed.values.removeAll { now - it >= keepMs }
        missed[url] = now
    }

    /** False while [url] is being searched, was found within [KEEP_MS] or had nothing within [KEEP_MS]. */
    fun shouldLook(url: String, running: String?, readyUrl: String?, readyAt: Long, now: Long): Boolean =
        url != running && !(url == readyUrl && now - readyAt < keepMs) && (missed[url]?.let { now - it >= keepMs } ?: true)

    companion object {
        const val KEEP_MS = 3 * 60_000L
    }
}
