package com.streamlink.next

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.streamlink.core.MediaBytes
import com.streamlink.core.log.Area
import java.io.ByteArrayOutputStream

/**
 * Wraps the network source for the player (StreamLink Next). Two fixes, both pure rules in core's [MediaBytes]:
 * - playlists: typos browsers tolerate ("#EXT-X-MEDIA-SEQUENCE=12") are corrected;
 * - video pieces disguised behind a fake header (an image, padding): the real video is found and served from there.
 * Anything else (keys, byte ranges, real video) passes through untouched.
 */
@UnstableApi
class FixingDataSource(private val up: DataSource) : DataSource {
    private var head: ByteArray? = null
    private var at = 0

    class Factory(private val up: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = FixingDataSource(up.createDataSource())
    }

    override fun addTransferListener(transferListener: TransferListener) = up.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        head = null
        at = 0
        val length = up.open(dataSpec)
        val path = (dataSpec.uri.path ?: "").lowercase()
        val type = up.responseHeaders.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value?.firstOrNull()?.lowercase() ?: ""
        if (path.endsWith(".m3u8") || path.endsWith(".m3u") || type.contains("mpegurl")) {
            val all = readUpTo(MAX_PLAYLIST)
            val fixed = MediaBytes.fixPlaylist(all)
            if (fixed.tags.isNotEmpty()) {
                Graph.log.addOnce("fix:" + fixed.tags.joinToString(), Area.PLAY, "Fixed playlist typos: " + fixed.tags.joinToString())
            }
            head = fixed.bytes
            return C.LENGTH_UNSET.toLong()
        }
        if (dataSpec.position != 0L || path.endsWith(".key")) return length
        val b = readUpTo(PEEK)
        val n = b.size
        if (n >= 8 && !MediaBytes.looksLikeMedia(b, n, 0)) {
            val start = MediaBytes.findMedia(b, n, 0)
            if (start != null && start > 0) {
                Graph.log.addOnce("unwrap", Area.PLAY, "Video pieces come with a disguise; skipping $start bytes to the real video")
                head = b.copyOfRange(start, n)
                return C.LENGTH_UNSET.toLong()
            }
        }
        head = b
        return C.LENGTH_UNSET.toLong()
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
            return n
        }
        return up.read(buffer, offset, length)
    }

    override fun getUri(): Uri? = up.uri
    override fun getResponseHeaders(): Map<String, List<String>> = up.responseHeaders
    override fun close() { head = null; up.close() }

    companion object {
        private const val MAX_PLAYLIST = 2 * 1024 * 1024
        private const val PEEK = 64 * 1024
    }
}
