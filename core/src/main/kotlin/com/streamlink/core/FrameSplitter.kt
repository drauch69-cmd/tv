package com.streamlink.core

/**
 * Where one H.264 picture ends and the next begins, for the forgiving video reader (LenientH264Reader).
 *
 * Most streams put a marker (access unit delimiter, type 9) in front of every picture; some leave it out, and then
 * the reader has to work it out from the picture headers ([detect]). Media3's way of doing that treats every unit
 * after a picture (marker, notes, the picture itself) as a new picture, so a stream WITH markers reached the TV's video
 * chip in about 4 parts per picture (2026-12-25 sample: 1,446 parts for 360 pictures).
 *
 * So: once a marker has been seen, markers decide. Should one be missing later (some encoders mark only keyframes), a
 * new picture, or the settings / notes in front of one, still starts a new frame. A stream that never sends a marker
 * keeps the old way exactly.
 */
class FrameSplitter(private val detect: Boolean) {
    /** This stream sends markers. Kept across seeks: it is a property of the stream. */
    private var marked = false
    /** The frame being collected already holds picture data. */
    private var pictureInFrame = false

    /**
     * A unit of [type] has ended: does it begin a new frame? [newPicture]: the latest picture header differs from the
     * one before it (Media3's check).
     */
    fun startsFrame(type: Int, newPicture: Boolean): Boolean {
        val slice = type == SLICE || type == PARTITION_A || type == IDR
        val starts = when {
            type == MARKER -> { marked = true; true }
            !detect -> false
            !marked -> newPicture
            else -> pictureInFrame && ((slice && newPicture) || type == NOTES || type == SPS || type == PPS)
        }
        if (starts) pictureInFrame = false
        if (slice) pictureInFrame = true
        return starts
    }

    /** After a seek or a break: nothing collected yet. */
    fun reset() { pictureInFrame = false }

    companion object {
        const val SLICE = 1
        const val PARTITION_A = 2
        const val IDR = 5
        const val NOTES = 6
        const val SPS = 7
        const val PPS = 8
        const val MARKER = 9
    }
}
