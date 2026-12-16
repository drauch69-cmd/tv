package com.streamlink.core.rescue

import com.streamlink.core.rescue.LoadWatch.Kind.PIECE
import com.streamlink.core.rescue.LoadWatch.Kind.PLAYLIST
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoadWatchTest {
    @Test fun silentPlaylistOnlyBeforeItEverLoaded() {
        val w = LoadWatch()
        w.note(PLAYLIST, "p", ok = false, http = null, now = 1)
        assertTrue(w.playlistSilent())
        w.note(PLAYLIST, "p", ok = true, http = null, now = 2)
        assertFalse(w.playlistSilent())
        w.reset(); w.note(PLAYLIST, "p", ok = false, http = 500, now = 1)
        assertFalse(w.playlistSilent()) // it answered
    }

    @Test fun piecesFailingWhileThePlaylistIsFine() {
        val w = LoadWatch()
        w.note(PLAYLIST, "p", true, null, 1)
        w.note(PIECE, "cdn", false, null, 5)
        assertNull(w.failingPieceHost()) // no playlist load since
        w.note(PLAYLIST, "p", true, null, 6)
        assertEquals("cdn", w.failingPieceHost())
        assertTrue(w.pieceHostDiffers())
        w.note(PIECE, "cdn", true, null, 7)
        assertFalse(w.pieceOnlyProblem())
    }

    @Test fun aFailingPlaylistIsNotAPieceProblem() {
        val w = LoadWatch()
        w.note(PIECE, "cdn", false, null, 5)
        w.note(PLAYLIST, "p", false, 500, 6)
        w.note(PLAYLIST, "p", true, null, 7)
        assertNull(w.failingPieceHost())
    }

    @Test fun refusedAndGone() {
        val w = LoadWatch()
        w.note(PIECE, "cdn", false, 403, 1); assertFalse(w.piecesRefused())
        w.note(PIECE, "cdn", false, 403, 2); assertTrue(w.piecesRefused())
        w.note(PLAYLIST, "p", false, 404, 3); assertFalse(w.playlistGone())
        w.note(PLAYLIST, "p", false, 404, 4); assertTrue(w.playlistGone())
        w.note(PLAYLIST, "p", true, null, 5); assertFalse(w.playlistGone())
    }
}
