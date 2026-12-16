package com.streamlink.core

/**
 * Which captured headers go where (ported from Sports' NetHeaders). The playlist's own site gets every header the
 * page's request carried; another site (a CDN serving the video pieces) gets only what a browser sends cross-site.
 */
object HostHeaders {
    private val keepNames = setOf("referer", "origin", "accept-language", "sec-ch-ua", "sec-ch-ua-mobile", "sec-ch-ua-platform")

    /**
     * The headers for a host other than the playlist's: Referer/Origin, language and low-detail client hints only.
     * Cookie, Authorization and the rest belong to the playlist's host and are dropped. A captured Sec-Fetch-Site
     * becomes the cross-site set a browser sends to another host.
     */
    fun forOtherHost(all: Map<String, String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        var fetch = false
        for ((k, v) in all) {
            val l = k.lowercase()
            when {
                l in keepNames -> out[k] = v
                l == "sec-fetch-site" -> fetch = true
            }
        }
        if (fetch) {
            out["Sec-Fetch-Site"] = "cross-site"
            out["Sec-Fetch-Mode"] = "cors"
            out["Sec-Fetch-Dest"] = "empty"
        }
        return out
    }

    /** True when [url] goes to the same site as the playlist at [playlistUrl] (subdomains count). */
    fun sameSite(url: String, playlistUrl: String): Boolean = PageRules.sameSite(url, playlistUrl)
}
