package com.streamlink.next

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cronet.CronetUtil
import com.streamlink.core.log.Area
import org.chromium.net.CronetEngine
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.URL
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * Networking for the whole app: Chrome's network engine (Cronet; many stream servers refuse anything else) with
 * Android's standard networking as the fallback, the internet check and the TV's own address.
 */
@OptIn(UnstableApi::class)
object Net {
    @Volatile var engine: CronetEngine? = null
        private set
    val executor: ExecutorService = Executors.newFixedThreadPool(4)
    /** List downloads only: scores, logos and stream checks fill [executor], and a list waiting there ran out of time. One read runs at a time, so this stays at a thread or two. */
    val lists: ExecutorService = Executors.newCachedThreadPool()

    private var app: Context? = null
    @Volatile var restartedAt = 0L
        private set

    /**
     * A fresh Chrome network engine (a wedged one stops answering a server). Off the main thread. At most once a
     * minute; the old engine is shut down a minute later, when nothing uses it any more. False when it couldn't.
     */
    fun restartEngine(): Boolean {
        val ctx = app ?: return false
        val now = System.currentTimeMillis()
        if (now - restartedAt < 60_000L) return false
        restartedAt = now
        val fresh = try { CronetUtil.buildCronetEngine(ctx, null, true) } catch (_: Throwable) { null } ?: return false
        val old = engine
        engine = fresh
        Graph.log(Area.NET, "Chrome's network engine restarted")
        if (old != null) java.util.concurrent.Executors.newSingleThreadScheduledExecutor().schedule({ try { old.shutdown() } catch (_: Throwable) {} }, 60, java.util.concurrent.TimeUnit.SECONDS)
        return true
    }

    fun init(ctx: Context) {
        val app = ctx.applicationContext
        this.app = app
        thread(isDaemon = true, name = "cronet-init") {
            engine = try { CronetUtil.buildCronetEngine(app, null, true) } catch (_: Throwable) { null }
            Graph.log(Area.NET, if (engine != null) "Network: Chrome's network engine ready" else "Network: Chrome's engine unavailable; using standard networking")
        }
    }

    fun open(url: String, chrome: Boolean = true): HttpURLConnection {
        val e = engine
        return ((if (chrome && e != null) e.openConnection(URL(url)) else URL(url).openConnection()) as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 8_000
            instanceFollowRedirects = true
        }
    }

    /** Is the internet up? A TCP handshake to 1.1.1.1:443, else 8.8.8.8:443 (2 s each). Call off the main thread. */
    fun internetUp(): Boolean = listOf("1.1.1.1", "8.8.8.8").any { ip ->
        try { Socket().use { it.connect(InetSocketAddress(ip, 443), 2_000) }; true } catch (_: Exception) { false }
    }

    /** The TV's own IPv4 address on the home network, or null. */
    fun localIp(): String? = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
    } catch (_: Exception) { null }
}
