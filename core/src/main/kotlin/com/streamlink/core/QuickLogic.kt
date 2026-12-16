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

    fun encode(v: Verdict) = (if (v.quick) "q:" else "b:") + v.at

    fun decode(s: String?): Verdict? {
        if (s == null || s.length < 3 || s[1] != ':') return null
        val at = s.substring(2).toLongOrNull() ?: return null
        return when (s[0]) { 'q' -> Verdict(true, at); 'b' -> Verdict(false, at); else -> null }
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
