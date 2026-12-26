package com.streamlink.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveWindowTest {
    @Test fun smoothOnFourShortPiecesMovesInsideTheList() {
        // netanyahu: 4 pieces of 3 s; smooth (20 s) was clamped to the first piece (12 s behind). One piece off it.
        assertEquals(9_000L, LiveWindow.correctedOffsetMs(12_000, 3_000, 12_000, 20_000))
    }

    @Test fun smoothOnThreeFourSecondPieces() {
        // chatgpt relay: 3 pieces of 4 s -> 12 s list: the second one.
        assertEquals(8_000L, LiveWindow.correctedOffsetMs(12_000, 4_000, 12_000, 20_000))
    }

    @Test fun longListKeepsTwentySeconds() {
        // 10 pieces of 6 s: 20 s behind is safe, nothing to do.
        assertNull(LiveWindow.correctedOffsetMs(60_000, 6_000, 20_000, 20_000))
    }

    @Test fun lowDelayDefaultIsLeftAlone() {
        // 4 pieces of 5 s: Media3's default 3 pieces back (15 s) is one piece off the oldest.
        assertNull(LiveWindow.correctedOffsetMs(20_000, 5_000, 15_000, 15_000))
        // ...but 6 pieces of 5 s with 15 s behind is fine.
        assertNull(LiveWindow.correctedOffsetMs(30_000, 5_000, 15_000, 15_000))
    }

    @Test fun aStartAtThePieceBeforeTheAskedDelayIsLeftAlone() {
        // Pieces of 5, 7, 6 and 6 s asked to start 17 s behind (the 7 s piece is the measure): the player begins at the
        // second piece, 19 s behind. Not a reason to start again.
        assertNull(LiveWindow.correctedOffsetMs(24_000, 7_000, 19_000, 20_000, 17_000))
        // Pinned to the oldest piece all the same: start again.
        assertEquals(9_009L, LiveWindow.correctedOffsetMs(12_012, 3_003, 12_012, 20_000, 9_009))
        assertNull(LiveWindow.correctedOffsetMs(12_012, 3_003, 9_009, 20_000, 9_009))
    }

    @Test fun nonsenseIsIgnored() {
        assertNull(LiveWindow.correctedOffsetMs(0, 3_000, 10_000, 20_000))
        assertNull(LiveWindow.correctedOffsetMs(12_000, 0, 10_000, 20_000))
    }

    @Test fun rememberedShortListSetsTheDelayUpFront() {
        LiveWindow.clearMemory()
        val url = "https://a.example/hls/mono.ts.m3u8?t=1"
        assertNull(LiveWindow.offsetFor(url, true))
        LiveWindow.remember(url, 16_000, 5_000)
        assertEquals(11_000L, LiveWindow.offsetFor(url, true))   // one piece off the oldest
        assertEquals(11_000L, LiveWindow.offsetFor(url, false))
        LiveWindow.remember(url, 12_000, 6_000)
        assertEquals(6_000L, LiveWindow.offsetFor(url, true))    // two pieces: the newer one
        LiveWindow.remember(url, 60_000, 6_000)
        assertEquals(20_000L, LiveWindow.offsetFor(url, true))  // long list: smooth keeps 20 s
        assertEquals(18_000L, LiveWindow.offsetFor(url, false)) // low delay: 3 pieces
        LiveWindow.clearMemory()
    }
}
