package com.streamlink.next

import com.streamlink.core.Headers
import com.streamlink.core.Source
import com.streamlink.core.StreamCandidate
import com.streamlink.core.StreamCheck
import com.streamlink.core.StreamCheck.Answer
import com.streamlink.core.UrlText
import com.streamlink.core.log.Area

/**
 * Checks a found stream address before anything plays it: up to [MAX_TRIES] referers (the one this server accepted
 * last time first), each with its matching Origin. Only verified sources play (Sports rule). Network, off the main
 * thread.
 */
object Checker {
    const val MAX_TRIES = 5
    private const val HEAD_BYTES = 16 * 1024

    data class Result(val source: Source?, val answer: Answer, val master: Boolean, val note: String, val secureBroken: Boolean = false)

    /** Set by [fetch] on this thread when the server's secure connection broke (a network that blocks it, e.g. VPN off). */
    private val brokeHere = ThreadLocal<Boolean>()

    fun check(c: StreamCandidate): Result {
        brokeHere.set(false)
        val server = UrlText.host(c.url).lowercase().removePrefix("www.")
        val remembered = Graph.facts.get(Facts.SERVER_REFERER, server)
        val referers = (listOfNotNull(remembered) + Headers.withOriginForms(c.referers, MAX_TRIES - 1)).distinct().take(MAX_TRIES - 1) + ""
        val verdicts = ArrayList<StreamCheck.Verdict>()
        for (ref in referers) {
            val (status, head) = fetch(c, ref)
            val v = StreamCheck.judge(status, head)
            verdicts += v
            if (v.answer == Answer.PLAYABLE) {
                if (ref.isNotEmpty() && ref in c.rememberable + listOfNotNull(remembered)) Graph.facts.put(Facts.SERVER_REFERER, server, ref)
                val headers = c.headers.filterKeys { it.lowercase() !in DROP } +
                    (if (ref.isEmpty()) emptyMap() else listOfNotNull("Referer" to ref, Headers.originFor(ref, Headers.capturedOrigin(c.headers))?.let { "Origin" to it }).toMap())
                val src = Source(c.url, headers, listOf(ref).filter { it.isNotEmpty() }, c.linkLabel.ifEmpty { server }, verified = true, mime = v.mime)
                return Result(src, Answer.PLAYABLE, StreamCheck.isMaster(head), "")
            }
            // Two "gone" answers: the rest would say the same.
            if (verdicts.count { it.answer == Answer.GONE } >= 2) break
        }
        val overall = StreamCheck.overall(verdicts)
        val note = verdicts.lastOrNull { it.note.isNotEmpty() }?.note ?: ""
        Graph.log(Area.CHECK, "Check failed for ${UrlText.short(c.url)}: $note (${verdicts.size} tr${if (verdicts.size == 1) "y" else "ies"})")
        val broken = brokeHere.get() == true
        return Result(null, overall, false, if (broken) "secure connection broken" else note, secureBroken = broken)
    }

    private val DROP = setOf("range", "content-length", "host", "accept-encoding", "referer", "origin", "connection")

    /** A quick re-check of a source already found (its own headers, one request): still playable? For ready backups. */
    fun stillPlayable(s: Source): Boolean = try {
        val conn = Net.open(s.url)
        for ((k, v) in s.headers) if (k.lowercase() !in DROP || k.lowercase() == "referer" || k.lowercase() == "origin") conn.setRequestProperty(k, v)
        val status = conn.responseCode
        val head = if (status in 200..299) conn.inputStream.use { st ->
            val buf = ByteArray(HEAD_BYTES); var n = 0
            while (n < buf.size) { val r = st.read(buf, n, buf.size - n); if (r < 0) break; n += r }
            String(buf, 0, n, Charsets.UTF_8)
        } else ""
        conn.disconnect()
        StreamCheck.judge(status, head).answer == Answer.PLAYABLE
    } catch (_: Exception) { false }

    private fun fetch(c: StreamCandidate, referer: String): Pair<Int?, String> = try {
        val conn = Net.open(c.url)
        for ((k, v) in c.headers) if (k.lowercase() !in DROP) conn.setRequestProperty(k, v)
        if (referer.isNotEmpty()) {
            conn.setRequestProperty("Referer", referer)
            Headers.originFor(referer, Headers.capturedOrigin(c.headers))?.let { conn.setRequestProperty("Origin", it) }
        }
        val status = conn.responseCode
        val head = try {
            (if (status in 200..299) conn.inputStream else conn.errorStream)?.use { s ->
                val buf = ByteArray(HEAD_BYTES)
                var n = 0
                while (n < buf.size) { val r = s.read(buf, n, buf.size - n); if (r < 0) break; n += r }
                String(buf, 0, n, Charsets.UTF_8)
            } ?: ""
        } catch (_: Exception) { "" }
        conn.disconnect()
        status to head
    } catch (e: Exception) {
        if (generateSequence<Throwable>(e) { it.cause }.any { it is javax.net.ssl.SSLException }) brokeHere.set(true)
        null to ""
    }
}
