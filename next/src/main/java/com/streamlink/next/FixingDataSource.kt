package com.streamlink.next

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.streamlink.core.LiveStamps
import com.streamlink.core.MediaBytes
import com.streamlink.core.log.Area
import java.io.ByteArrayOutputStream

/**
 * Wraps the network source for the player (StreamLink Next). Three fixes, all pure rules in core:
 * - playlists: typos browsers tolerate ("#EXT-X-MEDIA-SEQUENCE=12") are corrected ([MediaBytes]);
 * - live playlists: the site's time stamps are put on the TV's clock, one shift per play ([LiveStamps]);
 * - video pieces disguised behind a fake header (an image, padding): the real video is found and served from there.
 * Anything else (keys, byte ranges, real video) passes through untouched.
 * It also feeds [SampleRecorder] (playlists as received; the first video pieces as received and as given to the player).
 * Sample recording never affects playback: every tap is wrapped in [sample].
 */
@UnstableApi
class FixingDataSource(private val up: DataSource, private val stamps: LiveStamps) : DataSource {
    private var head: ByteArray? = null
    private var at = 0
    private var tap: SampleRecorder.ChunkTap? = null

    /** Sample recording must never affect playback: any failure in it is swallowed. */
    private inline fun sample(block: () -> Unit) {
        try { block() } catch (_: Throwable) {}
    }

    /** One per play: its [LiveStamps] must be shared by all of the play's playlists and by no other play. */
    class Factory(private val up: DataSource.Factory, private val stamps: LiveStamps = LiveStamps()) : DataSource.Factory {
        override fun createDataSource(): DataSource = FixingDataSource(up.createDataSource(), stamps)
    }

    override fun addTransferListener(transferListener: TransferListener) = up.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        head = null
        at = 0
        tap = null
        val length = up.open(dataSpec)
        val path = (dataSpec.uri.path ?: "").lowercase()
        val type = up.responseHeaders.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value?.firstOrNull()?.lowercase() ?: ""
        if (path.endsWith(".m3u8") || path.endsWith(".m3u") || type.contains("mpegurl")) {
            val all = readUpTo(MAX_PLAYLIST)
            sample { SampleRecorder.playlist(dataSpec.uri.toString(), all, all.size, all.size >= MAX_PLAYLIST, type.ifEmpty { "?" }) }
            val fixed = MediaBytes.fixPlaylist(all)
            if (fixed.tags.isNotEmpty()) {
                Graph.log.addOnce("fix:" + fixed.tags.joinToString(), Area.PLAY, "Fixed playlist typos: " + fixed.tags.joinToString())
            }
            head = onTvClock(fixed.bytes)
            return C.LENGTH_UNSET.toLong()
        }
        if (dataSpec.position != 0L || path.endsWith(".key")) return length
        val b = readUpTo(PEEK)
        val n = b.size
        // Claims one of the first two video piece slots (the same as Sports); the bytes read so far are the first of it.
        val t = try { SampleRecorder.beginChunk(dataSpec.uri.toString()) } catch (_: Throwable) { null }
        tap = t
        sample {
            t?.contentType = type.ifEmpty { "?" }
            t?.received(b, 0, n)
        }
        if (n >= 8 && !MediaBytes.looksLikeMedia(b, n, 0)) {
            val start = MediaBytes.findMedia(b, n, 0)
            if (start != null && start > 0) {
                Graph.log.addOnce("unwrap", Area.PLAY, "Video pieces come with a disguise; skipping $start bytes to the real video")
                head = b.copyOfRange(start, n)
                sample { t?.decision = "unwrapped: $start junk bytes removed from the start" }
                return C.LENGTH_UNSET.toLong()
            }
        }
        head = b
        sample {
            t?.decision = if (n >= 8 && MediaBytes.looksLikeMedia(b, n, 0)) "passed through unchanged (already normal video)"
            else "passed through unchanged (format not recognised)"
        }
        return C.LENGTH_UNSET.toLong()
    }

    /** The playlist with its time stamps on the TV's clock; a clear difference is said once per play. */
    private fun onTvClock(playlist: ByteArray): ByteArray = try {
        val before = stamps.shiftMs
        val out = stamps.apply(playlist, System.currentTimeMillis())
        val shift = stamps.shiftMs
        if (before == null && shift != null && kotlin.math.abs(shift) >= SAY_CLOCK_MS) {
            Graph.log(Area.PLAY, "The site's time stamps run ${kotlin.math.abs(shift) / 1000} s ${if (shift > 0) "ahead of" else "behind"} the TV's clock; the live delay is measured from its playlist")
        }
        out
    } catch (_: Throwable) {
        playlist
    }

    /** Reads up to [max] bytes (less at the end of the piece). */
    private fun readUpTo(max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (out.size() < max) {
            val r = up.read(buf, 0, minOf(buf.size, max - out.size()))
            if (r == C.RESULT_END_OF_INPUT) break
            out.write(buf, 0, r)
        }
        return out.toByteArray()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val h = head
        if (h != null && at < h.size) {
            val n = minOf(length, h.size - at)
            System.arraycopy(h, at, buffer, offset, n)
            at += n
            tap?.let { t -> sample { t.delivered(n) } }
            return n
        }
        val r = up.read(buffer, offset, length)
        tap?.let { t ->
            sample {
                if (r > 0) { t.received(buffer, offset, r); t.delivered(r) } else if (r == C.RESULT_END_OF_INPUT) t.complete = true
            }
        }
        return r
    }

    override fun getUri(): Uri? = up.uri
    override fun getResponseHeaders(): Map<String, List<String>> = up.responseHeaders
    override fun close() { head = null; tap = null; up.close() }

    companion object {
        private const val MAX_PLAYLIST = 2 * 1024 * 1024
        private const val PEEK = 64 * 1024
        /** A smaller difference is just the playlist's age; not worth a line. */
        private const val SAY_CLOCK_MS = 5_000L
    }
}
