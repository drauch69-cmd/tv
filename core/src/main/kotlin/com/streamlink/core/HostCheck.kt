package com.streamlink.core

/**
 * The phone server only answers requests addressed to the TV by a local name or number (unit tested in HostCheckTest).
 *
 * Why: the Origin check alone can be beaten by "DNS rebinding". A web page on an attacker's domain re-points that
 * domain at the TV's address, so the browser treats the TV as the same site (Origin and Host then match). The Host
 * header still carries the attacker's domain name, though, so refusing public domain names closes that gap.
 */
object HostCheck {
    private val localSuffixes = listOf(".local", ".lan", ".home", ".internal", ".home.arpa", ".localdomain")

    /** [hostHeader] as sent ("192.168.1.50:8080", "[fe80::1]:8080", "tv.local"); empty (old clients, curl -0) is allowed. */
    fun isLocal(hostHeader: String): Boolean {
        val h = hostHeader.trim().lowercase()
        if (h.isEmpty()) return true
        val name = when {
            h.startsWith("[") -> return h.indexOf(']') > 1 // an IPv6 address literal
            else -> h.substringBefore(':').trimEnd('.')
        }
        if (name.isEmpty()) return false
        if (name == "localhost") return true
        if (isIpv4(name)) return true
        if ('.' !in name) return true // a single-label LAN name ("onn"), which public DNS can't hand out
        return localSuffixes.any { name.endsWith(it) }
    }

    private fun isIpv4(s: String): Boolean {
        val parts = s.split('.')
        return parts.size == 4 && parts.all { p -> p.isNotEmpty() && p.length <= 3 && p.all { it.isDigit() } && p.toInt() <= 255 }
    }
}
