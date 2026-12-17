package com.streamlink.core.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class FactStoreTest {
    private var now = 1_000L
    private val kinds = listOf(FactKind("habit", "Site habits", ttlMs = 10_000, max = 2), FactKind("server", "Servers", 50_000, 10))
    private val slot = MemorySlot()
    private fun store() = FactStore(slot, kinds) { now }

    @Test fun savesAndReloads() {
        store().put("habit", "a.example", """{"tap":"player"}""")
        assertEquals("""{"tap":"player"}""", store().get("habit", "a.example"))
    }

    @Test fun expires() {
        val s = store(); s.put("habit", "a.example", "1")
        now += 10_001
        assertNull(s.get("habit", "a.example"))
        assertNull(store().get("habit", "a.example"))
    }

    @Test fun capDropsTheOldestOfThatKindOnly() {
        val s = store()
        s.put("server", "x", "1")
        s.put("habit", "a", "1"); now++; s.put("habit", "b", "1"); now++; s.put("habit", "c", "1")
        assertNull(s.get("habit", "a"))
        assertEquals("1", s.get("habit", "c"))
        assertEquals("1", s.get("server", "x"))
    }

    @Test fun forgetOneKindOrAll() {
        val s = store()
        s.put("habit", "a", "1"); s.put("server", "x", "1"); s.put("server", "y", "1")
        assertEquals(1, s.forget("habit", "a"))
        assertEquals(2, s.forget("server"))
        s.put("habit", "b", "1")
        assertEquals(1, s.forget())
        assertEquals(0, store().all().size)
    }

    @Test fun brokenFileIsEmptyNotACrash() {
        slot.write("{not json")
        assertEquals(0, store().all().size)
        store().put("habit", "a", "1")
        assertEquals("1", store().get("habit", "a"))
    }

    @Test fun listsNewestFirstWithLabels() {
        val s = store()
        s.put("server", "x", "1"); now += 5; s.put("habit", "a", "1")
        assertEquals(listOf("a", "x"), s.all().map { it.key })
        assertEquals("Site habits", s.label("habit"))
    }

    @Test fun unknownKindIsSkippedAndReportedNotACrash() {
        val problems = mutableListOf<String>()
        val slot = MemorySlot()
        val s = FactStore(slot, kinds, { problems.add(it) }) { now }
        assertEquals(false, s.put("nope", "a", "1"))
        assertEquals(null, s.get("nope", "a"))
        assertEquals(1, problems.size)
        assertTrue(problems[0].contains("\"nope\""))
        assertEquals(null, slot.read())
        // Known kinds still save as before.
        assertEquals(true, s.put("habit", "a.example", "1"))
        assertEquals("1", s.get("habit", "a.example"))
    }

    @Test fun backupRoundTripReplacesEverything() {
        val a = store(); a.put("habit", "a.example", "1"); a.put("server", "s1", "2")
        val backup = a.export()
        val other = FactStore(MemorySlot(), kinds) { now }
        other.put("habit", "b.example", "9")
        assertEquals(true, other.import(backup))
        assertNull(other.get("habit", "b.example"))
        assertEquals("1", other.get("habit", "a.example"))
        assertEquals(2, other.all().size)
    }

    @Test fun refusesWhatIsNotAFactDocument() {
        val s = store(); s.put("habit", "a.example", "1")
        assertEquals(false, s.import("not json"))
        assertEquals(false, s.import("""{"version":99,"facts":[]}"""))
        assertEquals("1", s.get("habit", "a.example"))
    }
}
