package com.streamlink.core

/**
 * Continue watching (new in Next, Phase 4): the game last played from home leads the featured card while it is still
 * live and was played within [WINDOW_MS], so one press resumes it. Pure, unit-tested.
 */
object ContinueWatch {
    const val WINDOW_MS = 2 * 60 * 60_000L

    /** "id|millis" as saved; null when blank or broken. */
    fun decode(s: String): Pair<String, Long>? {
        val id = s.substringBefore('|').trim()
        val at = s.substringAfter('|', "").trim().toLongOrNull() ?: return null
        return if (id.isEmpty()) null else id to at
    }

    fun encode(id: String, at: Long): String = "$id|$at"

    /** The last game's folder when it is live, has a stream and was played within the window. */
    fun pick(folders: List<SportFolders>, last: Pair<String, Long>?, now: Long): GameFolder? {
        val (id, at) = last ?: return null
        if (now - at !in 0..WINDOW_MS) return null
        return folders.asSequence().flatMap { it.games.asSequence() }
            .firstOrNull { it.game.id == id && it.game.state == "in" && it.streams.isNotEmpty() }
    }
}
