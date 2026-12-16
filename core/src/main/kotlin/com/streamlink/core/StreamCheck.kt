package com.streamlink.core

/**
 * Judging one answer when the finder checks a stream address (StreamLink Next; the rules of Sports' Verifier,
 * DeadStream and Refusal in one place). Pure: the Android side fetches, this decides.
 */
object StreamCheck {
    enum class Answer { PLAYABLE, GONE, REFUSED, NOT_A_STREAM, FAILED }

    data class Verdict(val answer: Answer, val mime: String = "", val note: String = "")

    /** One HTTP answer: [status] (null = no answer at all), the first bytes of the body as text. */
    fun judge(status: Int?, head: String): Verdict {
        if (status == null) return Verdict(Answer.FAILED, note = "no answer from the server")
        if (status == 404 || status == 410) return Verdict(Answer.GONE, note = "server said $status (not found)")
        if (status == 401 || status == 403 || status == 451) return Verdict(Answer.REFUSED, note = "server said $status")
        if (status !in 200..299) return Verdict(Answer.FAILED, note = "server said $status")
        val t = head.trimStart('﻿', ' ', '\n', '\r', '\t')
        if (t.startsWith("#EXTM3U")) return Verdict(Answer.PLAYABLE, mime = "application/x-mpegURL")
        if (t.contains("<MPD")) return Verdict(Answer.PLAYABLE, mime = "application/dash+xml")
        return Verdict(Answer.NOT_A_STREAM, note = "not a playlist (starts \"${t.take(20).replace(Regex("\\s+"), " ")}\")")
    }

    /** A master playlist lists other playlists (qualities): the finder may stop waiting for more. */
    fun isMaster(head: String): Boolean = head.contains("#EXT-X-STREAM-INF")

    /**
     * The overall result of trying several referers: playable if any try was; gone when every answered try said
     * 404/410; refused when every answered try was a refusal; else failed. Tries with no answer count for nothing.
     */
    fun overall(tries: List<Verdict>): Answer {
        if (tries.any { it.answer == Answer.PLAYABLE }) return Answer.PLAYABLE
        val answered = tries.filter { it.answer != Answer.FAILED || it.note.startsWith("server said") }
        if (answered.isNotEmpty() && answered.all { it.answer == Answer.GONE }) return Answer.GONE
        if (answered.isNotEmpty() && answered.all { it.answer == Answer.REFUSED }) return Answer.REFUSED
        if (tries.any { it.answer == Answer.NOT_A_STREAM }) return Answer.NOT_A_STREAM
        return Answer.FAILED
    }
}
