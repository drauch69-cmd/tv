package com.streamlink.core

import com.streamlink.core.StreamCheck.Answer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamCheckTest {
    @Test fun judgesAnswers() {
        assertEquals(Answer.PLAYABLE, StreamCheck.judge(200, "﻿#EXTM3U\n#EXT-X-VERSION:3").answer)
        assertEquals("application/dash+xml", StreamCheck.judge(200, "<?xml?><MPD xmlns").mime)
        assertEquals(Answer.GONE, StreamCheck.judge(410, "").answer)
        assertEquals(Answer.REFUSED, StreamCheck.judge(403, "").answer)
        assertEquals(Answer.NOT_A_STREAM, StreamCheck.judge(200, "<html><body>").answer)
        assertEquals(Answer.FAILED, StreamCheck.judge(null, "").answer)
        assertTrue(StreamCheck.isMaster("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1"))
    }

    @Test fun overallIgnoresSilentTries() {
        val gone = StreamCheck.judge(404, ""); val silent = StreamCheck.judge(null, ""); val refused = StreamCheck.judge(403, "")
        assertEquals(Answer.GONE, StreamCheck.overall(listOf(gone, silent)))
        assertEquals(Answer.REFUSED, StreamCheck.overall(listOf(refused, silent, refused)))
        assertEquals(Answer.FAILED, StreamCheck.overall(listOf(silent)))
        assertEquals(Answer.FAILED, StreamCheck.overall(listOf(gone, refused)))
        assertEquals(Answer.PLAYABLE, StreamCheck.overall(listOf(refused, StreamCheck.judge(200, "#EXTM3U"))))
    }
}
