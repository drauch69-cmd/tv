package com.streamlink.core

import org.junit.Assert.assertEquals
import org.junit.Test

class FrameSplitterTest {
    /**
     * Feeds unit types ("1*" = a picture part of the same picture as the one before) and gives the frames. As in the
     * reader, [newPicture] is Media3's check on the latest picture header, so it stays true until the next one.
     */
    private fun frames(units: String, detect: Boolean = true, s: FrameSplitter = FrameSplitter(detect)): List<String> {
        val out = ArrayList<StringBuilder>()
        var differs = false
        for (u in units.split(' ')) {
            val type = u.trimEnd('*').toInt()
            if (type == 1 || type == 5) differs = !u.endsWith("*")
            if (s.startsFrame(type, differs)) out.add(StringBuilder())
            if (out.isNotEmpty()) out.last().append(if (out.last().isEmpty()) "" else " ").append(u)
        }
        return out.map { it.toString() }
    }

    @Test fun markedStreamGivesOneFramePerPicture() {
        // The unit order of the 2026-12-25 sample.
        assertEquals(listOf("9 7 8 6 6 5", "9 6 6 1", "9 6 6 1", "9 6 6 1"), frames("9 7 8 6 6 5 9 6 6 1 9 6 6 1 9 6 6 1"))
    }

    @Test fun picturesInSeveralPartsStayWhole() {
        assertEquals(listOf("9 7 8 5 5*", "9 1 1* 1*", "9 1 1*"), frames("9 7 8 5 5* 9 1 1* 1* 9 1 1*"))
    }

    @Test fun markersOnlyOnKeyframesStillSplitThePicturesBetween() {
        assertEquals(listOf("9 7 8 5", "1", "1", "6 1", "9 7 8 5", "1"), frames("9 7 8 5 1 1 6 1 9 7 8 5 1"))
    }

    @Test fun streamsWithoutMarkersKeepMedia3sWay() {
        assertEquals(listOf("5", "1", "1", "1"), frames("5 1 1 1"))
        // Media3 cuts notes off as a frame of their own; unchanged on purpose.
        assertEquals(listOf("5", "6", "1", "6", "1"), frames("5 6 1 6 1"))
    }

    @Test fun withoutDetectionOnlyMarkersCount() {
        assertEquals(listOf("9 5 1 6 1", "9 1"), frames("9 5 1 6 1 9 1", detect = false))
    }

    @Test fun aSeekKeepsKnowingTheMarkers() {
        val s = FrameSplitter(true)
        frames("9 7 8 5 9 1", s = s)
        s.reset()
        assertEquals(listOf("9 6 1", "9 6 1"), frames("9 6 1 9 6 1", s = s))
    }
}
