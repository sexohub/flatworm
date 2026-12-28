package dev.flatworm.app.opencode

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import java.net.Inet4Address

/**
 * Watches Wi-Fi transport changes through ConnectivityManager (no location
 * permission needed) and resolves the IPv4 address from LinkProperties.
 *
 * A transport-specific request is used instead of only the default network, so
 * a local-only Wi-Fi network without internet still reports its LAN IPv4.
 */
class WifiNetworkObserver(context: Context, private val onChange: () -> Unit) {
    private val appContext = context.applicationContext
    private val cm: ConnectivityManager? = appContext.getSystemService(ConnectivityManager::class.java)

    @Volatile
    private var registered = false

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            onChange()
        }

        override fun onLost(network: Network) {
            onChange()
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            onChange()
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            onChange()
        }
    }

    fun start() {
        if (registered) return
        val manager = cm ?: return
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        runCatching {
            manager.registerNetworkCallback(request, callback)
        }.onSuccess { registered = true }
    }

    fun stop() {
        if (!registered) return
        registered = false
        runCatching { cm?.unregisterNetworkCallback(callback) }
    }

    /** Current Wi-Fi IPv4, or null when Wi-Fi is disconnected or has no IPv4 yet. */
    @Suppress("DEPRECATION") // allNetworks catches local-only Wi-Fi when mobile is the default network
    fun currentWifiIpv4(): String? {
        val manager = cm ?: return null
        return runCatching {
            val ordered = LinkedHashSet<Network>()
            manager.activeNetwork?.let { ordered += it }
            manager.allNetworks?.forEach { ordered += it }
            for (network in ordered) {
                val capabilities = manager.getNetworkCapabilities(network) ?: continue
                if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
                val linkProperties = manager.getLinkProperties(network) ?: continue
                val addresses = linkProperties.linkAddresses.mapNotNull { link ->
                    (link.address as? Inet4Address)?.hostAddress?.substringBefore('%')
                }
                selectWifiIpv4(addresses)?.let { return@runCatching it }
            }
            null
        }.getOrNull()
    }
}
