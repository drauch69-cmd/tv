package com.streamlink.core.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTest {
    private val migrations = listOf(
        Settings.Migration(1) { it.put("tunneling", it.optBoolean("tunnel", true)); it.remove("tunnel") },
        Settings.Migration(2) { it.put("pin", "0000") },
    )

    @Test fun freshDocumentHasDefaults() {
        val s = Settings(MemorySlot(), migrations)
        assertEquals(3, s.version)
        assertEquals("x", s.string("name", "x"))
        assertNull(s.loadNote)
    }

    @Test fun oldDocumentIsMigratedInOrder() {
        val slot = MemorySlot("""{"version":1,"tunnel":false}""")
        val s = Settings(slot, migrations)
        assertFalse(s.bool("tunneling", true))
        assertFalse(s.has("tunnel"))
        assertEquals("0000", s.string("pin"))
        assertEquals("Settings: brought up to version 3", s.loadNote)
    }

    @Test fun setSavesAndNullRemoves() {
        val slot = MemorySlot()
        Settings(slot, migrations).set("rank", 2)
        assertEquals(2, Settings(slot, migrations).int("rank"))
        Settings(slot, migrations).set("rank", null)
        assertFalse(Settings(slot, migrations).has("rank"))
    }

    @Test fun brokenFileStartsWithDefaultsAndSaysSo() {
        val s = Settings(MemorySlot("garbage"), migrations)
        assertEquals(7, s.int("x", 7))
        assertTrue(s.loadNote!!.contains("could not be read"))
    }

    @Test fun importRefusesNewerOrForeignDocuments() {
        val s = Settings(MemorySlot(), migrations)
        assertFalse(s.import("""{"version":9}"""))
        assertFalse(s.import("""{"no":"version"}"""))
        assertFalse(s.import("nope"))
        assertTrue(s.import("""{"version":1,"tunnel":false,"rank":4}"""))
        assertEquals(4, s.int("rank"))
        assertFalse(s.bool("tunneling", true))
    }
}
