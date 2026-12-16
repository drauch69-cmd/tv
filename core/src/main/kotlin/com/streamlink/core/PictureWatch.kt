package com.streamlink.core

/**
 * Catches a picture that stopped while the player still says it is playing (build 377 report, 2026-12-16: on the Onn box
 * with tunneled playback the first frame showed and then nothing moved; no stall, no error, so no rescue ran).
 * Fed about every 2 s once the picture is up, only while the player is playing (a pause or a buffering stall resets it;
 * stalls have their own handling).
 * - [Verdict.AUDIO_STARVED] (ported from Sports): over ~4 s, 40+ new video frames went to the decoder but at most 2 audio
 *   frames. The tunneled path's sound stopped, and the picture waits on its clock. Live streams only.
 * - [Verdict.FROZEN]: the play position moved less than half a second in [frozenMs] while playing.
 */
class PictureWatch(private val frozenMs: Long = 6_000L) {
    enum class Verdict { OK, AUDIO_STARVED, FROZEN }

    private val samples = ArrayDeque<LongArray>()
    private var windowAt = 0L
    private var windowPos = Long.MIN_VALUE

    fun reset() {
        samples.clear()
        windowAt = 0L
        windowPos = Long.MIN_VALUE
    }

    fun sample(now: Long, playing: Boolean, positionMs: Long, videoQueued: Long?, audioQueued: Long?, live: Boolean): Verdict {
        if (!playing) { reset(); return Verdict.OK }
        if (live && videoQueued != null && audioQueued != null) {
            samples.addLast(longArrayOf(now, videoQueued, audioQueued))
            while (now - samples.first()[0] > 4_500) samples.removeFirst()
            val first = samples.first()
            val last = samples.last()
            if (now - first[0] >= 3_500 && last[1] - first[1] >= 40 && last[2] - first[2] <= 2) {
                reset()
                return Verdict.AUDIO_STARVED
            }
        }
        if (windowPos == Long.MIN_VALUE || positionMs - windowPos >= MOVED_MS || positionMs < windowPos) {
            windowAt = now
            windowPos = positionMs
            return Verdict.OK
        }
        if (now - windowAt >= frozenMs) {
            reset()
            return Verdict.FROZEN
        }
        return Verdict.OK
    }

    companion object {
        const val MOVED_MS = 500L
    }
}
