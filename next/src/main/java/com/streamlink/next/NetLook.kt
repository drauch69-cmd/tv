package com.streamlink.next

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import com.streamlink.core.ConnectionCheck
import java.net.ConnectException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/** Reads how the TV is connected, for [ConnectionCheck]. Never throws; call off the main thread. No names or addresses are logged. */
class NetLook(context: Context) {
    private val app = context.applicationContext
    private val cm = app.getSystemService(ConnectivityManager::class.java)
    private val wm = app.getSystemService(WifiManager::class.java)
    /** The router gave no answer this many times in a row: it doesn't answer such checks, so stop asking. */
    private var silent = 0
    private var answered = false

    @Suppress("DEPRECATION") // the replacement needs a callback; this still answers for the app's own network
    fun link(): ConnectionCheck.Link? = try {
        cm?.getNetworkCapabilities(cm.activeNetwork)?.let { c ->
            val vpn = c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            val cable = c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            val i = if (cable) null else wm?.connectionInfo?.takeIf { it.networkId != -1 || it.frequency > 0 }
            val wifi = !cable && (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || i != null)
            ConnectionCheck.Link(wifi, cable, i?.frequency?.coerceAtLeast(0) ?: 0, i?.rssi ?: 0, i?.linkSpeed?.coerceAtLeast(0) ?: 0, vpn)
        }
    } catch (_: Exception) {
        null
    }

    /** The router's address on the TV's own network (a VPN's far end is not it). */
    private fun router(): InetAddress? = try {
        cm?.allNetworks.orEmpty().filter { n -> cm?.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == false }
            .firstNotNullOfOrNull { n -> cm?.getLinkProperties(n)?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway }
    } catch (_: Exception) {
        null
    }

    /** Whether [routerPing] is worth calling (and a miss is worth counting). */
    fun routerAnswers() = answered || silent < 3

    /** Round trip to the router in ms (a refused connection is an answer too); null = no answer. */
    fun routerPing(): Long? {
        val to = router() ?: return null
        val t = System.nanoTime()
        val ok = try {
            Socket().use { it.connect(InetSocketAddress(to, 80), 1_000) }
            true
        } catch (_: ConnectException) {
            (System.nanoTime() - t) / 1_000_000 < 950
        } catch (_: Exception) {
            false
        }
        if (!ok) { silent++; return null }
        silent = 0
        answered = true
        return (System.nanoTime() - t) / 1_000_000
    }

    /** True once the router has answered; before that a miss may only mean it never does. */
    fun routerKnown() = answered
}
