package com.streamlink.core

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class HostHeadersTest {
    @Test fun otherHostKeepsOnlyBrowserCrossSiteHeaders() {
        val all = mapOf("Referer" to "https://a.example/", "Cookie" to "x=1", "Authorization" to "t", "Origin" to "https://a.example", "Sec-Fetch-Site" to "same-origin")
        val o = HostHeaders.forOtherHost(all)
        assertEquals("https://a.example/", o["Referer"])
        assertEquals("https://a.example", o["Origin"])
        assertFalse("Cookie" in o)
        assertFalse("Authorization" in o)
        assertEquals("cross-site", o["Sec-Fetch-Site"])
        assertEquals("cors", o["Sec-Fetch-Mode"])
    }

    @Test fun noFetchHeadersAddedWhenNoneCaptured() {
        assertEquals(mapOf("Referer" to "r"), HostHeaders.forOtherHost(mapOf("Referer" to "r", "X-Token" to "y")))
    }

    @Test fun sameSiteCountsSubdomains() {
        assertTrue(HostHeaders.sameSite("https://cdn.site.com/a.ts", "https://live.site.com/x.m3u8"))
        assertFalse(HostHeaders.sameSite("https://cdn.other.net/a.ts", "https://live.site.com/x.m3u8"))
    }
}
