package com.streamlink.next

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ViewGroup
import com.streamlink.core.StreamSet
import com.streamlink.core.UrlText
import com.streamlink.core.log.Area

/**
 * Head start (StreamLink Next): while a game's card has the focus for a moment, its stream is found and checked in
 * the background, so pressing OK plays at once. One at a time; a found set is used within [KEEP_MS]. Switch off on the
 * phone page (Diagnostics) with the setting "head_start" = false.
 */
object HeadStart {
    private val main = Handler(Looper.getMainLooper())
    private var finder: Finder? = null
    private var running: String? = null
    private var ready: Triple<String, StreamSet, Long>? = null
    private var pending: Runnable? = null
    private val rule = com.streamlink.core.HeadStartRule(KEEP_MS)

    /** The focus left the searched card while lists wait: stop that search (a redraw moves the focus away for a moment only). */
    private val leave = Runnable { if (running != null && Lists.waiting) drop() }

    /** A search is running: lists that need the browser wait for it ([Lists]), so only one of them starts one at a time. */
    val busy: Boolean get() = running != null

    const val FOCUS_MS = 1_500L
    private const val LEAVE_MS = 300L
    const val KEEP_MS = 3 * 60_000L

    fun enabled() = Graph.settings.bool("head_start", true)

    /** A card with this page got the focus: start after [FOCUS_MS] unless the focus moves on. */
    fun focused(holder: ViewGroup, url: String?) {
        pending?.let { main.removeCallbacks(it) }
        pending = null
        main.removeCallbacks(leave)
        if (running != null && url != running) main.postDelayed(leave, LEAVE_MS)
        if (url == null || !enabled()) return
        if (!rule.shouldLook(url, running, ready?.first, ready?.third ?: 0L, SystemClock.elapsedRealtime())) return
        pending = Runnable { start(holder, url) }.also { main.postDelayed(it, FOCUS_MS) }
    }

    private fun start(holder: ViewGroup, url: String) {
        if (Graph.mode != Mode.Idle) return
        // A list that waited for the last search has its turn first (at most [Lists.TURN_MS]).
        val turn = Lists.turnLeftMs()
        if (turn > 0) { pending = Runnable { start(holder, url) }.also { main.postDelayed(it, minOf(turn, 500L)) }; return }
        finder?.cancel()
        running = url
        Graph.log(Area.FIND, "Head start: looking for ${UrlText.host(url)}'s stream while its card has the focus")
        finder = Finder(holder) { set ->
            finder = null
            running = null
            val now = SystemClock.elapsedRealtime()
            if (set.sources.isNotEmpty()) ready = Triple(url, set, now) else rule.missed(url, now)
            Lists.resume()
        }.also { it.find(url) }
    }

    /** The screen is going away: stop looking (a finished set is kept). */
    fun stop() {
        pending?.let { main.removeCallbacks(it) }
        pending = null
        main.removeCallbacks(leave)
        drop()
    }

    private fun drop() {
        finder?.cancel()
        finder = null
        if (running != null) Lists.resume()
        running = null
    }

    /** A found set for this page, once; null when there is none (or it is too old). */
    fun take(url: String): StreamSet? {
        stop()
        val r = ready ?: return null
        ready = null
        return if (r.first == url && SystemClock.elapsedRealtime() - r.third < KEEP_MS) r.second else null
    }
}
