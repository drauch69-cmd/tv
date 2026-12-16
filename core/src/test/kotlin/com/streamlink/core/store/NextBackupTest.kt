package com.streamlink.core.store

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class NextBackupTest {
    @Test fun roundTripKeepsThisTvsPin() {
        val backup = NextBackup.make("""{"version":1,"lists":"[1]","phone_pin":"1111"}""", """{"version":1,"facts":[]}""", 5)
        val p = NextBackup.read(backup, """{"version":1,"phone_pin":"2222","last_exit_reported":7}""")!!
        val s = JSONObject(p.settings)
        assertEquals("[1]", s.getString("lists"))
        assertEquals("2222", s.getString("phone_pin"))
        assertEquals(7, s.getInt("last_exit_reported"))
        assertEquals(1, JSONObject(p.facts!!).getInt("version"))
    }

    @Test fun backupPinNotKeptWhenThisTvHasNone() {
        val backup = NextBackup.make("""{"version":1,"phone_pin":"1111"}""", """{"version":1,"facts":[]}""", 5)
        assertFalse(JSONObject(NextBackup.read(backup, "{}")!!.settings).has("phone_pin"))
    }

    @Test fun refusesOtherFiles() {
        assertNull(NextBackup.read("PK\u0003\u0004", "{}"))
        assertNull(NextBackup.read("""{"version":1}""", "{}"))
        assertNull(NextBackup.read("""{"streamlink_next_backup":2,"settings":{}}""", "{}"))
    }
}
