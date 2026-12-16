package com.streamlink.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostCheckTest {
    @Test fun theTvsOwnAddressesPass() {
        assertTrue(HostCheck.isLocal("192.168.1.50:8080"))
        assertTrue(HostCheck.isLocal("10.0.0.7"))
        assertTrue(HostCheck.isLocal("[fe80::1]:8081"))
        assertTrue(HostCheck.isLocal("localhost:8080"))
        assertTrue(HostCheck.isLocal("onn"))
        assertTrue(HostCheck.isLocal("onn-tv.local:8080"))
        assertTrue(HostCheck.isLocal("tv.home.arpa"))
        assertTrue(HostCheck.isLocal(""))
    }

    @Test fun publicNamesAreRefused() {
        // A rebinding page's requests carry its own domain as Host.
        assertFalse(HostCheck.isLocal("attacker.example.com:8080"))
        assertFalse(HostCheck.isLocal("192.168.1.50.nip.io:8080"))
        assertFalse(HostCheck.isLocal("evil.com."))
        assertFalse(HostCheck.isLocal("1.2.3.4.5"))
        assertFalse(HostCheck.isLocal("300.1.1.1"))
        assertFalse(HostCheck.isLocal(":8080"))
    }
}
