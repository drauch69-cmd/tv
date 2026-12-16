package com.streamlink.next

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.streamlink.core.HostHeaders

/**
 * The player's downloads split by where they go (as in Sports): requests to the playlist's own site carry every
 * header the page's request had; requests to another site (a CDN serving the video pieces) carry only what a browser
 * sends cross-site ([HostHeaders.forOtherHost]). Some CDNs refuse pieces that arrive with another site's cookies.
 */
@UnstableApi
class HostSplitDataSource(private val playlistUrl: String, private val same: DataSource, private val other: DataSource) : DataSource {
    private var current: DataSource? = null

    class Factory(private val playlistUrl: String, private val same: DataSource.Factory, private val other: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = HostSplitDataSource(playlistUrl, same.createDataSource(), other.createDataSource())
    }

    override fun addTransferListener(transferListener: TransferListener) {
        same.addTransferListener(transferListener)
        other.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val s = if (HostHeaders.sameSite(dataSpec.uri.toString(), playlistUrl)) same else other
        current = s
        return s.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = current?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT

    override fun getUri(): Uri? = current?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = current?.responseHeaders ?: emptyMap()

    override fun close() {
        val c = current ?: return
        current = null
        c.close()
    }
}
