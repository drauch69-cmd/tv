package com.streamlink.core

/** Quick list reads (ported from Sports' QuickRead.kt): the per-site verdict and the checks. Pure. */
object QuickLogic {
    enum class Mode {
        /** The quick way is known to work for this site: quick first, the full browser read if it finds nothing. */
        QUICK,
        /** Unknown (or due a re-check): quick read kept aside, then the full read; compared; the full result is used. */
        TEST,
        /** The site needs the browser. */
        FULL,
    }

    data class Verdict(val quick: Boolean, val at: Long)

    /** A working quick way is re-checked against the full read this often (sites change). */
    const val QUICK_RECHECK_MS = 24 * 60 * 60_000L
    /** A site that needed the browser is tested again after this long. */
    const val BROWSER_RECHECK_MS = 7 * 24 * 60 * 60_000L

    fun mode(v: Verdict?, now: Long): Mode = when {
        v == null -> Mode.TEST
        v.quick -> if (now - v.at < QUICK_RECHECK_MS) Mode.QUICK else Mode.TEST
        else -> if (now - v.at < BROWSER_RECHECK_MS) Mode.FULL else Mode.TEST
    }

    /** After a read that proved nothing about the quick way, the site is tested again this soon. */
    const val RETEST_MS = 2 * 60 * 60_000L
    /** Quick reads in a row that must fail while the browser finds events before a working site goes to the browser. */
    const val MAX_MISSES = 2

    /** How the quick half of a read ended. */
    enum class End {
        /** It found events. */
        FOUND,
        /** The page came (or the site refused a plain download) and there was nothing in it. */
        NOTHING,
        /** No connection, a timeout or a server error: says little about the site. */
        NO_ANSWER,
        /** The TV's side failed (browser closed or missing): says nothing about the site. */
        CLOSED,
    }

    /**
     * The verdict to save after a read, or null to leave it as it is. One hiccup never sends a working site to the slow
     * browser: an empty page, a lost connection or a full read that found nothing either proves nothing.
     * [before]: the saved verdict; [end]: the quick half; [fullFound]: the browser found events; [same]: both found the
     * same ones; [misses]: quick reads failed in a row on this site while the browser found events, this one included;
     * [scoresKnown]: ESPN's games are loaded (without them a game's missing time looks like a difference).
     */
    fun learn(mode: Mode, before: Verdict?, end: End, fullFound: Boolean, same: Boolean, misses: Int, scoresKnown: Boolean, now: Long): Verdict? {
        val wasQuick = before?.quick == true
        return when (mode) {
            Mode.FULL -> null
            Mode.QUICK -> when {
                end == End.FOUND || end == End.CLOSED || !fullFound || misses < MAX_MISSES -> null
                end == End.NOTHING -> Verdict(false, now)
                else -> soon(false, now)
            }
            Mode.TEST -> when {
                !fullFound -> if (wasQuick) soon(true, now) else null
                end == End.NO_ANSWER || end == End.CLOSED -> soon(wasQuick, now)
                end == End.FOUND && same -> Verdict(true, now)
                end == End.FOUND && !scoresKnown -> if (wasQuick) soon(true, now) else null
                wasQuick -> soon(false, now)
                else -> Verdict(false, now)
            }
        }
    }

    /** [quick] for now, tested again in [RETEST_MS]. */
    private fun soon(quick: Boolean, now: Long) = Verdict(quick, now - (if (quick) QUICK_RECHECK_MS else BROWSER_RECHECK_MS) + RETEST_MS)

    /** "w" = needs the browser. Builds up to 382 wrote "b", often after one hiccup: those read as unknown, so the site is tested again. */
    fun encode(v: Verdict) = (if (v.quick) "q:" else "w:") + v.at

    fun decode(s: String?): Verdict? {
        if (s == null || s.length < 3 || s[1] != ':') return null
        val at = s.substring(2).toLongOrNull() ?: return null
        return when (s[0]) { 'q' -> Verdict(true, at); 'w' -> Verdict(false, at); else -> null }
    }

    private val SCRIPT = Regex("<script\\b[^>]*>.*?</script\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val SCRIPT_OPEN = Regex("<script\\b[^>]*/?>", RegexOption.IGNORE_CASE)
    private val REFRESH = Regex("<meta\\b[^>]*http-equiv\\s*=\\s*[\"']?refresh[^>]*>", RegexOption.IGNORE_CASE)

    /** The page without its scripts or a meta refresh, so nothing on it runs, redirects or loads ads. */
    fun stripScripts(html: String): String = html.replace(SCRIPT, "").replace(SCRIPT_OPEN, "").replace(REFRESH, "")

    /**
     * Does the quick read give the same events as the full one? At least 90% of the full read's events must appear;
     * events that are not ESPN games ([espn] false) must also have the same start time and, where the full read saw
     * a live marker, the same marker (the site's own time and Live drive those); and the quick read may not add many
     * extra rows (junk). An empty full read proves nothing (false).
     */
    fun matches(full: List<ListItem>, quick: List<ListItem>, espn: (ListItem) -> Boolean = { false }): Boolean {
        if (full.isEmpty() || quick.isEmpty()) return false
        if (quick.size > full.size + maxOf(2, full.size / 2)) return false
        val byUrl = HashMap<String, ListItem>()
        for (q in quick) byUrl.putIfAbsent(q.url, q)
        val agree = full.count { f ->
            val q = byUrl[f.url]
            // A game ESPN knows: Live/Final and timing come from ESPN, so only the link has to be there.
            q != null && (espn(f) || (q.startMillis == f.startMillis && (!f.liveHint || q.liveHint)))
        }
        return agree * 10 >= full.size * 9
    }
}
