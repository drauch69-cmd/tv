package com.streamlink.core.rescue

/**
 * Ready backups (StreamLink Next): while a stream plays, the player re-checks a few of the page's other sources now
 * and then; one that answered "playable" recently is a ready backup, and the rescue ladder can switch to it at once
 * instead of reloading the page. Pure; time comes from the caller. Not thread-safe: use from the main thread.
 */
class ReadyBackups(private val freshMs: Long = FRESH_MS) {
    private val okAt = HashMap<String, Long>()

    /** The sources (by address) worth re-checking now: not [playing], at most [MAX_CHECKED], in the page's order. */
    fun toCheck(all: List<String>, playing: String): List<String> = all.filter { it != playing }.distinct().take(MAX_CHECKED)

    fun record(url: String, playable: Boolean, now: Long) {
        if (playable) okAt[url] = now else okAt.remove(url)
    }

    fun isReady(url: String, now: Long): Boolean = okAt[url]?.let { now - it <= freshMs } ?: false

    /** The first ready source of [all] other than [playing], or null. */
    fun pick(all: List<String>, playing: String, now: Long): String? = all.firstOrNull { it != playing && isReady(it, now) }

    /** A new page: nothing is known about its sources. */
    fun clear() = okAt.clear()

    companion object {
        const val FRESH_MS = 120_000L
        const val EVERY_MS = 45_000L
        const val FIRST_AFTER_MS = 15_000L
        const val MAX_CHECKED = 3
    }
}
