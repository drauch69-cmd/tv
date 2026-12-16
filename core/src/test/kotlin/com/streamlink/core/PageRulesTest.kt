package com.streamlink.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageRulesTest {
    @Test fun blocksPopupNetworksAndTheirSubdomains() {
        assertTrue(PageRules.isBlockedHost("popads.net"))
        assertTrue(PageRules.isBlockedHost("x.PopAds.net"))
        assertFalse(PageRules.isBlockedHost("notpopads.net"))
        assertFalse(PageRules.isBlockedHost(null))
    }

    @Test fun videoAdsAllowedOnlyWhenAsked() {
        assertTrue(PageRules.isBlockedHost("pubads.g.doubleclick.net"))
        assertFalse(PageRules.isBlockedHost("pubads.g.doubleclick.net", allowVideoAds = true))
        assertTrue(PageRules.isBlockedHost("popads.net", allowVideoAds = true))
    }

    @Test fun localHosts() {
        assertTrue(PageRules.isLocalHost("localhost", null))
        assertTrue(PageRules.isLocalHost("127.0.0.5", null))
        assertTrue(PageRules.isLocalHost("192.168.1.20", "192.168.1.20"))
        assertFalse(PageRules.isLocalHost("192.168.1.21", "192.168.1.20"))
    }

    @Test fun sameSiteByBaseDomain() {
        assertTrue(PageRules.sameSite("https://live.site.com/a", "https://www.site.com/b"))
        assertTrue(PageRules.sameSite("https://a.bbc.co.uk/", "https://www.bbc.co.uk/x"))
        assertFalse(PageRules.sameSite("https://site.com/", "https://other.com/"))
        assertEquals("site.com", PageRules.baseDomain("x.y.site.com"))
    }
}
