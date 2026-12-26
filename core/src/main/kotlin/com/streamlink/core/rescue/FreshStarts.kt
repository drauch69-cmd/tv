package com.streamlink.core.rescue

/**
 * Which sources had their fresh start lately (2026-12-25, user: "it'll try to swap sources ... then I'll just manually go
 * back to the first source and it'll be fine"). A source that fails while playing is started again once before anything
 * else is tried; if it fails again within [againMs] it had its chance and the usual switch runs. Pure; times are passed in.
 */
class FreshStarts(private val againMs: Long = AGAIN_MS) {
    private val at = HashMap<String, Long>()

    fun allowed(source: String, now: Long): Boolean = at[source]?.let { now - it >= againMs } ?: true

    fun note(source: String, now: Long) { at[source] = now }

    /** A new watch. */
    fun clear() = at.clear()

    companion object {
        const val AGAIN_MS = 300_000L
    }
}
