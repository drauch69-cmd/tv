package com.streamlink.core

import java.net.URI

/** Short forms of addresses for report lines and labels. Never throws. */
object UrlText {
    /** The host of [url], or [url] itself when it has none. */
    fun host(url: String): String = try { URI(url).host ?: url } catch (_: Exception) { url }

    /** "cdn.example.com/…/index.m3u8": enough to tell streams apart without the long tokens. */
    fun short(url: String): String {
        val h = host(url)
        val last = url.substringBefore('?').trimEnd('/').substringAfterLast('/').take(40)
        return if (last.isEmpty() || last == h) h else "$h/…/$last"
    }
}
