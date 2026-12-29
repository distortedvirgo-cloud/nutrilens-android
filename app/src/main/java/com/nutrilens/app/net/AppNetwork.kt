package com.nutrilens.app.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient

/**
 * Always use Android's default route, proxy and DNS, including VPN lockdown.
 * A pooled HTTP/2 socket belongs to the route on which it was opened. On a
 * handover, let in-flight calls finish but keep new calls off the old pool.
 */
internal object AppNetwork {
    @Volatile var client = OkHttpClient()
        private set

    private fun rotate() {
        val old = client
        client = old.newBuilder().connectionPool(ConnectionPool()).build()
        old.connectionPool.evictAll()
    }

    fun observe(context: Context) {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var current: Network? = null
            private var properties: LinkProperties? = null

            override fun onAvailable(network: Network) {
                if (current == network) return
                current = network
                properties = null
                rotate()
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                if (network != current) return
                val last = properties
                properties = linkProperties
                if (last != null && (last.dnsServers != linkProperties.dnsServers ||
                            last.httpProxy != linkProperties.httpProxy || last.interfaceName != linkProperties.interfaceName)) {
                    rotate()
                }
            }

            override fun onLost(network: Network) {
                if (network != current) return
                current = null
                properties = null
                rotate()
            }
        }
        // If the OS refuses an additional callback the diary and networking still work.
        runCatching { connectivity.registerDefaultNetworkCallback(callback) }
    }
}
